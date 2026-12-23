package jhx.design.springboot.util;

import jhx.design.springboot.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ButtonPermissionCatalogTest {

    @Test
    @DisplayName("管理员拿到通配权限")
    void adminGetsWildcard() {
        Set<String> perms = ButtonPermissionCatalog.permissionsForRole(User.ROLE_ADMIN);
        assertEquals(1, perms.size());
        assertTrue(perms.contains("*"));
    }

    @Test
    @DisplayName("教师能增改导入导出课程和成绩，但不能删课程")
    void teacherCannotDeleteCourse() {
        Set<String> perms = ButtonPermissionCatalog.permissionsForRole(User.ROLE_TEACHER);
        assertTrue(perms.contains(ButtonPermissionCatalog.COURSE_ADD));
        assertTrue(perms.contains(ButtonPermissionCatalog.COURSE_EDIT));
        assertTrue(perms.contains(ButtonPermissionCatalog.COURSE_IMPORT));
        assertTrue(perms.contains(ButtonPermissionCatalog.COURSE_EXPORT));
        assertFalse(perms.contains(ButtonPermissionCatalog.COURSE_DELETE));
        assertTrue(perms.contains(ButtonPermissionCatalog.SCORE_EDIT));
        assertTrue(perms.contains(ButtonPermissionCatalog.SCORE_DELETE));
    }

    @Test
    @DisplayName("学生没有任何后台按钮权限")
    void studentGetsNoButtons() {
        assertTrue(ButtonPermissionCatalog.permissionsForRole(User.ROLE_STUDENT).isEmpty());
        assertTrue(ButtonPermissionCatalog.permissionsForRole(99).isEmpty());
        assertTrue(ButtonPermissionCatalog.permissionsForRole(null).isEmpty());
    }
}