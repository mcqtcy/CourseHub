package jhx.design.springboot.util;

/**
 * 选课申请单状态机（纯逻辑）。
 * DRAFT（草稿）→ PENDING（待审）→ APPROVED（通过）/ REJECTED（驳回）
 * DRAFT / PENDING → WITHDRAWN（学生撤回）
 * 终态 APPROVED / REJECTED / WITHDRAWN 不可再流转。
 */
public final class EnrollApplyStateMachine {

    public static final String DRAFT = "DRAFT";
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String WITHDRAWN = "WITHDRAWN";

    public static final String ACTION_DRAFT = "DRAFT";
    public static final String ACTION_SUBMIT = "SUBMIT";
    public static final String ACTION_APPROVE = "APPROVE";
    public static final String ACTION_REJECT = "REJECT";
    public static final String ACTION_WITHDRAW = "WITHDRAW";

    private EnrollApplyStateMachine() {
    }

    /** 合法状态流转表。 */
    public static boolean canTransit(String from, String to) {
        if (from == null || to == null) return false;
        if (DRAFT.equals(from)) {
            return PENDING.equals(to) || WITHDRAWN.equals(to);
        }
        if (PENDING.equals(from)) {
            return APPROVED.equals(to) || REJECTED.equals(to) || WITHDRAWN.equals(to);
        }
        return false;
    }

    /** 非法流转直接抛 IllegalStateException，消息可直接回给前端。 */
    public static void requireTransit(String from, String to) {
        if (!canTransit(from, to)) {
            throw new IllegalStateException("非法状态流转：" + from + " → " + to);
        }
    }

    /** 流转对应的动作名（写入 t_approval_log.action）。 */
    public static String actionOf(String from, String to) {
        requireTransit(from, to);
        if (DRAFT.equals(from) && PENDING.equals(to)) return ACTION_SUBMIT;
        if (WITHDRAWN.equals(to)) return ACTION_WITHDRAW;
        if (APPROVED.equals(to)) return ACTION_APPROVE;
        if (REJECTED.equals(to)) return ACTION_REJECT;
        throw new IllegalStateException("未知流转：" + from + " → " + to);
    }

    /** 审批权限：管理员不限；教师只能审批自己所教课程的申请。 */
    public static boolean canReview(boolean admin, Integer teacherRefId, Integer courseTid) {
        if (admin) return true;
        if (teacherRefId == null || courseTid == null) return false;
        return teacherRefId.equals(courseTid);
    }

    public static boolean isActive(String status) {
        return DRAFT.equals(status) || PENDING.equals(status);
    }

    public static boolean isFinal(String status) {
        return APPROVED.equals(status) || REJECTED.equals(status) || WITHDRAWN.equals(status);
    }
}
