'use strict'
// Stage only tracked sources in a new directory. Never change the published client.
const fs=require('node:fs')
const path=require('node:path')
const {execFileSync}=require('node:child_process')
const root=path.resolve(__dirname,'../..')
const source=path.join(root,'android')
function stage() {
  const files=execFileSync('git',['ls-files','-z','--','android'],{cwd:root,encoding:'utf8'}).split('\0').filter(Boolean)
  const cache=path.join(root,'.cache')
  fs.mkdirSync(cache,{recursive:true})
  const dir=fs.mkdtempSync(path.join(cache,'viewer-'))
  for (const file of files) {
    const rel=path.relative(source,path.join(root,file))
    if (rel.startsWith('..') || /\.(jks|keystore)$|signing\.env|local\.properties/i.test(rel)) throw Error('unexpected input')
    const out=path.join(dir,rel)
    fs.mkdirSync(path.dirname(out),{recursive:true})
    fs.copyFileSync(path.join(root,file),out,fs.constants.COPYFILE_EXCL)
  }
  function edit(rel,changes) {
    const file=path.join(dir,rel)
    let text=fs.readFileSync(file,'utf8').replaceAll('\r\n','\n')
    for (const [before,after] of changes) {
      if (text.split(before).length!==2) throw Error('unexpected source layout in '+rel)
      text=text.replace(before,()=>after)
    }
    fs.writeFileSync(file,text)
  }
  edit('app/build.gradle.kts', [['applicationIdSuffix = ".local"','applicationIdSuffix = ".portraitlab"']])
  edit('app/src/local/res/values/strings.xml',[['>Extend Local<','>Extend Portrait Lab<']])
  edit('core/diagnostics/src/main/kotlin/io/extend/android/core/diagnostics/WebRtcStatsCalculator.kt',[
    ['fun toDesktopFeedbackJson(snapshot: ReceiverDiagnosticsSnapshot)', 'fun toDesktopFeedbackJson(snapshot: ReceiverDiagnosticsSnapshot, portrait: Boolean? = null)'],
    ['return MinimalJson.writeObject(fields)',`portrait?.let { fields.add("viewerPortrait" to if (it) 1 else 0) }
            return MinimalJson.writeObject(fields)`]
  ])
  edit('feature/webrtc/src/main/kotlin/io/extend/android/feature/webrtc/ExtendSessionController.kt',[
    ['    fun bindVideoRenderer(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {',`    private var viewer: SurfaceViewRenderer? = null

    fun bindVideoRenderer(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {
        viewer = renderer`],
    ['        engine.unbindRenderer(renderer)',`        if (viewer === renderer) viewer = null
        engine.unbindRenderer(renderer)`],
    ['val snapshot = desktopStatsCalculator.update(sample)',`val snapshot = desktopStatsCalculator.update(sample)
                                    // Read the activity window on the main thread. The fitted video can be letterboxed.
                                    val window = viewer?.takeIf { it.isAttachedToWindow }?.rootView
                                    val portrait = window?.takeIf { it.width > 0 && it.height > 0 && it.width != it.height }
                                        ?.let { it.height > it.width }`],
    ['WebRtcStatsCalculator.toDesktopFeedbackJson(snapshot)','WebRtcStatsCalculator.toDesktopFeedbackJson(snapshot, portrait)']
  ])
  return dir
}
if (require.main===module) console.log(stage())
module.exports={stage}
