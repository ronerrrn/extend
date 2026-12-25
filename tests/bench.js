// Real display and real WebRTC. The sender runs in a separate Electron process tree.
const { app, contentTracing } = require('electron')
const { spawn } = require('node:child_process')
const os = require('node:os')
const path = require('node:path')
const fs = require('node:fs')
const { controller } = process.argv.includes('--reference')
  ? require('../.cache/reference/app/controller') : require('../app/controller')
const { devices, locate } = require('../app/display')
if (!process.argv.includes('--reference')) require('../app/runtime').configureStreaming(app.commandLine)
const wait = ms => new Promise(resolve=>setTimeout(resolve,ms))
const arg = key => process.argv.find(s=>s.startsWith('--'+key+'='))?.split('=')[1]
const label = arg('label') || 'run'
if (!/^[\w-]+$/.test(label)) throw Error('Invalid run name')
const cache = path.resolve('.cache')
fs.mkdirSync(cache,{recursive:true})
app.setPath('userData',path.join(cache,'bench-host'))
const file = path.join(cache,label+'.json')
const cpuCount = os.cpus().length
const results = []
const desktop = code => control.win.webContents.executeJavaScript(code,true)
let control, child, last, finishing = false
app.on('window-all-closed',()=>{})
function cpu() {
  const values = {}
  for (const p of app.getAppMetrics()) {
    values[p.type] = (values[p.type]||0) + p.cpu.cumulativeCPUUsage
  }
  return { values, time: performance.now() }
}
function load(a,b) {
  const divide = (b.time-a.time)*cpuCount/100000
  const byType = Object.fromEntries(Object.keys(a.values).map(k=>[k,Math.max(0,b.values[k]-a.values[k])/divide]))
  return { ...byType, total:Object.values(byType).reduce((x,y)=>x+y,0) }
}
async function hostStats() {
  const pc = sender.pc
  const s = Array.from((await pc.getStats()).values())
  const out = s.find(i=>i.type==='outbound-rtp' && i.kind==='video')
  const src = s.find(i=>i.type==='media-source' && i.kind==='video')
  const pair = s.find(i=>i.type==='candidate-pair' && i.nominated)
  return { out, src, rtt:pair?.currentRoundTripTime, available:pair?.availableOutgoingBitrate,
    settings:sender.track.getSettings() }
}
async function sample() {
  const stats = await desktop('('+hostStats.toString()+')()')
  // Do not store device identifiers, SDP or local addresses.
  const {width,height,frameRate} = stats.settings
  stats.settings = {width,height,frameRate}
  return { ...stats, cpu:cpu() }
}
const diff = (obj,ref,k)=>obj?.[k]-ref?.[k]
const round = x => Number.isFinite(x) ? +x.toFixed(2) : null
async function step(m) {
  if (m.error) throw Error(m.error)
  if (m.type==='unpaired') {
    const capturing=await desktop('Boolean(sender.track && sender.track.readyState==="live")')
    const initial=cpu()
    await wait(Number(arg('duration')||10)*1000)
    const usage=load(initial,cpu())
    const summary={capturing,cpu:round(usage.total)}
    console.log('unpaired',JSON.stringify(summary))
    fs.writeFileSync(file,JSON.stringify([{name:'unpaired',summary}],null,2))
    return finish(0)
  }
  if (m.type==='begin') {
    last = await sample()
    child.send({type:'measure'})
    return
  }
  if (m.type==='done') return finish(0)
  const end = await sample()
  const seconds = (end.out.timestamp-last.out.timestamp)/1000
  const delta = k=>diff(end.out,last.out,k)
  const encoded = delta('framesEncoded')
  const summary = {
    capture:diff(end.src,last.src,'frames')/seconds, encode:encoded/seconds, sent:delta('framesSent')/seconds,
    ...m.rx, mbps:delta('bytesSent')*8/1e6/seconds, encodeMs:delta('totalEncodeTime')*1000/encoded,
    txQueueMs:delta('totalPacketSendDelay')*1000/delta('packetsSent'), quality:end.out.qualityLimitationReason,
    qp:delta('qpSum')/encoded, rttMs:end.rtt*1000,
    cpu:load(last.cpu,end.cpu).total, ...load(last.cpu,end.cpu)
  }
  const numbers = Object.fromEntries(Object.entries(summary).map(([k,v])=>[k,typeof v==='string'?v:round(v)]))
  console.log(m.name, JSON.stringify(numbers))
  results.push({ name:m.name, summary:numbers, last, end, receive:m.raw })
  fs.writeFileSync(file,JSON.stringify(results,null,2))
  child.send({type:'next'})
}
async function run() {
  if ((await devices()).some(d=>d.vdd && d.active)) throw Error('Close Extend before the benchmark')
  control = await controller(false)
  const ready = Date.now()+34000
  while(!await desktop('!$("#toggle").disabled')) {
    if (Date.now()>ready) throw Error('No LAN interface')
    await wait(200)
  }
  await desktop('$("#resolution").selectedIndex='+ (process.argv.includes('--portrait') ? 3 : 0))
  if(arg('trial')) await desktop('('+trial.toString()+')('+JSON.stringify(arg('trial'))+')')
  await desktop('toggle()')
  if (!control.server) throw Error(await desktop('$("#error").textContent'))
  console.log('Host PID',process.pid,'CPU threads',cpuCount,'refresh',(await locate()).hz)
  const a=cpu()
  await wait(3000)
  console.log('Waiting CPU',JSON.stringify(load(a,cpu())))
  if (arg('trace')) await contentTracing.startRecording({
    included_categories:['webrtc','media','video_and_image_capture','disabled-by-default-webrtc','gpu']
  })
  const viewer = path.join(__dirname,'workload.js')
  child = spawn(process.execPath,[viewer],{stdio:['ignore','inherit','inherit','ipc'],windowsHide:true})
  child.on('error',fail)
  child.on('message',m=>step(m).catch(fail))
  child.on('exit',code=>{ if (!finishing) fail(Error('Viewer exited '+code)) })
  child.send({ origin:control.server.origin, code:control.server.pair.code,
    bounds:(await locate()).display.bounds, scenes:arg('scenes')||'static,move,scroll,video,pattern',
    duration:Number(arg('duration')||10), long:Number(arg('long')||0) })
}
async function finish(code) {
  if (finishing) return
  finishing=true
  try {
    if (child?.connected) child.send({type:'quit'})
    if (control?.server) await desktop('toggle()')
    if (arg('trace') && await contentTracing.getTraceBufferUsage().catch(()=>null))
      await contentTracing.stopRecording(path.join(cache,label+'.perfetto-trace'))
  } catch(e) { console.error(e.message); code=1 }
  finally { try { await control?.stop() } catch(e) { console.error(e.message); code=1 }; app.exit(code) }
}
function fail(e) { console.error(e.message); finish(1) }
setTimeout(()=>fail(Error('Timeout')), (Number(arg('long')||0)+Number(arg('duration')||10)*8+80)*1000)
app.whenReady().then(run).catch(fail)

// Bench-only overrides. The production renderer never sees these switches.
function trial(options) {
  const saved = navigator.mediaDevices.getDisplayMedia.bind(navigator.mediaDevices)
  navigator.mediaDevices.getDisplayMedia = constraints=>{
    if(options.includes('oversample')) constraints.video.frameRate={ideal:64,max:64}
    return saved(constraints)
  }
  const original=RTCPeerConnection.prototype.setRemoteDescription
  RTCPeerConnection.prototype.setRemoteDescription=function(desc){
    if (options.includes('startup')) desc.sdp=desc.sdp.replace(/^(a=fmtp:\d+ .*profile-level-id=[^\r\n]*)/gm,'$1;x-google-start-bitrate=10000')
    return original.call(this,desc)
  }
}
