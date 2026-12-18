package jhx.design.springboot.controller;

import jhx.design.springboot.entity.IntegrationOutbox;
import jhx.design.springboot.mapper.IntegrationOutboxMapper;
import jhx.design.springboot.service.OutboxDispatcher;
import jhx.design.springboot.util.OutboxPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 集成 outbox 对账页（仅管理员）：查看审批结果投递状态、重试次数、回执号，可手工重置 DEAD 并立即投递。
 */
@Controller
@RequestMapping("/integration")
public class IntegrationController {

    @Autowired
    private IntegrationOutboxMapper outboxMapper;
    @Autowired
    private OutboxDispatcher dispatcher;

    @GetMapping("/outbox")
    public String outboxPage(Model model) {
        model.addAttribute("items", outboxMapper.findAll());
        model.addAttribute("summary", summaryMap());
        model.addAttribute("dispatchEnabled", dispatcher.isEnabled());
        return "integration-outbox";
    }

    @GetMapping("/api/outbox")
    @ResponseBody
    public Map<String, Object> apiOutbox() {
        Map<String, Object> summary = summaryMap();
        Map<String, Object> r = new HashMap<>();
        r.put("code", 200);
        r.put("msg", "ok");
        r.put("summary", summary);
        r.put("items", outboxMapper.findAll());
        r.put("dispatchEnabled", dispatcher.isEnabled());
        return r;
    }

    @PostMapping("/retry")
    @ResponseBody
    public Map<String, Object> retry(@RequestParam Integer id) {
        int rows = outboxMapper.resetForRetry(id);
        Map<String, Object> r = new HashMap<>();
        r.put("code", rows > 0 ? 200 : 409);
        r.put("msg", rows > 0 ? "已重置为 PENDING，等待下次投递" : "仅 DEAD 状态的记录可重置重试");
        r.put("reset", rows);
        return r;
    }

    @PostMapping("/dispatch")
    @ResponseBody
    public Map<String, Object> dispatchNow() {
        int processed = dispatcher.dispatchDue();
        Map<String, Object> r = new HashMap<>();
        r.put("code", 200);
        r.put("msg", "本轮投递 " + processed + " 条");
        r.put("processed", processed);
        return r;
    }

    private Map<String, Object> summaryMap() {
        Map<String, Object> summary = new HashMap<>();
        summary.put(OutboxPolicy.STATUS_PENDING, 0);
        summary.put(OutboxPolicy.STATUS_SENT, 0);
        summary.put(OutboxPolicy.STATUS_DEAD, 0);
        int total = 0;
        List<Map<String, Object>> rows = outboxMapper.summary();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                Object st = row.get("status");
                Object cnt = row.get("cnt");
                if (st == null || cnt == null) continue;
                int n;
                try {
                    n = Integer.parseInt(String.valueOf(cnt));
                } catch (NumberFormatException e) {
                    continue;
                }
                summary.put(String.valueOf(st), n);
                total += n;
            }
        }
        summary.put("total", total);
        return summary;
    }
}
