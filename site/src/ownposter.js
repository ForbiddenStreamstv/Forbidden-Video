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
  if (url.pathname === "/posters/manifest.json") {
    // "Forbidden Posters" in every account's addon list (in place of BetterPosters). The posters
    // themselves reach the apps through their poster setting (/fvposter); this addon serves nothing
    // else (its meta id prefix never matches a real title), so it can't change rows or details.
    return new Response(JSON.stringify({
      id: "com.forbiddenvideo.posters", version: "1.0.1", name: "Forbidden Posters", logo: "https://forbiddentv.com/icon.png",
      description: "Forbidden Video's own posters on every screen: age rating, 4K, Dolby Vision / Atmos and score badges, in the look set at forbiddentv.com/owner/posters.",
      resources: [{ name: "meta", types: ["movie", "series"], idPrefixes: ["fvposters:"] }],
      types: ["movie", "series"], catalogs: [], idPrefixes: ["fvposters:"],
      behaviorHints: { configurable: false, configurationRequired: false },
    }), { headers: { "Content-Type": "application/json; charset=utf-8", "Access-Control-Allow-Origin": "*", "Cache-Control": "public, max-age=3600" } });
  }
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
  // Corner picker: four buttons laid out like the corners of a poster.
  const corner = (name) => `<div class="corners" role="radiogroup">
${CORNERS.map((c) => `<label class="cb c-${c}" title="${c.replace("-", " ")}"><input type="radio" name="${name}" value="${c}"><span></span></label>`).join("")}
<div class="mini">Poster</div></div>`;
  const seg = (name, opts) => `<div class="seg">${opts.map(([v, t]) => `<label><input type="radio" name="${name}" value="${v}"><span>${t}</span></label>`).join("")}</div>`;
  const toggle = (name) => `<label class="sw"><input type="checkbox" name="${name}"><span></span></label>`;
  const slider = (name, min, max, step) => `<div class="sl"><input type="range" name="${name}" min="${min}" max="${max}" step="${step}"><output data-for="${name}"></output></div>`;
  const row = (title, control, hint = "") => `<div class="row"><div><div class="rt">${title}</div>${hint ? `<div class="hint">${hint}</div>` : ""}</div>${control}</div>`;
  const SWATCHES = ["#5FEA2B", "#9BE564", "#2BEA8C", "#FFFFFF", "#F2C230", "#2BC8EA", "#E040FB", "#FF5A4E"];
  const titles = [["tt1375666", "movie", "Inception"], ["tt0903747", "series", "Breaking Bad"], ["tt3121722", "series", "PAW Patrol"], ["tt0468569", "movie", "The Dark Knight"], ["tt0944947", "series", "Game of Thrones"], ["tt0063951", "series", "Sesame Street"]];

  return new Response(`<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><meta name="theme-color" content="#0a0f0a"><title>Poster designer – Forbidden Video</title>
<style>
:root{--a:#5FEA2B;--bg:#0a0f0a;--card:#111811;--line:#1f2c1d;--text:#e8f5e0;--mut:#8fa888}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.4 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
header{display:flex;align-items:center;gap:12px;padding:14px 18px;border-bottom:1px solid var(--line);position:sticky;top:0;background:rgba(10,15,10,.92);backdrop-filter:blur(8px);z-index:5}
.brand{font-weight:800;letter-spacing:.3px}.brand b{color:var(--a)}.tag{font-size:12px;color:var(--mut);border:1px solid var(--line);border-radius:99px;padding:2px 9px}
header a{margin-left:auto;color:var(--mut);text-decoration:none;font-size:14px}header a:hover{color:var(--a)}
main{display:grid;grid-template-columns:minmax(0,1fr) 400px;gap:22px;max-width:1100px;margin:0 auto;padding:18px}
@media(max-width:860px){main{grid-template-columns:1fr}.preview{order:-1}}
.card{background:var(--card);border:1px solid var(--line);border-radius:16px}
.tabs{display:flex;gap:4px;padding:6px;border-bottom:1px solid var(--line);overflow-x:auto}
.tabs button{flex:1;white-space:nowrap;background:none;border:0;color:var(--mut);font:600 14px system-ui,sans-serif;padding:10px 12px;border-radius:10px;cursor:pointer}
.tabs button.on{background:var(--a);color:#0b120a}
.panel{display:none;padding:6px 18px 12px}.panel.on{display:block}
.row{display:flex;align-items:center;justify-content:space-between;gap:14px;padding:14px 0;border-bottom:1px solid var(--line)}.row:last-child{border-bottom:0}
.rt{font-weight:600}.hint{color:var(--mut);font-size:13px;margin-top:2px}
.seg{display:inline-flex;background:#0b120a;border:1px solid var(--line);border-radius:10px;padding:3px}
.seg input{display:none}.seg span{display:block;padding:7px 14px;border-radius:8px;color:var(--mut);font-weight:600;cursor:pointer}
.seg input:checked+span{background:var(--a);color:#0b120a}
.sw{position:relative;width:48px;height:28px;flex:none}.sw input{display:none}
.sw span{position:absolute;inset:0;background:#26331f;border-radius:99px;transition:.2s;cursor:pointer}
.sw span:after{content:"";position:absolute;left:3px;top:3px;width:22px;height:22px;border-radius:50%;background:#cfd9ca;transition:.2s}
.sw input:checked+span{background:var(--a)}.sw input:checked+span:after{left:23px;background:#0b120a}
.sl{display:flex;align-items:center;gap:10px}.sl input{width:150px;accent-color:var(--a)}.sl output{min-width:38px;text-align:right;color:var(--a);font-weight:700;font-variant-numeric:tabular-nums}
.corners{position:relative;width:70px;height:96px;border:2px solid var(--line);border-radius:8px;background:#0b120a;flex:none}
.corners .mini{position:absolute;inset:0;display:grid;place-items:center;font-size:10px;color:#3d5236;pointer-events:none}
.cb{position:absolute;width:24px;height:16px;cursor:pointer}.cb input{display:none}
.cb span{display:block;width:100%;height:100%;border-radius:4px;border:2px solid #3d5236}
.cb input:checked+span{background:var(--a);border-color:var(--a)}
.c-top-left{left:5px;top:5px}.c-top-right{right:5px;top:5px}.c-bottom-left{left:5px;bottom:5px}.c-bottom-right{right:5px;bottom:5px}
.sw8{display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end;max-width:230px}
.sw8 button{width:26px;height:26px;border-radius:50%;border:2px solid transparent;cursor:pointer}.sw8 button.on{border-color:#fff}
.sw8 input[type=color]{width:30px;height:30px;border:0;background:none;padding:0;cursor:pointer}
input[type=text]{background:#0b120a;color:var(--text);border:1px solid var(--line);border-radius:10px;padding:8px 10px;width:130px;font-size:15px}
input[type=text]:focus{outline:2px solid var(--a);border-color:transparent}
.preview .card{padding:14px;position:sticky;top:76px}
.ph{display:flex;align-items:center;justify-content:space-between;margin-bottom:10px}.ph h2{font-size:15px;margin:0}
.stage{display:grid;place-items:center;background:#060906;border-radius:12px;padding:12px;min-height:200px}
.stage img{display:block;border-radius:10px;max-width:100%;box-shadow:0 8px 30px rgba(0,0,0,.6)}
.stage img.tall{width:250px;aspect-ratio:2/3}.stage img.wide{width:100%;aspect-ratio:16/9}
@media(max-width:860px){.stage img.tall{width:180px}.preview .card{position:static}}
.chips{display:flex;gap:6px;flex-wrap:wrap;margin-top:12px}
.chips button{background:#0b120a;border:1px solid var(--line);color:var(--mut);border-radius:99px;padding:6px 11px;font-size:13px;cursor:pointer}
.chips button.on{border-color:var(--a);color:var(--a)}
.bar{display:flex;gap:8px;padding:14px 18px;border-top:1px solid var(--line);position:sticky;bottom:0;background:var(--card);border-radius:0 0 16px 16px;align-items:center;flex-wrap:wrap}
.bar button{border:0;border-radius:10px;padding:11px 16px;font:700 15px system-ui,sans-serif;cursor:pointer}
.save{background:var(--a);color:#0b120a;margin-left:auto;min-width:120px}.ghost{background:#1a2618;color:var(--text)}
#msg{font-size:14px;color:var(--mut)}
@media(max-width:560px){.tag{display:none}header{padding:12px 14px}.bar #msg{flex-basis:100%}.bar .save{flex:1;margin-left:0}.bar button{padding:11px 14px}.stage img.tall{width:150px}.row{gap:10px}.sl input{width:120px}}#msg.dirty{color:#F2C230}#msg.ok{color:var(--a)}
</style></head><body>
<header><div class="brand">FORBIDDEN <b>VIDEO</b></div><span class="tag">Poster designer</span><a href="/owner">← Owner page</a></header>
<main>
<form id="f" class="card" onsubmit="return false">
<nav class="tabs"><button type="button" data-tab="look" class="on">Look</button><button type="button" data-tab="age">Age rating</button><button type="button" data-tab="quality">4K &amp; Dolby</button><button type="button" data-tab="score">Score</button></nav>
<section class="panel on" data-panel="look">
${row("Accent colour", `<div class="sw8" id="swatches">${SWATCHES.map((c) => `<button type="button" data-c="${c}" style="background:${c}"></button>`).join("")}<input type="color" name="accent" title="Pick any colour"></div>`)}
${row("Badge style", seg("style", [["outline", "Outline"], ["solid", "Solid"]]))}
${row("Badge size", slider("size", 0.6, 1.8, 0.05))}
${row("Corner rounding", slider("radius", 0, 30, 1))}
${row("Dark fade", slider("shade", 0, 2, 0.1), "Shading behind the badges so they stand out")}
${row("Accent line", toggle("strip"), "Thin line along the bottom edge")}
</section>
<section class="panel" data-panel="age">
${row("Show age rating", toggle("showAge"), "PG-13, TV-MA, TV-Y…")}
${row("Corner", corner("agePos"))}
</section>
<section class="panel" data-panel="quality">
${row("Show 4K", toggle("show4k"))}
${row("4K text", `<input type="text" name="label4k" maxlength="10">`)}
${row("Show Dolby", toggle("showDolby"))}
${row("Dolby text", `<input type="text" name="labelDolby" maxlength="10">`)}
${row("Vision / Atmos line", toggle("dolbyDetail"), "Small line under the Dolby badge")}
${row("Corner", corner("qualityPos"), "Where 4K and Dolby go")}
</section>
<section class="panel" data-panel="score">
${row("Show score", toggle("showScore"), "TMDB score with a star")}
${row("Star colour", seg("trafficScore", [["true", "Green / yellow / red"], ["false", "Accent"]]))}
${row("Corner", corner("scorePos"))}
</section>
<div class="bar"><span id="msg"></span><button type="button" class="ghost" id="reset">Default</button><button type="button" class="ghost" id="undo">Undo</button><button type="button" class="save" id="save">Save</button></div>
</form>
<aside class="preview"><div class="card">
<div class="ph"><h2>Live preview</h2>${seg("shape", [["poster", "Tall"], ["landscape", "Wide"]])}</div>
<div class="stage"><img id="pimg" class="tall" alt=""></div>
<div class="chips" id="chips">${titles.map(([id, t, n], i) => `<button type="button" data-id="${id}" data-type="${t}"${i === 0 ? ' class="on"' : ""}>${n}</button>`).join("")}</div>
</div></aside>
</main>
<script>
const f = document.getElementById("f"), msg = document.getElementById("msg"), img = document.getElementById("pimg");
let saved = null, defaults = null, timer = null, pick = { id: "tt1375666", type: "movie" }, shape = "poster";
const BOOL_SEG = ["trafficScore"];
function read() {
  const s = {};
  for (const el of f.elements) {
    if (!el.name) continue;
    if (el.type === "checkbox") s[el.name] = el.checked;
    else if (el.type === "radio") { if (el.checked) s[el.name] = BOOL_SEG.includes(el.name) ? el.value === "true" : el.value; }
    else if (el.type === "range") s[el.name] = Number(el.value);
    else s[el.name] = el.value;
  }
  return s;
}
function fill(s) {
  for (const el of f.elements) {
    if (!el.name || !(el.name in s)) continue;
    if (el.type === "checkbox") el.checked = !!s[el.name];
    else if (el.type === "radio") el.checked = String(s[el.name]) === el.value;
    else el.value = s[el.name];
  }
  outputs(); accent(s.accent);
}
function outputs() {
  document.querySelectorAll("output[data-for]").forEach((o) => {
    const v = Number(f.elements[o.dataset.for].value);
    o.textContent = o.dataset.for === "size" ? Math.round(v * 100) + "%" : o.dataset.for === "radius" ? v : v.toFixed(1);
  });
}
function accent(c) {
  document.documentElement.style.setProperty("--a", c);
  document.querySelectorAll("#swatches button").forEach((b) => b.classList.toggle("on", b.dataset.c.toLowerCase() === String(c).toLowerCase()));
}
function render() {
  const s = read();
  accent(s.accent);
  img.className = shape === "landscape" ? "wide" : "tall";
  img.src = "/fvposter?imdb_id=" + pick.id + "&stremio_id=" + pick.id + "&type=" + pick.type + "&shape=" + shape + "&preview=" + encodeURIComponent(JSON.stringify(s));
  const dirty = Object.keys(s).some((k) => String(s[k]).toLowerCase() !== String(saved[k]).toLowerCase());
  msg.textContent = dirty ? "Not saved yet" : "Saved";
  msg.className = dirty ? "dirty" : "ok";
}
const later = () => { outputs(); clearTimeout(timer); timer = setTimeout(render, 300); };
f.addEventListener("input", later);
f.addEventListener("change", later);
document.querySelectorAll(".tabs button").forEach((b) => b.onclick = () => {
  document.querySelectorAll(".tabs button").forEach((x) => x.classList.toggle("on", x === b));
  document.querySelectorAll(".panel").forEach((p) => p.classList.toggle("on", p.dataset.panel === b.dataset.tab));
});
document.querySelectorAll("#swatches button").forEach((b) => b.onclick = () => { f.elements.accent.value = b.dataset.c; later(); });
document.querySelectorAll("#chips button").forEach((b) => b.onclick = () => {
  document.querySelectorAll("#chips button").forEach((x) => x.classList.toggle("on", x === b));
  pick = { id: b.dataset.id, type: b.dataset.type }; render();
});
document.querySelectorAll('input[name="shape"]').forEach((r) => { if (r.value === "poster") r.checked = true; r.onchange = () => { shape = r.value; render(); }; });
document.getElementById("reset").onclick = () => { fill(defaults); render(); };
document.getElementById("undo").onclick = () => { fill(saved); render(); };
document.getElementById("save").onclick = async () => {
  msg.textContent = "Saving…"; msg.className = "";
  const r = await fetch("/owner/api/posters", { method: "POST", headers: { "Content-Type": "application/json", "X-FV-Owner": "1" }, body: JSON.stringify({ settings: read() }) });
  const j = await r.json().catch(() => ({}));
  if (!r.ok) { msg.textContent = j.error || "Could not save."; msg.className = "dirty"; return; }
  saved = j.settings; fill(saved); render();
  msg.textContent = "Saved. Apps update next time they open."; msg.className = "ok";
};
(async () => {
  const r = await fetch("/owner/api/posters");
  if (r.status === 401) { location.href = "/owner"; return; }
  const j = await r.json();
  saved = j.settings; defaults = j.defaults; fill(saved); render();
})();
</script></body></html>`, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}
