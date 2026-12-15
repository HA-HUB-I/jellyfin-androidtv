# Live TV / IPTV improvements for Jellyfin for Android TV — report

Status: **work in progress.** Based on upstream `master` (commit 640683f, after v0.20.2).
Everything is on the `live-tv` branch; the topic branches in the history show how it is split by feature.

## 1. Why

Jellyfin for Android TV treats Live TV as a secondary feature. With a real IPTV lineup
(about 266 channels, Bulgarian cable/IPTV provider exposed through a Jellyfin tuner/EPG plugin)
the daily experience has rough edges:

* the programme guide takes ~10 s to become usable and sometimes shows "0 of N channels";
* channel order in the guide does not match the provider's channel numbers;
* there is no quick channel switching with the remote (CH+/CH-, number entry, D-pad);
* tuning a channel first shows an info page and only then plays;
* after zapping nothing tells you what is on now / next;
* there is no way to browse channels while watching, and no categories.

## 2. What was changed (each item is its own branch / PR candidate)

| Area | Change |
|---|---|
| Guide data | Fix guide channel loading; fix channel ordering (numeric sort keys precomputed once) |
| Zapping | CH+/CH-, direct number entry, last-channel toggle, optional D-pad zapping; setting to choose |
| Info banner | Short now / next / progress banner after a channel switch |
| Channel panel | Side panel over the live picture: logo, number, now/next, progress; OK tunes, long-press OK toggles favourite |
| Categories | Rail inside the panel: All, Favorites, Recent, Movies, Series, Kids, News, Sports (derived from programme flags/genres, empty ones hidden) |
| Keys | OK = standard controls overlay (info, favourite, record); D-pad RIGHT (and DOWN, optional) = channel panel; RIGHT again = categories; BACK closes |
| Home | Live TV entry points on the home screen; "On now" items start playback directly |
| Latency | Live TV start without a blocking info screen, work moved off the main thread |
| Performance | Progressive guide reveal, single-view guide cells, prepared channel-list rows, logo prefetch |
| Settings | New preferences (EN + BG strings); panel on by default, zapping behaviour selectable |

## 3. Screenshots (real Fire TV, 960×540)

| | |
|---|---|
| ![Panel with category rail](img/channel-panel-rail.png) | ![Movies category](img/channel-panel-movies.png) |
| Channel panel with the category rail on the right | Category "Movies" selected (12 channels) |
| ![Controls overlay](img/controls-overlay.png) | ![Zap banner](img/zap-banner.png) |
| Standard controls overlay on OK | Now/next banner after CH+ |

Pictures show third-party broadcast frames and are used only to illustrate the UI.

## 4. Measurements (same device, before → after)

| Step | Before | After |
|---|---|---|
| Channels loaded for the guide | 2.3 s | 1.7 s |
| Building 75 guide rows | 6.6 s | 0.6 s |
| Guide usable (first 10 rows) | 10.3 s | 3.4 s |
| All guide rows attached | n/a | 4.7 s |
| Switching category in the channel panel | multi-second freeze (user report) | 0.41–0.54 s |
| Channel panel open → list focused | n/a | ~2 s |

Timings come from `GuideTiming` log lines (Timber at info level, because Fire OS hides debug logs).
Server answers the channel request in 60–80 ms; the remaining 1.2–1.7 s of "request and parse" is
client side and **its cause is not yet known**.

## 5. Where it was tested

* Device: Amazon Fire TV (model AFTBR92D74, Fire OS based on Android 11), voice remote.
* Server: Jellyfin 12.4.0 in a Proxmox LXC container, ~266 live channels with EPG from an IPTV plugin.
* Build: debug build installed next to the official app (launcher label "Jellyfin Live+"), JDK 21, Gradle, AGP 9.5.
* Unit tests: new logic is covered by JVM tests (channel panel categories/keys, guide cell badges, sort keys).
* Home Assistant (outside the app): a small MQTT bridge shows the playing channel and can tune/favourite
  through the Jellyfin session API. It is a separate homelab tool and not part of this change.

## 6. Checked and found

* Guide: filter state could leave "0 of N channels"; loading honoured `addCurrentProgram` only by accident
  (it was hard-coded on); cell views were inflated from XML per cell, dominating build time.
* Zapping and keys: Fire TV remote has no CH keys, so D-pad/OK semantics matter most.
* Panel: Coil warning "No keyer is registered for BitmapDrawable" came from passing a Drawable as image data.
* Data: a channel name arrives as `Soul &amp; Power` (HTML entity not decoded) — a provider/plugin or server-side data issue, not client code.
* Long channel lists: re-fetching channels on every panel open costs 1–2 s; caching is an open idea.

## 7. Proposals for a better experience

1. Cache the channel list (with a short TTL) for guide and panel.
2. Decode HTML entities in channel and programme names.
3. Let the server/plugin expose real categories instead of deriving them from programme flags.
4. Keep the info banner and panel optional in settings for users who prefer the stock UX.
5. Pre-warm stream probing on the server (done in a separate server plugin) so first tune is not delayed.

## 8. Verification status

Verified on the real device (Fire TV, Jellyfin 12.4.0), driven with `adb`:

* CH+ / CH- zapping (101 -> 102 -> 101) and direct number entry (typing 4, 0, 2 tunes channel 402).
* Holding OK on a row in the channel panel adds a channel to the favourites and holding it again removes it;
  the panel stays open and the server-side favourite list changes accordingly.
  Note: `adb` can only inject the key repeat, not a physically held key, so holding on a real remote is
  still worth a manual check. Holding OK is handled from the key repeat in the panel (not from gesture
  timing), so it should behave the same on any remote.
* "Recent" category: lists channels with a last-played date, newest first. The date is written by the server
  when playback stops, so a channel you are watching right now appears after you leave it.
* Category switching, rail focus, banner, panel opening (see measurements above).

Still not verified (please do not read as tested):

* Guide filter "Movies" and the loaded-guide visuals after the rewrite.
* Pixel parity of the rewritten guide cell (possible 1-2 px shifts), right-to-left layouts, accessibility
  (only the programme name is exposed).
* D-pad focus right after the progressive guide reveal.
* GUIDE/MENU key behaviour while the panel is open.
* Other devices (Google TV, other Android TV boxes) and other IPTV setups.
* Google Play / Amazon Appstore policy compliance is the intent (UX improvements and fixes only) but has not
  been checked by a store review.

## 9. AI assistance, checks and analyses

This work was done with substantial help from an AI coding assistant (Claude by Anthropic) under the
maintainer's direction:

* five parallel analysis passes (guide UI, remote/zapping, channels and ordering, home and settings,
  build/test/upstream workflow) produced the documents in `docs/dev/analysis/`;
* the assistant wrote and refactored most code and tests, built the app, installed it on the Fire TV,
  drove the remote over adb, captured screenshots and read timing logs;
* every behaviour claim above marked as measured comes from a run on the real device; items in section 8
  are explicitly untested;
* a human maintainer reviews all changes before anything is published, and decides what is proposed upstream.
  Upstream's own contribution rules on AI-assisted code (the pull request template asks for a
  "code assistance" disclosure) apply and should be followed for any PR.

## 10. Licence and distribution

The app is GPL-2.0. Any distributed APK needs matching source, and a fork must not use the official
application id or signing key; the local build uses a debug id so it installs next to the official app.

## 11. Upstream and maintenance plan

* Keep this fork up to date with upstream `master` and rebuild regularly.
* Offer the changes upstream as small, separate pull requests, starting with the least risky bug fixes
  (guide channel loading, channel order), then zapping keys, then the channel panel and performance work.
  If the maintainers prefer a different shape or decline, the fork continues on its own.
* A separately signed build with its own application id can be published from the fork, as the GPL allows.
  Name and branding must not be confusable with the official app (see Jellyfin's trademark guidelines), so
  the fork should use a distinct name.
