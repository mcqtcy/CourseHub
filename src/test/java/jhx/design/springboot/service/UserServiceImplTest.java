package jhx.design.springboot.service;

import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.mapper.MenuMapper;
import jhx.design.springboot.mapper.UserMapper;
import jhx.design.springboot.service.impl.UserServiceImpl;
import jhx.design.springboot.util.MD5Util;
import jhx.design.springboot.util.PasswordUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserServiceImplTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private MenuMapper menuMapper;

    @InjectMocks
    private UserServiceImpl userService;

    private void setUp() {
        MockitoAnnotations.openMocks(this);
    }

    private Student student(String sNo, String sName, Integer sid) {
        Student s = new Student();
        s.setSid(sid);
        s.setsNo(sNo);
        s.setsName(sName);
        return s;
    }

    @Test
    @DisplayName("为学生开号：账号=学号，初始密码 123456，使用 BCrypt 且每次密文不同")
    void createAccountForStudent() {
        setUp();
        when(userMapper.findByUsername("20240001")).thenReturn(null);
        when(userMapper.findByRefId(User.ROLE_STUDENT, 1)).thenReturn(null);
        when(userMapper.insert(any(User.class))).thenAnswer(inv -> {
            inv.getArgument(0, User.class).setId(100);
            return 1;
        });
        when(menuMapper.findMenuIdsByUid(any())).thenReturn(java.util.Collections.emptyList());
        when(menuMapper.findAll()).thenReturn(java.util.Collections.emptyList());

        assertTrue(userService.createAccountForStudent(student("20240001", "冯明", 1)));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User saved = captor.getValue();

        assertEquals("20240001", saved.getUsername());
        assertEquals(User.ROLE_STUDENT, saved.getRole());
        assertEquals(1, saved.getRefId());
        assertEquals("冯明", saved.getRealName());
        assertEquals("", saved.getSalt());
        assertNotEquals("123456", saved.getPassword());
        assertTrue(PasswordUtil.isBcrypt(saved.getPassword()));
        assertTrue(PasswordUtil.matches("123456", saved.getPassword(), saved.getSalt()));
    }

    @Test
    @DisplayName("同一批学生开号，BCrypt 密文各不相同")
    void accountsHaveIndependentSalt() {
        setUp();
        when(userMapper.findByUsername(any())).thenReturn(null);
        when(userMapper.findByRefId(any(), any())).thenReturn(null);
        when(userMapper.insert(any(User.class))).thenAnswer(inv -> {
            inv.getArgument(0, User.class).setId(200);
            return 1;
        });
        when(menuMapper.findMenuIdsByUid(any())).thenReturn(java.util.Collections.emptyList());
        when(menuMapper.findAll()).thenReturn(java.util.Collections.emptyList());

        userService.createAccountForStudent(student("20240001", "冯明", 1));
        userService.createAccountForStudent(student("20240002", "冯杰", 2));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper, times(2)).insert(captor.capture());
        User first = captor.getAllValues().get(0);
        User second = captor.getAllValues().get(1);
        assertTrue(PasswordUtil.isBcrypt(first.getPassword()));
        assertTrue(PasswordUtil.isBcrypt(second.getPassword()));
        assertNotEquals(first.getPassword(), second.getPassword());
    }

    @Test
    @DisplayName("学号已被占用时不重复开号")
    void duplicateAccountRejected() {
        setUp();
        when(userMapper.findByUsername("20240001")).thenReturn(new User());
        assertFalse(userService.createAccountForStudent(student("20240001", "冯明", 1)));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("自助改密：旧 MD5 密码可校验，写入新的 BCrypt 密文，旧密码立即失效")
    void changePasswordRotatesSalt() {
        setUp();
        String oldSalt = "oldsalt123456789";
        User user = new User();
        user.setId(7);
        user.setSalt(oldSalt);
        user.setPassword(MD5Util.md5WithSalt("123456", oldSalt));
        when(userMapper.findById(7)).thenReturn(user);
        when(userMapper.updatePassword(any(), any(), any())).thenReturn(1);

        assertTrue(userService.changePassword(7, "123456", "Abcd1234"));

        ArgumentCaptor<String> pwd = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> salt = ArgumentCaptor.forClass(String.class);
        verify(userMapper).updatePassword(eq(7), pwd.capture(), salt.capture());
        assertEquals("", salt.getValue());
        assertTrue(PasswordUtil.isBcrypt(pwd.getValue()));
        assertTrue(PasswordUtil.matches("Abcd1234", pwd.getValue(), salt.getValue()));
        assertFalse(PasswordUtil.matches("123456", pwd.getValue(), salt.getValue()));
    }

    @Test
    @DisplayName("改密：原密码错误则拒绝")
    void changePasswordRejectsWrongOldPassword() {
        setUp();
        String oldSalt = "oldsalt123456789";
        User user = new User();
        user.setId(7);
        user.setSalt(oldSalt);
        user.setPassword(MD5Util.md5WithSalt("123456", oldSalt));
        when(userMapper.findById(7)).thenReturn(user);

        assertFalse(userService.changePassword(7, "wrongpwd", "Abcd1234"));
        verify(userMapper, never()).updatePassword(any(), any(), any());
    }

    @Test
    @DisplayName("改密：新密码至少 6 位，且不能与原密码相同")
    void changePasswordValidatesNewPassword() {
        setUp();
        String oldSalt = "oldsalt123456789";
        User user = new User();
        user.setId(7);
        user.setSalt(oldSalt);
        user.setPassword(MD5Util.md5WithSalt("123456", oldSalt));
        when(userMapper.findById(7)).thenReturn(user);

        assertFalse(userService.changePassword(7, "123456", "12345"));
        assertFalse(userService.changePassword(7, "123456", "123456"));
        verify(userMapper, never()).updatePassword(any(), any(), any());
    }

    @Test
    @DisplayName("校验密码：明文与库中密文一致才算通过")
    void verifyPassword() {
        setUp();
        String salt = "abc123";
        User user = new User();
        user.setId(9);
        user.setSalt(salt);
        user.setPassword(MD5Util.md5WithSalt("123456", salt));
        when(userMapper.findById(9)).thenReturn(user);

        assertTrue(userService.verifyPassword(9, "123456"));
        assertFalse(userService.verifyPassword(9, "1234567"));
    }

    @Test
    @DisplayName("管理员重置密码：恢复成初始密码 123456 的 BCrypt 密文")
    void resetPassword() {
        setUp();
        when(userMapper.updatePassword(any(), any(), any())).thenReturn(1);

        assertTrue(userService.resetPassword(5, UserService.DEFAULT_PASSWORD));

        ArgumentCaptor<String> pwd = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> salt = ArgumentCaptor.forClass(String.class);
        verify(userMapper).updatePassword(eq(5), pwd.capture(), salt.capture());
        assertEquals("", salt.getValue());
        assertTrue(PasswordUtil.isBcrypt(pwd.getValue()));
        assertTrue(PasswordUtil.matches("123456", pwd.getValue(), salt.getValue()));
    }

    @Test
    @DisplayName("删除学生时连带删除其账号与菜单授权")
    void removeAccountForStudent() {
        setUp();
        User account = new User();
        account.setId(55);
        when(userMapper.findByRefId(User.ROLE_STUDENT, 3)).thenReturn(account);
        when(userMapper.delete(55)).thenReturn(1);

        userService.removeAccountForStudent(3);

        verify(userMapper).delete(55);
        verify(menuMapper).deleteByUid(55);
    }

    @Test
    @DisplayName("教师账号同样以教工号登录，角色为教师")
    void createAccountForTeacher() {
        setUp();
        when(userMapper.findByUsername("T2024001")).thenReturn(null);
        when(userMapper.findByRefId(User.ROLE_TEACHER, 1)).thenReturn(null);
        when(userMapper.insert(any(User.class))).thenAnswer(inv -> {
            inv.getArgument(0, User.class).setId(101);
            return 1;
        });
        when(menuMapper.findMenuIdsByUid(any())).thenReturn(java.util.Collections.emptyList());
        when(menuMapper.findAll()).thenReturn(java.util.Collections.emptyList());

        Teacher teacher = new Teacher();
        teacher.setTid(1);
        teacher.setTNo("T2024001");
        teacher.setTname("张教授");

        assertTrue(userService.createAccountForTeacher(teacher));
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        assertEquals("T2024001", captor.getValue().getUsername());
        assertEquals(User.ROLE_TEACHER, captor.getValue().getRole());
        assertEquals("张教授", captor.getValue().getRealName());
    }
}
