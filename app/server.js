const http = require('node:http')
const fs = require('node:fs/promises')
const path = require('node:path')
const { WebSocketServer, WebSocket } = require('ws')
const { Pairing } = require('./pairing')
const { Feedback } = require('./feedback')
const { onLan, lanOffer, validAnswer } = require('./lan')

async function assets() {
  const paths = {
    '/sha.js':require.resolve('js-sha256/build/sha256.min.mjs'),
    '/metrics.js':path.join(__dirname,'metrics.js')
  }
  for (const file of ['index.html','phone.css','client.js','receiver.js','diagnostics.js']) {
    paths[file==='index.html'?'/':'/'+file]=path.join(__dirname,'../phone',file)
  }
  return Object.fromEntries(await Promise.all(Object.entries(paths).map(async ([name,file])=>[name,await fs.readFile(file)])))
}

class LocalServer {
  constructor(nic, send, status, port=8787) {
    this.nic = nic
    this.send = send
    this.status = status
    this.port = port
    this.pair = new Pairing()
    this.limit = new Map()
  }
  async start() {
    const files = await assets()
    const { address } = this.nic
    const host = address+':'+this.port
    this.origin = 'http://'+host
    const allowed = req => onLan(this.nic,req.socket.remoteAddress) && req.headers.host === host
    const server = this.server = http.createServer({ requestTimeout:8000, headersTimeout:6000, connectionsCheckingInterval:1000, maxHeaderSize:8192 },(req,res) => {
      if (!allowed(req) || req.method !== 'GET' || req.headers['transfer-encoding'] || Number(req.headers['content-length'] || 0)!==0 || !Object.hasOwn(files,req.url)) {
        res.writeHead(404).end()
        return
      }
      const type = req.url === '/' ? 'text/html' : req.url.endsWith('.css') ? 'text/css' : 'text/javascript'
      res.writeHead(200,{
        'Content-Type': type+'; charset=utf-8', 'Cache-Control':'no-store',
        'X-Content-Type-Options':'nosniff', 'Referrer-Policy':'no-referrer',
        'Content-Security-Policy': "default-src 'none'; script-src 'self'; style-src 'self'; media-src blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'; connect-src ws://"+host,
        'Permissions-Policy':'camera=(), microphone=(), geolocation=()'
      })
      res.end(files[req.url])
    })
    server.maxConnections = 32
    server.maxRequestsPerSocket=64
    server.setTimeout(10000,socket=>socket.destroy())
    const pending=new Map()
    server.on('connection',socket=>{
      const ip=socket.remoteAddress
      const count=pending.get(ip)||0
      if (!onLan(this.nic,ip) || count>=12) return socket.destroy()
      pending.set(ip,count+1)
      socket.once('close',()=>{
        const n=pending.get(ip)-1
        if (n) pending.set(ip,n)
        else pending.delete(ip)
      })
    })
    this.wss = new WebSocketServer({ noServer:true, maxPayload:65536, maxFragments:128, maxBufferedChunks:512, perMessageDeflate:false })
    server.on('upgrade',(req,socket,head) => {
      if (!allowed(req) || req.url !== '/signal' || req.headers.origin !== this.origin ||
          req.headers['sec-websocket-protocol'] || this.wss.clients.size >= 8 || !this.admit(socket.remoteAddress)) return socket.destroy()
      this.wss.handleUpgrade(req,socket,head,ws => this.connect(ws,socket.remoteAddress))
    })
    await new Promise((resolve,reject) => {
      server.once('error',reject)
      server.listen(this.port,address,resolve)
    })
    this.invite()
    this.timer = setInterval(() => {
      if (this.pair.code && this.pair.until <= Date.now()) this.reset()
      if (this.peer && !this.peer.alive) this.drop()
      if (this.peer) {
        this.peer.alive = false
        this.peer.ws.ping()
      }
      for (const [ip,v] of this.limit) if (v.until < Date.now()) this.limit.delete(ip)
    },5000)
  }
  admit(ip) {
    const now = Date.now()
    const old = this.limit.get(ip)
    if (!old && this.limit.size>=256) return false
    if ([...this.wss.clients].filter(ws=>ws.pendingIp===ip).length>=2) return false
    if (!old || old.until < now) this.limit.set(ip,{count:0,until:now+30000})
    return ++this.limit.get(ip).count <= 12
  }
  invite() {
    this.status({ state:'waiting', url:this.origin, code:this.pair.code,
      until:this.pair.until })
  }
  connect(ws, ip) {
    const id = this.pair.challenge()
    ws.pendingIp=ip
    let attempted=false
    const timeout = setTimeout(()=>ws.terminate(),5000)
    let deadline
    let window=Date.now(), messages=0
    const budget=()=>{
      if (Date.now()-window>=1000) { window=Date.now(); messages=0 }
      if (++messages<=12) return true
      ws.terminate()
      return false
    }
    ws.on('ping',budget)
    ws.on('error',()=>ws.terminate())
    ws.on('pong',()=>{ if (budget() && this.peer?.ws === ws) this.peer.alive=true })
    ws.on('close',()=> {
      clearTimeout(timeout)
      clearTimeout(deadline)
      if (this.peer?.ws === ws) this.drop()
    })
    ws.send(JSON.stringify({ type:'challenge', id, paired:!!this.pair.resume }))
    ws.on('message',(buf,binary) => {
      try {
        if (binary || ws.readyState!==WebSocket.OPEN || !budget() ||
            (ws.pendingIp && (attempted || buf.length>512))) return ws.terminate()
        const msg = JSON.parse(buf.toString())
        if (msg.type === 'join' && ws.pendingIp) {
          attempted=true
          if (!this.pair.accept(id,msg.proof)) return ws.close(4003,'Invalid or expired code')
          clearTimeout(timeout)
          ws.pendingIp=null
          deadline=setTimeout(()=>{ if (this.peer?.ws===ws && !this.peer.connected) this.drop() },20000)
          this.drop()
          this.peer = { id, ws, ip, alive:true, stage:'joining', feedback:new Feedback(this.pair.resume,id) }
          this.status({ state:'joining', ip })
          ws.send(JSON.stringify({type:'accepted'}))
          this.send({ type:'join', id })
        } else if (msg.type === 'answer' && this.peer?.ws === ws && this.peer.stage === 'offered' &&
          this.pair.verify(id,msg.sdp,msg.signature) && validAnswer(msg.sdp)) {
          this.peer.stage='answered'
          this.send({ type:'answer', id, sdp:msg.sdp })
          if (this.inspecting) this.inspect(true)
        } else if (msg.type==='metrics' && this.peer?.ws===ws && this.peer.stage==='answered') {
          const data=this.peer.feedback.accept(msg)
          if (data) this.send({type:'metrics',id,data})
        } else ws.terminate()
      } catch { ws.terminate() }
    })
  }
  inspect(active) {
    this.inspecting=active
    const p=this.peer
    if (p?.stage==='answered' && p.ws.readyState===WebSocket.OPEN)
      p.ws.send(JSON.stringify(p.feedback.subscribe(active)))
  }
  fromSender(type, id, raw) {
    if (!this.peer || id !== this.peer.id) return
    const p = this.peer
    if (type === 'fail') return this.drop()
    if (type === 'connected' && p.stage==='answered') {
      p.connected=true
      return this.status({ state:'connected',ip:p.ip })
    }
    if (type !== 'offer' || p.stage !== 'joining' || p.ws.readyState !== WebSocket.OPEN) return
    const sdp = lanOffer(raw,this.nic.address)
    p.stage='offered'
    p.ws.send(JSON.stringify({ type:'offer', sdp, signature:this.pair.sign(id,sdp) }))
  }
  drop() {
    if (!this.peer) return
    const { ws,id } = this.peer
    this.peer = null
    ws.terminate()
    this.send({ type:'leave',id })
    this.status({ state:'reconnecting' })
  }
  reset() {
    this.drop()
    this.pair.reset()
    this.invite()
  }
  close() {
    clearInterval(this.timer)
    this.drop()
    if (!this.wss) return
    for (const ws of this.wss.clients) ws.terminate()
    this.wss.close()
    this.server.close()
    this.server.closeAllConnections()
  }
}
module.exports = { LocalServer }
