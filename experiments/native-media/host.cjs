'use strict'
const { spawn, execFile }=require('node:child_process')
const { promisify }=require('node:util')
const { createInterface }=require('node:readline')
const fs=require('node:fs/promises')
const path=require('node:path')
const qrcode=require('qrcode-generator')
const { displayState }=require('../../app/display-state')
const { interfaces,nativeServer }=require('./bridge.cjs')
const { record }=require('./record.cjs')
const root=path.resolve(__dirname,'../..')
const bin=name=>path.join(root,'build/native/Release',name+'.exe')
const args=process.argv.slice(2)
const option=key=>args.find(a=>a.startsWith('--'+key+'='))?.slice(key.length+3)
const synthetic=args.includes('--pattern')
const check=args.includes('--check')
const windowed=args.includes('--window')
// Installed files are read-only. Share the recovery journal with the compatibility engine.
const dir=windowed?path.join(process.env.APPDATA,'Extend'):path.join(root,'.cache/native-session')
const {windowChannel,measurePing}=require('./window.cjs')
let channel,stopPing
const warn=message=>channel?channel.send('warning',message):console.warn(message)
const fault=message=>channel?channel.send('error',message):console.error(message)
const portrait=args.includes('--portrait')
const {dimensions,rotateDesktop}=require('./orientation.cjs')
let size
let rotating,verticalMode=portrait
const follow=args.includes('--follow-phone')
const fmt=n=>Number.isFinite(n)?n.toFixed(1):'—'
async function devices(...parameters) {
  const {stdout}=await promisify(execFile)(path.join(root,'build/display.exe'),parameters.map(String),
    {timeout:10000,windowsHide:true})
  return JSON.parse(stdout)
}
const screens=displayState(dir,devices)
let panel,host,rec,stopping=false,stage='подготовка',complete
const stopped=new Promise(resolve=>{complete=resolve})
function stop() {
  if (stopping) return
  stopping=true
  host?.server.drop()
  complete()
}
function ensureLive() { if (stopping) throw Error() }
function post(type,value) {
  if (!stopping && panel?.stdin.writable) panel.stdin.write(type+value+'\n')
}
function status(s) {
  stopPing?.()
  if (stopping) return
  rec.setConnected(s.state==='connected')
  if (channel) {
    channel.send('status',{state:s.state,ip:s.ip,until:s.until})
    if (s.state==='connected') stopPing=measurePing(host.server.peer.ws,ms=>channel.send('ping',ms))
  }
  const labels={waiting:'Сканируйте QR-код',joining:'Согласование WebRTC',
    connected:synthetic?'Тестовая картинка':'Виртуальный экран',reconnecting:'Ожидание возврата'}
  post('S',labels[s.state])
  if (s.state!=='waiting') return
  const image=qrcode(0,'M')
  image.addData(s.url+'/#'+s.code)
  image.make()
  const qr=image.createDataURL(7,28).split(',')[1]
  if (channel) return channel.send('invite',{qr,url:s.url,code:s.code.match(/.{4}/g).join(' ')})
  post('Q',qr)
  post('A',s.url)
  post('K',s.code.match(/.{4}/g).join(' '))
}
function display(kind,d) {
  if (channel) return channel.send(kind,d)
  if (kind==='tx') {
    const cap=d.fpsRequested===d.fpsLimit ? d.fpsLimit : d.fpsRequested+'→'+d.fpsLimit
    post('T',d.width+'×'+d.height+' · '+fmt(d.fps)+' FPS · лимит '+cap+' · L'+fmt(d.avcLevel/10))
  }
  if (kind==='rx') {
    const source=follow?(d.viewerPortrait===1?'Книж.':d.viewerPortrait===0?'Альб.':'Нет ориентации'):'Вывод'
    post('V',source+' · '+fmt(d.shown)+' FPS · Буфер '+fmt(d.bufferMs)+' мс · Фризы '+(d.freezes??'—'))
  }
  if (kind==='system') post('M','CPU '+fmt(d.cpu)+'%   GPU '+fmt(d.gpu)+'%   RAM '+fmt(d.ramMiB)+'   VRAM '+fmt(d.vramMiB)+' МиБ')
}
function toggleDesktop(requested=!verticalMode,peer) {
  if (stopping || synthetic || !host || rotating || !screens.owned) return false
  if (requested===verticalMode) return true
  const stale=()=>peer && (host.server.peer!==peer || !peer.connected)
  rotating=rotateDesktop(dir,screens,devices,()=>{
    ensureLive()
    if (stale()) throw Error('session ended')
  }).then(vertical=>{
    verticalMode=vertical
    post('O',vertical?'portrait':'landscape')
    if (channel) return channel.send('orientation',vertical)
    console.log(vertical?'MttVDD portrait':'MttVDD landscape')
  }).catch(()=>{
    if (stopping || stale()) return
    fault('Не удалось повернуть MttVDD. Проверьте конфигурацию экранов.')
    process.exitCode=1
    stop()
  }).finally(()=>{rotating=undefined})
  return true
}
function control(line) {
  if (line==='stop') stop()
  if (line==='rotate') toggleDesktop()
  if (line==='reset' && !stopping) host?.server.reset()
}
async function openPanel() {
  panel=spawn(bin('media-panel'),check?['--check']:[],{stdio:['pipe','pipe','ignore'],windowsHide:true})
  await new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(Error()),10000)
    function closed() {clearTimeout(timer);stop();reject(Error())}
    panel.on('error',closed)
    panel.on('close',closed)
    panel.stdin.on('error',closed)
    createInterface({input:panel.stdout}).on('line',line=>{
      if (line==='ready') {clearTimeout(timer);resolve()}
      control(line)
    })
  })
}
async function run() {
  if (windowed) {
    channel=windowChannel(stop,control)
    await channel.opened
    ensureLive()
    if (args.includes('--probe')) {
      const [cards,list,recovery]=await Promise.all([interfaces(),devices(),
        fs.access(path.join(dir,'display-recovery.json')).then(()=>true,()=>false)])
      const vdd=list.filter(d=>d.vdd)
      channel.send('probe',{ips:cards.map(c=>c.address),available:vdd.length===1 && !vdd[0].primary,
        active:vdd.some(d=>d.active),recovery})
      return
    }
    if (check || !args.includes('--desktop')) throw Error('window mode')
  }
  if (args.includes('--list')) {
    for (const nic of await interfaces()) console.log(nic.address)
    return
  }
  if ([synthetic,check,args.includes('--desktop')].filter(Boolean).length!==1)
    throw Error('mode')
  if (follow && synthetic) {
    stage='--follow-phone доступен только для --desktop'
    throw Error('mode')
  }
  stage='параметры изображения'
  const fps=Number(option('fps')??60)
  const mbps=Number(option('mbps')??12)
  const short=Number(option('size')??1080)
  if (![30,60,120].includes(fps) || ![5,12,24].includes(mbps) || (synthetic && short!==1080)) throw Error('mode')
  size=dimensions(portrait,short)
  await fs.mkdir(dir,{recursive:true})
  stage='окно и уведомления о блокировке Windows'
  if (!channel) await openPanel()
  if (check) { console.log('Panel ready'); return }
  ensureLive()
  stage='физический адаптер, при нескольких укажите --ip=...'
  const cards=await interfaces()
  const nic=option('ip')?cards.find(n=>n.address===option('ip')):cards.length===1?cards[0]:null
  if (!nic) throw Error()
  ensureLive()
  if (!synthetic) {
    stage='восстановление прошлого состояния MttVDD'
    await screens.restore(true)
    if ((await devices()).some(d=>d.vdd && d.active)) throw Error()
    ensureLive()
    stage='включение MttVDD'
    const attached=await screens.attach(size)
    if (channel) {
      const {width,height,hz}=attached.find(d=>d.vdd)
      channel.send('screen',{width,height,hz})
    }
    ensureLive()
    stage='поиск отдельного DXGI-выхода MttVDD на NVIDIA'
    await promisify(execFile)(bin('extend-media'),['--check-display'],{windowsHide:true,timeout:5000})
    ensureLive()
  }
  stage='локальный сервер или запись'
  rec=record(dir,option('record'),display,()=>warn('Диагностика неполна'),windowed?process.ppid:process.pid)
  if (rec.file) channel?channel.send('recording',path.basename(rec.file)):console.log(rec.file)
  host=nativeServer(nic,{synthetic,portrait,follow:follow?toggleDesktop:undefined,fps,mbps,status,sample:rec.sample,info:(kind,data)=>{
    if (channel) {
      if (kind==='recovery') warn('Восстановление дисплея…')
      if (kind==='negotiation failed') warn('Клиент не согласовал параметры видео.')
      if (kind==='workerClosed' && data?.code && !stopping)
        warn(data.code===5?'Ошибка NVENC. Проверьте драйвер NVIDIA.':'Передача прервана. Ожидаем повторное подключение.')
      return
    }
    if (kind==='recovery') post('T','Восстановление дисплея…')
    console.log(kind,data??'')
  }})
  await host.server.start()
  host.server.inspect(true)
  if (!synthetic) post('O',portrait?'portrait':'landscape')
  await stopped
}
process.on('SIGINT',stop)
process.on('SIGTERM',stop)
run().catch(e=>{
  if (!stopping || stage.startsWith('окно')) {
    fault(e.code==='EADDRINUSE'?'Порт 8787 уже занят. Закройте другой экземпляр Extend.':'Ошибка запуска — '+stage)
    if (e.stderr?.includes('SetDisplayConfig: 5')) fault('Windows отказала в изменении конфигурации дисплея.')
    const rc=e.stderr?.match(/ChangeDisplaySettingsEx returned (-?\d+)/)
    if (rc) fault('Windows отклонила режим '+size.width+'×'+size.height+' (код '+rc[1]+').')
    if (e.stderr?.includes('Windows did not apply display mode')) fault('Windows не применила запрошенное разрешение.')
    process.exitCode=1
  }
}).finally(async()=>{
  stop()
  panel?.stdin.end()
  const closing=host?.close()
  await rotating
  try { await screens.restore() } catch {
    fault('Проверьте положение MttVDD в настройках Windows. Журнал сохранён.')
    process.exitCode=1
  }
  await rec?.close()
  await closing
  channel?.close()
})
