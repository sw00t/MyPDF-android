# MyReader

_Called MyPDF up to version 0.2.2. Android treats MyReader as a separate app, so install it
and then uninstall MyPDF. Neither stores anything, so there is nothing to move over. It is
signed with the same key, whose certificate still says `CN=MyPDF`._

A private, open source viewer for PDF, Markdown and plain text files on Android. No internet access, no tracking,
no history, no backups. Documents are read in place and never copied to app
storage.

Works on Android 12 (API 31) and newer. Support for Android 12 to 16 is in beta: it is
tested on emulators, not yet on real phones.

## Download

Get the latest APK from [Releases](../../releases/latest). Each release lists the
APK's SHA-256 checksum and the signing certificate fingerprint, so you can check the
file before installing it. Every release is signed with the same key, so updates
install over the previous version.

## What works on which phone

Android's PDF component is updated through Google Play system updates, so what MyReader can
do with PDFs depends on those updates as well as the Android version.

| Phone | PDF viewing | Search, links, copying text, passwords | Highlighting, drawing, saving a copy |
| --- | --- | --- | --- |
| Android 17 | Yes | Yes | Yes |
| Android 15 and 16 | Yes | Yes | With recent Google Play system updates |
| Android 12 to 14 | Yes | With Google Play system updates | With recent Google Play system updates |

Buttons for anything your phone cannot do are hidden, and About says what is missing.

**A PDF can look incomplete on phones without these updates.** With viewing only, highlights,
notes, drawings and filled-in form fields already in the file are not shown. With search
but no drawing, drawings, stamps and text boxes may not be shown. MyReader says so each time you
open a PDF on such a phone.

Markdown and text files work the same everywhere.

## Features

- Open PDF, Markdown (`.md`) and text (`.txt`) files from the system file picker, "Open with" in a file manager, or "Share" from another app
- Smooth continuous scrolling with pinch and double-tap zoom
- Full-text search with highlighted matches and next/previous navigation
- Password-protected PDFs (the password is never stored by the app)
- Internal links (table of contents, cross references) jump to the target page
- Text selection: press and hold a word, drag the handles, then copy it or highlight it
- Highlights in five colors; tap a highlight to change its color or remove it
- Freehand drawing with six colors and three line widths, plus an eraser
- Undo for every annotation change, and nothing undone or erased is left inside a saved copy
- Save a copy: annotations are written only to a new file at a place you choose. The
  original file is never changed.
- Markdown shown formatted: headings, nested and task lists, quotes, code, tables,
  strikethrough, and links that jump to a heading in the same file
- Markdown and text files are read-only, with search, copy and adjustable text size (pinch or menu)
- Night reading mode (inverted PDF pages, dark colors for text)
- Zoom in and out from TalkBack's actions menu
- Optional screenshot blocking, and page content is hidden from the recent apps screen
  (on Android 12 this needs screenshot blocking, which starts switched on there)
- Material You theming that follows your wallpaper and the system dark mode

## Privacy

MyReader has no way to connect to the internet and no tracking, analytics or identifiers of any kind.

| Guarantee | How it is enforced |
| --- | --- |
| No network access | The `INTERNET` permission is never requested, and the manifest actively strips it (and other network, storage, ads and notification permissions) if any library tries to add it. Android blocks all sockets for apps without it. CI fails if the built APK requests any permission. |
| No network side channels | External links inside PDFs are never opened. You see the address and can copy it if you choose (it is flagged as sensitive on the clipboard). The AndroidX emoji initializer, which asks Google Play Services for a downloadable font, is removed. |
| No file system access | No storage permissions. The app only receives a temporary, single-file read grant from the system picker or the sending app. No persistable grant is taken. |
| No files of its own | Documents are read in place. If the source can only be streamed, it is buffered in an anonymous in-memory file (`memfd`) that has no path and vanishes when closed. The AndroidX profile installer, which would write compilation profiles to app storage, is removed. The app writes no files of its own. The only file it ever writes is a copy you ask for with "Save a copy", at the location you pick in the system's save screen; the original is never modified, and saving over it is refused. |
| No history | No recent files, no last-read position, no settings file, no database. Selected text, scroll position and zoom are kept out of the state Android saves for apps. The app opts out of the system's on-disk recent tasks record (`persistableMode="persistNever"`) and leaves Recents when closed. Passwords and search terms are never put in saved instance state. |
| No backups | `allowBackup` is off and backup rules exclude everything, for both cloud backup and device-to-device transfer. |
| No logging | The app does not log, and release builds strip any `android.util.Log` call. |
| No trackers, ads or analytics | None. Runtime dependencies are AndroidX, Jetpack Compose, Kotlin and kotlinx libraries, the commonmark-java Markdown parser, plus a few small support artifacts (see the license table below). |
| Incognito typing | Every text field asks the keyboard not to learn what you type (`IME_FLAG_NO_PERSONALIZED_LEARNING`), and the password field is a real password field. |
| Selected text stays put | In Markdown and text files the selection menu offers only Copy and Select all. Android's usual extras that hand text to other apps (translate, web search) are filtered out, smart selection is off, and copied text is flagged as sensitive (Android 12 ignores the flag). |
| Screen text stays in the app | The text on screen is not given to the phone's assistant or to Android's content capture, autofill or translation services. (An assistant can still take a picture of the screen unless "Block screenshots" is on.) Accessibility services such as TalkBack still work. |
| Markdown cannot load anything | Markdown is drawn as native text, not in a web view. Images are shown as their description, raw HTML is shown as text, and no script or remote content can run or load. |
| No third-party PDF engine | Rendering, search and links use Android's own PDF component. No PDF parsing code is bundled. The only native code in the APK is a small AndroidX graphics helper (`androidx.graphics.path`) used by Compose. |

See [PRIVACY.md](PRIVACY.md) for the full privacy policy.

### Verify it yourself

After building, list what the APK asks for:

```sh
$ANDROID_HOME/build-tools/37.0.0/aapt2 dump permissions app/build/outputs/apk/release/app-release-unsigned.apk
```

The only entry is `io.github.sw00t.myreader.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, a
signature-level permission AndroidX defines so that only this app can reach its own
internal broadcast receivers. It grants no access to anything.

If you scan the APK yourself, you will find a few names that look like tracking but are
not: AndroidX compares `Build.FINGERPRINT` with the name of a test tool, labels open
dialogs with a random ID in memory, and contains profile and font code that MyReader has
switched off. CI checks that it stays off.

## Building

Requirements:

- JDK 17 or newer (21 recommended)
- Android SDK with platform `android-37.2` and build tools `37.0.0`

```sh
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # JVM unit tests
./gradlew lintRelease              # Android lint
./gradlew connectedDebugAndroidTest   # renderer tests, needs a device or emulator
```

The Gradle wrapper download is pinned by SHA-256 in `gradle/wrapper/gradle-wrapper.properties`, and every
dependency is checked against `gradle/verification-metadata.xml`. After changing a dependency, regenerate it:

```sh
./gradlew --write-verification-metadata sha256 help testDebugUnitTest lintRelease assembleDebug assembleRelease assembleDebugAndroidTest
```

Then review the diff. The `aapt2` entries for macOS and Windows were added by hand and must be updated
when AGP changes.

### Release signing

Pushing a tag such as `v0.1.0` runs `.github/workflows/release.yml`. It checks that the
tag matches `versionName`, runs the unit tests and lint, builds the release APK, checks
that it requests no permissions, signs it, and publishes a GitHub Release with the APK,
its SHA-256 checksum and the certificate fingerprint. The signing key is only ever on
the build runner for the signing step, and the job that publishes never sees it.

The workflow reads four repository secrets (Settings, Secrets and variables, Actions):

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | The keystore file, base64 encoded on one line |
| `RELEASE_KEYSTORE_PASSWORD` | The keystore password |
| `RELEASE_KEY_ALIAS` | The key alias |
| `RELEASE_KEY_PASSWORD` | The key password |

To create a key (on your own computer; keep the keystore and passwords backed up,
because losing them means future updates cannot install over existing installs):

```sh
keytool -genkeypair -keystore myreader-release.jks -alias myreader \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=MyReader"
base64 -w0 myreader-release.jks   # on macOS: base64 -i myreader-release.jks
```

Local release builds come out unsigned. To sign one yourself:

```sh
apksigner sign --ks my-release-key.jks --out myreader.apk app/build/outputs/apk/release/app-release-unsigned.apk
```

Never commit keystores. They are listed in `.gitignore`.

## Project layout

```
app/src/main/kotlin/io/github/sw00t/myreader/
  MainActivity.kt          Entry point, window security flags, file picker
  IncomingIntent.kt        Validates "Open with" and "Share" intents (content:// only)
  pdf/PdfSource.kt         Opens a URI read-only, memfd fallback for streams
  pdf/PdfDoc.kt            Thread-safe access to an open PDF
  pdf/PdfEngine.kt         Android's two PDF components, and what this phone supports
  pdf/Model.kt             Plain data types
  text/TextSource.kt       Reads and decodes text files in memory
  text/MarkdownParser.kt   Markdown to a flat list of blocks (unit tested)
  text/TextModel.kt        Text blocks, file type detection, search (unit tested)
  ui/TextDocumentView.kt   Markdown and text reader
  ui/ViewerViewModel.kt    In-memory document state, search, navigation
  ui/DocumentView.kt       Scrolling, zoom, rendering, highlights, link taps
  ui/ViewerScreen.kt       Toolbar, search bar, menus
  pdf/ChangeLog.kt         Which annotations a saved copy needs (unit tested)
  pdf/Annotations.kt       Annotation data types and hit testing (unit tested)
  ui/AnnotationEditor.kt   Selection, highlighting, drawing, undo
  ui/AnnotationBars.kt     Selection, highlight and drawing toolbars
  ui/Dialogs.kt            Password, go to page, external link, errors, about
  ui/IncognitoKeyboard.kt  Asks keyboards not to learn typed text
  ui/PrivacyShield.kt      Keeps screen text from the assistant and content capture
  ui/ZoomMath.kt           Pure zoom, layout and bitmap sizing math (unit tested)
  ui/SearchResults.kt      Pure search navigation state (unit tested)
```

## Roadmap

- Testing on real phones with Android 12 to 16
- Tiled rendering for sharp text at high zoom on very large pages
- TalkBack access to links inside pages
- Table of contents (document outline) panel
- Reproducible builds and an F-Droid listing
- Translations

## Known limitations

- Each page is rendered as one bitmap capped at 16 megapixels. At high zoom that cap is
  reached quickly (an A4 page at 5x on a 1440 px wide phone is upscaled about 2x), so
  text looks soft. Tiled rendering is on the roadmap.
- Pages with extreme shapes (for example a page 100 times taller than it is wide) are
  shown narrower than the screen so that layout stays within Android's limits.
- On wide screens the maximum zoom is lowered so the zoomed page is at most 8190 px wide.
- Links inside PDFs can be followed by tapping, but are not yet exposed to TalkBack.
- If Android ends the app in the background while a document opened from another app is
  still showing, that document is reopened from the system's copy of the original request
  when you return. If you had closed it or opened a different file, it is not reopened.
  The only thing saved for this is a yes/no flag, never the file's address.
- Streamed sources (not backed by a real file) are limited to 256 MB because they are
  buffered in RAM.
- Markdown and text files are limited to 4 MB, and very large Markdown files or tables are
  shown as plain text. Images, math, diagrams, footnotes and
  code coloring are not supported in Markdown.
- In Markdown and text files, only text near the screen is kept laid out, so a selection
  stretched over many screens may not copy everything. List bullets and numbers are not copied.
- MyReader is offered for every plain text file, because many file managers report `.md`
  files as plain text. It is also offered when an app shares a piece of text rather than
  a file, which it cannot open.
- Annotations live in memory until you save a copy. If you close the document, MyReader
  asks first, but if Android ends the app in the background, unsaved annotations are
  lost. They are never written anywhere automatically.
- A saved copy of a password-protected PDF keeps the same password.
- Drawings are saved as standard stamp annotations, and some other PDF apps may show
  them slightly differently.
- Automated tests run on emulators for Android 12 to 17. Google offers no emulator for
  Android 12 to 14 with an updated PDF component, so there only viewing is tested. Search
  and annotations are tested on newer versions, through the same code.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security issues: see [SECURITY.md](SECURITY.md).

## License

Copyright (C) 2026 MyReader contributors.

MyReader is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 3
of the License, or (at your option) any later version. See [LICENSE](LICENSE).

### Third-party components

| Component | License |
| --- | --- |
| AndroidX and Jetpack Compose | Apache License 2.0 |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization (pulled in by AndroidX) | Apache License 2.0 |
| Guava `listenablefuture`, JetBrains `annotations`, JSpecify (support artifacts pulled in by AndroidX) | Apache License 2.0 |
| commonmark-java (Markdown parser and its tables, strikethrough and task list extensions) | BSD 2-Clause (text in `app/src/main/assets/licenses`, shipped in the APK) |
| Material Icons (vector path data in `res/drawable`) | Apache License 2.0 |
| Material Design Icons by Pictogrammers (eraser glyph, `res/drawable/ic_eraser.xml`) | Apache License 2.0 |

Apache License 2.0 components are compatible with GPL-3.0.
