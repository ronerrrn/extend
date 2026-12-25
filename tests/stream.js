// An opt-in hardware integration test. Installs nothing and always detaches on exit.
const { app, BrowserWindow } = require('electron')
const appDir = process.argv.includes('--portable') ? '../dist/Extend/resources/app/app' : '../app'
const { controller } = require(appDir+'/controller')
const { devices } = require('../app/display')
const { pattern, measure } = require('./probe')
require(appDir+'/runtime').configureStreaming(app.commandLine)
const fs = require('node:fs')
const path = require('node:path')
app.setPath('userData',path.resolve('.cache','stream-host'))
const wait = ms => new Promise(resolve=>setTimeout(resolve,ms))
let control, card, client
// Keep the test runner alive until the post-close display assertion has run.
app.on('window-all-closed',()=>{})
async function until(fn, timeout=10000) {
  const end = Date.now()+timeout
  do {
    if (await fn()) return
    await wait(200)
  } while (Date.now() < end)
  throw Error('Timed out: '+fn.toString())
}
function log(win,label) {
  win.webContents.on('console-message',event=>{
    if (event.level === 'error') console.log(label,event.message.replace(/#[A-Z2-9]{20}/g,''))
  })
}
async function run() {
  if ((await devices()).some(d=>d.vdd && d.active)) throw Error('Close Extend before the test')
  control = await controller(false)
  const { win } = control
  if (process.argv.includes('--preview')) win.showInactive()
  const desktop = code => win.webContents.executeJavaScript(code,true)
  log(win,'desktop')
  await until(()=>desktop('!$("#toggle").disabled'),34000)
  const res = process.argv.includes('--portrait') ? 3 : process.argv.includes('--software') ? 2 : 0
  await desktop('$("#resolution").selectedIndex='+res)
  await desktop('toggle()')
  console.log('Start',await desktop('[$("#display").textContent,$("#error").textContent]'))
  if (!control.server) throw Error('Server unavailable')
  await until(()=>desktop('$("#qr").complete && $("#qr").naturalWidth>0'))
  card = await pattern()
  await wait(400)
  const server = control.server
  const url = server.origin+'/#'+server.pair.code
  const legacy=process.argv.includes('--legacy-client')
  const record=app.commandLine.hasSwitch('record-stats')
  const fullReport=record && process.argv.includes('--long')
  if (legacy || process.argv.includes('--panel')) {
    if (!require('node:fs').existsSync('.cache')) fs.mkdirSync('.cache')
    // Minimize intentionally pauses telemetry. Keep the 75 s measurement
    // window off the desktop, test minimize/restore in the short run.
    if (!fullReport) win.showInactive()
    win.on('minimize',()=>console.log('Controller minimized'))
    win.on('restore',()=>console.log('Controller restored'))
    await desktop('$("#diagnostics").open=true')
  }
  if (process.argv.includes('--preview')) {
    await wait(300); const preview = await win.webContents.capturePage()
    fs.writeFileSync('.cache/preview.png',preview.toPNG())
  }
  const r = card.getBounds()
  client = new BrowserWindow({
    x:r.x+15, y:r.y+10, width:350, height:180, frame:false,
    show:false, skipTaskbar:true, focusable:false,
    webPreferences: { partition:'phone-test',backgroundThrottling:false }
  })
  log(client,'client')
  let servedLegacy=false
  if (legacy) {
    // Load the actual v0.1 client. Signaling, auth, video and the host stay on the new version.
    const { net }=require('electron')
    const old=new Map(['client.js','receiver.js','index.html','phone.css'].map(name=>[
      server.origin+'/'+(name==='index.html'?'':name),fs.readFileSync('.cache/reference/phone/'+name)
    ]))
    client.webContents.session.protocol.handle('http',async request=>{
      const current=await net.fetch(request,{bypassCustomProtocolHandlers:true})
      if (!old.has(request.url)) return current
      if (request.url.endsWith('/client.js')) servedLegacy=true
      const headers=new Headers(current.headers)
      headers.delete('content-length')
      headers.delete('transfer-encoding')
      return new Response(old.get(request.url),{headers})
    })
  }
  const browser = code => client.webContents.executeJavaScript(code,true)
  await client.loadURL(url)
  client.showInactive()
  console.log('Receiver',await browser('[typeof RTCPeerConnection,window.isSecureContext,document.querySelector("#message").textContent]'))
  await until(()=>browser('document.body.classList.contains("live")'),16000)
  await wait(1800)
  const seconds = fullReport ? 75 : process.argv.includes('--long') ? 60 : 8
  const results = await browser('('+measure.toString()+')(document.querySelector("video"),'+seconds+')')
  console.log('WebRTC',results)
  console.log('Stats',await desktop('[document.querySelector("footer").innerText,$("#codec").title]'))
  if (legacy) {
    if (!server.inspecting || !servedLegacy || !await browser('typeof globalThis.extendMetrics==="undefined"'))
      throw Error('Expected legacy viewer without telemetry')
    console.log('Legacy client accepted optional diagnostics message')
  } else if (process.argv.includes('--panel')) {
    const data=await desktop('document.querySelector("#metrics").innerText')
    console.log(data)
    if (!/Декодирование\s+[\d.]+ FPS/.test(data) || !/CPU Extend\s+[\d.]+%/.test(data))
      throw Error('Missing local or receiver metrics')
    if (process.argv.includes('--preview'))
      fs.writeFileSync('.cache/panel.png',(await win.webContents.capturePage()).toPNG())
    if (record) {
      const file=await desktop('document.querySelector("#recording").textContent.split(" в ").at(-1)')
      const rows=fs.readFileSync(file,'utf8').trim().split(/\r?\n/).map(line=>JSON.parse(line))
      if (!rows.some(r=>r.kind==='rx' && r.shown>0) || !rows.some(r=>r.kind==='tx' && r.fps>0))
        throw Error('Missing recorded stream metrics')
      if (fullReport) {
        const report=require('./phone-report').summary(rows.filter(r=>r.run===1))
        console.log('60 s report',report)
        if (!(report.txSeconds>=57 && report.rxSeconds>=57 &&
              report.txMaxGapMs<=5000 && report.rxMaxGapMs<=5000))
          throw Error('Incomplete recording after warmup')
      }
      console.log('Recording verified')
    }
    await desktop('$("#diagnostics").open=false')
    await until(()=>!server.inspecting)
    await desktop('$("#diagnostics").open=true')
    await until(()=>server.inspecting)
    if (!fullReport) {
      win.minimize()
      await until(()=>!server.inspecting)
      win.restore()
      await until(()=>server.inspecting)
    }
    await desktop('$("#diagnostics").open=false')
  } else if (await browser('typeof globalThis.extendMetrics!=="undefined"')) {
    throw Error('Receiver metrics loaded while panel closed')
  }
  if (results.fps < 5 || results.invalid > 2) throw Error('Unexpected image')
  const id = server.peer.id
  server.drop()
  await until(()=>server.peer && server.peer.id!==id && server.peer.stage==='answered')
  await until(()=>browser('document.body.classList.contains("live")'))
  const after = await browser('('+measure.toString()+')(document.querySelector("video"),2)')
  console.log('Reconnect',after)
  if (after.fps < 5 || after.invalid > 2) throw Error('Reconnect failed')
  if (process.argv.includes('--preview')) {
    const image = await win.webContents.capturePage()
    fs.writeFileSync('.cache/connected.png',image.toPNG())
  }
  card.destroy()
  client.destroy()
  if (process.argv.includes('--close-window')) {
    win.close()
    await until(()=>win.isDestroyed(),25000)
  }
  else await desktop('toggle()')
  if ((await devices()).some(d=>d.vdd && d.active)) throw Error('VDD remained on')
  console.log('Stopped and detached')
}
async function finish(code) {
  try {
    if (card && !card.isDestroyed()) card.destroy()
    if (client && !client.isDestroyed()) client.destroy()
    await control?.stop()
  } catch(e) {
    console.error(e.message)
    code=1
  } finally { app.exit(code) }
}
app.whenReady().then(run).then(()=>finish(0)).catch(async e=>{
  console.error(e.message,control?.server?.peer?.stage)
  try {
    if (control && !control.win.isDestroyed()) console.log('Desktop:',await control.win.webContents.executeJavaScript('document.querySelector("#error").textContent'))
    if (client && !client.isDestroyed()) console.log('Receiver:',await client.webContents.executeJavaScript('document.querySelector("#message").textContent'))
  } finally { finish(1) }
})
setTimeout(()=>finish(2),process.argv.includes('--long') ? 125000 : 65000)

