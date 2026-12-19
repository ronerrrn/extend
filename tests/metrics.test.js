const test = require('node:test')
const assert = require('node:assert/strict')
const { readTx,readRx } = require('../app/metrics')
const map = (...items)=>new Map(items.map(item=>[item.id,item]))
test('sender uses the report interval for FPS, payload bit rate and encode time',()=>{
  const read=(n,prev)=>readTx(map(
    {id:'tx',kind:'video',type:'outbound-rtp',timestamp:2000*n,mediaSourceId:'src',
      framesEncoded:n*100,bytesSent:n*2000000,totalEncodeTime:0.5*n},
    {id:'src',timestamp:n*2000,frames:n*120}),prev)
  const first=read(0)
  assert.equal(first.data.fps,null)
  const result=read(1,first)
  assert.equal(result.data.fps,50)
  assert.equal(result.data.capture,60)
  assert.equal(result.data.mbps,8)
  assert.equal(result.data.encodeMs,5)
  assert.equal(result.data.rtt,null)
  assert.equal(read(0,result).data.fps,null)
})
test('receiver separates decode, display, jitter, loss, cumulative freezes and interval buffer delay',()=>{
  const read=(n,prev)=>readRx(map({id:'rx',kind:'video',type:'inbound-rtp',timestamp:n*2000,
    framesDecoded:n*100,totalDecodeTime:n*.2,jitter:.006,packetsReceived:n*99,packetsLost:n,
    freezeCount:2,totalFreezesDuration:.45,jitterBufferDelay:n*2,jitterBufferEmittedCount:n*100}),
    {getVideoPlaybackQuality:()=>({totalVideoFrames:n*100,droppedVideoFrames:n*10})},prev)
  const x=read(1,read(0).sample).data
  assert.deepEqual([x.decode,x.shown,x.jitterMs,x.loss,x.decodeMs,x.bufferMs,x.freezes,x.freezeMs],
    [50,45,6,1,2,20,2,450])
  assert.equal(x.variationMs,null)
  assert.equal(read(1,read(1).sample).data.decodeMs,null)
})
