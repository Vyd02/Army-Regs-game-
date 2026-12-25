# Snailpace

An Android app that counts the reels and shorts you scroll, and helps you stop. A pixel snail crawls toward your daily limit as you scroll and hides in its shell once you pass it.

- **Counts** Instagram Reels, YouTube Shorts, TikTok, Facebook Reels and Snapchat Spotlight.
- **Floating counter** over the reels. Drag it anywhere.
- **Nudge** at your daily limit, then every 10 reels, with a Leave button.
- **Progress**: the last 7 full days against the 7 before, charts for 7 days, 30 days and 12 weeks, and a list of every day ever recorded. Days when counting was off are shown as not counted, never as zero.
- **Today**: count, watch time, thumb distance, and which app the reels came from.
- **Private**: no internet permission. Only daily counts and seconds are saved, on the phone.

## How it counts

`SnailService` is an accessibility service that receives only scroll events, only from the five apps. It recognises a reel pager by its view name (Instagram, YouTube) or by its shape: vertical, nearly full screen, with one page exactly filling it. `ReelCounter` turns page positions into counts, counting only reels further down than any you have seen: going up, coming back down over the same reels, and swipes that snap back add nothing. The first reel you land on is not counted, only the ones you swipe to.

If an app update breaks counting, look at `Tracked.pagerIds` in `Store.kt` and `isFullScreenPager` in `SnailService.kt`.

## Build

Needs JDK 17+ and the Android SDK (platform 35).

    ./gradlew :app:testDebugUnitTest :app:assembleRelease

The tests also render the screens to `app/build/screens`. `:fixture` is a stand-in reels app for trying the debug build on an emulator (`--es mode reels|blind|feed|stories`). `tools/sprites.py` redraws the snail.

Releases are signed with `app/sideload.keystore`, which is in the repo so updates install over each other. Use a private key before publishing to a store.

Fonts: Titan One and Outfit, both under the SIL Open Font License.
