# Personal Spotify Connect build

This optional ARM64 build gives OneMusic its own Spotify Connect receiver. Spotify controls the queue. When you play through OneMusic, the full player and mini player follow Spotify Connect. Audio output shows the active source. The local queue stays intact when you switch.

OneMusic uses the [Soloist WebSocket API](https://developer.spotify.com/personal/documentation/soloist/reference/websocket-api) for transport, shuffle, repeat and the next ten tracks. Edit the queue in Spotify. OneMusic matches the current recording on YouTube Music by title, artist, version and duration. Saving a favourite or adding to a playlist uses that match. If the match fails, lyric providers can still search by metadata.

1. Run `python3 tools/soloist/prepare.py` from the repository root. The script downloads the 12 pinned Square runtime libraries into the ignored Gradle directory and verifies each SHA-256 digest. The build verifies them again.
2. Run `./gradlew -Psoloist=true :app:assembleSoloist`. The APK uses the same signing configuration as the fast build. Without the flag there is no receiver or native runtime.
3. Open Settings → Spotify → Spotify Connect. Download Soloist directly from Spotify and let the app check it on this device. No Spotify executable is distributed in this repo or APK.
4. Generate your own [personal Soloist key](https://developer.spotify.com/dashboard/soloist) with Spotify Premium. Enter it in OneMusic, press Start, then select OneMusic in Spotify’s Devices list on the same Wi-Fi. The key is sent to Soloist through standard input. Its data is private to the app and excluded from Android backups.
5. Stop the receiver from the page or notification. To clear the key, pairing and cached data, stop it and choose Forget key and pairing before switching to a build without Soloist.

## Validation and updates

Run `./gradlew -Psoloist=true :app:testDebugUnitTest --tests '*SoloistTest'`. The tests use synthetic player events. For hardware verification check setup, pairing, playback, changing Connect device, audio focus, unplugging headphones, stop and re-pairing on an ARM64 device. Android compatibility is experimental.

[Spotify's official build](https://developer.spotify.com/personal/documentation/soloist) expires after 90 days. For a release change, check the official Linux ARM64 archive, its contents and version, and update both SHA-256 pins in SoloistSetup and the archive test. Existing users need to be able to replace the outdated executable without losing pairing data. Never commit the archive, executable or a key.

## Credits

[Square, Lelonio and contributors](https://github.com/Lelonio/Square/tree/d4a624329d7c83d0f444a03d1c2f678595d9e5d8/soloist) provides the Android compatibility runtime, PulseAudio protocol and the basis of SoloistRuntime.kt, under GPL-3.0. The linked source includes its build instructions and notices. The pinned runtime includes Debian glibc 2.41-12+deb13u5 (LGPL-2.1-or-later, [source](https://snapshot.debian.org/package/glibc/2.41-12%2Bdeb13u5/)) and libgcc_s and libatomic (GPL-3.0 with GCC Runtime Library Exception). Spotify Soloist is separate software subject to [Spotify’s setup and use conditions](https://developer.spotify.com/personal/documentation/soloist/tutorials/getting-started).
