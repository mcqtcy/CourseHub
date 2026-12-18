# -*- coding: utf-8 -*-
"""CourseHub 课程管理系统 UI 自动化测试（Playwright + pytest）。

覆盖 9 条核心场景：
1. 登录页空值校验与验证码提示
2. 不存在账号登录失败提示
3. 学生登录成功与首页身份展示
4. 学生查看已选/可选课程与成绩单
5. 学生选课成功 → 时间冲突拦截（409）→ 退课恢复（清理数据）
6. 学生越权访问管理页返回 403
7. 教师成绩列表搜索与工具栏按钮
8. 修改密码前端/服务端校验（不实际改密）
9. 管理员操作日志页可访问

需要测试实例关闭验证码（CAPTCHA_ENABLED=false），见 README。
"""
import re
import uuid

from playwright.sync_api import expect

CAPTCHA = "0000"


def login(page, username, password):
    page.goto("/login")
    page.fill("#username", username)
    page.fill("#password", password)
    page.fill("#captcha", CAPTCHA)
    page.click("#btnLogin")
    page.wait_for_url(re.compile(r"/home$"))


def test_login_page_validation(page):
    page.goto("/login")
    expect(page.locator("#btnLogin")).to_be_visible()

    page.click("#btnLogin")
    expect(page.locator("#msg")).to_have_text("请输入学号/教工号和密码")

    page.fill("#username", "20240001")
    page.fill("#password", "123456")
    page.click("#btnLogin")
    expect(page.locator("#msg")).to_have_text("请输入验证码")


def test_login_failure_with_unknown_user(page):
    username = "uitest_" + uuid.uuid4().hex[:8]
    page.goto("/login")
    page.fill("#username", username)
    page.fill("#password", "wrong-password")
    page.fill("#captcha", CAPTCHA)
    page.click("#btnLogin")
    expect(page.locator("#msg")).to_contain_text("学号/教工号或密码错误")


def test_student_login_and_home(page):
    login(page, "20240001", "123456")
    expect(page.locator(".top-bar")).to_contain_text("冯明")
    expect(page.locator(".role-badge")).to_have_text("学生")
    expect(page.locator(".menu")).to_be_visible()


def test_student_my_courses_and_report(page):
    login(page, "20240001", "123456")

    page.goto("/sc/myCourses")
    expect(page.locator("h3")).to_have_text("我的选课")
    expect(page.locator("body")).to_contain_text("已选课程（4 门）")
    expect(page.locator("body")).to_contain_text("Java程序设计")
    expect(page.locator("body")).to_contain_text("已出成绩不可退")
    expect(page.locator("body")).to_contain_text("可选课程")

    page.goto("/sc/report")
    expect(page.locator("body")).to_contain_text("加权均分")
    expect(page.locator("body")).to_contain_text("平均绩点 GPA")
    expect(page.locator("body")).to_contain_text("已修学分")
    expect(page.locator("body")).to_contain_text("年级排名")
    expect(page.locator("table")).to_contain_text("Java程序设计")
    expect(page.locator("table")).to_contain_text("优秀")


def test_student_enroll_conflict_and_drop_flow(page, base_url):
    login(page, "20240001", "123456")

    # 清理上次异常中断可能遗留的数据（9 = 机器学习导论，无成绩）
    page.context.request.post(base_url + "/sc/drop?cid=9")
    page.goto("/sc/myCourses")
    expect(page.locator("body")).to_contain_text("已选课程（4 门）")

    dialogs = []
    page.on("dialog", lambda d: (dialogs.append(d.message), d.accept()))

    try:
        # 1) 选课成功：9 机器学习导论（周五 1-2 节）
        with page.expect_response(lambda r: "/sc/enroll" in r.url) as resp_info:
            page.locator("button.btn-add[data-cid='9']").click()
        assert resp_info.value.status == 200
        expect(page.locator("body")).to_contain_text("已选课程（5 门）")
        expect(page.locator("button.btn-del[data-cid='9']")).to_be_visible()

        # 2) 时间冲突：15 线性代数（同为周五 1-2 节）→ 后端返回 409
        with page.expect_response(lambda r: "/sc/enroll" in r.url) as conflict_info:
            page.locator("button.btn-add[data-cid='15']").click()
        assert conflict_info.value.json()["code"] == 409
        assert any("选课时间冲突" in m for m in dialogs), dialogs
        expect(page.locator("button.btn-add[data-cid='15']")).to_be_visible()

        # 3) 退课恢复
        with page.expect_response(lambda r: "/sc/drop" in r.url) as drop_info:
            page.locator("button.btn-del[data-cid='9']").click()
        assert drop_info.value.status == 200
        expect(page.locator("body")).to_contain_text("已选课程（4 门）")
        expect(page.locator("button.btn-add[data-cid='9']")).to_be_visible()
    finally:
        page.context.request.post(base_url + "/sc/drop?cid=9")


def test_student_forbidden_admin_pages(page):
    login(page, "20240001", "123456")
    # 学生只读：/sc/list 由菜单放行；未授权菜单与写入口应返回 403
    for path in ("/student/list", "/teacher/list", "/sc/add", "/log/operationList"):
        resp = page.goto(path)
        assert resp.status == 403, (path, resp.status)
        expect(page.locator("body")).to_contain_text("403 没有权限")


def test_teacher_score_search(page):
    login(page, "T2024001", "123456")
    expect(page.locator(".top-bar")).to_contain_text("张教授")
    expect(page.locator(".role-badge")).to_have_text("教师")

    resp = page.goto("/sc/list")
    assert resp.status == 200
    expect(page.locator("h3").first).to_have_text("成绩信息管理")
    expect(page.locator("button", has_text="批量录入成绩")).to_be_visible()
    expect(page.locator("a.btn-add", has_text="新增成绩记录")).to_be_visible()

    page.fill("input[name='sName']", "冯明")
    page.click("button[type='submit']")
    expect(page.locator("table")).to_contain_text("冯明")
    expect(page.locator("table")).to_contain_text("Java程序设计")


def test_change_password_validation(page):
    login(page, "20240001", "123456")
    page.goto("/account/changePassword")

    page.fill("#oldPassword", "123456")
    page.fill("#newPassword", "abc123")
    page.fill("#confirmPassword", "abc124")
    page.click("#btnSave")
    expect(page.locator("#msg")).to_have_text("两次输入的新密码不一致")

    page.fill("#oldPassword", "000000")
    page.fill("#newPassword", "abc12345")
    page.fill("#confirmPassword", "abc12345")
    page.click("#btnSave")
    expect(page.locator("#msg")).to_have_text("原密码错误")


def test_admin_operation_log(page):
    login(page, "admin", "123456")
    expect(page.locator(".role-badge")).to_have_text("管理员")

    resp = page.goto("/log/operationList")
    assert resp.status == 200
    expect(page.locator("h3")).to_contain_text("操作日志查询")
    expect(page.locator("input[name='keyword']")).to_be_visible()
    expect(page.locator("select[name='role']")).to_be_visible()
    expect(page.locator("body")).to_contain_text("共")
