'use strict'
const { test }=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const path=require('node:path')
const vm=require('node:vm')

test('scroll target holds each still image without requesting frames and runs six return cycles',()=>{
  const html=fs.readFileSync(path.join(__dirname,'../../tests/resume.html'),'utf8')
  let now=1000,frame,timer
  const page={}, start={addEventListener(_,fn){this.run=fn}}, phase={}, detail={}
  vm.runInNewContext(html.match(/<script>([\s\S]*?)<\/script>/)[1],{
    document:{getElementById:id=>({page,start,phase,detail})[id],addEventListener(){}},
    performance:{now:()=>now},
    requestAnimationFrame:fn=>{assert.equal(frame,undefined);frame=fn},
    setTimeout:(fn,delay)=>{assert.equal(timer,undefined);timer={fn,delay}}
  })
  function render(elapsed,y) {
    now=1000+elapsed
    const next=frame
    frame=undefined
    next(now)
    assert.equal(page.scrollTop,y)
  }
  start.run()
  render(0,0)
  render(5000,3000)
  for(let i=0;i<6;i++) {
    const t=10000+i*10000
    render(t,i%2?3000:0)
    assert.equal(frame,undefined)
    assert.equal(timer.delay,5000)
    now+=5000
    timer.fn()
    timer=undefined
    render(t+5000,i%2?3000:0)
    render(t+7500,1500)
  }
  render(70000,0)
  assert.equal(start.disabled,false)
  assert.equal(frame,undefined)
  assert.equal(timer,undefined)
  start.run()
  assert.equal(start.disabled,true)
})
