package jhx.design.springboot.controller;

import com.github.pagehelper.PageInfo;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.ScoreService;
import jhx.design.springboot.service.CourseService;
import jhx.design.springboot.service.StudentService;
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
        boolean ok = scoreService.enroll(user.getRefId(), cid);
        if (!ok) return result(500, "选课失败：课程不存在或已选过该课程");
        return result(200, "选课成功");
    }

    @PostMapping("/drop")
    @ResponseBody
    public Map<String, Object> drop(@RequestParam Integer cid, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息，无法退课");
        }
        boolean ok = scoreService.drop(user.getRefId(), cid);
        if (!ok) return result(500, "退课失败：未选该课程或已有成绩不可退");
        return result(200, "退课成功");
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
    public String add(Score sc) {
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
    public String update(Score sc) {
        scoreService.update(sc);
        return "redirect:/sc/list";
    }

    @GetMapping("/delete")
    public String delete(Integer sid, Integer cid) {
        scoreService.delete(sid, cid);
        return "redirect:/sc/list";
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (Score sc : scoreService.findAll()) {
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

    @PostMapping("/import")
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
