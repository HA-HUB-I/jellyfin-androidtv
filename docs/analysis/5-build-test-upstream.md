# 5. Build, test, upstream workflow (Jellyfin Android TV)

Repo: `<repo>` (origin = https://github.com/jellyfin/jellyfin-androidtv, GPL-2.0).
Note: `git describe` says `v0.20.1-43-g640683f4f` although tag `v0.20.2` exists; HEAD is on `master` (just after v0.20.1 plus
later commits), so `master` is NOT exactly v0.20.2. Check with `git merge-base --is-ancestor v0.20.2 HEAD`.
Hint: all commands below are PowerShell. Set up once per shell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
$env:ANDROID_HOME = "<android-sdk>"          # local.properties already has sdk.dir=<android-sdk>
$env:Path = "$env:JAVA_HOME\bin;<android-sdk>\platform-tools;$env:Path"
Set-Location <repo>
```

## 1. Project contribution rules

- `README.md`: larger features -> open an issue first to discuss. `master` is the only PR target, it is unstable; forks for
  production should base on the latest `release-x.y.z` branch (README "Branching"). Remote branches: `master`, `release`,
  `release-0.11.z` ... Release branches get maintainer cherry-picks only.
- No CONTRIBUTING.md in the repo; the PR template links https://chris.beams.io/posts/git-commit/ and
  https://jellyfin.org/docs/general/contributing/issues/. `.github/pull_request_template.md` sections: **Changes**, **Code assistance**
  (must disclose LLM use: what was generated/explained), **Issues** (`Fixes #123`). Title: short, imperative ("Fix X", not "Fixed X").
- Translations: only via Weblate; PRs that touch `values-*/strings.xml` translations are not accepted. Only edit
  `app/src/main/res/values/strings.xml` (English) for new strings.
- `CODEOWNERS` (root): `@nielsvanvelzen` owns `.github/workflows`, `gradle/`, `buildSrc/`, build files, `android-lint.xml`,
  `detekt.yaml`, and `/playback/`. Expect him as reviewer for anything touching playback.
- Issue templates in `.github/ISSUE_TEMPLATE/` (`bug-report.yaml`, `bug-report-playback.yaml`, `feature-request.yaml`).
- Style: `.editorconfig` -> Kotlin/KTS use **tabs** (width 4), max line 140, final newline, no wildcard imports, no trailing whitespace
  (md/yaml excepted). Match this exactly or detekt/reviewers complain.
- detekt (`detekt.yaml`): `maxIssues: 0`, so any finding fails CI. TooManyFunctions threshold 15, ReturnCount max 6, TODO/FIXME allowed
  (only `STOPSHIP:` forbidden), Composable functions exempt from FunctionNaming.
- Android lint (`android-lint.xml`): errors for `LogNotTimber` (never use `android.util.Log`, use Timber), `BinaryOperationInTimber`,
  `FragmentTagUsage`, `RequiredSize`; `EasterEgg` fatal. `app/build.gradle.kts` lint: `abortOnError = false` but CI uploads SARIF.
- Renovate: `renovate.json` extends `github>jellyfin/.github//renovate-presets/gradle` (dependency bumps are bot PRs; do not bump
  versions in feature PRs). Dependencies live in `gradle/libs.versions.toml`.
- CI on PR (`.github/workflows/`): `app-build.yaml` (`./gradlew assembleDebug`), `app-test.yaml` (`./gradlew test`),
  `app-lint.yaml` (`./gradlew detekt lint`), `gradlew-validate.yaml`, `repo-merge-conflict.yaml` (labels conflicts), `repo-stale.yaml`,
  `repo-triage.yaml`. All use JDK from `.tools-versions` (`java 21`), temurin.
- Before opening each PR run locally: `.\gradlew.bat detekt lint test assembleDebug` (mirror of the 3 CI jobs).

## 2. Tests

- Frameworks: JUnit Platform (`testOptions.unitTests.all { useJUnitPlatform() }` in `app/build.gradle.kts`), Kotest
  (`kotest.runner.junit5`, `kotest.assertions`), MockK. No instrumented (androidTest) tests, no `app/src/androidTest`.
- Locations: `app/src/test/kotlin/` (`ui/livetv/TvManagerTests.kt`, `ui/playback/VideoSpeedControllerTests.kt`,
  `ui/playback/overlay/CustomSeekProviderTests.kt`, `util/TimeUtilsTests.kt`, `util/AndroidVersionTest.kt`,
  `util/profile/codec/{Av1,Avc,Hevc}CodecCapabilitiesTest.kt`) and `preference/src/test/kotlin/PreferenceStoreTests.kt`.
  Live TV relevant: `TvManagerTests.kt` (extend it for any TvManager/guide-logic change).
- Commands (PowerShell, from repo root):

```powershell
.\gradlew.bat test                                   # everything, as CI
.\gradlew.bat :app:testDebugUnitTest                 # app module only
.\gradlew.bat :app:testDebugUnitTest --tests "*TvManagerTests*"   # single class (kotest specs: filter by class)
.\gradlew.bat :preference:test
.\gradlew.bat detekt lint                            # static analysis; reports in build\reports\detekt\, app\build\reports\
```
- Test reports: `app\build\reports\tests\testDebugUnitTest\index.html`.

## 3. Variants, signing, versioning

- No product flavors; two build types only (`app/build.gradle.kts`):
  - `debug`: `applicationIdSuffix = ".debug"` -> `org.jellyfin.androidtv.debug`, app label "Jellyfin Debug"
    (`app_name_debug` in `app/src/main/res/values/strings.xml`), `DEVELOPMENT` BuildConfig true when versionCode < 100.
    Content provider authorities use `${applicationId}.content` etc. so debug and release coexist.
  - `release`: minify + shrink resources (R8, `app/proguard-rules.pro`), applicationId `org.jellyfin.androidtv`, label "Jellyfin",
    `signingConfig = signingConfigs.findByName("release")`.
- Signing config `release` is created ONLY if all four are given, as Gradle property (`-Pkeystore.file=...`, `~/.gradle/gradle.properties`)
  or environment variable (`KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`;
  helper `buildSrc/src/main/kotlin/Properties.kt`: dot->underscore, uppercase). Without them `assembleRelease` yields an UNSIGNED
  `app-release-unsigned`-style APK that cannot be installed.
- Version: `buildSrc/src/main/kotlin/VersionUtils.kt`. `versionName` = property `jellyfin.version` or env `JELLYFIN_VERSION`
  (leading `v` stripped), fallback `0.0.0-dev.1`. `versionCode` = MA*1000000 + MI*10000 + PA*100 + prerelease (99 for final), e.g.
  0.20.2 -> 0*1e6 + 20*1e4 + 2*100 + 99 = 200299. Output name: `jellyfin-androidtv-v<version>-<type>.apk`
  (`base.archivesName`).
- Official release CI (`.github/workflows/app-publish.yaml`, on tag `v*`, only if owner contains `jellyfin`): decodes secret
  `KEYSTORE` to `keystore.jks`, exports KEYSTORE_*/SIGNING_KEY_* env, runs `./gradlew assemble bundleRelease versionTxt` with
  `JELLYFIN_VERSION` from the tag, collects debug+release APK, release AAB, `version.txt`, uploads to the GitHub release and rsyncs
  to repo.jellyfin.org. (Our fork's workflow will skip automatically; we build locally.)
- Local debug APK: `app\build\outputs\apk\debug\jellyfin-androidtv-v0.0.0-dev.1-debug.apk` (version `0.0.0-dev.1` unless `-Pjellyfin.version=`).
- SDK flavour switch: `-Psdk.version=local|snapshot|unstable-snapshot` (see `gradle.properties`, default = released SDK).

## 4. Our own signed build (release-local)

Create a keystore once, OUTSIDE the repo, never commit it:

```powershell
keytool -genkeypair -v -keystore <keys-dir>\jf-local.jks -alias jflocal -keyalg RSA -keysize 4096 -validity 10000
```
Set these four Gradle properties in your user-level `gradle.properties` (never in the repo): `keystore.file` (path of the key file), `keystore.password`, `signing.key.alias` and `signing.key.password`. Then:

```powershell
.\gradlew.bat assembleRelease "-Pjellyfin.version=0.20.2-local.1"
# -> app\build\outputs\apk\release\jellyfin-androidtv-v0.20.2-local.1-release.apk
<android-sdk>\build-tools\<ver>\apksigner.bat verify --print-certs <apk>
```
Caveat: `versionName` "0.20.2-local.1" parses as pre-release 1 -> versionCode 200201 (lower than official 200299). Fine since the
applicationId differs (below), but do not reuse the official id with a lower code.

### Name / id / version scheme to coexist with the official app
Official = `org.jellyfin.androidtv`; the repo's debug = `org.jellyfin.androidtv.debug`. For ours use a third id so all three coexist:
- applicationId `org.jellyfin.androidtv.live` (Gradle: add a build type `local` with `initWith(release)` + `applicationIdSuffix = ".live"`,
  `resValue app_id/app_search_suggest_*` copied with the new id, `app_name` = "Jellyfin Live+"; keeps AuthorityProviders unique).
  Keep this change in `release-local` only, never in upstream PR branches.
- Do not use the id of the official app with our own signature: Android refuses the update (signature mismatch) and the user must
  uninstall (losing logins/settings).
- Version scheme: `<upstream>-live.<n>`, e.g. `0.20.2-live.1`; bump n per our build, reset when rebasing on a new upstream tag.
- Caution: the TV provider / launcher channel code uses the package; check `grep -rn "org.jellyfin.androidtv" app/src/main/res/xml app/src/main/AndroidManifest.xml`
  before shipping the third id (search suggest authority is already derived from `app_id`).

## 5. Install / update on the Fire TV (<tv-ip>:5555)

```powershell
$adb = "<android-sdk>\platform-tools\adb.exe"
& $adb connect <tv-ip>:5555
& $adb devices -l
& $adb -s <tv-ip>:5555 install -r app\build\outputs\apk\debug\jellyfin-androidtv-v0.0.0-dev.1-debug.apk
# -r keeps data; add -d to allow downgrade, -g to grant runtime perms (RECORD_AUDIO is the only dangerous one)
& $adb shell am start -n org.jellyfin.androidtv.debug/org.jellyfin.androidtv.ui.startup.StartupActivity
& $adb shell am force-stop org.jellyfin.androidtv.debug
& $adb shell pm clear org.jellyfin.androidtv.debug        # reset data
& $adb uninstall org.jellyfin.androidtv.debug
& $adb shell dumpsys package org.jellyfin.androidtv.debug | Select-String versionName,versionCode
& $adb shell monkey -p org.jellyfin.androidtv.debug -c android.intent.category.LEANBACK_LAUNCHER 1   # launcher-agnostic start
```
(Verify the launcher activity name with `pm resolve-activity` / `dumpsys package` if `StartupActivity` differs.) Fire TV drops ADB on
sleep; re-run `adb connect`. Gradle can also install: `.\gradlew.bat installDebug` (uses `ANDROID_SERIAL=<tv-ip>:5555`).

## 6. Logging

The app uses Timber with a plain `Timber.DebugTree` planted in `LogInitializer.kt` (all builds), so tags = calling class name
(no custom tags); android.util.Log is lint-forbidden. Useful commands:

```powershell
& $adb logcat -c
$pid1 = (& $adb shell pidof org.jellyfin.androidtv.debug).Trim()
& $adb logcat --pid=$pid1 -v time                                  # whole app
& $adb logcat --pid=$pid1 -v time *:W                              # warnings+
& $adb logcat -v time | Select-String "TvManager|LiveTv|Guide|ChannelManager|Playback|ExoPlayer|MediaCodec|Media3|ProgramGuide"
& $adb logcat -d -v threadtime > <work-dir>\jf-$(Get-Date -f yyyyMMdd-HHmm).log   # dump buffer
& $adb logcat -b crash -d                                         # crashes (ACRA also bundled)
& $adb shell dumpsys media.player ; & $adb shell dumpsys media_session   # playback/session state
& $adb shell dumpsys activity top | Select-String "ACTIVITY|mResumed"
```
Live TV code: `app/src/main/java/org/jellyfin/androidtv/ui/livetv/` (`LiveTvGuide.kt`, `LiveTvGuideFragment.java`, `TvManager.java`,
`TvManagerHelper.kt`, `GuideFilters.java`), playback in `/playback/` modules. Server-side comparison: Jellyfin server log for
`/LiveTv/*` and `PlaybackInfo` calls. HTTP wire logging is not enabled; for that add temporary Timber lines (never commit them).
Class name tags: grep the class you change (`Select-String "LiveTvGuideFragment"`), because tags follow class names.

## 7. Scripted UI testing and screenshots on Fire TV

```powershell
# Keys (Fire TV remote equivalents)
& $adb shell input keyevent KEYCODE_DPAD_UP|DOWN|LEFT|RIGHT|CENTER|BACK|HOME|MENU
& $adb shell input keyevent 23        # DPAD_CENTER (OK);  4 BACK;  3 HOME;  82 MENU;  166/167 CHANNEL_UP/DOWN (on TV key maps)
& $adb shell input keyevent 85        # MEDIA_PLAY_PAUSE; 89 REWIND; 90 FAST_FORWARD; 87/88 NEXT/PREV
& $adb shell input text "BBC"         # text into focused field (use %s for space)
& $adb shell input tap 960 540        # touch is rarely useful on TV; focus navigation is
# Screenshot (PNG via exec-out keeps binary intact; do not use `>` in Windows PowerShell 5.1, it corrupts bytes)
cmd /c "<android-sdk>\platform-tools\adb.exe exec-out screencap -p > <work-dir>\s1.png"
& $adb shell screencap -p /sdcard/s1.png ; & $adb pull /sdcard/s1.png <work-dir>\   # safe alternative
& $adb shell screenrecord --time-limit 30 /sdcard/r.mp4 ; & $adb pull /sdcard/r.mp4         # 180 s max
# View hierarchy / focus (uiautomator works on Fire OS 7+, may be restricted; Compose screens expose limited nodes)
& $adb shell uiautomator dump /sdcard/ui.xml ; & $adb pull /sdcard/ui.xml <work-dir>\
& $adb shell dumpsys window | Select-String "mCurrentFocus|mFocusedApp"
& $adb shell wm size ; & $adb shell wm density        # usually 1920x1080 / 320
# Deep links / launching
& $adb shell am start -a android.intent.action.VIEW -d "..." org.jellyfin.androidtv.debug
```
Pattern: key event -> `Start-Sleep -Milliseconds 700` -> screencap -> compare/inspect. Focus-driven UI means a recorded key sequence
is the most robust test script; put such scripts in `<repo>\docs\dev\scripts\` (not in app source).

## 8. Git branching scheme

Remotes: `origin` = upstream jellyfin (read-only for us); add `fork` = our GitHub fork.

```powershell
git remote rename origin upstream
git remote add origin https://github.com/<our-user>/jellyfin-androidtv.git   # our fork; PRs go from here to upstream master
git fetch upstream --tags
git branch -m master main-mirror          # optional; or just keep local master == upstream/master, fast-forward only
```
Branches:
- `master`: pristine mirror of `upstream/master` (only `git merge --ff-only upstream/master`). PR branches start from here.
- `feat/<topic>` (one small independent PR each, e.g. `feat/livetv-guide-focus`, `fix/livetv-channel-order`): branch from
  `master`, single concern, imperative commit title, tests added, rebase (do not merge) on `master` before opening PR. Keep
  our-build-only hacks out of them. PR body from the template; fill "Code assistance" honestly.
- `release-local`: integration branch = a pinned upstream base + our changes. Base on the latest upstream tag (README says forks
  should follow release branches, not unstable master), e.g. `git switch -c release-local v0.20.2`, then `git merge --no-ff feat/...`
  for each feature (merge keeps each feature identifiable and revertable), plus one `local/branding` commit (applicationId
  `.live`, app name, versionName) kept as the LAST/only branding commit.
- If PRs get merged upstream, drop the local copy at the next rebase (git detects identical patches).

Keeping up with upstream tags:

```powershell
git fetch upstream --tags
git switch master ; git merge --ff-only upstream/master
git tag --sort=-creatordate | Select-Object -First 5
# move integration branch to a new base tag, replaying our commits
git switch release-local
git rebase --onto v0.20.3 v0.20.2 release-local      # old base -> new base (use merge-base if unsure)
.\gradlew.bat detekt lint test assembleRelease "-Pjellyfin.version=0.20.3-live.1"
git tag -a v0.20.3-live.1 -m "Local build on upstream v0.20.3"
# keep a rollback ref: git branch release-local-0.20.2 before every rebase
git config rerere.enabled true             # remember conflict resolutions across repeated rebases
```
Dependent features (B needs A): base B on A, state "Depends on #A" in the PR, merge order A then B. Prefer to avoid it.
Cherry-pick maintainers' backports from `upstream/release-0.20.z` only if needed (`git cherry-pick -x`).

## 9. GPL-2.0 obligations for distributing our APK

(Summary, not legal advice; `LICENSE` in repo root is GPL v2.)
1. Anyone who receives the APK (including friends or a download page) must get the complete corresponding source of exactly that
   build under GPL-2.0: publish our fork (branch `release-local` + tag per release), or include a written offer (v2 s3).
   Private use on own devices needs no publication; distribution triggers it.
2. Keep all existing copyright and license notices; do not remove the license text/About-libraries screen (`aboutlibraries` plugin).
3. Mark modified files with prominent change notices and dates (v2 s2a): git history with clear commits satisfies this; add a
   `CHANGES`/`docs` note for our fork.
4. Do not impose extra restrictions (no extra EULA, no DRM that blocks modification). Our own new code must also be GPL-2.0 (or
   compatible "or later" licence stays GPL-2.0).
5. Signing keys: GPLv2 (unlike v3) has no anti-tivoization clause; we may keep our keystore private.
6. Trademark, not GPL: do not present as the official Jellyfin app; use a distinct name/icon ("Jellyfin Live+ (unofficial)"), say it is
   a fork of jellyfin-androidtv. Bundled third-party libs keep their own licences (see the app's About/libraries screen); add no new dependencies without checking licence compatibility.
7. Upstream PRs are contributed under the project's GPL-2.0 licence; no CLA is required.

## 10. Baseline build status (checked at time of writing)
Baseline `.\gradlew.bat assembleDebug` (logs `<work-dir>\build1.log`, `build1.err` empty): **BUILD SUCCESSFUL in 13m 35s**
(cold: includes Gradle 9.9.4 download, Build-Tools 36.0.0 auto-install, 223 tasks executed). Only warnings (config-time
resolution of debug classpaths, inline warning in `preference/.../MigrationContext.kt`, native libs not stripped).
APK: `<repo>\app\build\outputs\apk\debug\jellyfin-androidtv-v0.0.0-dev.1-debug.apk` (51.3 MB, id `org.jellyfin.androidtv.debug`).
Incremental builds will be much faster; consider `org.gradle.jvmargs=-Xmx4g` and `org.gradle.caching=true` in `~/.gradle/gradle.properties`.
