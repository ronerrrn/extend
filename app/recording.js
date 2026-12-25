const path = require('node:path')
const fs = require('node:fs/promises')

const keys = {
  tx:['capture','fps','sent','width','height','mbps','rtt','available','target','encodeMs','queueMs','nack','retransmit'],
  rx:['decode','shown','width','height','decodeMs','jitterMs','bufferMs','variationMs','lost','loss','dropped','playerDrops','renderGaps','freezes','freezeMs'],
  system:['cpu','gpu','busy','hwMs']
}

// The recording never receives SDP, device identifiers, names, raw stats or
// connection events. Accept only finite numbers from the corresponding list.
function numericSample(kind,data) {
  const values={}
  for (const k of keys[kind]) {
    const n=data?.[k]
    if (Number.isFinite(n) && Math.abs(n)<1e12) values[k]=Math.round(n*1000)/1000
  }
  return values
}

function recording(directory, label, warn) {
  if (!label || !/^[a-z0-9_-]{1,40}$/i.test(label)) return null
  const file=path.join(directory,label+'-'+Date.now()+'.jsonl')
  let pending=Promise.resolve(), queued=0, lines=0, failed=false, run=0
  return {
    file,
    begin() { run++ },
    write(kind,data) {
      if (!run || failed || queued>=16 || lines>=10000) return
      const values=numericSample(kind,data)
      if (!Object.keys(values).length) return
      const row=JSON.stringify({run,at:Date.now(),kind,...values})+'\n'
      const first=++lines===1
      queued++
      pending=pending.then(async()=>{
        if (failed) return
        if (first) await fs.mkdir(directory,{recursive:true})
        await fs.appendFile(file,row,{flag:first?'wx':'a',mode:0o600})
      }).catch(()=>{ failed=true; warn() }).finally(()=>{ queued-- })
    },
    flush() { return pending }
  }
}

module.exports={recording,numericSample}
