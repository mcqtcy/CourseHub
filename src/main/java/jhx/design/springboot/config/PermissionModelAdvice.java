package jhx.design.springboot.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.util.ButtonPermissionCatalog;
import org.apache.shiro.authz.AuthorizationException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.Collections;
import java.util.Set;

/**
 * 把当前登录用户的按钮权限码放进每个模板的 model（perms），
 * 并统一处理 @RequiresPermissions 抛出的 403。
 */
@ControllerAdvice
public class PermissionModelAdvice {

    @ModelAttribute("perms")
    public Set<String> perms(HttpSession session) {
        Object user = session.getAttribute("user");
        if (user instanceof User) {
            return ButtonPermissionCatalog.permissionsForRole(((User) user).getRole());
        }
        return Collections.emptySet();
    }

    @ExceptionHandler(AuthorizationException.class)
    public void handleAuthorizationException(HttpServletRequest request, HttpServletResponse response) throws Exception {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        boolean json = request.getHeader("Accept") != null
                && request.getHeader("Accept").contains("application/json")
                || "XMLHttpRequest".equals(request.getHeader("X-Requested-With"));
        if (json) {
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":403,\"msg\":\"没有权限执行该操作\"}");
        } else {
            response.setContentType("text/html;charset=UTF-8");
            response.getWriter().write("<div style=\"font-family:Microsoft YaHei;margin:60px auto;text-align:center\">"
                    + "<h3>403 没有权限</h3>"
                    + "<p>当前账号没有该按钮对应的权限，请联系管理员。</p>"
                    + "<p><a href=\"javascript:history.back()\">返回上一页</a></p></div>");
        }
    }
}