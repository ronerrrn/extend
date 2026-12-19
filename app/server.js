const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')
const { WebSocketServer, WebSocket } = require('ws')
const qr = require('qrcode-generator')
const { Pairing } = require('./pairing')
const { Feedback } = require('./feedback')
const { onLan, lanOffer } = require('./lan')

function assets() {
  const files = {}
  for (const file of ['index.html','phone.css','client.js','receiver.js','diagnostics.js']) {
    files[file === 'index.html' ? '/' : '/'+file] = fs.readFileSync(path.join(__dirname,'../phone',file))
  }
  files['/sha.js'] = fs.readFileSync(require.resolve('js-sha256/build/sha256.min.mjs'))
  files['/metrics.js'] = fs.readFileSync(path.join(__dirname,'metrics.js'))
  return files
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
    const files = assets()
    const { address } = this.nic
    const host = address+':'+this.port
    this.origin = 'http://'+host
    const allowed = req => onLan(this.nic,req.socket.remoteAddress) && req.headers.host === host
    const server = this.server = http.createServer({ requestTimeout:8000, headersTimeout:6000 },(req,res) => {
      if (!allowed(req) || req.method !== 'GET' || !Object.hasOwn(files,req.url)) {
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
    this.wss = new WebSocketServer({ noServer:true, maxPayload:65536, perMessageDeflate:false })
    server.on('upgrade',(req,socket,head) => {
      if (!allowed(req) || req.url !== '/signal' || req.headers.origin !== this.origin ||
          this.wss.clients.size >= 8 || !this.admit(socket.remoteAddress)) return socket.destroy()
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
    if (!old || old.until < now) this.limit.set(ip,{count:0,until:now+30000})
    return ++this.limit.get(ip).count <= 12
  }
  invite() {
    const image = qr(0,'M')
    image.addData(this.origin+'/#'+this.pair.code)
    image.make()
    this.status({ state:'waiting', url:this.origin, code:this.pair.code,
      until:this.pair.until, qr:image.createDataURL(7,28) })
  }
  connect(ws, ip) {
    const id = this.pair.challenge()
    const timeout = setTimeout(()=>ws.terminate(),8000)
    ws.on('error',()=>ws.terminate())
    ws.on('pong',()=>{ if (this.peer?.ws === ws) this.peer.alive=true })
    ws.on('close',()=> {
      clearTimeout(timeout)
      if (this.peer?.ws === ws) this.drop()
    })
    ws.send(JSON.stringify({ type:'challenge', id, paired:!!this.pair.resume }))
    ws.on('message',(buf,binary) => {
      try {
        if (binary) throw Error()
        const msg = JSON.parse(buf.toString())
        if (msg.type === 'join' && this.peer?.ws !== ws) {
          if (!this.pair.accept(id,msg.proof)) return ws.close(4003,'Invalid or expired code')
          clearTimeout(timeout)
          this.drop()
          this.peer = { id, ws, ip, alive:true, stage:'joining', feedback:new Feedback(this.pair.resume,id) }
          this.status({ state:'joining', ip })
          ws.send(JSON.stringify({type:'accepted'}))
          this.send({ type:'join', id })
        } else if (msg.type === 'answer' && this.peer?.ws === ws && this.peer.stage === 'offered' &&
          this.pair.verify(id,msg.sdp,msg.signature) && !/^a=(candidate:|remote-candidates:)/im.test(msg.sdp) &&
          /^a=recvonly\r?$/m.test(msg.sdp) && (msg.sdp.match(/^m=/gm)||[]).length === 1) {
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
    if (type === 'connected') return this.status({ state:'connected',ip:p.ip })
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
    for (const ws of this.wss.clients) ws.terminate()
    this.wss.close()
    this.server.close()
    this.server.closeAllConnections()
  }
}
module.exports = { LocalServer }
