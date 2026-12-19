// Forbidden Video's own posters: GET /fvposter?imdb_id=tt..|tmdb_id=..&type=movie|series&shape=poster|landscape
// Builds an SVG from the TMDB artwork with badges: the age rating (top left), 4K and DOLBY (top right,
// when a 2160p or Dolby Vision/Atmos release is listed by the public Torrentio addon; series check S1E1)
// and the TMDB score (bottom left), in the app's slime-green style. Both apps decode SVG (coil-svg). The artwork is
// embedded in the SVG so the app makes one request per poster. Each finished poster is kept in
// Cloudflare's cache for a day. /fvposter-samples shows a page of examples.

const DAY = 86400;
const GREEN = "#5FEA2B";

export async function handleOwnPoster(request, env, ctx, url) {
  if (url.pathname === "/fvposter-samples") return samplesPage();
  const params = new URLSearchParams(url.search);
  params.delete("check");
  params.sort();
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/fvposter-cache/v4?${params}`);
  const hit = await cache.match(key);
  if (hit) return hit;

  const landscape = params.get("shape") === "landscape";
  const info = await lookup(env, params).catch(() => null);
  if (!info) return new Response("Poster unavailable", { status: 502 });
  const path = landscape ? (info.backdrop || info.poster) : (info.poster || info.backdrop);
  if (!path) return new Response("Poster unavailable", { status: 502 });
  const img = await fetch(`https://image.tmdb.org/t/p/${landscape ? "w780" : "w500"}${path}`, { cf: { cacheTtl: DAY, cacheEverything: true } });
  if (!img.ok) return new Response("Poster unavailable", { status: 502 });
  const mime = img.headers.get("content-type") || "image/jpeg";
  const b64 = toBase64(new Uint8Array(await img.arrayBuffer()));
  const q = await quality(info.imdb, info.isTv, ctx);
  const svg = buildSvg({ landscape, dataUri: `data:${mime};base64,${b64}`, age: info.age, score: info.score, uhd: q.uhd, dolby: q.dolby });
  const res = new Response(svg, {
    headers: { "Content-Type": "image/svg+xml; charset=utf-8", "Cache-Control": `public, max-age=${DAY}`, "Access-Control-Allow-Origin": "*" },
  });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}

function toBase64(bytes) {
  let s = "";
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
  return btoa(s);
}

function esc(s) {
  return String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
}

/** {poster, backdrop, age, score, title} from TMDB (one or two calls). */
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

/** {uhd, dolby}: is a 4K / Dolby Vision or Atmos release listed? Kept a day (6 h when unknown). */
async function quality(imdb, isTv, ctx) {
  const none = { uhd: false, dolby: false };
  if (!imdb) return none;
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/fvquality-cache/v1/${isTv ? "s" : "m"}/${imdb}`);
  const hit = await cache.match(key);
  if (hit) return hit.json();
  let out = none, ok = false;
  try {
    const u = `https://torrentio.strem.fun/stream/${isTv ? "series" : "movie"}/${imdb}${isTv ? ":1:1" : ""}.json`;
    const r = await fetch(u, { signal: AbortSignal.timeout(4000), headers: { Accept: "application/json" } });
    if (r.ok) {
      const j = await r.json();
      const text = (j.streams || []).map((x) => `${x.name || ""} ${x.title || ""} ${x.description || ""}`).join("\n");
      out = { uhd: /2160p|\b4k\b|\bUHD\b/i.test(text), dolby: /\bDV\b|dolby ?vision|\bDoVi\b|atmos/i.test(text) };
      ok = true;
    }
  } catch {}
  ctx.waitUntil(cache.put(key, new Response(JSON.stringify(out), { headers: { "Content-Type": "application/json", "Cache-Control": `public, max-age=${ok ? DAY : 21600}` } })));
  return out;
}

function scoreColor(s) {
  if (s >= 7) return GREEN;
  if (s >= 5.5) return "#F2C230";
  return "#FF5A4E";
}

function buildSvg({ landscape, dataUri, age, score, uhd, dolby }) {
  const W = landscape ? 780 : 500, H = landscape ? 439 : 750;
  const u = landscape ? 1 : 1.35; // badge scale (portrait tiles are small on screen)
  const pad = Math.round(18 * u);
  const parts = [];
  parts.push(`<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">`);
  parts.push(`<defs>
<linearGradient id="t" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity="0.55"/><stop offset="1" stop-color="#000" stop-opacity="0"/></linearGradient>
<linearGradient id="b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity="0.75"/></linearGradient>
</defs>`);
  parts.push(`<image x="0" y="0" width="${W}" height="${H}" preserveAspectRatio="xMidYMid slice" xlink:href="${dataUri}" href="${dataUri}"/>`);
  parts.push(`<rect x="0" y="0" width="${W}" height="${Math.round(H * 0.2)}" fill="url(#t)"/>`);
  parts.push(`<rect x="0" y="${Math.round(H * 0.72)}" width="${W}" height="${H - Math.round(H * 0.72)}" fill="url(#b)"/>`);

  if (age) {
    const fs = Math.round(30 * u);
    const tw = Math.round(age.length * fs * 0.64 + 30 * u);
    const h = Math.round(48 * u);
    parts.push(`<g transform="translate(${pad},${pad})">
<rect x="0" y="0" width="${tw}" height="${h}" rx="${Math.round(10 * u)}" fill="#0B120A" fill-opacity="0.85" stroke="${GREEN}" stroke-width="${(3 * u).toFixed(1)}"/>
<text x="${tw / 2}" y="${Math.round(h * 0.7)}" text-anchor="middle" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs}" fill="#FFFFFF">${esc(age)}</text>
</g>`);
  }

  // Top right: 4K (green) and DOLBY (white outline), right-aligned.
  {
    const h = Math.round(48 * u), fs = Math.round(28 * u), gap = Math.round(10 * u);
    let right = W - pad, top = pad;
    const tags = [];
    const k4 = { label: "4K", fill: GREEN, stroke: GREEN, color: "#0B120A" };
    const dv = { label: "DOLBY", fill: "#0B120A", stroke: "#FFFFFF", color: "#FFFFFF" };
    if (landscape) { if (dolby) tags.push(dv); if (uhd) tags.push(k4); } else { if (uhd) tags.push(k4); if (dolby) tags.push(dv); }
    for (const t of tags) {
      const tw = Math.round(t.label.length * fs * 0.68 + 28 * u);
      const x = right - tw;
      parts.push(`<g transform="translate(${x},${top})">
<rect x="0" y="0" width="${tw}" height="${h}" rx="${Math.round(10 * u)}" fill="${t.fill}" fill-opacity="0.9" stroke="${t.stroke}" stroke-width="${(3 * u).toFixed(1)}"/>
<text x="${tw / 2}" y="${Math.round(h * 0.7)}" text-anchor="middle" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs}" letter-spacing="${(1 * u).toFixed(1)}" fill="${t.color}">${t.label}</text>
</g>`);
      if (landscape) right = x - gap; else top += h + gap; // tall posters: stack DOLBY under 4K
    }
  }

  if (score != null) {
    const txt = score.toFixed(1);
    const c = scoreColor(score);
    const h = Math.round(58 * u), fs = Math.round(36 * u);
    const starW = Math.round(34 * u);
    const tw = Math.round(starW + 20 * u + txt.length * fs * 0.6 + 22 * u);
    const x = pad, y = H - pad - h;
    const cx = Math.round(22 * u + starW / 2), cy = h / 2, R = starW / 2, r = R * 0.45;
    const pts = [];
    for (let i = 0; i < 10; i++) {
      const a = -Math.PI / 2 + (i * Math.PI) / 5;
      const rr = i % 2 === 0 ? R : r;
      pts.push(`${(cx + rr * Math.cos(a)).toFixed(1)},${(cy + rr * Math.sin(a)).toFixed(1)}`);
    }
    parts.push(`<g transform="translate(${x},${y})">
<rect x="0" y="0" width="${tw}" height="${h}" rx="${h / 2}" fill="#0B120A" fill-opacity="0.88" stroke="${c}" stroke-width="${(3 * u).toFixed(1)}"/>
<polygon points="${pts.join(" ")}" fill="${c}"/>
<text x="${Math.round(22 * u + starW + 12 * u)}" y="${Math.round(h * 0.69)}" font-family="Roboto, Arial, sans-serif" font-weight="bold" font-size="${fs}" fill="#FFFFFF">${txt}</text>
</g>`);
  }
  parts.push(`<rect x="0" y="${H - Math.round(6 * u)}" width="${W}" height="${Math.round(6 * u)}" fill="${GREEN}"/>`);
  parts.push(`</svg>`);
  return parts.join("\n");
}

function samplesPage() {
  const items = [
    ["tt0063951", "series"], ["tt3121722", "series"], ["tt0903747", "series"], ["tt0944947", "series"],
    ["tt0111161", "movie"], ["tt1375666", "movie"], ["tt6718170", "movie"], ["tt0468569", "movie"],
  ];
  const card = ([id, type]) => `<figure><img loading="lazy" src="/fvposter?imdb_id=${id}&stremio_id=${id}&type=${type}&shape=poster" alt=""></figure>`;
  const wide = ([id, type]) => `<figure class="w"><img loading="lazy" src="/fvposter?imdb_id=${id}&stremio_id=${id}&type=${type}&shape=landscape" alt=""></figure>`;
  return new Response(`<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Forbidden posters – samples</title>
<style>body{margin:0;background:#0b0f0a;color:#e8f5e0;font:16px system-ui,sans-serif;padding:16px}h1{font-size:20px;color:#5FEA2B}
.g{display:grid;grid-template-columns:repeat(auto-fill,minmax(150px,1fr));gap:14px}.g2{display:grid;grid-template-columns:repeat(auto-fill,minmax(280px,1fr));gap:14px;margin-top:24px}
figure{margin:0}img{width:100%;border-radius:10px;display:block;background:#162016;aspect-ratio:2/3}.w img{aspect-ratio:16/9}</style></head>
<body><h1>Forbidden Video posters (samples)</h1><p>Age rating top left, TMDB score bottom left.</p>
<div class="g">${items.map(card).join("")}</div><div class="g2">${items.slice(0, 4).map(wide).join("")}</div></body></html>`,
    { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}
