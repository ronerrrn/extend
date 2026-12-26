// Check all four signed Gradle outputs before updating dist.
const { execFileSync } = require('node:child_process')
const fs = require('node:fs')
const path = require('node:path')
const { version } = require('../package.json')

// Public SHA-256 fingerprint of the permanent Extend Android release certificate
// (CN=Extend, OU=Android, O=Extend, used since v0.3.0). Public cert digests are
// not secrets; pinning prevents any accidental debug/mismatched release that
// would block in-place upgrades on user devices.
const RELEASE_CERT_SHA256 = '4dd7cb17762ad97e4bb30704d45ac3c84eea22d4bfc52c4a490a76cc9b9df3b0'
const MIN_VERSION_CODE = 301
const ABIS = ['arm64-v8a', 'armeabi-v7a', 'x86_64']

function expectedVersionCode(semver) {
  const m = String(semver).match(/^(\d+)\.(\d+)\.(\d+)(?:-.+)?$/)
  if (!m) throw Error(`Unsupported version format: ${semver}`)
  const code = Number(m[1]) * 10000 + Number(m[2]) * 100 + Number(m[3])
  return { code, prerelease: String(semver).includes('-') }
}

function parseBadging(info) {
  const firstLine = String(info).split(/\r?\n/)[0] || ''
  const appId = firstLine.match(/\bname='([^']+)'/)?.[1] || ''
  const versionCodeRaw = firstLine.match(/\bversionCode='(\d+)'/)?.[1]
  const versionName = firstLine.match(/\bversionName='([^']+)'/)?.[1] || ''
  const nativeCode = String(info).match(/^native-code:\s*(.*)$/m)?.[1]
    ?.replaceAll("'", '').trim().split(/\s+/).filter(Boolean).sort() || []
  return {
    appId,
    versionCode: versionCodeRaw == null ? null : Number(versionCodeRaw),
    versionName,
    nativeCode,
  }
}

function parseCertDigest(certOutput) {
  const digest = String(certOutput)
    .match(/^Signer #1 certificate SHA-256 digest:\s*([a-f0-9]+)/mi)?.[1]?.toLowerCase() || null
  const dn = String(certOutput)
    .match(/^Signer #1 certificate DN:\s*(.+)$/mi)?.[1]?.trim() || ''
  return { digest, dn }
}

function validateApkMetadata({
  file,
  variant,
  appId,
  version: targetVersion,
  local,
  allowDebugSigning,
  certOutput,
  badgingOutput,
  previousDigest,
  expectedReleaseDigest = RELEASE_CERT_SHA256,
}) {
  const { digest, dn } = parseCertDigest(certOutput)
  if (!digest) throw Error(`Missing APK signature certificate: ${file}`)
  if (previousDigest && digest !== previousDigest) {
    throw Error(`Mismatched signatures across ABI splits: ${file}`)
  }
  if (!local && !allowDebugSigning) {
    if (/CN=Android Debug\b/i.test(dn)) {
      throw Error(
        `Refusing to ship debug-signed release APK (${file}). ` +
        `Build with scripts/android-release.ps1 (EXTEND_KEYSTORE_*) so upgrades over v0.3.0+ work in place.`,
      )
    }
    if (digest !== expectedReleaseDigest.toLowerCase()) {
      throw Error(
        `Wrong release signing certificate for ${file}: got ${digest}, ` +
        `expected ${expectedReleaseDigest} (CN=Extend, OU=Android, O=Extend). ` +
        `Using a different key would break in-place updates for existing users.`,
      )
    }
  }

  const meta = parseBadging(badgingOutput)
  if (meta.appId !== appId || meta.versionName !== targetVersion) {
    throw Error(`Wrong Android package or version: ${file} (got ${meta.appId} ${meta.versionName}, expected ${appId} ${targetVersion})`)
  }
  const { code: expectedCode, prerelease } = expectedVersionCode(targetVersion)
  if (meta.versionCode == null || meta.versionCode < MIN_VERSION_CODE) {
    throw Error(`Invalid Android versionCode in ${file}: got ${meta.versionCode}, must be >= ${MIN_VERSION_CODE}`)
  }
  if (!prerelease && meta.versionCode !== expectedCode) {
    throw Error(`Wrong Android versionCode in ${file}: got ${meta.versionCode}, expected ${expectedCode} for ${targetVersion}`)
  }
  if (prerelease && meta.versionCode < expectedCode) {
    throw Error(`Android versionCode too low in ${file}: got ${meta.versionCode}, expected >= ${expectedCode} for ${targetVersion}`)
  }

  const expectedAbis = variant === 'universal' ? [...ABIS].sort() : [variant]
  if (meta.nativeCode.join(',') !== expectedAbis.join(',')) {
    throw Error(`Wrong ABI in ${file}: got [${meta.nativeCode.join(',')}], expected [${expectedAbis.join(',')}]`)
  }
  return digest
}

function runCli(argv = process.argv.slice(2)) {
  const root = path.resolve(__dirname, '..')
  const local = argv.includes('--local')
  const allowDebugSigning = argv.includes('--allow-debug-signing')
  const build = local ? 'local' : 'release'
  const appId = local ? 'io.extend.android.local' : 'io.extend.android'
  const release = path.join(root, 'android/app/build/outputs/apk', build)
  const dist = path.join(root, 'dist')
  const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT
  if (!sdk) throw Error('Set ANDROID_HOME and install Android SDK Build Tools.')
  const base = path.join(sdk, 'build-tools')
  const latest = fs.readdirSync(base).filter(v => /^\d+\.\d+\.\d+$/.test(v))
    .sort((a, b) => a.localeCompare(b, 'en', { numeric: true })).at(-1)
  if (!latest) throw Error('No Android SDK Build Tools')
  const tools = path.join(base, latest)
  const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin/java') : 'java'
  const options = { encoding: 'utf8', windowsHide: true }

  let signer = null
  const files = ['universal', ...ABIS].map(variant => {
    const file = path.join(release, 'app-' + variant + '-' + build + '.apk')
    const certOutput = execFileSync(java, ['-jar', path.join(tools, 'lib/apksigner.jar'), 'verify', '--print-certs', file], options)
    const badgingOutput = execFileSync(path.join(tools, 'aapt2'), ['dump', 'badging', file], options)
    signer = validateApkMetadata({
      file,
      variant,
      appId,
      version,
      local,
      allowDebugSigning,
      certOutput,
      badgingOutput,
      previousDigest: signer,
    })
    const prefix = local ? 'Extend-Android-Local' : 'Extend-Android'
    const name = prefix + (variant === 'universal' ? '' : '-' + variant) + '.apk'
    return { file, name }
  })

  fs.mkdirSync(dist, { recursive: true })
  for (const { file, name } of files) {
    fs.copyFileSync(file, path.join(dist, name))
    console.log(name, fs.statSync(file).size, 'bytes')
  }
  console.log(`Verified ${build} signer SHA-256: ${signer}`)
}

if (require.main === module) {
  runCli()
}

module.exports = {
  RELEASE_CERT_SHA256,
  MIN_VERSION_CODE,
  expectedVersionCode,
  parseBadging,
  parseCertDigest,
  validateApkMetadata,
}
