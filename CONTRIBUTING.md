# Contributing

Problems and ideas are welcome as [issues](../../issues/new/choose). In the app, **Settings > Report a problem** fills in your phone and
the version, and makes a file with details you can read before you add it.

## Code

- `app` holds the screens (One UI's own views, no Compose), `engine` the music: playback, YouTube Music, the library, lyrics, downloads.
- Build it as the [README](README.md) says, under "Build it yourself".
- A change needs its test; a change people can see needs a picture of it, light and dark, folded and unfolded.
- Everything to tap needs a name for TalkBack (`contentDescription`, unless it has words): the screen tests fail without one.
- Text is in One UI's own font: a text style names `@string/one_ui_font`, text drawn in code asks `OneUiFont`. No font files: the phone has it.
- One change per pull request, with a subject that says what is different for whoever uses the app.
- Don't add code, icons, pictures or texts taken from Samsung's or other makers' apps. Code from open-source projects is fine if its licence
  fits GPL-3.0 and it is named in [NOTICE](NOTICE).

## From a pull request to a release

1. Make your branch from `testing` and open the pull request into `testing`. `main` is what is released, `testing` is what comes next.
2. Before you open it, run what GitHub runs:

   ```
   ./gradlew :engine:lintDebug :app:lintDebug
   ./gradlew :engine:testDebugUnitTest :app:testDebugUnitTest
   ./gradlew :app:testDebugUnitTest -Pscreens --tests '*screens*'
   ```

   The last one opens every screen and takes long; `--tests '*screens.PhoneScreensTest'` is a part of it. Its pictures are in
   `app/build/screens`.

3. GitHub runs lint and all tests on it, opens every screen and builds an APK to try. The pictures of the screens are at the end of the
   run's page ("screens 1" to "3"). A first pull request waits until the workflow is allowed to run.
4. It is read, tried on a phone and merged under your name. The next beta brings it to everybody.

By contributing you agree that your work is published under the GPL-3.0.
