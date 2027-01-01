package jhx.design.springboot.aop;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Log;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.mapper.LogMapper;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.After;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.aspectj.lang.reflect.MethodSignature;
import org.apache.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Date;

@Aspect
@Component
public class LogAspect {
    private static final Logger LOG = Logger.getLogger(LogAspect.class);

    @Autowired
    private LogMapper logMapper;

    @Pointcut("execution(* jhx.design.springboot.controller.*.*(..))")
    public void pt() {}

    @After("pt()")
    public void after(JoinPoint joinPoint) {
        try {
            Log log = new Log();
            String methodName = joinPoint.getSignature().getName();
            String className = joinPoint.getTarget().getClass().getSimpleName();
            log.setMethod(className + "." + methodName);
            log.setParams(simpleArgs(joinPoint));
            log.setOperation("执行了" + methodName + "方法");
            log.setCreateTime(new Date());

            String username = "anonymous";
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs != null) {
                HttpServletRequest request = attrs.getRequest();
                HttpSession session = request.getSession(false);
                if (session != null) {
                    User u = (User) session.getAttribute("user");
                    if (u != null) username = u.getUsername();
                }
                Object traceId = request.getAttribute("traceId");
                if (traceId != null) log.setTraceId(traceId.toString());
            }
            log.setUsername(username);
            logMapper.insert(log);
        } catch (Exception e) {
            LOG.warn("写入操作日志失败，已忽略: " + e.getMessage());
        }
    }
    private String simpleArgs(JoinPoint joinPoint) {
        Object[] args = joinPoint.getArgs();
        if (args == null || args.length == 0) {
            return "";
        }
        String[] names = null;
        if (joinPoint.getSignature() instanceof MethodSignature) {
            names = ((MethodSignature) joinPoint.getSignature()).getParameterNames();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (!(arg instanceof String || arg instanceof Number || arg instanceof Boolean)) {
                continue;
            }
            if (names != null && i < names.length && isSecret(names[i])) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(arg);
        }
        String text = sb.toString();
        if (text.length() > 80) {
            text = text.substring(0, 80) + "...";
        }
        return text;
    }
    private boolean isSecret(String name) {
        String n = name.toLowerCase();
        return n.contains("password") || n.contains("captcha") || n.contains("salt");
    }
}
