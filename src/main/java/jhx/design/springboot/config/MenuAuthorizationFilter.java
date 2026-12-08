package jhx.design.springboot.config;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Menu;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.web.filter.AccessControlFilter;
import org.apache.shiro.web.util.WebUtils;

import java.util.List;

public class MenuAuthorizationFilter extends AccessControlFilter {

    @Override
    protected boolean isAccessAllowed(ServletRequest request, ServletResponse response, Object mappedValue) {
        HttpServletRequest req = WebUtils.toHttp(request);
        String uri = req.getRequestURI().substring(req.getContextPath().length());
        if ("/home".equals(uri) || "/".equals(uri)) {
            return true;
        }
        Subject subject = getSubject(request, response);
        if (subject.hasRole("admin")) {
            return true;
        }
        if (!"GET".equalsIgnoreCase(req.getMethod()) || isWrite(uri) || uri.startsWith("/user/")) {
            return false;
        }
        HttpSession session = req.getSession(false);
        if (session != null) {
            Object value = session.getAttribute("menus");
            if (value instanceof List) {
                for (Object item : (List<?>) value) {
                    if (item instanceof Menu) {
                        String url = ((Menu) item).getUrl();
                        if (url != null && !url.isEmpty() && uri.startsWith(url)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    @Override
    protected boolean onAccessDenied(ServletRequest request, ServletResponse response) throws Exception {
        Subject subject = getSubject(request, response);
        if (!subject.isAuthenticated()) {
            saveRequestAndRedirectToLogin(request, response);
            return false;
        }
        HttpServletResponse resp = WebUtils.toHttp(response);
        resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
        resp.setContentType("text/html;charset=UTF-8");
        resp.getWriter().write("<div style=\"font-family:Microsoft YaHei;margin:60px auto;text-align:center\">"
                + "<h3>403 没有权限</h3>"
                + "<p>当前账号无权使用该功能，请联系管理员。</p>"
                + "<p><a href=\"javascript:history.back()\">返回上一页</a></p></div>");
        return false;
    }

    private boolean isWrite(String uri) {
        return uri.contains("/add") || uri.contains("/update") || uri.contains("/delete")
                || uri.contains("/import") || uri.contains("/export")
                || uri.contains("/saveMenus") || uri.contains("/updateRole");
    }
}
