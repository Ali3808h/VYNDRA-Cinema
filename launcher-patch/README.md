# Pojav launcher integration — not yet applied

Target source file:

`app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java`

The inspected Pojav launch path builds the Java argument list in `launchJavaVM(...)`, appends user-provided JVM arguments, then calls `VMLauncher.launchJVM(...)`. Add the helper from `JREUtils-ADD.java.txt` inside `JREUtils`, and call it immediately after:

```java
userArgs.addAll(JVMArgs);
```

Use:

```java
addMojoFfmpegSystemProperties(activity, userArgs);
```

The exact method argument/list names can differ in Ali's fork. Apply it where the final `String[]` passed to `VMLauncher.launchJVM(...)` is assembled. The helper resolves:

- `context.getApplicationInfo().nativeLibraryDir/libffmpeg.so`
- `context.getApplicationInfo().nativeLibraryDir/libffprobe.so`

and adds each JVM property only if its file exists. It first removes stale duplicate values so the installed APK's native-library directory is the source of truth.

The current Pojav source also sets the Java process launch mechanism to `FORK` because `POSIX_SPAWN` expects `jspawnhelper`, which does not work in that Android environment. Preserve that setting; the mod's `ProcessBuilder` acceptance test depends on it.

**Status:** the code snippet is prepared but has not been applied to the GitHub repository, compiled into a new APK, or tested on the POCO F7.
