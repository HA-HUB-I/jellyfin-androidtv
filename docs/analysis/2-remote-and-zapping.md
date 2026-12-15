# Remote control handling and channel zapping during Live TV playback

Scope: jellyfin-androidtv v0.20.2 (tag), read-only analysis. All paths are relative to
`app/src/main/java/org/jellyfin/androidtv/` unless stated. Line numbers refer to this checkout.

## 1. How a key reaches the Live TV player

1. `ui/browsing/MainActivity.kt:114-137` overrides `onKeyDown/onKeyUp/onKeyLongPress` and forwards
   every event recursively to all fragments implementing `View.OnKeyListener`. It only sees events that
   no focused view consumed first.
2. `ui/playback/CustomPlaybackOverlayFragment.java` (the "master" fragment, implements `View.OnKeyListener`)
   has two entry points:
   - `onKey()` (l.407-464): long-press of OK (guide favourite/program options), `startTracking()` on OK down,
     and on ACTION_UP: calls `keyListener`, OK handling in guide, then MEDIA_PLAY/PAUSE/PLAY_PAUSE/
     FAST_FORWARD/REWIND (+ BUTTON_R1/R2/L1/L2).
   - `keyListener` (l.474-624), installed as `setOnKeyInterceptListener` on the leanback overlay
     (l.318). It sees keys first (ACTION_DOWN) and is the main state machine.
3. `ui/playback/overlay/CustomPlaybackTransportControlGlue.java:374-395` (`onKey` on the transport row):
   only `KEYCODE_CAPTIONS` and `KEYCODE_MEDIA_AUDIO_TRACK` are special; the rest is leanback + D-pad focus fallback.
4. `util/KeyProcessor.java` is only for browse screens (cards), not the player. `util/KeyEventExtensions.kt`
   only defines `isMediaSessionKeyEvent` (used by the screensaver). There is **no central key map and no
   key-mapping preference** anywhere (grep for KEYCODE_CHANNEL/GUIDE/INFO/PROG_*/number keys/PAGE_*/LAST_CHANNEL: zero hits
   in `app/src/main`).
5. No MediaSession `onSkipToNext/Previous` is used for the legacy player; `PlaybackController.setItems(listOf(channel))`
   (`CustomPlaybackOverlayFragmentHelper.kt:77`) means `hasNextItem()/hasPreviousItem()` (`PlaybackController.java:241-251`)
   are always false for Live TV, so MEDIA_NEXT/PREVIOUS do nothing.

Live TV always uses the legacy `PlaybackController` + `CustomPlaybackOverlayFragment` (`PlaybackLauncher.kt:31`
lists TV_CHANNEL; `ui/playback/rewrite` only has `RewriteMediaManager.kt`, no Live TV UI).
`PlaybackController.isLiveTv` is set at l.493 (`item.getType() == TV_CHANNEL`); `canSeek()` is `!isLiveTv` (l.223).

## 2. Current behaviour per key during Live TV playback

State flags: `mIsVisible` (top info panel + leanback controls), `mGuideVisible` (in-player guide),
`mPopupPanelVisible` (quick channel changer row).

| Key | Overlay hidden | Controls visible | Quick changer open | In-player guide open |
|---|---|---|---|---|
| DPAD_DOWN | Opens quick channel changer (l.521-528) | focus moves in controls | closes changer + overlay (l.564-568) | guide scroll (all keys swallowed, l.545-547) |
| DPAD_UP/LEFT/RIGHT | falls through to leanback: shows controls (`showControlsOverlay`) | focus move | UP closes; L/R move in row (l.530) | guide scroll |
| DPAD_CENTER/ENTER | `playPause` only if `canSeek()` (l.602) -> never for Live TV, so it shows the overlay | activates focused action | picks channel (`itemViewClickedListener` l.373-386) | tune channel / program options (l.425-437) |
| Long OK | only in guide: program options or toggle favourite (l.409-415) | same | - | - |
| BACK/ESC/BUTTON_B | closes player (`backPressedCallback` l.389-405) | hides panel (l.555) | hides changer + panel (l.507-514) | hides guide (l.515) |
| MENU (and BUTTON_Y) | opens guide (l.550-552)* | opens guide | - | - |
| MEDIA_PLAY_PAUSE/PLAY/PAUSE | pause/play (`onKey` l.444-452) - real pause of a live stream | same | - | `switchChannel` on PLAY/PLAY_PAUSE (l.540-544) |
| MEDIA_STOP | closes player (l.501) | same | same | - |
| MEDIA_FAST_FORWARD / REWIND (+R1/L1/R2/L2) | `onKey` l.453-459 still calls `fastForward()/rewind()` = skip +/- N s (`PlaybackController.java:957-965`); the guard at l.575 that excludes Live TV only covers the pre-handler | same | - | swallowed |
| MEDIA_NEXT/PREVIOUS | nothing | nothing | - | - |
| CAPTIONS / AUDIO_TRACK | - | handled by glue (l.388-393) only when controls are visible and track exists | - | - |
| CHANNEL_UP/DOWN, GUIDE, INFO, PAGE_UP/DOWN, 0-9, LAST_CHANNEL, PROG_RED/GREEN/YELLOW/BLUE, TV, TV_INPUT, STAR/POUND | **no handling at all** | - | - | - |

\* Operator-precedence quirk at l.550: `isLiveTv() && MENU || BUTTON_Y` - BUTTON_Y opens the guide even for VOD
(guide then loads and shows over a movie). Worth fixing in the same PR that touches this block.

### Fire TV remote
Keys it delivers to apps: DPAD_*, CENTER, BACK, HOME (not delivered), MENU (82, the three-line button),
MEDIA_REWIND (89), MEDIA_FAST_FORWARD (90), MEDIA_PLAY_PAUSE (85). No CH+/-, GUIDE, INFO, numbers.
The Alexa/mic button is never delivered to apps; Voice Remote Pro programmable buttons launch apps/URIs, not keycodes.
=> On Fire TV today the only ways to switch channel are: DOWN -> quick changer row -> move -> OK, MENU -> guide,
or the "previous channel" glue action (secondary action row). Rewind/FF are effectively useless in Live TV
(they skip inside a live stream) and are the best candidates to remap.

## 3. Channel list, order, "next/previous"

- Source: `ui/livetv/TvManagerHelper.kt:32-57` `loadLiveTvChannels()` calls `getLiveTvChannels(addCurrentProgram=true,
  enableFavoriteSorting=favsAtTop, sortBy = DATE_PLAYED desc | SORT_NAME asc)`. Preferences: `preference/LiveTvPreferences.kt`
  (`channelOrder` default **DATE_PLAYED**, `favsAtTop` default **true**), changed via
  `ui/settings/screen/livetv/*`, reachable only from the guide (`LiveTvGuideFragmentHelper.kt:97,123`).
- Cached statically in `ui/livetv/TvManager.java` (`allChannels`, `channelIds`). Re-fetched by every call to
  `loadAllChannels` (called from `updateDisplay()` -> `prepareChannelAdapter()` `CustomPlaybackOverlayFragment.java:1270-1311`
  on every channel change, i.e. a full channel list request per zap).
- There is **no "next/previous channel by number" concept**. Only two stored ids exist: `liveTvLastChannel`
  and `liveTvPrevChannel` (`preference/SystemPreferences.kt:22,27`), rotated in `TvManager.setLastLiveTvChannel` (l.55-61)
  on every `playInternal` (`PlaybackController.java:555-557`). `PreviousLiveTvChannelAction.kt:27` calls
  `switchChannel(getPrevLiveTvChannel())`, which toggles A<->B. So a **last-channel toggle exists but only as a
  secondary glue button, with no key binding**; if no previous channel is stored, `uuidOrNull` returns null and `switchChannel(null)` (`CustomPlaybackOverlayFragment.java:639`)
  falls through to `playChannel(null)`, which fails and calls `closePlayer()`. Needs a null guard.
- With default DATE_PLAYED order the list **reorders after every zap**, so "list index +1" would bounce between the
  same recent channels. A zap list must be sorted by channel number independently of the guide preference.
- `TvManager.fillChannelIds()` (l.112-126) returns a 1-based index (`ndx = i` after `i++`); callers only use it as a page
  start hint, so it is harmless but must not be reused for neighbour computation.
- Zapping implementation: `switchChannel(id, hideGuide)` (l.638-650) -> `controller.stop()` -> `CustomPlaybackOverlayFragmentHelper.kt:66-92`
  `playChannel()` fetches `userLibraryApi.getItem(id)` and `setItems/play(0)`.
  **Gap:** this item lacks program metadata (`runTimeTicks`, `endDate` are copied in `SdkPlaybackHelper.kt:216-228`
  only for the initial launch), so after the first zap the transport bar has no duration/progress until
  `updateTvProgramInfo()` (`PlaybackController.java:1084-1097`) returns. Reuse the logic from `SdkPlaybackHelper` in `playChannel`.
- Quick channel changer: `showQuickChannelChanger()` (l.1135-1146) shows `popupArea` (`res/layout/vlc_player_interface.xml:56-70`,
  225dp bottom strip) with one `ListRow` of `ChannelCardView`s (channel number+name, current program, time, progress
  bar - `ui/card/ChannelCardView.java:22-60`), positioned on `TvManager.getAllChannelsIndex(lastChannel)` - a 500 ms
  `postDelayed` before `mPopupPanelVisible=true`; during that window keys act on the hidden state.

## 4. Info banner today
`updateDisplay()` (l.1241-1276) fills `topPanel` (title/logo/clock, `vlc_player_interface.xml:72-125`) with the channel
name/logo; the leanback transport row shows the elapsed/remaining of the *current program* (via `runTimeTicks`)
and an "ends at" label (`CustomPlaybackTransportControlGlue.java:310-318`). There is **no program title, no
next program, no channel number** in the banner; channel number/program are only visible in the changer row and guide.
Auto-hide: `startFadeTimer()` 6 s (l.652-658), only armed while `mFadeEnabled`.

## 5. Gap analysis and design

Common design: one new preference group, **default = current behaviour**.
- `preference/UserPreferences.kt` (next to `liveTvDirectPlayEnabled`, l.186): 
  `liveTvZapMode = enumPreference("pref_live_zap_mode", LiveTvZapMode.DEFAULT)`, new enum file
  `preference/constant/LiveTvZapMode.kt`: `DEFAULT`, `DPAD` (Up/Down zap), `SEEK_KEYS` (rewind/FF zap), with `@StringRes nameRes`.
  Plus booleans `liveTvZapFavoritesOnly` (false) and `liveTvNumberEntry` (true; it only triggers on keys that no other
  feature uses, so default-on is safe but may be kept off for upstream).
- UI: new `ui/settings/screen/livetv/SettingsLiveTvPlaybackScreen.kt` modelled on `SettingsLiveTvGuideOptionsScreen.kt`,
  route in `ui/settings/routes.kt` (l.93-95, 218-224), entry in the playback section of `SettingsMainScreen.kt`;
  strings in `app/src/main/res/values/strings.xml`.
- Logic: extract Live TV key handling out of the 600-line `keyListener` into a new Kotlin class
  `ui/playback/LiveTvKeyHandler.kt` (`fun handle(event: KeyEvent): Boolean`) owned by `CustomPlaybackOverlayFragment`,
  called at the very top of `keyListener` when `isLiveTv()`; this keeps each upstream PR small and testable.
- New `ui/livetv/ChannelZapper.kt` (pure Kotlin, unit-testable): given the channel list, current id, direction, favourites
  flag returns the neighbour (wraps around). Sorted by `ChannelNumber` parsed numerically (`1`, `2.1`, then non-numeric by name).
  Data: add `TvManager.getZapChannels()` that caches a number-ordered list loaded once per session via a new
  `loadLiveTvChannels(sort = NUMBER)` variant in `TvManagerHelper.kt` (do not reuse `allChannels`, see section 3).
- Key repeat: handle ACTION_DOWN with `repeatCount == 0` as zap; for held keys allow repeats but throttle to one
  switch per ~400 ms and debounce actual tuning (see 5.1). Consume both DOWN and UP so `MainActivity` forwarding does not double-fire.

### 5.1 CH+/CH- (KEYCODE_CHANNEL_UP 166 / CHANNEL_DOWN 167, also PAGE_UP 92 / PAGE_DOWN 93 as aliases)
- Files: `LiveTvKeyHandler.kt` (new), `ChannelZapper.kt` (new), `CustomPlaybackOverlayFragment.switchChannel` (reuse),
  `CustomPlaybackOverlayFragmentHelper.kt:playChannel` (metadata fix).
- Behaviour: handled whenever Live TV is playing and the guide/popup is closed. No preference needed (keys are not
  used today), so default behaviour for existing users is unchanged. Show the info banner (5.4) with the target channel
  immediately and start tuning after a 350 ms debounce so rapid CH+ presses skip intermediate channels (important:
  `playChannel` does stop + network request + new stream).
- Guard against re-entrancy: ignore while a switch is in flight (flag set in `switchChannel`, cleared in `PlaybackController`
  state callback), otherwise `stop()` during `getVideoStreamInfo` races.
- Edge cases: empty/1-channel list (no-op), current channel missing from list (start from first), wrap at ends,
  favourites-only list empty (fall back to all), items with `locationType` virtual or channels without number.
- Test: `adb shell input keyevent KEYCODE_CHANNEL_UP` / `KEYCODE_CHANNEL_DOWN` / `KEYCODE_PAGE_UP`; rapid
  `adb shell 'input keyevent 166 166 166'` must tune only the last; hold: `adb shell input keyevent --longpress 166`
  (Android 8+ on-device `input`). `adb logcat -s Jellyfin` (Timber tags) to confirm one `Using internal player for Live TV` per burst.

### 5.2 Last-channel toggle (KEYCODE_LAST_CHANNEL 229)
- Files: `LiveTvKeyHandler.kt`: `switchChannel(TvManager.getPrevLiveTvChannel() ?: return)`. Fix the null case in
  `PreviousLiveTvChannelAction.kt:27` and `switchChannel` (l.638) at the same time.
- Pref: none for the key; for devices without the key add `liveTvZapMode=SEEK_KEYS` long-press REWIND = last channel (5.6).
- Edge: after app restart `liveTvPrevChannel` persists, so toggle may jump to a stale channel - acceptable (same as the button).
- Test: tune A, tune B (guide), `adb shell input keyevent KEYCODE_LAST_CHANNEL` -> A, again -> B.

### 5.3 Direct number entry (KEYCODE_0..9 = 7..16, NUMPAD_0..9 = 144..153, TV_NUMBER_ENTRY 234, optional STAR/POUND for "." sub-channel)
- Files: `LiveTvKeyHandler.kt` + new view overlay in `res/layout/vlc_player_interface.xml` (a `TextView` `channel_number_entry`
  top-right, hidden by default) and `CustomPlaybackOverlayFragment.updateDisplay` untouched.
- Behaviour: accumulate up to 4-5 digits in a `StringBuilder`, render in the overlay, restart a 2000 ms `mHandler` timeout
  (the fragment already owns `mHandler`, l.118); OK/ENTER commits immediately; timeout commits; BACK cancels (must be consumed
  before `backPressedCallback` closes the player - check `mNumberEntryActive` at top of `handleOnBackPressed` l.391).
  Commit: find channel whose `number` equals the typed value (`BaseItemDto.number` is a String, e.g. "7", "7.1");
  if none, prefix/closest match, else toast `msg_channel_not_found`. If 1 digit has no longer matches (e.g. no channel >=10) commit instantly.
- Interaction: while number entry is active digits must not hit the guide's own numeric handling and must be swallowed when
  `mGuideVisible` is false only; in the guide ignore digits (or later: jump scroll).
- Edge: digits on game controllers/keyboards (`KEYCODE_0..9`) conflict with nothing in the player today; the `onKey` ACTION_UP path
  would otherwise fall through, so consume DOWN and UP. Do not use `event.getNumber()` (layout dependent), use `keyCode`.
  Fire TV has no digits; Fire TV app / Bluetooth keyboards do.
- Test: `adb shell input keyevent KEYCODE_5 KEYCODE_1` (waits 2 s -> tunes ch 51); `KEYCODE_1 KEYCODE_2 KEYCODE_DPAD_CENTER`
  (immediate); `KEYCODE_BACK` after a digit (cancel, player stays); `adb shell input text 12` also works on emulator.

### 5.4 Info banner with now/next and progress (KEYCODE_INFO 165; also OK when overlay hidden in zap modes)
- Current state: section 4. Proposed new compact banner, **replacing nothing** when pref is off:
  extend `topPanel` in `res/layout/vlc_player_interface.xml` with `channel_number`, `now_title`, `now_time_range`,
  `next_title`, plus a `ProgressBar`; fill in `updateDisplay()` (l.1241) from `current.getCurrentProgram()` and
  a "next" program. The API `getChannel(id)` only returns the current program; next requires `getLiveTvPrograms(channelIds=[id],
  minStartDate=now, limit=2)` - add `getNextProgram()` in `ui/playback/PlaybackControllerHelper.kt` beside `getLiveTvChannel` (l.26-41)
  and call it from `PlaybackController.updateTvProgramInfo()` (l.1084).
- Trigger: `KEYCODE_INFO` toggles `show()/hide()` (l.717-733) + `startFadeTimer()` (6 s) - banner only, without opening the controls row
  (today `show()` is coupled to `LeanbackOverlayFragment.showControlsOverlay`, `overlay/LeanbackOverlayFragment.java:56-61`; add a
  `showInfoOnly()` in `CustomPlaybackOverlayFragment`). Also auto-show for 4 s after every zap (pref `liveTvShowBannerOnZap`, default true
  is safe because it is a new path).
- Refresh: reuse the existing progress ticks (`getTimeShiftedProgress`) and refresh at program end (`mCurrentProgramEnd`).
- Edge: no program data (`R.string.no_program_data` exists, `ChannelCardView.java:32`), programs with null end date, timezone
  (`LocalDateTime` is already local in the SDK models), transcoded timeshift where position != real time.
- Test: `adb shell input keyevent KEYCODE_INFO` twice (show/hide); verify auto-hide after ~6 s; zap and screenshot
  (`adb exec-out screencap -p > banner.png`).

### 5.5 Open guide from playback (KEYCODE_GUIDE 172)
- Today MENU/BUTTON_Y only (l.550). Add `KEYCODE_GUIDE` (172) to the same branch;
  fix the precedence bug. Optionally BACK/GUIDE toggles it closed (guide-visible branch l.535-548 currently swallows
  everything except BACK/PLAY, so add GUIDE there).
- Fire TV: MENU already works; document it in the settings description.
- Test: `adb shell input keyevent KEYCODE_GUIDE` -> guide visible and video shrinks (`contractVideo` l.752); again/BACK closes.

### 5.6 Remote without CH keys (Fire TV, Google TV): zap by D-pad or seek keys
- Pref `liveTvZapMode`:
  - `DPAD`: with overlay hidden and guide/popup closed, DPAD_UP = next, DPAD_DOWN = previous, OK = banner (`show()`), LEFT/RIGHT
    unchanged, MENU still guide, and the quick changer moves to long-press OK or the glue button. Implement by replacing the
    l.521-528 block when mode is `DPAD` (DOWN no longer opens the changer, which is the existing conflict to resolve).
    This also covers "up/down swipe" on touch/gesture remotes, which emit DPAD_UP/DOWN.
  - `SEEK_KEYS`: in Live TV `MEDIA_FAST_FORWARD` = next, `MEDIA_REWIND` = previous, long-press REWIND = last channel. Must also bypass
    `onKey` l.453-459 (`fastForward()` calls) for Live TV and the same-key interception in glue; Fire TV remote is the target.
- Long press detection: use `event.startTracking()` on DOWN and `FLAG_CANCELED_LONG_PRESS` check on UP, the pattern already
  in `onKey` l.409-439; keep the key-repeat guard (`repeatCount==0`).
- Edge: `DEFAULT` keeps today's UP/DOWN semantics, so no regression for upstream. D-pad zap must be disabled while accessibility/
  touch focus is inside controls (`leanbackOverlayFragment.isControlsOverlayVisible()`) so focus navigation still works.
- Test: `adb shell input keyevent KEYCODE_DPAD_UP|DOWN`, `KEYCODE_MEDIA_REWIND`, `KEYCODE_MEDIA_FAST_FORWARD`,
  `adb shell input keyevent --longpress KEYCODE_MEDIA_REWIND`. For Fire TV key codes: `adb shell input keyevent 89|90|82`.

### 5.7 Favourites-only zapping
- Source of truth: `BaseItemDto.userData.isFavorite` (toggled in guide by long-press OK, `CustomPlaybackOverlayFragmentHelper.kt:27-46`).
  Pref `liveTvZapFavoritesOnly` (default false) in the new settings screen; `ChannelZapper` filters; load list with
  `isFavorite = true` server filter (`getLiveTvChannels(isFavorite=true)`) to avoid client filtering.
  Quick toggle in player: long-press CH+ (or PROG_YELLOW) switches mode with a toast.
- Edge: zero favourites -> toast and fall back to all; current channel not a favourite -> first favourite after it by number;
  list must refresh on `DataRefreshService.lastFavoriteUpdate` (set at helper l.43).
- Test: favourite 2-3 channels from the player guide (long OK), enable pref, `KEYCODE_CHANNEL_UP` only cycles those.

### 5.8 Color keys (PROG_RED/GREEN/YELLOW/BLUE 183-186)
Optional later PR: RED = toggle record (`recordAction`), GREEN = audio, YELLOW = subtitles (`CAPTIONS` exists), BLUE = quick changer.
Needs a visible legend or it is undiscoverable; keep out of the first PRs.

## 6. Suggested PR sequence (small, upstreamable)

1. **Fix: null-safe last channel + keep program metadata on zap.** `TvManager.getPrevLiveTvChannel` null checks,
   `PreviousLiveTvChannelAction.kt`, `playChannel` copies current program (reuse `SdkPlaybackHelper.kt:216-228`). Pure bug fix, no pref.
2. **Fix: Live TV FF/REWIND no-op and BUTTON_Y precedence** (`CustomPlaybackOverlayFragment.java:453-459,550`). Tiny.
3. **Feature: CH+/CH-, PAGE_UP/DOWN, LAST_CHANNEL, GUIDE keys** via new `LiveTvKeyHandler` + `ChannelZapper` (+ unit tests in
   `app/src/test`), debounce, number-ordered zap list. No preference required, since these keycodes are unhandled today.
4. **Feature: number entry** (overlay TextView, 2 s timeout), same handler.
5. **Feature: info banner** (`KEYCODE_INFO`, banner on zap, now/next). New strings/layout; pref `liveTvShowBannerOnZap`.
6. **Feature: settings screen + `liveTvZapMode` (D-pad / seek keys) + favourites-only.** Default `DEFAULT`; this is the one with a behaviour
   change, so it must be opt-in. Also the one most relevant to our own Fire TV build (we can set default to `SEEK_KEYS`/`DPAD`
   in the fork only).
7. **Perf: do not reload the channel list on every zap** (`prepareChannelAdapter` in `updateDisplay` l.1270), cache with TTL and
   invalidate on `TvManager.forceReload()`.
8. Optional: colour keys, hold-to-repeat acceleration, quick changer opening on the current channel immediately
   (remove the 500 ms `postDelayed` l.1137).

## 7. adb cheat sheet (key codes)
`CHANNEL_UP 166`, `CHANNEL_DOWN 167`, `GUIDE 172`, `INFO 165`, `LAST_CHANNEL 229`, `TV 170`, `TV_INPUT 178`, `PAGE_UP 92`,
`PAGE_DOWN 93`, `0-9 = 7-16`, `NUMPAD_0-9 = 144-153`, `PROG_RED/GREEN/YELLOW/BLUE 183-186`, `MENU 82`,
`MEDIA_REWIND 89`, `MEDIA_FAST_FORWARD 90`, `MEDIA_PLAY_PAUSE 85`, `MEDIA_NEXT 87`, `MEDIA_PREVIOUS 88`, `DPAD_CENTER 23`.
Use `adb shell input keyevent <code|NAME>`; hold with `--longpress`; sequences with several codes in one call are sent back to back
(about 0 ms apart), so insert `sleep` between calls to test the number-entry timeout. Verify the Live TV state with
`adb shell dumpsys activity top | grep -i fragment` and logcat.
Verify a remote's real codes with `adb shell getevent -l` or `adb shell dumpsys input` (Fire TV Cube remote differs from the stick remote).
