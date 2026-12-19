// Applied before the first renderer is created. Keep in sync with the pinned
// Electron build and rebenchmark on upgrades (see PERFORMANCE.md).
function configureStreaming(commandLine) {
  if (commandLine.hasSwitch('software')) {
    commandLine.appendSwitch('disable-accelerated-video-encode')
    return
  }
  if (commandLine.hasSwitch('default-pacing') || commandLine.hasSwitch('force-fieldtrials')) return
  // Screen sharing has its own ALR pacer. Permit short packet bursts after
  // static content. Change only the pacing factor and queue target (ms).
  // WebRTC continues to set encoder bitrate and detect congestion.
  commandLine.appendSwitch('force-fieldtrials','WebRTC-ProbingScreenshareBwe/1.25,35,80,40,-60,3/')
}
module.exports={configureStreaming}
