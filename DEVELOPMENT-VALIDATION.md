# Development validation — 2026-12-26

This report separates checks performed in this environment from the Android acceptance test. Examples shown in documentation are target output, not device results.

## Completed in this environment

1. Inspected the uploaded Pojav APK with ZIP metadata, binary Android manifest inspection, and `readelf` for the ARM64 FFmpeg frontends.
2. Confirmed both `libffmpeg.so` and `libffprobe.so` are AArch64 PIE executables, with the named FFmpeg shared-library dependencies present in the APK.
3. Confirmed the application manifest sets `android:extractNativeLibs=true`. This is static package evidence only; installed permissions and runtime execution remain unverified.
4. Compiled the standalone diagnostics package with Java 21 (`javac --release 21`).
5. Ran the diagnostics package against this container's Linux FFmpeg 7.1.5 from `PATH`:
   - `ffmpeg -version`: PASS
   - H.264 decoder lookup: PASS
   - AAC decoder lookup: PASS
   - FFprobe `-version`: PASS
   - FFprobe inspection of a temporary one-second MP4: PASS (codec `mpeg4`, 160×90, duration 1.0 s)
6. Ran a negative-path test with a nonexistent configured FFmpeg file and an empty PATH:
   - lookup correctly failed
   - the process launch error was printed (`No such file or directory`)
   - the diagnostic method returned a failure report rather than propagating the error
7. Syntax-compiled all project Java sources against minimal local API stubs. This checks Java syntax and internal references only; it is not a substitute for compiling against the actual NeoForge/Minecraft dependencies.
8. Saved the exact host-only diagnostic output and failure-path evidence in `test-results/host-linux-diagnostic.txt`.

## Not completed

- The full Gradle/NeoForge build was not run. This environment could not resolve external Gradle/NeoForge downloads, so no mod JAR is claimed.
- The main command/network classes have not been compiled against the actual NeoForge 21.1.268 and Minecraft 1.21.1 APIs in this environment.
- The launcher JVM-property patch has not been applied to Ali's Mojo-FFmpeg repository or built into a new APK.
- No Android or POCO F7 `ProcessBuilder` test has been run.
- No successful launch of the uploaded ARM64 `libffmpeg.so` is claimed.

## POCO F7 acceptance criterion

After applying the launcher patch and installing the rebuilt APK, launch Minecraft 1.21.1 with NeoForge and this diagnostic mod, then run `/vyvideo diag`.

The decisive result is that the client report selects `mojo.ffmpeg.path` from the installed `nativeLibraryDir`, `ffmpeg -version` exits with code `0`, and the H.264 decoder is listed. The report must also show the AAC result, and FFprobe sample inspection will run if a diagnostic sample is present. This on-device test — not the ELF inspection or Linux host test — determines whether Pojav can execute the bundled FFmpeg binary from Minecraft.
