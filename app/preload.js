const { contextBridge, ipcRenderer } = require('electron')
contextBridge.exposeInMainWorld('extend', {
  init: () => ipcRenderer.invoke('init'),
  attach: config => ipcRenderer.invoke('attach',config),
  listen: () => ipcRenderer.invoke('listen'),
  stop: () => ipcRenderer.invoke('stop'),
  reset: () => ipcRenderer.send('reset'),
  settings: () => ipcRenderer.send('settings'),
  report: (...args) => ipcRenderer.send('report',...args),
  events: handler => ipcRenderer.on('event',(_event,data)=>handler(data))
})
