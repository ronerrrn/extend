// Print comparable counters without publishing .cache, session IDs or frame timestamps.
const fs=require('node:fs')
const path=require('node:path')
const names=process.argv.slice(2)
if (!names.length) throw Error('Usage: node tests/report.js reference final')
const rows=[], intervals=[]
for (const label of names) {
  if (!/^[\w-]+$/.test(label)) throw Error('Expected a benchmark label')
  const runs=JSON.parse(fs.readFileSync(path.resolve('.cache',label+'.json'),'utf8'))
  for (const {name,summary:s,receive} of runs) {
    rows.push({label,name,CPU:s.cpu,source:s.capture,encode:s.encode,decode:s.decode,player:s.present,
      unique:s.fps,p95ms:s.p95Ms,gap99:s.gap99,max:s.gapMax,over50:s.over50,
      freezes:s.freezes,freezeMs:s.freezeMs,queueMs:s.txQueueMs,bufferMs:s.bufferMs,lost:s.lost})
    if (!receive?.pauses) continue
    const single=receive.pauses.filter(p=>p.frames===1)
    const span=key=>single.filter(p=>p[key]>50).length
    intervals.push({label,name,observed:receive.pauses.length,consecutive:single.length,
      captureGaps:single.some(p=>p.capture!=null)?span('capture'):null,
      rtpGaps:single.some(p=>p.rtpMs!=null)?span('rtpMs'):null,
      receiveGaps:single.some(p=>p.receive!=null)?span('receive'):null,
      sourceGaps:receive.sourceGaps?.filter(p=>p.at>=receive.a.timestamp && p.at<=receive.b.timestamp).length})
  }
}
console.table(rows)
if (intervals.length) console.table(intervals)
