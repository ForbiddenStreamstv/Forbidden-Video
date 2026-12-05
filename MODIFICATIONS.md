# Modifications to Nuvio TV

Forbidden Video is a modified version of [Nuvio TV](https://github.com/NuvioMedia/NuvioTV) (GPL-3.0), based on upstream commit `399ea11` (December 2026). Changes made by ForbiddenStreamstv, starting December 2026:

- Branding: app name, launcher icons, TV banners, logo/wordmark images, application ID `com.forbiddenvideo.tv`, client names sent to media servers, and links that pointed to nuvio.tv.
- Theme: the green theme ("Slime") is recoloured grimy green and is the default.
- Debrid-only playback: `TorrentSettings` always reports peer-to-peer as off; P2P settings are hidden; the P2P consent prompt now explains that a debrid service is required.
- Kids profiles: `UserProfile.kidsAge`; `KidsContentFilter`, `KidsFilteringCatalogRepository` and `KidsFilteringMetaRepository` hide titles above the child's age; `KidsAgeDialog` in the profile menu.
- Profile PINs: stored on the device (`LocalProfilePinStore`) instead of the Nuvio account server.
- Avatars: bundled original artwork (`assets/avatars`) replaces the server avatar catalog.
- In-app updater points at this repository's releases.
- Build: GitHub Actions workflow `build-apk.yml` replaces upstream workflows.
- Settings: always Essential mode; Appearance, Advanced, Debug and Integrations hidden (a single Debrid page remains); About shows only the logo, tagline, version, Check for updates and the GPL notice.
- Theme is fixed to the green palette (`resolveAppTheme`, `getColorPalette`).
- Updates: checked on every launch; a newer build is downloaded and the installer opened automatically.
- Profiles: kids age option in the create/edit profile forms; kids profiles look like regular profiles. Unrated titles pass the kids filter only for family/kids genres.
- Left dock: Movies and TV Shows entries open Discover preset to that type (type dropdown removed); the profile sits at the bottom of the dock.
- Accounts: username/password sign-in (`core/fvaccount/ForbiddenAccount`, Settings → Account) against the Forbidden Video website in `/site` (Cloudflare Worker + D1), which stores each account's addon list. Replaces the Nuvio account panel.
- Debrid is configured inside the stream addons on the account website, not in the app: the Debrid settings page is hidden and torrent-only results (which the app can't play) are hidden from stream lists.
- TMDB (age ratings, cast photos, title details) goes through the account website's `/tmdb/` route, which keeps the TMDB key as a Cloudflare secret and only answers signed-in accounts.
- Built-in streaming-service catalogs (Netflix, Disney+, Prime Video, HBO Max, Hulu, Paramount+, Apple TV+, Peacock) served by the website at `/catalogs/manifest.json` and added automatically.
- Streams this TV can't decode (e.g. 8K on a 4K box) are hidden; debrid-cloud file catalogs ("other" type) are hidden.
- Calendar goes back without limit; profiles can be moved left/right; remaining "Nuvio" text replaced (license credit kept).
- Watch parties run on the account website instead of Nuvio's servers: one Cloudflare Durable Object per party (`site/src/party.js`), joined by 6-letter code from any signed-in account or profile. The app's `PartyApi`/`PartyChannel` talk to `/api/party/*` and a WebSocket; invite links open `forbiddentv.com/party/CODE`.
