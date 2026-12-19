# -*- coding: utf-8 -*-
"""车载信号分层调度小流水线离线自测（pytest，SQLite 临时库，无网络）。"""
import sqlite3

import pipeline as P


def q(db, sql, args=()):
    con = sqlite3.connect(db)
    try:
        return con.execute(sql, args).fetchone()[0]
    finally:
        con.close()


def run(tmp_path, name="t.sqlite", **kw):
    db = str(tmp_path / name)
    kw.setdefault("devices", 2)
    kw.setdefault("minutes", 3)
    kw.setdefault("interval_sec", 20)
    return db, P.run_pipeline(db_path=db, batch_id=kw.pop("batch_id", "B-T"), **kw)


def test_end_to_end_layers_are_consistent(tmp_path):
    db, s = run(tmp_path)
    L = s["layers"]
    assert s["status"] == "SUCCESS"
    assert L["ods_raw"] > L["dwd_clean"] > 0 and L["dwd_reject"] > 0
    assert L["ods_raw"] == L["dwd_clean"] + L["dwd_reject"]
    assert L["dws_1min"] > 0 and L["ads_algo"] == L["dws_1min"]
    assert L["ads_anomaly"] > 0 and L["ads_high"] + L["ads_medium"] >= L["ads_anomaly"] - 0
    # 每个作业都成功，顺序即依赖
    assert [j["job"] for j in s["jobs"]] == list(P.JOBS)
    assert all(j["status"] == "SUCCESS" for j in s["jobs"])
    assert q(db, "SELECT status FROM t_pipeline_batch WHERE batch_id='B-T'") == "SUCCESS"


def test_clean_rows_dedup_and_out_of_range():
    raw = [
        {"device_id": "D1", "signal": "vehicle_speed", "ts": "2026-12-19 08:00:00", "value": 60},
        {"device_id": "D1", "signal": "vehicle_speed", "ts": "2026-12-19 08:00:00", "value": 99},   # 重复
        {"device_id": "D1", "signal": "vehicle_speed", "ts": "2026-12-19 08:00:10", "value": 999},  # 越界
        {"device_id": "D1", "signal": "battery_temp", "ts": "2026-12-19 08:00:10", "value": "abc"},  # 非数值
        {"device_id": "D1", "signal": "battery_temp", "ts": "2026-12-19 08:00:20", "value": 35},
    ]
    clean, rejects = P.clean_rows(raw, 10)
    assert [(c["signal"], c["ts"], c["value"]) for c in clean] == [
        ("vehicle_speed", "2026-12-19 08:00:00", 60.0),
        ("battery_temp", "2026-12-19 08:00:20", 35.0),
    ]
    assert [r["reason"] for r in rejects] == ["duplicate", "out_of_range", "not_number"]


def test_feature_missing_count_and_high_alert():
    clean = [
        {"device_id": "D1", "signal": "battery_temp", "ts": "2026-12-19 08:00:00", "value": 30.0, "quality": "ok"},
        {"device_id": "D1", "signal": "battery_temp", "ts": "2026-12-19 08:00:20", "value": 72.0, "quality": "ok"},
    ]
    buckets = P.feature_rows(clean, 20)   # 每分钟应有 3 个样本，这里只有 2 个
    assert len(buckets) == 1
    b = buckets[0]
    assert b["sample_count"] == 2 and b["missing_count"] == 1 and b["max_value"] == 72.0
    assert b["anomaly_count"] == 1
    scored = P.score_rows(buckets)[0]
    assert scored["anomaly_flag"] == 1 and scored["alert_level"] == "HIGH"


def test_missing_two_samples_is_medium_without_high_value():
    clean = [{"device_id": "D1", "signal": "vehicle_speed", "ts": "2026-12-19 08:00:00", "value": 50.0, "quality": "ok"}]
    buckets = P.feature_rows(clean, 20)   # 应有 3 个，缺 2 个
    scored = P.score_rows(buckets)[0]
    assert buckets[0]["missing_count"] == 2
    assert scored["anomaly_flag"] == 1 and scored["alert_level"] == "MEDIUM"


def test_rerun_same_batch_is_idempotent(tmp_path):
    db, first = run(tmp_path)
    con = sqlite3.connect(db)
    before = {t: con.execute("SELECT COUNT(*) FROM %s WHERE batch_id='B-T'" % t).fetchone()[0]
              for t in ("t_ods_signal_raw", "t_dwd_signal_clean", "t_dws_signal_1min", "t_ads_signal_algo")}
    con.close()
    _, second = run(tmp_path)
    con = sqlite3.connect(db)
    after = {t: con.execute("SELECT COUNT(*) FROM %s WHERE batch_id='B-T'" % t).fetchone()[0] for t in before}
    con.close()
    assert before == after
    assert second["layers"] == first["layers"]
    assert q(db, "SELECT COUNT(*) FROM t_dwd_signal_clean") == before["t_dwd_signal_clean"]


def test_retry_then_success_records_attempts(tmp_path):
    db, s = run(tmp_path, fail_plan={"dwd_clean": 2}, max_retries=3)
    assert s["status"] == "SUCCESS"
    assert s["retries"] == 2 and len(s["alerts"]) == 0
    dwd = [j for j in s["jobs"] if j["job"] == "dwd_clean"][0]
    assert dwd["attempts"] == 3 and dwd["status"] == "SUCCESS"
    rows = sqlite3.connect(db).execute(
        "SELECT attempt, status FROM t_job_run WHERE job_name='dwd_clean' ORDER BY attempt").fetchall()
    assert rows == [(1, "FAILED"), (2, "FAILED"), (3, "SUCCESS")]


def test_retries_exhausted_alert_and_downstream_skipped(tmp_path):
    db, s = run(tmp_path, fail_plan={"dwd_clean": 9}, max_retries=2)
    assert s["status"] == "FAILED"
    dwd_runs = sqlite3.connect(db).execute(
        "SELECT attempt, status FROM t_job_run WHERE job_name='dwd_clean' ORDER BY attempt").fetchall()
    assert dwd_runs == [(1, "FAILED"), (2, "FAILED")]
    skipped = sqlite3.connect(db).execute(
        "SELECT job_name, status FROM t_job_run WHERE status='SKIPPED' ORDER BY run_id").fetchall()
    assert skipped == [("dws_feature", "SKIPPED"), ("ads_score", "SKIPPED")]
    alerts = sqlite3.connect(db).execute("SELECT job_name, level FROM t_monitor_alert").fetchall()
    assert alerts == [("dwd_clean", "ERROR")]
    assert q(db, "SELECT COUNT(*) FROM t_ads_signal_algo") == 0


def test_report_markdown_has_sections(tmp_path):
    _, s = run(tmp_path)
    md = P.render_markdown(s)
    for kw in ("分层表与数据流", "作业调度与重试", "监控告警", "拒绝原因分布", "t_ods_signal_raw", "ads_score"):
        assert kw in md


def test_fail_plan_parser():
    assert P.parse_fail_plan("dwd_clean:2,ads_score:1") == {"dwd_clean": 2, "ads_score": 1}
    assert P.parse_fail_plan("") == {}
