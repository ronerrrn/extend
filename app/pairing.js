const { randomBytes, createHmac, timingSafeEqual } = require('node:crypto')
const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
const mac = (key, message) => createHmac('sha256',key).update(message).digest('hex')
function matches(expected, actual) {
  return typeof actual === 'string' && /^[a-f0-9]{64}$/.test(actual) &&
    timingSafeEqual(Buffer.from(expected,'hex'),Buffer.from(actual,'hex'))
}
class Pairing {
  constructor() { this.reset() }
  reset() {
    this.code = [...randomBytes(20)].map(b => alphabet[b&31]).join('')
    this.until = Date.now()+120000
    this.resume = null
  }
  challenge() { return randomBytes(24).toString('hex') }
  accept(id, proof) {
    const key = this.resume || (Date.now() < this.until && this.code)
    if (!key || !matches(mac(key,'join:'+id),proof)) return false
    this.resume = this.resume || mac(key,'resume:'+id)
    this.code = null
    this.until = 0
    return true
  }
  sign(id, sdp) { return mac(this.resume,'offer:'+id+':'+sdp) }
  verify(id, sdp, signature) {
    return !!this.resume && typeof sdp === 'string' && sdp.length < 64000 &&
      matches(mac(this.resume,'answer:'+id+':'+sdp),signature)
  }
}
module.exports = { Pairing }
