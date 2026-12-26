# Extend — Agent & Release Rules

These rules apply to every AI coding agent and contributor working in this repository.

## 1. Android Release Signing & In-Place Upgrades (CRITICAL)

Published `Extend-Android.apk` releases MUST ALWAYS install as an in-place upgrade over previous published versions (`v0.3.0+`) without requiring users to uninstall the app.

- **Keep `applicationId` unchanged**: `io.extend.android` in `android/app/build.gradle.kts`.
- **Use the permanent release signing certificate**:
  - Expected `Signer #1 certificate DN`: `CN=Extend, OU=Android, O=Extend`
  - Expected `Signer #1 certificate SHA-256`: `4dd7cb17762ad97e4bb30704d45ac3c84eea22d4bfc52c4a490a76cc9b9df3b0`
  - Always build public Android releases with:
    ```powershell
    powershell.exe -NoProfile -File .\scripts\android-release.ps1
    ```
    It loads `EXTEND_KEYSTORE_PATH`, `EXTEND_KEYSTORE_PASSWORD`, `EXTEND_KEY_ALIAS`, `EXTEND_KEY_PASSWORD` from the environment (or silently from `%USERPROFILE%\.extend-signing\signing.env.txt` on the maintainer's PC), runs `:app:assembleRelease`, and verifies the exact release certificate via `npm.cmd run android:dist`.
- **NEVER publish debug-signed or local APKs to GitHub Releases**:
  - Never use `-Pextend.useDebugSigning=true` for a GitHub Release.
  - Never upload `Extend-Android-Local*.apk` to GitHub Releases (the `local` buildType exists solely for side-by-side local testing with a debug key).
- **Always bump versions together before releasing**:
  - `package.json` → `version` (e.g. `0.3.2` or `0.4.0`)
  - `android/app/build.gradle.kts` → `versionName` (exact match with `package.json`) and `versionCode` (strictly increasing integer following `major * 10000 + minor * 100 + patch`, e.g. `0.3.1` → `301`, `0.3.2` → `302`, `0.4.0` → `400`).
  - Both `npm.cmd test` (`tests/android-release.test.js`) and `npm.cmd run android:dist` fail closed if `versionCode`, `versionName`, `applicationId`, or the release signing certificate do not match.

## 2. Secrets & Privacy (CRITICAL)

- **NEVER** commit, print, echo, or paste into chat/logs:
  - `.jks` / `.keystore` files, `signing.env.txt`, `EXTEND_KEYSTORE_*` values;
  - `GH_TOKEN` / GitHub tokens;
  - pairing codes, `resumeKey`, HMAC proofs, or raw SDP credentials (`ice-pwd`, `ice-ufrag`, `fingerprint`).
- The public SHA-256 certificate digest pinned in `scripts/android-dist.js` is public metadata embedded in every published APK and is safe to commit.

## 3. GitHub Release Procedure

1. Update version in `package.json` and `android/app/build.gradle.kts` (`versionName` + `versionCode`).
2. Update download links in `README.md` to the new tag **before** building the Windows installer (so the bundled `README.md` inside `Extend-Setup.exe` matches the release).
3. Run tests:
   - `npm.cmd test`
   - `.\android\gradlew.bat -p android test --no-daemon`
   - On Windows with MttVDD: `npm.cmd run test:recovery` and `npm.cmd run test:stream -- --portable --panel --close-window`
4. Build final release artifacts:
   - Windows: `npm.cmd run installer` → `dist\Extend-Setup.exe`
   - Android: `powershell.exe -NoProfile -File .\scripts\android-release.ps1` → `dist\Extend-Android.apk`
5. Commit, create annotated tag `vX.Y.Z`, push `main` and tag `vX.Y.Z`.
6. Create the GitHub Release attaching **only** `dist\Extend-Setup.exe` and `dist\Extend-Android.apk` (unless the user explicitly asks for additional assets) and include their SHA-256 checksums in the release notes.

## 4. Compatibility & Engineering Invariants

- Maintain compatibility with browser clients (including iOS Safari — always keep H.264 `42e01f` in SDP offers alongside hardware profiles `42001f`/`4d001f`/`640032`).
- Keep `npm.cmd run test:stream -- --software` (VP8) and `--legacy-client` working.
- Validate performance claims with real measurements; never guess or fabricate benchmark numbers.
