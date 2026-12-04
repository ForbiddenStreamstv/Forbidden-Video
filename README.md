# Forbidden Video

Android TV media app, based on **[Nuvio TV](https://github.com/NuvioMedia/NuvioTV)** and released under the same license, the **GNU General Public License v3.0** (see `LICENSE`).

**Download the newest build:** https://github.com/ForbiddenStreamstv/Forbidden-Video/releases/latest/download/ForbiddenVideo.apk

## What's different from Nuvio TV
See `MODIFICATIONS.md` for the full list. In short:
- **Name and look.** The app is called Forbidden Video, with its own logo and icons, and a grimy green "Slime" theme as the default. It uses its own app ID (`com.forbiddenvideo.tv`), so it installs alongside Nuvio instead of replacing it.
- **Debrid only.** Peer-to-peer torrent streaming is permanently off. Torrent results play only through a debrid service (Real-Debrid, AllDebrid, Premiumize or TorBox), set up in Settings.
- **Kids profiles by age.** Hold a profile on the "Who's watching" screen and choose **Make kids profile** to set the child's age. Kids profiles only see titles rated for that age; titles without a known rating are hidden. If the main profile has a PIN, that PIN is needed to change the ages.
- **Profile PINs on the TV.** PINs are stored on the device, so they work without an account.
- **Avatars.** 23 original avatars ship with the app (anime, animation, movie, TV and gaming styles).
- **Updates** come from this repository's releases through Nuvio's built-in updater.

## Building
GitHub Actions builds and publishes every push to `main` (**Actions → Build APK → Run workflow** starts one by hand). Optional repository secrets:

| Secret | What it's for |
|---|---|
| `OMDB_API_KEY` | Age ratings for kids profiles. **Without it, kids profiles show nothing.** Free key: omdbapi.com/apikey.aspx |
| `TMDB_API_KEY` | Richer metadata, artwork and recommendations (themoviedb.org) |
| `TRAKT_CLIENT_ID`, `TRAKT_CLIENT_SECRET` | Trakt sign-in |
| `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD` | Permanent release signing key |

To build locally, follow Nuvio TV's instructions (Android Studio, NDK) and run `./gradlew :app:assembleFullRelease`.

## Credits
Forbidden Video is a modified version of Nuvio TV by NuvioMedia and its contributors. All original copyright notices are kept. Nuvio's name and logo are not used for this app.
