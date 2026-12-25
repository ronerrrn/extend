const { app, dialog } = require('electron')
const { controller } = require('./controller')
app.setName('Extend')
require('./runtime').configureStreaming(app.commandLine)
if (!app.requestSingleInstanceLock()) app.quit()
else {
  let main
  app.on('second-instance',()=>{
    if (main && !main.isDestroyed()) {
      if (main.isMinimized()) main.restore()
      main.show()
      main.focus()
    }
  })
  app.whenReady().then(async()=>{
    main = (await controller()).win
  }).catch(async e=>{ await dialog.showMessageBox({type:'error',title:'Extend',message:e.message}); app.quit() })
  app.on('window-all-closed',()=>app.quit())
}
