// Opt-in integration test. Start only with an inactive secondary MttVDD.
// Leave the first journal unconsumed and recreate the recovery object just
// as on a cold launch, without killing processes on the user's computer.
const {execFile}=require('node:child_process')
const {promisify}=require('node:util')
const assert=require('node:assert/strict')
const path=require('node:path')
const fs=require('node:fs/promises')
const {displayState}=require('../app/display-state')

async function devices(...args) {
  const {stdout}=await promisify(execFile)(path.resolve('build/display.exe'),args.map(String),{timeout:10000,windowsHide:true})
  return JSON.parse(stdout)
}

async function run() {
  const initial=await devices()
  if (initial.some(d=>d.vdd && d.active)) throw Error('Close Extend before the recovery test')
  const root=path.resolve('.cache','recovery-test')
  const nested=path.join(root,'preexisting')
  await fs.mkdir(nested,{recursive:true})
  const owner=displayState(root,devices)
  const guest=displayState(nested,devices)
  await guest.restore(true)
  await owner.restore(true)
  try {
    const live=await owner.attach({width:1920,height:1080})
    assert.ok(live.some(d=>d.vdd && d.active))
    try {
      await guest.attach({width:1280,height:720})
      await displayState(nested,devices).restore(true)
      assert.deepEqual(await devices(),live)
      console.log('Restored pre-existing active virtual monitor')
    } catch (e) {
      await guest.restore()
      throw e
    }
    await displayState(root,devices).restore(true)
    assert.deepEqual(await devices(),initial)
    console.log('Restored initial topology')
  } catch (e) {
    await displayState(root,devices).restore(true)
    throw e
  }
}
run().catch(e=>{ console.error(e.message); process.exitCode=1 })
