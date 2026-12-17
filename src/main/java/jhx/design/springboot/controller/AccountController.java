package jhx.design.springboot.controller;

import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.UserService;
import jakarta.servlet.http.HttpSession;
import org.apache.shiro.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.HashMap;
import java.util.Map;

/**
 * 账号自助服务：登录用户修改自己的密码。
 * 修改成功后会强制重新登录，确保下次只能用新密码登录。
 */
@Controller
public class AccountController {

    @Autowired
    private UserService userService;

    @GetMapping("/account/changePassword")
    public String toChangePassword(HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        if (user == null) {
            return "redirect:/login";
        }
        model.addAttribute("username", user.getUsername());
        model.addAttribute("displayName", user.getDisplayName());
        return "account-change-password";
    }

    @PostMapping("/account/changePassword")
    @ResponseBody
    public Map<String, Object> changePassword(@RequestParam(value = "oldPassword", required = false) String oldPassword,
                                             @RequestParam(value = "newPassword", required = false) String newPassword,
                                             @RequestParam(value = "confirmPassword", required = false) String confirmPassword,
                                             HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null) {
            return result(401, "登录已失效，请重新登录");
        }
        String oldPwd = oldPassword == null ? "" : oldPassword.trim();
        String newPwd = newPassword == null ? "" : newPassword.trim();
        String confirmPwd = confirmPassword == null ? "" : confirmPassword.trim();

        if (oldPwd.isEmpty()) {
            return result(500, "请输入原密码");
        }
        if (newPwd.length() < 6) {
            return result(500, "新密码至少 6 位");
        }
        if (!newPwd.equals(confirmPwd)) {
            return result(500, "两次输入的新密码不一致");
        }
        if (newPwd.equals(oldPwd)) {
            return result(500, "新密码不能与原密码相同");
        }
        if (!userService.verifyPassword(user.getId(), oldPwd)) {
            return result(500, "原密码错误");
        }
        if (!userService.changePassword(user.getId(), oldPwd, newPwd)) {
            return result(500, "密码修改失败，请重试");
        }
        // 修改成功后退出登录：下次必须用新密码才能进入
        try {
            SecurityUtils.getSubject().logout();
        } catch (Exception ignored) {
            // 已注销时忽略
        }
        try {
            session.invalidate();
        } catch (Exception ignored) {
            // 会话已失效时忽略
        }
        Map<String, Object> r = result(200, "密码修改成功，请用新密码重新登录");
        r.put("redirect", "/login?pwdChanged=1");
        return r;
    }

    private Map<String, Object> result(int code, String msg) {
        Map<String, Object> r = new HashMap<>();
        r.put("code", code);
        r.put("msg", msg);
        return r;
    }
}
