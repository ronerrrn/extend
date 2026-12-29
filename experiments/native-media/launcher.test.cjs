'use strict'
const test = require('node:test')
const assert = require('node:assert/strict')
const {execFileSync,spawnSync} = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')

test('launcher selects WebRTC on encoder failure and only forwards the fixed software flag', {
  skip: process.platform !== 'win32'
}, t => {
  const build = path.resolve(__dirname,'../../build')
  const dir = fs.mkdtempSync(path.join(build,'launcher-'))
  t.after(() => fs.rmSync(dir,{recursive:true,force:true}))
  const launcher = path.join(dir,'Extend.exe')
  fs.copyFileSync(path.join(build,'native/Release/Extend.exe'),launcher)
  const stub = path.join(dir,'Stub.cs')
  fs.writeFileSync(stub,[
    'class Stub { static int Main(string[] args) {',
    ' if(args.Length==0)return 23;',
    ' if(args.Length!=1)return 1;',
    ' if(args[0]=="--check-encoder")return 5;',
    ' return args[0]=="--software"?24:1;',
    '} }'
  ].join('\n'))
  const compat = path.join(dir,'Extend-Compatibility.exe')
  execFileSync(path.join(process.env.SystemRoot,'Microsoft.NET/Framework64/v4.0.30319/csc.exe'),
    ['/nologo','/out:'+compat,stub],{windowsHide:true})
  const launch = (...args) => spawnSync(launcher,args,{cwd:dir,windowsHide:true,timeout:12000}).status
  assert.equal(launch(),23)
  const bin = path.join(dir,'runtime/build/native/Release')
  fs.mkdirSync(bin,{recursive:true})
  fs.copyFileSync(compat,path.join(bin,'extend-media.exe'))
  assert.equal(launch(),23)
  assert.equal(launch('--compat','--unexpected'),23)
  assert.equal(launch('--software','--unexpected'),24)
})
