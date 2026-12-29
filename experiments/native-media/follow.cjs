'use strict'

// Install on this peer only. Feedback.accept checks HMAC, interval, subscription
// and sequence before the experimental field can reach the display controller.
function followViewer(peer,request,now=()=>performance.now()) {
  const feedback=peer.feedback
  const verify=feedback.accept.bind(feedback)
  let previous,handled,last=-Infinity
  feedback.accept=msg=>{
    const sample=verify(msg)
    if (!sample || !peer.connected) return sample
    const flag=JSON.parse(msg.body).viewerPortrait
    if (flag!==0 && flag!==1) {
      previous=undefined
      return sample
    }
    sample.viewerPortrait=flag
    const time=now()
    // Two consecutive reports suppress transient rotations during initial layout.
    if (flag===previous && flag!==handled && time-last>=5000 && request(flag===1,peer)) {
      last=time
      handled=flag
    }
    previous=flag
    return sample
  }
}
module.exports={followViewer}
