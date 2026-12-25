const test=require('node:test')
const assert=require('node:assert/strict')
const vm=require('node:vm')
const fs=require('node:fs')
const {sha256}=require('js-sha256')
const {Pairing}=require('../app/pairing')

function viewer(code) {
  const elements=new Map(), sockets=[], saved=[], answers=[]
  class Socket {
    constructor() { sockets.push(this) }
    send(text) { this.last=JSON.parse(text) }
    close() { this.closed=true }
    receive(msg) { return this.onmessage({data:JSON.stringify(msg)}) }
  }
  class Receiver {
    close() {}
    async answer(sdp) { answers.push(sdp); return 'answer' }
  }
  const context={
    Receiver, sha256, WebSocket:Socket, diagnostics:()=>()=>{},
    sessionStorage:{setItem:(_,key)=>saved.push(key), removeItem:()=>saved.length=0},
    location:{hash:'#'+code,host:'192.168.1.1:8787'},history:{replaceState(){}},
    window:new EventTarget(),
    document:Object.assign(new EventTarget(),{
      body:{classList:{remove(){},add(){}}},
      querySelector(selector) {
        if (!elements.has(selector)) elements.set(selector,{})
        return elements.get(selector)
      }
    }),
    setTimeout(){},clearTimeout(){}
  }
  const client=fs.readFileSync(require.resolve('../phone/client'),'utf8').replace(/^import .*$/gm,'')
  vm.runInNewContext(client,context)
  return {sockets,saved,answers,online:()=>context.window.dispatchEvent(new Event('online'))}
}

test('browser can resume after the host consumes the code but accepted is lost',async()=>{
  const pair=new Pairing()
  const {sockets,saved,answers,online}=viewer(pair.code)
  const id=pair.challenge()
  await sockets[0].receive({type:'challenge',id,paired:false})
  assert.ok(pair.accept(id,sockets[0].last.proof))
  sockets[0].onclose({code:1006})
  online()
  const ws=sockets[1], next=pair.challenge()
  await ws.receive({type:'challenge',id:next,paired:true})
  assert.ok(pair.accept(next,ws.last.proof))
  await ws.receive({type:'accepted'})
  assert.deepEqual(saved,[])
  const offer={type:'offer',sdp:'offer',signature:pair.sign(next,'offer')}
  await ws.receive(offer)
  assert.deepEqual(saved,[pair.resume])
  assert.ok(pair.verify(next,ws.last.sdp,ws.last.signature))
  await ws.receive(offer)
  assert.equal(ws.closed,true)
  assert.deepEqual(answers,['offer'])
})

test('an unsigned acceptance followed by a forged offer cannot persist a browser pairing',async()=>{
  const pair=new Pairing()
  const {sockets:[ws],saved,answers}=viewer(pair.code)
  await ws.receive({type:'challenge',id:pair.challenge(),paired:false})
  await ws.receive({type:'accepted'})
  await ws.receive({type:'offer',sdp:'offer',signature:'0'.repeat(64)})
  assert.equal(ws.closed,true)
  assert.deepEqual(saved,[])
  assert.deepEqual(answers,[])
})
