const $ = s=>document.querySelector(s)
const api = window.extend
let running = false, busy = false, until = 0, software = false
const sender = new Sender((...args)=>api.report(...args), stats=>{
  $('#rate').textContent = stats ? stats.fps.toFixed(1) : '—'
  $('#rtt').textContent = stats?.rtt != null ? Math.round(stats.rtt)+' мс' : '—'
  $('#bitrate').textContent = stats ? stats.mbps.toFixed(1)+' Мбит/с' : '—'
  $('#codec').textContent = stats?.codec || '—'
  $('#codec').title = stats?.width ? stats.encoder+' · '+stats.width+' × '+stats.height : ''
})
function error(message='') {
  $('#error').hidden = !message
  $('#error').textContent = message.replace(/^Error invoking remote method .*?Error: /,'')
}
function controls() {
  $('body').classList.toggle('running',running)
  $('#toggle span').textContent = busy ? 'Подождите…' : running ? 'Остановить' : 'Запустить'
  $('#toggle').disabled = busy || !$('#ip').value
  for (const select of document.querySelectorAll('select')) select.disabled = busy || running
}
function page(id) {
  for (const child of $('aside').children) child.hidden = child.id !== id
  if (id !== 'invite') {
    $('#qr').removeAttribute('src')
    $('#code').textContent = ''
    until = 0
  }
}
function idle() {
  page('idle')
  $('#display').textContent = 'Монитор отключён'
  $('#title').textContent = 'Второй экран'
  $('#detail').textContent = 'Подключите телефон к той же сети, что и ПК.'
}
function tick() {
  const t = Math.max(0,Math.ceil((until-Date.now())/1000))
  $('#time').textContent = Math.floor(t/60)+':'+String(t%60).padStart(2,'0')
}
setInterval(tick,1000)
api.events(msg=>{
  if (msg.type === 'release') {
    sender.stop()
    api.report('released')
    return
  }
  if (msg.type === 'error') {
    sender.stop()
    running=busy=false
    idle()
    error(msg.message)
    controls()
  }
  if (msg.type === 'signal') sender.signal(msg.signal).catch(e=>{
    error(e.message)
    api.report('fail',msg.signal.id)
  })
  if (msg.type !== 'status') return
  if (msg.state === 'waiting') {
    page('invite')
    $('#title').textContent = 'Сканируйте QR-код'
    $('#detail').textContent = 'Или откройте адрес в Chrome и введите код.'
    $('#qr').src = msg.qr
    $('#url').textContent = msg.url
    $('#code').textContent = msg.code.match(/.{4}/g).join(' ')
    until = msg.until
    tick()
  } else {
    page('connected')
    const live = msg.state === 'connected'
    $('#phone').textContent = live ? 'Телефон подключён' : msg.state === 'joining' ? 'Подключение…' : 'Переподключение…'
    $('#address').textContent = msg.ip || 'Ждём устройство'
    $('#title').textContent = live ? 'Экран подключён' : 'Второй экран'
    $('#detail').textContent = live ? 'Перетащите окно на второй монитор.' : 'Откройте вкладку Extend на телефоне.'
  }
})
async function toggle() {
  if (busy) return
  busy=true
  controls()
  error()
  try {
    if (running) {
      sender.stop()
      await api.stop()
      running=false
      idle()
    } else {
      const [width,height] = $('#resolution').value.split(' × ').map(Number)
      const config = {width,height,fps:+$('#fps').value,mbps:+$('#quality').value,ip:$('#ip').value,software}
      const state = await api.attach(config)
      await sender.start(config)
      await api.listen()
      $('#display').textContent = state.name.split('\\').pop()+'  ·  '+width+' × '+height+'  ·  '+state.hz+' Гц'
      running=true
    }
  } catch(e) {
    sender.stop()
    running=false
    idle()
    try { await api.stop() } catch(stopError) { e=stopError }
    error(e.message)
  } finally { busy=false; controls() }
}
$('#toggle').onclick = toggle
$('#settings').onclick = ()=>api.settings()
for (const el of document.querySelectorAll('.new')) el.onclick=()=>api.reset()
api.init().then(({ips,display,software:cpu})=>{
  software = cpu
  if (cpu) $('#fps').value = '30'
  for (const ip of ips) $('#ip').add(new Option(ip,ip))
  if (!ips.length) error('Подключите ПК к локальной сети Ethernet или Wi-Fi и откройте Extend заново.')
  $('#display').textContent = !display ? 'Требуется драйвер MttVDD' : display.active ? 'Монитор активен в Windows' : 'Монитор отключён'
  controls()
}).catch(e=>error(e.message))
