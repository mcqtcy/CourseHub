package jhx.design.springboot.controller;

import com.github.pagehelper.PageInfo;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.subject.Subject;
import jhx.design.springboot.entity.Menu;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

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

    @GetMapping("/register")
    public String toRegister() {
        return "registerPage";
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
            return result(500, "用户名或密码错误（剩余" + (MAX_LOGIN_FAILS - a.failCount) + "次机会）");
        }
        LOGIN_ATTEMPTS.remove(uname);
        User user = (User) subject.getPrincipal();
        session.setAttribute("user", user);
        if (user.isAdmin()) {
            session.setAttribute("menus", userService.findAllMenus());
        } else {
            List<Menu> menus = userService.findMenusByUid(user.getId());
            if (menus.isEmpty()) {
                userService.initDefaultMenus(user.getId());
                menus = userService.findMenusByUid(user.getId());
            }
            session.setAttribute("menus", menus);
        }
        Map<String, Object> r = result(200, "登录成功");
        r.put("role", user.getRole());
        r.put("redirect", "/home");
        return r;
    }

    @PostMapping("/register")
    @ResponseBody
    public Map<String, Object> register(@RequestParam("username") String username,
                           @RequestParam("password") String password,
                           @RequestParam(value = "captcha", required = false) String captcha,
                           HttpSession session) {
        if (!CaptchaController.verify(captcha, session)) {
            return result(500, "验证码错误");
        }
        CaptchaController.clear(session);

        boolean ok = userService.register(username, password);
        if (ok) {
            return result(200, "注册成功，请登录");
        }
        return result(500, "注册失败：用户名已存在或其他异常");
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
        userService.updateRole(id, role);
        return result(200, "角色修改成功");
    }

    @PostMapping("/user/add")
    public String addUser(@RequestParam("username") String username,
                          @RequestParam(value = "role", defaultValue = "0") Integer role) {
        userService.register(username, "123456", role);
        return "redirect:/user/list";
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
                    u.getRoleName()
            });
        }
        byte[] data = ExcelUtil.export("用户信息", new String[]{"用户名", "角色"}, rows);
        ExcelUtil.write(response, data, "users.xlsx");
    }

    @PostMapping("/user/import")
    public String importExcel(@RequestParam("file") MultipartFile file) throws Exception {
        List<User> list = new ArrayList<>();
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 2 || r[0].isEmpty()) {
                continue;
            }
            User u = new User();
            u.setUsername(r[0]);
            u.setPassword("123456");
            u.setRole(parseRole(r[1]));
            list.add(u);
        }
        userService.batchRegister(list);
        return "redirect:/user/list";
    }
    // Excel 导入的角色兼容多种写法
    private int parseRole(String text) {
        if (text == null) return User.ROLE_STUDENT;
        String s = text.trim();
        if ("管理员".equals(s) || "1".equals(s) || "admin".equalsIgnoreCase(s)) return User.ROLE_ADMIN;
        if ("教师".equals(s) || "老师".equals(s) || "2".equals(s) || "teacher".equalsIgnoreCase(s)) return User.ROLE_TEACHER;
        return User.ROLE_STUDENT;
    }

    private Map<String, Object> result(int code, String msg) {
        Map<String, Object> r = new HashMap<>();
        r.put("code", code);
        r.put("msg", msg);
        return r;
    }
}
