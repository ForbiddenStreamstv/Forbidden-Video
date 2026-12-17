// Forbidden Video account website — Cloudflare Worker + D1 (free tier).
// Serves the web page from /public and a small JSON API:
//   POST /api/register  {username, password}        -> {token, username}
//   POST /api/login     {username, password}        -> {token, username}
//   POST /api/logout                                 (Bearer token)
//   GET  /api/addons                                 -> {addons:[{url,name}]}
//   PUT  /api/addons    {addons:[{url,name}]}        (replaces the list, keeps order)
//   POST /api/password  {current, next}              (change password)
//   POST /api/username  {username, password}         (change username; apps stay signed in)
//   POST /api/account/active {active}                (turn the account off/on; off signs the apps out
//                                                    and blocks app sign-in, the website still works)
//   POST /api/ratings   {items:[{id,type}]}          age ratings for kids profiles (see ratings.js)
//   /api/party/...                                   watch parties (see party.js)
//   /api/backup, /api/backup/file                    profile backup for the TV app (see backup.js)
//   GET  /catalogs/manifest.json                     streaming-service catalogs addon (see catalogs.js)
//   GET  /tmdb/3/...                                 TMDB for the TV app (Bearer token; the TMDB key
//                                                    stays here as the TMDB_API_KEY secret)

import { handleCatalogs } from "./catalogs.js";
import { handleRatings } from "./ratings.js";
import { handleBackup } from "./backup.js";
import { handleParty, PartyRoom, partyInvitePage } from "./party.js";
import { gate } from "./gate.js";

export { PartyRoom };

const ITERATIONS = 100000; // Workers' PBKDF2 maximum
const SESSION_DAYS = 365;
const MAX_ADDONS = 60;
const LOCK_AFTER = 8;
const LOCK_MINUTES = 15;

export default {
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
    if (url.pathname.startsWith("/catalogs/")) {
      try {
        return await handleCatalogs(request, env, ctx, url);
      } catch (err) {
        return json({ metas: [] }, 200);
      }
    }
    if (url.pathname.startsWith("/tmdb/3/")) {
      try {
        return await tmdbProxy(request, env, ctx, url);
      } catch (err) {
        return json({ error: "TMDB lookup failed." }, 502);
      }
    }
    if (!url.pathname.startsWith("/api/")) {
      return env.ASSETS.fetch(request);
    }
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: cors() });
    try {
      return await route(request, env, url.pathname);
    } catch (err) {
      return json({ error: "Something went wrong. Please try again." }, 500);
    }
  },
};

async function route(request, env, path) {
  const m = request.method;
  if (path === "/api/register" && m === "POST") return register(request, env);
  if (path === "/api/login" && m === "POST") return login(request, env);
  if (path === "/api/logout" && m === "POST") return logout(request, env);
  if (path === "/api/addons" && m === "GET") return getAddons(request, env);
  if (path === "/api/addons" && m === "PUT") return putAddons(request, env);
  if (path === "/api/password" && m === "POST") return changePassword(request, env);
  if (path === "/api/username" && m === "POST") return changeUsername(request, env);
  if (path === "/api/account/active" && m === "POST") return setActive(request, env);
  if (path === "/api/ratings" && m === "POST") return handleRatings(request, env, authUser);
  if (path.startsWith("/api/party/")) return handleParty(request, env, new URL(request.url), authUser);
  if (path === "/api/backup" || path === "/api/backup/file") return handleBackup(request, env, authUser);
  return json({ error: "Not found" }, 404);
}

// ---------- accounts ----------

function cleanUsername(raw) {
  const u = String(raw || "").trim().toLowerCase();
  return /^[a-z0-9_.-]{3,32}$/.test(u) ? u : null;
}

async function register(request, env) {
  const body = await readJson(request);
  const username = cleanUsername(body.username);
  const password = String(body.password || "");
  if (!username) return json({ error: "Username must be 3–32 letters, numbers, dots, dashes or underscores." }, 400);
  if (password.length < 8) return json({ error: "Password must be at least 8 characters." }, 400);
  const exists = await env.DB.prepare("SELECT id FROM users WHERE username = ?").bind(username).first();
  if (exists) return json({ error: "That username is taken." }, 409);
  const salt = randomHex(16);
  const hash = await hashPassword(password, salt);
  const res = await env.DB.prepare("INSERT INTO users (username, pass_hash, salt, created_at) VALUES (?, ?, ?, ?)")
    .bind(username, hash, salt, Date.now()).run();
  const userId = res.meta.last_row_id;
  const token = await newSession(env, userId);
  return json({ token, username });
}

async function login(request, env) {
  const body = await readJson(request);
  const username = cleanUsername(body.username);
  const password = String(body.password || "");
  if (!username || !password) return json({ error: "Wrong username or password." }, 401);

  const lock = await env.DB.prepare("SELECT fails, last_at FROM login_attempts WHERE username = ?").bind(username).first();
  if (lock && lock.fails >= LOCK_AFTER && Date.now() - lock.last_at < LOCK_MINUTES * 60000) {
    return json({ error: `Too many tries. Wait ${LOCK_MINUTES} minutes and try again.` }, 429);
  }

  const user = await env.DB.prepare("SELECT id, pass_hash, salt, disabled FROM users WHERE username = ?").bind(username).first();
  const ok = user && timingSafeEqual(await hashPassword(password, user.salt), user.pass_hash);
  if (!ok) {
    await env.DB.prepare(
      "INSERT INTO login_attempts (username, fails, last_at) VALUES (?, 1, ?) " +
      "ON CONFLICT(username) DO UPDATE SET fails = CASE WHEN ? - last_at > ? THEN 1 ELSE fails + 1 END, last_at = ?"
    ).bind(username, Date.now(), Date.now(), LOCK_MINUTES * 60000, Date.now()).run();
    return json({ error: "Wrong username or password." }, 401);
  }
  await env.DB.prepare("DELETE FROM login_attempts WHERE username = ?").bind(username).run();
  // A turned-off account can still sign in on the website (to turn itself back on), but not in the apps.
  if (user.disabled && request.headers.get("X-FV-Client") !== "web") {
    return json({ error: "This account is turned off. Turn it back on at forbiddentv.com under Account." }, 403);
  }
  const token = await newSession(env, user.id);
  return json({ token, username });
}

async function logout(request, env) {
  const token = bearer(request);
  if (token) await env.DB.prepare("DELETE FROM sessions WHERE token_hash = ?").bind(await sha256(token)).run();
  return json({ ok: true });
}

async function changePassword(request, env) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  const body = await readJson(request);
  const row = await env.DB.prepare("SELECT pass_hash, salt FROM users WHERE id = ?").bind(user.id).first();
  if (!timingSafeEqual(await hashPassword(String(body.current || ""), row.salt), row.pass_hash)) {
    return json({ error: "Current password is wrong." }, 400);
  }
  const next = String(body.next || "");
  if (next.length < 8) return json({ error: "New password must be at least 8 characters." }, 400);
  const salt = randomHex(16);
  await env.DB.prepare("UPDATE users SET pass_hash = ?, salt = ? WHERE id = ?").bind(await hashPassword(next, salt), salt, user.id).run();
  // Sign out every other device.
  await env.DB.prepare("DELETE FROM sessions WHERE user_id = ? AND token_hash != ?").bind(user.id, await sha256(bearer(request))).run();
  return json({ ok: true });
}

async function changeUsername(request, env) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  const body = await readJson(request);
  const username = cleanUsername(body.username);
  if (!username) return json({ error: "Username must be 3–32 letters, numbers, dots, dashes or underscores." }, 400);
  const row = await env.DB.prepare("SELECT pass_hash, salt FROM users WHERE id = ?").bind(user.id).first();
  if (!timingSafeEqual(await hashPassword(String(body.password || ""), row.salt), row.pass_hash)) {
    return json({ error: "Password is wrong." }, 400);
  }
  if (username === user.username) return json({ ok: true, username });
  const taken = await env.DB.prepare("SELECT id FROM users WHERE username = ?").bind(username).first();
  if (taken) return json({ error: "That username is taken." }, 409);
  try {
    await env.DB.prepare("UPDATE users SET username = ? WHERE id = ?").bind(username, user.id).run();
  } catch {
    return json({ error: "That username is taken." }, 409);
  }
  return json({ ok: true, username });
}

// Turn the account off (apps signed out and can't sign in) or back on.
async function setActive(request, env) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  const body = await readJson(request);
  const active = body.active !== false;
  await env.DB.prepare("UPDATE users SET disabled = ? WHERE id = ?").bind(active ? 0 : 1, user.id).run();
  if (!active) {
    // Sign out the TV, phone and other browsers; keep this browser so it can turn the account back on.
    await env.DB.prepare("DELETE FROM sessions WHERE user_id = ? AND token_hash != ?").bind(user.id, await sha256(bearer(request))).run();
  }
  return json({ ok: true, active });
}

// ---------- addons ----------

async function getAddons(request, env) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  const rows = await env.DB.prepare("SELECT url, name FROM addons WHERE user_id = ? ORDER BY position").bind(user.id).all();
  const state = await env.DB.prepare("SELECT disabled FROM users WHERE id = ?").bind(user.id).first();
  return json({ username: user.username, active: !(state && state.disabled), addons: rows.results || [] });
}

async function putAddons(request, env) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  const body = await readJson(request);
  const list = Array.isArray(body.addons) ? body.addons : [];
  const seen = new Set();
  const clean = [];
  for (const a of list) {
    const u = String((a && a.url) || "").trim();
    if (!/^https?:\/\/\S+$/i.test(u) || u.length > 2000) continue;
    const key = u.toLowerCase().replace("/manifest.json", "").replace(/\/+$/, "");
    if (seen.has(key)) continue;
    seen.add(key);
    clean.push({ url: u, name: String((a && a.name) || "").slice(0, 80) });
    if (clean.length >= MAX_ADDONS) break;
  }
  const stmts = [env.DB.prepare("DELETE FROM addons WHERE user_id = ?").bind(user.id)];
  clean.forEach((a, i) => {
    stmts.push(env.DB.prepare("INSERT INTO addons (user_id, position, url, name) VALUES (?, ?, ?, ?)").bind(user.id, i, a.url, a.name));
  });
  await env.DB.batch(stmts);
  return json({ ok: true, addons: clean });
}

// ---------- TMDB for the TV app ----------

async function tmdbProxy(request, env, ctx, url) {
  if (request.method !== "GET") return json({ error: "Not found" }, 404);
  if (!env.TMDB_API_KEY) return json({ error: "TMDB is not set up on this website." }, 503);
  // The phone app sends the sign-in as ?fv_token= (its TMDB calls can't add headers).
  let user = await authUser(request, env);
  const qToken = url.searchParams.get("fv_token");
  if (!user && qToken) {
    user = await authUser(new Request(request.url, { headers: { Authorization: "Bearer " + qToken } }), env);
  }
  if (!user) return json({ error: "Please sign in again." }, 401);

  const upstream = new URL("https://api.themoviedb.org" + url.pathname.slice("/tmdb".length));
  for (const [k, v] of url.searchParams) {
    if (k !== "api_key" && k !== "fv_token") upstream.searchParams.append(k, v);
  }
  upstream.searchParams.sort();

  // Shared cache (no key or token in the cache key).
  const cacheKey = new Request("https://tmdb-cache.forbidden.invalid" + upstream.pathname + upstream.search);
  const cache = caches.default;
  const hit = await cache.match(cacheKey);
  if (hit) return hit;

  upstream.searchParams.set("api_key", env.TMDB_API_KEY);
  const r = await fetch(upstream.toString(), { headers: { Accept: "application/json" } });
  const body = await r.text();
  const res = new Response(body, {
    status: r.status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": r.ok ? "public, max-age=86400" : "no-store",
    },
  });
  if (r.ok) ctx.waitUntil(cache.put(cacheKey, res.clone()));
  return res;
}

// ---------- helpers ----------

async function newSession(env, userId) {
  const token = randomHex(32);
  await env.DB.prepare("INSERT INTO sessions (token_hash, user_id, created_at) VALUES (?, ?, ?)")
    .bind(await sha256(token), userId, Date.now()).run();
  // Housekeeping: drop expired sessions.
  await env.DB.prepare("DELETE FROM sessions WHERE created_at < ?").bind(Date.now() - SESSION_DAYS * 86400000).run();
  return token;
}

async function authUser(request, env) {
  const token = bearer(request);
  if (!token) return null;
  return env.DB.prepare(
    "SELECT u.id, u.username FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ? AND s.created_at > ?"
  ).bind(await sha256(token), Date.now() - SESSION_DAYS * 86400000).first();
}

function bearer(request) {
  const h = request.headers.get("Authorization") || "";
  return h.startsWith("Bearer ") ? h.slice(7).trim() : "";
}

async function hashPassword(password, saltHex) {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(password), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits(
    { name: "PBKDF2", hash: "SHA-256", salt: hexToBytes(saltHex), iterations: ITERATIONS }, key, 256);
  return bytesToHex(new Uint8Array(bits));
}

async function sha256(text) {
  return bytesToHex(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text))));
}

function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function randomHex(bytes) {
  return bytesToHex(crypto.getRandomValues(new Uint8Array(bytes)));
}
function bytesToHex(b) {
  return [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
}
function hexToBytes(h) {
  const out = new Uint8Array(h.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(h.substr(i * 2, 2), 16);
  return out;
}

async function readJson(request) {
  try { return await request.json(); } catch { return {}; }
}

function cors() {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, PUT, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization",
  };
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", ...cors() },
  });
}
