package jhx.design.springboot.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EnrollApplyStateMachineTest {

    @Test
    @DisplayName("合法流转：草稿提交、待审通过/驳回、草稿或待审撤回")
    void legalTransitions() {
        assertTrue(EnrollApplyStateMachine.canTransit("DRAFT", "PENDING"));
        assertTrue(EnrollApplyStateMachine.canTransit("DRAFT", "WITHDRAWN"));
        assertTrue(EnrollApplyStateMachine.canTransit("PENDING", "APPROVED"));
        assertTrue(EnrollApplyStateMachine.canTransit("PENDING", "REJECTED"));
        assertTrue(EnrollApplyStateMachine.canTransit("PENDING", "WITHDRAWN"));
    }

    @Test
    @DisplayName("终态不可再流转，也不能跳过待审直接通过")
    void illegalTransitions() {
        for (String from : new String[]{"APPROVED", "REJECTED", "WITHDRAWN"}) {
            assertFalse(EnrollApplyStateMachine.canTransit(from, "PENDING"), from);
            assertFalse(EnrollApplyStateMachine.canTransit(from, "APPROVED"), from);
            assertFalse(EnrollApplyStateMachine.canTransit(from, "WITHDRAWN"), from);
            assertTrue(EnrollApplyStateMachine.isFinal(from), from);
        }
        assertFalse(EnrollApplyStateMachine.canTransit("DRAFT", "APPROVED"));
        assertFalse(EnrollApplyStateMachine.canTransit("PENDING", "PENDING"));
        assertFalse(EnrollApplyStateMachine.canTransit(null, "PENDING"));
        assertFalse(EnrollApplyStateMachine.canTransit("PENDING", null));
        assertTrue(EnrollApplyStateMachine.isActive("DRAFT"));
        assertTrue(EnrollApplyStateMachine.isActive("PENDING"));
    }

    @Test
    @DisplayName("非法流转 requireTransit 抛出带中文说明的异常")
    void requireTransitThrows() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> EnrollApplyStateMachine.requireTransit("APPROVED", "PENDING"));
        assertTrue(e.getMessage().contains("非法状态流转"));
        assertDoesNotThrow(() -> EnrollApplyStateMachine.requireTransit("PENDING", "APPROVED"));
    }

    @Test
    @DisplayName("动作名映射：SUBMIT / APPROVE / REJECT / WITHDRAW")
    void actionNames() {
        assertEquals("SUBMIT", EnrollApplyStateMachine.actionOf("DRAFT", "PENDING"));
        assertEquals("APPROVE", EnrollApplyStateMachine.actionOf("PENDING", "APPROVED"));
        assertEquals("REJECT", EnrollApplyStateMachine.actionOf("PENDING", "REJECTED"));
        assertEquals("WITHDRAW", EnrollApplyStateMachine.actionOf("PENDING", "WITHDRAWN"));
        assertEquals("WITHDRAW", EnrollApplyStateMachine.actionOf("DRAFT", "WITHDRAWN"));
        assertThrows(IllegalStateException.class, () -> EnrollApplyStateMachine.actionOf("APPROVED", "REJECTED"));
    }

    @Test
    @DisplayName("审批权限：管理员不限；教师只能审批自己所教课程；缺 refId 拒绝")
    void reviewPermission() {
        assertTrue(EnrollApplyStateMachine.canReview(true, null, 12));
        assertTrue(EnrollApplyStateMachine.canReview(false, 12, 12));
        assertFalse(EnrollApplyStateMachine.canReview(false, 1, 12));
        assertFalse(EnrollApplyStateMachine.canReview(false, null, 12));
        assertFalse(EnrollApplyStateMachine.canReview(false, 12, null));
    }
}
