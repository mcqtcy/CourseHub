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
        // 管理员：全部放行
        if (subject.hasRole("admin")) {
            return true;
        }
        // 账号自助服务（修改自己的密码）：所有登录用户可用
        if (uri.startsWith("/account/")) {
            return true;
        }
        // 用户管理、日志中心：仅管理员可见可用
        if (uri.startsWith("/user/") || uri.startsWith("/log/")) {
            return false;
        }
        boolean teacher = subject.hasRole("teacher");
        boolean student = subject.hasRole("student");
        // 学生自助接口：本人选课/退课/我的课程/成绩单（sid 由服务端从会话取，不信任前端）
        if (student && isSelfService(uri)) {
            return true;
        }
        // 写操作：只有教师可以改教学数据（学生/教师/课程/成绩），学生一律只读
        if (!"GET".equalsIgnoreCase(req.getMethod()) || isWrite(uri)) {
            return teacher && isTeachingWrite(uri);
        }
        // 读操作：按该用户被分配的菜单放行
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

    // 教师可写的教学数据路径（不含用户管理、日志）；选课审批仅这两条精确动作
    private boolean isTeachingWrite(String uri) {
        return uri.startsWith("/student/") || uri.startsWith("/teacher/")
                || uri.startsWith("/course/") || uri.startsWith("/sc/")
                || "/enroll/approve".equals(uri) || "/enroll/reject".equals(uri);
    }

    // 学生自助服务路径：只允许这几个精确接口，sid 一律由服务端从会话解析
    private boolean isSelfService(String uri) {
        return "/sc/enroll".equals(uri) || "/sc/drop".equals(uri)
                || "/sc/waitlist/cancel".equals(uri)
                || "/sc/myCourses".equals(uri) || "/sc/report".equals(uri)
                || "/enroll/my".equals(uri) || "/enroll/api/my".equals(uri)
                || "/enroll/apply".equals(uri) || "/enroll/draft".equals(uri)
                || "/enroll/submitDraft".equals(uri) || "/enroll/withdraw".equals(uri);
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
