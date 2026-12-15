// Profile backup for the TV app: every profile and its data (settings, library, watch progress,
// Continue Watching, ...) saved under the account, so signing in on a reset or new TV brings it all
// back. The TV keeps it in sync on its own; each "file" is one of its settings stores.
//
//   GET  /api/backup                     -> {files:[{name, hash, updated_at}]}
//   GET  /api/backup/file?name=NAME      -> {name, hash, updated_at, data}
//   PUT  /api/backup/file  {name, hash, data}   (data is a JSON object, at most ~900 KB)
//   DELETE /api/backup/file?name=NAME
// All need the account's Bearer token. Stored in the D1 table `backups`.

const MAX_BYTES = 900_000;
const MAX_FILES = 400;
const NAME_RE = /^[a-z0-9_]{1,80}$/;

export async function handleBackup(request, env, authUser) {
  const user = await authUser(request, env);
  if (!user) return json({ error: "Please sign in again." }, 401);
  const url = new URL(request.url);
  const m = request.method;

  if (url.pathname === "/api/backup" && m === "GET") {
    const rows = await env.DB.prepare(
      "SELECT name, hash, updated_at FROM backups WHERE user_id = ? ORDER BY name"
    ).bind(user.id).all();
    return json({ files: rows.results || [] });
  }

  if (url.pathname !== "/api/backup/file") return json({ error: "Not found" }, 404);

  if (m === "GET") {
    const name = url.searchParams.get("name") || "";
    if (!NAME_RE.test(name)) return json({ error: "Bad name" }, 400);
    const row = await env.DB.prepare(
      "SELECT name, hash, updated_at, data FROM backups WHERE user_id = ? AND name = ?"
    ).bind(user.id, name).first();
    if (!row) return json({ error: "Not found" }, 404);
    let data = {};
    try { data = JSON.parse(row.data); } catch {}
    return json({ name: row.name, hash: row.hash, updated_at: row.updated_at, data });
  }

  if (m === "PUT") {
    let body;
    try { body = await request.json(); } catch { return json({ error: "Bad request" }, 400); }
    const name = String((body && body.name) || "");
    const hash = String((body && body.hash) || "").slice(0, 128);
    if (!NAME_RE.test(name) || !hash) return json({ error: "Bad name" }, 400);
    if (!body.data || typeof body.data !== "object") return json({ error: "Bad data" }, 400);
    const data = JSON.stringify(body.data);
    if (data.length > MAX_BYTES) return json({ error: "Too big" }, 413);
    const existing = await env.DB.prepare("SELECT COUNT(*) AS n FROM backups WHERE user_id = ?").bind(user.id).first();
    const now = Date.now();
    const exists = await env.DB.prepare("SELECT 1 AS x FROM backups WHERE user_id = ? AND name = ?").bind(user.id, name).first();
    if (!exists && existing && existing.n >= MAX_FILES) return json({ error: "Too many files" }, 413);
    // The profile list's earlier versions are kept (last 30), so an overwrite can be undone.
    if (name === "profiles") {
      try {
        await env.DB.prepare(
          "INSERT INTO backups_history (user_id, name, hash, data, updated_at, saved_at) " +
          "SELECT user_id, name, hash, data, updated_at, ? FROM backups WHERE user_id = ? AND name = ? AND hash != ?"
        ).bind(now, user.id, name, hash).run();
        await env.DB.prepare(
          "DELETE FROM backups_history WHERE user_id = ? AND name = ? AND saved_at NOT IN " +
          "(SELECT saved_at FROM backups_history WHERE user_id = ? AND name = ? ORDER BY saved_at DESC LIMIT 30)"
        ).bind(user.id, name, user.id, name).run();
      } catch {}
    }
    await env.DB.prepare(
      "INSERT INTO backups (user_id, name, hash, data, updated_at) VALUES (?, ?, ?, ?, ?) " +
      "ON CONFLICT(user_id, name) DO UPDATE SET hash = excluded.hash, data = excluded.data, updated_at = excluded.updated_at"
    ).bind(user.id, name, hash, data, now).run();
    return json({ ok: true, updated_at: now });
  }

  if (m === "DELETE") {
    const name = url.searchParams.get("name") || "";
    if (!NAME_RE.test(name)) return json({ error: "Bad name" }, 400);
    await env.DB.prepare("DELETE FROM backups WHERE user_id = ? AND name = ?").bind(user.id, name).run();
    return json({ ok: true });
  }

  return json({ error: "Not found" }, 404);
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}
