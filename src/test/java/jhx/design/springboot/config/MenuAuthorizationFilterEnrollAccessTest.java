package jhx.design.springboot.config;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Menu;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 选课申请/审批/客户化配置/集成对账新增路径的权限放行规则（MenuAuthorizationFilter）。 */
class MenuAuthorizationFilterEnrollAccessTest {

    static class TestableFilter extends MenuAuthorizationFilter {
        private final Subject subject;

        TestableFilter(Subject subject) {
            this.subject = subject;
        }

        @Override
        protected Subject getSubject(ServletRequest request, ServletResponse response) {
            return subject;
        }

        boolean can(HttpServletRequest req) {
            return isAccessAllowed(req, null, null);
        }
    }

    private static Subject subject(boolean admin, boolean teacher, boolean student) {
        Subject s = mock(Subject.class);
        when(s.hasRole("admin")).thenReturn(admin);
        when(s.hasRole("teacher")).thenReturn(teacher);
        when(s.hasRole("student")).thenReturn(student);
        return s;
    }

    private static HttpServletRequest req(String uri, String method, Object menus) {
        HttpServletRequest r = mock(HttpServletRequest.class);
        when(r.getContextPath()).thenReturn("/kcsj");
        when(r.getRequestURI()).thenReturn("/kcsj" + uri);
        when(r.getMethod()).thenReturn(method);
        HttpSession session = mock(HttpSession.class);
        when(session.getAttribute("menus")).thenReturn(menus);
        when(r.getSession(false)).thenReturn(session);
        return r;
    }

    private static Menu menu(String url, String name) {
        Menu m = new Menu();
        m.setUrl(url);
        m.setName(name);
        return m;
    }

    @Test
    @DisplayName("学生自助：申请/草稿/提交草稿/撤回/我的申请页面与接口都放行")
    void studentSelfServiceAllowed() {
        TestableFilter f = new TestableFilter(subject(false, false, true));
        for (String uri : new String[]{"/enroll/my", "/enroll/api/my"}) {
            assertTrue(f.can(req(uri, "GET", null)), uri);
        }
        for (String uri : new String[]{"/enroll/apply", "/enroll/draft", "/enroll/submitDraft", "/enroll/withdraw"}) {
            assertTrue(f.can(req(uri, "POST", null)), uri);
        }
    }

    @Test
    @DisplayName("学生不能审批、不能看审批页/审批日志、不能改业务规则/看集成对账")
    void studentDeniedPrivilegedActions() {
        TestableFilter f = new TestableFilter(subject(false, false, true));
        assertFalse(f.can(req("/enroll/approve", "POST", null)));
        assertFalse(f.can(req("/enroll/reject", "POST", null)));
        assertFalse(f.can(req("/enroll/pending", "GET", null)));
        assertFalse(f.can(req("/enroll/pending/logs?applyId=1", "GET", null)));
        assertFalse(f.can(req("/enroll/admin/config", "GET", null)));
        assertFalse(f.can(req("/enroll/admin/config", "POST", null)));
        assertFalse(f.can(req("/integration/outbox", "GET", null)));
        assertFalse(f.can(req("/integration/dispatch", "POST", null)));
    }

    @Test
    @DisplayName("教师：可审批通过/驳回，有菜单时可看审批页；不能改配置、不能看集成对账、不能提交学生申请")
    void teacherReviewAllowedButNotAdminConfig() {
        List<Menu> menus = List.of(menu("/enroll/pending", "选课审批"));
        TestableFilter f = new TestableFilter(subject(false, true, false));
        assertTrue(f.can(req("/enroll/approve", "POST", menus)));
        assertTrue(f.can(req("/enroll/reject", "POST", menus)));
        assertTrue(f.can(req("/enroll/pending", "GET", menus)));
        assertTrue(f.can(req("/enroll/pending/logs", "GET", menus)));
        assertFalse(f.can(req("/enroll/admin/config", "POST", menus)));
        assertFalse(f.can(req("/enroll/admin/config", "GET", menus)));
        assertFalse(f.can(req("/integration/outbox", "GET", menus)));
        assertFalse(f.can(req("/integration/dispatch", "POST", menus)));
        assertFalse(f.can(req("/enroll/apply", "POST", menus)));
        assertFalse(f.can(req("/enroll/withdraw", "POST", menus)));
    }

    @Test
    @DisplayName("教师没有审批菜单时不能看审批页（菜单前缀规则不变）")
    void teacherWithoutMenuDeniedPage() {
        TestableFilter f = new TestableFilter(subject(false, true, false));
        assertFalse(f.can(req("/enroll/pending", "GET", null)));
        assertFalse(f.can(req("/enroll/pending", "GET", List.of(menu("/course/list", "课程管理")))));
    }

    @Test
    @DisplayName("管理员放行配置页、集成对账与手工投递/重试")
    void adminAllowedEverything() {
        TestableFilter f = new TestableFilter(subject(true, false, false));
        assertTrue(f.can(req("/enroll/admin/config", "GET", null)));
        assertTrue(f.can(req("/enroll/admin/config", "POST", null)));
        assertTrue(f.can(req("/integration/outbox", "GET", null)));
        assertTrue(f.can(req("/integration/api/outbox", "GET", null)));
        assertTrue(f.can(req("/integration/retry", "POST", null)));
        assertTrue(f.can(req("/integration/dispatch", "POST", null)));
        assertTrue(f.can(req("/enroll/approve", "POST", null)));
    }
}
