'use strict'
const fs = require('node:fs')
const path = require('node:path')
const { createHash } = require('node:crypto')
const { execFileSync } = require('node:child_process')

const dir = path.resolve(__dirname, '../../.cache/media-sdk')
const assets = [
  ['nvEncodeAPI.h', 'https://raw.githubusercontent.com/FFmpeg/nv-codec-headers/c69278340ab1d5559c7d7bf0edf615dc33ddbba7/include/ffnvcodec/nvEncodeAPI.h',
    '4677a397e3ec5300a6b38bf49cba42bb63a922ab26f24bc63a05ed08857cba16'],
  ['rtc.zip', 'https://github.com/paullouisageneau/libdatachannel/releases/download/v0.25.0/libdatachannel-v0.25.0-windows-x64.zip',
    '9b7b0bc1446af329290adccde2bc17034991b09ec23321e64115ac8fd9330e52']
]

async function prepare() {
  fs.mkdirSync(dir, { recursive: true })
  const license = path.join(dir,'node-'+process.version+'-LICENSE')
  if (!fs.existsSync(license)) {
    const response = await fetch('https://raw.githubusercontent.com/nodejs/node/'+process.version+'/LICENSE')
    if (!response.ok) throw Error('Node.js LICENSE HTTP '+response.status)
    const text = await response.text()
    if (!text.includes('Permission is hereby granted') || !text.includes('Node.js')) throw Error('Invalid Node.js LICENSE')
    fs.writeFileSync(license,text,{flag:'wx'})
  }
  for (const [file, url, hash] of assets) {
    const target = path.join(dir, file)
    let bytes
    if (fs.existsSync(target)) bytes = fs.readFileSync(target)
    else {
      const response = await fetch(url)
      if (!response.ok) throw Error(file + ' HTTP ' + response.status)
      bytes = Buffer.from(await response.arrayBuffer())
    }
    if (createHash('sha256').update(bytes).digest('hex') !== hash) throw Error(file + ' integrity failure')
    if (!fs.existsSync(target)) fs.writeFileSync(target, bytes, {flag:'wx'})
  }
  execFileSync('cmake', ['-E','tar','xf','rtc.zip'],
    {cwd:dir, windowsHide:true})
}
prepare().catch(e=>{ console.error(e.message); process.exitCode=1 })
