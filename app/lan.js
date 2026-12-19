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
  const { stdout } = await promisify(execFile)(exe, ['-NoProfile','-NonInteractive','-Command',cmd],
    { timeout: 15000, windowsHide:true })
  const physical = new Set(stdout.trim().split(/\s+/))
  return Object.values(networkInterfaces()).flat().filter(i =>
    !i.internal && privateIp(i.address) && physical.has(i.address) && i.netmask !== '0.0.0.0')
}

function onLan(nic, ip) {
  if (!privateIp(ip) || !privateIp(nic.address) || !isIPv4(nic.netmask) || nic.netmask === '0.0.0.0') return false
  const toInt = a => a.split('.').reduce((n,x) => (n<<8) | Number(x),0)
  return ((toInt(ip)^toInt(nic.address)) & toInt(nic.netmask)) === 0
}

// Signal UDP host candidates for this one IPv4 interface. Replace local mDNS
// aliases with the address the browser already connected to, never a VPN IP.
function lanOffer(sdp, ip) {
  const lines = sdp.split('\r\n')
  const hosts = []
  const result = []
  for (const line of lines) {
    if (line.startsWith('a=candidate:')) {
      const v = line.split(' ')
      if (v[2]?.toLowerCase() !== 'udp' || v[7] !== 'host' ||
        (v[4] !== ip && !v[4]?.endsWith('.local'))) continue
      v[4] = ip
      hosts.push(v.join(' '))
    } else if (line.startsWith('c=IN ')) {
      result.push('c=IN IP4 0.0.0.0')
    } else if (line && line !== 'a=end-of-candidates') result.push(line)
  }
  if (!hosts.length) throw Error('Нет локального UDP-кандидата WebRTC на выбранном адаптере.')
  return [...result, ...hosts, 'a=end-of-candidates', ''].join('\r\n')
}
module.exports = { privateIp, interfaces, onLan, lanOffer }
