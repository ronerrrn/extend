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
    clearInterval(this.interval)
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
    const priority = this.config.software ? 'video/VP8' : 'video/H264'
    if (tx.setCodecPreferences) {
      tx.setCodecPreferences([...codecs.filter(c => c.mimeType === priority),
        ...codecs.filter(c => c.mimeType !== priority)])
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
    this.interval = setInterval(async () => {
      const stats = await pc.getStats()
      if (this.pc !== pc) return
      const values = Array.from(stats.values())
      const out = values.find(s => s.type === 'outbound-rtp' && s.kind === 'video')
      if (!out) return
      const pair = values.find(s => s.type === 'candidate-pair' && s.state === 'succeeded' && s.nominated)
      const codec = stats.get(out.codecId)?.mimeType?.split('/')[1]
      const dt = last ? (out.timestamp - last.timestamp)/1000 : 0
      if (dt > 0) this.info({
        fps: (out.framesEncoded - last.framesEncoded)/dt,
        mbps: (out.bytesSent-last.bytesSent)*8/dt/1e6,
        rtt: pair?.currentRoundTripTime == null ? null : pair.currentRoundTripTime*1000,
        encoder: out.encoderImplementation, hardware: out.powerEfficientEncoder, codec,
        width: out.frameWidth, height: out.frameHeight
      })
      last = out
    }, 1000)
  }
}
