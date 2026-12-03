# Forbidden Video

A Nuvio-style media app for Android TV, written in Kotlin with Jetpack Compose for TV and Media3 (ExoPlayer).

## Features

- **Your own addons.** Install any Stremio-compatible addon by pasting its `manifest.json` URL (`stremio://` links work too). Nuvio uses the same addon format. You can enable, disable, reorder and remove addons. Cinemeta, the free metadata addon, is installed on first launch so Home and Search work straight away.
- **IMDb ratings.** IMDb scores appear on posters and on each title's page. Age certificates such as PG-13 and TV-Y7 also come from IMDb through the OMDb API (the free key goes in Settings → Integrations).
- **Settings like Nuvio's.** Settings has two panes and these sections:
  - Profiles
  - Appearance: accent colour, rating badges, poster size
  - Home: Continue Watching and which catalogs show
  - Playback: internal or external player, autoplay next episode, resume, skip length, audio and subtitle language, subtitle size
  - Streams: sort by quality, hide unplayable streams
  - Integrations
  - Watch Party
  - Parental controls
  - About
- **Kids profiles by age:**

  | Child's age | Allowed |
  |---|---|
  | Under 7 | G, TV-Y, TV-G |
  | 7–12 | adds PG, TV-Y7, TV-PG |
  | 13–16 | adds PG-13, TV-14 |

  Filtering applies to Home rows, Search, title pages and watch parties. Titles with no known rating are hidden by default; you can allow them for each profile. A parental PIN protects adult profiles, Addons and Settings.
- **Watch Party.** The host chooses a stream and presses **Watch Party**, which creates a 6-character code. Friends press **Join with code** on their TVs. Play, pause and seeking stay in sync for everyone, and the host sends a heartbeat every 5 seconds to correct drift. If the host leaves, the next person in the room becomes host.
- **Debrid only, no peer-to-peer.** Torrent results from your addons only play through a debrid service: Real-Debrid, AllDebrid, Premiumize or TorBox. The service fetches the torrent on its own servers and the app streams a normal HTTPS link from it, so the TV never connects to other people. Without a debrid service set up, torrent results are hidden. Settings → Debrid has three options:
  - which service to use
  - your API key
  - "Cached results only", which is on by default. It plays only results the service already has, so they start instantly. If you turn it off, the app waits while the service downloads the result first.

  In a watch party, each guest's TV fetches the stream through the guest's own debrid account, so nobody's account is shared.
- **Trailers.** A ▶ Trailer button on movie and series pages plays the trailer full screen. If you leave the page alone for a few seconds (8 by default), the trailer starts playing in the background and the page fades out. Any button press brings the page back. The delay, sound and an off switch are in Settings → Playback → Trailers. Trailers come from the metadata addon (Cinemeta has them) and play through YouTube's own player.
- **Subtitles from addons.** Subtitle addons such as OpenSubtitles add their subtitles to the player's subtitle button, with your preferred language listed first.
- **Skip intro, skip recap, next episode.** Buttons appear during intros and recaps, and a "Next Episode" button appears when the end credits start. You can also choose to skip intros and recaps automatically. Skipping in a watch party skips for everyone. Intro data provided by IntroDB (introdb.app).
- **My List.** Each profile has a "+ My List" button on title pages and a My List row on Home. Kids profiles only see titles allowed for their age.
- **Trakt.** Each profile can connect its own Trakt account in Settings → Trakt by typing a code at trakt.tv/activate. The app sends what you watch to Trakt (past 80% counts as watched) and keeps My List in sync with your Trakt watchlist.
- **Grimy green look.** Near-black swamp backgrounds, moss panels, a slime-green accent, film grain and a vignette. You can switch to other accents in Settings → Appearance, such as Toxic neon (the logo's green), Moss, Sludge, Radioactive or Rust.
- Each profile has its own Continue Watching list with progress bars and resumes where you stopped.

## Build the APK

1. Install **Android Studio** (Ladybug or newer).
2. Choose **File → Open** and select this folder. Android Studio downloads Gradle 8.14.3 and the dependencies.
3. Choose **Build → Build App Bundle(s) / APK(s) → Build APK(s)**. The APK is saved to `app/build/outputs/apk/debug/app-debug.apk`.
   - For a release build, run `Build → Generate Signed App Bundle / APK` and use your own key.
4. To install on the TV, turn on **Developer options → USB/Network debugging** and run `adb connect <tv-ip>`, then `adb install app-debug.apk`. You can also sideload the APK with an app such as *Downloader* or *Send Files to TV*.

## Set up Trakt (once, before building)

1. Go to https://trakt.tv/oauth/applications and create a new application.
2. Use any name, and set the Redirect URI to `urn:ietf:wg:oauth:2.0:oob`.
3. Copy its **Client ID** and **Client Secret** into `gradle.properties`:
   ```
   traktClientId=your-client-id
   traktClientSecret=your-client-secret
   ```
4. Rebuild the APK. If you skip this, the rest of the app still works and Settings → Trakt explains what's missing.

## Run the Watch Party server

Every TV in a party must connect to the same server.

```bash
cd server
npm install
PORT=8080 node server.js
```

- **Same home network:** run the server on any PC, then set Settings → Watch Party → Server address to `ws://<pc-ip>:8080`.
- **Friends in other homes:** host the server online on any Node host, such as Render, Fly.io, Railway or a VPS. Put it behind HTTPS and use `wss://your-domain`. Cloudflare Tunnel also works.
- To check that the server is running, open `http://<server>:8080/health`.

The host's stream link is sent to everyone in the room, so guests don't need the same addons. Only start parties with people you trust with that link.

## Logo

The TV launcher banner (`res/drawable-*/banner.png`) and the app icons (`res/mipmap-*/ic_launcher.png`) were made from your logo. To swap them, replace those PNGs with files of the same names and sizes.

## Project layout

```
app/src/main/java/com/streamhub/tv/
  data/      addon protocol, IMDb/OMDb ratings, age-rating rules, profiles, settings
  party/     watch party WebSocket client
  debrid/    Real-Debrid, AllDebrid, Premiumize and TorBox link resolving
  ui/        theme, shared components, kids filter
  ui/screens Home, Details, Player, Search, Addons, Settings, Profiles, Watch Party
server/      Node.js watch party server
```

## Notes and limits

- The built-in player plays direct links (MP4, MKV, HLS, DASH), including the links debrid services return. The External player option only works for links that are already direct.
- Premiumize only plays results it already has cached.
- Some TV boxes can't play certain formats, such as HEVC 10-bit or DTS audio. If a stream won't play, try another one.
- Without an OMDb key, kids profiles only show titles whose rating is already cached, or unrated titles if you allowed them. Add a key before handing the remote to a child.
- This app doesn't host or provide any content. Only install addons for content you have the rights to watch.
