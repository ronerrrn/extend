const { app, BrowserWindow } = require('electron')
const { locate, bindCapture } = require('../app/display')
const path = require('node:path')

async function pattern() {
  const target = await locate()
  const win = new BrowserWindow({ ...target.display.bounds, frame: false, show: false,
    skipTaskbar: true, focusable: false, webPreferences: { backgroundThrottling: false } })
  await win.loadFile(path.join(__dirname,'pattern.html'))
  win.setBounds(target.display.bounds)
  win.showInactive()
  return win
}

// Read only the test markers. Date.now is shared by the pattern and the local test receiver.
async function measure(video, seconds) {
  await video.play()
  const canvas = document.createElement('canvas')
  canvas.width = 32
  canvas.height = 1
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  const delays = []
  let previous, frames = 0, invalid = 0
  const start = performance.now()
  return new Promise(resolve => {
    function sample() {
      const now = Date.now()
      ctx.drawImage(video,0,Math.floor(video.videoHeight/2),video.videoWidth,1,0,0,32,1)
      const data = ctx.getImageData(0,0,32,1).data
      if (data[4] > 170 && data[5] < 100 && data[121] > 140 && data[120] < 100) {
        let marker = 0
        for(let i=0;i<24;i++) if (data[4*(i+4)]>125) marker |= (1<<i)
        const delay = (now-marker)&0xffffff
        if (delay < 5000 && marker !== previous) delays.push(delay)
        previous = marker
      } else invalid++
      frames++
      const elapsed = (performance.now()-start)/1000
      if (elapsed < seconds) return video.requestVideoFrameCallback(sample)
      delays.sort((a,b)=>a-b)
      resolve({ width: video.videoWidth, height: video.videoHeight, frames, invalid,
        fps: +(delays.length/elapsed).toFixed(1), medianMs: delays[Math.floor(delays.length/2)],
        p95Ms: delays[Math.floor(delays.length*0.95)] })
    }
    video.requestVideoFrameCallback(sample)
  })
}

if (process.argv.some(arg => arg.endsWith('probe.js'))) {
  app.whenReady().then(async () => {
    const target = await locate()
    console.log('VDD', target.name, target.display.id, target.display.bounds)
    const test = await pattern()
    const host = new BrowserWindow({ show:false, webPreferences: {backgroundThrottling:false} })
    bindCapture(host, () => target.display.id)
    await host.loadFile(path.join(__dirname,'probe.html'))
    const report = await host.webContents.executeJavaScript(
      '('+measure.toString()+')(document.querySelector("video"),4)',true)
    console.log('Capture', report)
    test.destroy()
    app.exit(report.fps>0 ? 0 : 1)
  }).catch(e => { console.error(e); app.exit(1) })
  setTimeout(()=>app.exit(2),15000)
}
module.exports = { pattern, measure }


