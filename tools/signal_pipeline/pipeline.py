#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""车载信号数据分层与调度小流水线（纯标准库 + SQLite，无第三方依赖、无网络）。

模拟「秒级/10 秒级信号原始数据 → 清洗明细 → 分钟特征中间表 → 算法结果表」四层，
配一个带依赖、重试、幂等与监控告警的小调度器，用于演示数据表设计与调度运维的完整闭环：

    ods_ingest ──▶ dwd_clean ──▶ dws_feature ──▶ ads_score ──▶ 巡检告警
    (原始层)       (清洗+拒绝)     (分钟特征)       (算法结果)

用法（仓库根目录）：
  python tools/signal_pipeline/pipeline.py run \
      --out tools/signal_pipeline/reports/2026-12-19_report.md \
      --json tools/signal_pipeline/reports/2026-12-19_report.json
  # 注入故障演示重试/告警：--fail-plan dwd_clean:2（前 2 次失败后第 3 次成功）
  # 数据默认落在 tools/signal_pipeline/data/signal_lab.sqlite（已 gitignore）
"""
import argparse
import json
import os
import random
import sqlite3
import sys
import time
from collections import Counter
from datetime import datetime, timezone, timedelta

CN_TZ = timezone(timedelta(hours=8))
DEFAULT_DB = os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "signal_lab.sqlite")

# 信号规格：范围外判 out_of_range；超过 anomaly_high 记异常并在算法层告警
SIGNALS = {
    "vehicle_speed": {"unit": "km/h", "min": 0, "max": 250, "anomaly_high": 180, "base": 62, "jitter": 18},
    "battery_temp":  {"unit": "℃",  "min": -40, "max": 85, "anomaly_high": 60, "base": 34, "jitter": 7},
    "motor_rpm":     {"unit": "rpm", "min": 0, "max": 12000, "anomaly_high": 9000, "base": 2600, "jitter": 900},
}

SCHEMA = """
CREATE TABLE IF NOT EXISTS t_pipeline_batch (
  batch_id TEXT PRIMARY KEY, created_at TEXT, status TEXT,
  devices INTEGER, minutes INTEGER, interval_sec INTEGER, rows_raw INTEGER
);
CREATE TABLE IF NOT EXISTS t_ods_signal_raw (
  raw_id INTEGER PRIMARY KEY AUTOINCREMENT,
  batch_id TEXT NOT NULL, device_id TEXT NOT NULL, signal TEXT NOT NULL,
  ts TEXT NOT NULL, value REAL, ingested_at TEXT
);
CREATE TABLE IF NOT EXISTS t_dwd_signal_clean (
  batch_id TEXT NOT NULL, device_id TEXT NOT NULL, signal TEXT NOT NULL,
  ts TEXT NOT NULL, value REAL NOT NULL, quality TEXT NOT NULL,
  PRIMARY KEY (batch_id, device_id, signal, ts)
);
CREATE TABLE IF NOT EXISTS t_dwd_signal_reject (
  batch_id TEXT NOT NULL, device_id TEXT NOT NULL, signal TEXT NOT NULL,
  ts TEXT NOT NULL, value TEXT, reason TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS t_dws_signal_1min (
  batch_id TEXT NOT NULL, device_id TEXT NOT NULL, signal TEXT NOT NULL,
  minute TEXT NOT NULL, avg_value REAL, max_value REAL, min_value REAL,
  sample_count INTEGER, missing_count INTEGER, anomaly_count INTEGER,
  PRIMARY KEY (batch_id, device_id, signal, minute)
);
CREATE TABLE IF NOT EXISTS t_ads_signal_algo (
  batch_id TEXT NOT NULL, device_id TEXT NOT NULL, signal TEXT NOT NULL,
  minute TEXT NOT NULL, max_value REAL, mean_value REAL, missing_count INTEGER,
  anomaly_flag INTEGER NOT NULL, alert_level TEXT NOT NULL, computed_at TEXT,
  PRIMARY KEY (batch_id, device_id, signal, minute)
);
CREATE TABLE IF NOT EXISTS t_job_run (
  run_id INTEGER PRIMARY KEY AUTOINCREMENT,
  batch_id TEXT NOT NULL, job_name TEXT NOT NULL, attempt INTEGER NOT NULL,
  status TEXT NOT NULL, rows_in INTEGER DEFAULT 0, rows_out INTEGER DEFAULT 0,
  rows_reject INTEGER DEFAULT 0, cost_ms INTEGER DEFAULT 0, note TEXT, created_at TEXT
);
CREATE TABLE IF NOT EXISTS t_monitor_alert (
  alert_id INTEGER PRIMARY KEY AUTOINCREMENT,
  batch_id TEXT NOT NULL, job_name TEXT NOT NULL, level TEXT NOT NULL,
  message TEXT NOT NULL, created_at TEXT NOT NULL
);
"""


def _now():
    return datetime.now(CN_TZ).strftime("%Y-%m-%d %H:%M:%S")


def _minute(ts):
    return ts[:16]  # 'YYYY-MM-DD HH:MM'


def connect(db_path):
    parent = os.path.dirname(os.path.abspath(db_path))
    os.makedirs(parent, exist_ok=True)
    conn = sqlite3.connect(db_path, timeout=30)
    conn.row_factory = sqlite3.Row
    conn.executescript(SCHEMA)
    return conn


# ---------------------------------------------------------------- 生成（模拟秒级/10 秒级信号）
def generate_raw(devices=6, minutes=10, interval_sec=10, seed=42, batch_id="B-2026-12-19"):
    """确定性生成原始信号，并注入缺口 ~3%、越界值 ~1%、重复行 ~0.5%、高温异常 ~1.5%。"""
    rng = random.Random(seed)
    base_ts = datetime(2026, 12, 19, 8, 0, 0)
    per_min = 60 // interval_sec
    rows = []
    total = 0
    for d in range(1, devices + 1):
        dev = "DEV-%03d" % d
        for sig, spec in SIGNALS.items():
            for m in range(minutes):
                for k in range(per_min):
                    total += 1
                    if rng.random() < 0.03:          # 缺口：采样缺失
                        continue
                    ts = (base_ts + timedelta(minutes=m, seconds=k * interval_sec)).strftime("%Y-%m-%d %H:%M:%S")
                    val = spec["base"] + rng.uniform(-spec["jitter"], spec["jitter"])
                    r = rng.random()
                    if r < 0.01:                      # 越界值：清洗层拒绝
                        val = spec["max"] * 1.4 + 5
                    elif sig == "battery_temp" and r < 0.026:   # 高温：合法范围但触发异常
                        val = spec["anomaly_high"] + rng.uniform(4, 14)
                    val = round(val, 2)
                    rows.append({"device_id": dev, "signal": sig, "ts": ts, "value": val})
                    if rng.random() < 0.005:          # 重复上报：ODS 保留两条，DWD 去重
                        rows.append({"device_id": dev, "signal": sig, "ts": ts, "value": val})
    return rows, total


# ---------------------------------------------------------------- 纯转换函数（可单测）
def clean_rows(raw_rows, interval_sec=10):
    """ODS → DWD：去重（同设备+信号+时间保留先到的一条）、越界拒绝、数值解析；返回 (clean, rejects)。"""
    clean, rejects, seen = [], [], set()
    for r in raw_rows:
        key = (r["device_id"], r["signal"], r["ts"])
        spec = SIGNALS.get(r["signal"])
        v = r.get("value")
        if key in seen:
            rejects.append(dict(r, reason="duplicate"))
            continue
        seen.add(key)
        try:
            v = float(v)
        except (TypeError, ValueError):
            rejects.append(dict(r, reason="not_number"))
            continue
        if spec is None:
            rejects.append(dict(r, reason="unknown_signal"))
            continue
        if v < spec["min"] or v > spec["max"]:
            rejects.append(dict(r, reason="out_of_range"))
            continue
        clean.append({"device_id": r["device_id"], "signal": r["signal"], "ts": r["ts"],
                      "value": v, "quality": "ok"})
    return clean, rejects


def feature_rows(clean, interval_sec=10):
    """DWD → DWS：按 设备×信号×分钟 聚合，统计样本数、缺口数（按 interval_sec 推算应有的样本数）、异常数。"""
    expected = 60 // interval_sec
    buckets = {}
    for r in clean:
        key = (r["device_id"], r["signal"], _minute(r["ts"]))
        b = buckets.setdefault(key, {"values": [], "anomaly": 0})
        b["values"].append(r["value"])
        high = SIGNALS.get(r["signal"], {}).get("anomaly_high")
        if high is not None and r["value"] > high:
            b["anomaly"] += 1
    out = []
    for (dev, sig, minute), b in sorted(buckets.items()):
        vals = b["values"]
        n = len(vals)
        out.append({
            "device_id": dev, "signal": sig, "minute": minute,
            "avg_value": round(sum(vals) / n, 3), "max_value": round(max(vals), 3),
            "min_value": round(min(vals), 3), "sample_count": n,
            "missing_count": max(0, expected - n), "anomaly_count": b["anomaly"],
        })
    return out


def score_rows(buckets):
    """DWS → ADS：规则打分（超阈值 → HIGH；缺口 ≥ 2 → MEDIUM），输出算法结果表。"""
    out = []
    now = _now()
    for b in buckets:
        high = SIGNALS.get(b["signal"], {}).get("anomaly_high")
        anomaly = 1 if (high is not None and b["max_value"] > high) or b["missing_count"] >= 2 else 0
        if high is not None and b["max_value"] > high:
            level = "HIGH"
        elif b["missing_count"] >= 2:
            level = "MEDIUM"
        else:
            level = "LOW"
        out.append({
            "device_id": b["device_id"], "signal": b["signal"], "minute": b["minute"],
            "max_value": b["max_value"], "mean_value": b["avg_value"],
            "missing_count": b["missing_count"], "anomaly_flag": anomaly,
            "alert_level": level, "computed_at": now,
        })
    return out


# ---------------------------------------------------------------- 调度器（依赖 / 重试 / 幂等 / 告警）
class JobFailed(Exception):
    pass


JOBS = ("ods_ingest", "dwd_clean", "dws_feature", "ads_score")


def _log_job(conn, batch_id, job, attempt, status, rows_in=0, rows_out=0, rows_reject=0, cost_ms=0, note=""):
    conn.execute(
        "INSERT INTO t_job_run(batch_id, job_name, attempt, status, rows_in, rows_out, rows_reject, cost_ms, note, created_at)"
        " VALUES (?,?,?,?,?,?,?,?,?,?)",
        (batch_id, job, attempt, status, rows_in, rows_out, rows_reject, cost_ms, note, _now()))
    conn.commit()


def _alert(conn, batch_id, job, level, message):
    conn.execute("INSERT INTO t_monitor_alert(batch_id, job_name, level, message, created_at) VALUES (?,?,?,?,?)",
                 (batch_id, job, level, message, _now()))
    conn.commit()


def _run_job_steps(conn, batch_id, ctx, raw_rows, total):
    """按依赖顺序执行四个作业；每个作业先删本批次旧结果保证幂等，再重新计算并落库。"""
    steps = {}

    def ods_ingest():
        conn.execute("DELETE FROM t_ods_signal_raw WHERE batch_id=?", (batch_id,))
        conn.executemany(
            "INSERT INTO t_ods_signal_raw(batch_id, device_id, signal, ts, value, ingested_at) VALUES (?,?,?,?,?,?)",
            [(batch_id, r["device_id"], r["signal"], r["ts"], r["value"], _now()) for r in raw_rows])
        conn.commit()
        return len(raw_rows), len(raw_rows), 0

    def dwd_clean():
        conn.execute("DELETE FROM t_dwd_signal_clean WHERE batch_id=?", (batch_id,))
        conn.execute("DELETE FROM t_dwd_signal_reject WHERE batch_id=?", (batch_id,))
        rows = conn.execute("SELECT device_id, signal, ts, value FROM t_ods_signal_raw WHERE batch_id=? ORDER BY raw_id",
                            (batch_id,)).fetchall()
        clean, rejects = clean_rows([dict(r) for r in rows], ctx["interval_sec"])
        conn.executemany(
            "INSERT INTO t_dwd_signal_clean(batch_id, device_id, signal, ts, value, quality) VALUES (?,?,?,?,?,?)",
            [(batch_id, r["device_id"], r["signal"], r["ts"], r["value"], r["quality"]) for r in clean])
        conn.executemany(
            "INSERT INTO t_dwd_signal_reject(batch_id, device_id, signal, ts, value, reason) VALUES (?,?,?,?,?,?)",
            [(batch_id, r["device_id"], r["signal"], r["ts"], str(r.get("value")), r["reason"]) for r in rejects])
        conn.commit()
        return len(rows), len(clean), len(rejects)

    def dws_feature():
        conn.execute("DELETE FROM t_dws_signal_1min WHERE batch_id=?", (batch_id,))
        rows = conn.execute("SELECT device_id, signal, ts, value FROM t_dwd_signal_clean WHERE batch_id=?", (batch_id,)).fetchall()
        buckets = feature_rows([dict(r) for r in rows], ctx["interval_sec"])
        conn.executemany(
            "INSERT INTO t_dws_signal_1min(batch_id, device_id, signal, minute, avg_value, max_value, min_value,"
            " sample_count, missing_count, anomaly_count) VALUES (?,?,?,?,?,?,?,?,?,?)",
            [(batch_id, b["device_id"], b["signal"], b["minute"], b["avg_value"], b["max_value"], b["min_value"],
              b["sample_count"], b["missing_count"], b["anomaly_count"]) for b in buckets])
        conn.commit()
        return len(rows), len(buckets), 0

    def ads_score():
        conn.execute("DELETE FROM t_ads_signal_algo WHERE batch_id=?", (batch_id,))
        rows = conn.execute("SELECT * FROM t_dws_signal_1min WHERE batch_id=?", (batch_id,)).fetchall()
        scored = score_rows([dict(r) for r in rows])
        conn.executemany(
            "INSERT INTO t_ads_signal_algo(batch_id, device_id, signal, minute, max_value, mean_value, missing_count,"
            " anomaly_flag, alert_level, computed_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
            [(batch_id, s["device_id"], s["signal"], s["minute"], s["max_value"], s["mean_value"], s["missing_count"],
              s["anomaly_flag"], s["alert_level"], s["computed_at"]) for s in scored])
        conn.commit()
        return len(rows), len(scored), 0

    steps.update({"ods_ingest": ods_ingest, "dwd_clean": dwd_clean, "dws_feature": dws_feature, "ads_score": ads_score})
    return steps


def run_pipeline(db_path=DEFAULT_DB, batch_id="B-2026-12-19", devices=6, minutes=10, interval_sec=10,
                 seed=42, fail_plan=None, max_retries=3, backoff_s=0.02):
    """执行一个批次：依赖顺序、失败重试（指数退避）、重试耗尽告警并跳过下游。返回汇总字典。"""
    fail_plan = dict(fail_plan or {})
    conn = connect(db_path)
    raw_rows, total = generate_raw(devices, minutes, interval_sec, seed, batch_id)
    conn.execute("DELETE FROM t_job_run WHERE batch_id=?", (batch_id,))
    conn.execute("DELETE FROM t_monitor_alert WHERE batch_id=?", (batch_id,))
    conn.execute("DELETE FROM t_pipeline_batch WHERE batch_id=?", (batch_id,))
    conn.execute("INSERT INTO t_pipeline_batch(batch_id, created_at, status, devices, minutes, interval_sec, rows_raw)"
                 " VALUES (?,?,?,?,?,?,?)", (batch_id, _now(), "RUNNING", devices, minutes, interval_sec, len(raw_rows)))
    conn.commit()
    ctx = {"interval_sec": interval_sec}
    steps = _run_job_steps(conn, batch_id, ctx, raw_rows, total)
    summary = {"batch_id": batch_id, "devices": devices, "minutes": minutes, "interval_sec": interval_sec,
               "known_total": total, "generated_raw": len(raw_rows), "status": "RUNNING",
               "jobs": [], "retries": 0, "alerts": [], "fail_plan": fail_plan}
    failed = False
    for job in JOBS:
        if failed:
            _log_job(conn, batch_id, job, 1, "SKIPPED", note="upstream_failed")
            summary["jobs"].append({"job": job, "attempts": 1, "status": "SKIPPED", "rows_in": 0, "rows_out": 0,
                                    "rows_reject": 0, "cost_ms": 0, "note": "upstream_failed"})
            continue
        attempts = []
        for attempt in range(1, max_retries + 1):
            t0 = time.perf_counter()
            try:
                if attempt <= int(fail_plan.get(job, 0)):
                    raise JobFailed("injected failure attempt=%d" % attempt)
                rows_in, rows_out, rows_reject = steps[job]()
                cost = int((time.perf_counter() - t0) * 1000)
                _log_job(conn, batch_id, job, attempt, "SUCCESS", rows_in, rows_out, rows_reject, cost)
                attempts.append({"attempt": attempt, "status": "SUCCESS", "rows_in": rows_in, "rows_out": rows_out,
                                 "rows_reject": rows_reject, "cost_ms": cost, "note": ""})
                break
            except Exception as e:  # noqa: BLE001
                cost = int((time.perf_counter() - t0) * 1000)
                _log_job(conn, batch_id, job, attempt, "FAILED", cost_ms=cost, note=str(e))
                attempts.append({"attempt": attempt, "status": "FAILED", "rows_in": 0, "rows_out": 0,
                                 "rows_reject": 0, "cost_ms": cost, "note": str(e)})
                if attempt < max_retries:
                    summary["retries"] += 1
                    time.sleep(backoff_s * (2 ** (attempt - 1)))
                else:
                    msg = "作业 %s 重试 %d 次仍失败：%s" % (job, max_retries, e)
                    _alert(conn, batch_id, job, "ERROR", msg)
                    summary["alerts"].append({"job": job, "level": "ERROR", "message": msg})
                    failed = True
        last = attempts[-1]
        summary["jobs"].append({"job": job, "attempts": len(attempts), "status": last["status"],
                                "rows_in": last["rows_in"], "rows_out": last["rows_out"],
                                "rows_reject": last["rows_reject"], "cost_ms": sum(a["cost_ms"] for a in attempts),
                                "note": last["note"]})
    summary["status"] = "FAILED" if failed else "SUCCESS"
    conn.execute("UPDATE t_pipeline_batch SET status=?, rows_raw=? WHERE batch_id=?",
                 (summary["status"], len(raw_rows), batch_id))
    conn.commit()
    # 巡检：把算法层 HIGH 异常汇总成一条 WARN 告警（不重复）
    if not failed:
        hi = conn.execute("SELECT COUNT(*) AS c FROM t_ads_signal_algo WHERE batch_id=? AND alert_level='HIGH'",
                          (batch_id,)).fetchone()["c"]
        med = conn.execute("SELECT COUNT(*) AS c FROM t_ads_signal_algo WHERE batch_id=? AND alert_level='MEDIUM'",
                           (batch_id,)).fetchone()["c"]
        if hi:
            msg = "算法层巡检：HIGH 异常 %d 条、MEDIUM %d 条（按 设备×信号×分钟 统计）" % (hi, med)
            _alert(conn, batch_id, "ads_score", "WARN", msg)
            summary["alerts"].append({"job": "ads_score", "level": "WARN", "message": msg})
    summary["layers"] = _layer_counts(conn, batch_id)
    summary["rejectReasons"] = dict(Counter(
        r["reason"] for r in conn.execute(
            "SELECT reason FROM t_dwd_signal_reject WHERE batch_id=?", (batch_id,))))
    conn.close()
    return summary


def _layer_counts(conn, batch_id):
    q = lambda sql: conn.execute(sql, (batch_id,)).fetchone()[0]  # noqa: E731
    return {
        "ods_raw": q("SELECT COUNT(*) FROM t_ods_signal_raw WHERE batch_id=?"),
        "dwd_clean": q("SELECT COUNT(*) FROM t_dwd_signal_clean WHERE batch_id=?"),
        "dwd_reject": q("SELECT COUNT(*) FROM t_dwd_signal_reject WHERE batch_id=?"),
        "dws_1min": q("SELECT COUNT(*) FROM t_dws_signal_1min WHERE batch_id=?"),
        "ads_algo": q("SELECT COUNT(*) FROM t_ads_signal_algo WHERE batch_id=?"),
        "ads_anomaly": q("SELECT COUNT(*) FROM t_ads_signal_algo WHERE batch_id=? AND anomaly_flag=1"),
        "ads_high": q("SELECT COUNT(*) FROM t_ads_signal_algo WHERE batch_id=? AND alert_level='HIGH'"),
        "ads_medium": q("SELECT COUNT(*) FROM t_ads_signal_algo WHERE batch_id=? AND alert_level='MEDIUM'"),
    }


def render_markdown(summary):
    L = summary.get("layers", {})
    lines = [
        "# 车载信号数据分层与调度报告",
        "",
        "| 项 | 值 |",
        "|---|---|",
        "| 批次 | `%s` |" % summary["batch_id"],
        "| 数据规模 | %d 台设备 × %d 分钟 × 每 %d 秒一采样（应有 %d 个点） |" % (
            summary["devices"], summary["minutes"], summary["interval_sec"], summary["known_total"]),
        "| 批次状态 | %s |" % summary["status"],
        "| 调度重试次数 | %d |" % summary["retries"],
        "| 告警条数 | %d |" % len(summary["alerts"]),
        "",
        "## 一、分层表与数据流",
        "",
        "| 层 | 表 | 行数 | 说明 |",
        "|---|---|---|---|",
        "| ODS 原始层 | `t_ods_signal_raw` | %d | 原始上报，含重复/越界/缺口 |" % L.get("ods_raw", 0),
        "| DWD 清洗明细 | `t_dwd_signal_clean` | %d | 去重、越界拒绝后的合法明细 |" % L.get("dwd_clean", 0),
        "| DWD 拒绝明细 | `t_dwd_signal_reject` | %d | 带拒绝原因，不丢数据可追溯 |" % L.get("dwd_reject", 0),
        "| DWS 分钟特征 | `t_dws_signal_1min` | %d | 设备×信号×分钟：均值/最大/最小/样本数/缺口数 |" % L.get("dws_1min", 0),
        "| ADS 算法结果 | `t_ads_signal_algo` | %d | 异常标记与告警级别（HIGH/MEDIUM/LOW） |" % L.get("ads_algo", 0),
        "",
        "- 清洗口径：同一「设备+信号+时间」只留一条（其余记 `duplicate`）；超出合法范围记 `out_of_range`；非数值记 `not_number`。",
        "- 质量校验：ODS 原始 %d 条 = DWD 合法 %d 条 + 拒绝 %d 条；分钟特征已统计缺口（应有样本数与实际样本数之差）。" % (
            L.get("ods_raw", 0), L.get("dwd_clean", 0), L.get("dwd_reject", 0)),
        "- 异常口径：超过 `anomaly_high`（车速 180、电池温度 60、电机转速 9000）或单分钟缺口 ≥ 2 记为异常；电池温度超阈为 HIGH，仅缺口为 MEDIUM。",
        "- 算法层结果：异常 %d 条，其中 HIGH %d、MEDIUM %d。" % (
            L.get("ads_anomaly", 0), L.get("ads_high", 0), L.get("ads_medium", 0)),
        "",
        "## 二、作业调度与重试",
        "",
        "依赖顺序：`ods_ingest` → `dwd_clean` → `dws_feature` → `ads_score`；每个作业先删本批次旧结果再重算，重复跑同一批次不重复计数。",
        "",
        "| 作业 | 尝试次数 | 最终状态 | 输入行 | 输出行 | 拒绝行 | 耗时(ms) | 备注 |",
        "|---|---|---|---|---|---|---|---|",
    ]
    for j in summary["jobs"]:
        lines.append("| %s | %d | %s | %d | %d | %d | %d | %s |" % (
            j["job"], j["attempts"], j["status"], j["rows_in"], j["rows_out"], j["rows_reject"],
            j["cost_ms"], (j.get("note") or "").replace("|", "/")))
    lines += ["", "## 三、监控告警", "", "| 作业 | 级别 | 内容 |", "|---|---|---|"]
    if summary["alerts"]:
        for a in summary["alerts"]:
            lines.append("| %s | %s | %s |" % (a["job"], a["level"], a["message"].replace("|", "/")))
    else:
        lines.append("| — | — | 无告警 |")
    lines += ["", "## 四、拒绝原因分布", "", "| 原因 | 条数 |", "|---|---|"]
    if summary.get("rejectReasons"):
        for k, v in sorted(summary["rejectReasons"].items(), key=lambda kv: (-kv[1], kv[0])):
            lines.append("| %s | %d |" % (k, v))
    else:
        lines.append("| — | 0 |")
    lines.append("")
    return "\n".join(lines)


def parse_fail_plan(text):
    plan = {}
    if not text:
        return plan
    for part in text.split(","):
        if not part.strip():
            continue
        name, _, n = part.partition(":")
        if name.strip() not in JOBS:
            raise SystemExit("未知作业：%s（可选 %s）" % (name, ",".join(JOBS)))
        plan[name.strip()] = int(n or 1)
    return plan


def main(argv=None):
    ap = argparse.ArgumentParser(description="车载信号数据分层与调度小流水线")
    sub = ap.add_subparsers(dest="cmd")
    r = sub.add_parser("run", help="执行一个批次并输出报告")
    r.add_argument("--db", default=DEFAULT_DB)
    r.add_argument("--batch-id", default="B-2026-12-19")
    r.add_argument("--devices", type=int, default=6)
    r.add_argument("--minutes", type=int, default=10)
    r.add_argument("--interval-sec", type=int, default=10)
    r.add_argument("--seed", type=int, default=42)
    r.add_argument("--fail-plan", default="", help="故障注入，如 dwd_clean:2（前 2 次失败）")
    r.add_argument("--max-retries", type=int, default=3)
    r.add_argument("--out", help="Markdown 报告路径")
    r.add_argument("--json", dest="json_out", help="JSON 报告路径")
    args = ap.parse_args(argv)
    if args.cmd != "run":
        ap.print_help()
        return 0
    summary = run_pipeline(args.db, args.batch_id, args.devices, args.minutes, args.interval_sec,
                           args.seed, parse_fail_plan(args.fail_plan), args.max_retries)
    md = render_markdown(summary)
    print("批次 %s %s：ODS %d → DWD 合法 %d / 拒绝 %d → DWS %d → ADS %d（异常 %d，HIGH %d）；重试 %d；告警 %d" % (
        summary["batch_id"], summary["status"], summary["layers"]["ods_raw"], summary["layers"]["dwd_clean"],
        summary["layers"]["dwd_reject"], summary["layers"]["dws_1min"], summary["layers"]["ads_algo"],
        summary["layers"]["ads_anomaly"], summary["layers"]["ads_high"], summary["retries"], len(summary["alerts"])))
    if args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as f:
            f.write(md)
    if args.json_out:
        os.makedirs(os.path.dirname(os.path.abspath(args.json_out)), exist_ok=True)
        with open(args.json_out, "w", encoding="utf-8") as f:
            json.dump(summary, f, ensure_ascii=False, indent=2)
    return 0


if __name__ == "__main__":
    sys.exit(main())
