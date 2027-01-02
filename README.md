<p align="center"><img src="docs/icon.png" width="128" alt=""></p>
<h1 align="center">OneMusic</h1>
<p align="center"><b>Your music. The One UI way.</b><br>YouTube Music and your own songs, in one app. It feels like it came with your phone.</p>
<p align="center"><a href="../../releases/latest"><img src="docs/download.svg" height="60" alt="Download the beta"></a></p>
<p align="center">Free · Open source · No ads · No trackers · Android 8 and newer</p>

<br>

<p align="center"><img src="docs/film/colours.webp" width="100%" alt="Every song in its own colours. Three phones with the player, each in the colours of its cover"></p>
<p align="center">The player takes its colours from the cover, and they drift as it plays.</p>

<br>

<p align="center"><img src="docs/film/frost.webp" width="100%" alt="Real frost. Albums go by under the floating bars"></p>
<p align="center">The bars float over your music and frost what goes by behind them. The mini player does it in your song's colour.</p>

<br>

<p align="center"><img src="docs/film/lyrics.webp" width="100%" alt="Every word, right on time. Lyrics fill word by word"></p>
<p align="center">For a smooth word-by-word reveal, turn on lrc.red or NetEase Cloud Music in Settings > Player > Lyrics > Sources. You can also enable the bundled <a href="https://github.com/thatjoshguy67/OneUISansFlex">One UI Sans Flex</a> in Lyrics, translate lines or show their pronunciation in Latin letters.</p>

<br>

<p align="center"><img src="docs/film/now-bar.webp" width="100%" alt="Lyrics in your Now bar, and on your lock screen"></p>
<p align="center">Each line as it's sung, in One UI's Now bar or as a live notification. You choose.</p>

<br>

<p align="center"><img src="docs/film/unfold.webp" width="100%" alt="Made to unfold. A phone opens, and the queue stands beside the cover"></p>
<p align="center">Unfold, and the queue is there beside the cover, with a side menu and pages that use the whole screen.</p>

<br>

<p align="center"><img src="docs/film/widgets.webp" width="100%" alt="On your home screen. Widgets for the player, playlists and your listening, frosted"></p>
<p align="center">The player, your playlists and your listening. You set how much of the wallpaper shows through.</p>

<br>

<p align="center"><img src="docs/film/brief.webp" width="100%" alt="Your music, in brief. How long you listened, and your top songs"></p>
<p align="center">How long, which songs, how many days in a row. Your week, your month and your year, counted on your phone.</p>

<br>

## And all of this

| | |
|---|---|
| **Everything you play** | YouTube Music, with or without an account, and your own files: MP3, AAC, FLAC, Opus, WAV, DSD and more. One library, one queue, one search. |
| **Listen together** | The same song on everybody's phone, in time. Join with a link or a QR code. OneMusic has a server for it, and you can [run your own](server/README.md). |
| **Spotify** | Bring playlists and Liked Songs into OneMusic from Settings > Spotify. Browse the matches in the Spotify tab and play them through YouTube Music. |
| **Downloads** | Any song, album or playlist, and Smart downloads that keep your favourites and what you play most. |
| **Smart playlists** | Set the rules once, and they fill themselves. |
| **New releases** | An alert when an artist you follow puts something out. |
| **Everywhere** | Chromecast, Android Auto, a Quick Settings tile, a sleep timer. |
| **Player** | Reorder or hide controls in Settings > Player. The preview follows your changes. |
| **Sound** | Equaliser, crossfade, even volume, speed and key, and which codec your headphones really use. |
| **AutoMix** | Turn it on in Settings > Audio to vary the overlap with each song’s volume. Tracks from the same album play straight through. |
| **Share a line** | A line of the lyrics as a picture or a short video. |
| **Yours to keep** | Backup, playlist files in (M3U, M3U8, SMPL) and out (M3U8), ListenBrainz. |
| **Experimental** | Exact output to a USB DAC, at the file's own sample rate. It's new, so start at a low volume and tell us how it goes. |

<p align="center">
  <img src="docs/screens/player.png" width="23%" alt="The player">
  <img src="docs/screens/youtube-music.png" width="23%" alt="The YouTube Music tab">
  <img src="docs/screens/lyrics.png" width="23%" alt="Lyrics">
  <img src="docs/screens/library.png" width="23%" alt="Albums">
</p>

## Get it

1. **[Download the APK](../../releases/latest)** and open it on your phone.
2. Android asks once whether your browser may install apps: allow it.
3. That's it. New versions arrive inside the app.

**Your Galaxy refuses?** Auto Blocker is on. Turn it off in Settings > Security and privacy > Auto Blocker, install OneMusic, and turn it on
again.<br>
**Not in Android Auto?** It hides apps from outside the Play Store until you turn on "Unknown sources" in its developer settings.

It needs a 64-bit phone with Android 8 or newer. It's made for Galaxy phones with One UI; on others it works, without Samsung's own
blur. OneMusic is on this page only: if you find it anywhere else, somebody else put it there.

Something wrong, or an idea? [Tell us](../../issues/new/choose). What goes where is in [Privacy](PRIVACY.md), and it's a short read.

## Spotify

In **Settings > Spotify**, paste a public playlist link to preview up to 100 songs, or sign in to the Spotify website to scan your library.
**Import library** adds matches to local playlists. You can leave the scan running in the background and check progress in the notification.
The Spotify tab appears after the first songs are saved. You can hide it again in Manage tabs.
Running it again adds new matches and keeps your edits. Liked Songs goes into one local playlist shared across imports, even if you change Spotify accounts.
Sign out on Spotify's website to end the session. See [Privacy](PRIVACY.md) for what stays on your phone.

There is also an [experimental Spotify Connect receiver for personal ARM64 builds](tools/soloist/README.md).
It needs Spotify Premium and your own Soloist key. Standard builds include playlist import only.

<details>
<summary><b>Build it yourself</b></summary>

- **GitHub Packages.** The One UI libraries come from there, which needs a GitHub token with `read:packages`. Put it in
  `~/.gradle/gradle.properties`, never in the repository:

  ```properties
  gpr.user=<your GitHub user name>
  gpr.key=<a token with read:packages>
  ```

  `GPR_USER` / `GPR_KEY` (or `GITHUB_ACTOR` / `GITHUB_TOKEN`) in the environment work too.
- **JDK.** Gradle runs on JDK 24 and fetches it if it isn't there.
- **Build:** `./gradlew :app:assembleDebug`
- **Test:** `./gradlew :engine:testDebugUnitTest :app:testDebugUnitTest`
- **Listen together's server** is in [`server`](server/README.md), if you want to run your own.

How to help: [CONTRIBUTING](CONTRIBUTING.md).

</details>

## Thanks to

- [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh and contributors: parts of OneMusic are adapted from it
- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor), [Media3](https://github.com/androidx/media) and
  [FFmpeg](https://ffmpeg.org), which find and play the music
- The One UI libraries by [tribalfs](https://github.com/tribalfs) and the [OneUIProject](https://github.com/OneUIProject)
- Josh Skinner for [One UI Sans Flex](https://github.com/thatjoshguy67/OneUISansFlex), based on One UI Sans by Dalton Maag for Samsung, and [oneui-icons](https://github.com/thatjoshguy67/oneui-icons) for the Galaxy audio icons
- [LRCLIB](https://lrclib.net), lrc.red, KuGou and NetEase Cloud Music for the lyrics, and am-lyrics for how they move

All of it, with licences: [NOTICE](NOTICE), and in the app under Settings > About OneMusic.

## Licence

[GPL-3.0](LICENSE). OneMusic is not made, endorsed or supported by Samsung, Google or YouTube.

<br>

<p align="center">Made by <b><a href="https://github.com/fahadalijaved">Fahad Ali Javed</a></b></p>
