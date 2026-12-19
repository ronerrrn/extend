const assert=require('node:assert/strict')
const test=require('node:test')
const {configureStreaming}=require('../app/runtime')

test('screen-share pacing has a control mode, respects existing trials and leaves software mode alone',()=>{
  function configure(...switches) {
    const added={}
    configureStreaming({
      hasSwitch:name=>switches.includes(name),
      appendSwitch:(name,value=true)=>{added[name]=value}
    })
    return added
  }
  assert.match(configure()['force-fieldtrials'],/^WebRTC-ProbingScreenshareBwe\//)
  assert.deepEqual(configure('default-pacing'),{})
  assert.deepEqual(configure('force-fieldtrials'),{})
  assert.deepEqual(configure('software'),{'disable-accelerated-video-encode':true})
})
