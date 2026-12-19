import { sha256 } from './sha.js'

// No frame callback, canvas, image copies or polling unless the desktop explicitly subscribes.
export function diagnostics(receiver, socket, id, key) {
  let timer, previous, subscription=0, generation=0, resume
  function stop(){
    generation++
    clearTimeout(timer)
    previous=null
  }
  function visibility() {
    stop()
    if (!document.hidden) resume?.()
  }
  document.addEventListener('visibilitychange',visibility)
  socket.addEventListener('close',()=>{
    stop()
    document.removeEventListener('visibilitychange',visibility)
  },{once:true})
  return ({seq,signature,active})=>{
    if (!Number.isSafeInteger(seq) || seq<=subscription || typeof active!=='boolean' ||
        sha256.hmac(key,'diagnostics:'+id+':'+seq+':'+active)!==signature) return
    stop()
    subscription=seq
    resume=null
    if (!active) return
    let sample=0
    async function read(version){
      const pc=receiver.pc
      const currentPeer=()=>pc && receiver.pc===pc && version===generation && socket.readyState===WebSocket.OPEN
      if (!currentPeer()) return
      try {
        // Keep the extra module out of the initial page load and skip stale
        // telemetry while the signaling channel is congested.
        if (!globalThis.extendMetrics) await import('./metrics.js')
        if (!currentPeer()) return
        const stats=await pc.getStats()
        if (!currentPeer()) return
        const current=globalThis.extendMetrics.readRx(stats,receiver.video,previous)
        if (current && !socket.bufferedAmount) {
          previous=current.sample
          const body=JSON.stringify(current.data)
          sample++
          const signature=sha256.hmac(key,'metrics:'+id+':'+seq+':'+sample+':'+body)
          socket.send(JSON.stringify({type:'metrics',seq:sample,body,signature}))
        }
      } catch { /* Unsupported stats must never interrupt playback. */ }
      if (currentPeer()) timer=setTimeout(read,2000,version)
    }
    resume=()=>read(generation)
    if (!document.hidden) resume()
  }
}
