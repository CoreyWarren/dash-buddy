# Dash Buddy

A light, car-friendly music player for Android (built for GrapheneOS), for a phone mounted on the dash.

## What it does (version 0.1)

- **Add music:** tap + in Library, pick songs or a whole folder, and choose Copy (default), Move or Link. Copy and Move put the files in your music folder; Link reads them from where they are.
- **Library:** pick one music folder. Albums, Artists and Songs are read from the files' own tags.
- **Now playing:** large square artwork, big buttons, and a landscape layout for the dash mount.
- **Precision seek bar:** only the big circle grabs the needle. While dragging, move your finger up or down for slower speeds: 1/3 at 75 dp, 1/8 at 103 dp, 1/15 at 132 dp, 1/25 at 160 dp.
- **Double-tap skip:** double-tap the left or right half of the artwork to skip 10 seconds; keep tapping to skip more.
- **A–B loop:** Set loop puts A (red) at the needle, then Set B (blue). It loops until you exit, even with the screen off.
  - Tap A or B to adjust it with its own fine drag area, ±10 ms and ±100 ms nudges.
  - Hold Play or any loop button for loop options: count-in (2, 4 or 8 clicks), tempo, first play or every repeat, and vibration.
  - Save loops as Loop 0001, Loop 0002… with the date and time. They stay on the phone.
- **Artwork:** uses the picture inside the file, or one you add per album.
- Lock-screen, notification and Bluetooth controls; shuffle and repeat.

## Installing on your phone

1. Open the **Releases** page of this repository on your phone.
2. Tap the newest `DashBuddy-….apk` file to download it.
3. GrapheneOS asks to allow your browser to install apps. Allow it.
4. Tap **Install**. Later updates install the same way and keep your loops.

## How builds work

Every push to `main` runs the **Build APK** workflow on a standard GitHub runner (free for public repositories).
It downloads the Barlow fonts (SIL Open Font License), builds the app, signs it, and publishes a release.

The signing key is stored encrypted in `signing/release.jks.enc`. The workflow unlocks it with the
`SIGNING_PASSWORD` repository secret. Keep that password safe: updates must be signed with the same key.

## Backlog

- Inbox: new downloads to tag (album, playlist or loose tracks) and move into the library
- Tag editor for MP3, FLAC and WAV; playlists (saved as `.m3u8` in the music folder)
- Android Auto
- Speed control for the whole song; adjustable skip amount; renaming loops
- Playlist and song themes; more library tools
