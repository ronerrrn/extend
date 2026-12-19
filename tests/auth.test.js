const test = require('node:test')
const assert = require('node:assert/strict')
const { sha256 } = require('js-sha256')
const { Pairing } = require('../app/pairing')
const { onLan, lanOffer } = require('../app/lan')

test('expiry and malformed proofs fail closed', () => {
  const pair = new Pairing(), id = pair.challenge()
  assert.equal(pair.accept(id,'?'),false)
  pair.until = 0
  assert.equal(pair.accept(id,sha256.hmac(pair.code,'join:'+id)),false)
})
test('one-use code, replay protection, authenticated SDP and revocation', () => {
  const pair = new Pairing(), id = pair.challenge(), code = pair.code
  const proof = sha256.hmac(code,'join:'+id)
  assert.ok(pair.accept(id,proof))
  const id2 = pair.challenge()
  assert.ok(!pair.accept(id2,proof))
  assert.ok(!pair.accept(id2,sha256.hmac(code,'join:'+id2)))
  const key = sha256.hmac(code,'resume:'+id)
  assert.ok(pair.accept(id2,sha256.hmac(key,'join:'+id2)))
  const sig = sha256.hmac(key,'answer:'+id2+':payload')
  assert.ok(pair.verify(id2,'payload',sig))
  assert.ok(!pair.verify(id2,'other',sig))
  pair.reset()
  assert.ok(!pair.accept(id2,sha256.hmac(key,'join:'+id2)))
})
test('reject off-subnet, public, loopback and non-IP addresses',()=>{
  const nic = { address:'192.168.1.6',netmask:'255.255.255.0' }
  assert.ok(onLan(nic,'192.168.1.4'))
  for (const other of ['192.168.2.6','127.0.0.1','10.0.0.33','8.8.8.8','localhost','::1']) {
    assert.equal(onLan(nic,other),false)
  }
})
test('no external ICE candidates, no fallback to another interface',()=>{
  const bad = 'a=candidate:1 1 udp 10 10.1.1.1 22 typ host\r\n'
  const good = 'a=candidate:1 1 udp 10 192.168.1.6 44332 typ host\r\n'
  assert.throws(()=>lanOffer(bad,'192.168.1.6'))
  assert.ok(!lanOffer(bad+good,'192.168.1.6').includes('10.1.1.1'))
})
