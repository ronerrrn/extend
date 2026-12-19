const { app, dialog } = require('electron')
const { controller } = require('./controller')
app.setName('Extend')
if (process.argv.includes('--software')) app.commandLine.appendSwitch('disable-accelerated-video-encode')
if (!app.requestSingleInstanceLock()) app.quit()
else {
  let main
  app.on('second-instance',()=>{
    if (main) {
      if (main.isMinimized()) main.restore()
      main.show()
      main.focus()
    }
  })
  app.whenReady().then(async()=>{
    main = (await controller()).win
  }).catch(e=>{ dialog.showErrorBox('Extend',e.message); app.quit() })
  app.on('window-all-closed',()=>app.quit())
}
