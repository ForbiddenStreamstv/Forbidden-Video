"""Checks every website catalog x genre x kids age and prints which ones come back empty.

Run by .github/workflows/kids-audit.yml (manual). Also warms the website's catalog cache.
"""
import concurrent.futures as cf
import json
import sys
import time
import urllib.request

SITE = sys.argv[1].rstrip("/") if len(sys.argv) > 1 else "https://forbiddentv.com"
# None = a grown-up profile (no age limit); the rest are the kids age groups.
AGES = [None, 3, 5, 8, 11]


def get(url, tries=4):
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "ForbiddenVideo-audit/1.0", "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except Exception as e:
            if i == tries - 1:
                print(f"failed {url}: {e}", file=sys.stderr)
            time.sleep(2 + 3 * i)
    return None


def count(type_, cid, genre, age):
    extra = "&".join(x for x in [f"genre={genre}" if genre else "", f"age={age}" if age is not None else ""] if x)
    if not extra:
        extra = "skip=0"
    url = f"{SITE}/catalogs/catalog/{type_}/{cid}/{extra}.json"
    # A cold list may need a few calls before the first page is complete.
    best = 0
    for _ in range(4):
        data = get(url)
        n = len((data or {}).get("metas", []))
        best = max(best, n)
        if n >= 20:
            break
        time.sleep(1)
    return best


manifest = get(f"{SITE}/catalogs/manifest.json")
catalogs = [(c["type"], c["id"], c["name"], c["extra"][0]["options"]) for c in manifest["catalogs"]]
for t in ("movie", "series"):
    opts = next(c[3] for c in catalogs if c[0] == t)
    catalogs.append((t, f"fv-popular-{t}", "Popular (kids fallback)", opts))
    catalogs.append((t, f"fv-top-{t}", "Top rated (kids fallback)", opts))

jobs = [(t, cid, name, g, age) for (t, cid, name, opts) in catalogs for age in AGES for g in [""] + opts]
print(f"{len(jobs)} checks", flush=True)
results = {}
with cf.ThreadPoolExecutor(max_workers=12) as pool:
    futs = {pool.submit(count, t, cid, g, age): (t, cid, name, g, age) for (t, cid, name, g, age) in jobs}
    for f in cf.as_completed(futs):
        results[futs[f]] = f.result()

print("\n=== Catalog with no genre picked (titles on first page) ===")
for (t, cid, name, opts) in catalogs:
    row = [str(results[(t, cid, name, "", a)]) for a in AGES]
    print(f"{t:6} {name:28} " + " ".join(f"{'adult' if a is None else 'age' + str(a)}:{n:>2}" for a, n in zip(AGES, row)))

print("\n=== Empty (0 titles) catalog + genre + age ===")
empty = {}
for (t, cid, name, g, age), n in sorted(results.items(), key=str):
    if n == 0:
        empty.setdefault((t, name, g or "(none)"), []).append("adult" if age is None else age)
for (t, name, g), ages in sorted(empty.items(), key=str):
    print(f"{t:6} {name:28} {g:12} ages {ages}")

print("\n=== Thin (1-5 titles) ===")
for (t, cid, name, g, age), n in sorted(results.items(), key=str):
    if 0 < n <= 5:
        print(f"{t:6} {name:28} {g or '(none)':12} age {age}: {n}")

print("\n=== For KidsSiteCatalogs.EMPTY_FOR_AGES ===")
for (t, cid, name, opts) in catalogs:
    for g in opts:
        ages = [a for a in AGES if a is not None and results[(t, cid, name, g, a)] == 0]
        if ages:
            print(f'        "{cid}|{g}" to setOf({", ".join(map(str, ages))}),')

json.dump({f"{t}|{cid}|{g}|{a}": n for (t, cid, name, g, a), n in results.items()}, open("kids_audit.json", "w"))
