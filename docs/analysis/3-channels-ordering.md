# 3. Live TV channels: list, ordering, grouping, favourites

Scope: jellyfin-androidtv v0.20.2, Jellyfin Kotlin SDK 1.8.12 (`gradle/libs.versions.toml:32`). Read-only analysis.
Paths are relative to `app/src/main/java/org/jellyfin/androidtv/`. Items marked (verify) are from memory of the
server/SDK API and must be checked against the SDK jar or a live server before coding.

## 1. Current state

### 1.1 How channels are fetched
There are two independent fetch paths:

1. **Guide / player channel list (the important one)** - `ui/livetv/TvManagerHelper.kt:32-57` `loadLiveTvChannels()`.
   Calls `api.liveTvApi.getLiveTvChannels(addCurrentProgram = true, enableFavoriteSorting = favsAtTop, sortBy, sortOrder)`
   with **no limit, no type, no isFavorite, no fields**. So everything (TV and Radio mixed, all channels) is loaded in one
   request and cached in static fields of `ui/livetv/TvManager.java:45-46` (`allChannels`, `channelIds`).
   - Only two orderings exist: `DATE_PLAYED desc` or `SORT_NAME asc` (line 45-46).
   - Consumers: `LiveTvGuideFragment.java:224-234` (guide), `CustomPlaybackOverlayFragment.java:779` (in-player guide) and
     `:1297-1312` `prepareChannelAdapter()` (the "Channels" row of the in-player quick changer, `ChannelCardPresenter`).
2. **Live TV library page (browse rows)** - `ui/browsing/BrowseViewFragment.java:90-104`: rows "On now", "Coming up",
   "Favorite channels" (`BrowsingUtils.kt:203-205` `createLiveTVChannelsRequest(isFavorite=true)`), "Other channels"
   (`isFavorite=false`), then recordings. Paged 40 at a time via `ItemRowAdapterHelper.kt:451-479`. No sort, no type, so
   server default order (by channel number/sort name). Home screen row only offers 4 buttons: Guide, Recordings, Schedule,
   Series (`ui/home/HomeFragmentLiveTVRow.kt:27-34`, same in `BrowseViewFragment.java:197-201`).

### 1.2 Sorting and favourites
- Preference class `preference/LiveTvPreferences.kt:9-25`, stored **server-side in DisplayPreferences id "livetv"** (so it
  follows the user across devices): `channelOrder` (string), `favsAtTop` (bool, default true, line 18), indicator flags.
- Enum `preference/constant/LiveTvChannelOrder.kt:7-19`: `LAST_PLAYED` -> `DatePlayed`, `CHANNEL_NUMBER` -> `SortName`.
  UI: `ui/settings/screen/livetv/SettingsLiveTvGuideChannelOrderScreen.kt:37-48` (radio list) and
  `SettingsLiveTvGuideOptionsScreen.kt:44-64` (sort + "favourites first" checkbox).
- **Likely bug (verify):** default value is `ItemSortBy.DATE_PLAYED.name` = `"DATE_PLAYED"` (`LiveTvPreferences.kt:16`) but
  `TvManagerHelper.kt:38` compares with `.serialName` (`"DatePlayed"`). Until the user explicitly picks an order, the
  comparison is false and the list is sorted by name while the settings screen shows "last played"
  (`LiveTvChannelOrder.fromString` falls back to LAST_PLAYED, line 17). Small stand-alone upstream fix.
- "SortName" is labelled "channel number" but is the server's SortName. Jellyfin builds channel SortName from the number
  (zero padded) when it exists, otherwise the name, so it is only an approximation (verify with the IPTV plugin).
- Favourite toggle: guide only, via the MENU/long-press path `LiveTvGuideFragment.java:313-314` ->
  `LiveTvGuideFragmentHelper.kt:50-69` `toggleFavorite()` -> `ItemMutationRepository.setFavorite`. Updates the header star
  (`GuideChannelHeader.java:52-53, 70-75`) but not `TvManager.allChannels`; ordering is refreshed only after a reload.
  No favourite toggle in the player channel row or on the browse cards.
- Guide "filters" (`ui/livetv/GuideFilters.java:13-50`, `SystemPreferences.kt:33-58`) are **program** filters
  (movies/news/series/kids/sports/premiere) stored locally. They are not channel filters and there is no favourites-only
  or genre/group filter. When any filter is on, paging is disabled and programs for all channels are fetched
  (`LiveTvGuideFragment.java:465-467, 580`).

### 1.3 Last / recently watched
- `TvManager.java:51-65`: last and previous channel ids in local `SystemPreferences` (`SystemPreferences.kt:22,27`), written on
  every tune in `PlaybackController.java:555-557`. `updateLastPlayedDate()` (`TvManager.java:91-98`) patches only the
  in-memory DTO's `userData.lastPlayedDate`.
- "Recently watched" ordering is delegated to the server (`SortBy=DatePlayed`), i.e. relies on the server recording
  play state for channels. `PreviousLiveTvChannelAction.kt:27` (last-channel button) uses the previous-id pref.
- No in-app history list, no channel up/down, no number entry: grep finds no `KEYCODE_CHANNEL_UP/DOWN`, `KEYCODE_0..9`
  handling for Live TV. Player key handling is in `ui/playback/CustomPlaybackOverlayFragment.java:~480-610`:
  DPAD_DOWN on live TV opens quick changer (`:521-528`, `showQuickChannelChanger` `:1135-1146`, scrolls to
  `getAllChannelsIndex(lastChannel)`), MENU/Y opens the in-player guide (`:550-552`), `switchChannel()` at `:634-650`.

### 1.4 What the server offers (SDK `getLiveTvChannels`, verify exact signature in sdk 1.8.12)
Parameters: `type` (ChannelType.TV / RADIO), `isMovie/isSeries/isNews/isKids/isSports`, `isFavorite`, `isLiked`, `isDisliked`,
`enableFavoriteSorting`, `addCurrentProgram`, `sortBy`, `sortOrder`, `startIndex`, `limit`, `fields`, `enableUserData`,
`enableImages`. Channel DTO (`BaseItemDto`, type `TV_CHANNEL`): `number`, `channelType`, `name`, `sortName`,
`userData.isFavorite/lastPlayedDate`, `currentProgram`, `tags`/`genres` (normally empty for tuner channels).
- **No channel group / category concept** and no tag/genre filter on the channels endpoint. M3U `group-title` is, as far
  as I know, not exposed by the stock M3U tuner (verify). Genres exist on **programs** (`getLiveTvPrograms(genres, genreIds,
  isNews...)`), and `isMovie/isSports/...` flags on the channels endpoint are derived from the *current* program(s).
- **No per-user "hidden channel" API** in the client-facing endpoints. Server has per-user channel access
  (`UserPolicy.EnableAllChannels/EnabledChannels`, admin only) (verify whether it applies to tuner channels). Disabled channels
  per tuner is a server-wide admin option. So "hide" must be client-side (local/DisplayPreferences) - see PR 6.

## 2. Designs

Common prerequisite (PR 1): one channel repository, replacing the static `TvManager` cache for new code. Keep `TvManager`
as a facade so existing Java callers keep working.

### 2.1 Order modes: number / name / recently watched / favourites first
- **Server:** all supported already (`SortBy=SortName|DatePlayed`, `enableFavoriteSorting`). Numeric channel order needs the
  `number` field; server SortName only approximates it. Safer: client-side sort on `channel.number` (parse as
  `major.minor` decimal; non-numeric last), with name tie-break. Cost: one list sort, trivial.
- **Client files:** `preference/constant/LiveTvChannelOrder.kt` (add `NAME`, `NUMBER` real, keep `LAST_PLAYED`),
  `preference/LiveTvPreferences.kt` (keep key `livetv-channelorder`, fix default), `ui/livetv/TvManagerHelper.kt:37-47`
  (map enum -> request; apply client comparator for NUMBER), `SettingsLiveTvGuideChannelOrderScreen.kt` (already iterates
  `entries`, so a new enum value shows up automatically), strings in `res/values/strings.xml`.
- **Preference / default:** existing key; unknown/legacy values map to current behaviour; `CHANNEL_NUMBER` entry keeps
  `SortName` wire value so old stored prefs behave exactly as before. New modes are additive.
- **Risks:** DisplayPreferences is shared with other clients (Jellyfin web/Swiftfin may write "livetv-channelorder"?) - unknown
  strings must be tolerated (`fromString` already falls back). Favourite-first + client sort must reapply the favourites
  partition after sort (server does it only for server sorts).

### 2.2 TV vs Radio separation
- **Server:** `channelType` on DTO and `type=TV|RADIO` request parameter (verify). Radio exists when the tuner provides it
  (M3U/HDHomeRun radio, IPTV radio if the plugin sets `ChannelType.Radio`).
- **Client:** `TvManagerHelper.kt` add `type` param; keep one load and split client-side by `channelType` to avoid two
  requests (list is small). Add a "TV / Radio" switch: in guide settings (`SettingsLiveTvGuideOptionsScreen.kt` new
  ListButton) and as a header toggle in the in-player quick list. Browse page: add a "Radio" row only if any radio channel
  exists (`BrowseViewFragment.java:100-104`).
- **Preference:** `livetv-channeltype` enum {ALL (default, today's behaviour), TV, RADIO} in `LiveTvPreferences`.
  Optional: radio playback should use the audio layout (out of scope here; see the playback area report).
- **Risks:** radio channels in the video player show a black screen; ALL default keeps current behaviour. Guide paging uses
  list indexes (`LiveTvGuideFragment.java:458-593`), so filtering must happen before `TvManager.allChannels` is set.

### 2.3 Groups / categories
- **Server:** no first-class groups. Options by increasing cost, all without plugin-specific code:
  1. By `ChannelType` (TV/Radio) - free.
  2. By **channel tags/genres if present** on the DTO (`BaseItemDto.tags` / `genres`) - request `fields=Tags,Genres`
     (verify availability for `TV_CHANNEL`). Group name = first tag. If empty -> group disappears.
  3. By **current program genre/flags** (isNews/isSports/isKids/isMovie query flags already on the endpoint) - three-four
     cheap requests, gives "News / Sports / Kids / Movies" virtual groups; changes through the day, so label as "On now: Sports".
  4. By number range (hundreds block, e.g. 100-199) - purely client side, optional, off by default.
- **Client:** a `ChannelGroup(id, title, filter: (BaseItemDto)->Boolean)` list built in the new repository (PR 1/5); UI =
  chips/row header in the in-player list (PR 7) and a new group picker in guide options (`SettingsLiveTvGuide*Screen.kt`,
  new route in `ui/settings/routes.kt` next to `LIVETV_GUIDE_CHANNEL_ORDER`). Browse page can render one row per group
  (`BrowseViewFragment.java:100-104` pattern) when group mode is on.
- **Preference:** `livetv-group-mode` {NONE (default), TYPE, TAG, NUMBER_RANGE}; selected group id stored locally
  (SystemPreferences, like `GuideFilters`) rather than in shared DisplayPreferences.
- **Risks:** inconsistent tags between providers -> groups shown only when >= 2 non-empty groups exist; guide paging with a
  group filter has the same constraint as `mFilters.any()` (disables paging, loads all programs, `LiveTvGuideFragment.java:465-467`).

### 2.4 Hide channels
- **Server:** none per user (see 1.4). Admin-level hiding is a server setting; client cannot write it.
- **Client:** store hidden channel ids as a string set. Prefer `LiveTvPreferences` (DisplayPreferences custom prefs, syncs
  between the user's devices; key e.g. `livetv-hiddenchannels`, comma-joined ids; size is small). Fallback local
  `SystemPreferences`. Filter in `TvManagerHelper.kt` after fetch, so guide, player list and browse stay consistent
  (browse rows use a separate request path, `ItemRowAdapterHelper.kt:451`; filter `response.items` there too).
  Toggle UI: same place as the favourite toggle (`LiveTvGuideFragmentHelper.kt:50-69`) as a menu entry "Hide channel", plus a
  "Hidden channels (N)" settings screen with "Unhide" list.
- **Preference:** empty set by default -> identical behaviour. Add "show hidden" toggle for recovery.
- **Risks:** DisplayPreferences size/format limits (custom prefs map of strings, ok); channel ids change on tuner re-scan
  (stale ids ignored); never hide the currently playing channel from `switchChannel` (`CustomPlaybackOverlayFragment.java:634`).

### 2.5 Quick jump by channel number
- **Server:** none needed; `number` already loaded. **Client:** handle `KEYCODE_0..9` / `NUMPAD_0..9` in
  `CustomPlaybackOverlayFragment` key handler (before the live-TV branches around `:521`) and in guide
  `LiveTvGuideFragment.onKey` (`:313-354` area): accumulate digits with ~1.5 s timeout + Enter/OK to commit immediately, show a
  small number overlay, then `switchChannel(id)` (player) or scroll/focus (guide, via `displayChannels(ndx, PAGE_SIZE)`
  `:458`). Lookup: build `Map<String number, id>` in the repository; exact match first, then prefix match on timeout.
  Also bind `KEYCODE_CHANNEL_UP/DOWN` (+ `PAGE_UP/DOWN` on some remotes) to next/previous in the current order; today missing.
- **Preference:** `livetv-numberentry` boolean, default true (adds keys that were previously ignored; risk of changing
  behaviour on remotes with number keys mapped to seek on VOD - restrict to `isLiveTv()` only).
- **Risks:** Fire TV remotes have no number keys (touch via the on-screen list instead); on-screen digit pad could come later.

### 2.6 Compact channel list over playback
Today: DPAD_DOWN shows the leanback popup row with large cards (`prepareChannelAdapter` `:1297-1312`,
`ChannelCardPresenter.kt`), or full in-player guide (`:550`). Proposal: a Compose side panel (left, ~30% width, vertical
list, number + logo + name + now-playing title + progress bar + star). Reuse `ChannelCardView` data, no new requests
(`currentProgram` already loaded via `addCurrentProgram=true`, `TvManagerHelper.kt:43`). Open with DPAD_LEFT or a new
channel-list key while overlay hidden; OK = switch, long OK = favourite toggle, MENU = group/sort/hide actions. Replaces
nothing by default: pref `livetv-channellist-style` {POPUP_ROW (default), SIDE_LIST}. Files: new
`ui/playback/overlay/ChannelListPanel.kt` (Compose), hook in `CustomPlaybackOverlayFragment.java:521-528` and `:1135`.
Risks: focus handling between the leanback overlay and Compose (the in-player guide already uses `mGuideVisible` /
`mPopupPanelVisible` flags - add a third flag and update back-key handling at `:506-519`); biggest single PR, ship last.

### 2.7 Recently watched
- Add a real "Recent" group fed from a local MRU list of the last ~10 ids (extend `setLastLiveTvChannel`,
  `TvManager.java:55-61`) instead of relying on server `DatePlayed`, which may not be updated for channels on every server
  (verify) and costs a full re-sort. Pref: reuse `LAST_PLAYED` order + "Recent" group. Zero server requirements.

## 3. Using IPTV plugin data without plugin-specific code
The client only needs generic Jellyfin fields, all of which the plugin can already supply:
- **Channel `Number`** -> numeric sort (2.1) and number entry (2.5). Make sure numbers are plain integers/decimals and unique;
  the client must not assume SortName == number.
- **`IsFavorite`** -> `userData.isFavorite` via standard `UserData` favourite endpoints (`ItemMutationRepository.setFavorite`),
  works today in guide; no plugin code in the client. Plugin should persist favourites per Jellyfin user if it implements
  its own `IChannel`/tuner favourites; otherwise the server's own UserData is used automatically.
- **Genres from EPG** -> program `genres` + `isNews/isSports/isKids/isMovie` program flags (already used by `GuideFilters.java:38-50`
  and the `getLiveTvChannels` flag params). Gives "On now: Sports/News/Kids/Movies" virtual groups (2.3 option 3) for free.
  If the plugin can also set channel `Tags` (e.g. "HD", "Bulgarian", package/category name) and `ChannelType` (Radio), the
  tag-based groups (2.3 option 2) and TV/Radio split (2.2) work with no client special-casing.
- Recommendation for the plugin: fill `ChannelType`, `Number`, and `Tags` consistently; avoid duplicating numbers across
  HD/SD variants (use `1.1`-style or distinct numbers).

## 4. Prioritised list of small PRs (upstream-friendly)

| # | PR | Files | Size | Default behaviour change |
|---|----|-------|------|--------------------------|
| 1 | Fix channel-order default/serial-name mismatch (`DATE_PLAYED` vs `DatePlayed`) and centralise mapping in `LiveTvChannelOrder` | `LiveTvPreferences.kt:16`, `TvManagerHelper.kt:37-47`, `LiveTvChannelOrder.kt` | XS | Default becomes what UI already shows (last played); mention in PR |
| 2 | Real channel-number sort + "By name" order (client-side comparator), tests for number parsing | `LiveTvChannelOrder.kt`, `TvManagerHelper.kt`, strings, unit test | S | none (new enum values) |
| 3 | Number-key entry and CHANNEL_UP/DOWN in player and guide | `CustomPlaybackOverlayFragment.java` key handler, `LiveTvGuideFragment.java`, `TvManager.java` (number lookup), pref in `LiveTvPreferences` | M | on by default but live-TV only (can default off for upstream) |
| 4 | Favourite toggle in player channel list + update in-memory `allChannels` so order refreshes without reload | `CustomPlaybackOverlayFragment.java`, `TvManager.java`, `LiveTvGuideFragmentHelper.kt:50-69` | S | none |
| 5 | TV / Radio separation (`channelType`), "All" default | `TvManagerHelper.kt`, guide options screen, prefs, strings | S | none |
| 6 | Hide channels (+ "Hidden channels" settings screen) | `TvManagerHelper.kt`, `ItemRowAdapterHelper.kt:451-479`, `LiveTvPreferences.kt`, settings screen + `routes.kt` | M | none (empty set) |
| 7 | Channel groups by tag/type/genre-on-now + group picker; "Recent" MRU group | new `ChannelGroup` model, guide options, `TvManager.java:55-61` | M | none (group mode NONE) |
| 8 | Live TV library page: sort, favourites-only/radio rows, "Recent" row | `BrowseViewFragment.java:90-104`, `BrowsingUtils.kt:203` | S | none |
| 9 | Compact side channel list over playback (Compose) | new Compose panel, `CustomPlaybackOverlayFragment.java:521-528,1135-1146` | L | none (pref default POPUP_ROW) |

Order rationale: 1-2 are pure fixes/additive and the most likely to be accepted quickly; 3-4 deliver the biggest daily
usability gain on remotes; 5-8 depend only on a shared filtered list (introduce a small `ChannelListFilter` function in PR 5
and reuse); 9 is the large UI change and should wait for the playback-UI area work to avoid conflicts in the same fragment.

## 5. Cross-cutting risks
- `TvManager` is a Java static singleton (`TvManager.java:45-49`); guide paging uses indexes into `allChannels`
  (`getAllChannelsIndex` `:77`). Any filtering/ordering must be applied **before** the list is stored, never on a copy, or
  the guide's page math and `fillChannelIds()` (`:112-126`) break.
- `CustomPlaybackOverlayFragment.java` is large, Java, and shared with VOD; every key addition must be gated on
  `getPlaybackController().isLiveTv()` (note the existing precedence bug at `:550`: `isLiveTv() && MENU || BUTTON_Y`
  opens the guide for non-live content too; avoid touching it in unrelated PRs).
- DisplayPreferences custom keys are shared with other Jellyfin clients; use `livetv-` prefixed keys, tolerate unknown values.
- Large channel lists (IPTV 1000+): the single unpaged request at `TvManagerHelper.kt:42` plus `addCurrentProgram` can be slow;
  PR 5-7 should not add more full-list requests (split client-side).
