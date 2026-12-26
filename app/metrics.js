// Same interval arithmetic in Chromium on Windows and Android. A missing counter
// must remain unknown, including after a new track, a reset or a stale report.
const Metrics = (() => {
  function difference(now, before, key) {
    if (!now || !before || now.id !== before.id) return null
    const a=now[key], b=before[key]
    return Number.isFinite(a) && Number.isFinite(b) && a>=b ? a-b : null
  }
  function ratio(now, before, key, divisor='timestamp', scale=1000) {
    const d=difference(now,before,key), n=difference(now,before,divisor)
    return d===null || !n ? null : d*scale/n
  }
  function readTx(report, previous) {
    const rows = [...report.values()]
    const out = rows.find(s=>s.type==='outbound-rtp' && s.kind==='video')
    if (!out) return null
    const src = report.get(out.mediaSourceId)
    const pair = report.get(report.get(out.transportId)?.selectedCandidatePairId) ||
      rows.find(s=>s.type==='candidate-pair' && s.state==='succeeded' && s.nominated)
    const prior=previous?.out
    const data={
      capture:ratio(src,previous?.src,'frames'),
      fps:ratio(out,prior,'framesEncoded'),
      sent:ratio(out,prior,'framesSent'),
      mbps:ratio(out,prior,'bytesSent','timestamp',.008),
      rtt:pair?.currentRoundTripTime==null ? null : pair.currentRoundTripTime*1000,
      available:pair?.availableOutgoingBitrate == null ? null : pair.availableOutgoingBitrate/1e6,
      target:out.targetBitrate==null ? null : out.targetBitrate/1e6,
      encoder:out.encoderImplementation, hardware:out.powerEfficientEncoder,
      codec:report.get(out.codecId)?.mimeType?.split('/')[1],
      width:out.frameWidth,height:out.frameHeight,
      sourceWidth:src?.width,sourceHeight:src?.height,
      encodeMs:ratio(out,prior,'totalEncodeTime','framesEncoded'),
      queueMs:ratio(out,prior,'totalPacketSendDelay','packetsSent'),
      qp:ratio(out,prior,'qpSum','framesEncoded',1),
      quality:out.qualityLimitationReason,
      qualCpu:out.qualityLimitationDurations?.cpu,
      qualBw:out.qualityLimitationDurations?.bandwidth,
      keyframes:out.keyFramesEncoded,
      nack:out.nackCount, retransmit:out.retransmittedPacketsSent
    }
    return {out,src,data}
  }
  function readRx(report, video, previous) {
    const inp=[...report.values()].find(s=>s.type==='inbound-rtp' && s.kind==='video')
    if (!inp) return null
    const q=video.getVideoPlaybackQuality?.()
    const sample={...inp, shown:q ? q.totalVideoFrames-q.droppedVideoFrames : inp.framesRendered}
    const frames=difference(inp,previous,'framesDecoded')
    const mean=ratio(inp,previous,'totalInterFrameDelay','framesDecoded')
    const square=ratio(inp,previous,'totalSquaredInterFrameDelay','framesDecoded',1e6)
    const packets=difference(inp,previous,'packetsReceived')
    const lost=difference(inp,previous,'packetsLost')
    const data={
      decode:ratio(inp,previous,'framesDecoded'), shown:ratio(sample,previous,'shown'),
      width:inp.frameWidth,height:inp.frameHeight,
      codec:report.get(inp.codecId)?.mimeType?.split('/')[1],
      decoder:inp.decoderImplementation?.slice(0,128),
      hw:inp.powerEfficientDecoder==null ? null : inp.powerEfficientDecoder ? 1 : 0,
      decodeMs:ratio(inp,previous,'totalDecodeTime','framesDecoded'),
      jitterMs:inp.jitter == null ? null : inp.jitter*1000,
      bufferMs:ratio(inp,previous,'jitterBufferDelay','jitterBufferEmittedCount'),
      variationMs:frames>1 && square!=null && mean!=null ? Math.sqrt(Math.max(0,square-mean**2)) : null,
      lost:inp.packetsLost, loss:lost!=null && packets!=null && lost+packets>0 ? lost*100/(lost+packets) : null,
      dropped:inp.framesDropped, playerDrops:q?.droppedVideoFrames,
      freezes:inp.freezeCount, freezeMs:inp.totalFreezesDuration==null ? null : inp.totalFreezesDuration*1000
    }
    return {sample,data}
  }
  return {readTx,readRx}
})()
if (typeof module !== 'undefined') module.exports = Metrics
else globalThis.extendMetrics = Metrics
