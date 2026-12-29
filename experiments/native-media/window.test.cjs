const test=require('node:test')
const assert=require('node:assert/strict')
const {EventEmitter}=require('node:events')
const {measurePing}=require('./window.cjs')
const {spawn}=require('node:child_process')
const path=require('node:path')

test('signaling RTT ignores heartbeat, unrelated and duplicate pong and detaches on stop',()=>{
  let t=10,last
  const ws=Object.assign(new EventEmitter(),{readyState:1,ping:buf=>{last=buf}})
  const values=[]
  const end=measurePing(ws,x=>values.push(x),()=>t)
  try {
    t+=7
    for (const data of [Buffer.alloc(0),Buffer.from('other'),last,last]) ws.emit('pong',data)
    assert.deepEqual(values,[7])
  } finally { end() }
  assert.equal(ws.listenerCount('pong'),0)
})
test('native window can query state without opening a session or leaking pairing material',async()=>{
  const proc=spawn(process.execPath,[path.join(__dirname,'host.cjs'),'--window','--probe'],{windowsHide:true})
  const done=new Promise(resolve=>proc.once('close',resolve))
  let reply=''
  proc.stdout.on('data',v=>{reply+=v})
  proc.stdin.on('error',()=>{})
  proc.stdin.write('open\n')
  assert.equal(await done,0)
  const {type,data}=JSON.parse(reply)
  assert.equal(type,'probe')
  assert.deepEqual(Object.keys(data).sort(),['active','available','ips','recovery'])
  assert.ok(Array.isArray(data.ips))
})
