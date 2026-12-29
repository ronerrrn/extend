'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const { EventEmitter } = require('node:events')
const { createHmac } = require('node:crypto')
const { setTimeout: wait } = require('node:timers/promises')
const { WebSocket } = require('ws')
const { interfaces,nativeServer } = require('./bridge.cjs')
const mac=(key,msg)=>createHmac('sha256',key).update(msg).digest('hex')

// No loopback connection required. Only the WebSocket is modeled.
class Socket extends EventEmitter {
  readyState=WebSocket.OPEN
  send(raw) {
    const m=JSON.parse(raw)
    if (m.type==='challenge') this.id=m.id
    if (m.type==='offer') this.offer=m
  }
  message(data) { this.emit('message',Buffer.from(JSON.stringify(data)),false) }
  close(code) { this.code=code; this.terminate() }
  terminate() { this.readyState=WebSocket.CLOSED; this.emit('close') }
}
test('real native offer after authenticated join and resume, revoked key never starts a worker',async t=>{
  const [nic]=await interfaces()
  if (!nic) return t.skip('No physical LAN interface')
  const closed=[]
  const host=nativeServer(nic,{synthetic:true,portrait:true,fps:120,info:(kind,data)=>{if (kind==='workerClosed') closed.push(data)}})
  const {server}=host
  const open=()=>{ const ws=new Socket();server.connect(ws,nic.address);return ws }
  let secret=server.pair.code
  try {
    const bad=open()
    bad.message({type:'join',proof:'invalid'})
    assert.ok(bad.code===4003 && !host.pid)
    for (let i=0;i<2;i++) {
      const ws=open()
      ws.message({type:'join',proof:mac(secret,'join:'+ws.id)})
      if (!i) secret=mac(secret,'resume:'+ws.id)
      for (let n=0;n<100 && !ws.offer;n++) await wait(50)
      const offer=ws.offer
      assert.ok(offer && host.pid)
      const {sdp}=offer
      assert.ok(mac(secret,'offer:'+ws.id+':'+sdp)===offer.signature)
      for (const profile of ['42001f','4d001f','640032','42e01f','420033','4d0033','640033','42e033'])
        assert.ok(sdp.includes('profile-level-id='+profile))
      assert.ok(sdp.includes('a=sendonly') && sdp.includes('UDP/TLS/RTP/SAVPF'))
      const candidates=sdp.split('\r\n').filter(l=>l.startsWith('a=candidate:'))
      assert.ok(candidates.length>0 && candidates.every(l=>{
        const parts=l.split(' ')
        return parts[4]===nic.address && parts[2].toLowerCase()==='udp' && parts[7]==='host'
      }))
      ws.message({type:'answer',sdp:'invalid',signature:'invalid'})
      assert.ok(!server.peer && !host.pid)
    }
    server.reset()
    const old=open()
    old.message({type:'join',proof:mac(secret,'join:'+old.id)})
    assert.ok(old.code===4003 && !host.pid)
  } finally { await host.close() }
  assert.equal(closed.length,2)
  assert.ok(closed.every(x=>x.released && !x.forced))
})
