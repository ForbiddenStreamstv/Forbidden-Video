// Forbidden Video's own posters: GET /fvposter?imdb_id=tt..|tmdb_id=..&type=movie|series&shape=poster|landscape
// Builds an SVG from the TMDB artwork with badges: age rating, 4K and DOLBY (when the public Torrentio
// addon lists a 2160p or Dolby Vision/Atmos release; series check S1E1) and the TMDB score. Both apps
// decode SVG (coil-svg). The artwork is embedded so the app makes one request per poster. Each poster
// is kept in Cloudflare's cache for a day; the cache key includes the settings' save time, so saving
// new settings makes fresh posters.
// The owner designs the look at /owner/posters (behind the master login); settings live in the D1
// table poster_settings (one row, id 1). /fvposter-samples shows a page of examples.

import { passed } from "./gate.js";

const DAY = 86400;

export const DEFAULTS = {
  accent: "#5FEA2B",
  style: "outline",        // outline | solid
  size: 1,                 // badge size, 0.6–1.8
  radius: 10,              // badge corner rounding, 0–30
  shade: 1,                // dark fade behind badges, 0–2
  strip: true,             // thin accent line along the bottom
  trafficScore: true,      // score star green/yellow/red (false = accent colour)
  showAge: true, agePos: "top-left",
  show4k: true, showDolby: true, qualityPos: "top-right", label4k: "4K", labelDolby: "DOLBY",
  dolbyDetail: true,       // second line on the Dolby badge: VISION / ATMOS / VISION · ATMOS
  showScore: true, scorePos: "bottom-left",
};
const CORNERS = ["top-left", "top-right", "bottom-left", "bottom-right"];

function clean(input) {
  const s = { ...DEFAULTS };
  const i = input && typeof input === "object" ? input : {};
  if (/^#[0-9a-fA-F]{6}$/.test(i.accent || "")) s.accent = i.accent;
  if (i.style === "solid" || i.style === "outline") s.style = i.style;
  const num = (v, lo, hi, d) => (Number.isFinite(Number(v)) ? Math.min(hi, Math.max(lo, Number(v))) : d);
  s.size = num(i.size, 0.6, 1.8, s.size);
  s.radius = num(i.radius, 0, 30, s.radius);
  s.shade = num(i.shade, 0, 2, s.shade);
  for (const k of ["strip", "trafficScore", "showAge", "show4k", "showDolby", "showScore", "dolbyDetail"]) if (typeof i[k] === "boolean") s[k] = i[k];
  for (const k of ["agePos", "qualityPos", "scorePos"]) if (CORNERS.includes(i[k])) s[k] = i[k];
  for (const k of ["label4k", "labelDolby"]) if (typeof i[k] === "string") s[k] = i[k].replace(/[^\w +.\-]/g, "").slice(0, 10);
  return s;
}

let memo = null; // { at, s, v }
async function loadSettings(env) {
  if (memo && Date.now() - memo.at < 30000) return memo;
  let s = { ...DEFAULTS }, v = 0;
  try {
    const row = await env.DB.prepare("SELECT json, updated_at FROM poster_settings WHERE id = 1").first();
    if (row) { s = clean(JSON.parse(row.json)); v = row.updated_at; }
  } catch {}
  memo = { at: Date.now(), s, v };
  return memo;
}

export async function handleOwnPoster(request, env, ctx, url) {
  if (url.pathname === "/fvposter-samples") return samplesPage();
  if (url.pathname === "/fvposter-version") {
    // The apps ask this when they open; a new value (after a Save) makes them clear saved posters.
    const st = await loadSettings(env);
    return new Response(JSON.stringify({ v: st.v }), { headers: { "Content-Type": "application/json", "Cache-Control": "no-store" } });
  }
  const params = new URLSearchParams(url.search);
  params.delete("check");
  const previewRaw = params.get("preview");
  params.delete("preview");
  params.sort();

  let settings, cacheKey = null;
  if (previewRaw) {
    if (!(await passed(request, env))) return new Response("Enter the master login again.", { status: 401 });
    try { settings = clean(JSON.parse(previewRaw)); } catch { settings = { ...DEFAULTS }; }
  } else {
    const st = await loadSettings(env);
    settings = st.s;
    cacheKey = new Request(`https://forbiddentv.com/fvposter-cache/v6/${st.v}?${params}`);
    const hit = await caches.default.match(cacheKey);
    if (hit) return hit;
  }

  const landscape = params.get("shape") === "landscape";
  const info = await lookup(env, params).catch(() => null);
  if (!info) return new Response("Poster unavailable", { status: 502 });
  const path = landscape ? (info.backdrop || info.poster) : (info.poster || info.backdrop);
  if (!path) return new Response("Poster unavailable", { status: 502 });
  const img = await fetch(`https://image.tmdb.org/t/p/${landscape ? "w780" : "w500"}${path}`, { cf: { cacheTtl: DAY, cacheEverything: true } });
  if (!img.ok) return new Response("Poster unavailable", { status: 502 });
  const mime = img.headers.get("content-type") || "image/jpeg";
  const b64 = toBase64(new Uint8Array(await img.arrayBuffer()));
  const q = (settings.show4k || settings.showDolby) ? await quality(info.imdb, info.isTv, ctx) : { uhd: false, vision: false, atmos: false };
  const svg = buildSvg(settings, { landscape, dataUri: `data:${mime};base64,${b64}`, age: info.age, score: info.score, uhd: q.uhd, vision: q.vision, atmos: q.atmos });
  const res = new Response(svg, {
    headers: {
      "Content-Type": "image/svg+xml; charset=utf-8",
      "Cache-Control": cacheKey ? `public, max-age=${DAY}` : "no-store",
      "Access-Control-Allow-Origin": "*",
    },
  });
  if (cacheKey) ctx.waitUntil(caches.default.put(cacheKey, res.clone()));
  return res;
}

// ---- Owner settings page and API (called from owner.js after the master login check) ----
export async function posterAdmin(request, env, url) {
  const json = (d, status = 200) => new Response(JSON.stringify(d), { status, headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" } });
  await env.DB.prepare("CREATE TABLE IF NOT EXISTS poster_settings (id INTEGER PRIMARY KEY, json TEXT NOT NULL, updated_at INTEGER NOT NULL)").run();
  if (url.pathname === "/owner/posters" && request.method === "GET") return adminPage();
  if (url.pathname === "/owner/api/posters" && request.method === "GET") {
    memo = null;
    const st = await loadSettings(env);
    return json({ settings: st.s, defaults: DEFAULTS, saved: st.v });
  }
  if (url.pathname === "/owner/api/posters" && request.method === "POST") {
    if (request.headers.get("X-FV-Owner") !== "1") return json({ error: "Not allowed." }, 403);
    let body = {};
    try { body = await request.json(); } catch {}
    const s = clean(body.settings);
    const now = Date.now();
    await env.DB.prepare(
      "INSERT INTO poster_settings (id, json, updated_at) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET json = excluded.json, updated_at = excluded.updated_at"
    ).bind(JSON.stringify(s), now).run();
    memo = null;
    return json({ ok: true, settings: s, saved: now });
  }
  return json({ error: "Not found" }, 404);
}

function toBase64(bytes) {
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(s);
}

function esc(s) {
  return String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
}

/** {poster, backdrop, age, score, title, imdb, isTv} from TMDB (one or two calls). */
async function lookup(env, params) {
  const key = String(env.TMDB_API_KEY || "").trim();
  if (!key) return null;
  const v4 = key.startsWith("eyJ");
  const headers = v4 ? { Authorization: `Bearer ${key}`, Accept: "application/json" } : { Accept: "application/json" };
  const get = async (u) => {
    const full = v4 ? u : `${u}${u.includes("?") ? "&" : "?"}api_key=${encodeURIComponent(key)}`;
    const r = await fetch(full, { headers, cf: { cacheTtl: DAY, cacheEverything: true } });
    return r.ok ? r.json() : null;
  };
  const base = "https://api.themoviedb.org/3";
  let isTv = params.get("type") !== "movie";
  let id = params.get("tmdb_id");
  const stremio = params.get("stremio_id") || "";
  if (!id && /^tmdb:\d+$/.test(stremio)) id = stremio.slice(5);
  if (!id || !/^\d+$/.test(id)) {
    const imdb = /^tt\d+$/.test(params.get("imdb_id") || "") ? params.get("imdb_id") : (/^tt\d+$/.test(stremio) ? stremio : null);
    if (!imdb) return null;
    const f = await get(`${base}/find/${imdb}?external_source=imdb_id`);
    if (!f) return null;
    const tv = (f.tv_results || [])[0], mv = (f.movie_results || [])[0];
    if (isTv && tv) id = tv.id; else if (!isTv && mv) id = mv.id; else if (tv) { id = tv.id; isTv = true; } else if (mv) { id = mv.id; isTv = false; } else return null;
  }
  const d = await get(`${base}/${isTv ? "tv" : "movie"}/${id}?append_to_response=${isTv ? "content_ratings,external_ids" : "release_dates"}`);
  if (!d) return null;
  let age = "";
  if (isTv) {
    const us = (d.content_ratings?.results || []).find((r) => r.iso_3166_1 === "US");
    age = us?.rating || "";
  } else {
    const us = (d.release_dates?.results || []).find((r) => r.iso_3166_1 === "US");
    age = (us?.release_dates || []).map((x) => x.certification).find((c) => c) || "";
  }
  const score = d.vote_count >= 20 && d.vote_average > 0 ? Math.round(d.vote_average * 10) / 10 : null;
  const imdb = d.imdb_id || d.external_ids?.imdb_id || null;
  return { poster: d.poster_path, backdrop: d.backdrop_path, age: age.trim(), score, title: d.title || d.name || "", imdb, isTv };
}

/** {uhd, vision, atmos}: is a 4K / Dolby Vision / Dolby Atmos release listed? Kept a day (6 h when unknown). */
async function quality(imdb, isTv, ctx) {
  const none = { uhd: false, vision: false, atmos: false };
  if (!imdb) return none;
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/fvquality-cache/v2/${isTv ? "s" : "m"}/${imdb}`);
  const hit = await cache.match(key);
  if (hit) return hit.json();
  let out = none, ok = false;
  try {
    const u = `https://torrentio.strem.fun/stream/${isTv ? "series" : "movie"}/${imdb}${isTv ? ":1:1" : ""}.json`;
    const r = await fetch(u, { signal: AbortSignal.timeout(4000), headers: { Accept: "application/json" } });
    if (r.ok) {
      const j = await r.json();
      const text = (j.streams || []).map((x) => `${x.name || ""} ${x.title || ""} ${x.description || ""}`).join("\n");
      out = { uhd: /2160p|\b4k\b|\bUHD\b/i.test(text), vision: /\bDV\b|dolby ?vision|\bDoVi\b/i.test(text), atmos: /atmos/i.test(text) };
      ok = true;
    }
  } catch {}
  ctx.waitUntil(cache.put(key, new Response(JSON.stringify(out), { headers: { "Content-Type": "application/json", "Cache-Control": `public, max-age=${ok ? DAY : 21600}` } })));
  return out;
}

const DARK = "#0B120A";

function scoreColor(s, set) {
  if (!set.trafficScore) return set.accent;
  if (s >= 7) return set.accent;
  if (s >= 5.5) return "#F2C230";
  return "#FF5A4E";
}

// A badge is {w, h, draw(x, y) -> svg}.
function textBadge(label, u, set, kind) {
  const fs = Math.round(28 * u), h = Math.round(48 * u);
  const w = Math.round(label.length * fs * 0.66 + 28 * u);
  const solid = set.style === "solid";
  let fill, stroke, color;
  if (kind === "age") { fill = solid ? set.accent : DARK; stroke = set.accent; color = solid ? DARK : "#FFFFFF"; }
  else if (kind === "4k") { fill = solid ? set.accent : DARK; stroke = set.accent; color = solid ? DARK : set.accent; }
  else { fill = solid ? set.accent : DARK; stroke = set.accent; color = solid ? DARK : set.accent; }
  const rx = Math.min(h / 2, Math.round(set.radius * u));
  return {
    w, h,
    draw: (x, y) => `<g transform="translate(${x},${y})">
<rect x="0" y="0" width="${w}" height="${h}" rx="${rx}" fill="${fill}" fill-opacity="0.9" stroke="${stroke}" stroke-width="${(3 * u).toFixed(1)}"/>
<text x="${w / 2}" y="${Math.round(h * 0.7)}" text-anchor="middle" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs}" letter-spacing="${(0.6 * u).toFixed(1)}" fill="${color}">${esc(label)}</text>
</g>`,
  };
}

// Dolby badge: the label on top and, when known, the formats underneath (our own design, accent colour).
function dolbyBadge(label, detail, u, set) {
  if (!detail) return textBadge(label, u, set, "dolby");
  const fs = Math.round(24 * u), fs2 = Math.round(13 * u), h = Math.round(54 * u);
  const w = Math.round(Math.max(label.length * fs * 0.68, detail.length * fs2 * 0.68) + 26 * u);
  const solid = set.style === "solid";
  const fill = solid ? set.accent : DARK, main = solid ? DARK : set.accent, sub = solid ? DARK : "#E8F5E0";
  const rx = Math.min(h / 2, Math.round(set.radius * u));
  return {
    w, h,
    draw: (x, y) => `<g transform="translate(${x},${y})">
<rect x="0" y="0" width="${w}" height="${h}" rx="${rx}" fill="${fill}" fill-opacity="0.9" stroke="${set.accent}" stroke-width="${(3 * u).toFixed(1)}"/>
<text x="${w / 2}" y="${Math.round(h * 0.52)}" text-anchor="middle" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs}" letter-spacing="${(0.6 * u).toFixed(1)}" fill="${main}">${esc(label)}</text>
<text x="${w / 2}" y="${Math.round(h * 0.84)}" text-anchor="middle" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs2}" letter-spacing="${(1.2 * u).toFixed(1)}" fill="${sub}">${esc(detail)}</text>
</g>`,
  };
}

function scoreBadge(score, u, set) {
  const txt = score.toFixed(1);
  const c = scoreColor(score, set);
  const h = Math.round(54 * u), fs = Math.round(32 * u), starW = Math.round(30 * u);
  const w = Math.round(18 * u + starW + 10 * u + txt.length * fs * 0.6 + 18 * u);
  const rx = Math.min(h / 2, Math.round(Math.max(set.radius, 1) * u * 2.7));
  const cx = 18 * u + starW / 2, cy = h / 2, R = starW / 2, r = R * 0.45;
  const pts = [];
  for (let i = 0; i < 10; i++) {
    const a = -Math.PI / 2 + (i * Math.PI) / 5, rr = i % 2 === 0 ? R : r;
    pts.push(`${(cx + rr * Math.cos(a)).toFixed(1)},${(cy + rr * Math.sin(a)).toFixed(1)}`);
  }
  const solid = set.style === "solid";
  return {
    w, h,
    draw: (x, y) => `<g transform="translate(${x},${y})">
<rect x="0" y="0" width="${w}" height="${h}" rx="${rx}" fill="${solid ? c : DARK}" fill-opacity="0.9" stroke="${c}" stroke-width="${(3 * u).toFixed(1)}"/>
<polygon points="${pts.join(" ")}" fill="${solid ? DARK : c}"/>
<text x="${Math.round(18 * u + starW + 10 * u)}" y="${Math.round(h * 0.7)}" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs}" fill="${solid ? DARK : "#FFFFFF"}">${txt}</text>
</g>`,
  };
}

export function buildSvg(set, { landscape, dataUri, age, score, uhd, vision, atmos }) {
  const W = landscape ? 780 : 500, H = landscape ? 439 : 750;
  const u = (landscape ? 1 : 1.35) * set.size;
  const pad = Math.round(18 * u), gap = Math.round(10 * u);
  const sh = set.shade;
  const parts = [];
  parts.push(`<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">`);
  parts.push(`<defs>
<linearGradient id="t" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity="${Math.min(1, 0.55 * sh).toFixed(2)}"/><stop offset="1" stop-color="#000" stop-opacity="0"/></linearGradient>
<linearGradient id="b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity="${Math.min(1, 0.75 * sh).toFixed(2)}"/></linearGradient>
</defs>`);
  parts.push(`<image x="0" y="0" width="${W}" height="${H}" preserveAspectRatio="xMidYMid slice" xlink:href="${dataUri}" href="${dataUri}"/>`);

  const corners = { "top-left": [], "top-right": [], "bottom-left": [], "bottom-right": [] };
  if (set.showAge && age) corners[set.agePos].push(textBadge(age, u, set, "age"));
  if (set.show4k && uhd && set.label4k) corners[set.qualityPos].push(textBadge(set.label4k, u, set, "4k"));
  if (set.showDolby && (vision || atmos) && set.labelDolby) {
    const detail = set.dolbyDetail ? [vision && "VISION", atmos && "ATMOS"].filter(Boolean).join(" \u00B7 ") : "";
    corners[set.qualityPos].push(dolbyBadge(set.labelDolby, detail, u, set));
  }
  if (set.showScore && score != null) corners[set.scorePos].push(scoreBadge(score, u, set));

  if (sh > 0 && (corners["top-left"].length || corners["top-right"].length)) parts.push(`<rect x="0" y="0" width="${W}" height="${Math.round(H * 0.2)}" fill="url(#t)"/>`);
  if (sh > 0 && (corners["bottom-left"].length || corners["bottom-right"].length)) parts.push(`<rect x="0" y="${Math.round(H * 0.72)}" width="${W}" height="${H - Math.round(H * 0.72)}" fill="url(#b)"/>`);

  const bottomInset = set.strip ? Math.round(6 * u) : 0;
  for (const [corner, list] of Object.entries(corners)) {
    if (!list.length) continue;
    const right = corner.endsWith("right"), bottom = corner.startsWith("bottom");
    // A row on wide posters when it fits in 70% of the width, otherwise a column.
    const rowW = list.reduce((a, b) => a + b.w, 0) + gap * (list.length - 1);
    const asRow = landscape && rowW <= W * 0.7;
    let x = right ? W - pad : pad;
    let y = bottom ? H - pad - bottomInset : pad;
    for (const b of list) {
      const bx = right ? x - b.w : x;
      const by = bottom ? y - b.h : y;
      parts.push(b.draw(Math.round(bx), Math.round(by)));
      if (asRow) x = right ? bx - gap : bx + b.w + gap;
      else y = bottom ? by - gap : by + b.h + gap;
    }
  }
  if (set.strip) parts.push(`<rect x="0" y="${H - Math.round(6 * u)}" width="${W}" height="${Math.round(6 * u)}" fill="${set.accent}"/>`);
  parts.push(`</svg>`);
  return parts.join("\n");
}

const SAMPLE_ITEMS = [
  ["tt1375666", "movie"], ["tt0903747", "series"], ["tt3121722", "series"], ["tt0063951", "series"],
  ["tt0111161", "movie"], ["tt0944947", "series"], ["tt6718170", "movie"], ["tt0468569", "movie"],
];

function samplesPage() {
  const card = ([id, type]) => `<figure><img loading="lazy" src="/fvposter?imdb_id=${id}&stremio_id=${id}&type=${type}&shape=poster" alt=""></figure>`;
  const wide = ([id, type]) => `<figure class="w"><img loading="lazy" src="/fvposter?imdb_id=${id}&stremio_id=${id}&type=${type}&shape=landscape" alt=""></figure>`;
  return new Response(`<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Forbidden posters – samples</title>
<style>body{margin:0;background:#0b0f0a;color:#e8f5e0;font:16px system-ui,sans-serif;padding:16px}h1{font-size:20px;color:#5FEA2B}
.g{display:grid;grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:14px}.g2{display:grid;grid-template-columns:repeat(auto-fill,minmax(280px,1fr));gap:14px;margin-top:24px}
figure{margin:0}img{width:100%;border-radius:10px;display:block;background:#162016;aspect-ratio:2/3}.w img{aspect-ratio:16/9}</style></head>
<body><h1>Forbidden Video posters (samples)</h1><p>Change the look at /owner/posters.</p>
<div class="g">${SAMPLE_ITEMS.map(card).join("")}</div><div class="g2">${SAMPLE_ITEMS.slice(0, 4).map(wide).join("")}</div></body></html>`,
    { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}

function adminPage() {
  const corner = (name) => `<select name="${name}"><option value="top-left">Top left</option><option value="top-right">Top right</option><option value="bottom-left">Bottom left</option><option value="bottom-right">Bottom right</option></select>`;
  return new Response(`<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Poster designer – Forbidden Video</title>
<style>
:root{--a:#5FEA2B}*{box-sizing:border-box}body{margin:0;background:#0b0f0a;color:#e8f5e0;font:15px system-ui,sans-serif}
header{padding:14px 16px;border-bottom:1px solid #1d2a1b;display:flex;gap:12px;align-items:center;flex-wrap:wrap}
h1{font-size:18px;margin:0;color:var(--a)}a{color:var(--a)}
.wrap{display:grid;grid-template-columns:minmax(280px,360px) 1fr;gap:20px;padding:16px}
@media(max-width:800px){.wrap{grid-template-columns:1fr}.prev{order:-1}}
fieldset{border:1px solid #1d2a1b;border-radius:12px;margin:0 0 14px;padding:10px 14px}legend{color:var(--a);font-weight:600;padding:0 6px}
label{display:flex;justify-content:space-between;align-items:center;gap:10px;margin:8px 0}
select,input[type=text]{background:#121a11;color:#e8f5e0;border:1px solid #2b3d28;border-radius:8px;padding:6px 8px;min-width:130px;font-size:15px}
input[type=range]{width:150px;accent-color:var(--a)}input[type=checkbox]{width:22px;height:22px;accent-color:var(--a)}
input[type=color]{width:48px;height:32px;border:none;background:none}
.btns{display:flex;gap:8px;position:sticky;bottom:0;background:#0b0f0a;padding:10px 0;flex-wrap:wrap}
button{border:0;border-radius:10px;padding:11px 14px;font-weight:700;cursor:pointer;font-size:15px}
.save{background:var(--a);color:#0b120a;flex:1}.ghost{background:#1a2618;color:#e8f5e0}
.g{display:grid;grid-template-columns:repeat(2,1fr);gap:10px}.g2{display:grid;grid-template-columns:1fr;gap:10px;margin-top:10px}
@media(min-width:801px){.g{grid-template-columns:repeat(4,1fr)}.g2{grid-template-columns:repeat(2,1fr)}}
img{width:100%;border-radius:10px;display:block;background:#162016;aspect-ratio:2/3}.w img{aspect-ratio:16/9}
#msg{min-height:20px;color:var(--a)}.note{color:#9bb592;font-size:13px}
</style></head><body>
<header><h1>Poster designer</h1><span class="note">Changes preview live. Press Save to use them on every account.</span> <a href="/owner">← Owner page</a></header>
<div class="wrap">
<form id="f">
<fieldset><legend>Look</legend>
<label>Accent colour <input type="color" name="accent"></label>
<label>Badge style <select name="style"><option value="outline">Outline</option><option value="solid">Solid</option></select></label>
<label>Badge size <input type="range" name="size" min="0.6" max="1.8" step="0.05"></label>
<label>Corner rounding <input type="range" name="radius" min="0" max="30" step="1"></label>
<label>Dark fade behind badges <input type="range" name="shade" min="0" max="2" step="0.1"></label>
<label>Accent line along the bottom <input type="checkbox" name="strip"></label>
</fieldset>
<fieldset><legend>Age rating</legend>
<label>Show <input type="checkbox" name="showAge"></label>
<label>Corner ${corner("agePos")}</label>
</fieldset>
<fieldset><legend>4K and Dolby</legend>
<label>Show 4K <input type="checkbox" name="show4k"></label>
<label>4K text <input type="text" name="label4k" maxlength="10"></label>
<label>Show Dolby <input type="checkbox" name="showDolby"></label>
<label>Dolby text <input type="text" name="labelDolby" maxlength="10"></label>
<label>Show VISION / ATMOS under it <input type="checkbox" name="dolbyDetail"></label>
<label>Corner ${corner("qualityPos")}</label>
</fieldset>
<fieldset><legend>Score</legend>
<label>Show <input type="checkbox" name="showScore"></label>
<label>Corner ${corner("scorePos")}</label>
<label>Green / yellow / red star <input type="checkbox" name="trafficScore"></label>
</fieldset>
<div id="msg"></div>
<div class="btns"><button type="button" class="ghost" id="reset">Default look</button><button type="button" class="ghost" id="undo">Undo</button><button type="button" class="save" id="save">Save</button></div>
</form>
<div class="prev"><div class="g" id="g"></div><div class="g2" id="g2"></div></div>
</div>
<script>
const ITEMS = ${JSON.stringify(SAMPLE_ITEMS)};
const f = document.getElementById("f"), msg = document.getElementById("msg");
let saved = null, defaults = null, timer = null;
function read() {
  const s = {};
  for (const el of f.elements) {
    if (!el.name) continue;
    if (el.type === "checkbox") s[el.name] = el.checked;
    else if (el.type === "range") s[el.name] = Number(el.value);
    else s[el.name] = el.value;
  }
  return s;
}
function fill(s) {
  for (const el of f.elements) {
    if (!el.name || !(el.name in s)) continue;
    if (el.type === "checkbox") el.checked = !!s[el.name]; else el.value = s[el.name];
  }
  document.documentElement.style.setProperty("--a", s.accent);
}
function src(id, type, shape, s) {
  return "/fvposter?imdb_id=" + id + "&stremio_id=" + id + "&type=" + type + "&shape=" + shape + "&preview=" + encodeURIComponent(JSON.stringify(s));
}
function render() {
  const s = read();
  document.documentElement.style.setProperty("--a", s.accent);
  document.getElementById("g").innerHTML = ITEMS.slice(0, 4).map(([id, t]) => '<img src="' + src(id, t, "poster", s) + '">').join("");
  document.getElementById("g2").innerHTML = ITEMS.slice(0, 2).map(([id, t]) => '<div class="w"><img src="' + src(id, t, "landscape", s) + '"></div>').join("");
  msg.textContent = JSON.stringify(s) !== JSON.stringify(saved) ? "Not saved yet." : "";
}
f.addEventListener("input", () => { clearTimeout(timer); timer = setTimeout(render, 350); });
document.getElementById("reset").onclick = () => { fill(defaults); render(); };
document.getElementById("undo").onclick = () => { fill(saved); render(); };
document.getElementById("save").onclick = async () => {
  msg.textContent = "Saving…";
  const r = await fetch("/owner/api/posters", { method: "POST", headers: { "Content-Type": "application/json", "X-FV-Owner": "1" }, body: JSON.stringify({ settings: read() }) });
  const j = await r.json().catch(() => ({}));
  if (!r.ok) { msg.textContent = j.error || "Could not save."; return; }
  saved = j.settings; fill(saved); msg.textContent = "Saved. New posters use this look.";
};
(async () => {
  const r = await fetch("/owner/api/posters");
  if (r.status === 401) { location.href = "/owner"; return; }
  const j = await r.json();
  saved = j.settings; defaults = j.defaults; fill(saved); render();
})();
</script></body></html>`, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}
