const test=require('node:test')
const assert=require('node:assert/strict')
const {Feedback}=require('../../app/feedback')
const {followViewer}=require('./follow.cjs')
const {randomBytes}=require('node:crypto')

test('follow only stable authenticated viewer orientation, rate limit changes and ignore video dimensions',()=>{
  const feedback=new Feedback(randomBytes(32),'test')
  const peer={feedback,connected:false}
  const actions=[]
  let time=0
  followViewer(peer,(value,p)=>{assert.equal(p,peer); actions.push(value);return true},()=>time)
  const sub=feedback.subscribe(true)
  let seq=0
  function report(flag,valid=true) {
    time+=2000
    feedback.last=0 // simulate arrival outside the standard 900 ms throttle
    const body=JSON.stringify({viewerPortrait:flag,width:720,height:1280,unknown:1})
    seq++
    const signature=feedback.sign('metrics',sub.seq,seq+':'+body)
    const result=feedback.accept({seq,body,signature:valid?signature:'0'.repeat(64)})
    if (valid) assert.deepEqual(result,{width:720,height:1280,...(peer.connected && (flag===0 || flag===1)?{viewerPortrait:flag}:{})})
    else assert.equal(result,null)
  }
  report(1);report(1)
  peer.connected=true
  report(undefined);report(undefined)
  report('1');report('1')
  report(1,false);report(1,false)
  report(0);report(1)
  assert.deepEqual(actions,[])
  report(1)
  assert.deepEqual(actions,[true])
  report(0);report(0)
  assert.deepEqual(actions,[true])
  report(0);report(0)
  assert.deepEqual(actions,[true,false])
})

test('follow retries a busy display and drops replayed or revoked reports',()=>{
  const feedback=new Feedback(randomBytes(32),'test')
  const peer={feedback,connected:true}
  let count=0
  followViewer(peer,()=>++count>1)
  const sub=feedback.subscribe(true)
  const body=JSON.stringify({viewerPortrait:1})
  function send(seq) {
    feedback.last=0
    feedback.accept({body,seq,signature:feedback.sign('metrics',sub.seq,seq+':'+body)})
  }
  send(1);send(1)
  assert.equal(count,0)
  send(2);send(3);send(4)
  assert.equal(count,2)
  feedback.subscribe(false)
  send(5)
  assert.equal(count,2)
})
