// Check all four signed Gradle outputs before updating dist.
const {execFileSync}=require('node:child_process')
const fs=require('node:fs')
const path=require('node:path')
const {version}=require('../package.json')
const root=path.resolve(__dirname,'..')
const local=process.argv.includes('--local')
const build=local?'local':'release'
const appId=local?'io.extend.android.local':'io.extend.android'
const release=path.join(root,'android/app/build/outputs/apk',build)
const dist=path.join(root,'dist')
const sdk=process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT
if (!sdk) throw Error('Set ANDROID_HOME and install Android SDK Build Tools.')
const base=path.join(sdk,'build-tools')
const latest=fs.readdirSync(base).filter(v=>/^\d+\.\d+\.\d+$/.test(v))
  .sort((a,b)=>a.localeCompare(b,'en',{numeric:true})).at(-1)
if (!latest) throw Error('No Android SDK Build Tools')
const tools=path.join(base,latest)
const java=process.env.JAVA_HOME?path.join(process.env.JAVA_HOME,'bin/java'):'java'
const abis=['arm64-v8a','armeabi-v7a','x86_64']
const options={encoding:'utf8',windowsHide:true}
let signer
const files=['universal',...abis].map(variant=>{
  const file=path.join(release,'app-'+variant+'-'+build+'.apk')
  const certs=execFileSync(java,['-jar',path.join(tools,'lib/apksigner.jar'),'verify','--print-certs',file],options)
  const digest=certs.match(/^Signer #1 certificate SHA-256 digest: ([a-f0-9]+)/mi)?.[1]
  if (!digest || signer && digest!==signer) throw Error('Mismatched signatures')
  signer=digest
  const info=execFileSync(path.join(tools,'aapt2'),['dump','badging',file],options)
  const pkg=info.split('\n')[0]
  if (!pkg.startsWith("package: name='"+appId+"' ") || !pkg.includes("versionName='"+version+"'"))
    throw Error('Wrong Android package or version: '+file)
  const expected=variant==='universal'?abis:[variant]
  const actual=info.match(/^native-code: (.*)$/m)?.[1].replaceAll("'","").trim().split(/\s+/).sort()
  if (actual?.join()!==expected.join()) throw Error('Wrong ABI: '+file)
  const prefix=local?'Extend-Android-Local':'Extend-Android'
  const name=prefix+(variant==='universal'?'':'-'+variant)+'.apk'
  return {file,name}
})
fs.mkdirSync(dist,{recursive:true})
for (const {file,name} of files) {
  fs.copyFileSync(file,path.join(dist,name))
  console.log(name,fs.statSync(file).size,'bytes')
}
