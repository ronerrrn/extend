const { execFileSync } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')

if (process.platform !== 'win32' || process.arch !== 'x64') {
  throw Error('Windows x64 required')
}

const root = path.resolve(__dirname, '..')
process.chdir(root)

const pkg = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'))
const build = path.join(root, 'build')
const media = path.join(root, 'experiments/native-media')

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
// Always package a fresh tree. Never include old session data from a portable build.
const stage = fs.mkdtempSync(path.join(build, 'install-'))
try {
  const run = script => execFileSync(process.execPath, [script, stage], {cwd:root,windowsHide:true,stdio:'inherit'})
  run(path.join(__dirname, 'portable.js'))
  fs.renameSync(path.join(stage, 'Extend.exe'), path.join(stage, 'Extend-Compatibility.exe'))
  run(path.join(media, 'pack-window.cjs'))
  if (!fs.readFileSync(path.join(stage, 'README.md'), 'utf8').includes('/download/v'+pkg.version+'/Extend-Setup.exe')) {
    throw Error('Download links do not match this installer')
  }
  execFileSync(path.join(stage, 'Extend.exe'), ['--check'], {cwd:stage,windowsHide:true,timeout:30000})
  execFileSync(iscc, ['/Qp', `/DMyAppVersion=${pkg.version}`, `/DStageDir=${stage}`, issPath], {stdio:'inherit'})
} finally {
  if (path.dirname(stage) === build && path.basename(stage).startsWith('install-')) {
    fs.rmSync(stage, {recursive:true,force:true,maxRetries:3})
  }
}

const outputExe = path.join(root, 'dist', 'Extend-Setup.exe')
if (!fs.existsSync(outputExe)) {
  throw Error('Expected installer not produced: ' + outputExe)
}
const sizeMb = (fs.statSync(outputExe).size / (1024 * 1024)).toFixed(1)
console.log(`${outputExe} (${sizeMb} MB)`)
