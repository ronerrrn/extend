const test = require('node:test')
const assert = require('node:assert/strict')
const {sha256}=require('js-sha256')
const {Feedback}=require('../app/feedback')

test('opt-in feedback binds to session, subscription and sequence, forwards only bounded fields',()=>{
  const feedback=new Feedback('key','id')
  const body=JSON.stringify({decode:50,loss:'<bad>',decoder:'hardware',arbitrary:true})
  const msg={seq:1,body,signature:sha256.hmac('key','metrics:id:1:1:'+body)}
  assert.equal(feedback.accept(msg),null)
  const request=feedback.subscribe(true)
  assert.equal(request.signature,sha256.hmac('key','diagnostics:id:1:true'))
  assert.equal(feedback.accept({...msg,body:'{}'}),null)
  assert.deepEqual(feedback.accept(msg),{decode:50,decoder:'hardware'})
  assert.equal(feedback.accept(msg),null)
  feedback.subscribe(false)
  feedback.subscribe(true)
  assert.equal(feedback.accept(msg),null)
})
