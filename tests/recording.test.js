const test=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs/promises')
const os=require('node:os')
const path=require('node:path')
const {recording}=require('../app/recording')
const {summary}=require('./phone-report')

test('opt-in recording allows numeric measurements only and drains in order',async t=>{
  const dir=await fs.mkdtemp(path.join(os.tmpdir(),'extend-'))
  assert.equal(recording(dir,'../out'),null)
  assert.equal(recording(dir,''),null)
  const stats=recording(dir,'test',assert.fail)
  t.after(async()=>{ await fs.unlink(stats.file); await fs.rmdir(dir) })
  stats.write('tx',{fps:25})
  stats.begin()
  stats.write('tx',{fps:50,encoder:'secret',sdp:'secret',code:'secret',mbps:Infinity})
  stats.write('rx',{shown:42,decoder:'secret',signature:'secret',width:'secret'})
  await stats.flush()
  const rows=(await fs.readFile(stats.file,'utf8')).trim().split('\n').map(line=>JSON.parse(line))
  assert.deepEqual(rows.map(({at,...r})=>r),[{run:1,kind:'tx',fps:50},{run:1,kind:'rx',shown:42}])
})

test('report excludes warmup and uses counter deltas, preserving missing and reset values',()=>{
  const data=summary([0,8,10,12,70].map((s,i)=>({
    at:s*1000,kind:'rx',shown:i===2?40:50,freezes:i,bufferMs:i,lost:20-i
  })))
  assert.equal(data.shown,45)
  assert.equal(data.rxSamples,2)
  assert.equal(data.freezes,2)
  assert.equal(data.lost,null)
  assert.equal(data.playerDrops,null)
  assert.equal(data.bufferMsP95,3)
})

test('recording accepts strictly allowlisted codec, encoder, decoder and quality metadata',()=>{
  const {numericSample}=require('../app/recording')
  assert.deepEqual(numericSample('tx',{
    fps:59.5,codec:'H264',quality:'none',hardware:true,
    encoder:'MediaFoundationVideoEncodeAccelerator (NVIDIA H.264 Encoder MFT)',
    keyframes:3,qp:16
  }),{
    fps:59.5,keyframes:3,qp:16,codec:'H264',quality:'none',hw:1,
    encoder:'MediaFoundationVideoEncodeAccelerator (NVIDIA H.264 Encoder MFT)'
  })
  assert.deepEqual(numericSample('rx',{
    shown:59.5,codec:'H264',hw:1,decoder:'c2.qti.avc.decoder.low_latency',
    downstreamGaps:2,maxGapMs:61.2,eglMs:2.4
  }),{
    shown:59.5,downstreamGaps:2,maxGapMs:61.2,eglMs:2.4,codec:'H264',hw:1,
    decoder:'c2.qti.avc.decoder.low_latency'
  })
  assert.deepEqual(numericSample('system',{cpu:15.2,gpu:25,busy:9,hwMs:1.2,active:true}),
    {cpu:15.2,gpu:25,busy:9,hwMs:1.2,active:1})
})
