package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Menu;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import java.util.List;


public interface UserService {
    /** 所有账号的初始密码（每个账号独立加盐，密文互不相同） */
    String DEFAULT_PASSWORD = "123456";

    User login(String username, String password);

    User findByUsername(String username);

    /** 按主键查账号 */
    User findById(Integer id);

    /** 按业务身份查账号：role=0 学生(refId=sid)，role=2 教师(refId=tid) */
    User findByRefId(Integer role, Integer refId);

    // ===== 账号与业务身份绑定 =====
    /** 为学生开通账号：登录账号=学号，初始密码 123456 */
    boolean createAccountForStudent(Student student);

    /** 为教师开通账号：登录账号=教工号，初始密码 123456 */
    boolean createAccountForTeacher(Teacher teacher);

    /** 新增管理员账号（不关联师生），账号留空时自动生成 admin2、admin3… */
    boolean createAdminAccount(String username, String realName);

    /** 学号或姓名变更后同步账号 */
    void syncAccountForStudent(Student student);

    void syncAccountForTeacher(Teacher teacher);

    /** 学生/教师删除后解绑并删除其账号 */
    void removeAccountForStudent(Integer sid);

    void removeAccountForTeacher(Integer tid);

    // ===== 密码 =====
    /** 校验明文密码是否与账号当前密码一致 */
    boolean verifyPassword(Integer uid, String rawPassword);

    /** 本人修改密码：校验原密码后写入新密码（同时换盐） */
    boolean changePassword(Integer uid, String oldPassword, String newPassword);

    /** 管理员重置密码为初始密码 */
    boolean resetPassword(Integer uid, String initPassword);

    void initDefaultMenus(Integer uid, Integer role);

    List<User> findAll();

    PageInfo<User> findPage(int pageNum, int pageSize, String keyword);

    List<Menu> findAllMenus();

    List<Integer> findMenuIds(Integer uid);

    List<Menu> findMenusByUid(Integer uid);

    boolean saveMenus(Integer uid, List<Integer> mids);

    boolean updateRole(Integer id, Integer role);

    boolean deleteUser(Integer id);
}
