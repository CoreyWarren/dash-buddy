# Dash Buddy backlog

Ideas we've agreed are worth building, roughly in order.

## Next up
0. **YouTube Music import** first version shipped in 0.1.8; next: square-cropped covers, cover previews in the list.
1. **Get music: new files** – the Inbox idea now lives in Get music: show new songs in Download, tag them and move them into the library in one step.
2. **Write credits into the files** – save title, artist, album and artwork into MP3, FLAC and WAV tags so other players see them (credits are app-only for now).
3. **Queue** – like YouTube Music's, but cleaner: "Play next" stacks in order (each new Play next goes after the earlier ones, not in front of them), plus "Add to queue", drag to reorder, swipe to remove.
4. **Playlists** – create, edit and reorder; saved as `.m3u8` in the music folder; "make a playlist from these" on noticed names.
5. **YouTube Music import** – built in with youtubedl-android: share or paste a playlist link, preview songs with covers and real artist/album fields, download original audio with square covers and tags, skip songs you already have.

## Later
- **Faster, sturdier YouTube Music search** – talk to YouTube Music's own API (like ytmusicapi) instead of yt-dlp for search and browsing: sub-second results, an Artists filter with real artist pages (Albums, Singles, Top songs), Japanese names, proper album track lists. yt-dlp stays for downloads. The build would run a live test search so breakage is caught before release.
- Android Auto (MediaLibraryService) for the car screen
- Speed control for the whole song (same pitch)
- Adjustable double-tap skip amount (now 10 s)
- Adjustable seek-bar speed zones (now 75 / 103 / 132 / 160 dp)
- Rename saved loops
- Loops that survive renaming or moving a file (match by audio fingerprint)
- Fix credits straight from Now Playing
- Ask for notification permission up front (now asked when a download starts)
- Hints on long press (instead of on-screen tips)
- Playlist and song themes
- More library and file-management tools
- Smaller APK (trim the icon set)

## Done
- 0.1.2 Library, Now Playing, precision seek bar, double-tap skip, A–B loops with count-in, saved loops, signed releases
- 0.1.3 Add music: copy, move or link songs and folders
- 0.1.4 Back from Now Playing returns to the same album and scroll position
- 0.1.5 Songs first, sorting and play counts, credits editor with drag and drop, noticed names
- 0.1.6 Cover thumbnails in lists, artwork-corner setting, Settings screen
- 0.1.16 Go to album (Dash Buddy, YouTube Music app or browser, set in Settings), from songs and album pages
- 0.1.15 Faster Get music lookups
- 0.1.13 Sorting for Songs, Albums and Artists; Tidy up folded away; noticed-name actions show where the songs went; finished downloads folded away; Inbox tab removed; crash reports in Settings
- 0.1.12 Get music tab: YouTube Music search (albums, songs, playlists), album pages, a download queue (2 at a time) that keeps running while you browse, long-press a song to find its album
- 0.1.10 Import screen checks Network permission and links to it
- 0.1.9 QuickJS bundled for yt-dlp
- 0.1.8 YouTube / YouTube Music import (share or paste a link)
- 0.1.7 Now Playing fits down to Shuffle and Repeat; on-screen tips removed
