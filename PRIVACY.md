# Privacy

OneMusic has no server of its own that collects anything, no ads, no analytics and no crash reporting service. What you play, your
playlists, your settings and your searches are kept on your phone. The services below get what they need to do their part.

| Service | When | What it gets |
|---|---|---|
| YouTube Music (Google) | Always, for its tab, search, songs and pictures | Your requests, as from any YouTube Music app; for Music for today, some of the songs you play most, to find ones like them. Signed in: with your account, and the songs you play go into your YouTube history (the account's page in Settings turns that off) |
| Spotify | When you open Spotify in its in-app browser or preview a public playlist | Normal website requests or the public playlist ID. Spotify handles sign-in in Android WebView. If you allow it, open.spotify.com can use a protected media identifier in that window. Matching sends titles and artists to YouTube Music for the chosen playlist or, with Import library, for every accessible playlist and Liked Songs. |
| Spotify Connect (optional Soloist build) | When you start the receiver | Spotify handles pairing and audio playback. OneMusic advertises the receiver on your local network and loads artwork from Spotify. While online, OneMusic searches YouTube Music by the current track’s title and artist to match lyrics and library actions. Favourite and playlist actions apply to the matched recording in OneMusic. |
| LRCLIB, plus lrc.red and KuGou if you turn them on | When lyrics are looked for (Settings > Player > Lyrics > Sources) | Song details, which can include the title, artist, album, length and recording code (ISRC) |
| NetEase Cloud Music | When you enable it under Lyrics > Sources and look up lyrics | The title and artist, then the matching NetEase song ID |
| Google Translate | Only while translation or pronunciation is on | The lines of the lyrics |
| ListenBrainz, Last.fm | Only after you sign in to them | The songs you play |
| GitHub | Once a day (Settings > Notifications and updates > Check automatically turns it off), and when a song's player changes | A plain request for the newest version or for the player's list. Nothing about you |
| A Listen together server: OneMusic's own (onemusic-listen.duckdns.org), or the one you set | Only while you are in a session | Your internet address, the name you chose, the queue and what is playing. OneMusic's own keeps a session in memory until it ends, and no record of who listens to what |

- Spotify's browser session stays in WebView storage on this device. Sign out through Spotify's account menu. The tab and Settings share playlist names and IDs stored on this device until cleared. This list, the last observed sign-in status, check and import times and import totals are excluded from backups. Saving matches keeps the local playlist and its Spotify source identifier in your library and backups. Import library automatically adds new matches on this device, including to one shared copy of Liked Songs across Spotify accounts. Individual playlist previews require confirmation. Neither flow modifies Spotify or your YouTube Music library.
- Your YouTube Music sign-in is kept encrypted on your phone. It is not in backups and not in problem reports.
- "Report a problem" makes a text file that you can read first and send yourself, or not. OneMusic sends nothing by itself.
- Android's own backup, if you have it on, may copy your playlists, settings, recent searches and listening history to your
  Google account. The sign-in and downloads are left out.

OneMusic is not made, endorsed or supported by Google, YouTube or Samsung.
