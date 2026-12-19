const { app } = require('electron')
const { spawn } = require('node:child_process')
const { createInterface } = require('node:readline')
const path = require('node:path')
const threads = require('node:os').cpus().length

function monitorResources(report) {
  let prev, gpu, running = true
  const probe = spawn(path.join(__dirname,'../build/gpu.exe'),[],{
    windowsHide:true,stdio:['pipe','pipe','ignore']
  })
  let ready = true
  probe.on('error',()=>{ready=false})
  probe.on('exit',()=>{ready=false;gpu=undefined})
  probe.stdin.on('error',()=>{ready=false})
  createInterface({input:probe.stdout}).on('line',line=>{
    try { gpu=JSON.parse(line) } catch { gpu=undefined }
    ready=true
  })
  function sample() {
    const procs=app.getAppMetrics()
    const time=performance.now()
    const totals=new Map(procs.map(p=>[p.pid,p.cpu.cumulativeCPUUsage]))
    let cpu=0, gpuProcess=0
    for (const p of procs) {
      if (p.type==='GPU') gpuProcess=p.pid
      const prior=prev?.totals.get(p.pid)
      if (prior!=null && totals.get(p.pid)>=prior) cpu+=totals.get(p.pid)-prior
    }
    if (prev && running) report({cpu:cpu*100000/(time-prev.time)/threads,...gpu})
    prev={totals,time}
    if (ready && !probe.stdin.destroyed) {
      ready=false
      probe.stdin.write(gpuProcess+'\n')
    }
  }
  sample()
  const timer=setInterval(sample,2000)
  return () => {
    running=false
    clearInterval(timer)
    probe.stdin.end()
  }
}
module.exports={monitorResources}
