package jhx.design.springboot.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.User;
import org.apache.log4j.Logger;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class AccessLogFilter implements Filter {

    private static final Logger LOG = Logger.getLogger(AccessLogFilter.class);
    /** 请求属性名：本次请求的链路追踪号，LogAspect 写操作日志时取同一个值 */
    public static final String TRACE_ID_ATTR = "traceId";
    private static final String TRACE_HEADER = "X-Trace-Id";
    private static final Pattern TRACE_OK = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;
        // 链路追踪：上游带了合法 X-Trace-Id 就沿用，否则本次请求新生成；响应头回传，日志里写同一个值
        String traceId = resolveTraceId(req);
        res.setHeader(TRACE_HEADER, traceId);
        req.setAttribute(TRACE_ID_ATTR, traceId);

        chain.doFilter(request, response);

        String uri = req.getRequestURI();

        if (uri.startsWith("/css/") || uri.startsWith("/js/") || uri.startsWith("/img/")
                || uri.startsWith("/actuator")     // 指标抓取不进访问日志，避免自己刷自己
                || uri.startsWith("/WEB-INF/") || uri.endsWith(".html") && !uri.contains("list")) {
            return;
        }

        String username = "anonymous";
        HttpSession session = req.getSession(false);
        if (session != null) {
            User u = (User) session.getAttribute("user");
            if (u != null) username = u.getUsername();
        }
        String ip = getIp(req);
        String msg = "access|" + username + "|" + uri + "|" + req.getMethod() + "|" + ip + "|" + traceId;
        LOG.info(msg);

    }

    /** 取上游传入的 X-Trace-Id（合法才用），否则生成 16 位十六进制。 */
    static String resolveTraceId(HttpServletRequest req) {
        String fromHeader = req.getHeader(TRACE_HEADER);
        if (fromHeader != null && TRACE_OK.matcher(fromHeader.trim()).matches()) {
            return fromHeader.trim();
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private String getIp(HttpServletRequest req) {
        String ip = req.getHeader("X-Forwarded-For");
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = req.getHeader("X-Real-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = req.getRemoteAddr();
        }

        if (ip != null && ip.contains(",")) {
            ip = ip.split(",")[0].trim();
        }
        return ip;
    }
}
