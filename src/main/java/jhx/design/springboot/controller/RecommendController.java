package jhx.design.springboot.controller;

import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.service.CourseService;
import jhx.design.springboot.service.ScoreService;
import jhx.design.springboot.service.StudentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@Controller
@RequestMapping("/recommend")
public class RecommendController {

    @Autowired
    private ScoreService scoreService;
    @Autowired
    private CourseService courseService;
    @Autowired
    private StudentService studentService;

    @GetMapping("/page")
    public String page(Model model) {
        model.addAttribute("students", studentService.findAll());
        return "recommend";
    }

    @GetMapping("/api")
    @ResponseBody
    public List<Course> api(@RequestParam Integer sid) {
        if (sid == null) {
            return Collections.emptyList();
        }
        return recommend(sid, 5);
    }

    public List<Course> recommend(Integer sid, int topN) {
        List<Score> all = scoreService.findAll();
        List<Course> courses = courseService.findAll();
        Set<Integer> selected = new HashSet<>();
        Map<Integer, Integer> count = new HashMap<>();
        for (Score sc : all) {
            count.merge(sc.getCid(), 1, Integer::sum);
            if (sc.getSid() != null && sc.getSid().equals(sid)) {
                selected.add(sc.getCid());
            }
        }
        List<Integer> ids = new ArrayList<>();
        for (Course c : courses) {
            ids.add(c.getCid());
        }
        ids.removeAll(selected);
        ids.sort((a, b) -> {
            int cmp = Integer.compare(count.getOrDefault(b, 0), count.getOrDefault(a, 0));
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });
        List<Course> result = new ArrayList<>();
        for (Integer cid : ids) {
            if (result.size() >= topN) break;
            for (Course c : courses) {
                if (c.getCid().equals(cid)) {
                    result.add(c);
                    break;
                }
            }
        }
        return result;
    }
}
