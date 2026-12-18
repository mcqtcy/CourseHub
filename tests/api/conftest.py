# -*- coding: utf-8 -*-
"""CourseHub 接口自动化测试 fixtures（pytest + requests）。

默认目标：http://127.0.0.1:8080；测试实例建议用 8081 + CAPTCHA_ENABLED=false。
"""
import os

import pytest
import requests

DEFAULT_BASE = "http://127.0.0.1:8080"
CAPTCHA = "0000"
STUDENT = ("20240001", "123456")
TEACHER = ("T2024001", "123456")
CLEAN_CIDS = (9, 15)  # 测试用无成绩课程：9 机器学习导论、15 线性代数


def pytest_configure(config):
    config.addinivalue_line("markers", "api: CourseHub HTTP 接口自动化用例")


@pytest.fixture(scope="session")
def base_url():
    return os.environ.get("COURSEHUB_BASE_URL", DEFAULT_BASE).rstrip("/")


def login(base_url, username, password):
    s = requests.Session()
    resp = s.post(
        base_url + "/login",
        data={"username": username, "password": password, "captcha": CAPTCHA},
        timeout=10,
    )
    assert resp.status_code == 200, resp.text[:200]
    data = resp.json()
    assert data.get("code") == 200, data
    return s


def drop_test_courses(session, base_url):
    for cid in CLEAN_CIDS:
        try:
            session.post(base_url + "/sc/drop", params={"cid": cid}, timeout=10)
        except requests.RequestException:
            pass


@pytest.fixture
def anon():
    return requests.Session()


@pytest.fixture
def student(base_url):
    s = login(base_url, *STUDENT)
    drop_test_courses(s, base_url)
    yield s
    drop_test_courses(s, base_url)


@pytest.fixture
def teacher(base_url):
    return login(base_url, *TEACHER)
