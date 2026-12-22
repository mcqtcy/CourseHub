# -*- coding: utf-8 -*-
"""CourseHub HTTP 压测脚本（纯标准库，无需安装依赖）。

只对 8081 测试实例做稳态压测，不写业务数据：
  1. GET  /course/list?pageNum=1&pageSize=8   课程列表（分页查询 + 模板渲染）
  2. GET  /sc/myCourses                        我的选课（已选 + 未选课程查询）
  3. POST /sc/enroll?cid=99999                 选课写路径（真实事务 + 学生行锁，
                                               课程不存在，在插库前返回，可重复执行）

用法：
  python tests/load/http_loadtest.py --base-url http://127.0.0.1:8081
  python tests/load/http_loadtest.py --levels 50,100,200 --duration 8 \
      --json-out tests/load/last_result.json
"""
import argparse
import concurrent.futures
import http.client
import json
import re
import statistics
import sys
import threading
import time
from pathlib import Path
from urllib.parse import urlencode, urlsplit

SCENARIOS = {
    "course_list": {
        "method": "GET",
        "path": "/course/list?pageNum=1&pageSize=8",
        "marker": "课程管理".encode("utf-8"),
    },
    "my_courses": {
        "method": "GET",
        "path": "/sc/myCourses",
        "marker": "已选课程".encode("utf-8"),
    },
    "enroll": {
        "method": "POST",
        "path": "/sc/enroll?cid=99999",
        "marker": None,
    },
}


def percentile(values, p):
    if not values:
        return 0.0
    data = sorted(values)
    pos = (len(data) - 1) * p
    lo = int(pos)
    hi = min(lo + 1, len(data) - 1)
    return data[lo] + (data[hi] - data[lo]) * (pos - lo)


def open_conn(base_url, timeout):
    parts = urlsplit(base_url)
    port = parts.port or (443 if parts.scheme == "https" else 80)
    if parts.scheme == "https":
        return http.client.HTTPSConnection(parts.hostname, port, timeout=timeout)
    return http.client.HTTPConnection(parts.hostname, port, timeout=timeout)


def login(base_url, username, password, captcha, timeout):
    conn = open_conn(base_url, timeout)
    body = urlencode({"username": username, "password": password, "captcha": captcha})
    headers = {"Content-Type": "application/x-www-form-urlencoded"}
    try:
        conn.request("POST", "/login", body=body, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        data = json.loads(raw.decode("utf-8"))
        if resp.status != 200 or data.get("code") != 200:
            raise RuntimeError("登录失败: %s %s" % (resp.status, data))
        cookie = ""
        for item in resp.headers.get_all("Set-Cookie") or []:
            m = re.search(r"JSESSIONID=([^;]+)", item)
            if m:
                cookie = "JSESSIONID=" + m.group(1)
                break
        if not cookie:
            raise RuntimeError("登录响应没有返回 JSESSIONID")
        return conn, cookie
    except Exception:
        conn.close()
        raise


def prepare_cookie(args):
    last_err = None
    # 连续压测后 Windows 临时端口可能还在 TIME_WAIT，这里多等一会儿再重试。
    for _ in range(10):
        try:
            conn, cookie = login(
                args.base_url, args.username, args.password, args.captcha, args.timeout
            )
            conn.close()
            return cookie
        except Exception as exc:  # noqa: BLE001
            last_err = exc
            time.sleep(2.0)
    raise RuntimeError("压测前登录失败: %s" % last_err)


def build_cookie_pool(args, size):
    """为每个虚拟用户准备独立会话，避免 200 线程共用同一个 JSESSIONID。"""
    def one(_):
        last_err = None
        for attempt in range(5):
            try:
                conn, cookie = login(
                    args.base_url, args.username, args.password, args.captcha, args.timeout
                )
                conn.close()
                return cookie
            except Exception as exc:  # noqa: BLE001
                last_err = exc
                time.sleep(1.0 + attempt)
        raise RuntimeError("创建压测会话失败: %s" % last_err)

    with concurrent.futures.ThreadPoolExecutor(max_workers=min(16, size)) as pool:
        return list(pool.map(one, range(size)))


def check_response(scenario, status, body):
    if status != 200:
        return False, "HTTP %s" % status
    config = SCENARIOS[scenario]
    if config["marker"] is not None:
        if config["marker"] not in body:
            return False, "响应缺少预期内容"
        return True, ""
    try:
        data = json.loads(body.decode("utf-8"))
    except Exception:  # noqa: BLE001
        return False, "非 JSON 响应"
    if data.get("code") == 500 and "课程不存在" in str(data.get("msg", "")):
        return True, ""
    return False, "业务码=%s %s" % (data.get("code"), data.get("msg", "")[:40])


def run_level(base_url, scenario, concurrency, duration, cookie_pool, timeout):
    config = SCENARIOS[scenario]
    start_evt = threading.Event()
    samples = [None] * concurrency
    setup_errors = []
    lock = threading.Lock()

    def worker(index):
        conn = open_conn(base_url, timeout)
        local = []
        try:
            start_evt.wait()
            deadline = time.perf_counter() + duration
            while time.perf_counter() < deadline:
                t0 = time.perf_counter()
                ok, status, err = False, 0, ""
                try:
                    headers = {
                        "Cookie": cookie_pool[index % len(cookie_pool)],
                        "Connection": "keep-alive",
                    }
                    body = None
                    if config["method"] == "POST":
                        body = b""
                        headers["Content-Length"] = "0"
                    conn.request(config["method"], config["path"], body=body, headers=headers)
                    resp = conn.getresponse()
                    raw = resp.read()
                    status = resp.status
                    ok, err = check_response(scenario, status, raw)
                except Exception as exc:  # noqa: BLE001
                    err = "%s: %s" % (type(exc).__name__, str(exc)[:60])
                    try:
                        conn.close()
                    except Exception:  # noqa: BLE001
                        pass
                    conn = open_conn(base_url, timeout)
                local.append((ok, (time.perf_counter() - t0) * 1000.0, status, err))
        finally:
            try:
                conn.close()
            except Exception:  # noqa: BLE001
                pass
            samples[index] = local

    threads = []
    for i in range(concurrency):
        t = threading.Thread(target=worker, args=(i,), daemon=True)
        t.start()
        threads.append(t)
    time.sleep(0.2)
    wall_start = time.perf_counter()
    start_evt.set()
    for t in threads:
        t.join()
    wall = max(time.perf_counter() - wall_start, 1e-6)

    rows = [item for part in samples for item in part if item is not None]
    ok_latencies = [lat for ok, lat, _, _ in rows if ok]
    all_latencies = [lat for _, lat, _, _ in rows]
    errors = [err for ok, _, _, err in rows if not ok]
    error_kinds = {}
    for e in errors:
        error_kinds[e] = error_kinds.get(e, 0) + 1

    total = len(rows)
    ok_count = len(ok_latencies)
    return {
        "scenario": scenario,
        "concurrency": concurrency,
        "duration_s": round(wall, 2),
        "requests": total,
        "success": ok_count,
        "errors": total - ok_count,
        "error_rate_pct": round((total - ok_count) * 100.0 / total, 2) if total else 0.0,
        "qps": round(total / wall, 1),
        "success_qps": round(ok_count / wall, 1),
        "p50_ms": round(percentile(ok_latencies, 0.50), 1),
        "p95_ms": round(percentile(ok_latencies, 0.95), 1),
        "p99_ms": round(percentile(ok_latencies, 0.99), 1),
        "mean_ms": round(statistics.mean(ok_latencies), 1) if ok_latencies else 0.0,
        "max_ms": round(max(all_latencies), 1) if all_latencies else 0.0,
        "error_kinds": error_kinds,
    }


def run_baseline(base_url, scenario, cookie, count, timeout):
    config = SCENARIOS[scenario]
    conn = open_conn(base_url, timeout)
    latencies = []
    for _ in range(count):
        t0 = time.perf_counter()
        headers = {"Cookie": cookie, "Connection": "keep-alive"}
        body = None
        if config["method"] == "POST":
            body = b""
            headers["Content-Length"] = "0"
        conn.request(config["method"], config["path"], body=body, headers=headers)
        resp = conn.getresponse()
        raw = resp.read()
        ok, err = check_response(scenario, resp.status, raw)
        if not ok:
            raise RuntimeError("基线请求失败: %s" % err)
        latencies.append((time.perf_counter() - t0) * 1000.0)
    conn.close()
    return {
        "scenario": scenario,
        "requests": count,
        "p50_ms": round(percentile(latencies, 0.50), 1),
        "p95_ms": round(percentile(latencies, 0.95), 1),
        "mean_ms": round(statistics.mean(latencies), 1),
    }


def main():
    parser = argparse.ArgumentParser(description="CourseHub 本地 HTTP 压测")
    parser.add_argument("--base-url", default="http://127.0.0.1:8081")
    parser.add_argument("--username", default="20240001")
    parser.add_argument("--password", default="123456")
    parser.add_argument("--captcha", default="0000")
    parser.add_argument("--levels", default="50,100,200")
    parser.add_argument("--duration", type=float, default=8.0)
    parser.add_argument("--baseline-count", type=int, default=20)
    parser.add_argument("--timeout", type=float, default=15.0)
    parser.add_argument("--scenarios", default="course_list,my_courses,enroll")
    parser.add_argument("--json-out", default="")
    args = parser.parse_args()

    levels = [int(x) for x in args.levels.split(",") if x.strip()]
    if not levels or min(levels) < 1:
        parser.error("--levels 必须是正整数，如 50,100,200")
    scenarios = [x.strip() for x in args.scenarios.split(",") if x.strip()]
    for name in scenarios:
        if name not in SCENARIOS:
            parser.error("未知场景: %s（可选 %s）" % (name, ",".join(SCENARIOS)))

    cookie = prepare_cookie(args)
    print("checking login and creating %d sessions..." % max(levels), flush=True)
    cookies = build_cookie_pool(args, max(levels))
    baseline = {}
    for name in scenarios:
        baseline[name] = run_baseline(
            args.base_url, name, cookie, args.baseline_count, args.timeout
        )
        print(
            "[baseline] %-12s p50=%.1fms p95=%.1fms mean=%.1fms"
            % (
                name,
                baseline[name]["p50_ms"],
                baseline[name]["p95_ms"],
                baseline[name]["mean_ms"],
            ),
            flush=True,
        )

    results = []
    for name in scenarios:
        for level in levels:
            result = run_level(
                args.base_url, name, level, args.duration, cookies, args.timeout
            )
            results.append(result)
            print(
                "[%-12s c=%-3d] qps=%-7.1f p50=%-7.1f p95=%-7.1f p99=%-7.1f "
                "err=%d/%d(%.2f%%) max=%.1fms"
                % (
                    name,
                    level,
                    result["qps"],
                    result["p50_ms"],
                    result["p95_ms"],
                    result["p99_ms"],
                    result["errors"],
                    result["requests"],
                    result["error_rate_pct"],
                    result["max_ms"],
                ),
                flush=True,
            )
            if result["error_kinds"]:
                print("    errors:", result["error_kinds"], flush=True)

    payload = {
        "generated_at": time.strftime("%Y-%m-%d %H:%M:%S"),
        "base_url": args.base_url,
        "username": args.username,
        "duration_per_level_s": args.duration,
        "baseline": baseline,
        "results": results,
    }
    if args.json_out:
        out = Path(args.json_out)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        print("saved:", out)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)