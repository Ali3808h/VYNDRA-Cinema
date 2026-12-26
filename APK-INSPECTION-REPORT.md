# Mojo Pojav APK — binary inspection report

Source inspected: `PojavLegacy-MojoFFmpeg-debug.apk` uploaded in this conversation.

## Confirmed from the APK bytes

- `lib/arm64-v8a/libffmpeg.so` exists (242,904 bytes).
- `lib/arm64-v8a/libffprobe.so` exists (130,040 bytes).
- Both are ELF64, AArch64, `ET_DYN` Position-Independent Executables with a non-zero entry point and `/system/bin/linker64` interpreter.
- Both have `FLAGS_1: NOW PIE`.
- Both dynamically require `libc++_shared.so` and FFmpeg libraries including `libavdevice.so`, `libavfilter.so`, `libavformat.so`, `libavcodec.so`, `libswresample.so`, `libswscale.so`, and `libavutil.so`.
- The named dependencies above are present under `lib/arm64-v8a/` in this APK.
- Neither file has an RPATH or RUNPATH entry in the inspected dynamic section.
- `libopenal.so` is also present for ARM64, but this diagnostic milestone does not use it.
- The binary Android manifest declares `android:extractNativeLibs=true` for the application. This indicates the package is configured for Package Manager extraction of native libraries rather than requiring direct execution from the compressed APK entry.

## What the static inspection supports — and what it does not prove

The ELF headers establish that `libffmpeg.so` and `libffprobe.so` are PIE executables despite their `.so` names. The APK manifest's `extractNativeLibs=true` setting supports using the installed application's `nativeLibraryDir` as their expected location. Android's native-library extraction path normally assigns executable permissions to extracted native code; the final installed mode and ability to execute still need confirmation on the target device.

The absence of RPATH/RUNPATH means the child process must be able to find the sibling FFmpeg shared libraries. The diagnostic mod therefore sets the child's `LD_LIBRARY_PATH` to the executable's parent directory followed by the inherited value, retaining prior entries.

## Not established by static APK inspection

- Whether Package Manager extracted the binaries into the installed `nativeLibraryDir` with usable execution permissions on the user's POCO F7.
- Whether the app's linker namespace, SELinux policy, and inherited environment allow the child process to resolve every dependency at runtime.
- Whether Java `ProcessBuilder` can actually spawn these binaries from the Pojav in-process JVM on this device.
- Whether the inherited `LD_LIBRARY_PATH` and the prepended native-library directory are honored exactly as expected by this Android/Pojav build.
- Whether the installed FFmpeg build actually contains H.264 and AAC decoders.

These points require running `/vyvideo diag` on the POCO F7 after the launcher JVM properties have been added. No phone execution result is claimed by this report.
