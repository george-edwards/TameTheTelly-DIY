# Kogan "AI PONT" (`Kogan-DVB92KG`)

- **Brand / Name**: `Kogan` / `DVB92KG`; model `AI PONT`. OEM Homwee/Changhong (`com.homwee.*`, `com.changhong.*`).
- **Android**: 11, classic Android TV (not Google TV), build `RTMA.250416.071`, kernel 4.19.116.
- **Hardware**: MediaTek MT5867, 4x Cortex-A55, **32-bit userspace only** (`armeabi-v7a`), ~934 MB RAM,
  `ro.config.low_ram=true`, 512 MB zram. Slow: about 370 MB swapped out at idle from the factory.
- **UI display**: 1280x720 @ 213 dpi (the same 960x540 dp as 1080p @ 320; Home and the scenes lay out the same).
- **Freeform windows**: no. Timed apps run full screen; use `kids_scene` `end` (the default `auto` picks it on any
  low-RAM TV), so nothing is drawn over the app until the scene closes at bedtime.
- **Verified** (2026-12-21): Home install, overlay, Goodnight, launcher swap, reboot. Casting, HDMI, the remote and
  live TV still to be checked by the household.

## Curated bloat tiers

Factory state in parentheses (`default` → `pm default-state --user 0`; `enabled` → `pm enable --user 0`).

### Tier 1 — Vendor extras
- `tv.anoki.acr.controller` (`default`) — automatic content recognition (ad tracking); ~38 MB always running
- `com.cltv.fast` (`enabled`) — iWedia FAST (free ad-supported) channels
- `com.homwee.alexacontrol` (`default`) — Alexa control
- `com.homwee.store` (`default`) — vendor app store
- `com.homwee.help` (`default`) — manual
- `com.homwee.chinstallapk` (`default`) — vendor APK installer for TV Manager
- `com.homwee.aipont` (`default`) — "AI PONT" hub app and its home-screen channel

### Tier 2 — Google extras
- `com.google.android.youtube.tvmusic` (`default`), `com.google.android.play.games` (`default`),
  `com.google.android.videos` (`enabled`), `com.google.android.apps.tachyon` (`default`, Duo/Meet),
  `com.google.android.syncadapters.calendar` (`default`)

### Tier 3 — Stock launcher (only once Home is installed and tested)
- `com.google.android.tvrecommendations` (`default`) — recommendations feed for the launcher
- `com.google.android.tvlauncher` (`default`) — stock launcher (`com.google.android.tvlauncher/.MainActivity`).
  `set-home-activity` is ignored until it's disabled. `setupwraith` is installed but doesn't guard it here.

### Kept on purpose
- `com.homwee.synckey`: a priv-app bound to the TV remote service, CEC and push messages; treated as remote pairing.
- `com.homwee.factory` (factory menu), `com.homwee.upgrade` / `com.homwee.dmt.upgrade` (firmware updates),
  `com.homwee.dynamicbacklight`, `com.mediatek.*` (live TV, inputs, Bluetooth remote autopair),
  `com.homwee.multiscreenshare` / `com.homwee.mmp.screenshare` / `com.changhong.inface.net.wfd` (screen mirroring).

## Model quirks
- **Screenshots**: `screencap -p` prints `Init wrapper sys mutex…` before the PNG; strip everything before `\x89PNG`.
- **Overlays on a low-RAM TV**: `appops set … SYSTEM_ALERT_WINDOW allow` works over adb even though Settings hides
  "Display over other apps" on low-RAM devices; the scene overlay and Goodnight draw fine.
- **Power-on input**: from cold boot the TV starts in live TV (`com.mediatek.wwtv.tvcenter`), not Home; that's the
  vendor's middleware, not an Android setting. Home comes up on the Home button.
- **Extra launcher tile**: 7plus (`com.swm.live`) adds a second `LEANBACK_LAUNCHER` activity, "LiveTVSetupWizard".
- **Factory-disabled**: `com.google.android.marvin.talkback` (leave alone).
