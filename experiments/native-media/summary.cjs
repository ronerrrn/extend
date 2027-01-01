'use strict'
const fs=require('node:fs')
const path=require('node:path')
const { summary }=require('../../tests/phone-report')
const round=x=>Number.isFinite(x)?+x.toFixed(2):null
// The full session includes warm-up and still desktops. Peaks are interval samples.
function session(rows) {
  const values=(kind,k)=>rows.filter(r=>r.kind===kind && Number.isFinite(r[k])).map(r=>r[k])
  const peak=(kind,k)=>{ const v=values(kind,k); return v.length?Math.max(...v):null }
  const delta=k=>{
    const v=values('rx',k)
    return v.length>1 && v.every((x,i)=>i===0 || x>=v[i-1])?v.at(-1)-v[0]:null
  }
  const shown=values('rx','shown')
  const capture=values('tx','capture')
  const times=rows.map(r=>r.at)
  return {
    seconds:round((Math.max(...times)-Math.min(...times))/1000),
    captureSamples:capture.length,noUpdateSamples:capture.filter(x=>x===0).length,
    fpsRequested:peak('tx','fpsRequested'),avcLevel:peak('tx','avcLevel'),fpsLimit:peak('tx','fpsLimit'),
    capturePeak:peak('tx','capture'),decodePeak:peak('rx','decode'),shownPeak:peak('rx','shown'),
    shownSamples:shown.length,shownAtLeast100:shown.filter(v=>v>=100).length,
    lost:delta('lost'),dropped:delta('dropped'),freezes:delta('freezes'),freezeMs:delta('freezeMs'),
    retries:peak('tx','retries')
  }
}
function summarize(rows,offset=10) {
  const result=summary(rows,offset*1000)
  const start=Math.min(...rows.map(x=>x.at))+offset*1000
  const samples=rows.filter(x=>x.at>=start && x.at<start+60000)
  const tx=samples.filter(x=>x.kind==='tx')
  const system=samples.filter(x=>x.kind==='system')
  const values=(rows,k)=>rows.map(x=>x[k]).filter(Number.isFinite)
  for (const k of ['ramMiB','vramMiB','acquireMs','submitMs','sendMs','gapP99','gapMax','over50','coalesced','repeats','resumes','resumeMaxMs']) {
    const v=values(k.endsWith('MiB')?system:tx,k)
    if (!v.length) continue
    const sum=v.reduce((a,b)=>a+b,0)
    if (['over50','coalesced','repeats','resumes'].includes(k)) result[k]=sum
    else if (k==='resumeMaxMs') result[k]=round(Math.max(...v))
    else if (['gapP99','gapMax'].includes(k)) result['worstSecond_'+k]=round(Math.max(...v))
    else result[k]=round(sum/v.length)
  }
  result.modes=[...new Set(tx.map(x=>x.width+'x'+x.height+(x.fpsLimit?'@'+x.fpsLimit:'')))]
  result.synthetic=tx.some(x=>x.synthetic===1)
  result.issues=[]
  for (const k of ['tx','rx','system']) if (!(result[k+'Seconds']>=57) || result[k+'MaxGapMs']>5000)
    result.issues.push('incomplete '+k)
  if (tx.some(x=>x.fpsRequested>x.fpsLimit)) result.issues.push('requested fps limited by AVC level')
  if (result.synthetic) result.issues.push('synthetic source')
  if (result.modes.length>1) result.issues.push('mode change')
  if (tx.some(x=>x.retries>0)) result.issues.push('display recovery')
  if (tx.some(x=>x.capture===0)) result.issues.push('interval without source updates')
  if (tx.some(x=>x.fpsLimit>0 && x.fps>x.fpsLimit+1)) result.issues.push('nominal fps exceeded')
  if (tx.some(x=>x.width!==tx[0].width || x.height!==tx[0].height) ||
      samples.some(x=>x.kind==='rx' && x.width && tx.length && (x.width!==tx[0].width || x.height!==tx[0].height)))
    result.issues.push('resolution mismatch')
  for (const k of ['cpu','ramMiB','gpu','vramMiB']) {
    if (system.length && values(system,k).length < system.length*0.9) result.issues.push('incomplete '+k)
  }
  return result
}
function read(file) {
  return fs.readFileSync(file,'utf8').replace(/^\uFEFF/,'').trim().split(/\r?\n/).map(x=>JSON.parse(x))
}
if (require.main===module) {
  const args=process.argv.slice(2)
  const [file,resources]=args.filter(x=>!x.startsWith('--'))
  const offset=Number(args.find(x=>x.startsWith('--start='))?.slice(8)??10)
  if (!Number.isSafeInteger(offset) || offset<0) throw Error('Expected --start=SECONDS')
  const rows=read(file)
  const external=resources?read(resources):[]
  for (const run of new Set(rows.map(x=>x.run))) {
    let group=rows.filter(x=>x.run===run)
    if (resources) {
      const first=group[0].at, last=group.at(-1).at
      group=group.filter(x=>x.kind!=='system').concat(external.filter(x=>x.at>=first && x.at<=last))
        .sort((a,b)=>a.at-b.at)
    }
    console.log(path.basename(file),'run',run,JSON.stringify({fullSession:session(group),startSeconds:offset,endSeconds:offset+60,window:summarize(group,offset)}))
  }
}
module.exports={summarize,session}
