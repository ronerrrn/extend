const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const {
  RELEASE_CERT_SHA256,
  MIN_VERSION_CODE,
  expectedVersionCode,
  validateApkMetadata,
} = require('../scripts/android-dist')

const root = path.resolve(__dirname, '..')

const sampleBadging = ({
  appId = 'io.extend.android',
  versionCode = 301,
  versionName = '0.3.1',
  abis = "'arm64-v8a' 'armeabi-v7a' 'x86_64'",
} = {}) =>
  `package: name='${appId}' versionCode='${versionCode}' versionName='${versionName}' platformBuildVersionName='16'\n` +
  `native-code: ${abis}\n`

const releaseCert =
  `Signer #1 certificate DN: CN=Extend, OU=Android, O=Extend\n` +
  `Signer #1 certificate SHA-256 digest: ${RELEASE_CERT_SHA256}\n`

const debugCert =
  `Signer #1 certificate DN: C=US, O=Android, CN=Android Debug\n` +
  `Signer #1 certificate SHA-256 digest: 1df252c74b07ccf1d58bf6c088d5c068dc74d7a6322aff8b92f78807a05cb5b5\n`

const wrongReleaseCert =
  `Signer #1 certificate DN: CN=Other, O=Other\n` +
  `Signer #1 certificate SHA-256 digest: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n`

test('package.json and Android build.gradle.kts keep synchronized versionName, versionCode and applicationId', () => {
  const pkg = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'))
  const gradle = fs.readFileSync(path.join(root, 'android/app/build.gradle.kts'), 'utf8')
  const appId = gradle.match(/applicationId\s*=\s*"([^"]+)"/)?.[1]
  const versionName = gradle.match(/versionName\s*=\s*"([^"]+)"/)?.[1]
  const versionCode = Number(gradle.match(/versionCode\s*=\s*(\d+)/)?.[1])

  assert.equal(appId, 'io.extend.android')
  assert.equal(versionName, pkg.version)
  assert.ok(Number.isInteger(versionCode) && versionCode >= MIN_VERSION_CODE)
  const { code, prerelease } = expectedVersionCode(pkg.version)
  if (prerelease) assert.ok(versionCode >= code)
  else assert.equal(versionCode, code)
})

test('android-dist accepts official release cert and rejects debug or foreign certs for public release', () => {
  const digest = validateApkMetadata({
    file: 'app-universal-release.apk',
    variant: 'universal',
    appId: 'io.extend.android',
    version: '0.3.1',
    local: false,
    allowDebugSigning: false,
    certOutput: releaseCert,
    badgingOutput: sampleBadging(),
    previousDigest: null,
  })
  assert.equal(digest, RELEASE_CERT_SHA256)

  assert.throws(() => validateApkMetadata({
    file: 'app-universal-release.apk',
    variant: 'universal',
    appId: 'io.extend.android',
    version: '0.3.1',
    local: false,
    allowDebugSigning: false,
    certOutput: debugCert,
    badgingOutput: sampleBadging(),
    previousDigest: null,
  }), /debug-signed release APK/i)

  assert.throws(() => validateApkMetadata({
    file: 'app-universal-release.apk',
    variant: 'universal',
    appId: 'io.extend.android',
    version: '0.3.1',
    local: false,
    allowDebugSigning: false,
    certOutput: wrongReleaseCert,
    badgingOutput: sampleBadging(),
    previousDigest: null,
  }), /Wrong release signing certificate/i)
})

test('android-dist allows debug cert for --local and enforces monotonically matching versionCode', () => {
  const localDigest = validateApkMetadata({
    file: 'app-arm64-v8a-local.apk',
    variant: 'arm64-v8a',
    appId: 'io.extend.android.local',
    version: '0.3.1',
    local: true,
    allowDebugSigning: false,
    certOutput: debugCert,
    badgingOutput: sampleBadging({ appId: 'io.extend.android.local', abis: "'arm64-v8a'" }),
    previousDigest: null,
  })
  assert.equal(localDigest, '1df252c74b07ccf1d58bf6c088d5c068dc74d7a6322aff8b92f78807a05cb5b5')

  // Forgetting to bump versionCode from 301 to 302 when bumping version to 0.3.2 must fail.
  assert.throws(() => validateApkMetadata({
    file: 'app-universal-release.apk',
    variant: 'universal',
    appId: 'io.extend.android',
    version: '0.3.2',
    local: false,
    allowDebugSigning: false,
    certOutput: releaseCert,
    badgingOutput: sampleBadging({ versionCode: 301, versionName: '0.3.2' }),
    previousDigest: null,
  }), /Wrong Android versionCode/)

  // Bumped versionCode 302 for 0.3.2 passes.
  assert.equal(validateApkMetadata({
    file: 'app-universal-release.apk',
    variant: 'universal',
    appId: 'io.extend.android',
    version: '0.3.2',
    local: false,
    allowDebugSigning: false,
    certOutput: releaseCert,
    badgingOutput: sampleBadging({ versionCode: 302, versionName: '0.3.2' }),
    previousDigest: null,
  }), RELEASE_CERT_SHA256)
})
