#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""从 tests/api/*.py 提取 33 条接口用例，加上中文概述，生成 kb/cases.jsonl。

用法：python tools/ai_testgen/build_kb.py
"""
import ast
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parents[1]

TEST_FILES = [
    "tests/api/test_api_coursehub.py",
    "tests/api/test_enroll_approval_api.py",
    "tests/api/test_security_api.py",
]

# 测试函数名 -> 中文概述（覆盖 33 条接口用例，均来自测试代码实际断言）
ZH = {
    "test_unauthenticated_redirects_to_login": "未登录访问 /sc/myCourses 返回 302 跳转登录页",
    "test_login_rejects_unknown_user": "不存在的账号登录被拒，返回码非 200（密码错误或锁定）",
    "test_student_login_and_home": "学生正常登录并访问 /home，页面包含学生姓名冯明",
    "test_student_forbidden_admin_pages": "学生访问 /student/list、/teacher/list、/sc/add、/log/operationList 均为 403",
    "test_student_cannot_batch_input_score": "学生调用 POST /sc/batchInput 被权限过滤器拦截为 403，不进入 Controller",
    "test_my_courses_and_report": "学生查看已选课程与成绩单：已选 4 门，含加权均分、GPA、年级排名",
    "test_enroll_conflict_and_drop_flow": "选课到时间冲突再退课：cid 9 选课成功，cid 15 返回 code=409 选课时间冲突，退课恢复 4 门",
    "test_repeat_enroll_same_course_is_idempotent": "重复选同一门课：首次 200，第二次 code=500 且提示已选过",
    "test_enroll_nonexistent_course": "选不存在的课程返回 code=500，提示课程不存在",
    "test_drop_scored_course_forbidden": "退已有成绩的课程返回 code=500，提示已有成绩不可退",
    "test_concurrent_duplicate_enroll_only_one_succeeds": "5 线程并发选同一门课：恰好 1 个 code=200，其余 code=500，最终只多 1 门",
    "test_concurrent_conflicting_enroll_only_one_wins": "2 线程并发选两门时间冲突课程：恰好 1 个 code=200、1 个 code=409，最终只多 1 门",
    "test_teacher_score_view_and_batch_input_validation": "教师成绩查询与批量录入：分数 120 与格式错误行被跳过，录入非本人课程 403 越权拦截",
    "test_apply_then_teacher_approve_enrolls_and_logs": "学生提交选课申请后任课教师审批通过：状态 APPROVED 并自动落选课，写审批日志与 outbox",
    "test_duplicate_pending_rejected_and_withdraw_allows_reapply": "已有待处理申请时重复申请返回 409；撤回后可重新申请并得到新 applyId",
    "test_draft_then_submit_and_admin_approve": "存草稿 DRAFT 后提交为 PENDING，管理员审批通过为 APPROVED",
    "test_reject_does_not_enroll_and_writes_outbox": "审批驳回后状态 REJECTED 不落选课，仍写 outbox 事件；终态再操作返回 409",
    "test_concurrent_approve_only_one_effective": "2 线程并发审批同一申请：恰好 1 个成功为 APPROVED，另 1 个返回 409",
    "test_other_teacher_and_student_cannot_approve": "非任课教师审批返回 code=403 越权拦截；学生访问审批页 HTTP 403",
    "test_approval_mode_blocks_direct_enroll": "审批模式开启时直接调用 /sc/enroll 返回 409 拦截，审批通过后才落选课",
    "test_window_max_courses_and_invalid_config": "时间窗关闭与超门数上限返回 409；开始时间晚于结束时间的非法配置返回 400 且保持原值",
    "test_conflict_check_toggle": "冲突校验开关关闭后可选两门时间冲突课程，重新开启后冲突返回 409",
    "test_integration_outbox_access_and_pages": "集成对账权限与页面：学生教师访问 outbox API 返回 403，管理员可见对账页与配置页，dispatch 可调用",
    "test_anonymous_requests_redirect_to_login": "未登录时 10 个 GET 与 6 个 POST 自助接口均被拦截并跳转登录页",
    "test_logout_invalidates_session": "登出后旧会话访问受保护接口失效，返回 302/401/403",
    "test_login_sql_injection_payload_rejected": "登录用户名或密码带 SQL 注入串被拒绝，登录不生效",
    "test_login_lockout_after_five_failures": "连续 5 次密码错误后返回 code=429 锁定，其他账号不受影响",
    "test_teacher_blocked_from_admin_only_endpoints": "教师访问管理员接口（配置页、对账页、用户列表、日志、retry、dispatch 等）全部返回 HTTP 403",
    "test_apply_params_tampering_ignored_and_own_scope": "申请接口附带 status=APPROVED、sid=999、reviewerId=1、role=admin 均不生效；?sid=999 查询仍只返回本人数据",
    "test_stored_xss_reason_is_escaped": "申请理由写入 img onerror 脚本，学生与教师页面均转义输出为文本，不执行脚本",
    "test_search_sql_injection_is_inert": "/sc/list?sName=单引号 OR 1=1 在教师与管理员路径下均返回 0 条且无 SQL 报错",
    "test_change_password_checks_old_password_and_strength": "改密时原密码错误或新密码不足 6 位被拒绝，原密码仍可用",
    "test_sensitive_fields_not_exposed": "接口响应中不含 password、salt、secret 等敏感字段",
}


def main():
    rows = []
    seq = 0
    for rel in TEST_FILES:
        path = REPO / rel
        tree = ast.parse(path.read_text(encoding="utf-8"))
        for node in tree.body:
            if isinstance(node, ast.FunctionDef) and node.name.startswith("test_"):
                seq += 1
                name = node.name
                zh = ZH.get(name)
                if not zh:
                    raise SystemExit("缺少中文概述: " + name)
                rows.append({
                    "id": "API-%02d" % seq,
                    "title": zh.split("：")[0][:36],
                    "text": zh + "。测试函数名：" + name.replace("_", " "),
                    "source": "%s:%d" % (rel, node.lineno),
                    "test": name,
                })
    out = ROOT / "kb" / "cases.jsonl"
    with out.open("w", encoding="utf-8", newline="\n") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    print("cases written:", len(rows), "->", out)


if __name__ == "__main__":
    main()
