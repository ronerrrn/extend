function createPanel(api) {
  const panel=document.querySelector('#diagnostics')
  const container=document.querySelector('#metrics')
  const summary=document.querySelector('#summary')
  const cells=new Map()
  const n=(v,unit='',digits=1)=>Number.isFinite(v) ? v.toFixed(digits)+unit : '—'
  const ms=v=>n(v,' мс')
  const pct=v=>n(v,'%')
  const count=v=>n(v,'',0)
  const size=(w,h)=>w && h ? w+' × '+h : '—'
  const yes=v=>v==null?'—':v?'Да':'Нет'
  const limit={none:'нет',cpu:'CPU',bandwidth:'сеть',other:'другое'}
  const groups=[
    ['Отправитель',[
      ['Захват',t=>n(t.capture,' FPS')],['Кодирование',t=>n(t.fps,' FPS')],
      ['Отправка',t=>n(t.sent,' FPS')],['Источник',t=>size(t.sourceWidth,t.sourceHeight)],
      ['Поток',t=>size(t.width,t.height)],['На кодирование',t=>ms(t.encodeMs)],
      ['CPU Extend',(_t,_r,s)=>pct(s.cpu)],['GPU целиком¹',(_t,_r,s)=>pct(s.gpu)],
      ['Кодировщик GPU¹',(_t,_r,s)=>pct(s.busy)],['Сеанс NVENC',(_t,_r,s)=>yes(s.active)],
      ['NVENC, кадр',(_t,_r,s)=>ms(s.hwMs)],['Реализация',t=>t.encoder||'—',true]
    ]],
    ['Сеть',[
      ['Битрейт',t=>n(t.mbps,' Мбит/с',2)],['Цель WebRTC',t=>n(t.target,' Мбит/с')],
      ['Оценка канала',t=>n(t.available,' Мбит/с')],['Ограничение',t=>limit[t.quality]||'—'],
      ['Очередь пакета',t=>ms(t.queueMs)],['RTT',t=>ms(t.rtt)],
      ['Джиттер',(_t,r)=>ms(r.jitterMs)],['Буфер приёма',(_t,r)=>ms(r.bufferMs)],
      ['Потери за период',(_t,r)=>n(r.loss,'%',2)],['Потеряно пакетов',(_t,r)=>count(r.lost)],
      ['Повторно отправлено',t=>count(t.retransmit)]
    ]],
    ['Приёмник',[
      ['Декодирование',(_t,r)=>n(r.decode,' FPS')],['Видеоплеер',(_t,r)=>n(r.shown,' FPS')],
      ['Разрешение',(_t,r)=>size(r.width,r.height)],['На декодирование',(_t,r)=>ms(r.decodeMs)],
      ['Разброс интервалов σ',(_t,r)=>ms(r.variationMs)],['Пропуски WebRTC',(_t,r)=>count(r.dropped)],
      ['Паузы EGL > 50 мс',(_t,r)=>r.downstreamGaps!=null ? count(r.renderGaps)+' (акт. '+count(r.downstreamGaps)+')' : count(r.renderGaps)],
      ['Макс. пауза EGL',(_t,r)=>ms(r.maxGapMs)],['Пропуски плеера',(_t,r)=>count(r.playerDrops)],['Фризы',(_t,r)=>count(r.freezes)],
      ['Сумма пауз',(_t,r)=>ms(r.freezeMs)],['Декодер',(_t,r)=>r.decoder||'—',true]
    ]]
  ]
  for (const [title,rows] of groups) {
    const dl=document.createElement('dl')
    const heading=document.createElement('h3')
    heading.textContent=title
    dl.append(heading)
    for (const [label,format,long] of rows) {
      const row=document.createElement('div')
      if(long) row.className='long'
      const dt=document.createElement('dt'), dd=document.createElement('dd')
      dt.textContent=label
      row.append(dt,dd)
      dl.append(row)
      cells.set(dd,format)
    }
    container.append(dl)
  }
  let tx={},rx={},system={},received=0
  function render() {
    if (!panel.open) return
    if (Date.now()-received>6500) rx={}
    for (const [dd,format] of cells) {
      const value=format(tx,rx,system)
      if(dd.textContent!==value) dd.textContent=value
    }
  }
  panel.ontoggle=()=>{
    api.inspect(panel.open)
    if (panel.open) {
      render()
      panel.scrollIntoView({block:'nearest'})
    } else { system={};rx={} }
  }
  return {
    tx(data) {
      tx=data||{}
      if (!data) { rx={}; system={} }
      const text=tx.width ? size(tx.width,tx.height)+'  ·  '+(tx.codec||'') : ''
      if(summary.textContent!==text) summary.textContent=text
      render()
    },
    rx(data) { rx=data; received=Date.now();render() },
    system(data) { system=data;render() }
  }
}
