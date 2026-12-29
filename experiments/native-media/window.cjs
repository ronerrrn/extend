'use strict'
const {createInterface}=require('node:readline')
const {fstatSync}=require('node:fs')

// Only the parent window's two inherited pipes. No listener, shell or file log.
function windowChannel(stop,control) {
  const input=process.stdin, output=process.stdout
  // On Windows fs.Stats.isFIFO() can be false even for a pipe (mode S_IFIFO).
  const isPipe=fd=>{
    const s=fstatSync(fd)
    return s.isFIFO() || (process.platform==='win32' && (s.mode & 0o170000)===0o010000)
  }
  if (input.isTTY || output.isTTY || !isPipe(0) || !isPipe(1))
    throw Error('private pipes required')
  const lines=createInterface({input})
  let ready=false
  const opened=new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(Error('timeout')),4000)
    lines.on('line',line=>{
      if (!ready && line==='open') {
        clearTimeout(timer)
        ready=true
        resolve()
      } else if (ready && ['stop','reset','rotate'].includes(line)) control(line)
      else stop()
    })
    lines.on('close',()=>{clearTimeout(timer);stop();reject(Error('closed'))})
    input.on('error',stop)
    output.on('error',stop)
  })
  return {opened,close(){lines.close();input.destroy()},send(type,data) {
    if (!ready || !output.writable) return
    if (output.writableLength>262144) return stop()
    output.write(JSON.stringify({type,data})+'\n')
  }}
}

// This is the signaling RTT. Never label it as media or glass-to-glass latency.
function measurePing(ws,onMeasurement,now=()=>performance.now()) {
  let seq=0,pending,start
  function ping() {
    if (ws.readyState!==1) return
    pending=Buffer.from('rtt'+(++seq))
    start=now()
    ws.ping(pending)
  }
  function pong(value) {
    if (pending && pending.equals(value)) {
      pending=null
      onMeasurement(Math.round(now()-start))
    }
  }
  ws.on('pong',pong)
  ping()
  const timer=setInterval(ping,3000)
  return ()=>{clearInterval(timer);ws.off('pong',pong)}
}
module.exports={windowChannel,measurePing}
