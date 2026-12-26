const { createHmac, timingSafeEqual } = require('node:crypto')
const fields = ['decode','shown','width','height','decodeMs','jitterMs','bufferMs','variationMs',
  'lost','loss','dropped','renderGaps','downstreamGaps','maxGapMs','eglMs','playerDrops','freezes','freezeMs','hw']
const codecs = new Set(['H264','VP8','VP9','AV1','H265'])

// Only the already authenticated socket can report. Never forward arbitrary JSON to the renderer.
class Feedback {
  constructor(key,id) {
    this.key=key
    this.id=id
    this.seq=0
    this.active=false
    this.last=0
  }
  sign(kind,seq,body) {
    return createHmac('sha256',this.key).update([kind,this.id,seq,body].join(':')).digest('hex')
  }
  subscribe(active) {
    this.active=active
    this.seq++
    this.sample=0
    this.last=0
    return { type:'diagnostics',active,seq:this.seq,signature:this.sign('diagnostics',this.seq,active) }
  }
  accept(msg) {
    const {seq,body,signature}=msg
    if (!this.active || typeof body!=='string' || body.length>1500 || !Number.isSafeInteger(seq) ||
        seq<=this.sample || typeof signature!=='string' || !/^[0-9a-f]{64}$/.test(signature)) return null
    const now=Date.now()
    if (now-this.last<900) return null
    const expected=this.sign('metrics',this.seq,seq+':'+body)
    if (!timingSafeEqual(Buffer.from(signature),Buffer.from(expected))) return null
    this.sample=seq
    this.last=now
    const data=JSON.parse(body)
    if (!data || typeof data!=='object') return null
    const safe={}
    for (const k of fields) if (Number.isFinite(data[k]) && Math.abs(data[k])<1e12) safe[k]=data[k]
    if (typeof data.decoder==='string') safe.decoder=data.decoder.slice(0,128)
    if (typeof data.codec==='string' && codecs.has(data.codec)) safe.codec=data.codec
    return safe
  }
}
module.exports={Feedback}
