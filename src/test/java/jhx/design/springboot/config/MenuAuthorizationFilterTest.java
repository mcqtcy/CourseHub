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

class MenuAuthorizationFilterTest {

    /** 用子类替换 Shiro 的 Subject 获取逻辑，让权限分支可独立测试（isAccessAllowed 为 protected，同包可见）。 */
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

    private static Subject subject(boolean admin) {
        Subject s = mock(Subject.class);
        when(s.hasRole("admin")).thenReturn(admin);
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

    @Test
    @DisplayName("首页 /home 和 / 直接放行")
    void homePageAllowed() {
        TestableFilter f = new TestableFilter(subject(false));
        assertTrue(f.can(req("/home", "GET", null)));
        assertTrue(f.can(req("/", "GET", null)));
    }

    @Test
    @DisplayName("admin 角色放行任意 URI 和方法")
    void adminAllowed() {
        TestableFilter f = new TestableFilter(subject(true));
        assertTrue(f.can(req("/course/add", "POST", null)));
    }

    @Test
    @DisplayName("非 GET 请求一律拒绝")
    void nonGetRejected() {
        assertFalse(new TestableFilter(subject(false)).can(req("/course/list", "POST", null)));
    }

    @Test
    @DisplayName("写操作 URI 拒绝（add/update/delete/import/export/saveMenus/updateRole）")
    void writeOperationRejected() {
        TestableFilter f = new TestableFilter(subject(false));
        for (String uri : new String[]{"/course/add", "/course/update", "/course/delete",
                "/score/import", "/score/export", "/user/saveMenus", "/role/updateRole"}) {
            assertFalse(f.can(req(uri, "GET", null)), uri);
        }
    }

    @Test
    @DisplayName("菜单 URL 前缀匹配才放行，无 session 或前缀不符拒绝")
    void menuPrefixMatch() {
        Menu menu = new Menu();
        menu.setUrl("/score/");
        TestableFilter f = new TestableFilter(subject(false));
        assertTrue(f.can(req("/score/list", "GET", List.of(menu))));
        assertFalse(f.can(req("/course/list", "GET", List.of(menu))));
        assertFalse(f.can(req("/score/list", "GET", null)));
    }
}
