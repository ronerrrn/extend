const test=require('node:test')
const assert=require('node:assert/strict')
const { EventEmitter }=require('node:events')
const { WebSocket }=require('ws')
const { sha256 }=require('js-sha256')
const { LocalServer }=require('../app/server')
const { lanOffer,validAnswer }=require('../app/lan')

const ip='192.168.1.11'
const nic={address:ip,netmask:'255.255.255.0'}
const candidate=(address,port=54321)=>'a=candidate:2 1 udp 2122260223 '+address+' '+port+' typ host'
const answer='v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n'

test('VPN, WSL, Docker, second NIC and mDNS ports never leak into a LAN offer',()=>{
  const rejected=['10.5.0.2','172.24.5.1','172.17.0.1','192.168.1.12','abc.local','fe80::1'].map((v,i)=>candidate(v,42000+i))
  rejected.push(candidate(ip,0),candidate(ip,65536),candidate(ip).replace('udp','tcp'),
    candidate(ip).replace('host','relay'),candidate(ip).replace(' 1 udp',' 2 udp'))
  assert.throws(()=>lanOffer(rejected.join('\n'),ip))
  const raw=[...rejected,'c=IN IP4 10.1.2.3','a=remote-candidates:1 10.1.2.3 5555',
    'a=rtcp:5 IN IP4 10.1.2.3',candidate(ip)+' network-id 2',candidate(ip)].join('\r\n')
  assert.equal(lanOffer(raw,ip),['c=IN IP4 0.0.0.0','a=rtcp:9 IN IP4 0.0.0.0',
    candidate(ip),'a=end-of-candidates',''].join('\r\n'))
})

test('only one receiving video section, no additional directions or ICE routes',()=>{
  assert.ok(validAnswer(answer))
  for (const extra of ['a=sendrecv','a=inactive','a=recvonly',' m=audio 9 UDP/TLS/RTP/SAVPF 96',
    ' a=CANDIDATE:x','a=remote-candidates:1','a=end-of-candidates','a= candidate:x','\0'])
    assert.equal(validAnswer(answer+extra),false,extra)
  assert.equal(validAnswer(answer.replace('video','audio')),false)
})

class Socket extends EventEmitter {
  readyState=WebSocket.OPEN
  sent=[]
  send(raw) { this.sent.push(JSON.parse(raw)) }
  message(data,binary=false) { this.emit('message',Buffer.from(JSON.stringify(data)),binary) }
  close(code) { this.code=code; this.readyState=WebSocket.CLOSING }
  terminate() { this.readyState=WebSocket.CLOSED; this.emit('close') }
}

test('rate limit and two pending challenges per address, without blocking a second device',()=>{
  const server=new LocalServer(nic)
  server.wss={clients:new Set([{pendingIp:ip},{pendingIp:ip}])}
  assert.equal(server.admit(ip),false)
  for (let i=0;i<12;i++) assert.equal(server.admit('192.168.1.20'),true)
  assert.equal(server.admit('192.168.1.20'),false)
  server.limit.get('192.168.1.20').until=0
  assert.equal(server.admit('192.168.1.20'),true)
})

test('unauthenticated messages never start capture or replace the paired peer',()=>{
  const signals=[]
  const server=new LocalServer(nic,s=>signals.push(s),()=>{})
  const open=()=>{ const ws=new Socket();server.connect(ws,ip);return ws }
  const bad=open(), code=server.pair.code
  bad.message({type:'join',proof:'invalid'})
  assert.equal(bad.code,4003)
  bad.message({type:'join',proof:sha256.hmac(code,'join:'+bad.sent[0].id)})
  assert.equal(server.pair.code,code)
  for (const [msg,binary] of [[{type:'answer'},false],[{type:'metrics'},false],
    [{type:'join',padding:'x'.repeat(513)},false],[{type:'join'},true]]) {
    const ws=open()
    ws.message(msg,binary)
    assert.equal(ws.readyState,WebSocket.CLOSED)
  }
  assert.equal(signals.length,0)
  const valid=open(), id=valid.sent[0].id
  const proof=sha256.hmac(code,'join:'+id)
  valid.message({type:'join',proof})
  const replay=open()
  replay.message({type:'join',proof})
  replay.terminate()
  assert.equal(server.peer.ws,valid)
  assert.deepEqual(signals,[{type:'join',id}])
  server.fromSender('offer',id,candidate(ip))
  const sdp=answer+'a=sendonly\r\n'
  valid.message({type:'answer',sdp,signature:sha256.hmac(server.pair.resume,'answer:'+id+':'+sdp)})
  assert.equal(server.peer,null)
  assert.equal(signals.at(-1).type,'leave')
})
