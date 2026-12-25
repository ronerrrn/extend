// Simple directory distribution. Do not fetch anything or run the driver installer.
const fs = require('node:fs')
const path = require('node:path')
const root = path.resolve(__dirname,'..')
process.chdir(root)
const output = path.join(root,'dist','Extend')
const app = path.join(output,'resources','app')
const runtime = path.dirname(require('electron'))
const copy = (src,dest) => fs.cpSync(src,dest,{ recursive:true })
fs.mkdirSync(app,{recursive:true})
for (const name of fs.readdirSync(runtime)) {
  if (name === 'resources') continue
  copy(path.join(runtime,name),path.join(output,name === 'electron.exe' ? 'Extend.exe' : name))
}
for (const src of ['package.json','app','phone','build/display.exe','build/gpu.exe']) copy(src,path.join(app,src))
for (const name of ['ws','qrcode-generator','js-sha256']) {
  const dir = 'node_modules/'+name
  for (const file of fs.readdirSync(dir)) {
    if (['.github','test','experiment','src','web-test-runner.config.mjs','playwright.config.mjs','rollup.config.mjs'].includes(file)) continue
    copy(path.join(dir,file),path.join(app,dir,file))
  }
}
for (const file of ['scripts/install.ps1','tests/latency.html','tests/pattern.html','tests/phone-report.js','docs/BENCHMARKS.md','README.md','PERFORMANCE.md','THIRD_PARTY.md']) {
  if (fs.existsSync(file)) copy(file,path.join(output,file))
}
if (fs.existsSync('scripts/extend.ico')) copy('scripts/extend.ico',path.join(output,'Extend.ico'))
fs.writeFileSync(path.join(output,'Software.cmd'),'@echo off\r\nstart "" "%~dp0Extend.exe" --software\r\n')
console.log(path.join(output,'Extend.exe'))
