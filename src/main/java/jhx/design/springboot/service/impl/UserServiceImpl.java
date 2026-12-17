package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.UserService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Menu;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.mapper.MenuMapper;
import jhx.design.springboot.mapper.UserMapper;
import jhx.design.springboot.util.MD5Util;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class UserServiceImpl implements UserService {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private MenuMapper menuMapper;

    @Override
    public User login(String username, String password) {
        if (username == null || password == null) return null;
        User user = userMapper.findByUsername(username.trim());
        if (user == null) return null;
        String encryptedInput = MD5Util.md5WithSalt(password.trim(), user.getSalt());
        if (encryptedInput != null && encryptedInput.equals(user.getPassword())) {
            return user;
        }
        return null;
    }

    @Override
    public User findByUsername(String username) {
        if (username == null || username.trim().isEmpty()) return null;
        return userMapper.findByUsername(username.trim());
    }

    @Override
    public User findById(Integer id) {
        if (id == null) return null;
        return userMapper.findById(id);
    }

    @Override
    public User findByRefId(Integer role, Integer refId) {
        if (role == null || refId == null) return null;
        return userMapper.findByRefId(role, refId);
    }

    // ===== 账号与业务身份绑定 =====

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean createAccountForStudent(Student student) {
        if (student == null || student.getSid() == null) return false;
        String account = trim(student.getsNo());
        if (account.isEmpty()) return false;
        return createAccount(account, student.getsName(), User.ROLE_STUDENT, student.getSid());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean createAccountForTeacher(Teacher teacher) {
        if (teacher == null || teacher.getTid() == null) return false;
        String account = trim(teacher.getTNo());
        if (account.isEmpty()) return false;
        return createAccount(account, teacher.getTname(), User.ROLE_TEACHER, teacher.getTid());
    }

    /**
     * 开通账号：登录账号即学号/教工号，初始密码 123456，每个账号单独生成盐，
     * 因此即使初始密码相同，库里的密文也互不相同。
     */
    private boolean createAccount(String account, String realName, Integer role, Integer refId) {
        if (userMapper.findByUsername(account) != null) {
            return false;
        }
        if (userMapper.findByRefId(role, refId) != null) {
            return false;
        }
        String salt = MD5Util.generateSalt();
        User user = new User();
        user.setUsername(account);
        user.setSalt(salt);
        user.setPassword(MD5Util.md5WithSalt(DEFAULT_PASSWORD, salt));
        user.setRole(role);
        user.setRefId(refId);
        user.setRealName(trim(realName));
        int row = userMapper.insert(user);
        if (row > 0) {
            initDefaultMenus(user.getId(), role);
        }
        return row > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean createAdminAccount(String username, String realName) {
        String account = trim(username);
        if (account.isEmpty()) {
            account = nextAdminName();
        }
        if (userMapper.findByUsername(account) != null) {
            return false;
        }
        String salt = MD5Util.generateSalt();
        User user = new User();
        user.setUsername(account);
        user.setSalt(salt);
        user.setPassword(MD5Util.md5WithSalt(DEFAULT_PASSWORD, salt));
        user.setRole(User.ROLE_ADMIN);
        user.setRefId(null);
        user.setRealName(trim(realName));
        int row = userMapper.insert(user);
        if (row > 0) {
            initDefaultMenus(user.getId(), User.ROLE_ADMIN);
        }
        return row > 0;
    }

    /** 自动生成不冲突的管理员账号名 */
    private String nextAdminName() {
        for (int i = 2; i < 1000; i++) {
            String name = "admin" + i;
            if (userMapper.findByUsername(name) == null) {
                return name;
            }
        }
        return "admin" + System.currentTimeMillis();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncAccountForStudent(Student student) {
        if (student == null || student.getSid() == null) return;
        User account = userMapper.findByRefId(User.ROLE_STUDENT, student.getSid());
        if (account == null) {
            // 还没有账号（例如历史数据），此时补开一个
            createAccountForStudent(student);
            return;
        }
        String newAccount = trim(student.getsNo());
        if (!newAccount.isEmpty() && !newAccount.equals(account.getUsername())) {
            // 学号改了 → 同步登录账号；若新学号已被别的账号占用则保留原账号，避免冲突
            if (userMapper.findByUsername(newAccount) == null) {
                userMapper.updateUsername(account.getId(), newAccount);
            }
        }
        String newName = trim(student.getsName());
        if (!newName.isEmpty() && !newName.equals(account.getRealName())) {
            userMapper.updateRealName(account.getId(), newName);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncAccountForTeacher(Teacher teacher) {
        if (teacher == null || teacher.getTid() == null) return;
        User account = userMapper.findByRefId(User.ROLE_TEACHER, teacher.getTid());
        if (account == null) {
            createAccountForTeacher(teacher);
            return;
        }
        String newAccount = trim(teacher.getTNo());
        if (!newAccount.isEmpty() && !newAccount.equals(account.getUsername())) {
            if (userMapper.findByUsername(newAccount) == null) {
                userMapper.updateUsername(account.getId(), newAccount);
            }
        }
        String newName = trim(teacher.getTname());
        if (!newName.isEmpty() && !newName.equals(account.getRealName())) {
            userMapper.updateRealName(account.getId(), newName);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeAccountForStudent(Integer sid) {
        removeAccount(User.ROLE_STUDENT, sid);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeAccountForTeacher(Integer tid) {
        removeAccount(User.ROLE_TEACHER, tid);
    }

    private void removeAccount(Integer role, Integer refId) {
        if (refId == null) return;
        User account = userMapper.findByRefId(role, refId);
        if (account == null) return;
        userMapper.delete(account.getId());
        menuMapper.deleteByUid(account.getId());
    }

    // ===== 密码 =====

    @Override
    public boolean verifyPassword(Integer uid, String rawPassword) {
        if (uid == null || rawPassword == null) return false;
        User user = userMapper.findById(uid);
        if (user == null || user.getSalt() == null) return false;
        String encrypted = MD5Util.md5WithSalt(rawPassword.trim(), user.getSalt());
        return encrypted != null && encrypted.equals(user.getPassword());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean changePassword(Integer uid, String oldPassword, String newPassword) {
        if (uid == null || oldPassword == null || newPassword == null) return false;
        User user = userMapper.findById(uid);
        if (user == null) return false;
        String oldEncrypted = MD5Util.md5WithSalt(oldPassword.trim(), user.getSalt());
        if (oldEncrypted == null || !oldEncrypted.equals(user.getPassword())) {
            return false;
        }
        String newRaw = newPassword.trim();
        if (newRaw.length() < 6) {
            return false;
        }
        if (newRaw.equals(oldPassword.trim())) {
            return false;
        }
        // 换新盐：旧密文立即失效，只有新密码能登录
        String salt = MD5Util.generateSalt();
        return userMapper.updatePassword(uid, MD5Util.md5WithSalt(newRaw, salt), salt) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean resetPassword(Integer uid, String initPassword) {
        if (uid == null) return false;
        String raw = (initPassword == null || initPassword.trim().isEmpty())
                ? DEFAULT_PASSWORD : initPassword.trim();
        String salt = MD5Util.generateSalt();
        return userMapper.updatePassword(uid, MD5Util.md5WithSalt(raw, salt), salt) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void initDefaultMenus(Integer uid, Integer role) {
        if (uid == null) return;
        if (!menuMapper.findMenuIdsByUid(uid).isEmpty()) {
            return;
        }
        for (Menu m : menuMapper.findAll()) {
            String url = m.getUrl();
            if (url == null || url.isEmpty()) {
                continue;
            }
            if (!allowedByRole(url, role)) {
                continue;
            }
            menuMapper.addUserMenu(uid, m.getId());
        }
    }

    /** 按角色分配默认菜单：教师管教学数据，学生只看课程/成绩/推荐 */
    private boolean allowedByRole(String url, Integer role) {
        if (role != null && role == User.ROLE_ADMIN) {
            return true;
        }
        if (role != null && role == User.ROLE_TEACHER) {
            return url.startsWith("/student") || url.startsWith("/teacher") || url.startsWith("/course")
                    || url.startsWith("/sc") || url.startsWith("/chart") || url.startsWith("/recommend");
        }
        return url.startsWith("/course") || url.startsWith("/sc") || url.startsWith("/chart")
                || url.startsWith("/recommend");
    }

    @Override
    public List<User> findAll() {
        return userMapper.findAll();
    }

    @Override
    public PageInfo<User> findPage(int pageNum, int pageSize, String keyword) {
        PageHelper.startPage(pageNum, pageSize);
        List<User> list = userMapper.findPageList(keyword);
        return new PageInfo<>(list);
    }

    @Override
    public List<Menu> findAllMenus() {
        return menuMapper.findAll();
    }

    @Override
    public List<Integer> findMenuIds(Integer uid) {
        return menuMapper.findMenuIdsByUid(uid);
    }

    @Override
    public List<Menu> findMenusByUid(Integer uid) {
        return menuMapper.findMenusByUid(uid);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveMenus(Integer uid, List<Integer> mids) {
        menuMapper.deleteByUid(uid);
        if (mids != null) {
            for (Integer mid : mids) {
                menuMapper.addUserMenu(uid, mid);
            }
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateRole(Integer id, Integer role) {
        return userMapper.updateRole(id, role) > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteUser(Integer id) {
        if (id == null) return false;
        boolean ok = userMapper.delete(id) > 0;
        if (ok) {
            menuMapper.deleteByUid(id);
        }
        return ok;
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
