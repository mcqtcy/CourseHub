package jhx.design.springboot.service;

import jhx.design.springboot.entity.IntegrationOutbox;
import jhx.design.springboot.mapper.IntegrationOutboxMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 投递器多实例相关：认领走 claimService、状态更新带 claim_owner fencing。 */
@ExtendWith(MockitoExtension.class)
class OutboxDispatcherTest {

    @Mock
    private IntegrationOutboxMapper outboxMapper;
    @Mock
    private OutboxClaimService claimService;

    private OutboxDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new OutboxDispatcher();
        ReflectionTestUtils.setField(dispatcher, "outboxMapper", outboxMapper);
        ReflectionTestUtils.setField(dispatcher, "claimService", claimService);
        ReflectionTestUtils.setField(dispatcher, "enabled", true);
        ReflectionTestUtils.setField(dispatcher, "batchSize", 20);
        ReflectionTestUtils.setField(dispatcher, "leaseMs", 30000L);
        ReflectionTestUtils.setField(dispatcher, "maxRetries", 5);
        ReflectionTestUtils.setField(dispatcher, "baseDelayMs", 5000L);
        ReflectionTestUtils.setField(dispatcher, "maxDelayMs", 300000L);
        ReflectionTestUtils.setField(dispatcher, "secret", "test-secret");
        ReflectionTestUtils.setField(dispatcher, "oaUrl", "http://127.0.0.1:1/oa/enroll-callback");
        ReflectionTestUtils.setField(dispatcher, "instanceId", "node-A");
        ReflectionTestUtils.invokeMethod(dispatcher, "initOwner");
    }

    @Test
    @DisplayName("关闭投递开关：不认领、直接返回 0")
    void dispatchDue_disabled_returnsZero() {
        ReflectionTestUtils.setField(dispatcher, "enabled", false);

        assertEquals(0, dispatcher.dispatchDue());
        verifyNoInteractions(claimService, outboxMapper);
    }

    @Test
    @DisplayName("没有可认领的记录：返回 0，不再查库更新")
    void dispatchDue_nothingClaimed_returnsZero() {
        when(claimService.claimDue(any(Date.class), eq(20), eq("node-A"), any(Date.class)))
                .thenReturn(Collections.emptyList());

        assertEquals(0, dispatcher.dispatchDue());
        verify(outboxMapper, never()).markRetry(any(), anyString(), anyInt(), any(), any(), any());
        verify(outboxMapper, never()).markSent(any(), anyString(), any(), any());
    }

    @Test
    @DisplayName("认领后投递失败（本地端口不可达）：用认领者身份写重试，返回处理 1 条")
    void dispatchDue_usesClaimOwnerForRetry() {
        IntegrationOutbox o = new IntegrationOutbox();
        o.setId(7);
        o.setEventId("ENROLL_APPROVED:7");
        o.setPayload("{}");
        o.setRetryCount(0);
        o.setClaimOwner("node-A");
        when(claimService.claimDue(any(Date.class), eq(20), eq("node-A"), any(Date.class)))
                .thenReturn(Collections.singletonList(o));
        when(outboxMapper.markRetry(eq(7), eq("node-A"), eq(1), any(Date.class), any(), anyString()))
                .thenReturn(1);

        assertEquals(1, dispatcher.dispatchDue());
        verify(outboxMapper).markRetry(eq(7), eq("node-A"), eq(1), any(Date.class), any(), anyString());
    }

    @Test
    @DisplayName("租约已被其他实例接管（fencing 更新 0 行）：返回 LOST，不再记日志当成功")
    void dispatchOne_lostLease_returnsLost() {
        IntegrationOutbox o = new IntegrationOutbox();
        o.setId(8);
        o.setEventId("ENROLL_APPROVED:8");
        o.setPayload("{}");
        o.setRetryCount(0);
        o.setClaimOwner("node-A");
        when(outboxMapper.markRetry(eq(8), eq("node-A"), eq(1), any(Date.class), any(), anyString()))
                .thenReturn(0);

        assertEquals("LOST", dispatcher.dispatchOne(o));
    }
}
