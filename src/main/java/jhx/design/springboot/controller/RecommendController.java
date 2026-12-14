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

    @GetMapping({"", "/page"})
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

        Map<Integer, Map<Integer, Double>> ratings = new HashMap<>();
        for (Score sc : all) {
            if (sc.getSid() == null || sc.getCid() == null || sc.getScore() == null) continue;
            ratings.computeIfAbsent(sc.getSid(), k -> new HashMap<>()).put(sc.getCid(), sc.getScore());
        }

        Map<Integer, Double> target = ratings.get(sid);
        if (target == null || target.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Integer, Double> sims = new HashMap<>();
        for (Map.Entry<Integer, Map<Integer, Double>> e : ratings.entrySet()) {
            Integer other = e.getKey();
            if (other.equals(sid)) continue;
            double dot = 0, normT = 0, normO = 0;
            for (Map.Entry<Integer, Double> t : target.entrySet()) {
                Double o = e.getValue().get(t.getKey());
                dot += t.getValue() * (o == null ? 0 : o);
                normT += t.getValue() * t.getValue();
            }
            for (Double v : e.getValue().values()) normO += v * v;
            if (normT == 0 || normO == 0) continue;
            double sim = dot / (Math.sqrt(normT) * Math.sqrt(normO));
            if (sim > 0) sims.put(other, sim);
        }

        Map<Integer, Double> scoreSum = new HashMap<>();
        Map<Integer, Double> simAbsSum = new HashMap<>();
        for (Map.Entry<Integer, Double> se : sims.entrySet()) {
            Map<Integer, Double> otherRatings = ratings.get(se.getKey());
            for (Map.Entry<Integer, Double> oe : otherRatings.entrySet()) {
                if (target.containsKey(oe.getKey())) continue;
                scoreSum.merge(oe.getKey(), se.getValue() * oe.getValue(), Double::sum);
                simAbsSum.merge(oe.getKey(), se.getValue(), Double::sum);
            }
        }

        Map<Integer, Double> pred = new HashMap<>();
        for (Map.Entry<Integer, Double> pe : scoreSum.entrySet()) {
            pred.put(pe.getKey(), pe.getValue() / simAbsSum.get(pe.getKey()));
        }

        List<Integer> ids = new ArrayList<>(pred.keySet());
        ids.sort((a, b) -> {
            int cmp = Double.compare(pred.get(b), pred.get(a));
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });

        Map<Integer, Course> courseMap = new HashMap<>();
        for (Course c : courses) courseMap.put(c.getCid(), c);
        List<Course> result = new ArrayList<>();
        for (Integer cid : ids) {
            if (result.size() >= topN) break;
            Course c = courseMap.get(cid);
            if (c != null) result.add(c);
        }
        return result;
    }
}
