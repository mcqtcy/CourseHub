package jhx.design.springboot.service;

import jhx.design.springboot.entity.IntegrationOutbox;
import jhx.design.springboot.mapper.IntegrationOutboxMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** outbox 多实例领取：SKIP LOCKED 选行 + 写认领者/租约（同一事务由 @Transactional 保证）。 */
@ExtendWith(MockitoExtension.class)
class OutboxClaimServiceTest {

    @Mock
    private IntegrationOutboxMapper outboxMapper;

    @InjectMocks
    private OutboxClaimService claimService;

    private static IntegrationOutbox row(int id) {
        IntegrationOutbox o = new IntegrationOutbox();
        o.setId(id);
        o.setEventId("ENROLL_APPROVED:" + id);
        return o;
    }

    @Test
    @DisplayName("领到 2 条：按 id 写 claim_owner 与 lease_until，返回的每行都带认领者")
    void claimDue_writesOwnerAndLease() {
        Date now = new Date(1000000L);
        Date lease = new Date(1030000L);
        when(outboxMapper.lockDue(now, 20)).thenReturn(Arrays.asList(row(11), row(12)));

        List<IntegrationOutbox> got = claimService.claimDue(now, 20, "node-A", lease);

        assertEquals(2, got.size());
        assertEquals("node-A", got.get(0).getClaimOwner());
        assertEquals("node-A", got.get(1).getClaimOwner());
        verify(outboxMapper).claim(Arrays.asList(11, 12), "node-A", lease);
    }

    @Test
    @DisplayName("没有到期记录：不执行认领更新，返回空列表")
    void claimDue_empty_doesNotClaim() {
        Date now = new Date();
        when(outboxMapper.lockDue(eq(now), anyInt())).thenReturn(Collections.emptyList());

        List<IntegrationOutbox> got = claimService.claimDue(now, 5, "node-A", new Date());

        assertTrue(got.isEmpty());
        verify(outboxMapper, never()).claim(any(), any(), any());
    }

    @Test
    @DisplayName("mapper 返回 null（异常数据）：返回空列表，不抛 NPE")
    void claimDue_null_returnsEmpty() {
        Date now = new Date();
        when(outboxMapper.lockDue(eq(now), anyInt())).thenReturn(null);

        List<IntegrationOutbox> got = claimService.claimDue(now, 5, "node-A", new Date());

        assertTrue(got.isEmpty());
    }
}
