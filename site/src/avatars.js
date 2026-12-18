// Forbidden Video profile avatars.
// Current set: 30 3D characters from Microsoft's Fluent Emoji (MIT license), served from
// /avatars/3d/<id>.png. Older set: 30 cartoon people (DiceBear "Avataaars", Pablo Stanley,
// free for personal and commercial use) at /avatars/<id>.png, still served for profiles using one.
// Pictures are fetched once and kept in Cloudflare's cache, so the apps only load forbiddentv.com.

export const AVATARS_3D = {
  "superman": "assets/Man superhero/Medium/3D/man_superhero_3d_medium.png",
  "wonder": "assets/Woman superhero/Dark/3D/woman_superhero_3d_dark.png",
  "rocket": "assets/Man astronaut/Light/3D/man_astronaut_3d_light.png",
  "nova": "assets/Woman astronaut/Medium-Dark/3D/woman_astronaut_3d_medium-dark.png",
  "merlin": "assets/Man mage/Medium-Light/3D/man_mage_3d_medium-light.png",
  "raven": "assets/Woman mage/Dark/3D/woman_mage_3d_dark.png",
  "shadow": "assets/Ninja/Medium/3D/ninja_3d_medium.png",
  "chef": "assets/Man cook/Dark/3D/man_cook_3d_dark.png",
  "cookie": "assets/Woman cook/Light/3D/woman_cook_3d_light.png",
  "sherlock": "assets/Man detective/Medium-Dark/3D/man_detective_3d_medium-dark.png",
  "sleuth": "assets/Woman detective/Medium/3D/woman_detective_3d_medium.png",
  "blaze": "assets/Man firefighter/Light/3D/man_firefighter_3d_light.png",
  "skye": "assets/Woman pilot/Medium/3D/woman_pilot_3d_medium.png",
  "maverick": "assets/Man pilot/Dark/3D/man_pilot_3d_dark.png",
  "curie": "assets/Woman scientist/Medium-Light/3D/woman_scientist_3d_medium-light.png",
  "byte": "assets/Man technologist/Medium/3D/man_technologist_3d_medium.png",
  "pixel": "assets/Woman technologist/Dark/3D/woman_technologist_3d_dark.png",
  "crooner": "assets/Man singer/Medium-Dark/3D/man_singer_3d_medium-dark.png",
  "diva": "assets/Woman singer/Light/3D/woman_singer_3d_light.png",
  "dracula": "assets/Man vampire/Light/3D/man_vampire_3d_light.png",
  "vamp": "assets/Woman vampire/Medium-Dark/3D/woman_vampire_3d_medium-dark.png",
  "zed": "assets/Man zombie/3D/man_zombie_3d.png",
  "zara": "assets/Woman zombie/3D/woman_zombie_3d.png",
  "prince": "assets/Prince/Medium-Dark/3D/prince_3d_medium-dark.png",
  "princess": "assets/Princess/Medium-Light/3D/princess_3d_medium-light.png",
  "ivy": "assets/Woman elf/Light/3D/woman_elf_3d_light.png",
  "legolas": "assets/Man elf/Dark/3D/man_elf_3d_dark.png",
  "flame": "assets/Woman firefighter/Medium/3D/woman_firefighter_3d_medium.png",
  "villain": "assets/Man supervillain/Medium-Light/3D/man_supervillain_3d_medium-light.png",
  "santa": "assets/Santa claus/Light/3D/santa_claus_3d_light.png"
};

export const AVATARS = [
  "ace", "buddy", "champ", "dash", "echo", "flash", "gigi", "happy", "ivy", "jazz",
  "kiki", "lucky", "mojo", "nova", "ozzy", "pixie", "quinn", "rio", "sunny", "tiger",
  "uno", "vibe", "wiz", "yoyo", "ziggy", "bubbles", "rocket", "sparky", "peanut", "blaze",
];

const BG = ["b6e3f4", "c0aede", "d1d4f9", "ffd5dc", "ffdfbf", "a7f3d0", "fde68a", "fecaca", "bae6fd", "ddd6fe"];

function dicebearUrl(id, index) {
  const q = new URLSearchParams({
    seed: `forbidden-${id}`,
    size: "256",
    backgroundColor: BG[index % BG.length],
    eyes: "default,happy,wink,squint,surprised,hearts",
    eyebrows: "default,defaultNatural,raisedExcited,raisedExcitedNatural,upDown,upDownNatural",
    mouth: "default,smile,twinkle,tongue",
    facialHairProbability: "15",
    accessoriesProbability: "20",
  });
  return `https://api.dicebear.com/9.x/avataaars/png?${q}`;
}

export async function handleAvatar(request, env, ctx, url) {
  let source = null, cacheId = null;
  const m3 = /^\/avatars\/3d\/([a-z]+)\.png$/.exec(url.pathname);
  const m = /^\/avatars\/([a-z]+)\.png$/.exec(url.pathname);
  if (m3 && AVATARS_3D[m3[1]]) {
    source = "https://raw.githubusercontent.com/microsoft/fluentui-emoji/main/" + encodeURI(AVATARS_3D[m3[1]]);
    cacheId = "3d/" + m3[1];
  } else if (m && AVATARS.includes(m[1])) {
    source = dicebearUrl(m[1], AVATARS.indexOf(m[1]));
    cacheId = m[1];
  }
  if (!source) return new Response("Not found", { status: 404 });
  if (url.searchParams.get("check") === "1") {
    const r = await fetch(source);
    const buf = await r.arrayBuffer();
    return new Response(JSON.stringify({ status: r.status, type: r.headers.get("content-type"), bytes: buf.byteLength }), { headers: { "Content-Type": "application/json" } });
  }
  const cache = caches.default;
  const key = new Request(`https://forbiddentv.com/avatars/v1/${cacheId}.png`);
  const hit = await cache.match(key);
  if (hit) return hit;
  const r = await fetch(source, { cf: { cacheTtl: 2592000, cacheEverything: true } });
  if (!r.ok) return new Response("Avatar unavailable", { status: 502 });
  const res = new Response(await r.arrayBuffer(), {
    headers: { "Content-Type": "image/png", "Cache-Control": "public, max-age=2592000, immutable", "Access-Control-Allow-Origin": "*" },
  });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}
