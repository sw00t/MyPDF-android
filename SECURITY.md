# Security Policy

## Supported versions

Only the latest release receives security fixes.

## Reporting a vulnerability

Please report vulnerabilities privately through GitHub's
"Report a vulnerability" button on the repository's Security tab
(https://github.com/sw00t/MyReader-android/security/advisories/new).
Do not open a public issue for security problems.

Include the Android version, the app version, steps to reproduce, and if possible
a sample file. Do not attach documents that contain personal information.

## Threat model

MyReader treats every PDF, Markdown and text file as untrusted input.

- **PDF parsing** is done by Android's own PDF component (based on PDFium). The
  parser ships with the operating system rather than inside the app, so fixes arrive
  through Google Play system updates and Android updates instead of depending on an app
  release. A phone that no longer gets updates may have known flaws in its parser, most of
  all Android 12 to 14 phones where MyReader can only view PDFs. If a hostile
  document did compromise the app process, that process has no network and no
  storage permissions.
- **Markdown parsing** is done by the bundled commonmark-java library, a memory-safe
  Java parser. It ships inside the app, so a fix for it needs a new MyReader release.
  The result is drawn as native text: raw HTML is shown as text, and images and other
  remote content are never loaded.
- **No network**: without the `INTERNET` permission, the app process cannot open network
  connections. A compromised process could still try to hand data to another app.
- **No storage access**: the app has no storage permissions. It can read only files you
  chose, until you leave the app, and write only to a copy you asked for.
- **Intents**: only `content://` URIs are accepted. `file://` URIs are refused, and
  malformed extras sent by other apps are rejected instead of crashing the app.
- **Links** inside documents are never followed automatically.
- **Resource limits**: page bitmaps are capped at 16 megapixels in both dimensions,
  page layout sizes are clamped to what Android can measure (so hostile page shapes
  cannot crash layout), streamed sources are capped at 256 MB, and a page that still
  fails to render or runs out of memory is left blank instead of crashing the app.
- **Text limits**: Markdown and text files are capped at 4 MB. Markdown over about one
  million characters, or with tables adding up to more than 50,000 cells, is shown as
  plain text. Nesting is capped at 100 levels, tables with more than 100 columns are
  shown as text, and long paragraphs, headings and table cells are laid out in pieces.
- **Parser errors**: any exception from the renderer while opening a file is reported
  as an invalid PDF, and the file descriptor is always closed. If the Markdown parser
  fails or runs out of memory, the file is shown as plain text.
- **Saved copies** are built from the original file plus the annotations that are left, so
  undone or erased work is not hidden inside them.
- **System services**: the text on screen is kept from the phone's assistant and from
  Android's content capture, autofill and translation services. An assistant may still
  take a picture of the screen unless "Block screenshots" is on. Accessibility services can read it, because
  screen readers need to.

## Supply chain

- Plugins and dependencies are resolved only from Google's Maven repository and Maven
  Central. Runtime dependencies are AndroidX, Jetpack Compose, Kotlin and kotlinx
  libraries, the commonmark-java Markdown parser, plus a few small support artifacts they require (listed in the README).
- Every dependency and plugin artifact is checked against a SHA-256 in
  `gradle/verification-metadata.xml`. A substituted artifact fails the build.
- The Gradle wrapper distribution is pinned by SHA-256, and CI validates the wrapper
  JAR against Gradle's published checksums.
- CI fails if any built APK requests a permission other than the app's own internal one,
  and fails if that check itself cannot run.
- CI actions are pinned to full commit SHAs and run with read-only permissions, except the
  separate job that publishes a release.
