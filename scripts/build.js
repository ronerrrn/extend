const { execFileSync } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')
if (process.platform !== 'win32' || process.arch !== 'x64') throw Error('Windows x64 required')
process.chdir(path.join(__dirname, '..'))
fs.mkdirSync('build', { recursive: true })
const csc = path.join(process.env.SystemRoot, 'Microsoft.NET/Framework64/v4.0.30319/csc.exe')
execFileSync(csc, ['/nologo','/platform:x64','/optimize+', '/r:System.Web.Extensions.dll',
  '/out:' + path.resolve('build/display.exe'), path.resolve('native/Display.cs')], { stdio: 'inherit' })
execFileSync(csc, ['/nologo','/platform:x64','/optimize+', '/r:System.Web.Extensions.dll',
  '/out:' + path.resolve('build/gpu.exe'), path.resolve('native/Gpu.cs')], { stdio: 'inherit' })

