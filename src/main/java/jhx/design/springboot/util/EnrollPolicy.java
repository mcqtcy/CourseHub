package jhx.design.springboot.util;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 选课业务规则（客户化配置项）的纯规则判断，不依赖 Spring / 数据库，便于单测。
 * 配置存 t_biz_config，管理员在 /enroll/admin/config 修改后下一次请求即生效（无本地缓存）。
 */
public final class EnrollPolicy {

    public static final String K_CONFLICT = "enroll.conflict_check.enabled";
    public static final String K_WINDOW_START = "enroll.window.start";
    public static final String K_WINDOW_END = "enroll.window.end";
    public static final String K_MAX_COURSES = "enroll.max_courses";
    public static final String K_APPROVAL = "enroll.approval.required";
    public static final String K_WAITLIST = "enroll.waitlist.enabled";

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private EnrollPolicy() {
    }

    /** 默认配置：冲突校验开、时间窗不限、门数不限、不走审批（与升级前行为一致）。 */
    public static Map<String, String> defaults() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(K_CONFLICT, "1");
        m.put(K_WINDOW_START, "");
        m.put(K_WINDOW_END, "");
        m.put(K_MAX_COURSES, "0");
        m.put(K_APPROVAL, "0");
        m.put(K_WAITLIST, "1");
        return m;
    }

    public static String description(String key) {
        switch (key) {
            case K_CONFLICT: return "选课时间冲突校验：1 开启 / 0 关闭";
            case K_WINDOW_START: return "选课时间窗开始（yyyy-MM-dd HH:mm:ss，留空不限）";
            case K_WINDOW_END: return "选课时间窗结束（yyyy-MM-dd HH:mm:ss，留空不限）";
            case K_MAX_COURSES: return "每名学生已选课程门数上限，0 表示不限";
            case K_APPROVAL: return "选课审批模式：1 开启后直接选课被拒、需提交申请单 / 0 关闭";
            case K_WAITLIST: return "容量满时进入候补队列：1 开启（退课时自动递补）/ 0 关闭（满员直接提示）";
            default: return key;
        }
    }

    public static boolean toBool(String value, boolean defaultValue) {
        if (value == null) return defaultValue;
        String v = value.trim();
        if ("1".equals(v) || "true".equalsIgnoreCase(v) || "on".equalsIgnoreCase(v)) return true;
        if ("0".equals(v) || "false".equalsIgnoreCase(v) || "off".equalsIgnoreCase(v)) return false;
        return defaultValue;
    }

    public static int toInt(String value, int defaultValue) {
        if (value == null || value.trim().isEmpty()) return defaultValue;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /** 解析时间窗边界：支持 yyyy-MM-dd HH:mm:ss、ISO 本地时间、yyyy-MM-dd（结束日按当天 23:59:59）。 */
    public static LocalDateTime parseBoundary(String value, boolean endOfDay) {
        String v = value == null ? "" : value.trim();
        if (v.isEmpty()) return null;
        try {
            if (v.length() == 10) {
                LocalDate d = LocalDate.parse(v, DATE);
                return endOfDay ? d.atTime(23, 59, 59) : d.atStartOfDay();
            }
            if (v.contains("T")) {
                return LocalDateTime.parse(v);
            }
            return LocalDateTime.parse(v, DATE_TIME);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("时间格式错误（应为 yyyy-MM-dd HH:mm:ss 或 yyyy-MM-dd）：" + v);
        }
    }

    /** 保存配置前的校验：返回 null 表示合法，否则返回错误提示。 */
    public static String validateConfig(Map<String, String> values) {
        if (values == null) return "配置不能为空";
        String max = values.get(K_MAX_COURSES);
        if (max != null && !max.trim().isEmpty()) {
            try {
                if (Integer.parseInt(max.trim()) < 0) return "选课门数上限不能为负数";
            } catch (NumberFormatException e) {
                return "选课门数上限必须是整数";
            }
        }
        try {
            LocalDateTime start = parseBoundary(values.get(K_WINDOW_START), false);
            LocalDateTime end = parseBoundary(values.get(K_WINDOW_END), true);
            if (start != null && end != null && end.isBefore(start)) {
                return "选课时间窗结束时间不能早于开始时间";
            }
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        return null;
    }

    /**
     * 选课时间窗判断：返回 null 表示允许，否则返回拒绝原因。
     * 未配置（两端都空）或不合法时按不限制处理。
     */
    public static String checkWindow(String startText, String endText, LocalDateTime now) {
        LocalDateTime start;
        LocalDateTime end;
        try {
            start = parseBoundary(startText, false);
            end = parseBoundary(endText, true);
        } catch (IllegalArgumentException e) {
            return null;
        }
        LocalDateTime t = now == null ? LocalDateTime.now() : now;
        if (start != null && t.isBefore(start)) {
            return "选课时间窗未开始（" + DATE_TIME.format(start) + " 开始）";
        }
        if (end != null && t.isAfter(end)) {
            return "选课时间窗已结束（" + DATE_TIME.format(end) + " 截止）";
        }
        return null;
    }

    /** 选课门数上限：maxCourses <= 0 表示不限；返回 null 表示允许。 */
    public static String checkMaxCourses(int maxCourses, int currentSelected) {
        if (maxCourses <= 0) return null;
        if (currentSelected >= maxCourses) {
            return "选课门数已达上限（最多 " + maxCourses + " 门）";
        }
        return null;
    }

    /** 课程容量：capacity 为 null 表示不限（兼容旧数据）；enrolled 为当前已选人数。 */
    public static String checkCapacity(Integer capacity, int enrolled) {
        if (capacity == null) return null;
        if (enrolled >= capacity) {
            return "课程容量已满（" + enrolled + "/" + capacity + "）";
        }
        return null;
    }
}
