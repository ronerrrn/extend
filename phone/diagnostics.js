import { sha256 } from './sha.js'
import './metrics.js'

// No frame callback, canvas, image copies or polling unless the desktop explicitly subscribes.
export function diagnostics(receiver, socket, id, key) {
  let timer, previous, subscription=0
  function stop(){
    clearTimeout(timer)
    previous=null
  }
  socket.addEventListener('close',stop,{once:true})
  return ({seq,signature,active})=>{
    if (!Number.isSafeInteger(seq) || seq<=subscription || typeof active!=='boolean' ||
        sha256.hmac(key,'diagnostics:'+id+':'+seq+':'+active)!==signature) return
    stop()
    subscription=seq
    if (!active) return
    let sample=0
    async function read(){
      const pc=receiver.pc
      if (!pc || socket.readyState!==WebSocket.OPEN || subscription!==seq) return
      try {
        const stats=await pc.getStats()
        if (receiver.pc!==pc || subscription!==seq || socket.readyState!==WebSocket.OPEN) return
        const current=globalThis.extendMetrics.readRx(stats,receiver.video,previous)
        if (current) {
          previous=current.sample
          const body=JSON.stringify(current.data)
          sample++
          const signature=sha256.hmac(key,'metrics:'+id+':'+seq+':'+sample+':'+body)
          socket.send(JSON.stringify({type:'metrics',seq:sample,body,signature}))
        }
      } catch { /* Unsupported stats must never interrupt playback. */ }
      if (subscription===seq && receiver.pc===pc) timer=setTimeout(read,2000)
    }
    read()
  }
}
