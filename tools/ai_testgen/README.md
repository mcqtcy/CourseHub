# AI 测试用例生成与校验（ai_testgen）

面向「测试用例生成 + 缺陷库/用例库检索 + 规则校验」的一个闭环小工具：给定接口契约，先检索项目里已有的用例与缺陷记录，再让大模型生成新用例，最后用**纯规则校验器**逐条把关并出报告。思路与 `ProjectQA_RAG` 的检索（CJK bigram + 倒排 + TF-IDF/BM25 融合）一致，全部脚本零第三方依赖（标准库）。

## 目录

```
tools/ai_testgen/
├── contract.json          # 接口契约：15 个接口的方法/路径/角色/允许状态码/行为说明
├── kb/
│   ├── cases.jsonl        # 用例库 33 条（由 build_kb.py 从 tests/api/*.py 的 33 个测试函数提取）
│   └── defects.jsonl      # 缺陷库 1 条（D-2026-1217-01 时间冲突校验失效）
├── build_kb.py            # 重新生成 kb/cases.jsonl（测试改动后重跑）
├── retriever.py           # BM25 + TF-IDF 两路归一化融合检索
├── validator.py           # 用例规则校验器（字段/角色/状态码/断言/引用/查重）
├── generate.py            # 主程序：检索 → 调 LLM → 校验 → report.json / report.md
├── tests/test_validator.py# 校验器与检索器离线自测 10 条（pytest）
└── runs/2026-12-18/       # 本次实测产物：report.md、report.json、generated.jsonl、valid_cases.jsonl
```

## 一键复跑

```bash
# 在仓库根目录
python tools/ai_testgen/build_kb.py                    # 重新生成用例库（可选）
python tools/ai_testgen/generate.py \
  --config <含 api_key/base_url/model 的 llm_config.json> \
  --k 3 --n 2 --out tools/ai_testgen/runs/2026-12-18
python -m pytest tools/ai_testgen/tests -q             # 校验器离线自测
```

- 密钥只从 `--config` 指定的文件或环境变量 `ZHIPU_API_KEY` 读取，不写入仓库；没有密钥时脚本只打印检索预览、不发请求。
- 端点是 OpenAI 兼容的 `POST {base_url}/chat/completions`，本次使用 `glm-4-flash`（模型可在 config 或 `--model` 指定）。
- 本机 Python 若缺少根证书，脚本优先用 `certifi` 的证书包建 SSL 上下文。
- `--only EP-11,EP-14` 可只跑指定接口；`--n` 控制每接口生成条数。

## 校验器拦什么（`validator.py`）

| 规则 | 失败编码 | 说明 |
|---|---|---|
| 8 个必填字段齐全 | `missing:<field>` | `title, method, path, role, request, expectedStatus, assertions, basedOn` |
| 方法与路径必须是契约里的接口 | `unknown_endpoint` | 杜绝编造接口 |
| 角色属于契约 roles 且属于该接口允许角色 | `role_unknown` / `role_not_allowed` | 如 `/enroll/approve` 只允许 teacher、admin |
| 预期状态码属于该接口 allowedValues | `status_out_of_contract` | 即「与契约的状态码冲突」，单独计数 `conflicts` |
| 断言非空且合计不少于 8 字 | `assertions_empty` / `assertions_weak` | 不接受「返回成功」这类空断言 |
| `basedOn` 引用编号必须是本次检索召回的用例/缺陷 | `citations_empty` / `citations_unknown` | 防止模型编造引用出处 |
| 同一接口批次内不重复 | `duplicate` | 签名 = 方法+路径+角色+状态码+归一化 request（键序无关） |

## 2026-12-18 实测（`runs/2026-12-18/report.md`）

- 模型 `glm-4-flash`，检索 Top-3，每接口生成 2 条，15 个接口；知识库 34 条（33 条接口用例 + 1 条缺陷记录）；总耗时约 3 分 18 秒。
- 生成 **30** 条，校验合法 **24** 条，合法率 **80.0%**；与契约状态码冲突 **3** 条；角色越界 **3** 条；`basedOn` 为空 **3** 条；重复 **0** 条。
- 分接口：9 个接口两条全过（`/sc/enroll`、`/enroll/api/my`、`/enroll/apply`、`/enroll/draft`、`/enroll/submitDraft`、`/enroll/withdraw`、`/enroll/pending`、`/enroll/approve`、`/enroll/reject`）；其余 6 个各 1 条通过、1 条被拦（`/login`、`/sc/myCourses`、`/sc/drop`、`/enroll/admin/config` 的 GET 与 POST、`/integration/api/outbox`）。
- Token 用量：prompt 8585 / completion 3535 / total 12120。

### 边界（校验器过了不等于能直接进测试集）

- 规则校验只能保证「结构合法、角色与状态码在契约内、引用有出处」；**语义仍要人工审**。本次 24 条合法项里就有语义错误，例如：把「本人 PENDING 申请撤回」判成 409（契约与状态机实际允许 PENDING→WITHDRAWN）、把「管理员驳回」判成 403（管理员可审全部）、编造成绩单断言里的具体 GPA/名次数字。这些不是校验器能拦的，必须人工核对后再补前置数据与断言，**工具不自动修改 `tests/api/`**。
- 只生成了 15 个 JSON 接口，未覆盖页面接口的渲染断言与并发场景（并发与安全用例仍需人工设计，现有 33 条接口用例与 63 条 JUnit 才是正式口径）。
- 用例/缺陷库目前只有 33 条接口用例 + 1 条缺陷记录，库小，检索召回的区分度有限；新增缺陷单或测试后重跑 `build_kb.py` 即可更新。
