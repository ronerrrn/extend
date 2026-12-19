async function captureVirtual({ width, height, fps }) {
  const stream = await navigator.mediaDevices.getDisplayMedia({
    video: {
      width: { ideal: width, max: width }, height: { ideal: height, max: height },
      frameRate: { ideal: fps, max: fps }, cursor: 'always'
    },
    audio: false
  })
  const track = stream.getVideoTracks()[0]
  track.contentHint = 'motion'
  return track
}
