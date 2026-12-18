package jhx.design.springboot.service;

import jhx.design.springboot.entity.ApprovalLog;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.EnrollApply;
import jhx.design.springboot.entity.IntegrationOutbox;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.mapper.ApprovalLogMapper;
import jhx.design.springboot.mapper.CourseMapper;
import jhx.design.springboot.mapper.EnrollApplyMapper;
import jhx.design.springboot.mapper.IntegrationOutboxMapper;
import jhx.design.springboot.mapper.ScoreMapper;
import jhx.design.springboot.util.EnrollApplyStateMachine;
import jhx.design.springboot.util.EnrollPolicy;
import jhx.design.springboot.util.OutboxPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 选课申请单 + 审批流 + 审批结果入集成 outbox。
 * 状态机与权限判断在 util/EnrollApplyStateMachine；审批落选课复用 ScoreService.enroll（同一事务）。
 */
@Service
public class EnrollApplyService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private EnrollApplyMapper applyMapper;
    @Autowired
    private ApprovalLogMapper logMapper;
    @Autowired
    private IntegrationOutboxMapper outboxMapper;
    @Autowired
    private ScoreMapper scoreMapper;
    @Autowired
    private CourseMapper courseMapper;
    @Autowired
    private ScoreService scoreService;
    @Autowired
    private BizConfigService configService;

    public List<EnrollApply> findBySid(Integer sid) {
        return applyMapper.findBySid(sid);
    }

    /** 教师只看自己所教课程；管理员看全部。 */
    public List<EnrollApply> findForReview(User reviewer, String status) {
        Integer teacherTid = (reviewer != null && reviewer.isTeacher()) ? reviewer.getRefId() : null;
        return applyMapper.findForReview(status, teacherTid);
    }

    public List<ApprovalLog> logs(Integer applyId) {
        return logMapper.findByApplyId(applyId);
    }

    /** 学生提交选课申请（asDraft=true 存草稿，false 直接进入待审）。 */
    @Transactional(rollbackFor = Exception.class)
    public EnrollApply create(Integer sid, Integer cid, String reason, boolean asDraft) {
        if (sid == null || cid == null) {
            throw new IllegalArgumentException("缺少课程参数");
        }
        Course target = courseMapper.findById(cid);
        if (target == null) {
            throw new IllegalArgumentException("课程不存在");
        }
        // 锁学生行：同一学生的申请/撤回串行化，避免并发提交同一课程绕过重复检查
        scoreMapper.lockStudentForUpdate(sid);
        if (scoreMapper.findBySidAndCid(sid, cid) != null) {
            throw new IllegalArgumentException("已选过该课程，无需申请");
        }
        String windowErr = EnrollPolicy.checkWindow(configService.windowStart(), configService.windowEnd(),
                LocalDateTime.now());
        if (windowErr != null) {
            throw new IllegalArgumentException(windowErr);
        }
        List<Course> selected = scoreMapper.findSelectedCourses(sid);
        String maxErr = EnrollPolicy.checkMaxCourses(configService.maxCourses(), selected.size());
        if (maxErr != null) {
            throw new IllegalArgumentException(maxErr);
        }
        if (configService.conflictCheckEnabled()) {
            for (Course sc : selected) {
                if (target.hasTimeConflict(sc)) {
                    throw new IllegalArgumentException("选课时间冲突：与已选课程《" + sc.getCname() + "》上课时间重叠");
                }
            }
        }
        if (!applyMapper.findActiveBySidAndCid(sid, cid).isEmpty()) {
            throw new IllegalArgumentException("该课程已有待处理的申请单，请先撤回或等待审批");
        }
        EnrollApply apply = new EnrollApply();
        apply.setSid(sid);
        apply.setCid(cid);
        apply.setReason(trim(reason, 200));
        apply.setStatus(asDraft ? EnrollApplyStateMachine.DRAFT : EnrollApplyStateMachine.PENDING);
        try {
            applyMapper.insert(apply);
        } catch (DuplicateKeyException e) {
            // 唯一索引 uk_apply_active(sid,cid,active) 兜底并发重复提交
            throw new IllegalArgumentException("该课程已有待处理的申请单，请先撤回或等待审批");
        }
        String action = asDraft ? EnrollApplyStateMachine.ACTION_DRAFT : EnrollApplyStateMachine.ACTION_SUBMIT;
        writeLog(apply.getId(), action, null, apply.getStatus(), sid, "学生", apply.getReason());
        return applyMapper.findById(apply.getId());
    }

    /** 草稿提交：DRAFT → PENDING。 */
    @Transactional(rollbackFor = Exception.class)
    public EnrollApply submitDraft(Integer sid, Integer applyId) {
        EnrollApply apply = requireOwn(sid, applyId);
        String from = apply.getStatus();
        EnrollApplyStateMachine.requireTransit(from, EnrollApplyStateMachine.PENDING);
        int rows = applyMapper.submitDraft(applyId, from, EnrollApplyStateMachine.PENDING);
        if (rows != 1) {
            throw new IllegalStateException("申请单状态已变化，请刷新后重试");
        }
        writeLog(applyId, EnrollApplyStateMachine.actionOf(from, EnrollApplyStateMachine.PENDING),
                from, EnrollApplyStateMachine.PENDING, sid, "学生", null);
        return applyMapper.findById(applyId);
    }

    /** 学生撤回：DRAFT / PENDING → WITHDRAWN。 */
    @Transactional(rollbackFor = Exception.class)
    public EnrollApply withdraw(Integer sid, Integer applyId) {
        EnrollApply apply = requireOwn(sid, applyId);
        String from = apply.getStatus();
        EnrollApplyStateMachine.requireTransit(from, EnrollApplyStateMachine.WITHDRAWN);
        int rows = applyMapper.transition(applyId, from, EnrollApplyStateMachine.WITHDRAWN,
                null, null, null, true);
        if (rows != 1) {
            throw new IllegalStateException("申请单状态已变化，请刷新后重试");
        }
        writeLog(applyId, EnrollApplyStateMachine.actionOf(from, EnrollApplyStateMachine.WITHDRAWN),
                from, EnrollApplyStateMachine.WITHDRAWN, sid, "学生", null);
        return applyMapper.findById(applyId);
    }

    /**
     * 教师/管理员审批：PENDING → APPROVED（通过才落选课）或 REJECTED。
     * CAS 更新（where status='PENDING'）保证并发重复审批只有一次生效；审批结果同事务写入 outbox。
     */
    @Transactional(rollbackFor = Exception.class)
    public EnrollApply review(User reviewer, Integer applyId, boolean approve, String comment) {
        if (reviewer == null || (!reviewer.isAdmin() && !reviewer.isTeacher())) {
            throw new SecurityException("仅教师或管理员可审批");
        }
        EnrollApply apply = applyMapper.findById(applyId);
        if (apply == null) {
            throw new IllegalArgumentException("申请单不存在");
        }
        String from = apply.getStatus();
        if (!EnrollApplyStateMachine.PENDING.equals(from)) {
            throw new IllegalStateException("该申请单当前状态为 " + from + "，不能审批");
        }
        if (!EnrollApplyStateMachine.canReview(reviewer.isAdmin(), reviewer.getRefId(), apply.getCourseTid())) {
            throw new SecurityException("越权拦截：只能审批本人所教课程的申请");
        }
        String to = approve ? EnrollApplyStateMachine.APPROVED : EnrollApplyStateMachine.REJECTED;
        String opName = reviewer.getDisplayName();
        Integer opId = reviewer.getId() != null ? reviewer.getId() : reviewer.getRefId();
        String reviewComment = trim(comment, 200);
        int rows = applyMapper.transition(applyId, from, to, opId, opName, reviewComment, true);
        if (rows != 1) {
            throw new IllegalStateException("该申请单已被其他教师处理，请刷新");
        }
        if (approve) {
            boolean ok;
            try {
                ok = scoreService.enroll(apply.getSid(), apply.getCid());
            } catch (IllegalArgumentException e) {
                // 审批期间学生选了冲突课/超出时间窗/门数上限等：抛出回滚 CAS，申请单保持 PENDING
                throw new IllegalStateException("审批落选课失败：" + e.getMessage());
            }
            if (!ok) {
                throw new IllegalStateException("审批落选课失败：课程不存在或已选过该课程");
            }
        }
        writeLog(applyId, EnrollApplyStateMachine.actionOf(from, to), from, to, opId, opName, reviewComment);
        enqueueOutbox(apply, to, opName, reviewComment == null ? "" : reviewComment);
        return applyMapper.findById(applyId);
    }

    private EnrollApply requireOwn(Integer sid, Integer applyId) {
        if (sid == null || applyId == null) {
            throw new IllegalArgumentException("缺少申请单参数");
        }
        EnrollApply apply = applyMapper.findById(applyId);
        if (apply == null) {
            throw new IllegalArgumentException("申请单不存在");
        }
        if (!sid.equals(apply.getSid())) {
            throw new SecurityException("越权拦截：只能操作本人的申请单");
        }
        return apply;
    }

    private void enqueueOutbox(EnrollApply apply, String toStatus, String reviewerName, String comment) {
        String eventId = OutboxPolicy.eventIdFor(toStatus, apply.getId());
        String payload = OutboxPolicy.buildPayload(eventId, apply.getId(), toStatus, apply.getSid(),
                apply.getCid(), reviewerName, comment == null ? "" : comment,
                LocalDateTime.now().format(FMT));
        IntegrationOutbox outbox = new IntegrationOutbox();
        outbox.setEventId(eventId);
        outbox.setEventType("ENROLL_" + toStatus);
        outbox.setPayload(payload);
        try {
            outboxMapper.insert(outbox);
        } catch (DuplicateKeyException ignored) {
            // 幂等：同一申请单的同一种审批结果只入队一次
        }
    }

    private void writeLog(Integer applyId, String action, String from, String to,
                          Integer operatorId, String operatorName, String comment) {
        ApprovalLog log = new ApprovalLog();
        log.setApplyId(applyId);
        log.setAction(action);
        log.setFromStatus(from);
        log.setToStatus(to);
        log.setOperatorId(operatorId);
        log.setOperatorName(operatorName);
        log.setComment(comment);
        logMapper.insert(log);
    }

    private String trim(String s, int maxLen) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() <= maxLen ? t : t.substring(0, maxLen);
    }
}
