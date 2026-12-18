// Entry point (deployed by hand). Serves the two images from the GitHub repo,
// TMDB for the TV app at /tmdb/3/..., and everything else from worker.js.
// (gate.js and tmdb.js live only in the deployed worker.)
import app from "./worker.js";
import { gate } from "./gate.js";
import { tmdbProxy } from "./tmdb.js";
import { handleCatalogs, kidsBuildTick } from "./catalogs.js";

// Every-minute schedules (all five run side by side; each builds its own share of the kids lists).
const KIDS_CRONS = ["* * * * *", "*/1 * * * *", "0-59 * * * *", "0-59/1 * * * *", "* 0-23 * * *"];
import { handleRatings } from "./ratings.js";
import { handleBadges } from "./badges.js";
import { handleFriends, friendsCatalog } from "./friends.js";
import { handleAvatar } from "./avatars.js";
import { handleBackup } from "./backup.js";
import { handleParty, PartyRoom, partyInvitePage } from "./party.js";
export { PartyRoom };
async function sha256Hex(text) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(d)].map((x) => x.toString(16).padStart(2, "0")).join("");
}
async function authUser(request, env) {
  const h = request.headers.get("Authorization") || "";
  const token = h.startsWith("Bearer ") ? h.slice(7).trim() : "";
  if (!token) return null;
  return env.DB.prepare("SELECT u.id, u.username FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ? AND s.created_at > ?")
    .bind(await sha256Hex(token), Date.now() - 365 * 86400000).first();
}
const RAW = "https://raw.githubusercontent.com/ForbiddenStreamstv/Forbidden-Video/main/site/public";
export default {
  // Every minute: build a bit more of the kids Home lists (see catalogs.js). Cron "* * * * *".
  async scheduled(event, env, ctx) {
    ctx.waitUntil(kidsBuildTick(env, ctx, Math.max(0, KIDS_CRONS.indexOf(event.cron)), KIDS_CRONS.length).catch(() => {}));
  },
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    // Master site login in front of the website pages (see gate.js).
    const gated = await gate(request, env, url);
    if (gated) return gated;
    // Short address for the Downloader app: forbiddentv.com/apk -> newest TV app.
    // Phone app: forbiddentv.com/phone -> newest phone build.
    if (url.pathname === "/phone" || url.pathname === "/phone/" || url.pathname === "/mobile") {
      return Response.redirect("https://github.com/ForbiddenStreamstv/Forbidden-Video-Mobile-/releases/latest/download/ForbiddenVideoMobile.apk", 302);
    }
    if (url.pathname === "/apk" || url.pathname === "/apk/" || url.pathname === "/download") {
      return Response.redirect("https://github.com/ForbiddenStreamstv/Forbidden-Video/releases/latest/download/ForbiddenVideo.apk", 302);
    }
    const invite = /^\/party\/([A-Za-z0-9 %]{1,20})\/?$/.exec(url.pathname);
    if (invite) return partyInvitePage(decodeURIComponent(invite[1]));
    if (url.pathname.startsWith("/api/party/")) {
      try { return await handleParty(request, env, url, authUser); }
      catch (e) { return new Response(JSON.stringify({ error: "unavailable" }), { headers: { "Content-Type": "application/json" } }); }
    }
    if (url.pathname === "/api/backup" || url.pathname === "/api/backup/file") {
      try { return await handleBackup(request, env, authUser); }
      catch (e) { return new Response(JSON.stringify({ error: "unavailable" }), { status: 503, headers: { "Content-Type": "application/json" } }); }
    }
    if (url.pathname === "/api/ratings" && request.method === "POST") {
      try { return await handleRatings(request, env, authUser); }
      catch (e) { return new Response(JSON.stringify({ ratings: {} }), { headers: { "Content-Type": "application/json" } }); }
    }
    if (url.pathname === "/api/badges" && request.method === "POST") {
      try { return await handleBadges(request, env, authUser); }
      catch (e) { return new Response(JSON.stringify({ badges: {} }), { headers: { "Content-Type": "application/json" } }); }
    }
    if (url.pathname === "/api/friends" || url.pathname.startsWith("/api/friends/") ||
        url.pathname === "/api/recommend" || url.pathname.startsWith("/api/recommendations")) {
      try { return await handleFriends(request, env, url, authUser); }
      catch (e) { return new Response(JSON.stringify({ error: "Friends are unavailable right now." }), { status: 503, headers: { "Content-Type": "application/json" } }); }
    }
    if (/^\/catalogs\/catalog\/movie\/fv-friends-movie(\/[^/]*)?\.json$/.test(url.pathname)) {
      if (/skip=[1-9]/.test(decodeURIComponent(url.pathname))) return new Response(JSON.stringify({ metas: [] }), { headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
      try { return await friendsCatalog(request, env, authUser); }
      catch (e) { return new Response(JSON.stringify({ metas: [] }), { headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } }); }
    }
    if (url.pathname.startsWith("/avatars/")) return handleAvatar(request, env, ctx, url);
    if (url.pathname.startsWith("/catalogs/")) {
      try { return await handleCatalogs(request, env, ctx, url); }
      catch (e) { return new Response(JSON.stringify({ metas: [] }), { headers: { "Content-Type": "application/json" } }); }
    }
    if (url.pathname.startsWith("/tmdb/3/")) {
      try { return await tmdbProxy(request, env, ctx, url); }
      catch (e) { return new Response(JSON.stringify({ error: "TMDB lookup failed." }), { status: 502, headers: { "Content-Type": "application/json" } }); }
    }
    if ((request.method === "GET" || request.method === "HEAD") && (url.pathname === "/logo.png" || url.pathname === "/icon.png")) {
      const r = await fetch(RAW + url.pathname + "?v=20261214", { cf: { cacheEverything: true, cacheTtl: 86400 } });
      if (!r.ok) return new Response("Not found", { status: 404 });
      return new Response(r.body, { headers: { "Content-Type": "image/png", "Cache-Control": "public, max-age=86400" } });
    }
    return app.fetch(request, env, ctx);
  },
};
