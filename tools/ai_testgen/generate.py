#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""AI 测试用例生成闭环：接口契约 + 检索历史用例/缺陷 -> GLM 生成 -> 规则校验 -> 报告。

用法（在仓库根目录）：
  python tools/ai_testgen/generate.py --config <llm_config.json> --k 3 --n 2 --out tools/ai_testgen/runs/2026-12-18

llm_config.json 至少包含 api_key / base_url / model（OpenAI 兼容的 chat/completions 端点）；
也可用环境变量 ZHIPU_API_KEY（或 --api-key-env 指定的变量）覆盖 api_key。
不传 --config 且没有环境变量时只做检索预览（不发请求）。
"""
import argparse
import json
import os
import re
import ssl
import sys
import time
import urllib.error
import urllib.request
from collections import Counter
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
import validator as V  # noqa: E402
from retriever import BM25Index  # noqa: E402

CN_TZ = timezone(timedelta(hours=8))
SYS_PROMPT = ("你是一名严谨的接口测试设计工程师。只能依据给定的接口契约与历史用例/缺陷做设计，"
              "不得编造契约里没有的接口、角色或状态码。只输出一个 JSON 数组，不要输出解释文字或 Markdown 代码块。")


def load_kb(kb_dir):
    docs = []
    for name in ("cases.jsonl", "defects.jsonl"):
        p = Path(kb_dir) / name
        if not p.exists():
            continue
        for line in p.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line:
                docs.append(json.loads(line))
    return docs


def load_llm_config(path, env_name, model_override):
    env_key = os.environ.get(env_name) or os.environ.get("ZHIPUAI_API_KEY") or ""
    cfg = {}
    if path:
        cfg = json.loads(Path(path).read_text(encoding="utf-8"))
    key = env_key or cfg.get("api_key") or ""
    return {
        "api_key": key,
        "base_url": cfg.get("base_url") or "https://open.bigmodel.cn/api/paas/v4",
        "model": model_override or cfg.get("model") or "glm-4-flash",
    }


def build_prompt(ep, hits, n, contract):
    lines = ["【接口契约】", json.dumps(ep, ensure_ascii=False, indent=2), "",
             "【状态码含义（仅可用 allowedValues 里的值）】"]
    for v in ep["allowedValues"]:
        if ep["kind"] == "json":
            lines.append("  %d：%s" % (v, contract.get("businessCodes", {}).get(str(v), "")))
        else:
            lines.append("  %d：HTTP 状态码（页面）" % v)
    lines += ["", "【历史用例/缺陷（检索 Top%d）】" % len(hits)]
    for h in hits:
        d = h["doc"]
        lines.append("[%s] %s" % (d["id"], d.get("text") or d.get("title")))
    lines += [
        "",
        "【要求】",
        "1. 为该接口生成 %d 条互不重复的测试用例，优先覆盖正常路径与高风险异常（权限/越权、参数非法、状态机终态、重复提交）。" % n,
        "2. 每条用例必须包含 8 个字段：title(中文标题，至少4字)、method、path、role、request(对象，如 {\"query\": {...}, \"form\": {...}})、"
        "expectedStatus(整数，必须属于 allowedValues)、assertions(字符串数组，至少1条可验证断言，合计不少于8字)、"
        "basedOn(字符串数组，只能引用上面【历史用例/缺陷】里出现过的编号，如 API-12、DEF-01)。",
        "3. method 与 path 必须与契约完全一致；role 必须属于 roles：" + ", ".join(ep["roles"]) + "。",
        "4. 只输出 JSON 数组。",
    ]
    return "\n".join(lines)


def call_llm(cfg, sys_prompt, user_prompt, timeout):
    url = cfg["base_url"].rstrip("/") + "/chat/completions"
    payload = {
        "model": cfg["model"],
        "messages": [{"role": "system", "content": sys_prompt}, {"role": "user", "content": user_prompt}],
        "temperature": 0.2,
        "stream": False,
    }
    req = urllib.request.Request(
        url, data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json", "Authorization": "Bearer " + cfg["api_key"]})
    try:
        import certifi  # 本机 Python 默认 CA 可能不完整，优先用 certifi 证书包
        ctx = ssl.create_default_context(cafile=certifi.where())
    except Exception:
        ctx = ssl.create_default_context()
    try:
        with urllib.request.urlopen(req, timeout=timeout, context=ctx) as resp:
            body = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:300]
        raise RuntimeError("HTTP %s: %s" % (e.code, detail))
    except Exception as e:  # 网络/超时
        raise RuntimeError("%s: %s" % (type(e).__name__, e))
    content = body["choices"][0]["message"]["content"]
    usage = body.get("usage") or {}
    return content, usage


def parse_json_array(text):
    raw = (text or "").strip()
    raw = re.sub(r"^```(?:json)?\s*", "", raw, flags=re.I)
    raw = re.sub(r"\s*```$", "", raw)
    try:
        obj = json.loads(raw)
    except ValueError:
        i, j = raw.find("["), raw.rfind("]")
        if i < 0 or j <= i:
            raise ValueError("响应不是 JSON 数组")
        obj = json.loads(raw[i:j + 1])
    if isinstance(obj, dict):
        obj = obj.get("cases") or obj.get("testCases") or []
    if not isinstance(obj, list):
        raise ValueError("响应不是 JSON 数组")
    return obj


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--contract", default=str(ROOT / "contract.json"))
    ap.add_argument("--kb", default=str(ROOT / "kb"))
    ap.add_argument("--out", default=str(ROOT / "runs" / datetime.now(CN_TZ).strftime("%Y-%m-%d")))
    ap.add_argument("--config", default=os.environ.get("AI_TESTGEN_CONFIG", ""))
    ap.add_argument("--api-key-env", default="ZHIPU_API_KEY")
    ap.add_argument("--model", default="")
    ap.add_argument("--k", type=int, default=3)
    ap.add_argument("--n", type=int, default=2)
    ap.add_argument("--only", default="", help="只跑指定接口编号，如 EP-11,EP-14")
    ap.add_argument("--timeout", type=int, default=90)
    args = ap.parse_args()

    contract = V.load_contract(args.contract)
    docs = load_kb(args.kb)
    index = BM25Index(docs)
    cfg = load_llm_config(args.config, args.api_key_env, args.model)
    only = {s.strip() for s in args.only.split(",") if s.strip()}
    eps = [e for e in contract["endpoints"] if not only or e["id"] in only]
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    if not cfg["api_key"]:
        # 无密钥：只打印检索预览，不发网络请求
        for ep in eps:
            print("=" * 60)
            print(ep["id"], ep["method"], ep["path"])
            print(build_prompt(ep, index.search(ep["behavior"], args.k), args.n, contract)[:1500])
        print("（未配置 api_key，仅检索预览，未调用大模型）")
        return 2

    started = datetime.now(CN_TZ)
    all_rows = []
    ep_rows = []
    usage_total = {"prompt_tokens": 0, "completion_tokens": 0, "total_tokens": 0}
    for ep in eps:
        t0 = time.time()
        hits = index.search(ep["title"] + " " + ep["behavior"] + " " + ep["path"], args.k)
        retrieved_ids = {h["doc"]["id"] for h in hits}
        prompt = build_prompt(ep, hits, args.n, contract)
        row = {"id": ep["id"], "title": ep["title"], "method": ep["method"], "path": ep["path"],
               "retrieved": [h["doc"]["id"] for h in hits], "generated": 0, "valid": 0,
               "reasons": {}, "error": None, "usage": {}}
        cases = []
        try:
            content, usage = call_llm(cfg, SYS_PROMPT, prompt, args.timeout)
            for k in usage_total:
                usage_total[k] += int(usage.get(k, 0) or 0)
            row["usage"] = usage
            cases = parse_json_array(content)
        except Exception as e:  # 单接口失败不中断全批
            row["error"] = str(e)[:400]
        seen = set()
        res_list = []
        for i, c in enumerate(cases, 1):
            ok, reasons, _ = V.validate_case(c, contract, retrieved_ids, seen)
            res_list.append({"ok": ok, "reasons": reasons})
            title = c.get("title") if isinstance(c, dict) else "非对象"
            all_rows.append({"endpoint": ep["id"], "index": i, "valid": ok, "reasons": reasons,
                             "case": c, "basedOnRetrieved": sorted(retrieved_ids)})
            if ok:
                row["valid"] += 1
        row["generated"] = len(cases)
        row["reasons"] = dict(Counter(r for item in res_list for r in item["reasons"]))
        row["seconds"] = round(time.time() - t0, 1)
        ep_rows.append(row)
        print("%s %s %-24s 生成=%d 合法=%d 用时=%.1fs %s" % (
            ep["id"], ep["method"], ep["path"], row["generated"], row["valid"], row["seconds"],
            ("ERROR " + row["error"]) if row["error"] else ""), flush=True)

    summary = V.summarize([{"ok": r["valid"], "reasons": r["reasons"]} for r in all_rows])
    report = {
        "startedAt": started.isoformat(timespec="seconds"),
        "model": cfg["model"],
        "kbSize": len(docs),
        "endpointCount": len(eps),
        "k": args.k, "nPerEndpoint": args.n,
        "usage": usage_total,
        "summary": summary,
        "perEndpoint": ep_rows,
    }
    (out_dir / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    with (out_dir / "generated.jsonl").open("w", encoding="utf-8", newline="\n") as f:
        for r in all_rows:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    with (out_dir / "valid_cases.jsonl").open("w", encoding="utf-8", newline="\n") as f:
        for r in all_rows:
            if r["valid"]:
                f.write(json.dumps(r, ensure_ascii=False) + "\n")

    # Markdown 报告
    md = ["# AI 测试用例生成与校验报告", "",
          "- 生成时间：%s；模型：`%s`；知识库：%d 条（33 条接口用例 + 1 条缺陷记录）；检索 Top-%d；每接口生成 %d 条" % (
              report["startedAt"], report["model"], len(docs), args.k, args.n),
          "- 合计生成 **%d** 条，校验合法 **%d** 条，合法率 **%.1f%%**；与契约状态码冲突 **%d** 条；重复 **%d** 条；引用错误 **%d** 条" % (
              summary["total"], summary["valid"], summary["validRate"] * 100, summary["conflicts"],
              summary["duplicates"], summary["citationErrors"]),
          "- Token 用量：prompt %d / completion %d / total %d" % (
              usage_total["prompt_tokens"], usage_total["completion_tokens"], usage_total["total_tokens"]),
          "", "## 分接口结果", "",
          "| 接口 | 方法 | 路径 | 生成 | 合法 | 失败原因 | 耗时 |", "|---|---|---|---|---|---|---|"]
    for r in ep_rows:
        rs = "无" if not r["reasons"] else "；".join("%s×%d" % (k, v) for k, v in r["reasons"].items())
        if r["error"]:
            rs = "调用失败：" + r["error"][:70]
        md.append("| %s %s | %s | %s | %d | %d | %s | %.1fs |" % (
            r["id"], r["title"], r["method"], r["path"], r["generated"], r["valid"], rs, r["seconds"]))
    md += ["", "## 合法样例", ""]
    for r in all_rows:
        if r["valid"]:
            c = r["case"]
            md.append("- **%s [%s] %s**：`%s %s`，role=%s，expectedStatus=%s，引用 %s。断言：%s" % (
                r["endpoint"], r["endpoint"], c["title"], c["method"], c["path"], c["role"],
                c["expectedStatus"], ",".join(c["basedOn"]), "；".join(c["assertions"])[:120]))
    bad = [r for r in all_rows if not r["valid"]]
    if bad:
        md += ["", "## 被校验器拦截的用例（节选，全部记录在 generated.jsonl）", ""]
        for r in bad[:12]:
            md.append("- [%s] reasons=%s，title=%s" % (
                r["endpoint"], ",".join(r["reasons"]),
                (r["case"].get("title") if isinstance(r["case"], dict) else str(r["case"]))[:60]))
    md += ["", "> 说明：生成结果只是草案，合法项仍需人工补充前置数据与断言后并入 tests/api；本工具不自动修改现有测试。"]

    (out_dir / "report.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    print("SUMMARY", json.dumps(summary, ensure_ascii=False))
    print("REPORT", out_dir / "report.md")
    return 0 if summary["total"] > 0 else 1


if __name__ == "__main__":
    sys.exit(main())
