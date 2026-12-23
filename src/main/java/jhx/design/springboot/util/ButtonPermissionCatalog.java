package jhx.design.springboot.util;

import jhx.design.springboot.entity.User;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 按钮级权限码目录：菜单解决「能看哪些页面」，这里解决「页面里哪些按钮能点 + 对应接口能不能调」。
 * 同一份权限码同时用于：
 *   1) UserRealm 授予 Shiro 权限，Controller 写接口用 @RequiresPermissions 在后端强制校验；
 *   2) 全局 Model 属性 perms，Thymeleaf 模板按权限码控制按钮显隐。
 * 权限口径：管理员拥有全部；教师可维护教学数据，但不能删除课程（删除只给管理员）；
 * 学生只读，没有任何写按钮权限码。
 */
public final class ButtonPermissionCatalog {

    public static final String COURSE_ADD = "course:add";
    public static final String COURSE_EDIT = "course:edit";
    public static final String COURSE_DELETE = "course:delete";
    public static final String COURSE_IMPORT = "course:import";
    public static final String COURSE_EXPORT = "course:export";

    public static final String SCORE_ADD = "score:add";
    public static final String SCORE_EDIT = "score:edit";
    public static final String SCORE_DELETE = "score:delete";
    public static final String SCORE_IMPORT = "score:import";
    public static final String SCORE_EXPORT = "score:export";

    private static final Set<String> TEACHER_PERMS;

    static {
        Set<String> p = new LinkedHashSet<>();
        p.add(COURSE_ADD);
        p.add(COURSE_EDIT);
        p.add(COURSE_IMPORT);
        p.add(COURSE_EXPORT);
        p.add(SCORE_ADD);
        p.add(SCORE_EDIT);
        p.add(SCORE_DELETE);
        p.add(SCORE_IMPORT);
        p.add(SCORE_EXPORT);
        TEACHER_PERMS = Collections.unmodifiableSet(p);
    }

    private ButtonPermissionCatalog() {
    }

    /** 返回该角色拥有的按钮权限码集合；管理员返回 "*"，Shiro 通配符匹配全部权限 */
    public static Set<String> permissionsForRole(Integer role) {
        if (role != null && role == User.ROLE_ADMIN) {
            Set<String> all = new LinkedHashSet<>();
            all.add("*");
            return all;
        }
        if (role != null && role == User.ROLE_TEACHER) {
            return TEACHER_PERMS;
        }
        return Collections.emptySet();
    }

    /** 页面判断按钮显隐时用这个（管理员 * 视为拥有全部） */
    public static boolean hasPermission(Set<String> perms, String code) {
        return perms != null && (perms.contains("*") || perms.contains(code));
    }
}