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
