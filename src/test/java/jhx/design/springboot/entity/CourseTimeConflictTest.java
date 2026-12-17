package jhx.design.springboot.entity;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 课程表节次与选课时间冲突检测单元测试（覆盖重叠、边界相接、跨天、空值） */
public class CourseTimeConflictTest {

    private Course makeCourse(int cid, String name, Integer day, Integer start, Integer end) {
        Course c = new Course();
        c.setCid(cid);
        c.setCname(name);
        c.setDayOfWeek(day);
        c.setStartSection(start);
        c.setEndSection(end);
        return c;
    }

    @Test
    void sameDayOverlappingShouldConflict() {
        Course c1 = makeCourse(1, "Java程序设计", 1, 1, 2);
        Course c2 = makeCourse(5, "数据结构", 1, 2, 3);
        assertTrue(c1.hasTimeConflict(c2));
        assertTrue(c2.hasTimeConflict(c1));
    }

    @Test
    void sameDayAdjacentSectionsShouldConflict() {
        // 业务规则：区间重叠含相接（1-2节与3-4节不重叠，1-2节与2-3节相接冲突）
        Course c1 = makeCourse(1, "Java程序设计", 1, 1, 2);
        Course c2 = makeCourse(2, "数据库原理", 1, 3, 4);
        assertFalse(c1.hasTimeConflict(c2));
    }

    @Test
    void differentDaysShouldNotConflict() {
        Course c1 = makeCourse(1, "Java程序设计", 1, 1, 2);
        Course c2 = makeCourse(3, "高等数学", 2, 1, 2);
        assertFalse(c1.hasTimeConflict(c2));
    }

    @Test
    void containedIntervalShouldConflict() {
        Course outer = makeCourse(1, "大课", 3, 1, 4);
        Course inner = makeCourse(2, "小课", 3, 2, 3);
        assertTrue(outer.hasTimeConflict(inner));
        assertTrue(inner.hasTimeConflict(outer));
    }

    @Test
    void nullScheduleFieldsShouldNotConflict() {
        Course c1 = makeCourse(1, "未排课", null, null, null);
        Course c2 = makeCourse(2, "正常课", 1, 1, 2);
        assertFalse(c1.hasTimeConflict(c2));
        assertFalse(c2.hasTimeConflict(null));
    }
}
