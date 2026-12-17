// Master site login: one username and password in front of the account website's pages.
// The login lives only in Cloudflare secrets, never in this code:
//   GATE      "username:saltHex:pbkdf2Hex"  (PBKDF2-SHA256, 100,000 rounds)
//   GATE_KEY  random text that signs the "fv_gate" cookie (changing it signs every browser out)
// Without both secrets there is no master login. Only the website's pages are behind it:
// the TV and phone apps' /api calls, /apk, /phone, catalogs and watch-party invites stay open.

const DAYS = 30;
const LOCK_AFTER = 8;
const LOCK_MINUTES = 15;
const enc = new TextEncoder();
const toHex = (buf) => [...new Uint8Array(buf)].map((x) => x.toString(16).padStart(2, "0")).join("");

function config(env) {
  const p = String(env.GATE || "").split(":");
  return p.length === 3 && env.GATE_KEY ? { user: p[0], salt: p[1], hash: p[2] } : null;
}

function same(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

async function pbkdf2(password, saltHex) {
  const salt = new Uint8Array(saltHex.match(/../g).map((h) => parseInt(h, 16)));
  const key = await crypto.subtle.importKey("raw", enc.encode(password), "PBKDF2", false, ["deriveBits"]);
  return toHex(await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt, iterations: 100000 }, key, 256));
}

async function sign(env, msg) {
  const key = await crypto.subtle.importKey("raw", enc.encode(env.GATE_KEY), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return toHex(await crypto.subtle.sign("HMAC", key, enc.encode(msg)));
}

export async function passed(request, env) {
  const m = /(?:^|;\s*)fv_gate=(\d+)\.([0-9a-f]{64})(?:;|$)/.exec(request.headers.get("Cookie") || "");
  return !!m && Number(m[1]) > Date.now() && same(await sign(env, m[1]), m[2]);
}

// Returns a Response when the request is the master login's business, otherwise null.
// (passed and page are also used by the owner page, owner.js.)
export async function gate(request, env, url) {
  const cfg = config(env);
  if (!cfg) return null;
  const path = url.pathname;
  if (path === "/gate") {
    if (request.method !== "POST") return Response.redirect(new URL("/", url), 303);
    return signIn(request, env, cfg, url);
  }
  const isPage = (request.method === "GET" || request.method === "HEAD") && (path === "/" || path === "/index.html");
  if (isPage && !(await passed(request, env))) return page("", 200);
  return null;
}

async function signIn(request, env, cfg, url) {
  const who = "#gate:" + (request.headers.get("CF-Connecting-IP") || "unknown");
  const lock = await env.DB.prepare("SELECT fails, last_at FROM login_attempts WHERE username = ?").bind(who).first();
  if (lock && lock.fails >= LOCK_AFTER && Date.now() - lock.last_at < LOCK_MINUTES * 60000) {
    return page(`Too many tries. Wait ${LOCK_MINUTES} minutes and try again.`, 429);
  }
  let form = null;
  try { form = await request.formData(); } catch {}
  const user = String((form && form.get("username")) || "").trim().toLowerCase();
  const pass = String((form && form.get("password")) || "");
  const next = String((form && form.get("next")) || "") === "/owner" ? "/owner" : "/";
  const userOk = same(user, cfg.user);
  const passOk = same(await pbkdf2(pass, cfg.salt), cfg.hash);
  if (!(userOk && passOk)) {
    const now = Date.now();
    await env.DB.prepare(
      "INSERT INTO login_attempts (username, fails, last_at) VALUES (?, 1, ?) " +
      "ON CONFLICT(username) DO UPDATE SET fails = CASE WHEN ? - last_at > ? THEN 1 ELSE fails + 1 END, last_at = ?"
    ).bind(who, now, now, LOCK_MINUTES * 60000, now).run();
    return page("Wrong username or password.", 401, next);
  }
  await env.DB.prepare("DELETE FROM login_attempts WHERE username = ?").bind(who).run();
  const expires = String(Date.now() + DAYS * 86400000);
  return new Response(null, {
    status: 303,
    headers: {
      Location: new URL(next, url).toString(),
      "Set-Cookie": `fv_gate=${expires}.${await sign(env, expires)}; Path=/; Max-Age=${DAYS * 86400}; HttpOnly; Secure; SameSite=Lax`,
      "Cache-Control": "no-store",
    },
  });
}

export function page(error, status, next = "/") {
  const err = error ? `<div class="err">${error.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c])}</div>` : "";
  const html = `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Forbidden Video</title>
<link rel="icon" href="/icon.png">
<style>
  * { box-sizing: border-box; }
  html, body { margin: 0; min-height: 100vh; color: #eef3e8;
    font: 16px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
    background: radial-gradient(900px 500px at 15% -10%, rgba(123,193,58,.16), transparent 60%), #0a0d08; }
  main { max-width: 420px; margin: 0 auto; padding: 56px 20px; }
  header { text-align: center; margin-bottom: 28px; }
  header img { width: min(300px, 80%); height: auto; }
  header p { color: #7bc13a; letter-spacing: .14em; text-transform: uppercase; font-size: 13px; font-weight: 700; margin: 8px 0 0; }
  form { background: #141a10; border: 1px solid #2a3520; border-radius: 18px; padding: 24px; }
  label { display: block; font-size: 13px; color: #9aa890; margin: 12px 0 6px; }
  input { width: 100%; padding: 12px 14px; border-radius: 12px; border: 1px solid #2a3520; background: #0d110a; color: #eef3e8; font-size: 16px; outline: none; }
  input:focus { border-color: #7bc13a; box-shadow: 0 0 0 3px rgba(123,193,58,.18); }
  button { margin-top: 18px; width: 100%; padding: 13px; border: 0; border-radius: 12px; background: #7bc13a; color: #0a0d08; font-weight: 800; font-size: 16px; cursor: pointer; }
  button:hover { background: #9be05a; }
  .err { color: #e5484d; font-size: 14px; margin-top: 12px; }
</style>
</head>
<body>
<main>
  <header>
    <img src="/logo.png" alt="Forbidden Video">
    <p>Plug in the revolution</p>
  </header>
  <form method="post" action="/gate">
    <input type="hidden" name="next" value="${next === "/owner" ? "/owner" : "/"}">
    <label for="u">Username</label>
    <input id="u" name="username" autocomplete="username" autocapitalize="off" spellcheck="false" required autofocus>
    <label for="p">Password</label>
    <input id="p" name="password" type="password" autocomplete="current-password" required>
    <button type="submit">Enter</button>
    ${err}
  </form>
</main>
</body>
</html>
`;
  return new Response(html, { status, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}
