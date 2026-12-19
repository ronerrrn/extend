const { app, BrowserWindow, ipcMain, screen, shell, dialog, powerMonitor } = require('electron')
const { devices, locate, bindCapture } = require('./display')
const { interfaces } = require('./lan')
const { LocalServer } = require('./server')
const { monitorResources } = require('./resources')
const path = require('node:path')
const fs = require('node:fs')
const wait = ms => new Promise(resolve => setTimeout(resolve,ms))

async function controller(show = true) {
  const win = new BrowserWindow({
    title: 'Extend', width: 900, height: 718, minWidth: 800, minHeight: 610,
    useContentSize:true, backgroundColor:'#101010', show:false, autoHideMenuBar:true,
    webPreferences: {
      preload:path.join(__dirname,'preload.js'), sandbox:true, contextIsolation:true,
      nodeIntegration:false, backgroundThrottling:false, partition:'extend-desktop'
    }
  })
  win.removeMenu()
  const wc = win.webContents
  wc.setWindowOpenHandler(()=>({action:'deny'}))
  wc.on('will-navigate',e=>e.preventDefault())
  const emit = data => { if (!wc.isDestroyed()) wc.send('event',data) }
  const positionFile = path.join(app.getPath('userData'),'placement.json')
  let server, active, nic, owned = false, attaching = false
  let networks = interfaces().catch(()=>[])
  let generation = 0
  let panelOpen = false, stopProbe
  function updateInspection() {
    const enabled = !!(panelOpen && server && !win.isDestroyed() && !win.isMinimized())
    server?.inspect(enabled)
    if (enabled && !stopProbe) stopProbe=monitorResources(data=>emit({type:'resources',data}))
    if (!enabled && stopProbe) { stopProbe(); stopProbe=null }
  }
  const checkSender = event => {
    if (event.sender !== wc || event.senderFrame !== wc.mainFrame) throw Error('Denied')
  }
  function handle(name, handler) {
    ipcMain.handle(name, (event,...args) => { checkSender(event); return handler(...args) })
  }
  function listen(name, handler) {
    ipcMain.on(name,(event,...args)=>{ if(event.sender === wc && event.senderFrame === wc.mainFrame) handler(...args) })
  }
  function stop() {
    generation++
    active = null
    if (server) { server.close(); server = null }
    updateInspection()
    if (owned) {
      const current = devices().find(d=>d.vdd && d.active)
      if (current) {
        try {
          fs.writeFileSync(positionFile,JSON.stringify({x:current.x,y:current.y,width:current.width,height:current.height}))
        } catch {}
        devices('off')
      }
      owned = false
    }
  }
  function fail(message) {
    emit({type:'error',message})
    try { stop() } catch(e) { emit({type:'error',message:e.message}) }
  }
  bindCapture(win,()=>active?.display.id)
  handle('init',async()=>{
    const cards = await networks
    const vdd = devices().find(d=>d.vdd)
    return { ips:cards.map(c=>c.address), display:vdd, software:process.argv.includes('--software') }
  })
  handle('attach',async cfg=>{
    if (attaching || owned) throw Error('Экран уже используется.')
    if (!['1920x1080','1600x900','1280x720','1080x1920','900x1600','720x1280'].includes(cfg.width+'x'+cfg.height)
      || ![30,60].includes(cfg.fps) || ![5,12,24].includes(cfg.mbps)) throw Error('Некорректный режим дисплея.')
    attaching = true
    const token = ++generation
    try {
      nic = (await networks).find(c=>c.address === cfg.ip)
      if (!nic || token !== generation) throw Error('Нет физического подключения к локальной сети.')
      const vdd = devices().find(d=>d.vdd)
      if (!vdd) throw Error('Установите Virtual Display Driver по инструкции в README.')
      if (vdd.primary || !vdd.monitor.includes('#MTT1337#')) throw Error('Проверьте MttVDD и основной экран.')
      let pos = []
      if (!vdd.active) {
        try {
          const saved = JSON.parse(fs.readFileSync(positionFile,'utf8'))
          if (saved.width===cfg.width && saved.height===cfg.height && [saved.x,saved.y].every(Number.isInteger))
            pos = [saved.x,saved.y]
        } catch {}
      }
      owned = true
      devices('on',cfg.width,cfg.height,...pos)
      for (let i=0; i<20; ++i) {
        await wait(140)
        if (token !== generation) throw Error('Запуск отменён.')
        try { active = locate(); break } catch (e) { if (i===19) throw e }
      }
      return { name:active.name, hz:active.hz }
    } catch (e) {
      if (owned) stop()
      throw e
    } finally { attaching = false }
  })
  handle('listen',async()=>{
    if (!active || server) throw Error('Нет доступного дисплея.')
    server = new LocalServer(nic, signal=>emit({type:'signal',signal}), state=>emit({type:'status',...state}))
    try { await server.start(); updateInspection() } catch(e) { stop(); throw e }
  })
  handle('stop',stop)
  let closing = false
  listen('report',(type,id,raw)=>{
    if (closing) {
      if (type === 'released') setTimeout(()=>{ if (!win.isDestroyed()) win.destroy() },220)
      return
    }
    if (type === 'ended') return fail('Захват остановлен Windows. Запустите экран снова.')
    try { server?.fromSender(type,id,raw) } catch(e) { fail(e.message) }
  })
  listen('reset',()=>server?.reset())
  listen('settings',()=>shell.openExternal('ms-settings:display'))
  listen('inspect',value=>{ panelOpen=value===true; updateInspection() })
  win.on('minimize',()=>{ emit({type:'paused',value:true}); updateInspection() })
  win.on('restore',()=>{ emit({type:'paused',value:false}); updateInspection() })
  function topology() {
    if (!active) return
    try {
      const current = locate()
      if (current.display.id !== active.display.id || current.width !== active.width || current.height !== active.height)
        throw Error('Изменилась конфигурация дисплея. Запустите экран снова.')
      active = current
    } catch(e) { fail(e.message) }
  }
  screen.on('display-removed',topology)
  screen.on('display-added',topology)
  screen.on('display-metrics-changed',topology)
  powerMonitor.on('lock-screen',()=>{ if (active) fail('Сеанс завершён при блокировке Windows.') })
  wc.on('render-process-gone',()=>win.destroy())
  win.on('close',e=>{
    if (!owned || wc.isDestroyed()) return
    e.preventDefault()
    if (closing) return
    closing = true
    // Drop the peer and wait for the renderer to release its capture track first.
    generation++
    active = null
    if (server) { server.close(); server = null }
    emit({type:'release'})
    setTimeout(()=>{ if (!win.isDestroyed()) win.destroy() },1500)
  })
  win.on('closed',()=>{
    try { stop() }
    catch (e) {
      if (show) dialog.showErrorBox('Extend','Проверьте виртуальный экран в параметрах Windows.\n'+e.message)
      else console.error(e.message)
    }
  })
  await win.loadFile(path.join(__dirname,'index.html'))
  if (show) win.show()
  return { win, stop, get server() { return server } }
}
module.exports = { controller }
