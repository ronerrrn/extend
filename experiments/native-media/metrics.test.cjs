const test=require('node:test')
const assert=require('node:assert/strict')
const {clean}=require('./record.cjs')
const {summarize,session:full}=require('./summary.cjs')
test('requested rate, negotiated level and sender cap are distinct from measured fps',()=>{
  const tx=clean('tx',{fpsRequested:120,avcLevel:42,fpsLimit:120,fps:88,sdp:'invalid'})
  const rows=[{kind:'tx',at:0,...tx}]
  assert.equal(full(rows).fpsRequested,120)
  assert.equal(full(rows).avcLevel,42)
  assert.equal(full(rows).fpsLimit,120)
  assert.equal(summarize(rows,0).fps,88)
  assert.ok(!summarize(rows,0).issues.includes('requested fps limited by AVC level'))
  rows[0].fpsLimit=60
  rows[0].avcLevel=32
  assert.ok(summarize(rows,0).issues.includes('requested fps limited by AVC level'))
  assert.equal(full([]).avcLevel,null)
})
test('allowlisted numbers only, no raw IPC data in a recording',()=>{
  assert.deepEqual(clean('tx',{sdp:'invalid',fps:60,acquireMs:4.3319,submitMs:Infinity,renderGaps:44}),
    {fps:60,acquireMs:4.332,encoder:'NVENC',codec:'H264',hw:1})
  assert.deepEqual(clean('system',{ramMiB:100,process:'invalid',vramMiB:null}),{ramMiB:100})
})
test('warmup excluded, gaps summed, worst one-second p99 labeled, missing receiver flagged',()=>{
  const rows=Array.from({length:76},(_,i)=>({kind:'tx',at:i*1000,width:1920,height:1080,
    gapP99:i<10?100:i,over50:2,fps:60}))
  const result=summarize(rows)
  assert.equal(result.over50,120)
  assert.equal(result.worstSecond_gapP99,69)
  assert.deepEqual(result.issues,['incomplete rx','incomplete system'])
})
test('refreshes are separate from resumed images, missing latency stays unknown',()=>{
  const rows=[{at:0,kind:'tx',...clean('tx',{resumes:1,resumeMaxMs:5.7,repeats:2})},
              {at:1000,kind:'tx',...clean('tx',{resumes:2,resumeMaxMs:7.8,repeats:3})}]
  const window=summarize(rows,0)
  assert.equal(window.repeats,5)
  assert.equal(window.resumes,3)
  assert.equal(window.resumeMaxMs,7.8)
  assert.equal(summarize([{kind:'tx',at:0}],0).resumeMaxMs,undefined)
  assert.equal(clean('tx',{resumeMaxMs:Infinity}).resumeMaxMs,undefined)
})
test('a short peak or an idle interval cannot validate a sustained-rate run',()=>{
  const rows=[
    {at:0,kind:'rx',shown:1,dropped:3},
    {at:12000,kind:'tx',capture:0,fps:1,fpsLimit:60},
    {at:13000,kind:'tx',capture:144,fps:144,fpsLimit:60},
    {at:14000,kind:'rx',shown:119.38,dropped:7}
  ]
  const {session}=require('./summary.cjs')
  assert.equal(session(rows).shownPeak,119.38)
  assert.equal(session(rows).dropped,4)
  assert.equal(session(rows).noUpdateSamples,1)
  assert.ok(summarize(rows).issues.includes('nominal fps exceeded'))
  assert.ok(summarize(rows).issues.includes('interval without source updates'))
})
test('a preselected measurement window excludes the setup and keeps wall clock indices',()=>{
  const rows=Array.from({length:95},(_,i)=>({kind:'tx',at:i*1000,width:1920,height:1080,fps:i>=30 && i<90?60:1}))
  assert.equal(summarize(rows,30).fps,60)
  assert.ok(summarize(rows).fps<60)
})
