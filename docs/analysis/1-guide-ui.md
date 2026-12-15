# Live TV programme guide UI - analysis (v0.20.2 fork)

Scope: `app/src/main/java/org/jellyfin/androidtv/ui/livetv/*` plus the view classes in `ui/` (`ProgramGridCell`,
`GuideChannelHeader`, `GuidePagingButton`, `LiveProgramDetailPopup`) and layouts `res/layout/live_tv_guide.xml`,
`program_grid_cell.xml`, `channel_header.xml`. Read-only analysis; nothing was built or run.
Abbreviations: LTGF = `LiveTvGuideFragment.java`, TM = `TvManager.java`, TMH = `TvManagerHelper.kt`,
LTGH = `LiveTvGuideFragmentHelper.kt` (all under `ui/livetv/`).

## 1. How the guide is built and loads data

Architecture: one Fragment (LTGF, Java, 791 lines) with hand-built Android Views, no RecyclerView / Leanback / Compose
for the grid itself (only the two settings dialogs are ComposeViews, `live_tv_guide.xml:251-259`, LTGH:89-139).
Static singleton cache in `TvManager` (static `allChannels`, `channelIds`, `mProgramsDict`, TM:45-49).

Load sequence:
1. `onResume` -> `mFilters.load()` (reads 6 booleans from `SystemPreferences`, GuideFilters:27-34) -> `doLoad()` (LTGF:253-266).
   `doLoad` reloads only if `forceReload`, guide start older than 30 min, or no rows (LTGF:261).
2. `load()` (LTGF:221) sets start = now, `fillTimeLine(start, hours)` where hours = **9 normal, 4 if any filter**
   (`getGuideHours`, LTGF:217-219, constants LTGF:68-69).
3. `TvManager.loadAllChannels` -> `loadLiveTvChannels` (TMH:32-57): ONE call
   `liveTvApi.getLiveTvChannels(addCurrentProgram=true, enableFavoriteSorting=favsAtTop, sortBy=DATE_PLAYED desc | SORT_NAME asc)`
   with no `startIndex/limit` (all ~270 channels, with currentProgram embedded - which the grid then does not use).
   Sort order is whatever the server returns; `channelOrder` pref and `favsAtTop` are the only controls.
4. `fillChannelIds()` (TM:112-126) builds a `UUID[]` mirror of the list and returns the index of the last tuned channel;
   `load()` uses it to open a page of `PAGE_SIZE=75` channels centred on it (LTGF:224-234).
5. `displayChannels(start, max)` (LTGF:458) -> `loadProgramData()` (LTGF:478) -> `TvManager.getProgramsAsync` (TM:128) ->
   ONE call `liveTvApi.getLiveTvPrograms(channelIds=<slice>, enableImages=false, sortBy=START_DATE, maxStartDate=end, minEndDate=start)`
   (TMH:71-77). No `limit`, no `fields`, no `userId`. Result is bucketed per channel into `mProgramsDict` (TM:151-160).
6. `DisplayProgramsTask` (an `AsyncTask`, LTGF:496-604, deprecated API) iterates channels in a background thread, builds a
   `LinearLayout` row of `ProgramGridCell`s per channel (`getProgramRow`, LTGF:612-705), and posts every
   header+row to the UI thread one by one (LTGF:553-570). Then `onPostExecute` adds paging rows, status texts, requests focus.
7. Paging: with no filter, 75 channels per page, with `GuidePagingButton` rows "load channels X-Y" above/below (LTGF:507-521, 580-591).
   Time paging: D-pad right on the last cell / left on the first cell pops an AlertDialog "load next N hours?"
   (LTGF:358-373, 409-421) which calls `pageGuideTo` (LTGF:423) = `forceReload` + `loadProgramData()` - note it does NOT re-fetch
   channels, only programs.
8. Selecting a cell: `ProgramGridCell.onFocusChanged` -> `setSelectedProgram` (LTGF:764) -> 500 ms debounce -> `refreshSelectedProgram`
   (LTGH:71) does an extra `userLibraryApi.getItem(programId)` per focus settle to fill the detail header
   (title / overview / poster 150sp square, LTGF:746-762).
9. Time-axis geometry: fixed `7dp` per minute, `55dp` row height (LTGF:65-66). Programs clipped to the window, gaps filled with
   synthetic "No program data" cells (`createNoProgramDataBaseItem`, LTGH:35-48).

### The "4h / filters" logic
- `any()` filter => window shrinks 9h -> 4h (LTGF:218) and paging by channel is disabled; `displayChannels` forces
  `start=0, end=size-1` (LTGF:464-468) i.e. programmes are requested for ALL channels in ONE request.
- Filtering is 100 % client-side. `TvManager.getProgramsForChannel(channelId, filters)` (TM:162-175): a channel row is shown if ANY programme
  in the window passes `GuideFilters.passesFilter`; then ALL programmes of that channel are shown (not only the matching ones).
  Channels with zero matches return empty list and `getProgramRow` returns `null` for them when filtered (LTGF:616-617) -> row skipped.
- Banner text: `GuideFilters.toString()` "Content filtered. Showing channels with movies" (GuideFilters:63-65), shown in
  `filterStatus` with `" for 4 hours"` (LTGF:594); channel counter `displayedChannels + " of " + mAllChannels.size() + " channels"` (LTGF:593).
  All these strings are hard-coded English, not in `strings.xml`.
- Filters are persisted in `SystemPreferences` (`guide_filter_*`, SystemPreferences.kt:33-58) and silently re-applied on every
  start, with no on-screen way to see them except the small status line bottom-right and the filter icon (no "clear filter" button in the guide).

## 2. Why a saved filter can show "0 of N channels" with an empty grid

Observed: Fire TV, saved `movies` filter, server had matching programmes. Candidate causes ranked by likelihood.

**A (most likely, high confidence in mechanism, needs one curl to confirm): the programme request for all channels fails and the failure is swallowed.**
- With a filter, `getProgramsAsync` passes ALL channel ids (~270) in one GET: `getLiveTvPrograms(channelIds = ...)` (TM:134, TMH:71-72).
  The SDK sends `channelIds` as a query parameter; 270 x 37 chars (36-char UUID + separator) is ~10 KB of URL. Kestrel's default
  max request line is 8 KB (and many reverse proxies / nginx default `large_client_header_buffers` is 8 KB too), so the server or the
  proxy answers 400/414. Without a filter only 75 ids (~2.8 KB) are sent, which is why the unfiltered guide works.
- `getPrograms` catches every exception and calls `callback(null)` (TMH:79-85) with no log; `getProgramsAsync` then calls
  `outerResponse.onResponse()` regardless (TM:134-146). `mProgramsDict` is left as the empty map from the previous `buildProgramsDict`
  (or never filled), so every channel has 0 programmes -> every row returns `null` (LTGF:616-617) -> `displayedChannels == 0`
  -> banner "0 of 270 channels", empty grid, no error shown.
- Verify: `GET /LiveTv/Programs?ChannelIds=<270 ids>&MaxStartDate=...&MinEndDate=...` through the same host/proxy the Fire TV uses; or
  watch Jellyfin / proxy logs for 400/414 at the moment of opening the guide. A user with a bigger proxy limit would never see it.
- Fix direction: chunk channel ids (e.g. 50-75 per request, in parallel with a concurrency cap) or use the POST variant
  (`POST /LiveTv/Programs` takes a `GetProgramsDto` body) and surface a visible error state + log instead of `callback(null)`.

**B: the window is only 4 h and the genre flags are server metadata.** `isMovie` etc. come from the provider's programme flags
(`BaseItemDto.isMovie` = `ProgramInfo.IsMovie`). IPTV/XMLTV-style sources (and a custom plugin such as the IPTV one) often leave
IsMovie unset or only set it for the programmes that carry an explicit category, and only 4 h are checked (FILTERED_HOURS, LTGF:69).
A server-side "has movies" does not imply "has movies in the next 4 h with IsMovie=true". The code gives no hint to the user (just "0 of N").
`passesFilter` is also strict about combined flags (GuideFilters:41-46): `movies` filter + `premiere` on returns false for every non-new movie.

**C: `channelIds` can be filled with nulls.** `fillChannelIds()` allocates `channelIds = new UUID[n]` but returns early when no last-tuned
channel is stored (`if (last == null) return ndx;`, TM:117) BEFORE the loop that fills the array (TM:119-122). On a fresh install / cleared
prefs `Arrays.copyOfRange(channelIds,...)` (TM:134) yields null ids -> request fails -> same silent empty result as A. Easy, certain fix
(move the early return after the loop). Also `setLastLiveTvChannel` calls `fillChannelIds()` (TM:60) so it self-heals after the first tune.

**D: stale/empty dict on cancelled or racing loads.** `mProgramsDict` is a static replaced wholesale (TM:152) and `getProgramsAsync`
has no request token; a quick filter change (dialog dismiss does `forceReload()+doLoad()`, LTGH:102-105, 128-131) while a previous request
is in flight can display the result of the older request/filter. Minor.

**E: `getProgramRow` hides rows, but `displayedChannels` is the only "result" signal**, so cause A/B/C all look identical to the user.
A proper empty state ("No channels match 'movies' in the next 4 h. Press OK to clear filters") would also make this diagnosable.

## 3. Focus and D-pad behaviour

- Two parallel scroll containers: channel column (`channelScroller`, 160sp) and programme grid (`programVScroller` > `programHScroller`),
  scroll-synced with listeners both ways (LTGF:172-200). Row i of `mChannels` must match child i of `mProgramRows`; this is index based
  (`setSelectedProgram`, LTGF:770-788), which breaks if a header or row is missing/added independently (paging rows add placeholder TextViews to
  keep alignment, LTGF:514-517, 585-587).
- Focus is native Android focus search over a LinearLayout-of-LinearLayouts. To make vertical moves predictable, `TvManager.setFocusParams`
  (TM:205-229) sets `nextFocusUp/DownId` on EVERY cell to the first cell of the neighbouring row whose end is after this cell's start. That is
  O(rows x cells x cells) and relies on `cell.setId(currentCellId++)` (LTGF:606, 630, 662...) - ids are never reset so they grow forever across reloads
  (benign but leak-like); the cast `(ProgramGridCell) row.getChildAt(i)` also would crash if a row ever held another view type.
- Edge cases: `setFirst()`/`setLast()` use reference equality `start == mCurrentGuideStart`, `end == mCurrentGuideEnd` (LTGF:664, 677, 680) on
  `LocalDateTime` objects, so isFirst/isLast are unreliable; `setLast()` is never set on the trailing fill cell (LTGF:698-701) and the "no data"
  fill cells for a fully empty channel use `mCurrentGuideEnd.plusMinutes(...)` as end (LTGF:626, a bug: end should be start+30). Consequence: the
  "load next hours" dialog may not fire on some rows, and may fire from the wrong row.
- Left on the first cell only pages back if the programme is in the future (LTGF:369), so you cannot go "to now" with LEFT; a clock/"reset" icon
  only appears after paging ahead (LTGF:597) and is itself a tiny 25dp button reachable only by moving focus out of the grid.
- Keys: OK short = play if running else popup, long OK = programme options / toggle favourite on channel header (LTGF:307-318, 326-346);
  MENU = filters (LTGF:322-325); PLAY = tune. No CH+/CH-/PAGE_UP/PAGE_DOWN handling, no number keys, no fast time jump (e.g. FF/RW = +-2h). The
  `KEYCODE_MEDIA_PLAY` case falls through into the DPAD_RIGHT case when the popup is showing (missing `break`/`return`, LTGF:348-358).
- After load, focus goes to the last tuned channel's row (first cell) (LTGF:563-566), not to the programme running NOW in that channel; when the guide
  starts mid-programme the user lands on the first (already running) cell, which is acceptable, but with the 30-min rounded `startTimeRounded` the
  first cell can start before now.
- Spinner overlay is `focusable=true, clickable=true` (live_tv_guide.xml:226-228) to trap focus while loading; it is removed only in `onPostExecute`
  so a failure path that never reaches it (exception in the AsyncTask) leaves the screen locked. `onPause` cancels the task (LTGF:272) but does not hide it.

## 4. Performance risks with ~270 channels

| Risk | Where | Impact |
|---|---|---|
| Whole channel list + `addCurrentProgram` per open | TMH:42-47 | Large JSON (270 channels x embedded programme) parsed on every `load()`; the embedded programmes are unused by the grid. |
| One programme request per page; with filter all 270 channels x 4h, or 75 x 9h unfiltered, no `limit`, no `fields` | TMH:71-77 | Thousands of DTOs (a 270x4h request can be 3-8k items); parse + `HashMap` rebuild on UI-adjacent thread; also the URL-length failure above. |
| Views created = rows x cells (each `ProgramGridCell` inflates a RelativeLayout with nested LinearLayout, builds badge TextViews, reads `LiveTvPreferences` 5x via Koin `get`) | ProgramGridCell:46-112 | 75 rows x ~6 cells = ~450 inflated cells (900+ when filtered: 270 rows); view creation runs off the UI thread in `doInBackground` which is not allowed for views (works only because they are not attached; `requireContext()`/theme access from a worker thread, LTGF:537, 558). Memory heavy on Fire TV sticks (1-1.5 GB RAM, 4k UI). |
| No view recycling: all rows are kept in a `LinearLayout` in two ScrollViews | live_tv_guide.xml:8-50 | O(n) layout/measure on each pass; `setFocusParams` is O(n x m^2). |
| `AsyncTask` + `runOnUiThread` one post per channel | LTGF:553-570 | 270 UI posts and layout invalidations during load; no progressive reveal of first screen. |
| Channel logo per header loaded individually via `AsyncImageView` with `MAX_PRIMARY_IMAGE_HEIGHT` | GuideChannelHeader:57-65 | Full size primary image requested for a 50sp slot; 270 requests when filtered. Request a tight `maxHeight` instead. |
| `getItem()` on every focus settle | LTGH:71-87 | One extra request per cell stop (debounced 500 ms), fine on LAN, slow over WireGuard/WAN. |
| Static caches (`TvManager`) survive process-wide | TM:45-49 | Stale data after account switch; `forceReload` is a global boolean. |
| Date maths via `toInstant(ZoneOffset.UTC)` on `LocalDateTime` | LTGF:619-700 | Not a perf issue, but a correctness risk across DST (mixed zones). |

## 5. What a modern redesign needs (gap list)

Current cell (`program_grid_cell.xml`): title (18sp, 1 line) + info row of tiny badges (NEW, PREMIERE, REPEAT, rating, HD) + rec indicator; a
very faint 20%-alpha genre background tint when `colorCodeGuide` is on (`guide_*_bg` = `#32xxxxxx`, ProgramGridCell:115-129).
Channel header: 160dp wide, name + number + 100x50sp logo (channel_header.xml). Detail area: 150sp square poster, title, info row, 5-line overview.

| Feature | Current state | What is needed |
|---|---|---|
| Programme poster/thumbnail in cells | `enableImages=false` in the query (TMH:73); detail panel loads only for the focused cell | Not for every cell (cost). Add a larger thumb in the detail header (16:9, `ImageType.THUMB/PRIMARY`) and optionally a small thumb in cells wider than ~25 min when focused / on-screen only. Needs `enableImages=true, imageTypeLimit=1, enableImageTypes=[PRIMARY,THUMB]` and a lazy loader per visible cell. |
| Now/next row | No. The channel list shows only name/number | Per channel header: current + next title (data is already in `getLiveTvChannels(addCurrentProgram=true)` `currentProgram`, currently ignored). A compact "Now & Next" mode (list: logo, number, title, progress, next title) is the TV-friendliest layout for 270 channels and needs no time grid. |
| Genre colours | 20% alpha tint, only movie/news/sports/kids, series not coloured | Solid left stripe or stronger fill per genre, add series/documentary, a legend, and genre via `genres[]` as well as the 5 boolean flags. Colours should be theme resources. |
| Progress bar for running programme | None | Thin bar at bottom of the cell and in the channel header, from `startDate/endDate` vs now; refresh each minute (a single `Handler` tick, not per cell). |
| Jump to now | Only a hidden 25dp button after paging ahead (LTGF:163-169, 597) | A permanent focusable "Now" chip, and a key (e.g. PLAY/PAUSE long, or CH-up/down + a hotkey) that resets time to now and scrolls horizontally to current column. |
| Jump by time / day | `FriendlyDateButton` dialog for 15 days (LTGF:389-407) and +-4/9h pages through a yes/no dialog (LTGF:409-421) | Remove confirmation dialog; add FF/RW (+-2h/4h), a time-of-day picker ("Evening 20:00") next to the day picker, and keep the window continuous by prefetching the next window. |
| Favourites first | `favsAtTop` pref passes `enableFavoriteSorting` to server (TMH:44) | Already server-side; needs a visible favourites section/tab (or `isFavorite=true` filter chip) and a quick "favourites only" toggle on the guide, plus sticky heart indicator already exists (`favImage`). |
| Larger channel logos | 100x50sp slot inside a 55dp row; logo can be scaled `centerInside` | Make row height configurable (e.g. 64-72dp), logo 64dp tall, name/number below; pick `getPrimaryImageUrl` with the right size. Single constants `GUIDE_ROW_HEIGHT_DP`/`GUIDE_ROW_WIDTH_PER_MIN_DP` exist (LTGF:65-66) but `channel_header.xml` and `program_grid_cell.xml` hard-code 55dp, so sizing is spread across 3 files. |
| Channel groups / categories | None | Server `LiveTv/Channels` has no group param in the Jellyfin API surface used; a group filter would have to be derived from tags/genres or a plugin-provided field. Out of scope for the first PRs. |
| Empty/error states | None, silent `callback(null)` | Distinct loading / error ("Server did not answer") / "no match" states with a "clear filters" action. |
| i18n | Hard-coded English in `GuideFilters.toString()`, LTGF:593-594, `" @ "` in TM:195 | Move to `strings.xml` plurals. |

## 6. Proposed PR list (small, upstreamable, ordered by value/risk)

P0-P2 are pure bug fixes and are safest to send upstream first.

| # | PR | Files | Risk | Notes |
|---|---|---|---|---|
| 1 | **Fix `fillChannelIds` early return leaving null ids** | `TvManager.java` (TM:112-126) | Very low | One-line move; add a unit test if feasible. Verified by code reading. |
| 2 | **Chunk the programme request and stop swallowing errors** (cause A): split `channelIds` into batches of <= 50-75, run with limited parallelism, merge; log failures with Timber; return a result type (success/failure) instead of `null`; keep stale dict out on failure | `TvManagerHelper.kt` (getPrograms), `TvManager.java` (getProgramsAsync, buildProgramsDict) | Low-medium | Fixes "0 of N channels" most probably. Keep public signature; add `Timber.w`. Needs real-server test with 270 channels + filter. |
| 3 | **Guide empty/error state and filter banner** : show "No channels match <filters> in the next N h" + "Clear filters" button, localise strings, make banner a Fire-TV-legible size; add the filter state to the status line | `LiveTvGuideFragment.java` (onPostExecute LTGF:593-595), `GuideFilters.java` (toString), `live_tv_guide.xml`, `res/values/strings.xml` | Low | Makes issues diagnosable; upstream-friendly. |
| 4 | **Filter semantics**: apply filter per-programme with a configurable window (use 9h like unfiltered or an "any time today" option), also match on `genres`; fix movies+premiere interplay | `GuideFilters.java`, `LiveTvGuideFragment.java` (getGuideHours, LTGF:217), `SystemPreferences.kt` (if a new pref) | Medium | Behaviour change - propose upstream as an option, default unchanged. |
| 5 | **Focus/D-pad correctness**: fix `isFirst/isLast` equality, no-data cell end time (LTGF:626), missing `break` at LTGF:348-358, reset cell ids per load, null-safe cast in `setFocusParams` | `LiveTvGuideFragment.java`, `TvManager.java`, `ProgramGridCell.java` | Low-medium | Pure bug-fix batch; manual D-pad test matrix needed. |
| 6 | **Jump-to-now + time jump keys**: permanent "Now" button, FF/RW = +-2h, remove the yes/no paging dialog (or make it a pref), time-of-day quick pick | `LiveTvGuideFragment.java` (onKeyUp, pageGuideTo), `live_tv_guide.xml`, `FriendlyDateButton.java`, `strings.xml` | Medium | Touches key handling that other PRs (remote channel switching) also touch - coordinate with area 2 agent to avoid conflicts. |
| 7 | **Progress bar + stronger genre colours** in cells (and channel header) | `ProgramGridCell.java`, `program_grid_cell.xml`, `colors.xml`, optionally a `GuideCellProgressView` | Low | Purely visual, behind existing `colorCodeGuide` pref. |
| 8 | **Larger channel header with logo + now/next text** using `currentProgram` already in the channels response | `GuideChannelHeader.java`, `channel_header.xml`, `LiveTvGuideFragment.java` (row height constant, `guide.xml` widths), `TvManagerHelper.kt` | Medium | Changes row height -> must update cell/row/paging placeholders consistently (single dimen). |
| 9 | **Programme thumbnails** in the detail panel (16:9) and optional cell thumb | `TvManagerHelper.kt` (enableImages), `ProgramGridCell.java`, `live_tv_guide.xml` (programImage 150sp square) | Medium-high | Extra bandwidth; do detail-panel first, lazy-load cell images only for visible cells. |
| 10 | **Performance**: replace `AsyncTask` with coroutines; build rows on a background thread as data (not Views), create Views on main; lazy build rows for visible range (virtualise) | `LiveTvGuideFragment.java` (DisplayProgramsTask), `LiveTvGuideFragmentHelper.kt`; ideally a new RecyclerView/`LazyColumn` grid | High | Largest refactor; do last, keep behind the same fragment API. Compose `LazyColumn` of rows with `LazyRow` is the idiomatic modern path but needs TV focus testing. |
| 11 | **Favourites-only / group chips** above the grid | `LiveTvGuideFragment.java`, `live_tv_guide.xml`, `LiveTvPreferences.kt`, `TvManagerHelper.kt` (`isFavorite=true` param) | Low-medium | Server supports `isFavorite` on `getLiveTvChannels`. |

Suggested order for our own APK: 1, 2, 3 (fix the observed bug first) -> 5 -> 7, 8 -> 6 -> 9 -> 11 -> 10. For upstream: send 1, 2, 5 as individual
bug-fix PRs first (small, link to evidence), then 3, then feature PRs 6-8 each behind an existing/new preference with unchanged defaults.

## 7. Open questions / things to confirm on the real setup
1. Run the failing request (270 ids) against the Fire TV's server URL and read the status code (expected 400/414 via Kestrel or a proxy) to confirm A.
2. Check whether the programmes of the IPTV plugin set `IsMovie/IsNews/IsSports/IsKids` at all (`GET /LiveTv/Programs?...` and inspect JSON) to rule B in/out.
3. Confirm Fire TV model/RAM and whether the guide is used over WireGuard (affects per-focus `getItem` and image costs).
4. Check `git log` on upstream master for newer guide changes before starting; the local branch is v0.20.2 and recent commits already touched crash fixes
   (`f90238526`, `04552d661`, `ed796d63d`) in this area.
