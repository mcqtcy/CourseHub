package jhx.design.springboot.controller;

import com.github.pagehelper.PageInfo;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.entity.EnrollWait;
import jhx.design.springboot.service.EnrollRateLimiter;
import jhx.design.springboot.service.ScoreService;
import jhx.design.springboot.util.ButtonPermissionCatalog;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import jhx.design.springboot.service.CourseService;
import jhx.design.springboot.service.StudentService;
import jhx.design.springboot.util.CourseOwnershipGuard;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/sc")
public class ScoreController {
    @Autowired
    private ScoreService scoreService;
    @Autowired
    private StudentService studentService;
    @Autowired
    private CourseService courseService;
    @Autowired
    private jhx.design.springboot.service.BizConfigService bizConfigService;
    @Autowired
    private CourseOwnershipGuard courseOwnershipGuard;
    @Autowired
    private EnrollRateLimiter enrollRateLimiter;

    @GetMapping("/list")
    public String list(@RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "8") int pageSize,
                       @RequestParam(defaultValue = "") String sName,
                       @RequestParam(defaultValue = "") String cname,
                       HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        PageInfo<Score> page;
        // 教师数据隔离：只看自己所教课程的成绩
        if (user != null && user.isTeacher() && user.getRefId() != null) {
            List<Course> myCourses = scoreService.findCoursesByTeacher(user.getRefId());
            List<Integer> cids = new ArrayList<>();
            for (Course c : myCourses) cids.add(c.getCid());
            List<Score> all = new ArrayList<>();
            for (Score sc : scoreService.findAll()) {
                if (cids.contains(sc.getCid())
                        && (sName == null || sName.isEmpty() || (sc.getsName() != null && sc.getsName().contains(sName)))
                        && (cname == null || cname.isEmpty() || (sc.getCname() != null && sc.getCname().contains(cname)))) {
                    all.add(sc);
                }
            }
            // 手工分页（教师视图数据已收窄）
            int from = (pageNum - 1) * pageSize;
            int to = Math.min(from + pageSize, all.size());
            page = new PageInfo<>(from <= to ? all.subList(from, to) : new ArrayList<>());
            page.setTotal(all.size());
            page.setPageNum(pageNum);
            page.setPageSize(pageSize);
            page.setPages((all.size() + pageSize - 1) / pageSize);
        } else {
            page = scoreService.findPage(pageNum, pageSize, sName, cname);
        }
        model.addAttribute("page", page);
        model.addAttribute("sName", sName);
        model.addAttribute("cname", cname);
        return "sc-list";
    }

    // ===== 学生自助：选课 / 退课 / 我的成绩单 =====
    @GetMapping("/myCourses")
    public String myCourses(HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        Integer sid = user != null && user.isStudent() ? user.getRefId() : null;
        model.addAttribute("selected", sid == null ? new ArrayList<Course>() : scoreService.findSelectedCourses(sid));
        model.addAttribute("available", sid == null ? new ArrayList<Course>() : scoreService.findUnselectedCourses(sid));
        List<EnrollWait> waitlist = sid == null ? new ArrayList<EnrollWait>() : scoreService.findMyWaitlist(sid);
        model.addAttribute("waitlist", waitlist);
        List<Integer> waitCids = new ArrayList<>();
        for (EnrollWait w : waitlist) waitCids.add(w.getCid());
        model.addAttribute("waitCids", waitCids);
        model.addAttribute("bound", sid != null);
        return "sc-my-courses";
    }

    @PostMapping("/enroll")
    @ResponseBody
    public Map<String, Object> enroll(@RequestParam Integer cid, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息，无法选课");
        }
        // 每学生限流：滑动窗口内选课/退课请求过多直接 429，防脚本刷名额
        long waitSeconds = enrollRateLimiter.tryAcquire(user.getRefId());
        if (waitSeconds > 0) {
            return result(429, "操作太频繁，请 " + waitSeconds + " 秒后再试");
        }
        // 审批模式（客户化配置开启）：直接选课被拒，引导学生走「我的选课申请」提交申请单
        if (bizConfigService.approvalRequired()) {
            return result(409, "当前为审批模式：请到「我的选课申请」提交选课申请，审批通过后自动落选课");
        }
        try {
            String outcome = scoreService.enrollOrWaitlist(user.getRefId(), cid);
            if ("OK".equals(outcome)) return result(200, "选课成功");
            if ("WAITLISTED".equals(outcome)) return result(200, "课程已满，已加入候补；退课时按候补顺序自动递补");
            if ("WAITLISTED_ALREADY".equals(outcome)) return result(200, "你已在候补队列中，有人退课时按顺序自动递补");
            return result(500, "选课失败：课程不存在或已选过该课程");
        } catch (IllegalArgumentException e) {
            return result(409, e.getMessage());
        }
    }

    @PostMapping("/drop")
    @ResponseBody
    public Map<String, Object> drop(@RequestParam Integer cid, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息，无法退课");
        }
        long waitSeconds = enrollRateLimiter.tryAcquire(user.getRefId());
        if (waitSeconds > 0) {
            return result(429, "操作太频繁，请 " + waitSeconds + " 秒后再试");
        }
        boolean ok = scoreService.drop(user.getRefId(), cid);
        if (!ok) return result(500, "退课失败：未选该课程或已有成绩不可退");
        return result(200, "退课成功");
    }

    /** 取消候补：只取消自己正在排队的候补记录（sid 由会话解析）。 */
    @PostMapping("/waitlist/cancel")
    @ResponseBody
    public Map<String, Object> cancelWaitlist(@RequestParam Integer cid, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息，无法操作候补");
        }
        long waitSeconds = enrollRateLimiter.tryAcquire(user.getRefId());
        if (waitSeconds > 0) {
            return result(429, "操作太频繁，请 " + waitSeconds + " 秒后再试");
        }
        boolean ok = scoreService.cancelWaitlist(user.getRefId(), cid);
        if (!ok) return result(500, "取消候补失败：没有正在排队的候补记录");
        return result(200, "已取消候补");
    }

    @GetMapping("/report")
    public String report(HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        Integer sid = user != null && user.isStudent() ? user.getRefId() : null;
        if (sid == null) {
            model.addAttribute("bound", false);
            return "sc-report";
        }
        model.addAttribute("bound", true);
        model.addAttribute("report", scoreService.myReport(sid));
        return "sc-report";
    }

    @GetMapping("/toAdd")
    public String toAdd(Model model) {
        List<Student> students = studentService.findAll();
        model.addAttribute("students", students);
        return "sc-add";
    }

    @GetMapping("/api/courses")
    @ResponseBody
    public List<Course> apiCourses(Integer sid) {
        return scoreService.findUnselectedCourses(sid);
    }

    @PostMapping("/add")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_ADD)
    public String add(Score sc, HttpSession session) {
        courseOwnershipGuard.assertCanOperateCourse((User) session.getAttribute("user"), sc.getCid());
        scoreService.add(sc);
        return "redirect:/sc/list";
    }

    @GetMapping("/toUpdate")
    public String toUpdate(Integer sid, Integer cid, Model model) {
        Score sc = scoreService.findBySidAndCid(sid, cid);
        List<Student> students = studentService.findAll();
        List<Course> courses = courseService.findAll();
        model.addAttribute("sc", sc);
        model.addAttribute("students", students);
        model.addAttribute("courses", courses);
        return "sc-update";
    }

    @PostMapping("/update")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_EDIT)
    public String update(Score sc, HttpSession session) {
        courseOwnershipGuard.assertCanOperateCourse((User) session.getAttribute("user"), sc.getCid());
        scoreService.update(sc);
        return "redirect:/sc/list";
    }

    @GetMapping("/delete")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_DELETE)
    public String delete(Integer sid, Integer cid, HttpSession session, HttpServletResponse response) throws Exception {
        courseOwnershipGuard.assertCanOperateCourse((User) session.getAttribute("user"), cid);
        // 复用 drop() 的「已有成绩不允许删」规则，防止绕过前端抹掉成绩
        if (!scoreService.drop(sid, cid)) {
            response.setStatus(HttpServletResponse.SC_CONFLICT);
            response.setContentType("text/html;charset=UTF-8");
            response.getWriter().write("<div style=\"font-family:Microsoft YaHei;margin:60px auto;text-align:center\">"
                    + "<h3>409 删除被拒</h3><p>未选该课程，或已有成绩不允许删除。</p>"
                    + "<p><a href=\"javascript:history.back()\">返回上一页</a></p></div>");
            return null;
        }
        return "redirect:/sc/list";
    }

    @GetMapping("/export")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_EXPORT)
    public void export(HttpSession session, HttpServletResponse response) throws Exception {
        User user = (User) session.getAttribute("user");
        List<Integer> allowedCids = null;
        if (user != null && user.isTeacher() && user.getRefId() != null) {
            allowedCids = scoreService.findCoursesByTeacher(user.getRefId())
                    .stream().map(Course::getCid).collect(Collectors.toList());
        }
        List<String[]> rows = new ArrayList<>();
        for (Score sc : scoreService.findAll()) {
            if (allowedCids != null && !allowedCids.contains(sc.getCid())) {
                continue;
            }
            rows.add(new String[]{
                    sc.getSid() == null ? "" : String.valueOf(sc.getSid()),
                    sc.getCid() == null ? "" : String.valueOf(sc.getCid()),
                    sc.getScore() == null ? "" : String.valueOf(sc.getScore())
            });
        }
        byte[] data = ExcelUtil.export("成绩信息",
                new String[]{"学号", "课程编号", "成绩"}, rows);
        ExcelUtil.write(response, data, "scores.xlsx");
    }

    /** 教师端批量录入成绩：每行格式 "学号,分数"，校验教师归属与分数范围 */
    @PostMapping("/batchInput")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_ADD)
    @ResponseBody
    public Map<String, Object> batchInput(@RequestParam Integer cid,
                                          @RequestParam String lines,
                                          HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || (!user.isAdmin() && !user.isTeacher())) {
            return result(403, "仅教师或管理员可批量录入成绩");
        }
        if (user.isTeacher() && user.getRefId() != null) {
            List<Integer> myCids = scoreService.findCoursesByTeacher(user.getRefId())
                    .stream().map(Course::getCid).collect(Collectors.toList());
            if (!myCids.contains(cid)) {
                return result(403, "越权拦截：只能录入本人所教课程的成绩");
            }
        }
        int updated = 0, added = 0;
        List<String> errors = new ArrayList<>();
        for (String raw : lines.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("[,，\\s]+");
            if (parts.length < 2) {
                errors.add("格式错误：" + line);
                continue;
            }
            try {
                Integer sid = Integer.parseInt(parts[0].trim());
                double val = Double.parseDouble(parts[1].trim());
                if (val < 0 || val > 100) {
                    errors.add("分数越界(0-100)：" + line);
                    continue;
                }
                Score existing = scoreService.findBySidAndCid(sid, cid);
                if (existing != null) {
                    existing.setScore(val);
                    scoreService.update(existing);
                    updated++;
                } else {
                    Score sc = new Score();
                    sc.setSid(sid);
                    sc.setCid(cid);
                    sc.setScore(val);
                    scoreService.add(sc);
                    added++;
                }
            } catch (NumberFormatException e) {
                errors.add("数字解析失败：" + line);
            }
        }
        Map<String, Object> r = result(200, "批量录入完成：新增" + added + "条，更新" + updated + "条"
                + (errors.isEmpty() ? "" : "，跳过" + errors.size() + "条"));
        r.put("added", added);
        r.put("updated", updated);
        r.put("errors", errors);
        return r;
    }

    @PostMapping("/import")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_IMPORT)
    public String importExcel(@RequestParam("file") MultipartFile file) throws Exception {
        List<Score> list = new ArrayList<>();
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 3 || r[0].isEmpty() || r[1].isEmpty()) {
                continue;
            }
            Score sc = new Score();
            sc.setSid(ExcelUtil.toInt(r[0]));
            sc.setCid(ExcelUtil.toInt(r[1]));
            sc.setScore(ExcelUtil.toDouble(r[2]));
            list.add(sc);
        }
        scoreService.batchAdd(list);
        return "redirect:/sc/list";
    }

    @PostMapping("/batchDelete")
    @RequiresPermissions(ButtonPermissionCatalog.SCORE_DELETE)
    @ResponseBody
    public Map<String, Object> batchDelete(@RequestParam("sids") String sidsStr,
                              @RequestParam("cids") String cidsStr) {
        try {
            List<Integer> sids = Arrays.stream(sidsStr.split(","))
                    .filter(s -> !s.trim().isEmpty())
                    .map(Integer::parseInt)
                    .collect(Collectors.toList());
            List<Integer> cids = Arrays.stream(cidsStr.split(","))
                    .filter(s -> !s.trim().isEmpty())
                    .map(Integer::parseInt)
                    .collect(Collectors.toList());
            boolean ok = scoreService.batchDelete(sids, cids);
            return ok ? result(200, "批量删除成功") : result(500, "批量删除失败");
        } catch (Exception e) {
            return result(500, "批量删除异常：" + e.getMessage());
        }
    }
    private Map<String, Object> result(int code, String msg) {
        Map<String, Object> r = new HashMap<>();
        r.put("code", code);
        r.put("msg", msg);
        return r;
    }
}
