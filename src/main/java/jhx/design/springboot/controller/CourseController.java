package jhx.design.springboot.controller;

import com.github.pagehelper.PageInfo;
import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.CourseService;
import jhx.design.springboot.service.ScoreService;
import jhx.design.springboot.service.TeacherService;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/course")
public class CourseController {
    @Autowired
    private CourseService courseService;
    @Autowired
    private TeacherService teacherService;
    @Autowired
    private ScoreService scoreService;

    /** 把 SQL 统计结果转成 cid -> 已选人数，供课程列表前端展示。 */
    public static Map<Integer, Integer> toEnrollmentMap(List<Map<String, Object>> rows) {
        Map<Integer, Integer> result = new HashMap<>();
        if (rows == null) return result;
        for (Map<String, Object> row : rows) {
            if (row == null || row.get("cid") == null || row.get("cnt") == null) continue;
            try {
                result.put(Integer.valueOf(String.valueOf(row.get("cid"))),
                           Integer.valueOf(String.valueOf(row.get("cnt"))));
            } catch (NumberFormatException ignored) {
                // 脏数据不展示，不能让一个坏值把整张统计表带崩
            }
        }
        return result;
    }

    /** 课程列表页用它填充「已选人数」列；不改原有统计接口。 */
    @GetMapping("/api/enrollmentStats")
    @ResponseBody
    public Map<Integer, Integer> enrollmentStats() {
        return toEnrollmentMap(scoreService.countEnrollmentByCourse());
    }

    @GetMapping("/list")
    public String list(@RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "8") int pageSize,
                       @RequestParam(defaultValue = "") String cname,
                       @RequestParam(defaultValue = "") String tname,
                       HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        PageInfo<Course> page;
        // 教师数据隔离：课程列表只保留自己所教课程（先过滤后分页，保证页数正确）
        if (user != null && user.isTeacher() && user.getRefId() != null) {
            List<Course> mine = new ArrayList<>();
            for (Course c : courseService.findAll()) {
                if (!user.getRefId().equals(c.getTid())) continue;
                if (cname != null && !cname.isEmpty() && (c.getCname() == null || !c.getCname().contains(cname))) continue;
                if (tname != null && !tname.isEmpty() && (c.getTname() == null || !c.getTname().contains(tname))) continue;
                mine.add(c);
            }
            int from = (pageNum - 1) * pageSize;
            int to = Math.min(from + pageSize, mine.size());
            page = new PageInfo<>(from <= to ? mine.subList(from, to) : new ArrayList<>());
            page.setTotal(mine.size());
            page.setPageNum(pageNum);
            page.setPageSize(pageSize);
            page.setPages((mine.size() + pageSize - 1) / pageSize);
        } else {
            page = courseService.findPage(pageNum, pageSize, cname, tname);
        }
        model.addAttribute("page", page);
        model.addAttribute("cname", cname);
        model.addAttribute("tname", tname);
        return "course-list";
    }

    @GetMapping("/toAdd")
    public String toAdd(Model model) {
        List<Teacher> teachers = teacherService.findAll();
        model.addAttribute("teachers", teachers);
        return "course-add";
    }

    @PostMapping("/add")
    public String add(Course course) {
        courseService.add(course);
        return "redirect:/course/list";
    }

    @GetMapping("/toUpdate")
    public String toUpdate(Integer cid, Model model) {
        Course course = courseService.findById(cid);
        List<Teacher> teachers = teacherService.findAll();
        model.addAttribute("course", course);
        model.addAttribute("teachers", teachers);
        return "course-update";
    }

    @PostMapping("/update")
    public String update(Course course) {
        courseService.update(course);
        return "redirect:/course/list";
    }

    @GetMapping("/delete")
    public String delete(Integer cid) {
        courseService.delete(cid);
        return "redirect:/course/list";
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (Course c : courseService.findAll()) {
            rows.add(new String[]{
                    c.getCid() == null ? "" : String.valueOf(c.getCid()),
                    c.getCname() == null ? "" : c.getCname(),
                    c.getCredit() == null ? "" : String.valueOf(c.getCredit()),
                    c.getTid() == null ? "" : String.valueOf(c.getTid()),
                    c.getCapacity() == null ? "" : String.valueOf(c.getCapacity())
            });
        }
        byte[] data = ExcelUtil.export("课程信息",
                new String[]{"课程编号", "课程名称", "学分", "教师编号", "课程容量"}, rows);
        ExcelUtil.write(response, data, "courses.xlsx");
    }

    @PostMapping("/import")
    public String importExcel(@RequestParam("file") MultipartFile file) throws Exception {
        List<Course> list = new ArrayList<>();
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 4 || r[1].isEmpty() || r[3].isEmpty()) {
                continue;
            }
            Course c = new Course();
            c.setCname(r[1]);
            c.setCredit(ExcelUtil.toDouble(r[2]));
            c.setTid(ExcelUtil.toInt(r[3]));
            if (r.length >= 5 && !r[4].isEmpty()) {
                c.setCapacity(ExcelUtil.toInt(r[4]));
            }
            list.add(c);
        }
        courseService.batchAdd(list);
        return "redirect:/course/list";
    }

    @GetMapping("/api/teachers")
    @ResponseBody
    public List<Teacher> teacherList() {
        return teacherService.findAll();
    }
}
