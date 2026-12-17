package jhx.design.springboot.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CourseControllerEnrollmentTest {

    private static Map<String, Object> row(Object cid, Object cnt) {
        Map<String, Object> m = new HashMap<>();
        m.put("cid", cid);
        m.put("cnt", cnt);
        m.put("cname", "课程" + cid);
        return m;
    }

    @Test
    @DisplayName("统计行转成 cid -> 人数：数字与字符串都能解析")
    void convertsNumericAndStringIds() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row(1, 12));
        rows.add(row("2", "7"));
        Map<Integer, Integer> out = CourseController.toEnrollmentMap(rows);
        assertEquals(2, out.size());
        assertEquals(12, out.get(1));
        assertEquals(7, out.get(2));
    }

    @Test
    @DisplayName("空值、脏值、null 行直接跳过，不影响其他课程")
    void skipsNullDirtyRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(null);
        rows.add(row(3, 5));
        rows.add(row(null, 9));
        rows.add(row(4, null));
        rows.add(row("not-a-number", 2));
        rows.add(row(5, "bad"));
        Map<Integer, Integer> out = CourseController.toEnrollmentMap(rows);
        assertEquals(1, out.size());
        assertEquals(5, out.get(3));
    }

    @Test
    @DisplayName("null 列表返回空 Map，不抛异常")
    void nullListReturnsEmptyMap() {
        assertTrue(CourseController.toEnrollmentMap(null).isEmpty());
    }
}
