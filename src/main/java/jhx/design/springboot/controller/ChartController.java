package jhx.design.springboot.controller;

import jhx.design.springboot.service.ScoreService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/chart")
public class ChartController {

    @Autowired
    private ScoreService scoreService;

    @GetMapping
    public String index() {
        return "chart";
    }

    // 数据看板：Thymeleaf 模板，统一顶部导航，复用下面两个接口，不新增 SQL
    @GetMapping("/dashboard")
    public String dashboard() {
        return "dashboard";
    }

    @GetMapping("/courseEnroll")
    @ResponseBody
    public List<Map<String, Object>> courseEnroll() {
        return scoreService.countEnrollmentByCourse();
    }

    @GetMapping("/scoreDistribution")
    @ResponseBody
    public Map<String, Object> scoreDistribution() {
        Map<String, Object> result = new HashMap<>();
        result.put("data", scoreService.countScoreDistribution());
        return result;
    }
}
