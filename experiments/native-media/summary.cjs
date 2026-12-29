'use strict'
const fs=require('node:fs')
const path=require('node:path')
const { summary }=require('../../tests/phone-report')
const round=x=>Number.isFinite(x)?+x.toFixed(2):null
function summarize(rows) {
  const result=summary(rows)
  const start=Math.min(...rows.map(x=>x.at))+10000
  const samples=rows.filter(x=>x.at>=start && x.at<start+60000)
  const tx=samples.filter(x=>x.kind==='tx')
  const system=samples.filter(x=>x.kind==='system')
  const values=(rows,k)=>rows.map(x=>x[k]).filter(Number.isFinite)
  for (const k of ['ramMiB','vramMiB','acquireMs','submitMs','sendMs','gapP99','gapMax','over50','coalesced','repeats']) {
    const v=values(k.endsWith('MiB')?system:tx,k)
    if (!v.length) continue
    const sum=v.reduce((a,b)=>a+b,0)
    if (['over50','coalesced','repeats'].includes(k)) result[k]=sum
    else if (['gapP99','gapMax'].includes(k)) result['worstSecond_'+k]=round(Math.max(...v))
    else result[k]=round(sum/v.length)
  }
  result.modes=[...new Set(tx.map(x=>x.width+'x'+x.height+(x.fpsLimit?'@'+x.fpsLimit:'')))]
  result.synthetic=tx.some(x=>x.synthetic===1)
  result.issues=[]
  for (const k of ['tx','rx','system']) if (!(result[k+'Seconds']>=57) || result[k+'MaxGapMs']>5000)
    result.issues.push('incomplete '+k)
  if (result.synthetic) result.issues.push('synthetic source')
  if (result.modes.length>1) result.issues.push('mode change')
  if (tx.some(x=>x.retries>0)) result.issues.push('display recovery')
  return result
}
function read(file) {
  return fs.readFileSync(file,'utf8').replace(/^\uFEFF/,'').trim().split(/\r?\n/).map(x=>JSON.parse(x))
}
if (require.main===module) {
  const [, , file, resources]=process.argv
  const rows=read(file)
  const external=resources?read(resources):[]
  for (const run of new Set(rows.map(x=>x.run))) {
    let group=rows.filter(x=>x.run===run)
    if (resources) {
      const first=group[0].at, last=group.at(-1).at
      group=group.filter(x=>x.kind!=='system').concat(external.filter(x=>x.at>=first && x.at<=last))
        .sort((a,b)=>a.at-b.at)
    }
    console.log(path.basename(file),'run',run,JSON.stringify(summarize(group)))
  }
}
module.exports={summarize}
