package jhx.design.springboot.controller;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.TeacherService;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.util.ExcelUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import java.util.ArrayList;
import java.util.List;

@Controller
@RequestMapping("/teacher")
public class TeacherController {
    @Autowired
    private TeacherService teacherService;
    @Autowired
    private UserService userService;

    @GetMapping("/list")
    public String list(@RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "8") int pageSize,
                       @RequestParam(defaultValue = "") String tName,
                       @RequestParam(defaultValue = "") String tDept,
                       Model model) {
        PageInfo<Teacher> page = teacherService.findPage(pageNum, pageSize, tName, tDept);
        model.addAttribute("page", page);
        model.addAttribute("tName", tName);
        model.addAttribute("tDept", tDept);
        return "teacher-list";
    }

    @GetMapping("/toAdd")
    public String toAdd() { return "teacher-add"; }

    @PostMapping("/add")
    public String add(Teacher teacher) {
        String tNo = teacher.getTNo() == null ? "" : teacher.getTNo().trim();
        if (!tNo.isEmpty() && teacherService.findByTNo(tNo) != null) {
            return "redirect:/teacher/list?err=" + enc("教工号 " + tNo + " 已存在，请换一个");
        }
        if (!tNo.isEmpty() && userService.findByUsername(tNo) != null) {
            return "redirect:/teacher/list?err=" + enc("账号 " + tNo + " 已被占用，请换一个");
        }
        teacher.setTNo(tNo);
        teacherService.add(teacher);
        return "redirect:/teacher/list";
    }

    @GetMapping("/toUpdate")
    public String toUpdate(Integer tid, Model model) {
        Teacher teacher = teacherService.findById(tid);
        model.addAttribute("teacher", teacher);
        return "teacher-update";
    }

    @PostMapping("/update")
    public String update(Teacher teacher) {
        String tNo = teacher.getTNo() == null ? "" : teacher.getTNo().trim();
        Teacher exist = teacherService.findByTNo(tNo);
        if (!tNo.isEmpty() && exist != null && !exist.getTid().equals(teacher.getTid())) {
            return "redirect:/teacher/list?err=" + enc("教工号 " + tNo + " 已被其他教师占用");
        }
        User other = userService.findByUsername(tNo);
        if (!tNo.isEmpty() && other != null
                && (other.getRefId() == null || !other.getRefId().equals(teacher.getTid()))) {
            return "redirect:/teacher/list?err=" + enc("账号 " + tNo + " 已被占用，请换一个");
        }
        teacher.setTNo(tNo);
        teacherService.update(teacher);
        return "redirect:/teacher/list";
    }

    @GetMapping("/delete")
    public String delete(Integer tid) {
        teacherService.delete(tid);
        return "redirect:/teacher/list";
    }

    @GetMapping("/export")
    public void export(HttpServletResponse response) throws Exception {
        List<String[]> rows = new ArrayList<>();
        for (Teacher t : teacherService.findAll()) {
            rows.add(new String[]{
                    t.getTNo() == null ? "" : t.getTNo(),
                    t.getTname() == null ? "" : t.getTname(),
                    t.getTsex() == null ? "" : t.getTsex(),
                    t.getTage() == null ? "" : String.valueOf(t.getTage()),
                    t.getTphone() == null ? "" : t.getTphone(),
                    t.getTdept() == null ? "" : t.getTdept()
            });
        }
        byte[] data = ExcelUtil.export("教师信息",
                new String[]{"教工号", "姓名", "性别", "年龄", "电话", "院系"}, rows);
        ExcelUtil.write(response, data, "teachers.xlsx");
    }

    @PostMapping("/import")
    public String importExcel(@RequestParam("file") MultipartFile file) throws Exception {
        List<Teacher> list = new ArrayList<>();
        for (String[] r : ExcelUtil.readRows(file.getInputStream())) {
            if (r.length < 6 || r[1].isEmpty()) {
                continue;
            }
            Teacher t = new Teacher();
            t.setTNo(r[0]);
            t.setTname(r[1]);
            t.setTsex(r[2]);
            t.setTage(ExcelUtil.toInt(r[3]));
            t.setTphone(r[4]);
            t.setTdept(r[5]);
            list.add(t);
        }
        int ok = teacherService.batchAdd(list);
        return "redirect:/teacher/list?ok=" + enc("导入完成：成功 " + ok + " 条，跳过 "
                + (list.size() - ok) + " 条（教工号重复或数据不完整）");
    }

    private String enc(String msg) {
        try {
            return java.net.URLEncoder.encode(msg, "UTF-8");
        } catch (Exception e) {
            return msg;
        }
    }
}