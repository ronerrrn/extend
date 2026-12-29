'use strict'
// Standalone window or fresh installer staging folder. Rebuild only allowlisted binaries and sources. Never copy
// project caches, session files, SDK trees, environment files or Android assets.
const fs=require('node:fs')
const path=require('node:path')
const {execFileSync}=require('node:child_process')
const root=path.resolve(__dirname,'../..')
const out=process.argv[2] || path.join(root,'build/Extend-Native')
const runtime=path.join(out,'runtime')
const bin=path.join(root,'build/native/Release')
function copy(src,dst) {
  fs.mkdirSync(path.dirname(dst),{recursive:true})
  fs.copyFileSync(src,dst)
}
function group(dir,files,src=root) {
  for(const name of files) copy(path.join(src,dir,name),path.join(runtime,dir,name))
}
if (process.platform!=='win32' || process.arch!=='x64' || process.versions.electron) throw Error('Use Node x64 on Windows')
copy(path.join(bin,'Extend.exe'),path.join(out,'Extend.exe'))
copy(process.execPath,path.join(runtime,'node.exe'))
group('app',['server.js','lan.js','pairing.js','feedback.js','metrics.js','recording.js','display-state.js'])
group('phone',['index.html','phone.css','client.js','receiver.js','diagnostics.js'])
group('experiments/native-media',['host.cjs','bridge.cjs','record.cjs','orientation.cjs','follow.cjs','window.cjs'])
group('build',['display.exe'])
group('build/native/Release',['datachannel.dll','extend-media.exe','media-resources.exe'])
for(const [name,files] of Object.entries({
  'qrcode-generator':['dist/qrcode.js'],
  'js-sha256':['build/sha256.min.mjs','LICENSE.txt'],
  ws:['index.js','LICENSE']
})) {
  const pkg=require.resolve.paths(name).map(p=>path.join(p,name)).find(p=>fs.existsSync(path.join(p,'package.json')))
  if(!pkg || require(path.join(pkg,'package.json')).version!==require('../../package.json').dependencies[name]) throw Error(name+' version')
  if(name==='ws') files.push(...fs.readdirSync(path.join(pkg,'lib')).filter(n=>n.endsWith('.js')).map(n=>'lib/'+n))
  for(const f of ['package.json',...files])copy(path.join(pkg,f),path.join(runtime,'node_modules',name,f))
}
copy(path.join(root,'THIRD_PARTY.md'),path.join(out,'THIRD_PARTY.md'))
copy(path.join(root,'.cache/media-sdk/libdatachannel-v0.25.0-windows-x64/LICENSE'),path.join(out,'LICENSE-libdatachannel'))
const license=path.join(root,'.cache/media-sdk','node-'+process.version+'-LICENSE')
copy(license,path.join(out,'LICENSE-node'))
const nvHeader=fs.readFileSync(path.join(root,'.cache/media-sdk/nvEncodeAPI.h'),'utf8')
fs.writeFileSync(path.join(out,'LICENSE-nvEncodeAPI'),nvHeader.slice(0,nvHeader.indexOf('*/')+2))
copy(path.join(root,'README.md'),path.join(out,'README.md'))
for(const doc of ['README.md','REPORT.md','BENCHMARK.md'])copy(path.join(__dirname,doc),path.join(out,'experiments/native-media',doc))
execFileSync(path.join(runtime,'node.exe'),['-e',`
  for(const dep of ['qrcode-generator','ws','js-sha256/build/sha256.min.mjs']) {
    if(!require.resolve(dep).startsWith(process.cwd()+require('node:path').sep)) throw Error(dep)
  }
  require('./app/server.js')
  require('./experiments/native-media/bridge.cjs')
`],{cwd:runtime,windowsHide:true})
console.log(path.join(out,'Extend.exe'))
