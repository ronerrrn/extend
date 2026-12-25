import { sha256 } from './sha.js'
import { Receiver } from './receiver.js'
import { diagnostics } from './diagnostics.js'

const $ = s => document.querySelector(s)
const video = $('video')
const form = $('form')
const receiver = new Receiver(video, state => {
  if (state === 'retry') reconnect()
  else show('Коснитесь экрана для воспроизведения')
})
const normalize = s => s.replace(/[\s-]/g,'').toUpperCase()
const hash = normalize(location.hash.slice(1))
if (location.hash) history.replaceState(null,'','/')
let code = /^[A-Z2-9]{20}$/.test(hash) ? hash : ''
let resume = ''
try { if (!code) resume = sessionStorage.getItem('extend') || '' } catch {}
let ws, timer, watchdog, failures = 0

function show(text, ask=false) {
  document.body.classList.remove('live')
  $('#message').textContent = text
  form.hidden = !ask
}
function reconnect() {
  clearTimeout(timer)
  clearTimeout(watchdog)
  const old = ws
  ws = null
  old?.close()
  receiver.close()
  show('Восстанавливаем соединение…')
  timer = setTimeout(connect, Math.min(8000,600*2**Math.min(4,failures++)))
}
function connect() {
  clearTimeout(timer)
  if (ws) return
  if (!code && !resume) return show('Введите код из окна Extend на компьютере',true)
  show('Подключение к компьютеру…')
  const s = ws = new WebSocket('ws://'+location.host+'/signal')
  let id, key, inspect, offered=false
  watchdog = setTimeout(reconnect,15000)
  s.onmessage = async event => {
    if (s !== ws) return
    try {
      const msg = JSON.parse(event.data)
      if (msg.type === 'challenge') {
        if (id || !/^[a-f0-9]{48}$/.test(msg.id) || typeof msg.paired!=='boolean') throw Error()
        id = msg.id
        const secret = msg.paired ? resume : code
        if (!secret) return s.close(4003)
        key = msg.paired ? secret : sha256.hmac(secret,'resume:'+id)
        resume = key // keep in memory if the accepted reply is lost
        s.send(JSON.stringify({type:'join',proof:sha256.hmac(secret,'join:'+id)}))
      } else if (msg.type === 'accepted') {
        if (!key || inspect) throw Error()
        inspect = diagnostics(receiver,s,id,key)
        code = ''
      } else if (msg.type === 'diagnostics') {
        inspect?.(msg)
      } else if (msg.type === 'offer') {
        if (!inspect || offered || typeof msg.sdp!=='string' || msg.sdp.length>=64000 || sha256.hmac(key,'offer:'+id+':'+msg.sdp) !== msg.signature) throw Error()
        offered=true
        try { sessionStorage.setItem('extend',key) } catch {}
        const sdp = await receiver.answer(msg.sdp)
        if (ws === s) s.send(JSON.stringify({ type:'answer',sdp,signature:sha256.hmac(key,'answer:'+id+':'+sdp) }))
      }
    } catch { if (s === ws) reconnect() }
  }
  s.onclose = e => {
    if (s !== ws) return
    if (e.code === 4003) {
      ws = null
      clearTimeout(watchdog)
      receiver.close()
      try { sessionStorage.removeItem('extend') } catch {}
      code = resume = ''
      show('Код истёк или экран занят. Создайте новый код на ПК.',true)
    } else reconnect()
  }
}
form.onsubmit = e => {
  e.preventDefault()
  code = normalize($('input').value)
  if (!/^[A-Z2-9]{20}$/.test(code)) return show('Проверьте 20 символов кода',true)
  $('input').value=''
  resume=''
  connect()
}
video.onplaying = () => {
  failures = 0
  clearTimeout(watchdog)
  document.body.classList.add('live')
}
async function full() {
  if (!document.fullscreenElement) await document.documentElement.requestFullscreen().catch(()=>{})
  else await document.exitFullscreen().catch(()=>{})
}
$('#full').onclick = full
video.onclick = full
$('#message').onclick = () => { if (video.srcObject) video.play().catch(()=>{}) }
window.addEventListener('online',()=>{ if (!ws) connect() })
document.addEventListener('visibilitychange',()=>{
  if (!document.hidden && !ws && (resume || code)) connect()
})
connect()
