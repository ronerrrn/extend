// Usage: node tests/phone-report.js <one or more JSONL recordings>
const fs=require('node:fs')
const path=require('node:path')
const round=x=>Number.isFinite(x)?+x.toFixed(2):null
const times=rows=>rows.map(r=>r.at)

function summary(rows, warmup=10000, duration=60000) {
  const start=Math.min(...times(rows))+warmup
  const end=start+duration
  const result={}
  for (const [kind,fields] of Object.entries({
    tx:['capture','fps','sent','mbps','rtt','encodeMs','queueMs'],
    rx:['decode','shown','decodeMs','bufferMs','jitterMs','loss'],
    system:['cpu','gpu']
  })) {
    const all=rows.filter(r=>r.kind===kind)
    const samples=all.filter(r=>r.at>=start && r.at<end)
    result[kind+'Samples']=samples.length
    if (!samples.length) continue
    const before=all.filter(r=>r.at<start).at(-1)
    const interval=before?[before,...samples]:samples
    result[kind+'Seconds']=round((interval.at(-1).at-interval[0].at)/1000)
    result[kind+'MaxGapMs']=Math.max(0,...interval.slice(1).map((r,i)=>r.at-interval[i].at))
    for (const key of fields) {
      const values=samples.map(r=>r[key]).filter(Number.isFinite).sort((a,b)=>a-b)
      result[key]=round(values.reduce((a,b)=>a+b,0)/values.length)
      if (['bufferMs','decodeMs','queueMs'].includes(key))
        result[key+'P95']=round(values[Math.ceil(values.length*.95)-1])
    }
    const counters=kind==='tx'?['nack','retransmit']:kind==='rx'?
      ['lost','dropped','playerDrops','renderGaps','freezes','freezeMs']:[]
    for (const key of counters) {
      const diff=samples.at(-1)[key]-before?.[key]
      result[key]=diff>=0?round(diff):null
    }
  }
  return result
}

if (require.main===module) {
  for (const file of process.argv.slice(2)) {
    const rows=fs.readFileSync(file,'utf8').trim().split(/\r?\n/).map(line=>JSON.parse(line))
    for (const run of new Set(rows.map(r=>r.run))) {
      console.log(path.basename(file),'run',run,JSON.stringify(summary(rows.filter(r=>r.run===run))))
    }
  }
}
module.exports={summary}
