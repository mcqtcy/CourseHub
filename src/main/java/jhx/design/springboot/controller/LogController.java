package jhx.design.springboot.controller;

import jhx.design.springboot.service.LogService;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.entity.Log;
import jhx.design.springboot.entity.AccessLog;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequestMapping("/log")
public class LogController {

    @Autowired
    private LogService logService;
    @Autowired
    private UserService userService;

    @GetMapping("/operationList")
    public String operationList(@RequestParam(defaultValue = "1") int pageNum,
                                @RequestParam(defaultValue = "8") int pageSize,
                                @RequestParam(defaultValue = "") String keyword,
                                @RequestParam(defaultValue = "") String role,
                                Model model) {
        if (role == null || role.isEmpty()) {
            model.addAttribute("page", logService.findLogPage(pageNum, pageSize, keyword));
        } else {
            int targetRole = "admin".equalsIgnoreCase(role) ? 1 : ("teacher".equalsIgnoreCase(role) ? 2 : 0);
            java.util.Map<String, Integer> roleMap = new java.util.HashMap<>();
            for (User u : userService.findAll()) {
                if (u.getUsername() != null) {
                    roleMap.put(u.getUsername(), u.getRole() == null ? 0 : u.getRole());
                }
            }
            List<Log> filtered = new ArrayList<>();
            for (Log log : logService.findAllLogs()) {
                if (keyword != null && !keyword.isEmpty()) {
                    String k = keyword.toLowerCase();
                    boolean hit = (log.getUsername() != null && log.getUsername().toLowerCase().contains(k))
                            || (log.getOperation() != null && log.getOperation().toLowerCase().contains(k));
                    if (!hit) continue;
                }
                int r = roleMap.getOrDefault(log.getUsername(), 0);
                if (r == targetRole) {
                    filtered.add(log);
                }
            }
            com.github.pagehelper.PageInfo<Log> page = new com.github.pagehelper.PageInfo<>(filtered);
            model.addAttribute("page", page);
        }
        model.addAttribute("keyword", keyword);
        model.addAttribute("role", role);
        return "log-list";
    }

    @GetMapping("/accessList")
    public String accessList(@RequestParam(defaultValue = "1") int pageNum,
                             @RequestParam(defaultValue = "8") int pageSize,
                             @RequestParam(defaultValue = "") String keyword,
                             Model model) {
        model.addAttribute("page", logService.findAccessPage(pageNum, pageSize, keyword));
        model.addAttribute("keyword", keyword);
        return "access-log";
    }

    @GetMapping("/operationExport")
    public void operationExport(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        for (Log log : logService.findAllLogs()) {
            rows.add(new String[]{
                    log.getId() == null ? "" : String.valueOf(log.getId()),
                    log.getUsername(), log.getOperation(), log.getMethod(), log.getParams(),
                    log.getCreateTime() == null ? "" : fmt.format(log.getCreateTime())
            });
        }
        byte[] data = ExcelUtil.export("操作日志",
                new String[]{"ID", "操作用户", "操作描述", "执行方法", "请求参数", "操作时间"}, rows);
        ExcelUtil.write(response, data, "operation_logs.xlsx");
    }


    @PostMapping("/operationImport")
    public String operationImport(@RequestParam("file") MultipartFile file) throws Exception {
        List<Log> list = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 4 || r[1].isEmpty()) {
                continue;
            }
            Log log = new Log();
            log.setUsername(r[1]);
            log.setOperation(r.length > 2 ? r[2] : "");
            log.setMethod(r.length > 3 ? r[3] : "");
            log.setParams(r.length > 4 ? r[4] : "");
            if (r.length > 5 && !r[5].isEmpty()) {
                Date d = fmt.parse(r[5]);
                log.setCreateTime(d);
            }
            list.add(log);
        }
        logService.batchAddLogs(list);
        return "redirect:/log/operationList";
    }


    @GetMapping("/accessExport")
    public void accessExport(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        for (AccessLog al : logService.findAllAccessLogs()) {
            rows.add(new String[]{
                    al.getId() == null ? "" : String.valueOf(al.getId()),
                    al.getUsername(), al.getRequestUri(), al.getRequestMethod(), al.getIp(),
                    al.getCreateTime() == null ? "" : fmt.format(al.getCreateTime())
            });
        }
        byte[] data = ExcelUtil.export("访问日志",
                new String[]{"ID", "用户名", "请求路径", "请求方式", "客户端IP", "访问时间"}, rows);
        ExcelUtil.write(response, data, "access_logs.xlsx");
    }


    @PostMapping("/accessImport")
    public String accessImport(@RequestParam("file") MultipartFile file) throws Exception {
        List<AccessLog> list = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 3 || r[1].isEmpty()) {
                continue;
            }
            AccessLog al = new AccessLog();
            al.setUsername(r[1]);
            al.setRequestUri(r.length > 2 ? r[2] : "");
            al.setRequestMethod(r.length > 3 ? r[3] : "GET");
            al.setIp(r.length > 4 ? r[4] : "");
            if (r.length > 5 && !r[5].isEmpty()) {
                al.setCreateTime(fmt.parse(r[5]));
            }
            list.add(al);
        }
        logService.batchAddAccessLogs(list);
        return "redirect:/log/accessList";
    }

}
