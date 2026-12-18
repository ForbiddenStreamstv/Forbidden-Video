// Forbidden Video profile avatars: 30 cartoon people (DiceBear "Avataaars" style by Pablo Stanley,
// free for personal and commercial use). GET /avatars/<id>.png draws them once from DiceBear's
// public API and keeps them in Cloudflare's cache, so the apps only ever load forbiddentv.com.

export const AVATARS = [
  "ace", "buddy", "champ", "dash", "echo", "flash", "gigi", "happy", "ivy", "jazz",
  "kiki", "lucky", "mojo", "nova", "ozzy", "pixie", "quinn", "rio", "sunny", "tiger",
  "uno", "vibe", "wiz", "yoyo", "ziggy", "bubbles", "rocket", "sparky", "peanut", "blaze",
];

// Background colors that go with the app's dark theme (one per avatar, in turn).
const BG = ["b6e3f4", "c0aede", "d1d4f9", "ffd5dc", "ffdfbf", "a7f3d0", "fde68a", "fecaca", "bae6fd", "ddd6fe"];

function dicebearUrl(id, index) {
  const q = new URLSearchParams({
    seed: `forbidden-${id}`,
    size: "256",
    backgroundColor: BG[index % BG.length],
    // Friendly faces only.
    eyes: "default,happy,wink,squint,surprised,hearts",
    eyebrows: "default,defaultNatural,raisedExcited,raisedExcitedNatural,upDown,upDownNatural",
    mouth: "default,smile,twinkle,tongue",
    facialHairProbability: "15",
    accessoriesProbability: "20",
  });
  return `https://api.dicebear.com/9.x/avataaars/png?${q}`;
}

export async function handleAvatar(request, env, ctx, url) {
  const m = /^\/avatars\/([a-z]+)\.png$/.exec(url.pathname);
  const index = m ? AVATARS.indexOf(m[1]) : -1;
  if (index < 0) return new Response("Not found", { status: 404 });
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/avatars/v1/${m[1]}.png`);
  const hit = await cache.match(key);
  if (hit) return hit;
  const r = await fetch(dicebearUrl(m[1], index), { cf: { cacheTtl: 2592000, cacheEverything: true } });
  if (!r.ok) return new Response("Avatar unavailable", { status: 502 });
  const res = new Response(await r.arrayBuffer(), {
    headers: { "Content-Type": "image/png", "Cache-Control": "public, max-age=2592000, immutable", "Access-Control-Allow-Origin": "*" },
  });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}
