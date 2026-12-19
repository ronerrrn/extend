const { test } = require('node:test')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const fs = require('node:fs')
const code = fs.readFileSync(require.resolve('../app/sender'),'utf8')

function setup() {
  const events=[], requests=[]
  const Sender=vm.runInNewContext(code+'\nSender',{
    clearTimeout,
    captureVirtual:cfg=>new Promise((resolve,reject)=>requests.push({cfg,resolve,reject}))
  })
  const sender=new Sender((...args)=>events.push(args),()=>{})
  return {sender,events,requests}
}

test('capture is lazy and a late track cannot outlive its receiver',async()=>{
  const {sender,events,requests}=setup()
  let stopped=0
  await sender.start({width:1920})
  assert.equal(requests.length,0)
  const joining=sender.signal({type:'join',id:'a'})
  assert.equal(requests[0].cfg.width,1920)
  await sender.signal({type:'leave',id:'a'})
  const next=sender.signal({type:'join',id:'b'})
  requests[0].resolve({stop(){stopped++}})
  await joining
  assert.equal(stopped,1)
  assert.equal(sender.id,'b')
  sender.stop()
  requests[1].reject(Error('capture stopped'))
  await next
  assert.deepEqual(events,[])
  assert.equal(sender.track,null)
  await sender.signal({type:'join',id:'c'})
  assert.equal(requests.length,2)
})

test('only the current peer can release a live track and repeated teardown is safe',async()=>{
  const {sender}=setup()
  let stops=0,closes=0
  sender.id='new'
  sender.track={stop(){stops++}}
  sender.pc={close(){closes++}}
  await sender.signal({type:'leave',id:'old'})
  assert.deepEqual([stops,closes],[0,0])
  await sender.signal({type:'leave',id:'new'})
  sender.stop()
  assert.deepEqual([stops,closes],[1,1])
})
