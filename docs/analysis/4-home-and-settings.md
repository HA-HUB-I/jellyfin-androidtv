# 4. Home screen Live TV entry points and settings (analysis, v0.20.2)

Read-only analysis. Paths are relative to
`app/src/main/java/org/jellyfin/androidtv/` unless stated. Line numbers refer to tag v0.20.2.

## 1. How the home screen is built today

- `ui/home/HomeFragment.kt` is only a shell; the rows live in `ui/home/HomeRowsFragment.kt` (a leanback `RowsSupportFragment`).
- Row order comes from user prefs: `preference/UserSettingPreferences.kt:20-29` defines `homesection0..9`
  (enum `HomeSectionType`, stored in the server-side DisplayPreferences "usersettings", so shared with jellyfin-web).
  `activeHomesections` (`:45-48`) drops `NONE`. Default slot 4 = `LIVE_TV`.
- `HomeRowsFragment.kt:95-148` runs on IO: maps each section to a `HomeFragmentRow`
  (`when` at `:110-125`), then adds notifications row, now-playing row, then the rows on Main (`:128-147`).
  The `when` is exhaustive over `HomeSectionType` (`constant/HomeSectionType.kt:11-25`), so a new enum value forces a branch here.
- `HomeSectionType.LIVE_TV` (`HomeRowsFragment.kt:119-122`) is gated by `policy.enableLiveTvAccess` and adds two rows:
  1. `HomeFragmentLiveTVRow` (`ui/home/HomeFragmentLiveTVRow.kt:22-38`): a `GridButtonPresenter` row with text buttons
     Guide, Recordings and (if `Utils.canManageRecordings`) Schedule and Series. IDs in `constant/LiveTvOption.kt:3-6`.
  2. `helper.loadOnNow()` (`ui/home/HomeFragmentHelper.kt:74-84`): `GetRecommendedProgramsRequest(isAiring=true, limit=20, imageTypeLimit=1)`
     wrapped in `BrowseRowDef`, rendered by `HomeFragmentBrowseRowDefRow` (`:22-45`, `QueryType.LiveTvProgram` branch at `:34`).
  There is NO "Recommended"/"Upcoming" or "Channels" row on home, only "On now". `HomeSectionType.ACTIVE_RECORDINGS` is a recordings row (`HomeFragmentHelper.kt:49-57`).
- Sibling logic: `HomeRowsFragment.kt:136-146` links the buttons row to the On-now row so the buttons disappear when On-now is empty
  (`ItemRowAdapterHelper.kt:341-367` calls `removeRow()` on empty result). Keep this behaviour when adding rows.
- Clicks: `HomeRowsFragment.kt:245-266` handles `GridButton` ids -> `Destinations.liveTvGuide/liveTvSchedule/liveTvRecordings/liveTvSeriesRecordings`
  (`ui/navigation/Destinations.kt:112-116`). There is no destination for a flat "Channels" list.
  Other items go to `ItemLauncher.launch` (`ui/itemhandling/ItemLauncher.java:155-176` program, `:177-190` channel = tune and play directly).
- Refresh: `refreshRows()` (`HomeRowsFragment.kt:219-229`) calls `Retrieve()/ReRetrieveIfNeeded()` on every `ItemRowAdapter`
  on resume (delayed 1.5 s) and on `UserDataChanged`/`LibraryChanged` websocket events. An "On now" row needs a timer-based refresh
  (programmes end), which does not exist today.

## 2. Cards: images, aspect ratios, progress

- Single presenter `ui/presentation/CardPresenter.kt` (Compose in a leanback `Presenter`). Per-type config in `getDisplayConfig`
  (`:140-277`):
  - `LiveTvChannel` (`:221-231`): aspect from `ImageType` (BANNER, THUMB=16:9, else primary aspect or 1), `scaleType = FIT_CENTER`, fallback icon `ic_tv`.
  - `LiveTvProgram` (`:232-241`): BANNER / THUMB 16:9 / else primary aspect or 7:9; `overrideShowInfo = true` (info shown below, not overlay); default scale CENTER_CROP (`:316-324`).
  - `LiveTvRecording` (`:243-251`): same as program without forced info.
- Size: `staticHeight` or 150dp (130dp when wider than tall) times aspect (`:299-305`).
- Image selection: `ui/itemhandling/BaseItemDtoBaseRowItem.kt:105-133` (`getImage`). For `PROGRAM` it prefers `THUMB` then falls back to `PRIMARY`
  (`:125`). Channels use PRIMARY (logo). There is no channel-logo fallback for a programme without art, and no "poster else logo" composition.
  Note: `BaseItemKind.LIVE_TV_PROGRAM`/`TV_PROGRAM` are mapped to `LiveTvProgram` row type (`:28-35`) but the PROGRAM-only special-case at `:125` does not cover them.
- Title/subtitle text: `BaseItemDtoBaseRowItem.getCardName/getSubText` (`:84-86`: channel number for TV_CHANNEL, episode title or channel name for programmes).
- Progress bar: `ui/composable/item/ItemCardBaseItemOverlay.kt:148-175`. Only for `MediaType.VIDEO/BOOK` via `userData.playedPercentage`
  (`:148,161`), i.e. **never for programmes or channels**. Programme progress would be `(now - startDate) / (endDate - startDate)`;
  `BaseItemDto.startDate/endDate` are already requested by `ItemRepository.itemFields` for On now (to verify field list when implementing).
- Image type is chosen by the caller: home rows use the default `CardPresenter()` created at `HomeRowsFragment.kt:129`
  (POSTER, showInfo = true, 150dp). `ImageType` enum in `constant/ImageType.kt` (POSTER/THUMB/BANNER) is also used per library via
  `LibraryPreferences` display settings (`ui/settings/screen/library/SettingsLibrariesDisplayImageTypeScreen.kt`), not for home rows.

## 3. Live TV settings screens and how a preference is added end-to-end

- Entry point: Settings > Libraries > the "Live TV" user view (`ui/settings/screen/library/SettingsLibrariesScreen.kt:40-46`) pushes
  `Routes.LIVETV_GUIDE_OPTIONS`. Screens in `ui/settings/screen/livetv/`: `SettingsLiveTvGuideOptionsScreen`
  (channel order, favourites at top, indicators, colour code), `...ChannelOrderScreen`, `...FiltersScreen`. Routes registered in
  `ui/settings/routes.kt:93-95` (constants) and `:218-225` (composable map).
- Guide prefs: `preference/LiveTvPreferences.kt:40-49` (`DisplayPreferencesStore` id `"livetv"`, synced with server like jellyfin-web):
  `channelOrder` (DATE_PLAYED default, i.e. "last played"), `favsAtTop`, indicators, `colorCodeGuide`.
  `LiveTvChannelOrder` enum: `preference/constant/LiveTvChannelOrder.kt:11-12`.
- Home settings: `ui/settings/screen/home/SettingsHomeScreen.kt:35-62` (10 slot buttons -> `SettingsHomeSectionScreen` radio list over
  `HomeSectionType.entries`, `:44-56`; plus Next-Up cutoff).
- Local per-device prefs: `preference/UserPreferences.kt` (`SharedPreferences`, `enumPreference/booleanPreference/...`, e.g. `tvProviderEnabled` at `:324`,
  `liveTvDirectPlayEnabled` `:186`). Migrations only via `runMigrations{ migration(toVersion=N) }` at `:327-` and not needed for new keys with defaults.
- Recipe (e.g. boolean "Start in Live TV"):
  1. `UserPreferences.kt` companion: `var startInLiveTv = booleanPreference("start_in_live_tv", false)` (follow `:324` style, KDoc above it).
  2. Enum prefs implement `PreferenceEnum` (`serializedName`, `nameRes`) like `LiveTvChannelOrder` or `HomeSectionType`.
  3. UI: add `item { var v by rememberPreference(userPreferences, UserPreferences.startInLiveTv); ListButton(headingContent, trailingContent = { Checkbox(checked = v) }, onClick = { v = !v }) }`
     in the relevant screen (pattern: `SettingsCustomizationScreen.kt:101-106`, `SettingsLiveTvGuideOptionsScreen.kt:55-62`).
  4. If a sub-screen is needed: add `Routes.X` const + `Routes.X to { Screen() }` in `ui/settings/routes.kt` and a `ListButton` with `router.push(...)`/`focusKey`.
  5. Strings: `app/src/main/res/values/strings.xml` (English only in PRs; other locales come from Weblate). Existing keys: `lbl_on_now:20`,
     `lbl_live_tv_guide:154`, `pref_live_tv_cat:156`, `home_prefs:423`, `home_section_livetv:432`.
  6. Read the value where used via `koinInject<UserPreferences>()` / `by inject`.
  Server-synced (cross-client) prefs go in `LiveTvPreferences` / `UserSettingPreferences` instead (key naming should not collide with jellyfin-web).

## 4. Search and launcher integration

- Search: `AndroidManifest.xml:108-119` (SEARCH action, `@xml/searchable`, LAUNCHER + LEANBACK_LAUNCHER in the main activity).
  `StartupActivity.kt:163` maps `ACTION_SEARCH` -> `Destinations.search(query)`. In-app search filter chips (`ui/search`, `lbl_programs`, `channels` entries
  using `BaseItemKind.LIVE_TV_PROGRAM` / `LIVE_TV_CHANNEL`) already exist; the "videos" query excludes `TV_CHANNEL`. Search for Live TV works, nothing to do in a first iteration.
- Android TV home (TvProvider): `integration/LeanbackChannelWorker.kt` (hourly `PeriodicWorkRequest`, `:75-100`) creates preview channels
  `latest_media`, `my_media`, `next_up`, `latest_movies`, `latest_episodes` (`:124-160`) and Watch Next (`:187`). Switch: `UserPreferences.tvProviderEnabled` (`:324`, UI `SettingsCustomizationScreen.kt:101`).
  Programs use `TYPE_CHANNEL` for unknown kinds (`:382`). There is no Live TV preview channel (favourites / on now) and it is not a "TIF" input; adding one is feasible
  (`createPreviewProgram` at `:358`, deep link via item id) but is a larger, separate PR.
- Launch destination: `StartupActivity.openNextActivity` (`:131-196`) builds `destination` (search / user view / item / null) and calls
  `navigationRepository.reset(destination, true)` (`:189`); `null` falls back to `defaultDestination` (home) in `NavigationRepositoryImpl.reset`
  (`ui/navigation/NavigationRepository.kt:93-98`). This is the natural hook for "start in Live TV".

## 5. Proposed modern Live TV home

Rows (all new ones as additional `HomeSectionType` values so users can place them in any slot, which also keeps the old behaviour untouched):

| Section (enum, serialized name) | Content | Query |
|---|---|---|
| `LIVE_TV` (existing) | Keep. Optionally add "Channels" tile and make Guide tile bigger | static buttons |
| `LIVE_TV_ON_NOW` (`livetvonnow`) | Large 16:9 cards, logo + title + progress bar + time left | `getRecommendedPrograms(isAiring=true)` (existing) or `getLiveTvChannels(addCurrentProgram=true)` ordered by pref |
| `LIVE_TV_FAVORITES` (`livetvfavorites`) | Channel cards of favourite channels with current programme | `getLiveTvChannels(isFavorite=true, addCurrentProgram=true, sortBy=...)` |
| `LIVE_TV_RECENT` (`livetvrecent`) | Recently watched channels | `getLiveTvChannels(sortBy=DATE_PLAYED, sortOrder=DESC, limit=15, addCurrentProgram=true)` filtered client-side to channels with `userData.lastPlayedDate != null` (verify) |
| `LIVE_TV_UPCOMING` (optional, later) | "Recommended / next up on" | `getRecommendedPrograms(hasAired=false)` |

Notes:
- `getLiveTvChannels` with `addCurrentProgram` is already used (`ui/livetv/TvManagerHelper.kt:41-48`), so API access exists
  (`ItemRowAdapterHelper.kt:451-486` `retrieveLiveTvChannels`; `BrowseRowDef(String, GetLiveTvChannelsRequest)` at `BrowseRowDef.java:111`;
  `HomeFragmentBrowseRowDefRow.kt:33`). Favourites and recent rows need NO new adapter code, only new `HomeFragmentHelper` functions
  (pattern `loadOnNow`, `HomeFragmentHelper.kt:74-84`) and `when` branches.
- Direct tiles: add Guide and "Channels" (all channels list) `GridButton`s. Guide already exists; "Channels" needs a destination (could reuse
  `Destinations.librarySmartScreen` for the Live TV view, `ItemLauncherHelper.kt:42`, or a new simple grid fragment reusing `BrowseGridFragment`).
  Add `LiveTvOption.LIVE_TV_CHANNELS_OPTION_ID = 3000` (3000 is unused) and handle in `HomeRowsFragment.kt:253-258`.
- Large logo + progress: extend `CardPresenter.getDisplayConfig` (`:221-241`) with a "live" variant (see section 6) and make
  `ProgressIndicator` (`ItemCardBaseItemOverlay.kt:150-175`) also derive progress from `startDate/endDate` for `PROGRAM` and for channels with `currentProgram`.
- Time-based refresh: a small `lifecycleScope` loop in `HomeRowsFragment` (e.g. every 60 s while RESUMED) that calls `ReRetrieveIfNeeded()`
  for rows whose `queryType` is `LiveTvProgram/LiveTvChannel`; do not refresh whole home.
- Start in Live TV: see section 7 preference `startupDestination`.

## 6. Card layout: "poster else channel logo with title"

The plugin (IPTV, <plugin-repo>) already renders a server-side composed image: poster when available, otherwise a card with channel logo
and programme title. The client then only has to ask for the right image and not crop it:
- Programme card: image type PRIMARY (or THUMB when provided), 16:9; `BaseItemDtoBaseRowItem.getImage` already falls back THUMB -> PRIMARY for `PROGRAM` (`:125,131`).
  Extend the special-case at `:125` from `BaseItemKind.PROGRAM` to include `LIVE_TV_PROGRAM`/`TV_PROGRAM` only if the plugin returns those kinds (check the plugin item type).
- Fallback chain to add (client-side, upstreamable, plugin independent): programme THUMB -> programme PRIMARY -> **channel PRIMARY logo**
  (programme DTO has `channelId`; logo needs an image URL built from `channelId` + `channelPrimaryImageTag`, which Jellyfin exposes on programmes as `ChannelPrimaryImageTag`
  — verify in SDK `BaseItemDto`) -> icon `ic_tv` (`CardPresenter.kt:239`). Logo variant must use `ScaleType.FIT_CENTER` on a neutral background (as channels do at `:228`),
  poster variant `CENTER_CROP` (`:316-324` only supports one scale type per type; make it depend on which fallback was selected, add a field to `BaseRowItemDisplayConfig`, `:132-138`).
- Add a title scrim/overlay for logo-only cards (`ItemCard` overlay lambda, `CardPresenter.kt:330-` area) showing programme title + time range + progress bar.
- Aspect: force 16:9 for live cards via `ImageHelper.ASPECT_RATIO_16_9` instead of `primaryImageAspectRatio ?: 7:9` (`:232-236`), otherwise server images of unknown ratio shift row heights.
- Image requests use `maxWidth/maxHeight` (`:309-313`), so large cards need `staticHeight` of about 180-220dp; pass through `CardPresenter(showInfo, ImageType.THUMB, staticHeight)` constructor (`:63`).

## 7. Preferences needed (all new)

| Pref (class) | Type, key, default | Purpose |
|---|---|---|
| `HomeSectionType.LIVE_TV_ON_NOW / _FAVORITES / _RECENT` (`UserSettingPreferences`, server synced) | enum values | rows placed via existing home screen settings, no new settings UI |
| `startupDestination` (`UserPreferences`) | enum `StartupDestination {HOME, LIVE_TV_GUIDE, LAST_CHANNEL}`, key `startup_destination`, default `HOME` | start in guide, or tune last played channel, for IPTV-box use |
| `startupLastChannelDelay` (optional) | long ms, default 0 | let user cancel auto-tune |
| `liveTvHomeCardStyle` (optional, `UserPreferences`) | enum {STANDARD, LARGE_LOGO}, default STANDARD | large cards vs classic; reduces upstream risk |
| `liveTvHomeProgress` (optional) | boolean, default true | show progress bar on live cards |

Settings UI: put the Live TV row toggles in `SettingsHomeScreen` (new "Live TV" section) and `startupDestination` in `SettingsCustomizationScreen`
or `SettingsAuthenticationScreen` (auto-sign-in group). Strings to add in `values/strings.xml`: `home_section_livetv_on_now`, `..._favorites`, `..._recent`,
`lbl_channels` (check existing `channels`), `pref_startup_destination`, option labels.

## 8. Files to change (by feature)

- Rows: `constant/HomeSectionType.kt`, `ui/home/HomeRowsFragment.kt` (when branches + timer), `ui/home/HomeFragmentHelper.kt` (3 loaders),
  `ui/home/HomeFragmentLiveTVRow.kt` (Channels tile), `constant/LiveTvOption.kt`, `strings.xml`.
- Cards: `ui/presentation/CardPresenter.kt`, `ui/itemhandling/BaseItemDtoBaseRowItem.kt` (logo fallback),
  `ui/composable/item/ItemCardBaseItemOverlay.kt` (programme progress), optionally `ui/itemhandling/ItemRowAdapterHelper.kt` (nothing for channels).
- Startup: `preference/UserPreferences.kt`, `ui/startup/StartupActivity.kt:166-181` (new `when` branch before `else -> null`),
  `ui/settings/screen/customization/SettingsCustomizationScreen.kt` (or authentication screen), `ui/navigation/Destinations.kt`.
  "Last channel": get channels sorted DATE_PLAYED desc, limit 1 (`TvManagerHelper.kt:41-48`) then `playbackHelper.getItemsToPlay` + `playbackLauncher.launch`
  as in `ItemLauncher.java:177-190`; do it in `MainActivity`/home after navigation reset so Back lands on home.
- TvProvider (later): `integration/LeanbackChannelWorker.kt`, new preference to toggle.

## 9. Risks for upstream acceptance

- Maintainers (jellyfin-androidtv) generally want features to match jellyfin-web and be opt-in; new `HomeSectionType` values must have
  serialized names that do not break jellyfin-web/other clients reading the same DisplayPreferences (unknown values are ignored by web, but test).
  Prefer local `UserPreferences` for client-only options.
- Large behaviour changes to `CardPresenter` are high risk (used everywhere, Compose-based, recently rewritten). Keep changes under `when (baseRowType)` live branches only.
- The "start in X" feature touches startup/auto-login flow; maintainers dislike anything that can lock a user out of the home/settings.
  Needs a clear escape (Back from the guide goes to home) and default off.
- Strings: only `values/strings.xml` English; do not touch translations. Follow tab indentation and existing Kotlin style (ktlint in CI).
- Plugin-specific assumptions (server composed cards) must stay out of upstream PRs: use generic fallbacks (THUMB -> PRIMARY -> channel logo).
- Live data refresh (timer) can be seen as battery/network cost; limit to RESUMED state and Live TV rows only.
- TvProvider changes need permission/behaviour testing on real Android TV, Fire TV does not support preview channels well (`LeanbackChannelWorker.isAvailable`, `:81`).

## 10. Prioritised small PRs

1. **Home: Live TV "Channels" tile + tidy Live TV buttons row** (LiveTvOption id, click handler, destination). Small, low risk.
2. **Programme progress bar on On-now cards** (`ItemCardBaseItemOverlay.kt` only, `startDate/endDate`). Self-contained, visible win.
3. **Programme card fallback: THUMB -> PRIMARY -> channel logo** with 16:9 forced aspect and FIT_CENTER for logos (`BaseItemDtoBaseRowItem`, `CardPresenter`).
4. **Home sections "Favourite channels" and "Recently watched channels"** (3 files + strings; no adapter work).
5. **Periodic refresh of On-now/channel rows** while the home is resumed.
6. **Startup destination preference (Home / Guide / Last channel)** (UserPreferences, StartupActivity, settings screen). Most valuable for IPTV boxes; own PR due to review sensitivity.
7. **Large "live" card style option** (`liveTvHomeCardStyle`) and a bigger On-now row layout.
8. **TvProvider: favourite/on-now channel for Android TV launcher** (largest, last).
Our own APK can carry 1-7 together on a branch, while upstream PRs are rebased individually off `master`.
