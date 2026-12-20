const { execFileSync } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')

if (process.platform !== 'win32' || process.arch !== 'x64') {
  throw Error('Windows x64 required')
}

const root = path.resolve(__dirname, '..')
process.chdir(root)

const pkg = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'))
const distApp = path.join(root, 'dist', 'Extend', 'Extend.exe')
if (!fs.existsSync(distApp)) {
  throw Error('dist/Extend/Extend.exe not found. Run "npm run portable" first.')
}

const candidates = [
  process.env.ISCC_PATH,
  path.join(process.env.LOCALAPPDATA || '', 'Programs', 'Inno Setup 6', 'ISCC.exe'),
  'C:\\Program Files (x86)\\Inno Setup 6\\ISCC.exe',
  'C:\\Program Files\\Inno Setup 6\\ISCC.exe',
].filter(Boolean)

const iscc = candidates.find(p => fs.existsSync(p))
if (!iscc) {
  throw Error(
    'Inno Setup 6 (ISCC.exe) not found. Install via "winget install --id JRSoftware.InnoSetup --scope user" or set ISCC_PATH.'
  )
}

const issPath = path.join(__dirname, 'installer.iss')
execFileSync(iscc, [`/DMyAppVersion=${pkg.version}`, issPath], { stdio: 'inherit' })

const outputExe = path.join(root, 'dist', 'Extend-Setup.exe')
if (!fs.existsSync(outputExe)) {
  throw Error('Expected installer not produced: ' + outputExe)
}
const sizeMb = (fs.statSync(outputExe).size / (1024 * 1024)).toFixed(1)
console.log(`${outputExe} (${sizeMb} MB)`)
