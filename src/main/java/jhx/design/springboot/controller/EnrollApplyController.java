package jhx.design.springboot.controller;

import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.EnrollApply;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.BizConfigService;
import jhx.design.springboot.service.EnrollApplyService;
import jhx.design.springboot.service.ScoreService;
import jhx.design.springboot.util.EnrollPolicy;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 选课申请 / 审批 / 客户化业务规则配置。
 * 权限由 MenuAuthorizationFilter 控制：学生自助路径（/enroll/my、apply、draft、submitDraft、withdraw）、
 * 教师审批（/enroll/pending、approve、reject）、管理员（/enroll/admin/config）。
 */
@Controller
@RequestMapping("/enroll")
public class EnrollApplyController {

    @Autowired
    private EnrollApplyService applyService;
    @Autowired
    private ScoreService scoreService;
    @Autowired
    private BizConfigService configService;

    // ===== 学生页 =====
    @GetMapping("/my")
    public String my(HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        Integer sid = user != null && user.isStudent() ? user.getRefId() : null;
        model.addAttribute("bound", sid != null);
        model.addAttribute("applies", sid == null ? new ArrayList<EnrollApply>() : applyService.findBySid(sid));
        model.addAttribute("selected", sid == null ? new ArrayList<Course>() : scoreService.findSelectedCourses(sid));
        model.addAttribute("available", sid == null ? new ArrayList<Course>() : scoreService.findUnselectedCourses(sid));
        model.addAttribute("approvalRequired", configService.approvalRequired());
        model.addAttribute("conflictCheckEnabled", configService.conflictCheckEnabled());
        model.addAttribute("maxCourses", configService.maxCourses());
        model.addAttribute("windowStart", configService.windowStart());
        model.addAttribute("windowEnd", configService.windowEnd());
        return "enroll-my";
    }

    @GetMapping("/api/my")
    @ResponseBody
    public Map<String, Object> apiMy(HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息");
        }
        Map<String, Object> r = result(200, "ok");
        r.put("list", applyService.findBySid(user.getRefId()));
        return r;
    }

    // ===== 学生动作 =====
    @PostMapping("/apply")
    @ResponseBody
    public Map<String, Object> apply(@RequestParam Integer cid,
                                     @RequestParam(required = false) String reason,
                                     HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息，无法提交申请");
        }
        EnrollApply a = applyService.create(user.getRefId(), cid, reason, false);
        Map<String, Object> r = result(200, "申请已提交，等待教师审批");
        r.put("applyId", a.getId());
        r.put("status", a.getStatus());
        return r;
    }

    @PostMapping("/draft")
    @ResponseBody
    public Map<String, Object> draft(@RequestParam Integer cid,
                                     @RequestParam(required = false) String reason,
                                     HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息，无法保存草稿");
        }
        EnrollApply a = applyService.create(user.getRefId(), cid, reason, true);
        Map<String, Object> r = result(200, "草稿已保存");
        r.put("applyId", a.getId());
        r.put("status", a.getStatus());
        return r;
    }

    @PostMapping("/submitDraft")
    @ResponseBody
    public Map<String, Object> submitDraft(@RequestParam Integer applyId, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息");
        }
        EnrollApply a = applyService.submitDraft(user.getRefId(), applyId);
        Map<String, Object> r = result(200, "草稿已提交，等待教师审批");
        r.put("status", a.getStatus());
        return r;
    }

    @PostMapping("/withdraw")
    @ResponseBody
    public Map<String, Object> withdraw(@RequestParam Integer applyId, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || !user.isStudent() || user.getRefId() == null) {
            return result(403, "当前账号未绑定学生信息");
        }
        EnrollApply a = applyService.withdraw(user.getRefId(), applyId);
        Map<String, Object> r = result(200, "申请已撤回");
        r.put("status", a.getStatus());
        return r;
    }

    // ===== 教师 / 管理员审批页 =====
    @GetMapping("/pending")
    public String pending(@RequestParam(defaultValue = "ALL") String status,
                          HttpSession session, Model model) {
        User user = (User) session.getAttribute("user");
        List<EnrollApply> applies = applyService.findForReview(user, status);
        model.addAttribute("applies", applies);
        model.addAttribute("status", status);
        model.addAttribute("isAdmin", user != null && user.isAdmin());
        return "enroll-pending";
    }

    /** 申请单的审批日志；路径挂在 /enroll/pending 下，复用教师的菜单权限前缀。 */
    @GetMapping("/pending/logs")
    @ResponseBody
    public Map<String, Object> logs(@RequestParam Integer applyId, HttpSession session) {
        User user = (User) session.getAttribute("user");
        if (user == null || (!user.isAdmin() && !user.isTeacher())) {
            return result(403, "仅教师或管理员可查看审批日志");
        }
        Map<String, Object> r = result(200, "ok");
        r.put("list", applyService.logs(applyId));
        return r;
    }

    @PostMapping("/approve")
    @ResponseBody
    public Map<String, Object> approve(@RequestParam Integer applyId,
                                       @RequestParam(required = false) String comment,
                                       HttpSession session) {
        User user = (User) session.getAttribute("user");
        EnrollApply a = applyService.review(user, applyId, true, comment);
        Map<String, Object> r = result(200, "审批通过，已为学生落选课");
        r.put("status", a.getStatus());
        return r;
    }

    @PostMapping("/reject")
    @ResponseBody
    public Map<String, Object> reject(@RequestParam Integer applyId,
                                      @RequestParam(required = false) String comment,
                                      HttpSession session) {
        User user = (User) session.getAttribute("user");
        EnrollApply a = applyService.review(user, applyId, false, comment);
        Map<String, Object> r = result(200, "已驳回该申请");
        r.put("status", a.getStatus());
        return r;
    }

    // ===== 管理员：客户化业务规则配置 =====
    @GetMapping("/admin/config")
    public String configPage(Model model) {
        model.addAttribute("cfg", configService.all());
        model.addAttribute("keys", EnrollPolicy.defaults().keySet());
        return "biz-config";
    }

    /** 局部保存：只更新传入的配置项；校验失败返回 400 与错误原因，校验通过后下次请求即生效。 */
    @PostMapping("/admin/config")
    @ResponseBody
    public Map<String, Object> saveConfig(@RequestParam Map<String, String> params) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : EnrollPolicy.defaults().keySet()) {
            if (params.containsKey(key)) {
                values.put(key, params.get(key));
            }
        }
        // 页面复选框用 on/off 形式传
        if (params.containsKey("conflictCheck")) {
            values.put(EnrollPolicy.K_CONFLICT, EnrollPolicy.toBool(params.get("conflictCheck"), true) ? "1" : "0");
        }
        if (params.containsKey("approvalRequired")) {
            values.put(EnrollPolicy.K_APPROVAL, EnrollPolicy.toBool(params.get("approvalRequired"), false) ? "1" : "0");
        }
        if (values.isEmpty()) {
            return result(400, "没有可保存的配置项");
        }
        try {
            Map<String, String> saved = configService.save(values);
            Map<String, Object> r = result(200, "配置已保存，下一次请求即生效");
            r.put("config", saved);
            return r;
        } catch (IllegalArgumentException e) {
            return result(400, e.getMessage());
        }
    }

    private Map<String, Object> result(int code, String msg) {
        Map<String, Object> r = new HashMap<>();
        r.put("code", code);
        r.put("msg", msg);
        return r;
    }

    @ExceptionHandler(SecurityException.class)
    @ResponseBody
    public Map<String, Object> onSecurity(SecurityException e) {
        return result(403, e.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    @ResponseBody
    public Map<String, Object> onBiz(RuntimeException e) {
        return result(409, e.getMessage());
    }
}
