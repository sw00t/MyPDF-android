# Contributing

Thanks for helping. A few rules keep MyReader private and secure:

1. **No network code, ever.** Pull requests that add the `INTERNET` permission, network
   libraries, analytics, crash reporting or ads will not be accepted.
2. **No storage of user data.** No recent-file lists, databases or preference files that
   record what someone read. Session-only state is fine.
3. **Minimal dependencies.** Prefer platform APIs. New dependencies need a clear reason
   and must come from Google Maven or Maven Central.
4. **No logging of document data.** Do not log file names, URIs, text or passwords.

## Before opening a pull request

```sh
./gradlew testDebugUnitTest lintRelease assembleRelease
```

Add unit tests for pure logic. Code that touches the PDF component belongs in the
instrumented tests under `app/src/androidTest`.

The app has no telemetry, but Google's, JetBrains' and Gradle's build tools have their own
usage statistics. Check their settings on your computer if you want them off.

## Style

Kotlin official code style. New source files carry the GPL-3.0-or-later header used
in existing files.

By contributing you agree that your contribution is licensed under GPL-3.0-or-later.
