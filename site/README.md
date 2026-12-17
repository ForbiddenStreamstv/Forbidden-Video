# Forbidden Video account website

A tiny website where people create a Forbidden Video account (username + password) and manage
their addons. The TV app signs in with the same username and password (Settings → Account) and
loads the addon list. It runs free on Cloudflare (Workers + D1).

## One-time setup

1. Make a free Cloudflare account at https://dash.cloudflare.com/sign-up.
2. In Cloudflare, open **Workers & Pages** once so your free `workers.dev` subdomain is created.
3. Copy your **Account ID** (right side of the Workers & Pages overview page).
4. Create an API token: **My Profile → API Tokens → Create Token → "Edit Cloudflare Workers"**
   template, then also add the permission **Account → D1 → Edit**. Create it and copy it.
5. In GitHub: repo **Settings → Secrets and variables → Actions → New repository secret**:
   - `CLOUDFLARE_ACCOUNT_ID` = the account ID
   - `CLOUDFLARE_API_TOKEN` = the token
6. Run **Actions → Deploy account website → Run workflow**, then **Actions → Build APK → Run
   workflow** so the new app build knows the website address.

The site will be at `https://forbidden-video.<your-subdomain>.workers.dev`. To use a different
address, set a repo **variable** `ACCOUNT_SITE_URL` and rebuild the APK.

## What's stored

- Usernames and passwords (passwords hashed with PBKDF2-SHA256, 100,000 rounds, random salt).
- Sign-in sessions (only a SHA-256 of each token is stored).
- Each account's addon links, in order.

## API

| Method | Path | Body | Notes |
| --- | --- | --- | --- |
| POST | `/api/register` | `{username, password}` | returns `{token, username}` |
| POST | `/api/login` | `{username, password}` | returns `{token, username}`; locks for 15 min after 8 wrong tries |
| POST | `/api/logout` | – | Bearer token |
| GET | `/api/addons` | – | Bearer token; returns `{addons:[{url,name}]}` |
| PUT | `/api/addons` | `{addons:[{url,name}]}` | Bearer token; replaces the list |
| POST | `/api/password` | `{current, next}` | Bearer token; signs out other devices |

## Master site login

The website's pages sit behind one master username and password (`src/gate.js`). They are kept
only as Cloudflare secrets on the worker, never in this repo:

- `GATE` = `username:saltHex:pbkdf2Hex` (PBKDF2-SHA256, 100,000 rounds)
- `GATE_KEY` = random text that signs the 30-day login cookie (changing it signs every browser out)

The TV and phone apps' `/api` calls, `/apk`, `/phone`, catalogs and watch-party invites are not
behind it. Delete both secrets to turn the master login off.

## Plans (owner page)

`/owner` (behind the master login) lists every account with buttons for 1, 3, 6 or 12 months,
Unlimited and Stop, plus Delete account (`src/owner.js`; asks for the username, then removes the account
with its sessions, addons, saved profiles, friends and recommendations). `users.paid_until` holds the end time (-1 = Unlimited, NULL =
never turned on, which is how new accounts start). When an account has no time left the website still
signs in and shows "Ran out", but the TV and phone apps can't sign in and every app call gets
`401 {"code":"renew"}` with "Your account ran out. Scan the QR code to renew." Adding months while
time is left adds them after the current end.
