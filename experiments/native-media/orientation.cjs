'use strict'
const fs=require('node:fs/promises')
const path=require('node:path')
const {recoveryPlan}=require('../../app/display-state')

function dimensions(portrait,short=1080) {
  if (![720,900,1080].includes(short)) throw Error('size')
  const long=short*16/9
  return portrait?{width:short,height:long}:{width:long,height:short}
}

// Use the same identity and topology checks as cold recovery. Only rotate a
// secondary display that this instance attached from the disconnected state.
async function rotateDesktop(dir,screens,devices,ensureLive) {
  if (!screens.owned) throw Error('unowned')
  const file=path.join(dir,'display-recovery.json')
  const state=JSON.parse(await fs.readFile(file,'utf8'))
  const old=state.applied
  if (!old?.active || recoveryPlan(state,await devices(),true)[0]!=='off') throw Error('unexpected display')
  const portrait=old.width>old.height
  const {width,height}=dimensions(portrait,Math.min(old.width,old.height))
  ensureLive()
  // restore targets an already active monitor and checks its exact ID in Display.exe.
  const list=await devices('restore',width,height,old.x,old.y,old.hz,portrait?1:0,old.bpp,old.monitor)
  const applied=list.find(d=>d.vdd)
  const next={...state,applied}
  if (recoveryPlan(next,list,true)[0]!=='off' || applied.width!==width || applied.height!==height)
    throw Error('mode not applied')
  await fs.writeFile(file+'.tmp',JSON.stringify(next),{flush:true})
  await fs.rename(file+'.tmp',file)
  return portrait
}
module.exports={dimensions,rotateDesktop}
