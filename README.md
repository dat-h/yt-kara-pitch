# Kara Pitch

A karaoke player for Fire TV / Android TV. Singers queue YouTube videos from their phones
through a web page served by the TV; the TV plays them in order and can shift each song's key
by ±6 semitones without changing its speed.

## Using it
- Open the app on the TV. The idle screen shows a QR code and `http://<tv-ip>:8080`.
- On a phone on the same Wi-Fi, open that address, type your name in **Who's singing?**, then
  search (or paste a YouTube link) and tap **Add**. The key set above applies to what you add.
- Or search on the TV: **Search songs** on the idle screen, or the remote's **Menu (☰)** key
  at any time (the song keeps playing). Pick a result, pick who's singing (or **+ New name**)
  and the key, **Add**. Singer names stay offered until the app quits.
- Both searches have **genre tiles**: a tile narrows what's typed, or browses the genre when
  nothing is typed. Results load 15 at a time as you reach the bottom.
- **Blocked words** (the ⊘ button after Search, on the TV or a phone) hide videos whose title
  has any of them, as whole words ignoring case and accents, from every search. Kept on the TV.
- **Favorites**: phones get a ♡ on each result and on Now singing, and **My favorites** opens
  the list. They're kept on the TV under the singer's name (no accounts, case doesn't matter).
- **Reactions**: the phone's 🎉 Reactions button opens Clap, Ovation, Booo and Laugh. The TV
  plays the crowd sound over the song (the key never changes it) and floats a few emojis up the
  sides of the screen.
- **Skip** on the phone's Now singing card stops the song after a confirm.
- During a song and on the search screen, a ticker across the top shows the song playing now,
  the next three, and a QR code for the phone page.
- Songs start automatically after a 5-second "Up next" card (press OK to start now).

TV remote while a song plays:

| Button | Action |
|---|---|
| Up / Down | Key +1 / −1 semitone (−6…+6) |
| Left / Rewind | Back 10 s |
| Right / Fast-forward | Forward 10 s; **hold** to skip the song |
| OK / Play-Pause | Pause / resume |
| Back, twice | Stop this song |
| Menu (☰) | Open search (Back closes it; the remote navigates search while it's open) |

Each song starts at the key it was queued with (original if none). Leaving the app puts the
song that was playing back at the front of the queue. The queue lives in memory only;
favorites and blocked words are saved on the TV.

## Build and install
Needs JDK 17+ and the Android SDK (`ANDROID_HOME` or `local.properties`).

```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell am start -n dev.ytkara/.ui.MainActivity
```

## When YouTube playback breaks
Streams come from [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), which
needs updating whenever YouTube changes its site. If songs suddenly fail with "Couldn't load":

1. Find the latest tag on the NewPipeExtractor releases page.
2. Set `newpipeExtractor` in `gradle/libs.versions.toml` to it.
3. Rebuild and reinstall as above.

## HTTP API
All JSON, CORS open to any origin, so another frontend can drive the queue.

| Method | Path | Body | Result |
|---|---|---|---|
| GET | `/api/state?since=<v>&player=1` | | `{version, phase, upNext, nowPlaying, player, queue}`; `304` if `since` is current and `player` isn't asked for |
| GET | `/api/search?q=<text>&karaoke=1&genre=<name>&page=<next>` | | `{results:[{url,title,channel,thumb,durationSec}], next?}`: ≥15 songs where YouTube has them (≤15 min, no live, no blocked words). `karaoke=0` searches exactly; `genre` narrows `q`, or is the search when `q` is empty; pass `next` back as `page` for more (absent on the last batch, which may repeat songs) |
| GET | `/api/genres` | | `{genres:[{name,emoji,hue}]}`, the tiles `genre` takes |
| POST | `/api/queue` | `{url, singer?, key?, title?, channel?, thumb?, durationSec?}` | `201` + entry; `400` if not a YouTube link. With `title` (from a search result) the entry is `READY` at once |
| PATCH | `/api/queue/{id}` | `{singer?, key?}` | entry |
| POST | `/api/queue/{id}/move` | `{index}` | `204` |
| DELETE | `/api/queue/{id}` | | `204` |
| POST | `/api/skip` | `{id}` | `204` if that entry is playing and is skipped; `409` if it has ended |
| POST | `/api/react/{clap\|ovation\|boo\|laugh}` | | `204`; at most 3 of one sound overlap, more are dropped |
| GET | `/api/favorites?singer=` | | `{favorites:[…search results]}`, newest first |
| POST | `/api/favorites` | `{singer, url, title, channel?, thumb?, durationSec?}` | the singer's list; `400` without a name. ≤200 per singer |
| DELETE | `/api/favorites?singer=&url=` | | the singer's list |
| GET | `/api/blocklist` | | `{terms:[…]}`, sorted |
| POST | `/api/blocklist` | `{term}` | the list; `400` if empty or over 40 letters, `409` when 100 words are already blocked |
| DELETE | `/api/blocklist?term=` | | the list |

`phase` is `idle`, `upnext` (with `upNext.secondsLeft`) or `playing`. Entry `status` is
`RESOLVING`, `READY` or `ERROR`.

The routes and JSON match the Apple TV app's (`yt-kara-pitch-tvos`), so phones and other
frontends work with either TV. Reaction sounds are credited in
[`docs/reaction-sounds.md`](docs/reaction-sounds.md).
