# 车载信号数据分层与调度小流水线（signal_pipeline）

面向「数据表设计与调度」方向的一个可复跑小流水线：纯标准库 + SQLite，无第三方依赖、无网络。用确定性模拟数据走通 **原始层 → 清洗明细/拒绝明细 → 分钟特征中间表 → 算法结果表** 四层，并配一个带依赖、重试、幂等与监控告警的小调度器。

## 分层与表

```
ods_ingest ──▶ dwd_clean ──▶ dws_feature ──▶ ads_score ──▶ 巡检告警
 ODS 原始层     DWD 清洗+拒绝    DWS 分钟特征     ADS 算法结果     t_monitor_alert
```

| 层 | 表 | 粒度 / 主键 | 说明 |
|---|---|---|---|
| ODS 原始层 | `t_ods_signal_raw` | 逐条上报（自增 `raw_id`） | 原样保留原始数据，含重复/越界/缺口 |
| DWD 清洗明细 | `t_dwd_signal_clean` | 设备×信号×时间 | 去重（先到为准）、范围校验（超出合法范围拒绝）、非数值拒绝 |
| DWD 拒绝明细 | `t_dwd_signal_reject` | 同左 + `reason` | 不静默丢数据：`duplicate` / `out_of_range` / `not_number` 可追溯 |
| DWS 分钟特征 | `t_dws_signal_1min` | 设备×信号×分钟 | 均值/最大/最小、样本数、缺口数（应有样本数−实际样本数）、异常样本数 |
| ADS 算法结果 | `t_ads_signal_algo` | 设备×信号×分钟 | 规则打分：超 `anomaly_high` 记高位异常；单分钟缺口 ≥ 2 记异常；输出 `alert_level` |
| 调度日志 | `t_job_run` | 批次×作业×尝试次数 | 每次尝试的状态、输入/输出/拒绝行数、耗时、失败原因 |
| 监控告警 | `t_monitor_alert` | 自增 | 重试耗尽记 `ERROR`；算法层 HIGH 异常汇总记一条 `WARN` |
| 批次表 | `t_pipeline_batch` | 批次号 | 批次参数与最终状态（RUNNING / SUCCESS / FAILED） |

信号规格（`pipeline.py` 顶部 `SIGNALS`）：`vehicle_speed`（0–250 km/h，>180 异常）、`battery_temp`（-40–85 ℃，>60 异常）、`motor_rpm`（0–12000 rpm，>9000 异常）。

## 调度与运维

- **依赖顺序**：`ods_ingest → dwd_clean → dws_feature → ads_score`，逐个执行，上游失败则下游记 `SKIPPED`。
- **重试**：每个作业最多 `max_retries`（默认 3）次，失败按 `backoff_s × 2^(n-1)` 退避；每次尝试都写 `t_job_run`。
- **重试耗尽**：写 `t_monitor_alert(level=ERROR)`、批次置 `FAILED`、后续作业跳过。
- **幂等**：每个作业先删本批次旧结果再重算；同一批次重复跑，各层行数不变。
- **巡检**：批次成功后汇总算法层 `HIGH` / `MEDIUM` 条数写一条 `WARN` 告警；报告给出拒绝原因分布与逐作业耗时。

## 实测（2026-12-19，默认参数：6 设备 × 10 分钟 × 每 10 秒一采样，应有 1080 个点）

| 层 | 行数 | 说明 |
|---|---|---|
| ODS 原始 | 1052 | 应有 1080 个点，注入缺口后实际落 1052 条（含重复上报） |
| DWD 合法 / 拒绝 | 1032 / 20 | 拒绝原因：`out_of_range` 17、`duplicate` 3 |
| DWS 分钟特征 | 180 | 6 设备 × 3 信号 × 10 分钟 |
| ADS 算法结果 | 180 | 异常 7 条：HIGH 1、MEDIUM 6 |
| 告警 | 1 条 WARN | 算法层巡检汇总 |

- 质量校验：`ODS 1052 = DWD 合法 1032 + 拒绝 20`；同批次复跑两遍四层行数完全一致。
- 故障演练：`--fail-plan dwd_clean:2` 实测 `dwd_clean` 前 2 次失败、第 3 次成功（`retries=2`，全部作业最终 SUCCESS）；单测覆盖重试耗尽后 `FAILED + SKIPPED + ERROR 告警 + ADS 为空`。
- 报告：[reports/2026-12-19_report.md](reports/2026-12-19_report.md) / `.json`。

## 运行与自测

```bash
# 在仓库根目录；数据默认落 tools/signal_pipeline/data/signal_lab.sqlite（已 gitignore）
python tools/signal_pipeline/pipeline.py run \
  --out tools/signal_pipeline/reports/2026-12-19_report.md \
  --json tools/signal_pipeline/reports/2026-12-19_report.json

# 故障注入演示（前 2 次失败，第 3 次成功）
python tools/signal_pipeline/pipeline.py run --batch-id B-FAULT-DEMO --fail-plan dwd_clean:2

# 离线自测 9 条（pytest，临时 SQLite，无网络）
python -m pytest tools/signal_pipeline/tests -q
```

## 边界

- 纯标准库 + SQLite 的**单机演示**：没有接入真实 Flink / Spark / Kafka / Airflow / DolphinScheduler，调度是进程内顺序执行（单进程、非分布式），表存在本地 SQLite。
- 数据是确定性生成的模拟车载信号（`random.Random(seed)`），不代表真实车况；未做时区/乱序到达/迟到数据回补、未做千万级数据的分区与倾斜治理。
- 监控为表内告警与 Markdown/JSON 报告，未接 Prometheus / Grafana；重试为非阻塞退避（演示用秒级），未做任务优先级与资源池调度。
