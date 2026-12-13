# -*- coding: utf-8 -*-
"""Regenerate deterministic seed data for CourseHub.

Replaces the t_student / t_course / t_sc INSERT blocks in sql/course_sys.sql.
Uses a fixed seed, so the dataset is reproducible on any machine.

Enrollment structure mirrors real course selection: each student takes the
core courses of their major plus one direction package. Courses inside a
package co-occur strongly but are not globally popular, so item-based CF has
a real signal beyond popularity. Scores are sampled from a normal distribution
and rounded to 0.5, with values clamped to [50, 100].

Usage:
    python tools/gen_seed_data.py
"""
import os
import random
import re

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SQL = os.path.join(ROOT, "sql", "course_sys.sql")
SEED = 20261213

COURSES = [
    (1, "Java程序设计", 4.0, 1),
    (2, "数据库原理", 3.5, 2),
    (3, "高等数学", 5.0, 3),
    (4, "Web开发技术", 3.0, 1),
    (5, "数据结构", 4.0, 1),
    (6, "操作系统", 4.0, 1),
    (7, "计算机网络", 3.5, 2),
    (8, "概率论与数理统计", 3.5, 3),
    (9, "机器学习导论", 3.0, 2),
    (10, "编译原理", 4.0, 1),
    (11, "数据仓库与数据挖掘", 3.0, 2),
    (12, "计算机图形学", 3.0, 1),
    (13, "软件工程", 3.0, 2),
    (14, "离散数学", 3.5, 3),
    (15, "人工智能导论", 3.0, 2),
    (16, "移动应用开发", 3.0, 1),
]

# major -> (core course ids, [direction packages])
MAJORS = {
    "计算机科学与技术": ([1, 5, 2], [[6, 7, 10], [8, 9, 15], [4, 12, 14]]),
    "软件工程": ([1, 5, 4], [[2, 7, 13], [12, 16, 13], [3, 14, 15]]),
    "数学与应用数学": ([3, 8], [[14, 9, 11], [5, 15, 11], [2, 14, 13]]),
    "信息管理": ([2, 4], [[3, 11, 8], [13, 3, 15], [1, 8, 14]]),
}
MAJOR_PLAN = [("计算机科学与技术", 24), ("软件工程", 18),
              ("数学与应用数学", 10), ("信息管理", 8)]

SURNAMES = list("王李张刘陈杨黄赵吴周徐孙马朱胡郭何高林罗郑梁谢宋唐许韩冯邓曹彭曾")
GIVEN = ["伟", "芳", "娜", "敏", "静", "丽", "强", "磊", "洋", "艳", "勇", "军",
         "杰", "娟", "涛", "明", "超", "秀英", "霞", "平", "刚", "桂英", "文", "辉",
         "嘉怡", "子涵", "雨泽", "思远", "欣妍", "梓萱", "浩然", "一诺", "晨曦", "语桐"]


def make_names(n):
    names = set()
    while len(names) < n:
        names.add(random.choice(SURNAMES) + random.choice(GIVEN))
    return sorted(names)


def score():
    s = int(round(random.gauss(78, 9) * 2) / 2)
    return min(100.0, max(50.0, float(s)))


def main():
    random.seed(SEED)
    total = sum(cnt for _, cnt in MAJOR_PLAN)
    names = iter(make_names(total))

    students = []
    enrollments = []
    sid = 0
    for major, count in MAJOR_PLAN:
        core, packages = MAJORS[major]
        gender_cycle = ["男", "女"]
        for k in range(count):
            sid += 1
            students.append((sid, next(names), gender_cycle[k % 2], major))
            courses = list(core) + list(random.choice(packages))
            for cid in sorted(set(courses)):
                enrollments.append((sid, cid, score()))

    def rows_student():
        return "\n".join("(%d,'%s','%s','%s')" % r for r in students)

    def rows_course():
        return "\n".join("('%s',%s,%d)" % (name, ("%.1f" % credit), tid)
                         for _, name, credit, tid in COURSES)

    def rows_sc():
        return "\n".join("(%d,%d,%s)" % (sid, cid, ("%.1f" % sc))
                         for sid, cid, sc in enrollments)

    with open(SQL, encoding="utf-8") as f:
        text = f.read()

    text, n1 = re.subn(
        r"INSERT INTO t_student\([^)]*\) VALUES\s*.*?;",
        "INSERT INTO t_student(sid, s_name, s_gender, s_major) VALUES\n" + rows_student() + ";",
        text, flags=re.S)
    text, n2 = re.subn(
        r"INSERT INTO t_course \([^)]*\) VALUES\s*.*?;",
        "INSERT INTO t_course (cname, credit, tid) VALUES\n" + rows_course() + ";",
        text, flags=re.S)
    text, n3 = re.subn(
        r"INSERT INTO t_sc \([^)]*\) VALUES\s*.*?;",
        "INSERT INTO t_sc (sid, cid, score) VALUES\n" + rows_sc() + ";",
        text, flags=re.S)
    if (n1, n2, n3) != (1, 1, 1):
        raise SystemExit("unexpected INSERT block counts: %s" % ((n1, n2, n3),))
    with open(SQL, "w", encoding="utf-8") as f:
        f.write(text)
    print("students=%d courses=%d enrollments=%d" % (len(students), len(COURSES), len(enrollments)))
    print("written to " + SQL)


if __name__ == "__main__":
    main()
