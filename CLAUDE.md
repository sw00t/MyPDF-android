# Notes for Claude

MyReader is a private viewer for PDF, Markdown and text files on Android 12 and newer
(Kotlin, Jetpack Compose, GPL-3.0-or-later). It was called MyPDF up to version 0.2.2.
Read README.md, PRIVACY.md, SECURITY.md and CONTRIBUTING.md before changing behavior:
what they promise must stay true, and they change together with the code.

## Product rules

- No data in or out: no network, analytics, identifiers, logging of document data, or
  storage of what someone read. CI fails if the APK asks for a permission.
- Never change or overwrite the file that was opened. "Save a copy" is the only way the
  app writes a file.
- No share button in the app.
- When a phone cannot do something, hide the button. When it cannot show something, say so.

## Working rules

- Do not assume. If something is uncertain, ask the maintainer.
- No em dashes anywhere: code, documents, commits, release notes or chat.
- Never ask for, read or handle the signing key or its passwords. They exist only as
  GitHub Actions secrets and in the maintainer's own backups.
- Do not open a pull request unless asked.
- No personal information in the repository.

## Commits

- Author and committer: `sw00t <15925931+sw00t@users.noreply.github.com>`. Set this for
  each commit, because cloud sessions default to another name.
- End the message with a `Co-Authored-By: Claude <noreply@anthropic.com>` line.
- No session links.

## Checks

```sh
./gradlew testDebugUnitTest lintRelease assembleRelease compileDebugAndroidTestKotlin
```

- Emulator tests need KVM, so cloud sessions usually run them through GitHub Actions. A
  push to `main` or a pull request runs them on Android 12 to 17
  (`.github/workflows/device-tests.yml`). To test a branch, start that workflow by hand.
- Dependencies are checked against `gradle/verification-metadata.xml`. README.md explains
  how to update it.

## PDF code

- `pdf/PdfEngine.kt` picks between two Android components. `PdfRendererPreV` is used on
  every updated phone, Android 17 included. The old `PdfRenderer` can only show pages.
- What works depends on the "S" extension version, not the Android version: 13 for search,
  links, selection and passwords, 18 for annotations and saving.
- Google's Android 12 to 14 emulators lack the newer component. Search and drawing are
  untested on those versions, so Android 12 to 16 stays in beta until tried on real phones.
- Android reports an annotation's edges slightly differently from how it was added.
  Describe it from what Android reports, or undo cannot find it again.
- A saved copy is rebuilt from the original file plus the remaining annotations. Saving the
  open document instead would leave undone work hidden inside the copy.

## Releasing

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Push to `main` and wait for Build and Device tests to pass.
3. The maintainer pushes the tag (`v` plus `versionName`). Never push tags yourself.
4. Check the published APK: checksum, permissions, and signing certificate SHA-256
   `32423033c906b4fcfb7e7d7fe3b26fbef3cafe399d2c26bac0d1399caac1e93d`. The certificate
   says `CN=MyPDF`, which is expected.
