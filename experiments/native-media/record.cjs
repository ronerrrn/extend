'use strict'
const { numericSample }=require('../../app/recording')
const fs=require('node:fs/promises')
const path=require('node:path')
const { spawn }=require('node:child_process')
const { createInterface }=require('node:readline')
const extra={
  tx:['acquireMs','submitMs','sendMs','gapP50','gapP95','gapP99','gapMax','over50',
      'coalesced','repeats','resumes','resumeMaxMs','retries','synthetic','fpsLimit','fpsRequested','avcLevel'],
  rx:['viewerPortrait'],
  system:['ramMiB','vramMiB']
}
function clean(kind,input) {
  const values=numericSample(kind,input)
  for (const k of extra[kind]) if (Number.isFinite(input?.[k]) && input[k]>=0 && input[k]<1e12)
    values[k]=Math.round(input[k]*1000)/1000
  if (kind==='tx') Object.assign(values,{encoder:'NVENC',codec:'H264',hw:1})
  return values
}

function record(dir,label,display,warn,rootPid=process.pid) {
  if (label && !/^[a-zA-Z0-9_-]{1,40}$/.test(label)) throw Error('label')
  const file=label && path.join(dir,label+'-'+Date.now()+'.jsonl')
  let pending=Promise.resolve(), count=0, queued=0, failed=false, run=0, connected=false
  function fail() { if (!failed) warn(); failed=true }
  function sample(kind,input) {
    if (!connected) return
    const values=clean(kind,input)
    display(kind,values)
    if (!file || failed) return
    if (queued>=16 || count>=100000) return fail()
    const line=JSON.stringify({run,at:Date.now(),kind,...values})+'\n'
    const first=++count===1
    queued++
    pending=pending.then(async()=>{
      if (!failed) await fs.appendFile(file,line,{flag:first?'wx':'a',mode:0o600})
    }).catch(fail).finally(()=>{queued--})
  }
  const proc=spawn(path.resolve(__dirname,'../../build/native/Release/media-resources.exe'),
    [String(rootPid),'28800'],{stdio:['ignore','pipe','ignore'],windowsHide:true})
  const lines=createInterface({input:proc.stdout})
  let stopped=false
  proc.on('error',warn)
  proc.on('exit',()=>{if (!stopped) warn()})
  lines.on('line',line=>{
    try {sample('system',JSON.parse(line))} catch {warn()}
  })
  return {file,sample,
    setConnected(value) {
      if (value && !connected) run++
      connected=value
    },
    async close() {
      stopped=true
      connected=false
      lines.close()
      proc.kill()
      await pending
    }
  }
}
module.exports={clean,record}
