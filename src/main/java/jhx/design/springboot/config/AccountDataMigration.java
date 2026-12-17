package jhx.design.springboot.config;

import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.StudentService;
import jhx.design.springboot.service.TeacherService;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.util.MD5Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 账号体系升级（启动时自动执行，幂等）：
 * 1) 给 t_student 加学号 s_no、t_teacher 加教工号 t_no、t_user 加姓名 real_name；
 * 2) 给历史学生/教师回填学号/教工号；
 * 3) 把已有账号的登录账号同步成学号/教工号，并换成各自独立的盐（密文互不相同）；
 * 4) 删除与任何学生/教师都不关联的无用账号；
 * 5) 为还没有账号的学生/教师开通账号（账号=学号/教工号，初始密码 123456）。
 *
 * 关闭方式：coursehub.account-migration.enabled=false
 */
@Component
@ConditionalOnProperty(name = "coursehub.account-migration.enabled", havingValue = "true", matchIfMissing = true)
public class AccountDataMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AccountDataMigration.class);

    private static final String DEFAULT_PASSWORD = "123456";

    private final JdbcTemplate jdbcTemplate;
    private final UserService userService;
    private final StudentService studentService;
    private final TeacherService teacherService;

    public AccountDataMigration(JdbcTemplate jdbcTemplate,
                                UserService userService,
                                StudentService studentService,
                                TeacherService teacherService) {
        this.jdbcTemplate = jdbcTemplate;
        this.userService = userService;
        this.studentService = studentService;
        this.teacherService = teacherService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (!tableExists("t_user") || !tableExists("t_student") || !tableExists("t_teacher")) {
                log.warn("[账号升级] 基础表不存在，跳过迁移");
                return;
            }
            upgradeSchema();
            backfillNumbers();
            syncExistingAccounts();
            removeOrphanAccounts();
            openMissingAccounts();
            log.info("[账号升级] 完成：账号即学号/教工号，初始密码 {}", DEFAULT_PASSWORD);
        } catch (Exception e) {
            log.warn("[账号升级] 迁移未完成：{}", e.getMessage());
        }
    }

    /** 表结构升级 */
    private void upgradeSchema() {
        ensureColumn("t_student", "s_no", "varchar(20) default null comment '学号（登录账号）'");
        ensureColumn("t_teacher", "t_no", "varchar(20) default null comment '教工号（登录账号）'");
        ensureColumn("t_user", "real_name", "varchar(20) default null comment '姓名'");
        ensureIndex("t_student", "uk_student_sno", "s_no");
        ensureIndex("t_teacher", "uk_teacher_tno", "t_no");
        // 老库缺这两组列，mapper 会写它们：缺了新增教师/新增课程会直接报 Unknown column
        ensureColumn("t_teacher", "t_sex", "varchar(4) default null comment '性别'");
        ensureColumn("t_course", "day_of_week", "int default 1 comment '星期1-7'");
        ensureColumn("t_course", "start_section", "int default 1 comment '开始节次'");
        ensureColumn("t_course", "end_section", "int default 2 comment '结束节次'");
        backfillCourseTimes();
        // 管理员没有关联师生，给个显示名
        jdbcTemplate.update("update t_user set real_name = '系统管理员' "
                + "where role = 1 and (real_name is null or real_name = '')");
    }

    /** 课程上课时间：cid → 星期、开始节次、结束节次，与初始脚本一致 */
    private static final int[][] COURSE_TIMES = {
            {1, 1, 1, 2}, {2, 1, 3, 4}, {3, 2, 1, 2}, {4, 2, 3, 4}, {5, 3, 1, 2},
            {6, 3, 3, 4}, {7, 4, 1, 2}, {8, 4, 3, 4}, {9, 5, 1, 2}, {10, 5, 3, 4},
            {11, 1, 5, 6}, {12, 2, 5, 6}, {13, 3, 5, 6}, {14, 4, 5, 6}, {15, 5, 1, 2}
    };

    /** 老库的课程没有上课时间，回填后选课时间冲突检测才会生效 */
    private void backfillCourseTimes() {
        for (int[] row : COURSE_TIMES) {
            jdbcTemplate.update("update t_course set day_of_week = ?, start_section = ?, end_section = ? "
                            + "where cid = ? and (day_of_week is null or start_section is null or end_section is null)",
                    row[1], row[2], row[3], row[0]);
        }
    }

    private void ensureColumn(String table, String column, String ddl) {
        if (columnExists(table, column)) {
            return;
        }
        jdbcTemplate.execute("alter table " + table + " add column " + column + " " + ddl);
        log.info("[账号升级] {} 新增字段 {}", table, column);
    }

    private void ensureIndex(String table, String indexName, String column) {
        String sql = "select count(*) from information_schema.statistics "
                + "where table_schema = database() and table_name = ? and index_name = ?";
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, table, indexName);
        if (count != null && count > 0) {
            return;
        }
        try {
            jdbcTemplate.execute("create unique index " + indexName + " on " + table + " (" + column + ")");
            log.info("[账号升级] {} 新增唯一索引 {}", table, indexName);
        } catch (Exception e) {
            log.warn("[账号升级] {} 创建唯一索引 {} 失败：{}", table, indexName, e.getMessage());
        }
    }

    /** 回填学号/教工号 */
    private void backfillNumbers() {
        List<Map<String, Object>> students = jdbcTemplate.queryForList(
                "select sid from t_student where s_no is null or s_no = ''");
        for (Map<String, Object> row : students) {
            int sid = ((Number) row.get("sid")).intValue();
            String no = nextFreeStudentNo(sid);
            jdbcTemplate.update("update t_student set s_no = ? where sid = ?", no, sid);
        }
        List<Map<String, Object>> teachers = jdbcTemplate.queryForList(
                "select tid from t_teacher where t_no is null or t_no = ''");
        for (Map<String, Object> row : teachers) {
            int tid = ((Number) row.get("tid")).intValue();
            String no = nextFreeTeacherNo(tid);
            jdbcTemplate.update("update t_teacher set t_no = ? where tid = ?", no, tid);
        }
    }

    private String nextFreeStudentNo(int sid) {
        int seq = sid;
        String candidate = String.format("2024%04d", seq);
        while (countWhere("select count(*) from t_student where s_no = ?", candidate) > 0) {
            candidate = String.format("2024%04d", ++seq);
        }
        return candidate;
    }

    private String nextFreeTeacherNo(int tid) {
        int seq = tid;
        String candidate = String.format("T2024%03d", seq);
        while (countWhere("select count(*) from t_teacher where t_no = ?", candidate) > 0) {
            candidate = String.format("T2024%03d", ++seq);
        }
        return candidate;
    }

    /** 已有账号：登录账号同步为学号/教工号，并换成独立盐（初始密码保持 123456） */
    private void syncExistingAccounts() {
        List<Map<String, Object>> users = jdbcTemplate.queryForList(
                "select id, username, role, ref_id, salt from t_user where ref_id is not null and role in (0, 2)");
        if (users.isEmpty()) {
            return;
        }
        // 先改临时名，避免唯一索引冲突
        for (Map<String, Object> row : users) {
            int id = ((Number) row.get("id")).intValue();
            jdbcTemplate.update("update t_user set username = ? where id = ?", "__mig_" + id, id);
        }
        for (Map<String, Object> row : users) {
            int id = ((Number) row.get("id")).intValue();
            int role = ((Number) row.get("role")).intValue();
            int refId = ((Number) row.get("ref_id")).intValue();
            String account = null;
            String realName = null;
            if (role == User.ROLE_STUDENT) {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "select s_no, s_name from t_student where sid = ?", refId);
                if (!rows.isEmpty()) {
                    account = str(rows.get(0).get("s_no"));
                    realName = str(rows.get(0).get("s_name"));
                }
            } else {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "select t_no, t_name from t_teacher where tid = ?", refId);
                if (!rows.isEmpty()) {
                    account = str(rows.get(0).get("t_no"));
                    realName = str(rows.get(0).get("t_name"));
                }
            }
            if (account == null || account.isEmpty()) {
                continue;
            }
            if (countWhere("select count(*) from t_user where username = ? and id <> ?", account, id) > 0) {
                log.warn("[账号升级] 账号 {} 已被占用，账号 id={} 保持原名", account, id);
                continue;
            }
            String oldSalt = str(row.get("salt"));
            boolean sharedSalt = oldSalt.isEmpty()
                    || countWhere("select count(*) from t_user where salt = ?", oldSalt) > 1;
            if (sharedSalt) {
                // 历史遗留的共享盐：换成独立盐，初始密码仍是 123456，密文从此互不相同
                String salt = MD5Util.generateSalt();
                String encrypted = MD5Util.md5WithSalt(DEFAULT_PASSWORD, salt);
                jdbcTemplate.update("update t_user set username = ?, real_name = ?, salt = ?, password = ? where id = ?",
                        account, realName, salt, encrypted, id);
            } else {
                // 已有独立盐：只同步账号名和姓名，绝不碰密码（用户改过的密码必须保留）
                jdbcTemplate.update("update t_user set username = ?, real_name = ? where id = ?",
                        account, realName, id);
            }
        }
    }

    /** 删除与学生/教师都无关联的无用账号 */
    private void removeOrphanAccounts() {
        List<Map<String, Object>> orphans = jdbcTemplate.queryForList(
                "select id from t_user where (ref_id is null and role <> 1) "
                        + "or (role = 0 and ref_id is not null and ref_id not in (select sid from t_student)) "
                        + "or (role = 2 and ref_id is not null and ref_id not in (select tid from t_teacher))");
        if (orphans.isEmpty()) {
            return;
        }
        List<Integer> ids = new ArrayList<>();
        for (Map<String, Object> row : orphans) {
            ids.add(((Number) row.get("id")).intValue());
        }
        for (Integer id : ids) {
            jdbcTemplate.update("delete from t_user_menu where uid = ?", id);
            jdbcTemplate.update("delete from t_user where id = ?", id);
        }
        log.info("[账号升级] 清理无用账号 {} 个", ids.size());
    }

    /** 为还没有账号的学生/教师开通账号 */
    private void openMissingAccounts() {
        int opened = 0;
        for (Student s : studentService.findWithoutAccount()) {
            if (userService.createAccountForStudent(s)) {
                opened++;
            }
        }
        for (Teacher t : teacherService.findWithoutAccount()) {
            if (userService.createAccountForTeacher(t)) {
                opened++;
            }
        }
        if (opened > 0) {
            log.info("[账号升级] 新开通账号 {} 个", opened);
        }
    }

    private boolean tableExists(String table) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from information_schema.tables where table_schema = database() and table_name = ?",
                Integer.class, table);
        return count != null && count > 0;
    }

    private boolean columnExists(String table, String column) {
        Integer count = jdbcTemplate.queryForObject(
                "select count(*) from information_schema.columns where table_schema = database() "
                        + "and table_name = ? and column_name = ?",
                Integer.class, table, column);
        return count != null && count > 0;
    }

    private int countWhere(String sql, Object... args) {
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return count == null ? 0 : count;
    }

    private String str(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
