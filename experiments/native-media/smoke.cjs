'use strict'
// Real stock receiver + HMAC + ICE + DTLS-SRTP + decoder. Never captures a display.
const { chromium } = require('../../.cache/browser-tests/node_modules/playwright-core')
const { interfaces, nativeServer } = require('./bridge.cjs')
const { setTimeout: wait } = require('node:timers/promises')

function inspect() {
  const v=document.querySelector('video')
  if (!v.videoWidth || v.readyState<2) return
  const c=document.createElement('canvas')
  c.width=32; c.height=18
  const g=c.getContext('2d')
  g.drawImage(v,0,0,32,18)
  const a=g.getImageData(1,1,1,1).data, b=g.getImageData(30,16,1,1).data
  if (a[0]>180 && a[2]<80 && b[2]>180 && b[0]<80) return [v.videoWidth,v.videoHeight]
}

async function run() {
  const [nic] = await interfaces()
  if (!nic) throw Error()
  let connected=0, rx=0, browser
  const host=nativeServer(nic,{synthetic:true,info:console.log,
    status:({state})=>{console.log(state); if (state==='connected') connected++},
    sample:(kind,data)=>{if (kind==='rx' && data.decode > 0) rx++}})
  try {
    console.log('Launching isolated Chrome')
    browser=await chromium.launch({channel:'chrome',chromiumSandbox:true,headless:true,timeout:15000})
    const page=await browser.newPage()
    await host.server.start()
    host.server.inspect(true)
    await page.goto(host.server.origin,{timeout:10000})
    if (host.pid) throw Error()
    await page.evaluate(code=>{
      document.querySelector('input').value=code
      document.querySelector('form').requestSubmit()
    },host.server.pair.code)
    for (let round=1;round<=2;round++) {
      let picture
      for (let n=0;n<85;n++) {
        await wait(180)
        if (connected!==round || !rx) continue
        picture=await page.evaluate(inspect)
        if (picture) break
      }
      if (!picture) throw Error()
      console.log('Verified decoded pattern',round,picture)
      if (round===1) { rx=0; host.server.drop() }
    }
    host.server.reset()
    await wait(1200)
    if (host.pid || host.server.peer || host.server.pair.resume) throw Error()
  } finally {
    await host.close()
    await browser?.close()
  }
}
run().catch(()=>{console.error('Smoke failed');process.exitCode=1})
