# -*- coding: utf-8 -*-
"""CourseHub Playwright UI 自动化测试公共 fixture。

运行前请先启动一个关闭验证码的测试实例（不要影响日常使用的 8080）：
    set CAPTCHA_ENABLED=false
    mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8081
再执行：
    COURSEHUB_BASE_URL=http://127.0.0.1:8081 pytest tests/ui -v
"""
import os
import sys

import pytest
from playwright.sync_api import sync_playwright

DEFAULT_BASE_URL = "http://127.0.0.1:8080"
ARTIFACTS_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test-results")


@pytest.fixture(scope="session")
def base_url():
    return os.environ.get("COURSEHUB_BASE_URL", DEFAULT_BASE_URL).rstrip("/")


@pytest.fixture(scope="session")
def browser():
    # Windows 默认复用系统 Edge（自带），免下载 Chromium；Linux/CI 默认用 Playwright 自带 Chromium；
    # 可用 PLAYWRIGHT_CHANNEL=chrome/msedge 或空字符串显式覆盖
    channel = os.environ.get("PLAYWRIGHT_CHANNEL")
    if channel is None:
        channel = "msedge" if sys.platform.startswith("win") else None
    with sync_playwright() as p:
        browser = p.chromium.launch(headless=os.environ.get("HEADED") != "1", channel=channel or None)
        yield browser
        browser.close()


@pytest.fixture
def page(browser, base_url, request):
    context = browser.new_context(
        base_url=base_url,
        viewport={"width": 1440, "height": 900},
        locale="zh-CN",
    )
    page = context.new_page()
    page.set_default_timeout(8000)
    yield page
    rep = getattr(request.node, "rep_call", None)
    if rep is not None and rep.failed:
        os.makedirs(ARTIFACTS_DIR, exist_ok=True)
        safe = request.node.name.replace("/", "_").replace("::", "_")
        page.screenshot(path=os.path.join(ARTIFACTS_DIR, safe + ".png"), full_page=True)
    context.close()


@pytest.hookimpl(hookwrapper=True)
def pytest_runtest_makereport(item, call):
    outcome = yield
    rep = outcome.get_result()
    setattr(item, "rep_" + rep.when, rep)
