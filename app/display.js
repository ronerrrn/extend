const execFile = require('node:util').promisify(require('node:child_process').execFile)
const path = require('node:path')
const { screen, desktopCapturer } = require('electron')

async function devices(...args) {
  try {
    const exe = path.join(__dirname, '../build/display.exe')
    const { stdout } = await execFile(exe, args.map(String), { windowsHide:true, timeout:10000 })
    return JSON.parse(stdout)
  } catch (e) {
    throw Error(e.stderr?.trim() || e.message)
  }
}

async function locate(displays) {
  displays ??= await devices()
  const virtual = displays.filter(d => d.vdd)
  const target = virtual[0]
  if (virtual.length !== 1 || !target.active || target.primary ||
      !target.monitor.includes('#MTT1337#') || !displays.some(d => d.active && !d.vdd && d.primary)) {
    throw Error('Нет отдельного экрана MttVDD. Проверьте драйвер и режим «Расширить».')
  }
  const all = screen.getAllDisplays()
  const matches = all.filter(d => {
    const r = screen.dipToScreenRect(null, d.bounds)
    return ['x','y','width','height'].every(k => Math.abs(r[k] - target[k]) <= 1)
  })
  if (matches.length !== 1 || matches[0].id === screen.getPrimaryDisplay().id ||
      all.length !== displays.filter(d => d.active).length) {
    throw Error('Windows и Chromium пока не согласовали расположение дисплеев.')
  }
  return { ...target, display: matches[0] }
}

function bindCapture(win, expected) {
  const wc = win.webContents
  wc.session.setDisplayMediaRequestHandler(async (request, callback) => {
    let source
    try {
      if (!request.videoRequested || request.audioRequested || request.frame !== wc.mainFrame) throw Error('Capture denied')
      const sources = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: 0, height: 0 } })
      const { display } = await locate()
      if (display.id !== expected()) throw Error('Display changed')
      const candidates = sources.filter(s => s.display_id === String(display.id))
      if (candidates.length !== 1) throw Error('No unique DesktopCapturerSource for MttVDD')
      source = candidates[0]
    } catch (e) { console.error(e.message) }
    callback(source ? { video: source } : {})
  })
}
module.exports = { devices, locate, bindCapture }
