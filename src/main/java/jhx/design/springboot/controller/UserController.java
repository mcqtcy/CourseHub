package jhx.design.springboot.controller;

import com.github.pagehelper.PageInfo;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.subject.Subject;
import jhx.design.springboot.entity.Menu;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.StudentService;
import jhx.design.springboot.service.TeacherService;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Controller
public class UserController {

    private static final int MAX_LOGIN_FAILS = 5;
    private static final long LOCK_DURATION_MS = 10 * 60 * 1000L;
    private static final ConcurrentHashMap<String, LoginAttempt> LOGIN_ATTEMPTS = new ConcurrentHashMap<>();

    private static class LoginAttempt {
        int failCount;
        long lockUntil;
    }

    @Autowired
    private UserService userService;

    @Autowired
    private StudentService studentService;

    @Autowired
    private TeacherService teacherService;

    @GetMapping("/")
    public String index() {
        return "redirect:/login";
    }

    @GetMapping("/home")
    public String home() {
        return "home";
    }

    @GetMapping("/login")
    public String toLogin() {
        return "loginPage";
    }

    /**
     * 账号由管理员按学号/教工号统一开通，不再开放自助注册，
     * 避免出现与学生/教师无关的无用账号。
     */
    @GetMapping("/register")
    public String toRegister() {
        return "redirect:/login";
    }

    @PostMapping("/login")
    @ResponseBody
    public Map<String, Object> login(@RequestParam("username") String username,
                        @RequestParam("password") String password,
                        @RequestParam(value = "captcha", required = false) String captcha,
                        HttpSession session) {
        if (!CaptchaController.verify(captcha, session)) {
            return result(500, "验证码错误");
        }
        CaptchaController.clear(session);

        String uname = username.trim();
        LoginAttempt attempt = LOGIN_ATTEMPTS.get(uname);
        long now = System.currentTimeMillis();
        if (attempt != null && attempt.lockUntil > now) {
            long remainSec = (attempt.lockUntil - now + 999) / 1000;
            return result(429, "登录失败次数过多，账号已锁定，请" + remainSec + "秒后再试");
        }

        Subject subject = SecurityUtils.getSubject();
        UsernamePasswordToken token = new UsernamePasswordToken(uname, password.trim());
        try {
            subject.login(token);
        } catch (AuthenticationException e) {
            LoginAttempt a = LOGIN_ATTEMPTS.computeIfAbsent(uname, k -> new LoginAttempt());
            a.failCount++;
            if (a.failCount >= MAX_LOGIN_FAILS) {
                a.lockUntil = now + LOCK_DURATION_MS;
                a.failCount = 0;
                return result(429, "连续失败" + MAX_LOGIN_FAILS + "次，账号已锁定10分钟");
            }
            return result(500, "学号/教工号或密码错误（剩余" + (MAX_LOGIN_FAILS - a.failCount) + "次机会）");
        }
        LOGIN_ATTEMPTS.remove(uname);
        User user = (User) subject.getPrincipal();
        session.setAttribute("user", user);
        if (user.isAdmin()) {
            session.setAttribute("menus", userService.findAllMenus());
        } else {
            List<Menu> menus = userService.findMenusByUid(user.getId());
            if (menus.isEmpty()) {
                userService.initDefaultMenus(user.getId(), user.getRole());
                menus = userService.findMenusByUid(user.getId());
            }
            session.setAttribute("menus", menus);
        }
        Map<String, Object> r = result(200, "登录成功");
        r.put("role", user.getRole());
        r.put("redirect", "/home");
        return r;
    }

    @GetMapping("/logout")
    public String logout() {
        SecurityUtils.getSubject().logout();
        return "redirect:/login";
    }

    @GetMapping("/user/list")
    public String userList(@RequestParam(defaultValue = "1") int pageNum,
                           @RequestParam(defaultValue = "8") int pageSize,
                           @RequestParam(defaultValue = "") String keyword,
                           Model model) {
        PageInfo<User> page = userService.findPage(pageNum, pageSize, keyword);
        model.addAttribute("page", page);
        model.addAttribute("keyword", keyword);
        // 还没有开通账号的师生，管理员可在这里补开
        model.addAttribute("studentsWithoutAccount", studentService.findWithoutAccount());
        model.addAttribute("teachersWithoutAccount", teacherService.findWithoutAccount());
        model.addAttribute("defaultPassword", UserService.DEFAULT_PASSWORD);
        return "user-list";
    }

    @GetMapping("/user/menus")
    @ResponseBody
    public Map<String, Object> userMenus(Integer uid) {
        Map<String, Object> result = new HashMap<>();
        List<Menu> menus = userService.findAllMenus();
        result.put("menus", menus);
        result.put("checked", userService.findMenuIds(uid));
        return result;
    }

    @PostMapping("/user/saveMenus")
    @ResponseBody
    public Map<String, Object> saveMenus(@RequestParam("uid") Integer uid,
                            @RequestParam(value = "mids", required = false) String mids) {
        List<Integer> list = new ArrayList<>();
        if (mids != null && !mids.trim().isEmpty()) {
            for (String s : mids.split(",")) {
                if (!s.trim().isEmpty()) {
                    list.add(Integer.parseInt(s.trim()));
                }
            }
        }
        userService.saveMenus(uid, list);
        return result(200, "权限保存成功");
    }

    @PostMapping("/user/updateRole")
    @ResponseBody
    public Map<String, Object> updateRole(@RequestParam("id") Integer id,
                             @RequestParam("role") Integer role) {
        User user = userService.findById(id);
        if (user == null) {
            return result(500, "账号不存在");
        }
        // 角色必须与业务身份一致：学生账号不能改成教师，教师账号不能改成学生
        if (user.getRefId() != null) {
            int expected = user.getRole() == null ? User.ROLE_STUDENT : user.getRole();
            if (expected != role) {
                return result(500, "该账号绑定了"
                        + (expected == User.ROLE_TEACHER ? "教师" : "学生")
                        + "身份，角色不能随意更改");
            }
        }
        userService.updateRole(id, role);
        return result(200, "角色修改成功");
    }

    /**
     * 新增用户：
     * 学生/教师 = 同步建档案并开通登录账号（账号=学号/教工号，初始密码 123456）；
     * 管理员 = 建独立账号（不关联师生）。
     */
    @PostMapping("/user/add")
    public String addUser(@RequestParam(defaultValue = "0") Integer role,
                          @RequestParam(value = "name", required = false) String name,
                          @RequestParam(value = "no", required = false) String no,
                          @RequestParam(value = "extra", required = false) String extra) {
        String userName = name == null ? "" : name.trim();
        String account = no == null ? "" : no.trim();
        if (userName.isEmpty()) {
            return "redirect:/user/list?err=" + enc("请填写姓名");
        }
        if (role != null && role == User.ROLE_ADMIN) {
            if (!userService.createAdminAccount(account, userName)) {
                return "redirect:/user/list?err=" + enc("新增管理员失败：账号 " + account + " 已存在");
            }
            User created = userService.findByUsername(account);
            String acc = created == null ? account : created.getUsername();
            return "redirect:/user/list?ok=" + enc("已新增管理员「" + userName + "」，登录账号 " + acc
                    + "，初始密码 " + UserService.DEFAULT_PASSWORD);
        }
        if (role != null && role == User.ROLE_TEACHER) {
            Teacher teacher = new Teacher();
            teacher.setTname(userName);
            teacher.setTNo(account);
            teacher.setTdept(extra == null ? "" : extra.trim());
            if (!teacherService.add(teacher)) {
                return "redirect:/user/list?err=" + enc("新增教师失败：教工号 " + account + " 已存在或不可用");
            }
            return "redirect:/user/list?ok=" + enc("已新增教师「" + teacher.getTname() + "」，登录账号 "
                    + teacher.getTNo() + "，初始密码 " + UserService.DEFAULT_PASSWORD);
        }
        Student student = new Student();
        student.setsName(userName);
        student.setsNo(account);
        student.setsMajor(extra == null ? "" : extra.trim());
        if (!studentService.add(student)) {
            return "redirect:/user/list?err=" + enc("新增学生失败：学号 " + account + " 已存在或不可用");
        }
        return "redirect:/user/list?ok=" + enc("已新增学生「" + student.getsName() + "」，登录账号 "
                + student.getsNo() + "，初始密码 " + UserService.DEFAULT_PASSWORD);
    }

    /**
     * 为已有的学生/教师补开登录账号：账号=学号/教工号，初始密码 123456。
     */
    @PostMapping("/user/openAccount")
    @ResponseBody
    public Map<String, Object> openAccount(@RequestParam("role") Integer role,
                                            @RequestParam("refId") Integer refId) {
        if (role == null || refId == null) {
            return result(500, "参数不完整");
        }
        if (role == User.ROLE_TEACHER) {
            Teacher teacher = teacherService.findById(refId);
            if (teacher == null) {
                return result(500, "教师不存在");
            }
            if (userService.findByRefId(User.ROLE_TEACHER, refId) != null) {
                return result(500, "该教师已有账号");
            }
            boolean ok = userService.createAccountForTeacher(teacher);
            return ok ? result(200, "已为教师「" + teacher.getTname() + "」开通账号，账号 "
                    + teacher.getTNo() + "，初始密码 " + UserService.DEFAULT_PASSWORD)
                    : result(500, "开通失败：账号 " + teacher.getTNo() + " 已被占用");
        }
        Student student = studentService.findById(refId);
        if (student == null) {
            return result(500, "学生不存在");
        }
        if (userService.findByRefId(User.ROLE_STUDENT, refId) != null) {
            return result(500, "该学生已有账号");
        }
        boolean ok = userService.createAccountForStudent(student);
        return ok ? result(200, "已为学生「" + student.getsName() + "」开通账号，账号 "
                + student.getsNo() + "，初始密码 " + UserService.DEFAULT_PASSWORD)
                : result(500, "开通失败：账号 " + student.getsNo() + " 已被占用");
    }

    /** 管理员重置密码为初始密码 */
    @PostMapping("/user/resetPassword")
    @ResponseBody
    public Map<String, Object> resetPassword(@RequestParam("id") Integer id) {
        User user = userService.findById(id);
        if (user == null) {
            return result(500, "账号不存在");
        }
        if (userService.resetPassword(id, UserService.DEFAULT_PASSWORD)) {
            return result(200, "已把「" + user.getDisplayName() + "」的密码重置为 "
                    + UserService.DEFAULT_PASSWORD);
        }
        return result(500, "重置失败");
    }

    @GetMapping("/user/delete")
    public String deleteUser(Integer uid, HttpSession session) {
        User current = (User) session.getAttribute("user");
        if (current != null && !current.getId().equals(uid)) {
            userService.deleteUser(uid);
        }
        return "redirect:/user/list";
    }

    @GetMapping("/user/export")
    public void export(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (User u : userService.findAll()) {
            rows.add(new String[]{
                    u.getUsername() == null ? "" : u.getUsername(),
                    u.getRealName() == null ? "" : u.getRealName(),
                    u.getRoleName(),
                    u.getRefId() == null ? "" : String.valueOf(u.getRefId())
            });
        }
        byte[] data = ExcelUtil.export("用户信息",
                new String[]{"账号(学号/教工号)", "姓名", "角色", "关联编号"}, rows);
        ExcelUtil.write(response, data, "users.xlsx");
    }

    private String enc(String msg) {
        try {
            return java.net.URLEncoder.encode(msg, "UTF-8");
        } catch (Exception e) {
            return msg;
        }
    }

    private Map<String, Object> result(int code, String msg) {
        Map<String, Object> r = new HashMap<>();
        r.put("code", code);
        r.put("msg", msg);
        return r;
    }
}
