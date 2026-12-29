'use strict'
// Test-only child. Run against a temporary copy of host.cjs, never a desktop.
const path=require('node:path')
const {promisify}=require('node:util')
const dir=process.cwd()
const host=path.join(dir,'experiments/native-media')
const primary={primary:true,active:true,width:1920,height:1080,hz:144}
const vdd={active:false,vdd:true,id:'VDD',monitor:'#MTT1337#fixture',x:1920,y:0,hz:60,bpp:32}
function replace(name,exports) {
  const file=path.resolve(host,name)
  require.cache[file]={filename:file,loaded:true,exports}
}
const execFile=()=>{throw Error('unexpected child')}
execFile[promisify.custom]=async(file,args)=>{
  const [action,w,h]=args
  if (action==='--check-display') return {stdout:''}
  if (!file.endsWith('display.exe')) throw Error('unexpected helper')
  if (action==='on' || action==='restore') Object.assign(vdd,{active:true,width:+w,height:+h,orientation:Number(Number(w)<Number(h))})
  if (action==='off') vdd.active=false
  return {stdout:JSON.stringify([primary,vdd])}
}
require('node:child_process').execFile=execFile
replace('bridge.cjs',{
  interfaces:async()=>[{address:'192.0.2.1'}],
  nativeServer:(nic,config)=>{
    if (config.fps!==30 || config.mbps!==5 || typeof config.follow!=='function') throw Error('config')
    const server={
      start:async()=>{config.status({state:'waiting',url:'http://192.0.2.1',code:'test',until:Date.now()+60000})},
      inspect(){},drop(){},reset(){this.start()}
    }
    return {server,close:async()=>{}}
  }
})
replace('record.cjs',{record:()=>({setConnected(){},close:async()=>{}})})
process.on('exit',()=>{if(vdd.active)process.exitCode=9})
require(path.join(host,'host.cjs'))
