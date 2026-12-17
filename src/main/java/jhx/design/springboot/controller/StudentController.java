package jhx.design.springboot.controller;

import jakarta.servlet.http.HttpSession;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.ScoreService;
import jhx.design.springboot.service.StudentService;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import com.github.pagehelper.PageInfo;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import java.util.ArrayList;
import java.util.List;

@Controller
@RequestMapping("/student")
public class StudentController {
    @Autowired
    private StudentService studentService;
    @Autowired
    private ScoreService scoreService;
    @Autowired
    private UserService userService;

    @GetMapping("/list")
    public String list(@RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "8") int pageSize,
                       @RequestParam(defaultValue = "") String sName,
                       @RequestParam(defaultValue = "") String sMajor,
                       HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        PageInfo<Student> page;
        // 教师数据隔离：只看选了自己课程的学生（先过滤后分页）
        if (user != null && user.isTeacher() && user.getRefId() != null) {
            List<Integer> allowed = scoreService.findStudentIdsByTeacher(user.getRefId());
            List<Student> mine = new ArrayList<>();
            for (Student st : studentService.findAll()) {
                if (!allowed.contains(st.getSid())) continue;
                if (sName != null && !sName.isEmpty() && (st.getsName() == null || !st.getsName().contains(sName))) continue;
                if (sMajor != null && !sMajor.isEmpty() && (st.getsMajor() == null || !st.getsMajor().contains(sMajor))) continue;
                mine.add(st);
            }
            int from = (pageNum - 1) * pageSize;
            int to = Math.min(from + pageSize, mine.size());
            page = new PageInfo<>(from <= to ? mine.subList(from, to) : new ArrayList<>());
            page.setTotal(mine.size());
            page.setPageNum(pageNum);
            page.setPageSize(pageSize);
            page.setPages((mine.size() + pageSize - 1) / pageSize);
        } else {
            page = studentService.findPage(pageNum, pageSize, sName, sMajor);
        }
        model.addAttribute("page", page);
        model.addAttribute("sName", sName);
        model.addAttribute("sMajor", sMajor);
        return "student-list";
    }

    @GetMapping("/toAdd")
    public String toAdd() { return "student-add"; }

    @PostMapping("/add")
    public String add(Student student) {
        String sNo = student.getsNo() == null ? "" : student.getsNo().trim();
        if (!sNo.isEmpty() && studentService.findBySNo(sNo) != null) {
            return "redirect:/student/list?err=" + enc("学号 " + sNo + " 已存在，请换一个");
        }
        if (!sNo.isEmpty() && userService.findByUsername(sNo) != null) {
            return "redirect:/student/list?err=" + enc("账号 " + sNo + " 已被占用，请换一个");
        }
        student.setsNo(sNo);
        studentService.add(student);
        return "redirect:/student/list";
    }

    @GetMapping("/toUpdate")
    public String toUpdate(Integer sid, Model model) {
        Student student = studentService.findById(sid);
        model.addAttribute("student", student);
        return "student-update";
    }

    @PostMapping("/update")
    public String update(Student student) {
        String sNo = student.getsNo() == null ? "" : student.getsNo().trim();
        Student exist = studentService.findBySNo(sNo);
        if (!sNo.isEmpty() && exist != null && !exist.getSid().equals(student.getSid())) {
            return "redirect:/student/list?err=" + enc("学号 " + sNo + " 已被其他学生占用");
        }
        User other = userService.findByUsername(sNo);
        if (!sNo.isEmpty() && other != null
                && (other.getRefId() == null || !other.getRefId().equals(student.getSid()))) {
            return "redirect:/student/list?err=" + enc("账号 " + sNo + " 已被占用，请换一个");
        }
        student.setsNo(sNo);
        studentService.update(student);
        return "redirect:/student/list";
    }

    @GetMapping("/delete")
    public String delete(Integer sid) {
        studentService.delete(sid);
        return "redirect:/student/list";
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (Student s : studentService.findAll()) {
            rows.add(new String[]{
                    s.getsNo() == null ? "" : s.getsNo(),
                    s.getsName() == null ? "" : s.getsName(),
                    s.getsGender() == null ? "" : s.getsGender(),
                    s.getsMajor() == null ? "" : s.getsMajor()
            });
        }
        byte[] data = ExcelUtil.export("学生信息",
                new String[]{"学号", "姓名", "性别", "专业"}, rows);
        ExcelUtil.write(response, data, "students.xlsx");
    }

    @PostMapping("/import")
    public String importExcel(@RequestParam("file") MultipartFile file) throws Exception {
        List<Student> list = new ArrayList<>();
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 4 || r[1].isEmpty()) {
                continue;
            }
            Student s = new Student();
            s.setsNo(r[0]);
            s.setsName(r[1]);
            s.setsGender(r[2]);
            s.setsMajor(r[3]);
            list.add(s);
        }
        int ok = studentService.batchAdd(list);
        return "redirect:/student/list?ok=" + enc("导入完成：成功 " + ok + " 条，跳过 "
                + (list.size() - ok) + " 条（学号重复或数据不完整）");
    }

    private String enc(String msg) {
        try {
            return java.net.URLEncoder.encode(msg, "UTF-8");
        } catch (Exception e) {
            return msg;
        }
    }
}