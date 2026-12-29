'use strict'
const { spawn, execFile } = require('node:child_process')
const { promisify } = require('node:util')
const { networkInterfaces } = require('node:os')
const path = require('node:path')
const { privateIp, validAnswer } = require('../../app/lan')
const { LocalServer } = require('../../app/server')
const { followViewer } = require('./follow.cjs')
const exe = path.resolve(__dirname,'../../build/native/Release/extend-media.exe')
const profiles = new Map([[96,'4200'],[97,'4d00'],[98,'6400'],[99,'42e0'],[100,'4200'],[101,'4d00'],[102,'42e0'],[103,'4200'],[104,'4d00'],[105,'6400'],[106,'42e0']])

async function interfaces() {
  const { stdout } = await promisify(execFile)(exe,['--interfaces'],{windowsHide:true,timeout:5000})
  const allowed = new Set(stdout.trim().split(/\s+/))
  return Object.values(networkInterfaces()).flat().filter(i=>!i.internal && privateIp(i.address) &&
    allowed.has(i.address) && i.netmask !== '0.0.0.0')
}

function negotiate(sdp, fps=60) {
  if (!validAnswer(sdp) || !/^[\x09\x0a\x0d\x20-\x7e]+$/.test(sdp)) throw Error('answer')
  const lines = sdp.split(/\r?\n/).map(x=>x.trim().toLowerCase())
  const pts = lines.find(x=>x.startsWith('m=video ')).split(/\s+/).slice(3)
  const delay = lines.some(x=>/^a=extmap:6(?:\/recvonly)? http:\/\/www\.webrtc\.org\/experiments\/rtp-hdrext\/playout-delay$/.test(x))
  let best
  for (const pt of pts) {
    if ((fps!==120 && +pt>=103) || !profiles.has(+pt) || !lines.includes('a=rtpmap:'+pt+' h264/90000')) continue
    const prefix = 'a=fmtp:'+pt+' '
    const fmts = lines.filter(x=>x.startsWith(prefix))
    if (fmts.length !== 1) continue
    const params = new Map(fmts[0].slice(prefix.length).split(';').map(x=>x.trim().split('=')))
    const id = params.get('profile-level-id') || ''
    if (params.get('packetization-mode') !== '1' || !/^[a-f0-9]{6}$/.test(id)) continue
    const profile = profiles.get(+pt)
    const flags = parseInt(id.slice(2,4),16)
    const compatible = id.startsWith(profile) || (profile === '42e0' && id.startsWith('42') && (flags & 0x40)) ||
      (profile === '4d00' && id.startsWith('4d') && !(flags & 0x80))
    if (!compatible) continue
    const level = parseInt(id.slice(4),16)
    if (![31,32,40,41,42,50,51,52,60,61,62].includes(level)) continue
    const offerLevel = +pt>=103 ? 51 : +pt>=100 ? 31 : +pt===98 ? 50 : 42
    const usable = params.get('level-asymmetry-allowed')==='1' ? level : Math.min(level,offerLevel)
    const rank = Math.min(fps===120?51:42,usable)
    if (!best || rank > best.rank) best = {pt:+pt,level:usable,rank,delay}
  }
  if (!best) throw Error('no supported H264 profile')
  return best
}

function packet(bytes) {
  const payload = Buffer.from(bytes)
  if (payload.length < 1 || payload.length > 64000) throw Error('frame length')
  const head = Buffer.alloc(4)
  head.writeUInt32LE(payload.length)
  return Buffer.concat([head,payload])
}
function parser(onMessage) {
  let buffer = Buffer.alloc(0)
  return chunk=>{
    buffer = Buffer.concat([buffer,chunk])
    while (buffer.length >= 4) {
      const n = buffer.readUInt32LE()
      if (n < 1 || n > 64000) throw Error('frame length')
      if (buffer.length < n+4) return
      const msg = buffer.toString('utf8',4,n+4)
      buffer = buffer.subarray(n+4)
      onMessage(msg[0], msg.slice(1))
    }
  }
}

function sourceArg(synthetic,portrait) {
  if (!synthetic) return '--desktop' // The display helper sets the actual Windows mode.
  return portrait?'--pattern-portrait':'--pattern'
}

function nativeServer(nic, {synthetic=false, portrait=false, follow, fps=60, mbps=12, status=()=>{}, sample=()=>{}, info=()=>{}}={}) {
  let active
  const children = new Set()
  const server = new LocalServer(nic, signal, status)
  function stop() {
    const old = active
    active = null
    if (!old) return
    if (old.released) return
    old.proc.stdin.end(Buffer.alloc(4)) // explicit stop, also wakes a pending answer read on Windows
    old.timer = setTimeout(()=>old.proc.kill(),1500)
    old.timer.unref()
  }
  function launch(id) {
    stop()
    if (children.size >= 3) throw Error('worker limit')
    const proc = spawn(exe, [sourceArg(synthetic,portrait)], {windowsHide:true,stdio:['pipe','pipe','ignore']})
    const session = active = {id,proc}
    session.done = new Promise(resolve=>proc.once('close',code=>{
      clearTimeout(session.timer)
      children.delete(session)
      info('workerClosed', {code,forced:proc.killed,released:session.released})
      if (active === session) {
        active = null
        info('exit',code)
        server.fromSender('fail',id)
      }
      resolve()
    }))
    children.add(session)
    const fail = ()=>{ if (active === session) server.fromSender('fail',id) }
    proc.on('error',fail)
    proc.stdin.on('error',fail)
    proc.stdout.on('error',fail)
    const parse = parser((type,payload)=>{
      if (type === 'D') {
        // The media objects are gone. Global libdatachannel cleanup can wait up to 10 seconds.
        clearTimeout(session.timer)
        session.timer=setTimeout(()=>proc.kill(),11500)
        session.timer.unref()
        session.released=true
        if (active===session) server.fromSender('fail',id)
        return
      }
      if (active !== session) return
      switch (type) {
        case 'O': return server.fromSender('offer',id,payload)
        case 'C': return server.fromSender('connected',id)
        case 'R': return info('recovery',Number(payload))
        case 'T': return sample('tx',{...JSON.parse(payload),fpsRequested:fps,avcLevel:session.level})
        default: throw Error('unknown message')
      }
    })
    proc.stdout.on('data',chunk=>{
      try { parse(chunk) } catch { info('invalid worker response'); fail() }
    })
    proc.stdin.write(packet(Buffer.concat([Buffer.from([fps,mbps]),Buffer.from(nic.address)])))
  }
  function signal({type,id,sdp,data}) {
    try {
      if (type === 'join') {
        if (!synthetic && follow && server.peer?.id===id) followViewer(server.peer,follow)
        return launch(id)
      }
      if (active?.id !== id) return
      if (type === 'leave') return stop()
      if (type === 'metrics') return sample('rx',data)
      if (type !== 'answer') return
      const {pt,level,delay} = negotiate(sdp,fps)
      active.level=level
      info('H264', {pt,level,delay,fpsRequested:fps})
      active.proc.stdin.write(packet(Buffer.concat([Buffer.from([pt,level,delay?1:2]),Buffer.from(sdp)])))
    } catch { info('negotiation failed'); server.fromSender('fail',id) }
  }
  return {
    server, get pid() { return active?.proc.pid },
    async close() {
      server.close()
      stop()
      await Promise.all([...children].map(s=>s.done))
    }
  }
}
module.exports = {sourceArg,interfaces,negotiate,parser,packet,nativeServer}
