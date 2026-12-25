const test=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs/promises')
const os=require('node:os')
const path=require('node:path')
const {displayState,recoveryPlan,serialQueue}=require('../app/display-state')

const primary={monitor:'A',id:'GPU',primary:true,active:true,width:1920,height:1080,x:0,y:0,hz:144}
const secondary={...primary,monitor:'B',primary:false,x:-1920}
const original={vdd:true,id:'MttVDD',monitor:'X#MTT1337#1',active:true,primary:false,
  x:1920,y:75,width:720,height:1280,orientation:3,bpp:32,hz:59}
const applied={...original,orientation:0,hz:60,width:1920,height:1080}
const state={version:1,before:[primary,secondary,original],applied}

test('restore only matching VDD, including original rotation, position and refresh',()=>{
  assert.deepEqual(recoveryPlan(state,[secondary,primary,applied],true),
    ['restore',720,1280,1920,75,59,3,32,original.monitor])
  assert.deepEqual(recoveryPlan(state,state.before,true),[])
  for (const list of [
    [primary,applied], [primary,secondary,applied,applied],
    [primary,secondary,{...applied,primary:true}], [primary,secondary,{...applied,monitor:'Y#MTT1337#2'}],
    [primary,secondary,{...applied,x:2100}], [{...primary,hz:120},secondary,applied]
  ]) assert.throws(()=>recoveryPlan(state,list,true))
})

test('write ahead of activation, recover after crash, retry failed detach and preserve user VDD',async t=>{
  const dir=await fs.mkdtemp(path.join(os.tmpdir(),'extend-'))
  const journal=path.join(dir,'display-recovery.json')
  t.after(async()=>{
    for (const name of ['display-recovery.json','placement.json']) await fs.unlink(path.join(dir,name)).catch(()=>{})
    await fs.rmdir(dir)
  })
  let current={...original,active:false}, fail=true
  const devices=async(action,...args)=>{
    if (action==='on') {
      assert.equal(JSON.parse(await fs.readFile(journal)).before[1].active,current.active)
      current=applied
    }
    if (action==='off') {
      assert.deepEqual(args,[original.monitor])
      if (fail) throw Error('busy')
      current={...original,active:false}
    }
    if (action==='restore') current=original
    return [primary,current]
  }
  await displayState(dir,devices).attach(applied)
  const next=displayState(dir,devices)
  await assert.rejects(next.restore(true),/busy/)
  fail=false
  await next.restore(true)
  assert.equal(current.active,false)
  await assert.rejects(fs.access(journal),{code:'ENOENT'})
  current=original
  await next.attach(applied)
  await next.restore()
  assert.equal(current,original)
})

test('queued teardown waits for a failed operation without blocking timers',async()=>{
  const queue=serialQueue(), order=[]
  const first=queue(async()=>{
    await new Promise(resolve=>setTimeout(resolve,5))
    order.push('attach')
    throw Error('busy')
  })
  const second=queue(()=>order.push('stop'))
  order.push('timer free')
  await assert.rejects(first,/busy/)
  await second
  assert.deepEqual(order,['timer free','attach','stop'])
})
