export class Receiver {
  constructor(video, state) {
    this.video = video
    this.state = state
  }
  close() {
    clearTimeout(this.timer)
    this.pc?.close()
    this.pc = null
    this.video.srcObject = null
  }
  async answer(sdp) {
    this.close()
    const pc = this.pc = new RTCPeerConnection({ iceServers: [], bundlePolicy: 'max-bundle' })
    pc.onconnectionstatechange = () => {
      if (this.pc !== pc) return
      clearTimeout(this.timer)
      if (pc.connectionState === 'failed') this.state('retry')
      if (pc.connectionState === 'disconnected') {
        this.timer = setTimeout(() => this.state('retry'), 3500)
      }
    }
    pc.ontrack = event => {
      if (event.track.kind !== 'video' || this.pc !== pc) return
      if ('jitterBufferTarget' in event.receiver) {
        try { event.receiver.jitterBufferTarget = 0 } catch {}
      }
      this.video.srcObject = new MediaStream([event.track])
      this.video.play().catch(() => this.state('tap'))
    }
    await pc.setRemoteDescription({ type: 'offer', sdp })
    await pc.setLocalDescription(await pc.createAnswer())
    // The phone initiates the checks towards the known LAN host.
    return pc.localDescription.sdp.replace(/^a=(?:candidate:.*|remote-candidates:.*|end-of-candidates)\r?\n/gm,'')
  }
}
