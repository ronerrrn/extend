const { execFile } = require('node:child_process')
const { promisify } = require('node:util')
const { networkInterfaces } = require('node:os')
const { isIPv4 } = require('node:net')
const path = require('node:path')

function privateIp(ip) {
  return isIPv4(ip) && /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip)
}

async function interfaces() {
  // A VPN can also have an RFC 1918 address. Use the OS's physical NIC list.
  const exe = path.join(process.env.SystemRoot,'System32/WindowsPowerShell/v1.0/powershell.exe')
  const cmd = "Get-NetAdapter -Physical | Where-Object Status -eq Up | ForEach-Object { (Get-NetIPAddress -InterfaceIndex $_.ifIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue).IPAddress }"
  const query=()=>promisify(execFile)(exe, ['-NoProfile','-NonInteractive','-Command',cmd],
    { timeout: 15000, windowsHide:true })
  const { stdout } = await query().catch(e=>{
    if (!e.killed) throw e
    return query()
  })
  const physical = new Set(stdout.trim().split(/\s+/))
  return Object.values(networkInterfaces()).flat().filter(i =>
    !i.internal && privateIp(i.address) && physical.has(i.address) && i.netmask !== '0.0.0.0')
}

function onLan(nic, ip) {
  if (!privateIp(ip) || !privateIp(nic.address) || !isIPv4(nic.netmask) || nic.netmask === '0.0.0.0') return false
  const toInt = a => a.split('.').reduce((n,x) => (n<<8) | Number(x),0)
  return ((toInt(ip)^toInt(nic.address)) & toInt(nic.netmask)) === 0
}

// An mDNS name says nothing about which interface owns the socket. Do not
// substitute the selected address into candidates from VPNs or virtual NICs.
function lanOffer(sdp, ip) {
  if (!privateIp(ip)) throw Error('Некорректный адрес LAN.')
  const hosts = new Map(), result = []
  for (const raw of sdp.split(/\r?\n/)) {
    const line=raw.trim()
    if (/^a=candidate:/i.test(line)) {
      const v=line.split(/\s+/)
      if (v[1]!=='1' || v[2]?.toLowerCase()!=='udp' || v[4]!==ip ||
          !/^\d{1,5}$/.test(v[5]) || +v[5]<1 || +v[5]>65535 ||
          v[6]!=='typ' || v[7]!=='host' || !/^\d+$/.test(v[3])) continue
      hosts.set(+v[5],v.slice(0,8).join(' '))
    } else if (/^c=IN /i.test(line)) result.push('c=IN IP4 0.0.0.0')
    else if (/^a=rtcp:\d+ IN /i.test(line)) result.push('a=rtcp:9 IN IP4 0.0.0.0')
    else if (line && !/^a=(?:remote-candidates|end-of-candidates|candidate)/i.test(line)) result.push(line)
  }
  if (!hosts.size) throw Error('Нет локального UDP-кандидата WebRTC на выбранном адаптере.')
  return [...result,...hosts.values(),'a=end-of-candidates',''].join('\r\n')
}

function validAnswer(sdp) {
  if (typeof sdp!=='string' || sdp.length>=64000 || /\r(?!\n)|\0/.test(sdp)) return false
  const lines=sdp.split(/\r?\n/).map(line=>line.trim())
  const media=lines.filter(line=>/^m=/i.test(line))
  const directions=lines.filter(line=>/^a=(?:sendrecv|sendonly|inactive|recvonly)\b/i.test(line))
  return media.length===1 && /^m=video [1-9]\d* UDP\/TLS\/RTP\/SAVPF /.test(media[0]) &&
    directions.length===1 && directions[0]==='a=recvonly' &&
    !lines.some(line=>/^a\s*=\s*(candidate|remote-candidates|end-of-candidates)\b/i.test(line))
}
module.exports = { privateIp, interfaces, onLan, lanOffer, validAnswer }
