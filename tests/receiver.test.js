const test = require('node:test')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const fs = require('node:fs')
const {sha256}=require('js-sha256')
const {Feedback}=require('../app/feedback')

test('a hidden receiver stops polling and never delivers stale metrics',async()=>{
  const document=Object.assign(new EventTarget(),{hidden:false})
  const socket=Object.assign(new EventTarget(),{readyState:1,bufferedAmount:0})
  const packets=[], reads=[]
  socket.send=packet=>packets.push(JSON.parse(packet))
  const timers=new Set()
  const context={
    sha256, document, WebSocket:{OPEN:1},
    extendMetrics:{readRx:()=>({sample:{},data:{decode:50}})},
    setTimeout:fn=>{timers.add(fn);return fn}, clearTimeout:fn=>timers.delete(fn)
  }
  const moduleSource=fs.readFileSync(require.resolve('../phone/diagnostics'),'utf8')
    .replace(/^import .*$/m,'').replace('export function','function')
  const diagnostics=vm.runInNewContext(moduleSource+'\ndiagnostics',context)
  const receiver={pc:{getStats:()=>new Promise(resolve=>reads.push(resolve))}}
  const subscribe=diagnostics(receiver,socket,'session','key')
  const feedback=new Feedback('key','session')
  const request=feedback.subscribe(true)
  subscribe({...request,signature:'invalid'})
  assert.equal(reads.length,0)
  subscribe(request)
  assert.equal(reads.length,1)
  document.hidden=true
  document.dispatchEvent(new Event('visibilitychange'))
  const finishRead=async()=>{
    reads.shift()({})
    await new Promise(resolve=>setImmediate(resolve))
  }
  await finishRead()
  assert.equal(packets.length,0)
  assert.equal(timers.size,0)
  document.hidden=false
  document.dispatchEvent(new Event('visibilitychange'))
  await finishRead()
  assert.deepEqual(feedback.accept(packets[0]),{decode:50})
  assert.equal(timers.size,1)
  subscribe(feedback.subscribe(false))
  assert.equal(timers.size,0)
  socket.dispatchEvent(new Event('close'))
  document.dispatchEvent(new Event('visibilitychange'))
  assert.equal(reads.length,0)
})
