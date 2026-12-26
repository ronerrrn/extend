# Build and verify the release-signed Extend-Android.apk (compatible with in-place upgrades over v0.3.0+).
# Never prints or logs keystore credentials.
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $repoRoot
try {
  if (-not $env:JAVA_HOME -and (Test-Path 'D:\DevTools\jdk-21')) {
    $env:JAVA_HOME = 'D:\DevTools\jdk-21'
  }
  if (-not $env:ANDROID_HOME -and (Test-Path 'D:\DevTools\android-sdk')) {
    $env:ANDROID_HOME = 'D:\DevTools\android-sdk'
  }
  if (-not $env:GRADLE_USER_HOME -and (Test-Path 'D:\DevTools\gradle-home')) {
    $env:GRADLE_USER_HOME = 'D:\DevTools\gradle-home'
  }

  $required = @(
    'EXTEND_KEYSTORE_PATH',
    'EXTEND_KEYSTORE_PASSWORD',
    'EXTEND_KEY_ALIAS',
    'EXTEND_KEY_PASSWORD'
  )

  $missing = $required | Where-Object { -not [Environment]::GetEnvironmentVariable($_, 'Process') }
  if ($missing.Count -gt 0) {
    $defaultEnvFile = Join-Path $env:USERPROFILE '.extend-signing\signing.env.txt'
    if (Test-Path $defaultEnvFile) {
      foreach ($raw in Get-Content $defaultEnvFile) {
        $line = $raw.Trim()
        if (-not $line -or $line.StartsWith('#')) { continue }
        if ($line -match '^(?:\$env:|export\s+)?(EXTEND_[A-Z0-9_]+)\s*=\s*(.+)$') {
          $k = $matches[1]
          $v = $matches[2].Trim()
          if (($v.StartsWith('"') -and $v.EndsWith('"')) -or ($v.StartsWith("'") -and $v.EndsWith("'"))) {
            $v = $v.Substring(1, $v.Length - 2)
          }
          if (-not [Environment]::GetEnvironmentVariable($k, 'Process')) {
            [Environment]::SetEnvironmentVariable($k, $v, 'Process')
          }
        }
      }
    }
  }

  $stillMissing = $required | Where-Object { -not [Environment]::GetEnvironmentVariable($_, 'Process') }
  if ($stillMissing.Count -gt 0) {
    throw ("Missing Android release signing env vars: " + ($stillMissing -join ', ') +
      ". Set them or place signing.env.txt under %USERPROFILE%\.extend-signing\. " +
      "Never publish a debug-signed APK (-Pextend.useDebugSigning=true) to GitHub Releases.")
  }

  $keystorePath = [Environment]::GetEnvironmentVariable('EXTEND_KEYSTORE_PATH', 'Process')
  if (-not (Test-Path $keystorePath)) {
    throw "EXTEND_KEYSTORE_PATH does not exist: $keystorePath"
  }

  Write-Host 'Building release-signed Android APK...'
  & '.\android\gradlew.bat' -p android :app:assembleRelease --no-daemon
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

  Write-Host 'Verifying certificate, versionCode, versionName, and ABI splits...'
  npm.cmd run android:dist
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

  $apk = Join-Path $repoRoot 'dist\Extend-Android.apk'
  $hash = (Get-FileHash -Algorithm SHA256 $apk).Hash
  Write-Host "Ready: $apk"
  Write-Host "SHA-256: $hash"
} finally {
  Pop-Location
}
