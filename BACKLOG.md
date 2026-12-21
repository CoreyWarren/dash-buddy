# Dash Buddy backlog

Ideas we've agreed are worth building, roughly in order.

## Next up
1. **Queue** – like YouTube Music's, but cleaner: "Play next" stacks in order (each new Play next goes after the earlier ones), plus "Add to queue", drag to reorder, swipe to remove.
2. **Playlists** – create, edit and reorder; saved as `.m3u8` in the music folder; "Make a playlist" from noticed names.
3. **Faster, sturdier YouTube Music search** – talk to YouTube Music's own API (like ytmusicapi) instead of yt-dlp for search and browsing: sub-second results, an Artists filter with real artist pages (Albums, Singles, Top songs), Japanese names like 椎名林檎, proper album track lists. yt-dlp stays for downloads. The build runs a live test search so breakage is caught before release.
4. **Write credits into the files** – save title, artist, album and artwork into MP3, FLAC, M4A and WAV tags so other players see them (credits are app-only for now).
5. **Get music: new files** – the old Inbox idea: show new songs in Download (or Seal's folder), tag them and move them into the library in one step.

## Watch
- Mini player sometimes not opening Now Playing while downloads run (0.1.14 made it sturdier; check Settings → Last crash report if it happens again).

## Later
- Android Auto (MediaLibraryService) for the car screen
- Speed control for the whole song (same pitch)
- Adjustable double-tap skip amount (now 10 s)
- Adjustable seek-bar speed zones (now 75 / 103 / 132 / 160 dp)
- Rename saved loops
- Loops that survive renaming or moving a file (match by audio fingerprint)
- Fix credits straight from Now Playing
- Square-cropped covers for YouTube downloads (they're cropped on screen already)
- Ask for notification permission up front (now asked when a download starts)
- Hints on long press (instead of on-screen tips)
- Playlist and song themes
- More library and file-management tools
- Smaller APK (trim the icon set)

## Done
- 0.1.16 Go to album (Dash Buddy, YouTube Music app or browser, set in Settings), from songs and album pages
- 0.1.15 Faster Get music lookups; songs open instantly; albums show at once
- 0.1.13–0.1.14 Sorting for Songs, Albums and Artists; Tidy up folded away; noticed-name actions with Show/Undo; finished downloads folded away; Inbox tab removed; crash reports in Settings
- 0.1.12 Get music tab: YouTube Music search, album pages, background download queue (2 at a time), long-press menu on songs
- 0.1.8–0.1.11 YouTube / YouTube Music import (share or paste a link), QuickJS for yt-dlp, Network permission check
- 0.1.7 Now Playing fits down to Shuffle and Repeat; on-screen tips removed
- 0.1.6 Cover thumbnails in lists, artwork-corner setting, Settings screen
- 0.1.5 Songs first, sorting and play counts, credits editor with drag and drop, noticed names
- 0.1.4 Back from Now Playing returns to the same album and scroll position
- 0.1.3 Add music: copy, move or link songs and folders
- 0.1.2 Library, Now Playing, precision seek bar, double-tap skip, A–B loops with count-in, saved loops, signed releases
