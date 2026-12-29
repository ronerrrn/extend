const test=require('node:test')
const assert=require('node:assert/strict')
const fs=require('node:fs/promises')
const path=require('node:path')
const os=require('node:os')
const {displayState}=require('../../app/display-state')
const {dimensions,rotateDesktop}=require('./orientation.cjs')

async function fixture(t) {
  const dir=await fs.mkdtemp(path.join(os.tmpdir(),'extend-portrait-'))
  t.after(()=>fs.rm(dir,{recursive:true,force:true}))
  const primary={primary:true,active:true,id:'GPU',width:1920,height:1080,hz:144}
  const vdd={active:false,vdd:true,id:'VDD',monitor:'X#MTT1337#A',x:1920,y:0,hz:60,bpp:32}
  let writes=0
  async function devices(action,...args) {
    if (action) writes++
    if (action==='on') Object.assign(vdd,{active:true,width:args[0],height:args[1],orientation:0})
    if (action==='restore') {
      assert.deepEqual(args.slice(2),[1920,0,60,args[0]<args[1]?1:0,32,'X#MTT1337#A'])
      Object.assign(vdd,{width:args[0],height:args[1],orientation:args[5]})
    }
    if (action==='off') vdd.active=false
    return [{...primary},{...vdd}]
  }
  const screens=displayState(dir,devices)
  const rotate=(live=()=>{})=>rotateDesktop(dir,screens,devices,live)
  return {screens,vdd,primary,rotate,writes:()=>writes,cold:()=>displayState(dir,devices).restore(true)}
}

test('landscape to portrait and back preserves the original detach plan',async t=>{
  const {screens,vdd,rotate,cold}=await fixture(t)
  await assert.rejects(rotate())
  await screens.attach(dimensions(false))
  assert.equal(await rotate(),true)
  assert.equal(vdd.height,1920)
  assert.equal(await rotate(),false)
  assert.equal(vdd.width,1920)
  await rotate()
  await cold()
  assert.equal(vdd.active,false)
})
test('rotation preserves selected pixel dimensions at 720p and 900p',async t=>{
  assert.throws(()=>dimensions(false,800))
  for (const short of [720,900]) {
    const {screens,vdd,rotate}=await fixture(t)
    await screens.attach(dimensions(false,short))
    assert.equal(await rotate(),true)
    assert.equal(vdd.width,short)
    assert.equal(await rotate(),false)
    assert.equal(vdd.height,short)
    await screens.restore()
  }
})
test('no rotation on shutdown, unexpected mode, different physical topology or replaced monitor',async t=>{
  const {screens,primary,vdd,rotate,writes}=await fixture(t)
  await screens.attach(dimensions(false))
  await assert.rejects(rotate(()=>{throw Error('stop')}))
  primary.hz=120
  await assert.rejects(rotate())
  primary.hz=144
  vdd.x=1910
  await assert.rejects(rotate())
  vdd.x=1920
  vdd.monitor+='B'
  await assert.rejects(rotate())
  assert.equal(writes(),1)
})
