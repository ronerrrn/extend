const test = require('node:test')
const assert = require('node:assert/strict')
const { negotiate, packet, parser, sourceArg } = require('./bridge.cjs')
test('portrait reaches the pattern worker and never changes the source type',()=>{
  assert.equal(sourceArg(true,true),'--pattern-portrait')
  assert.equal(sourceArg(true,false),'--pattern')
  assert.equal(sourceArg(false,true),'--desktop')
  assert.equal(sourceArg(false,false),'--desktop')
})

const answer = 'm=video 9 UDP/TLS/RTP/SAVPF 102 97\r\na=recvonly\r\n' +
  'a=rtpmap:102 H264/90000\r\na=fmtp:102 packetization-mode=1;profile-level-id=42e01f\r\n'
const main = 'a=rtpmap:97 H264/90000\r\na=fmtp:97 profile-level-id=4d002a;packetization-mode=1\r\n'
test('Safari constrained baseline only, higher level and optional playout delay',()=>{
  assert.equal(negotiate(answer).pt,102)
  assert.equal(negotiate(answer).delay,false)
  assert.equal(negotiate(answer+main).pt,97)
  assert.equal(negotiate(answer+'a=extmap:6 http://www.webrtc.org/experiments/rtp-hdrext/playout-delay\r\n').delay,true)
})
test('reject candidate injection, wrong profile, packetization and unoffered payloads',()=>{
  for (const bad of [answer+'a=candidate:bad',answer.replace('42e0','6400'),answer.replace('mode=1','mode=0'),
    answer.replaceAll('102','107'),answer.replace('recvonly','sendrecv'),answer.replace('1f','0b')])
    assert.throws(()=>negotiate(bad))
})
test('bounded IPC supports fragmentation and coalescing',()=>{
  const results=[]
  const parse=parser((type,value)=>results.push(type+value))
  const b=Buffer.concat([packet('C'),packet('T{}')])
  for (const x of b.subarray(0,4)) parse(Buffer.of(x))
  parse(b.subarray(4))
  assert.deepEqual(results,['C','T{}'])
  assert.throws(()=>parse(Buffer.alloc(4,255)))
  assert.throws(()=>packet(Buffer.alloc(64001)))
})
test('high level payloads are opt-in and honor asymmetric level signaling',()=>{
  const fast=answer.replaceAll('102','106').replace('42e01f','42e033')
  assert.throws(()=>negotiate(fast))
  assert.equal(negotiate(fast,120).level,51)
  assert.equal(negotiate(answer.replace('42e01f','42e033'),120).level,31)
  assert.equal(negotiate(answer.replace('42e01f','42e033;level-asymmetry-allowed=1'),120).level,51)
})
