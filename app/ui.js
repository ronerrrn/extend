const $ = s=>document.querySelector(s)
const api = window.extend
const panel = createPanel(api)
let running = false, busy = false, until = 0, software = false
let countdown, recording
function write(selector,value) {
  const element=$(selector)
  if (element.textContent!==value) element.textContent=value
}
const sender = new Sender((...args)=>api.report(...args), stats=>{
  write('#rate',stats?.fps?.toFixed(1) ?? '—')
  write('#rtt',stats?.rtt != null ? Math.round(stats.rtt)+' мс' : '—')
  write('#bitrate',stats?.mbps!=null ? stats.mbps.toFixed(1)+' Мбит/с' : '—')
  write('#codec',stats?.codec || '—')
  const title=stats?.width ? (stats.encoder||'')+' · '+stats.width+' × '+stats.height : ''
  if ($('#codec').title!==title) $('#codec').title=title
  if (recording && stats && $('#diagnostics').open) api.report('stats',sender.id,stats)
  panel.tx(stats)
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
  clearInterval(countdown)
  if (id==='invite') countdown=setInterval(tick,1000)
  for (const child of $('aside').children) child.hidden = child.id !== id
  if (id !== 'invite') {
    $('#qr').removeAttribute('src')
    $('#code').textContent = ''
    until = 0
  }
}
function idle() {
  page('idle')
  $('#display').textContent = 'Сеанс остановлен'
  $('#title').textContent = 'Второй экран'
  $('#detail').textContent = 'Подключите телефон к той же сети, что и ПК.'
}
function tick() {
  const t = Math.max(0,Math.ceil((until-Date.now())/1000))
  $('#time').textContent = Math.floor(t/60)+':'+String(t%60).padStart(2,'0')
}
api.events(msg=>{
  if (msg.type==='recordingError') return write('#recording','Не удалось записать показатели.')
  if (msg.type==='settingsError') return error('Не удалось открыть параметры Windows.')
  if (msg.type === 'resources') return panel.system(msg.data)
  if (msg.type === 'paused') { sender.paused=msg.value; return }
  if (msg.type === 'signal' && msg.signal.type==='metrics') {
    if (msg.signal.id===sender.id) panel.rx(msg.signal.data)
    return
  }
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
    // Generate the invite locally in the sandboxed UI, only while waiting.
    try {
      const image=qrcode(0,'M')
      image.addData(msg.url+'/#'+msg.code)
      image.make()
      $('#qr').src=image.createDataURL(7,28)
    } catch {
      $('#qr').removeAttribute('src')
      error('Не удалось создать QR-код. Подключитесь по адресу и коду.')
    }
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
api.init().then(({ips,display,software:cpu,recording:file})=>{
  recording=!!file
  if (file) write('#recording','Запись при открытой панели в '+file)
  software = cpu
  if (cpu) $('#fps').value = '30'
  for (const ip of ips) $('#ip').add(new Option(ip,ip))
  if (!ips.length) error('Подключите ПК к локальной сети Ethernet или Wi-Fi и откройте Extend заново.')
  $('#display').textContent = !display ? 'Требуется драйвер MttVDD' : display.active ? 'Монитор активен в Windows' : 'Монитор отключён'
  controls()
}).catch(e=>error(e.message))
