const fs = require('node:fs/promises')
const path = require('node:path')

const mode = ['width','height','x','y','hz','orientation','bpp']
const sameMode = (a,b) => a.active === b.active && (!a.active || mode.every(k=>a[k]===b[k]))
const changed = 'Изменилась конфигурация экранов. Проверьте виртуальный монитор в параметрах Windows.'

function target(list) {
  const virtual = list.filter(d=>d.vdd)
  if (!virtual.length) throw Error('Установите Virtual Display Driver по инструкции в README.')
  if (virtual.length!==1 || virtual[0].primary || !virtual[0].monitor.includes('#MTT1337#') ||
      !list.some(d=>d.active && d.primary && !d.vdd)) throw Error(changed)
  return virtual[0]
}

function physical(list) {
  return list.filter(d=>!d.vdd && d.active)
    .map(d=>JSON.stringify([d.id,d.monitor,d.primary,...mode.map(k=>d[k])])).sort()
}

// Never reapply a whole Windows topology. Restore only our unique, secondary VDD,
// and only if the physical setup and the mode we applied are still recognizable.
function recoveryPlan(state, list, cold) {
  if (state.version!==1) throw Error(changed)
  const before=target(state.before), now=target(list)
  if (before.monitor!==now.monitor || before.id!==now.id) throw Error(changed)
  if (sameMode(before,now)) return []
  if (!now.active || JSON.stringify(physical(state.before))!==JSON.stringify(physical(list))) throw Error(changed)
  const expected=state.applied || state.request
  if (cold && (state.applied ? !sameMode(expected,now) :
    now.width!==expected.width || now.height!==expected.height)) throw Error(changed)
  if (!before.active) return ['off',before.monitor]
  if (!mode.every(k=>Number.isInteger(before[k])) || before.width<=0 || before.height<=0) throw Error(changed)
  return ['restore',...mode.map(k=>before[k]),before.monitor]
}

async function save(file, value) {
  await fs.writeFile(file+'.tmp',JSON.stringify(value),{flush:true})
  await fs.rename(file+'.tmp',file)
}

function displayState(dir, devices) {
  const journal=path.join(dir,'display-recovery.json')
  const placement=path.join(dir,'placement.json')
  let owned=false
  async function restore(cold=false) {
    if (!cold && !owned) return
    let state
    try { state=JSON.parse(await fs.readFile(journal,'utf8')) }
    catch (e) { if (cold && e.code==='ENOENT') return; throw e }
    const current=await devices()
    const args=recoveryPlan(state,current,cold)
    if (args.length) {
      if (!cold && args[0]==='off') {
        const {x,y,width,height}=target(current)
        await save(placement,{x,y,width,height}).catch(()=>{})
      }
      const result=await devices(...args)
      if (!sameMode(target(state.before),target(result))) throw Error(changed)
    }
    await fs.unlink(journal)
    owned=false
  }
  async function attach({width,height}) {
    if (owned) throw Error('Экран уже используется.')
    const before=await devices()
    const vdd=target(before)
    let pos=[]
    if (!vdd.active) {
      try {
        const p=JSON.parse(await fs.readFile(placement,'utf8'))
        if (p.width===width && p.height===height && [p.x,p.y].every(Number.isInteger)) pos=[p.x,p.y]
      } catch { /* Optional placement hint. */ }
    }
    const state={version:1,before,request:{width,height}}
    await save(journal,state)
    owned=true
    const list=await devices('on',width,height,...pos)
    state.applied=target(list)
    await save(journal,state)
    return list
  }
  return {attach,restore,get owned(){return owned}}
}

function serialQueue() {
  let tail=Promise.resolve()
  return task=>{
    const result=tail.then(task)
    tail=result.catch(()=>{})
    return result
  }
}

module.exports={displayState,recoveryPlan,serialQueue}
