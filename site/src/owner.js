// Owner page at /owner (behind the master login): give each account 1, 3, 6 or 12 months, or Unlimited,
// or delete an account with everything that belongs to it.
// users.paid_until: NULL = never turned on (new accounts), -1 = Unlimited, otherwise the end time in ms.
// An account without time left still signs in on the website, but the TV and phone apps can't
// sign in and their calls are refused with the "renew" message (the TV shows the renew QR code).
import { passed, page as gatePage } from "./gate.js";

const RENEW = "Your account ran out. Scan the QR code to renew.";
const MONTHS = { "1m": 1, "3m": 3, "6m": 6, "12m": 12 };

export function planActive(paidUntil) {
  return paidUntil === -1 || (typeof paidUntil === "number" && paidUntil > Date.now());
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

async function sha256Hex(text) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(d)].map((x) => x.toString(16).padStart(2, "0")).join("");
}

// App calls (signed in, not from the website) for an account with no time left get the renew message.
export async function planBlocked(request, env) {
  const h = request.headers.get("Authorization") || "";
  if (!h.startsWith("Bearer ") || request.headers.get("X-FV-Client") === "web") return null;
  const token = h.slice(7).trim();
  if (!token) return null;
  const u = await env.DB.prepare(
    "SELECT u.disabled, u.paid_until FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ?"
  ).bind(await sha256Hex(token)).first();
  if (!u || (!u.disabled && planActive(u.paid_until))) return null;
  return json({ error: RENEW, code: "renew" }, 401);
}

export async function owner(request, env, url) {
  if (!(await passed(request, env))) {
    if (url.pathname === "/owner") return gatePage("", 200, "/owner");
    return json({ error: "Enter the master login again." }, 401);
  }
  if (url.pathname === "/owner" && request.method === "GET") return ownerPage();
  if (url.pathname === "/owner/api/users" && request.method === "GET") {
    const rows = await env.DB.prepare(
      "SELECT id, username, created_at, paid_until, (SELECT MAX(created_at) FROM sessions s WHERE s.user_id = users.id) AS last_seen FROM users ORDER BY id DESC"
    ).all();
    return json({ now: Date.now(), users: rows.results || [] });
  }
  if (url.pathname === "/owner/api/plan" && request.method === "POST") {
    // A custom header that other sites can't send without permission.
    if (request.headers.get("X-FV-Owner") !== "1") return json({ error: "Not allowed." }, 403);
    let body = {};
    try { body = await request.json(); } catch {}
    const id = Number(body.id);
    const plan = String(body.plan || "");
    const row = await env.DB.prepare("SELECT paid_until FROM users WHERE id = ?").bind(id).first();
    if (!row) return json({ error: "That account doesn't exist." }, 404);
    let until;
    if (plan === "unlimited") until = -1;
    else if (plan === "stop") until = 0;
    else if (MONTHS[plan]) {
      // Time left is kept: renewing early adds the months on after the current end.
      const start = typeof row.paid_until === "number" && row.paid_until > Date.now() ? row.paid_until : Date.now();
      const d = new Date(start);
      d.setUTCMonth(d.getUTCMonth() + MONTHS[plan]);
      until = d.getTime();
    } else return json({ error: "Unknown plan." }, 400);
    await env.DB.prepare("UPDATE users SET paid_until = ?, disabled = 0 WHERE id = ?").bind(until, id).run();
    return json({ ok: true, id, paid_until: until });
  }
  if (url.pathname === "/owner/api/delete" && request.method === "POST") {
    if (request.headers.get("X-FV-Owner") !== "1") return json({ error: "Not allowed." }, 403);
    let body = {};
    try { body = await request.json(); } catch {}
    const id = Number(body.id);
    const row = await env.DB.prepare("SELECT username FROM users WHERE id = ?").bind(id).first();
    if (!row) return json({ error: "That account doesn't exist." }, 404);
    // Everything that belongs to the account. A table this setup doesn't have is skipped.
    const steps = [
      ["DELETE FROM sessions WHERE user_id = ?", [id]],
      ["DELETE FROM addons WHERE user_id = ?", [id]],
      ["DELETE FROM backups WHERE user_id = ?", [id]],
      ["DELETE FROM backups_history WHERE user_id = ?", [id]],
      ["DELETE FROM friends WHERE user_a = ? OR user_b = ?", [id, id]],
      ["DELETE FROM recommendations WHERE from_user = ? OR to_user = ?", [id, id]],
      ["DELETE FROM friend_nicknames WHERE user_id = ? OR friend_id = ?", [id, id]],
      ["DELETE FROM login_attempts WHERE username = ?", [row.username]],
    ];
    for (const [sql, args] of steps) {
      try { await env.DB.prepare(sql).bind(...args).run(); } catch {}
    }
    await env.DB.prepare("DELETE FROM users WHERE id = ?").bind(id).run();
    return json({ ok: true, id });
  }
  return json({ error: "Not found" }, 404);
}

function ownerPage() {
  const html = `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex">
<title>Forbidden Video — Owner</title>
<link rel="icon" href="/icon.png">
<style>
  * { box-sizing: border-box; }
  html, body { margin: 0; min-height: 100vh; color: #eef3e8; background: #0a0d08;
    font: 15px/1.5 system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; }
  main { max-width: 900px; margin: 0 auto; padding: 28px 16px 60px; }
  header { display: flex; align-items: center; gap: 14px; margin-bottom: 18px; }
  header img { height: 34px; }
  h1 { font-size: 20px; margin: 0; }
  .sub { color: #9aa890; font-size: 14px; margin: 0 0 16px; }
  input[type=search] { width: 100%; padding: 11px 14px; border-radius: 12px; border: 1px solid #2a3520; background: #0d110a;
    color: #eef3e8; font-size: 15px; outline: none; margin-bottom: 14px; }
  input[type=search]:focus { border-color: #7bc13a; }
  .user { background: #141a10; border: 1px solid #2a3520; border-radius: 16px; padding: 14px 16px; margin-bottom: 10px; }
  .top { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
  .name { font-weight: 700; font-size: 16px; }
  .meta { color: #9aa890; font-size: 13px; width: 100%; }
  .status { margin-left: auto; padding: 3px 12px; border-radius: 999px; font-size: 13px; font-weight: 700; }
  .on { background: rgba(123,193,58,.16); color: #9be05a; }
  .unl { background: rgba(30,136,229,.18); color: #7cc0ff; }
  .off { background: rgba(229,72,77,.16); color: #ff8a8d; }
  .btns { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 12px; }
  .btns button { padding: 8px 14px; border-radius: 10px; border: 1px solid #2a3520; background: #1a2214; color: #eef3e8;
    font-weight: 700; font-size: 14px; cursor: pointer; }
  .btns button:hover { border-color: #7bc13a; color: #9be05a; }
  .btns button.stop:hover { border-color: #e5484d; color: #ff8a8d; }
  .btns button.del { margin-left: auto; border-color: rgba(229,72,77,.45); color: #ff8a8d; background: transparent; }
  .btns button.del:hover { border-color: #e5484d; background: rgba(229,72,77,.12); color: #ff8a8d; }
  .btns button:disabled { opacity: .5; cursor: default; }
  .msg { min-height: 20px; font-size: 13px; color: #9be05a; margin-top: 6px; }
  .msg.err { color: #ff8a8d; }
  .empty { color: #9aa890; text-align: center; padding: 30px; }
</style>
</head>
<body>
<main>
  <header><img src="/logo.png" alt="Forbidden Video"><h1>Owner · Accounts</h1></header>
  <p class="sub">Give an account time and its TV and phone apps work until it runs out. Adding months while time is left adds them on after the current end.</p>
  <input type="search" id="q" placeholder="Search usernames" autocomplete="off" spellcheck="false">
  <div id="list"><div class="empty">Loading…</div></div>
</main>
<script>
(() => {
  const PLANS = [["1m", "1 month"], ["3m", "3 months"], ["6m", "6 months"], ["12m", "12 months"], ["unlimited", "Unlimited"], ["stop", "Stop"]];
  let users = [];
  const day = (ms) => new Date(ms).toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" });

  function status(u) {
    if (u.paid_until === -1) return ["Unlimited", "unl"];
    if (typeof u.paid_until === "number" && u.paid_until > Date.now()) {
      const days = Math.ceil((u.paid_until - Date.now()) / 86400000);
      return ["Until " + day(u.paid_until) + " · " + days + (days === 1 ? " day" : " days") + " left", "on"];
    }
    if (u.paid_until == null) return ["Not turned on", "off"];
    return ["Ran out" + (u.paid_until > 0 ? " " + day(u.paid_until) : ""), "off"];
  }

  function render() {
    const q = document.getElementById("q").value.trim().toLowerCase();
    const list = document.getElementById("list");
    list.textContent = "";
    const shown = users.filter((u) => !q || u.username.includes(q));
    if (!shown.length) {
      const e = document.createElement("div"); e.className = "empty";
      e.textContent = users.length ? "No usernames match." : "No accounts yet.";
      list.append(e); return;
    }
    shown.forEach((u) => {
      const card = document.createElement("div"); card.className = "user";
      const top = document.createElement("div"); top.className = "top";
      const name = document.createElement("span"); name.className = "name"; name.textContent = u.username;
      const [text, cls] = status(u);
      const st = document.createElement("span"); st.className = "status " + cls; st.textContent = text;
      const meta = document.createElement("div"); meta.className = "meta";
      meta.textContent = "Joined " + day(u.created_at) + (u.last_seen ? " · last signed in " + day(u.last_seen) : " · never signed in on a device");
      top.append(name, st, meta);
      const btns = document.createElement("div"); btns.className = "btns";
      const msg = document.createElement("div"); msg.className = "msg";
      PLANS.forEach(([plan, label]) => {
        const b = document.createElement("button"); b.textContent = label;
        if (plan === "stop") b.className = "stop";
        b.addEventListener("click", async () => {
          if (plan === "stop" && !confirm("Stop " + u.username + " now? Their TV and phone apps stop working until you give them time again.")) return;
          btns.querySelectorAll("button").forEach((x) => (x.disabled = true));
          msg.className = "msg"; msg.textContent = "Saving…";
          try {
            const r = await fetch("/owner/api/plan", { method: "POST", headers: { "Content-Type": "application/json", "X-FV-Owner": "1" }, body: JSON.stringify({ id: u.id, plan }) });
            const d = await r.json().catch(() => ({}));
            if (r.status === 401) { location.reload(); return; }
            if (!r.ok) throw new Error(d.error || "Something went wrong.");
            u.paid_until = d.paid_until;
            render();
          } catch (err) {
            msg.className = "msg err"; msg.textContent = err.message;
            btns.querySelectorAll("button").forEach((x) => (x.disabled = false));
          }
        });
        btns.append(b);
      });
      const del = document.createElement("button"); del.textContent = "Delete account"; del.className = "del";
      del.addEventListener("click", async () => {
        const typed = prompt("Delete " + u.username + " for good? This removes the account with its addons, saved profiles and friends, and can't be undone. Type the username to confirm:");
        if (typed === null) return;
        if (typed.trim().toLowerCase() !== u.username) {
          msg.className = "msg err"; msg.textContent = "The username didn't match, so nothing was deleted.";
          return;
        }
        btns.querySelectorAll("button").forEach((x) => (x.disabled = true));
        msg.className = "msg"; msg.textContent = "Deleting…";
        try {
          const r = await fetch("/owner/api/delete", { method: "POST", headers: { "Content-Type": "application/json", "X-FV-Owner": "1" }, body: JSON.stringify({ id: u.id }) });
          const d = await r.json().catch(() => ({}));
          if (r.status === 401) { location.reload(); return; }
          if (!r.ok) throw new Error(d.error || "Something went wrong.");
          users = users.filter((x) => x.id !== u.id);
          render();
        } catch (err) {
          msg.className = "msg err"; msg.textContent = err.message;
          btns.querySelectorAll("button").forEach((x) => (x.disabled = false));
        }
      });
      btns.append(del);
      card.append(top, btns, msg);
      list.append(card);
    });
  }

  document.getElementById("q").addEventListener("input", render);
  fetch("/owner/api/users").then((r) => {
    if (r.status === 401) { location.reload(); throw new Error("signed out"); }
    return r.json();
  }).then((d) => { users = d.users || []; render(); }).catch(() => {});
})();
</script>
</body>
</html>
`;
  return new Response(html, { headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
}
