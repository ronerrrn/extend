// Prefer packetization-mode=1 and hardware MFT profiles (Baseline 4200, Main 4d00,
// High 6400/640c) ahead of Constrained Baseline 42e0 (OpenH264 software on Windows),
// while keeping 42e0 and all remaining codecs for Safari / browser / v0.3.0 clients.
function preferCodecs(codecs, software) {
  const priority = software ? 'video/VP8' : 'video/H264'
  const primary = codecs.filter(c => c.mimeType === priority)
  const rest = codecs.filter(c => c.mimeType !== priority)
  if (software) return [...primary, ...rest]
  const rank = codec => {
    const fmtp = (codec.sdpFmtpLine || '').toLowerCase()
    const pm = /(?:^|;)packetization-mode=0(?:;|$)/.test(fmtp) ? 10 : 0
    const id = fmtp.match(/profile-level-id=([0-9a-f]{4})/)?.[1] || ''
    const profile = id === '4200' ? 0 : id === '4d00' ? 1 : (id === '6400' || id === '640c') ? 2 : id === '42e0' ? 3 : 4
    return pm + profile
  }
  return [...primary.sort((a, b) => rank(a) - rank(b)), ...rest]
}

// Runs in the sandboxed desktop renderer. The main process owns signaling and auth.
class Sender {
  constructor(report, info) {
    this.report = report
    this.info = info
  }
  async start(config) {
    this.config = config
  }
  disconnect() {
    this.id = null
    clearTimeout(this.timer)
    this.pc?.close()
    this.pc = null
    this.track?.stop()
    this.track = null
    this.info(null)
  }
  stop() {
    this.config = null
    this.disconnect()
  }
  async signal({ type, id, sdp }) {
    if (type !== 'join' && id !== this.id) return
    if (type === 'leave') return this.disconnect()
    if (type === 'answer') return this.pc?.setRemoteDescription({ type, sdp })
    if (type !== 'join' || !this.config) return
    this.disconnect()
    this.id = id
    // Capture only while a paired receiver needs frames. A late permission
    // result must never leak a live track into the next connection.
    let track
    try { track = await captureVirtual(this.config) }
    catch (e) {
      if (this.id===id) this.report('ended')
      return
    }
    if (id!==this.id) { track.stop(); return }
    this.track=track
    track.onended=()=>{ if (this.id===id) this.report('ended') }
    const pc = this.pc = new RTCPeerConnection({ iceServers: [], bundlePolicy: 'max-bundle' })
    pc.onconnectionstatechange = () => {
      if (pc !== this.pc) return
      if (pc.connectionState === 'connected') this.report('connected', id)
      if (pc.connectionState === 'failed') this.report('fail', id)
    }
    const tx = pc.addTransceiver(this.track, {
      direction: 'sendonly', streams: [new MediaStream([this.track])],
      sendEncodings: [{ maxBitrate: this.config.mbps * 1000000, maxFramerate: this.config.fps }]
    })
    const params = tx.sender.getParameters()
    params.degradationPreference = 'maintain-resolution'
    await tx.sender.setParameters(params)
    const codecs = RTCRtpSender.getCapabilities('video').codecs
    if (tx.setCodecPreferences) {
      tx.setCodecPreferences(preferCodecs(codecs, this.config.software))
    }
    const gathered = new Promise(resolve => {
      const deadline = setTimeout(resolve, 2200)
      pc.onicegatheringstatechange = () => {
        if (pc.iceGatheringState === 'complete') { clearTimeout(deadline); resolve() }
      }
    })
    await pc.setLocalDescription(await pc.createOffer())
    await gathered
    if (this.pc !== pc) return
    this.report('offer', id, pc.localDescription.sdp)
    let last
    const poll=async()=>{
      if (this.pc!==pc) return
      try {
        if (!this.paused) {
          const current=Metrics.readTx(await pc.getStats(),last)
          if (this.pc!==pc) return
          if (current) { this.info(current.data); last=current }
        } else last=null
      } catch { /* Stats are optional and must not interrupt streaming. */ }
      if (this.pc===pc) this.timer=setTimeout(poll,1000)
    }
    poll()
  }
}
