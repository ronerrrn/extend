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

for (const end of ['stop','parent disconnect']) {
  test('window session, new invite, rotation and restoration after '+end,{timeout:10000},async t=>{
    const fs=require('node:fs/promises')
    const root=await fs.mkdtemp(path.join(__dirname,'../../build/window-test-'))
    const sub=path.join(root,'experiments/native-media')
    await fs.mkdir(sub,{recursive:true})
    await fs.mkdir(path.join(root,'app'))
    for(const f of ['host.cjs','orientation.cjs','window.cjs','bridge.cjs','record.cjs'])
      await fs.copyFile(path.join(__dirname,f),path.join(sub,f))
    await fs.copyFile(path.join(__dirname,'../../app/display-state.js'),path.join(root,'app/display-state.js'))
    const proc=spawn(process.execPath,[path.join(__dirname,'windows/session-fixture.cjs'),
      '--window','--desktop','--size=720','--fps=30','--mbps=5','--follow-phone','--ip=192.0.2.1'],
      {cwd:root,env:{...process.env,APPDATA:root},windowsHide:true,stdio:['pipe','pipe','ignore']})
    const done=new Promise(resolve=>proc.once('close',resolve))
    t.after(async()=>{
      if(proc.exitCode===null) proc.kill()
      await done
      await fs.rm(root,{recursive:true,force:true})
    })
    proc.stdin.on('error',()=>{})
    proc.stdin.write('open\n')
    let invites=0,turned=false
    const input=require('node:readline').createInterface({input:proc.stdout})
    for await(const line of input) {
      const {type,data}=JSON.parse(line)
      if(type==='screen') assert.ok(data.width===1280 && data.height===720)
      if(type==='invite') {
        assert.ok(typeof data.qr==='string' && data.qr.length>100)
        proc.stdin.write(++invites===1?'reset\n':'rotate\n')
      }
      if(type==='orientation') {
        turned=data===true
        if(end==='stop') proc.stdin.write('stop\n')
        else proc.stdin.end()
      }
    }
    assert.equal(await done,0)
    assert.equal(invites,2)
    assert.ok(turned)
    const files=await fs.readdir(path.join(root,'Extend'))
    assert.deepEqual(files,['placement.json'])
  })
}
