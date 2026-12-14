package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.UserService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Menu;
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
    @Transactional(rollbackFor = Exception.class)
    public boolean register(String username, String password) {
        return register(username, password, 0);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean register(String username, String password, Integer role) {
        if (username == null || password == null) return false;
        if (userMapper.findByUsername(username.trim()) != null) {
            return false;
        }
        String salt = MD5Util.generateSalt();
        String encrypted = MD5Util.md5WithSalt(password.trim(), salt);

        User user = new User();
        user.setUsername(username.trim());
        user.setPassword(encrypted);
        user.setSalt(salt);
        user.setRole(role == null ? 0 : role);
        int row = userMapper.insert(user);
        if (row > 0 && !Integer.valueOf(1).equals(user.getRole())) {
            initDefaultMenus(user.getId());
        }
        return row > 0;
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void initDefaultMenus(Integer uid) {
        if (!menuMapper.findMenuIdsByUid(uid).isEmpty()) {
            return;
        }
        // 教师/学生的默认菜单：只读的教学与看板页面；用户管理、日志中心仅管理员可见
        for (Menu m : menuMapper.findAll()) {
            String url = m.getUrl();
            if (url == null || url.isEmpty()) {
                continue;
            }
            if (url.startsWith("/user") || url.startsWith("/log")) {
                continue;
            }
            menuMapper.addUserMenu(uid, m.getId());
        }
    }
    @Override
    public List<User> findAll() {
        return userMapper.findAll();
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchRegister(List<User> users) {
        if (users == null || users.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (User u : users) {
            if (u.getUsername() == null || u.getUsername().trim().isEmpty()) {
                continue;
            }
            if (userMapper.findByUsername(u.getUsername().trim()) != null) {
                continue;
            }
            String salt = MD5Util.generateSalt();
            u.setUsername(u.getUsername().trim());
            u.setSalt(salt);
            u.setPassword(MD5Util.md5WithSalt(u.getPassword(), salt));
            int row = userMapper.insert(u);
            if (row > 0 && !Integer.valueOf(1).equals(u.getRole())) {
                initDefaultMenus(u.getId());
            }
            count += row;
        }
        return count;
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
        return userMapper.delete(id) > 0;
    }
}
