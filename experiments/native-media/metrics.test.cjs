const test=require('node:test')
const assert=require('node:assert/strict')
const {clean}=require('./record.cjs')
const {summarize}=require('./summary.cjs')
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
