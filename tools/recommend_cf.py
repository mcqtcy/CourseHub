# -*- coding: utf-8 -*-
"""Item-based collaborative filtering on CourseHub enrollment records.

Reads t_sc from sql/course_sys.sql with the standard library only, so it runs
on any machine with Python 3 and needs neither MySQL nor third-party packages.

Evaluation: leave-one-out over students with at least two enrollments. Each
held-out course is the ground truth; candidates are all courses except the
ones kept in training. A popularity baseline is computed on the same splits.

Usage:
    python tools/recommend_cf.py            # metrics + top-3 sample
    python tools/recommend_cf.py --json     # metrics as JSON
"""
import json
import math
import os
import re
import sys
from collections import defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SQL = os.path.join(ROOT, "sql", "course_sys.sql")
ALPHA = 1.0  # shrinkage: suppresses co-occurrence from a single student


def load_records():
    with open(SQL, encoding="utf-8") as f:
        text = f.read()
    m = re.search(r"INSERT\s+INTO\s+t_sc\s*\(([^)]*)\)\s*VALUES\s*(.*?);", text, re.I | re.S)
    if not m:
        raise SystemExit("t_sc seed data not found in " + SQL)
    rows = re.findall(r"\(\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)", m.group(2))
    return [(int(sid), int(cid)) for sid, cid, _ in rows]


def build_model(user_items):
    item_users = defaultdict(set)
    for uid, items in user_items.items():
        for i in items:
            item_users[i].add(uid)
    sizes = {i: len(us) for i, us in item_users.items()}
    cooccur = defaultdict(int)
    for uid, items in user_items.items():
        ordered = sorted(items)
        for a in range(len(ordered)):
            for b in range(a + 1, len(ordered)):
                cooccur[(ordered[a], ordered[b])] += 1
                cooccur[(ordered[b], ordered[a])] += 1

    def sim(i, j):
        if i == j:
            return 1.0
        return cooccur[(i, j)] / (math.sqrt(sizes[i] * sizes[j]) + ALPHA)

    return sim, sizes, item_users


def popularity(all_records):
    counts = defaultdict(int)
    for _, cid in all_records:
        counts[cid] += 1
    return counts


def rank_cf(seed, candidates, sim, counts):
    """Score candidates by weighted similarity to the seed; fall back to popularity."""
    scores = {}
    for cand in candidates:
        scores[cand] = sum(sim(s, cand) for s in seed)
    if not any(v > 0 for v in scores.values()):
        return sorted(candidates, key=lambda c: (-counts[c], c))  # cold start
    return sorted(candidates, key=lambda c: (-scores[c], -counts[c], c))


def rank_pop(candidates, counts):
    return sorted(candidates, key=lambda c: (-counts[c], c))


def evaluate(records):
    user_items = defaultdict(set)
    for sid, cid in records:
        user_items[sid].add(cid)
    all_items = sorted({cid for _, cid in records})
    sim, sizes, _ = build_model(user_items)
    counts = popularity(records)

    tot = {"cf": [0, 0, 0.0], "pop": [0, 0, 0.0]}  # hit@1, hit@2, mrr
    n = 0
    cold = 0
    candidate_sizes = []
    for uid, items in user_items.items():
        if len(items) < 2:
            continue  # no leave-one-out possible
        for hold in sorted(items):
            train = items - {hold}
            candidates = [c for c in all_items if c not in train]
            if not candidates:
                continue
            n += 1
            candidate_sizes.append(len(candidates))
            if not any(sim(s, c) > 0 for s in train for c in candidates):
                cold += 1
            for key, ranked in (("cf", rank_cf(train, candidates, sim, counts)),
                                ("pop", rank_pop(candidates, counts))):
                pos = ranked.index(hold) + 1
                tot[key][0] += int(pos <= 1)
                tot[key][1] += int(pos <= 2)
                tot[key][2] += 1.0 / pos

    result = {
        "students": len(user_items),
        "enrollments": len(records),
        "courses": len(all_items),
        "loo_samples": n,
        "cold_start_fallbacks": cold,
        "metrics": {},
    }
    for key, (h1, h2, mrr) in tot.items():
        result["metrics"][key] = {
            "hit_at_1": round(h1 / n, 4),
            "hit_at_2": round(h2 / n, 4),
            "mrr": round(mrr / n, 4),
        }
    result["metrics"]["random@1"] = round(1 / (sum(candidate_sizes) / len(candidate_sizes)), 4)
    result["similarity"] = [
        {"pair": [a, b], "co_selected": sum(1 for its in user_items.values() if a in its and b in its),
         "sim": round(sim(a, b), 4)}
        for idx, a in enumerate(all_items) for b in all_items[idx + 1:]
    ]

    sample_uid = sorted(u for u, its in user_items.items() if len(its) >= 2)[0]
    held = sorted(user_items[sample_uid])[-1]
    seed = user_items[sample_uid] - {held}
    candidates = [c for c in all_items if c not in seed]
    result["sample"] = {
        "student": sample_uid,
        "kept": sorted(seed),
        "held_out": held,
        "cf_top3": rank_cf(seed, candidates, sim, counts)[:3],
        "pop_top3": rank_pop(candidates, counts)[:3],
    }
    return result


def main():
    result = evaluate(load_records())
    if "--json" in sys.argv:
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return
    m = result["metrics"]
    print("enrollments=%d  students=%d  courses=%d  loo=%d  cold_start=%d" % (
        result["enrollments"], result["students"], result["courses"],
        result["loo_samples"], result["cold_start_fallbacks"]))
    for key in ("cf", "pop"):
        v = m[key]
        print("%-3s hit@1=%.1f%%  hit@2=%.1f%%  MRR=%.3f" % (
            key, v["hit_at_1"] * 100, v["hit_at_2"] * 100, v["mrr"]))
    print("rand hit@1=%.1f%%" % (m["random@1"] * 100))
    print("similarity:", ", ".join(
        "%d-%d:%.3f(%d)" % (r["pair"][0], r["pair"][1], r["sim"], r["co_selected"])
        for r in result["similarity"]))
    s = result["sample"]
    print("sample student %d kept=%s held_out=%d cf_top3=%s pop_top3=%s" % (
        s["student"], s["kept"], s["held_out"], s["cf_top3"], s["pop_top3"]))


if __name__ == "__main__":
    main()
