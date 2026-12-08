package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.entity.Menu;
import java.util.List;


public interface UserService {
    User login(String username, String password);
    boolean register(String username, String password);
    boolean register(String username, String password, Integer role);
    void initDefaultMenus(Integer uid);
    List<User> findAll();
    int batchRegister(List<User> users);
    PageInfo<User> findPage(int pageNum, int pageSize, String keyword);
    List<Menu> findAllMenus();
    List<Integer> findMenuIds(Integer uid);
    List<Menu> findMenusByUid(Integer uid);
    boolean saveMenus(Integer uid, List<Integer> mids);
    boolean updateRole(Integer id, Integer role);
    boolean deleteUser(Integer id);
}
