const { app, BrowserWindow, screen } = require('electron')
const fs = require('node:fs')
const path = require('node:path')
const { measure } = require('./probe')
const wait = ms => new Promise(resolve=>setTimeout(resolve,ms))
const cache = path.resolve('.cache')
app.setPath('userData',path.join(cache,'bench-receiver'))
let scene, client, mover, cfg, scenes, name, motion
const rx = code=>client.webContents.executeJavaScript(code,true)
const source = code=>scene.webContents.executeJavaScript(code,true)
function windowAt(bounds, partition) {
  return new BrowserWindow({ ...bounds, show:false, frame:false,skipTaskbar:true,focusable:false,
    webPreferences:{ partition,backgroundThrottling:false,contextIsolation:true,sandbox:true } })
}
async function init(m) {
  cfg=m
  await app.whenReady()
  scenes=m.scenes.split(',')
  const {x,y,width,height} = m.bounds
  scene=windowAt(m.bounds,'bench')
  await scene.loadFile(path.join(__dirname,'workload.html'))
  scene.setBounds(m.bounds)
  scene.showInactive()
  if (m.scenes==='unpaired') {
    await source('setScene("pattern")')
    await wait(2400)
    return process.send({type:'unpaired'})
  }
  if (scenes.includes('video')) {
    const file=path.join(cache,'motion18.webm')
    if (!fs.existsSync(file)) {
      const fixture=await source('recordClip()')
      fs.writeFileSync(file,Buffer.from(fixture))
    }
    await source('prepareClip()')
  }
  mover=windowAt({x:x+60,y:y+180,width:Math.floor(width*.44),height:Math.floor(height*.52)},'bench')
  await mover.loadFile(path.join(__dirname,'workload.html'),{hash:'text'})
  // Keep the receiver out of the captured area. A hidden video can be throttled to 1 Hz.
  const primary=screen.getPrimaryDisplay().workArea
  client=windowAt({x:primary.x+primary.width-242,y:primary.y+2,width:240,height:135},'bench-phone')
  client.setIgnoreMouseEvents(true)
  client.setOpacity(0.02)
  await client.loadURL(m.origin)
  client.showInactive()
  await rx('window.RTCPeerConnection=class extends RTCPeerConnection {constructor(...args){super(...args);window.peer=this}}; true')
  await rx('document.querySelector("input").value='+JSON.stringify(m.code)+'; document.querySelector("form").requestSubmit()')
  const deadline=Date.now()+15000
  while (!await rx('document.body.classList.contains("live")')) {
    if (Date.now()>deadline) throw Error('Receiver failed to start')
    await wait(150)
  }
  await next()
}
async function next() {
  clearInterval(motion)
  mover.hide()
  name=scenes.shift()
  if (!name) return process.send({type:'done'})
  const {x,y,width} = cfg.bounds
  await source('setScene('+JSON.stringify(name)+')')
  if (name==='move') {
    mover.showInactive()
    motion=setInterval(()=>mover.setPosition(x+Math.round(width*(.27+.25*Math.sin(performance.now()/470))),
      y+200+Math.round(45*Math.sin(performance.now()/340))),16)
  }
  await wait(2400)
  process.send({type:'begin'})
}
async function observe(ms) {
  const video=document.querySelector('video')
  const read=async()=>Array.from((await window.peer.getStats()).values()).find(x=>x.type==='inbound-rtp' && x.kind==='video')
  const a=await read()
  const q=video.getVideoPlaybackQuality()
  const times=[], pauses=[]
  let handle, last
  function frame(t,meta) {
    times.push(meta.presentationTime)
    if (last && meta.presentationTime-last.presentationTime>50) {
      // Only consecutive presentations can reliably identify a gap upstream.
      // Store deltas, never raw RTP timestamps or the image.
      const delta=key=>Number.isFinite(meta[key]-last[key])?Math.round(meta[key]-last[key]):null
      pauses.push({at:Date.now(),present:delta('presentationTime'),frames:delta('presentedFrames'),
        capture:delta('captureTime'),receive:delta('receiveTime'),
        rtpMs:delta('rtpTimestamp')==null?null:Math.round(((meta.rtpTimestamp-last.rtpTimestamp)>>>0)/90)})
    }
    last=meta
    handle=video.requestVideoFrameCallback(frame)
  }
  handle=video.requestVideoFrameCallback(frame)
  await new Promise(resolve=>setTimeout(resolve,ms))
  video.cancelVideoFrameCallback(handle)
  const b=await read()
  const z=video.getVideoPlaybackQuality()
  const seconds=(b.timestamp-a.timestamp)/1000
  const d=k=>b[k]-a[k]
  const gaps=times.slice(1).map((v,i)=>v-times[i]).sort((a,b)=>a-b)
  return {rx:{
    decode:d('framesDecoded')/seconds, present:(z.totalVideoFrames-q.totalVideoFrames-z.droppedVideoFrames+q.droppedVideoFrames)/seconds,
    callbacks:times.length/seconds, gap95:gaps[Math.floor(.95*gaps.length)],gap99:gaps[Math.floor(.99*gaps.length)],
    gapMax:gaps.at(-1), over50:gaps.filter(v=>v>50).length, drops:d('framesDropped'),
    freezes:d('freezeCount'),freezeMs:d('totalFreezesDuration')*1000,lost:d('packetsLost'),
    jitterMs:b.jitter*1000, bufferMs:1000*d('jitterBufferDelay')/d('jitterBufferEmittedCount'),
    decodeMs:1000*d('totalDecodeTime')/d('framesDecoded'),width:b.frameWidth,height:b.frameHeight
  }, raw:{a,b,pauses}}
}
async function run(m) {
  if (m.type==='quit') return app.exit()
  if (m.type==='next') return next()
  if (m.type!=='measure') return init(m)
  const secs=name==='pattern' && cfg.long ? cfg.long : cfg.duration
  const stats=rx('('+observe.toString()+')('+secs*1000+')')
  const stamps=name==='pattern' ? await rx('('+measure.toString()+')(document.querySelector("video"),'+secs+')') : {}
  const report=await stats
  if (name==='pattern') {
    const subframe=scene.webContents.mainFrame.frames[0]
    if (subframe) report.raw.sourceGaps=await subframe.executeJavaScript('window.sourceGaps')
  }
  Object.assign(report.rx,stamps)
  process.send({type:'result',name,...report})
}
process.on('message',m=>run(m).catch(e=>process.send({error:e.message})))
process.on('disconnect',()=>app.exit())
