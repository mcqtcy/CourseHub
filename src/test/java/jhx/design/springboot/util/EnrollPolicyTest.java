package jhx.design.springboot.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EnrollPolicyTest {

    @Test
    @DisplayName("默认配置：冲突校验开、时间窗空、门数 0、审批关闭")
    void defaultsMatchLegacyBehavior() {
        Map<String, String> d = EnrollPolicy.defaults();
        assertEquals("1", d.get(EnrollPolicy.K_CONFLICT));
        assertEquals("", d.get(EnrollPolicy.K_WINDOW_START));
        assertEquals("", d.get(EnrollPolicy.K_WINDOW_END));
        assertEquals("0", d.get(EnrollPolicy.K_MAX_COURSES));
        assertEquals("0", d.get(EnrollPolicy.K_APPROVAL));
        assertEquals("1", d.get(EnrollPolicy.K_WAITLIST));
        assertEquals(6, d.size());
    }

    @Test
    @DisplayName("布尔与整数解析：1/0/on/off/true/false 均可，脏值回退默认")
    void toBoolAndToInt() {
        assertTrue(EnrollPolicy.toBool("1", false));
        assertTrue(EnrollPolicy.toBool("on", false));
        assertTrue(EnrollPolicy.toBool("TRUE", false));
        assertFalse(EnrollPolicy.toBool("0", true));
        assertFalse(EnrollPolicy.toBool("off", true));
        assertFalse(EnrollPolicy.toBool("false", true));
        assertTrue(EnrollPolicy.toBool(null, true));
        assertFalse(EnrollPolicy.toBool("maybe", false));
        assertEquals(3, EnrollPolicy.toInt(" 3 ", 0));
        assertEquals(7, EnrollPolicy.toInt("", 7));
        assertEquals(7, EnrollPolicy.toInt("abc", 7));
    }

    @Test
    @DisplayName("时间窗：两端留空不限制")
    void emptyWindowAllows() {
        assertNull(EnrollPolicy.checkWindow("", "", LocalDateTime.of(2026, 12, 18, 12, 0)));
        assertNull(EnrollPolicy.checkWindow(null, null, LocalDateTime.of(2026, 12, 18, 12, 0)));
    }

    @Test
    @DisplayName("时间窗：未开始、已结束、窗内三种时刻")
    void windowBoundaries() {
        String start = "2026-12-20 08:00:00";
        String end = "2026-12-25 18:00:00";
        String early = EnrollPolicy.checkWindow(start, end, LocalDateTime.of(2026, 12, 19, 23, 59, 59));
        assertNotNull(early);
        assertTrue(early.contains("未开始"), early);
        String late = EnrollPolicy.checkWindow(start, end, LocalDateTime.of(2026, 12, 25, 18, 0, 1));
        assertNotNull(late);
        assertTrue(late.contains("已结束"), late);
        assertNull(EnrollPolicy.checkWindow(start, end, LocalDateTime.of(2026, 12, 20, 8, 0, 0)));
        assertNull(EnrollPolicy.checkWindow(start, end, LocalDateTime.of(2026, 12, 25, 18, 0, 0)));
    }

    @Test
    @DisplayName("时间窗只填日期：开始日按 00:00:00，结束日按 23:59:59")
    void dateOnlyBoundaries() {
        assertNull(EnrollPolicy.checkWindow("2026-12-18", "2026-12-18",
                LocalDateTime.of(2026, 12, 18, 0, 0, 0)));
        assertNull(EnrollPolicy.checkWindow("2026-12-18", "2026-12-18",
                LocalDateTime.of(2026, 12, 18, 23, 59, 59)));
        assertNotNull(EnrollPolicy.checkWindow("2026-12-18", "2026-12-18",
                LocalDateTime.of(2026, 12, 19, 0, 0, 1)));
    }

    @Test
    @DisplayName("配置校验：结束早于开始、非法格式、负门数都被拒；合法配置放行")
    void validateConfig() {
        Map<String, String> ok = new LinkedHashMap<>();
        ok.put(EnrollPolicy.K_CONFLICT, "1");
        ok.put(EnrollPolicy.K_WINDOW_START, "2026-12-20 08:00:00");
        ok.put(EnrollPolicy.K_WINDOW_END, "2026-12-25 18:00:00");
        ok.put(EnrollPolicy.K_MAX_COURSES, "6");
        ok.put(EnrollPolicy.K_APPROVAL, "0");
        assertNull(EnrollPolicy.validateConfig(ok));

        Map<String, String> reversed = new HashMap<>(ok);
        reversed.put(EnrollPolicy.K_WINDOW_END, "2026-12-19 08:00:00");
        assertTrue(EnrollPolicy.validateConfig(reversed).contains("不能早于"));

        Map<String, String> badFormat = new HashMap<>(ok);
        badFormat.put(EnrollPolicy.K_WINDOW_START, "2026/12/20");
        assertTrue(EnrollPolicy.validateConfig(badFormat).contains("时间格式错误"));

        Map<String, String> negative = new HashMap<>(ok);
        negative.put(EnrollPolicy.K_MAX_COURSES, "-1");
        assertTrue(EnrollPolicy.validateConfig(negative).contains("不能为负数"));

        Map<String, String> notInt = new HashMap<>(ok);
        notInt.put(EnrollPolicy.K_MAX_COURSES, "five");
        assertTrue(EnrollPolicy.validateConfig(notInt).contains("整数"));
    }

    @Test
    @DisplayName("门数上限与课程容量：0/null 表示不限，达到或超过上限拒绝")
    void maxCoursesRule() {
        assertNull(EnrollPolicy.checkMaxCourses(0, 99));
        assertNull(EnrollPolicy.checkMaxCourses(-3, 99));
        assertNull(EnrollPolicy.checkMaxCourses(5, 4));
        String denied = EnrollPolicy.checkMaxCourses(5, 5);
        assertNotNull(denied);
        assertTrue(denied.contains("最多 5 门"), denied);
        assertNotNull(EnrollPolicy.checkMaxCourses(5, 6));

        assertNull(EnrollPolicy.checkCapacity(null, 99));
        assertNull(EnrollPolicy.checkCapacity(3, 2));
        String full = EnrollPolicy.checkCapacity(3, 3);
        assertNotNull(full);
        assertTrue(full.contains("3/3"), full);
        assertNotNull(EnrollPolicy.checkCapacity(3, 4));
    }

    @Test
    @DisplayName("坏的时间窗配置不影响选课（按不限处理），不抛异常")
    void malformedWindowIsIgnored() {
        assertNull(EnrollPolicy.checkWindow("not-a-date", "also-bad", LocalDateTime.of(2026, 12, 18, 12, 0)));
    }
}
