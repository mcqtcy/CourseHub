package jhx.design.springboot.controller;

import jhx.design.springboot.entity.Student;
import jhx.design.springboot.service.StudentService;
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

    @GetMapping("/list")
    public String list(@RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "5") int pageSize,
                       @RequestParam(defaultValue = "") String sName,
                       @RequestParam(defaultValue = "") String sMajor,
                       Model model) {
        PageInfo<Student> page = studentService.findPage(pageNum, pageSize, sName, sMajor);
        model.addAttribute("page", page);
        model.addAttribute("sName", sName);
        model.addAttribute("sMajor", sMajor);
        return "student-list";
    }

    @GetMapping("/toAdd")
    public String toAdd() { return "student-add"; }

    @PostMapping("/add")
    public String add(Student student) {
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
                    s.getSid() == null ? "" : String.valueOf(s.getSid()),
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
            s.setsName(r[1]);
            s.setsGender(r[2]);
            s.setsMajor(r[3]);
            list.add(s);
        }
        studentService.batchAdd(list);
        return "redirect:/student/list";
    }
}