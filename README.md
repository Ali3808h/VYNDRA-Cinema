# VYNDRA Cinema Player — Diagnostic Foundation

**Minecraft:** 1.21.1  
**Loader:** NeoForge 21.1.x  
**Java:** 21  
**Mod ID:** `vyndra_player`  
**Current scope:** diagnostics only. No playback, texture, HUD, world screen, or JNI bridge.

The only command in this milestone is:

```text
/vyvideo diag
```

The command is registered on the logical server. It sends a small S2C diagnostic request to the relevant client(s), and **the client JVM itself** runs `ProcessBuilder`. This matters: FFmpeg belongs to each player's device, not to a remote dedicated server.

- Player command: tests that player's client.
- Command block or function without a player executor: requests a diagnostic from every currently connected player client.
- Function executed `as` a player: tests that player's client.
- The command requires permission level 2.

Each receiving client prints its own report in chat and writes all report lines to its own Minecraft `logs/latest.log`. The server only dispatches the request; it does not try to run the server's FFmpeg binary.

## What is checked

1. `ffmpeg -version`
2. `ffmpeg -decoders` and whether `h264` and `aac` are listed
3. `ffprobe` against a sample file if a sample exists

A missing FFmpeg binary produces `[FAIL]` and a full launch reason; it does not crash the game.

## FFmpeg lookup order

The first candidate whose `-version` command exits successfully is selected:

1. Java system property `mojo.ffmpeg.path`
2. Java system property `vyndra.ffmpeg`
3. Environment variable `VYNDRA_FFMPEG`
4. `ffmpeg` resolved from `PATH`

For FFprobe, the lookup order is `mojo.ffprobe.path`, `vyndra.ffprobe`, `VYNDRA_FFPROBE`, a sibling `libffprobe.so` / `ffprobe` / `ffprobe.exe` beside the selected FFmpeg executable, then `ffprobe` from `PATH`.

Configured values are file paths. PATH fallback values are executable names. The implementation uses `ProcessBuilder` with a Java argument list; it never constructs or invokes a shell command.

## Child process safety

- `stdout` and `stderr` are drained concurrently on separate daemon threads.
- Each process has a 10-second timeout. On timeout, `destroyForcibly()` is requested.
- On non-Windows systems, the child's `LD_LIBRARY_PATH` is the selected executable's parent directory followed by the inherited `LD_LIBRARY_PATH`. Existing entries are retained and duplicate entries are removed.
- Failed starts and non-zero exits report the launch error, timeout state, exit code, stdout, and stderr.
- Exceptions are converted into diagnostic failures, not propagated into the game loop.

## Optional FFprobe sample

Place a test video here:

```text
<game directory>/vyndra_video/diag-sample.mp4
```

Or pass `-Dvyndra.diag.sample=/absolute/path/to/file.mp4`. Without a sample, FFprobe sample inspection is reported as `[SKIP]`, not `[OK]`.

## Required Mojo Pojav launcher integration

The inspected Mojo-FFmpeg launcher source already sets `POJAV_FFMPEG_PATH` in `JREUtils.setupFfmpegEnv`, but that is an environment variable, not the Java system property required by this mod. The launcher also needs to pass these JVM arguments:

```text
-Dmojo.ffmpeg.path=<nativeLibraryDir>/libffmpeg.so
-Dmojo.ffprobe.path=<nativeLibraryDir>/libffprobe.so
```

Add the helper and one call described in `launcher-patch/JREUtils-ADD.java.txt` to:

```text
app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
```

The helper uses `context.getApplicationInfo().nativeLibraryDir`, adds each property only if the corresponding file exists, and is called after `userArgs.addAll(JVMArgs)` but before the Java argument list is passed to `VMLauncher.launchJVM(...)`. The patch has **not** been applied to the remote launcher repository and no new APK has been built.

The mod derives the child `LD_LIBRARY_PATH` from the parent directory of the selected executable and appends the inherited value without discarding existing entries. It does not need Android `Context` or JNI.

The inspected Pojav launch argument list includes `-Djdk.lang.Process.launchMechanism=FORK`, because the default `POSIX_SPAWN` path requires `jspawnhelper`, which is unavailable in that Android runtime. Keep this compatibility argument in the fork; it is relevant to the `ProcessBuilder` test. This is a launcher-side setting, not something the mod should try to change after the JVM has started.

## Build

This project uses ModDevGradle `2.0.151`, NeoForge `21.1.268` (Minecraft 1.21.1), and Java 21. The included `gradlew` bootstrap downloads Gradle 9.2.1 and verifies its published SHA-256 before running it.

```bash
./gradlew --no-daemon clean build
```

Expected output path:

```text
build/libs/vyndra_player-0.1.0-diagnostic.jar
```

GitHub Actions builds on push, pull request, or manual dispatch and uploads the JAR as an artifact.

## POCO F7 acceptance test

1. Apply the launcher change and build/install the updated Pojav APK. Keep the current APK as a backup.
2. Launch Minecraft 1.21.1 with NeoForge and this diagnostic mod.
3. Run `/vyvideo diag` in a singleplayer world.
4. Also invoke it from a command block and a datapack function.
5. Verify that the client report selects `mojo.ffmpeg.path`, that `ffmpeg -version` exits with code `0`, and that `h264` is listed.
6. Send the complete client chat report and `logs/latest.log` excerpt.

The APK's ELF format is static evidence only. The acceptance test on the POCO F7 is what establishes whether the installed Pojav process can execute `libffmpeg.so`.

## Explicitly excluded

No JNI, JavaCV, VLC, WATERMeDIA, video playback, audio output, GUI, fullscreen overlay, world screen, URL downloading, caching, frame textures, or playback datapack controls. Those begin only after the diagnostic command passes on the POCO F7.

## License

MIT for this mod source. No FFmpeg executable or FFmpeg library is bundled in the mod JAR.

## Stage A — VYNDRA Screen block (0.2.0-screen-a)

- Block `vyndra_player:screen` ("VYNDRA Screen"), 2/16 thick panel. Place it on a wall/floor/ceiling; the screen faces away from the surface you click.
- Neighbouring panels with the same facing merge into one big picture (any rectangle, L shape or shape with holes). Each panel draws only its own cell.
- For now the picture is a static test pattern (no video yet): top-left red, top-right green, bottom-left blue, bottom-right yellow, with a round circle in the middle (must look round).
- `/give @s vyndra_player:screen 20`
- `/vyvideo diag` still prints the FFmpeg diagnostics.

### 0.2.1 — screens are always rectangles
A connected set of panels is split into rectangles (biggest first), so a stray column or L-shaped extra no longer shrinks the main picture. Group data is cached and recomputed only when panels change (fixes lag with big screens).

## 0.3.0 — Stage B: video on the screens (picture only)

Commands (permission level 2, usable from functions/command blocks):

- `/vyvideo play <targets> <source>` — play once
- `/vyvideo playloop <targets> <source>` — loop
- `/vyvideo stop <targets>`
- `<source>` = a file name inside `<game dir>/vyndra_video/videos/`, an absolute path, an `http(s)://` link, or `pattern` (test pattern).

Output is 854x480 @ 24 fps by default (override with `-Dvyndra.video.width/height/fps`). FFmpeg runs as an external process (same locator as `/vyvideo diag`). `/vyvideo diag` now also reports whether FFmpeg supports http/https.
Idle screens are black. No audio yet (stage C).

### 0.3.1 — right-click menu
Right-click a screen with an empty hand (or a non-block item) to open the control menu: video link or file name, Play, Stop, Loop, Test pattern, and a paged list of the files found in `<game dir>/vyndra_video/videos/`. Holding a block (e.g. more screens) keeps placing blocks as before. The menu controls playback on YOUR client; datapack commands (`/vyvideo play ...`) are unchanged.

### 0.3.2 — power + fill
- A screen is ON only when at least one panel of its rectangle gets a redstone signal (lever, button, torch...). Unpowered = plain dark panel. Disable with `-Dvyndra.requirePower=false`. Energy (FE) support is planned for later.
- Picture now fills the whole block rectangle by default (size = number of blocks). The menu has a toggle to keep the video's aspect ratio instead.

### 0.3.5 — hardening
Server-sent sources are limited to http(s) links, `pattern`, or a plain file name in `vyndra_video/videos` (absolute paths only from the local menu). FFmpeg protocol whitelist is per source type. Cached FFmpeg lookup, race fix on quick stop/play, clamped resolution/fps settings, bounded screen-group cache, cleanup on world exit, crash-safe rendering of broken panels.

### 0.3.6 — images + quality
Still images (png/jpg/jpeg/webp/bmp) can be shown on the screen like videos and stay until Stop. The menu has a quality button (360p/480p/720p/1080p) applied on the next Play.

### 0.3.7 — Java downloads links
http(s) links are now downloaded by Java into `vyndra_video/cache/` (reused next time, cleaned after 7 days) and FFmpeg only reads the local copy. Works with https even if the launcher's FFmpeg has no network support.

### 0.4.0 — new menu
Tabs: Videos (`vyndra_video/videos/`), Images (`vyndra_video/images/`), Settings (quality, fill/aspect, smooth/pixelated, loop, brightness, test pattern). Names from the Images tab are used as `images/<name>`.

### 0.4.1 — streaming links
Links play while they download (Java feeds FFmpeg through a pipe and saves a cache copy). If the file cannot be streamed (mp4 with the index at the end) it is downloaded first, then played.

### 0.4.2 — content filter
`config/vyndra_cinema_filter.properties` (created on first use): blocked hosts / words, optional allowed-host list, `strictServer`, and a picture scan (skin-tone ratio) that stops playback. It is a heuristic safety net, not a guarantee.

### 0.4.3 — filter v2
Optional `vyndra_video/filter/blocked_domains.txt` (plain domains or hosts format, even hundreds of thousands; stored as sorted 64-bit hashes) and `vyndra_video/filter/blocked_words.txt`. Subdomains and parent domains are checked, redirects are checked at every hop, and the block list always wins over `allowedHosts`.

### 0.4.4 — limits (config/vyndra_cinema.properties)
`maxDownloadMB` (default 100, checked from Content-Length before downloading and while streaming), `maxLocalFileMB`, `maxHeight`, `cacheDays`, `cacheMaxMB`. Plain Java: works on desktop too (desktop needs `ffmpeg` on PATH or `-Dvyndra.ffmpeg=<path>`).

### 0.5.0 — sound, pause
Sound: a second FFmpeg decodes the audio track of the local/cached file to PCM and streams it into OpenAL (volume slider, uses Minecraft master x jukebox volume). With sound ON, links are downloaded first; with sound OFF they stream instantly. Pause/Resume freezes the last frame and resumes from the same second. Still no server-shared playback and no on-screen touch menu (next).

### 0.6.0 — touch menu, shared playback
- Right-click a powered screen of 3x2 or bigger: playback pauses and a menu is drawn on the screen (aim + right-click on a button; hover highlight + pointer dot). Small, tall or unpowered screens open the normal menu.
- Shared mode: menu > Settings > Mode. The server checks permission (`-Dvyndra.sharePermission=2` by default, 0 = everybody) and the content filter, then shows it to everybody; late joiners start at the right second. Links only. `/vyvideo share|shareloop <link>` and `/vyvideo unshare`. Players can opt out with `acceptShared=false`.

### 0.6.1 — remote, watchdog
- VYNDRA Remote (craft: redstone torch over 2 iron ingots): hold it, a red dot shows where you point (up to 64 blocks); right-click presses the on-screen buttons (and opens the menu). Works with the touch menu from far away.
- Watchdog: playback (sound included) stops when no powered screen is loaded within 160 blocks (power cut, screens broken, walked away), and pauses while the single-player pause screen is open.

### 0.6.2 — how to open the settings
Plain right-click no longer opens anything. Sneak + attack button on a screen opens its settings (touch menu, or the normal menu on small/unpowered screens) and does not break it; without sneaking the attack button breaks it as usual. While the on-screen menu is open, right-click or attack presses the button you aim at. The Remote opens/presses from far away.

### 0.7.0 — owners, remote model, keys, effects
- Every screen has an owner (set when placed) and a name. Only the owner (or players added with `/vytrust add <player>`, or operators) can open its menu, use the remote on it, or break it. Screens merge only when owner AND name match, so a neighbour's screen stays separate. Old screens without owner are claimed by the first player who uses them. Your own video shows only on screens you control; a server "Shared" video shows on all.
- One remote controls all of your screens: it acts on the screen it points at. Right-click opens the menu, Shift + attack switches the screen on/off (state saved with the screen; redstone is still required).
- With the remote in hand: Shift + 1..9 plays channels (assign them in the menu: pick a file, press 1-9). Other keys are in Options > Controls > VYNDRA Cinema (P play/pause, O stop, [ ] volume, M mute, K loop, , . channels, R power).
- Effects: switch-on/off sounds and an old-TV line collapse, glass + sparks when a panel is broken.
- Fixed: the Shared-mode packets (client to server) were never registered; shared playback now works.

### 0.7.1 — 3D sound
Sound now comes from the nearest powered screen you can hear: it gets quieter with distance (full within 5 blocks, silent at 40) and pans left/right/behind as you turn. 3D sound is mono (OpenAL only positions mono sources); the Settings button "Flat stereo" switches back to normal stereo (applies on the next Play).

### 0.8.0 — menu redesign and click fixes
- The attack button is now intercepted before it starts breaking: with the on-screen menu open, a normal tap (no Shift) presses the button under the pointer; Shift + attack opens the menu. A sneaking player can never break a screen (server side too).
- The remote's click is handled once (before, Close closed the menu and the same click re-opened it).
- Settings menu: flat design, fits any GUI size, scrolls with the mouse wheel or the arrow buttons; Videos/Images list adapts to the available height; the screen name/owner is in the title.
- Remote model is smaller and moved up in the hand.
- Merged six small safety fixes from an AI code review (connection/stream cleanup, volatile fields, null guards).

### 0.9.0 — smart TV
- Switching a screen on plays the VYNDRA boot logo, then shows a home screen with app tiles: YouTube, Videos, Images, Settings (click with the remote or aim + attack).
- The menu is now glass (the video stays visible behind it) and slides in. The Quality option was removed (it did not do anything real).
- YouTube links (experimental): resolved to a small mp4 with sound; web pages saved by mistake as videos are detected and re-downloaded.
- The crosshair is hidden while the remote is aimed at a screen (the red dot is the pointer).

### 1.0.0 — screen builder
- Build a whole screen with two corners: hold screens, Shift + right-click = first corner, aim at the opposite corner (green preview = ok, red = cannot: not enough screens, something in the way, or too big), right-click = build, attack = cancel. Survival pays one screen per new panel, creative is free. Limit: 32 x 32 and 600 panels.
- Settings > Size: type a new width and height, a 2D preview shows what stays (green), what is removed (red) and what is added (blue); Apply resizes (you choose which corner stays). "Remove whole screen" gives all the panels back.
- Small fixes from an AI review: volatile fields, connection cleanup, held attack key does not repeat, scroll fix.

### 1.0.1 — fixes
- Far-away screens: black speckles fixed (layers are lifted further from the panel with distance, so the depth buffer can tell them apart).
- Removed the white square pointer; the remote's red dot is the pointer (also over the home screen and menus), and the crosshair hides while the remote aims at a screen.
- Menu look setting (Glass / Semi / Solid); the default is see-through so the picture behind stays visible.
- Resize: choose which corner stays (default bottom-left); the preview follows it.
- YouTube: also tries separate picture + sound files (downloaded in pieces), uses only the clients that need no PO token (android_vr, web_embedded), and reports which client failed and why.

## 1.1.0 — C10: FFmpeg for PC
- Searches more places for FFmpeg (config `ffmpegPath`, `vyndra_video/ffmpeg/`, common Windows/macOS/Linux folders).
- `/vyffmpeg status` and `/vyffmpeg install` (Windows 64-bit: downloads FFmpeg once into `vyndra_video/ffmpeg`).
- Friendly chat message with a clickable install button when FFmpeg is missing.

## 1.2.0 — C11: live streaming and a YouTube-style player
- Links to video files now play live (no download, no size limit) when FFmpeg can open https; `streamDirect=false` in the config restores download-first.
- On-screen player like YouTube: settings/apps/close on top, title + channel (screen owner), play/pause, -10/+10 seconds, progress bar you can click to seek, time, volume/sound/loop/fit/stop. It hides when you stop pointing at the screen.
- Clearer message when YouTube blocks the connection with a bot check.

## 1.2.1 — C11b: YouTube request flow updated
- Asks YouTube like current phone/headset apps: anonymous visitor id first, clients ANDROID (reel endpoint) → VISIONOS → ANDROID_VR → WEB_EMBEDDED, `cpn` added to file links, the download uses the same app identity that asked for the link.

## 1.2.2 — C11c: stability
- A live link that this FFmpeg or server cannot play now falls back to downloading.
- YouTube: a cached picture is never replayed without its sound; one client answering strangely no longer stops the others.
- Downloads: half files are never kept; restarting quickly no longer deletes the new download.
- Loop and Sound buttons apply to the video already playing; resume keeps "show to everyone".
- Audio can no longer keep playing after Stop; building tools respect adventure/spectator mode and protected areas.

## 1.3.0 — C12: live YouTube, picture behind the controls, smooth seeking
- YouTube plays live (FFmpeg reads the links with the matching user agent); it downloads only if live playback fails or `streamDirect=false`.
- The video stays visible and moving behind the on-screen controls.
- Seeking no longer stops the old playback on the game thread and reuses the YouTube links.

## 1.3.1 — C13: YouTube search and player polish
- YouTube tile on the smart-TV home opens a search screen (type a name or paste a link).
- Clearer player controls, bigger progress bar, volume and state shown on the screen.
- Smart-TV home restyled.

## 1.3.2 — C14: YouTube live fix
- YouTube links try live playback first (the protocol pre-check that sent them straight to download is removed). Falls back to download if live fails.

## 1.4.0 — C15: YouTube results on the screen
- Search is typed in a small box; results (with thumbnails) appear ON the smart-TV screen with scrolling.
- Home button on the results page and on the player top bar to leave YouTube.

## 1.5.0 — C16: YouTube signature and speed decoding
- Reads the player id from the watch page and solves protected links and the n speed parameter with the decoder service api.pipepipe.dev (sends the player id and the puzzle values to it).
- Falls back to the old behaviour when decoding fails.
