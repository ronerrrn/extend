const { app, BrowserWindow, ipcMain, screen, shell, dialog, powerMonitor } = require('electron')
const { devices, locate, bindCapture } = require('./display')
const { interfaces } = require('./lan')
const { LocalServer } = require('./server')
const { monitorResources } = require('./resources')
const path = require('node:path')
const { recording } = require('./recording')
const { displayState, serialQueue } = require('./display-state')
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
  const emit = data => { if (!wc.isDestroyed() && !wc.isCrashed()) wc.send('event',data) }
  const stats=recording(path.join(app.getPath('userData'),'diagnostics'),
    app.commandLine.getSwitchValue('record-stats'),()=>emit({type:'recordingError'}))
  const screens=displayState(app.getPath('userData'),devices)
  const enqueue=serialQueue()
  let server, active, nic, closing=false, closed=false, release
  // Don't convert a timeout or denied adapter query into "no network".
  const networks = interfaces().catch(()=>null)
  let generation = 0
  // Resolve only after the previous instance's display transaction has been checked.
  const recovered=enqueue(()=>screens.restore(true)).then(()=>null,e=>e)
  let panelOpen = false, stopProbe
  let recordingActive=false
  function updateRecording() {
    const enabled=!!(stats && server?.peer?.connected && server.inspecting)
    if (enabled && !recordingActive) stats.begin()
    recordingActive=enabled
  }
  function updateInspection() {
    const enabled = !!(panelOpen && server && !win.isDestroyed() && !win.isMinimized())
    server?.inspect(enabled)
    updateRecording()
    if (enabled && !stopProbe) stopProbe=monitorResources(data=>{
      if (recordingActive) stats.write('system',data)
      emit({type:'resources',data})
    })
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
  function invalidate() {
    generation++
    active=null
    if (server) { server.close(); server=null }
    updateInspection()
  }
  function stop() {
    invalidate()
    return enqueue(async()=>{ await screens.restore(); await stats?.flush() })
  }
  function fail(message) {
    emit({type:'error',message})
    stop().catch(e=>emit({type:'error',message:e.message}))
  }
  bindCapture(win,()=>active?.display.id)
  handle('init',async()=>{
    const error=await recovered
    if (error) throw error
    const cards = await networks
    if (!cards) throw Error('Windows не вернула список сетевых адаптеров. Повторите запуск Extend.')
    const vdd = (await devices()).find(d=>d.vdd)
    return { recording:stats?.file, ips:cards.map(c=>c.address), display:vdd, software:process.argv.includes('--software') }
  })
  handle('attach',cfg=>enqueue(async()=>{
    const error=await recovered
    if (error) throw error
    if (closing || screens.owned) throw Error('Экран уже используется.')
    if (!['1920x1080','1600x900','1280x720','1080x1920','900x1600','720x1280'].includes(cfg.width+'x'+cfg.height)
      || ![30,60].includes(cfg.fps) || ![5,12,24].includes(cfg.mbps)) throw Error('Некорректный режим дисплея.')
    const token = ++generation
    try {
      nic = (await networks)?.find(c=>c.address === cfg.ip)
      if (!nic || token !== generation) throw Error('Нет физического подключения к локальной сети.')
      const list=await screens.attach(cfg)
      for (let i=0; i<20; ++i) {
        await wait(140)
        if (token !== generation) throw Error('Запуск отменён.')
        try {
          const current=await locate(i===0 ? list : undefined)
          if (token!==generation) throw Error('Запуск отменён.')
          active=current
          break
        } catch (e) { if (i===19 || token!==generation) throw e }
      }
      return { name:active.name, hz:active.hz }
    } catch (e) {
      await screens.restore()
      throw e
    }
  }))
  handle('listen',()=>enqueue(async()=>{
    if (closing || !active || server) throw Error('Нет доступного дисплея.')
    const next=new LocalServer(nic, signal=>{
      if (signal.type==='metrics' && recordingActive) stats.write('rx',signal.data)
      emit({type:'signal',signal})
    }, state=>{
      updateRecording()
      emit({type:'status',...state})
    })
    const token=generation
    try {
      await next.start()
      if (token!==generation) throw Error('Запуск отменён.')
      server=next
      updateInspection()
    } catch (e) {
      next.close()
      await screens.restore()
      throw e
    }
  }))
  handle('stop',stop)
  listen('report',(type,id,raw)=>{
    if (closing) {
      if (type === 'released') release?.()
      return
    }
    if (type==='stats') {
      if (recordingActive && id===server?.peer?.id) stats.write('tx',raw)
      return
    }
    if (type === 'ended') return fail('Захват остановлен Windows. Запустите экран снова.')
    try { server?.fromSender(type,id,raw) } catch(e) { fail(e.message) }
  })
  listen('reset',()=>server?.reset())
  listen('settings',()=>shell.openExternal('ms-settings:display').catch(()=>emit({type:'settingsError'})))
  listen('inspect',value=>{ panelOpen=value===true; updateInspection() })
  win.on('minimize',()=>{ emit({type:'paused',value:true}); updateInspection() })
  win.on('restore',()=>{ emit({type:'paused',value:false}); updateInspection() })
  let checking=false, dirty=false
  async function topology() {
    if (!active) return
    dirty=true
    if (checking) return
    checking=true
    while (dirty && active) {
      dirty=false
      const token=generation
      try {
        const current=await locate()
        if (token!==generation) continue
        if (current.display.id!==active.display.id || current.width!==active.width || current.height!==active.height)
          throw Error('Изменилась конфигурация дисплея. Запустите экран снова.')
        active=current
      } catch(e) { if (token===generation) fail(e.message) }
    }
    checking=false
  }
  const events=['display-removed','display-added','display-metrics-changed']
  for (const event of events) screen.on(event,topology)
  const lock=()=>{ if (active || screens.owned) fail('Сеанс завершён при блокировке Windows.'); else generation++ }
  powerMonitor.on('lock-screen',lock)

  async function shutdown() {
    if (closing) return
    closing=true
    const hadCapture=!!active
    invalidate()
    try {
      if (hadCapture && !wc.isDestroyed() && !wc.isCrashed()) {
        const released=new Promise(resolve=>{ release=resolve })
        emit({type:'release'})
        await Promise.race([released,wait(1500)])
      }
    } finally {
      try { await stop() }
      catch (e) {
        if (show) await dialog.showMessageBox({type:'error',title:'Extend',message:e.message})
        else console.error(e.message)
      }
      closed=true
      if (!win.isDestroyed()) win.destroy()
    }
  }
  const quit=e=>{
    if (closed) return
    e.preventDefault()
    shutdown()
  }
  app.on('before-quit',quit)
  wc.on('render-process-gone',shutdown)
  win.on('close',quit)
  win.on('closed',()=>{
    for (const event of events) screen.off(event,topology)
    powerMonitor.off('lock-screen',lock)
    app.off('before-quit',quit)
    shutdown()
  })
  await win.loadFile(path.join(__dirname,'index.html'))
  if (show) win.show()
  return { win, stop, get server() { return server } }
}
module.exports = { controller }
