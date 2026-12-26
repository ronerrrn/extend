const path = require('node:path')
const fs = require('node:fs/promises')

const keys = {
  tx:['capture','fps','sent','width','height','mbps','rtt','available','target','encodeMs','queueMs','qp','qualCpu','qualBw','keyframes','nack','retransmit'],
  rx:['decode','shown','width','height','decodeMs','jitterMs','bufferMs','variationMs','lost','loss','dropped','playerDrops','renderGaps','downstreamGaps','maxGapMs','eglMs','freezes','freezeMs'],
  system:['cpu','gpu','busy','hwMs']
}
const allowedCodecs = new Set(['H264','VP8','VP9','AV1','H265'])
const allowedQualities = new Set(['none','cpu','bandwidth','other'])
const safeEncoder = /^(?:MediaFoundationVideoEncodeAccelerator(?:\s*\([A-Za-z0-9 ._-]{1,64}\))?|OpenH264|libvpx|libaom|ExternalEncoder|SimulcastEncoderAdapter|NVENC|AMF|QuickSync|VideoToolbox)$/
const safeDecoder = /^(?:(?:c2|OMX)\.[A-Za-z0-9._-]{2,80}|libvpx|OpenH264|FFmpeg|dav1d|ExternalDecoder|MediaCodec|VideoDecoderFallback|VideoToolbox)$/i

// The recording never receives SDP, device identifiers, names, raw stats or
// connection events. Accept only finite numbers and strictly allowlisted codec/limitation tags.
function numericSample(kind,data) {
  const values={}
  for (const k of keys[kind]) {
    const n=data?.[k]
    if (Number.isFinite(n) && Math.abs(n)<1e12) values[k]=Math.round(n*1000)/1000
  }
  if (kind==='tx') {
    if (allowedCodecs.has(data?.codec)) values.codec=data.codec
    if (allowedQualities.has(data?.quality)) values.quality=data.quality
    if (typeof data?.hardware==='boolean') values.hw=data.hardware?1:0
    if (typeof data?.encoder==='string' && safeEncoder.test(data.encoder.trim())) values.encoder=data.encoder.trim()
  } else if (kind==='rx') {
    if (allowedCodecs.has(data?.codec)) values.codec=data.codec
    if (typeof data?.hw==='boolean') values.hw=data.hw?1:0
    else if (data?.hw===0 || data?.hw===1) values.hw=data.hw
    if (typeof data?.decoder==='string' && safeDecoder.test(data.decoder.trim())) values.decoder=data.decoder.trim()
  } else if (kind==='system') {
    if (typeof data?.active==='boolean') values.active=data.active?1:0
  }
  return values
}

function recording(directory, label, warn) {
  if (!label || !/^[a-z0-9_-]{1,40}$/i.test(label)) return null
  const file=path.join(directory,label+'-'+Date.now()+'.jsonl')
  let pending=Promise.resolve(), queued=0, lines=0, failed=false, run=0
  return {
    file,
    begin() { run++ },
    write(kind,data) {
      if (!run || failed || queued>=16 || lines>=10000) return
      const values=numericSample(kind,data)
      if (!Object.keys(values).length) return
      const row=JSON.stringify({run,at:Date.now(),kind,...values})+'\n'
      const first=++lines===1
      queued++
      pending=pending.then(async()=>{
        if (failed) return
        if (first) await fs.mkdir(directory,{recursive:true})
        await fs.appendFile(file,row,{flag:first?'wx':'a',mode:0o600})
      }).catch(()=>{ failed=true; warn() }).finally(()=>{ queued-- })
    },
    flush() { return pending }
  }
}

module.exports={recording,numericSample}
