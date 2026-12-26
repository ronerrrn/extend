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

test('H.264 codec preferences prioritize hardware MFT profiles and packetization-mode=1 ahead of OpenH264 42e0',()=>{
  const preferCodecs=vm.runInNewContext(code+'\npreferCodecs',{})
  const raw=[
    {mimeType:'video/VP8'},
    {mimeType:'video/rtx'},
    {mimeType:'video/H264',sdpFmtpLine:'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42001f'},
    {mimeType:'video/H264',sdpFmtpLine:'level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=42001f'},
    {mimeType:'video/H264',sdpFmtpLine:'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f'},
    {mimeType:'video/H264',sdpFmtpLine:'level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=42e01f'},
    {mimeType:'video/H264',sdpFmtpLine:'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f'},
    {mimeType:'video/H264',sdpFmtpLine:'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=640032'},
  ]
  const hw=preferCodecs(raw,false)
  assert.deepEqual(Array.from(hw.filter(c=>c.mimeType==='video/H264'),c=>c.sdpFmtpLine),[
    'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42001f',
    'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=4d001f',
    'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=640032',
    'level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=42e01f',
    'level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=42001f',
    'level-asymmetry-allowed=1;packetization-mode=0;profile-level-id=42e01f',
  ])
  assert.equal(hw.at(-2).mimeType,'video/VP8')
  assert.equal(hw.at(-1).mimeType,'video/rtx')
  const sw=preferCodecs(raw,true)
  assert.equal(sw[0].mimeType,'video/VP8')
})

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
