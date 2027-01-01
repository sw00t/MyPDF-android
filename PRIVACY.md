# Privacy Policy

_Last updated: 31 December 2026_

MyReader collects no data. This policy explains exactly what the app does with the
documents you open.

## What the app accesses

- **Only the file you choose.** When you pick a PDF, Markdown or text file in the system file picker, or
  open or share one from another app, Android gives MyReader temporary permission to read
  that single file. MyReader cannot see any other file.
- **The file's display name**, so it can be shown in the toolbar.

## What the app does not do

- It does not connect to the internet. It does not have the Android permission
  required to do so.
- It does not load images or anything else that a Markdown file refers to.
- It does not offer to send selected text to other apps.
- It does not hand the text on screen, or the address of the open file, to your phone's
  assistant. It also keeps both document text and what you type from Android's content
  capture, autofill and on-screen translation services.
- It does not open links found in documents. It shows the address so you can decide
  for yourself.
- It does not copy documents to its own storage. Files are read in place, or, when
  the source only offers a stream, held in an anonymous in-memory buffer that is
  freed when the document is closed. Markdown and text files are held in the app's
  memory while they are open.
- It does not change the files you open, and it refuses to save a copy over the original. Highlights and drawings stay in memory until
  you choose "Save a copy", and then they are written only to the new file you name,
  in the place you pick in Android's save screen. That is the only time MyReader writes a
  file.
- It does not keep a history of opened files, reading positions or settings, and it does
  not put selected text, scroll position or zoom in the state Android saves for apps.
- It does not allow Android backup or device-to-device transfer of app data.
- It does not log document names or contents.
- It contains no analytics, crash reporting, advertising or tracking code.

## Data you type

- **Document passwords** are given to Android's PDF component to unlock the file. MyReader
  keeps the password in memory until the document is closed, because saving a copy needs
  it again. It is never written anywhere.
- **Search terms** are held in memory while the search bar is open.
- Neither is written to the saved state Android keeps when the app goes to the background.

MyReader asks your keyboard not to learn anything typed in the app (the "incognito" flag),
and the password field is marked as a password field. Your keyboard app is separate
software with its own privacy policy, and a keyboard can ignore these requests. For
sensitive documents, consider a keyboard you trust to honor them.

## Saved copies

A saved copy contains the original document plus the highlights and drawings that are
on screen when you save. Anything you undid, erased or removed is left out. MyReader does
not add your name, device, app name or the time to it.

A copy does keep everything else the original contains, including its author, dates,
document ID and any hidden data. MyReader does not clean metadata. Android may give each
copy a new random document ID. Drawings are stored in a way that could show the copy
was made with MyReader.

## What others can still see

- **The app or cloud service a file comes from** can tell that MyReader opened it, and when.
- **Accessibility services** you have turned on, such as TalkBack, can read the screen,
  as in any app.
- **Assistants and screen search** may take a picture of the screen when you start them.
  Turn on "Block screenshots" to prevent that.
- **Android itself** keeps its own technical files for every app, such as graphics caches.
  They hold no document text. Android's PDF component also notes technical facts about each
  PDF any app opens, such as its size, page count and loading time, in the phone's own
  diagnostics. Names and contents are not included. MyReader cannot turn this off.

## Clipboard

Anything you copy in MyReader goes on the system clipboard, marked as sensitive so that
Android 13 and newer hide its preview. Android 12 ignores the mark. Apps that can read the clipboard (such as your keyboard) may
still see it.

## Recent apps

MyReader asks Android not to save its task in the on-disk recent apps list, and to
remove it from Recents when you leave the app with Back. Android itself may still keep
short-lived records of which app handled a file, outside MyReader's control.

## Screenshots

On Android 13 and newer, page content is always hidden from the recent apps overview. You
can also turn on "Block screenshots" from the menu for the current session.

Android 12 has no separate setting for the recent apps overview. There, "Block
screenshots" starts switched on and does both jobs. If you turn it off, page content can
appear in the recent apps overview until you close MyReader.

## Changes

Any change to this policy will be published in this file in the project's source
repository, with its history visible in version control.

## Contact

Open an issue at https://github.com/sw00t/MyReader-android/issues.
