package jhx.design.springboot.service;

import jhx.design.springboot.entity.IntegrationOutbox;
import jhx.design.springboot.mapper.IntegrationOutboxMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * outbox 多实例安全领取：一个短事务里「FOR UPDATE SKIP LOCKED 选到期行 + 写认领者与租约」。
 * 事务提交后行锁立即释放，HTTP 投递在事务外进行；实例宕机时租约到期，其他实例可重新认领。
 */
@Service
public class OutboxClaimService {

    private final IntegrationOutboxMapper outboxMapper;

    public OutboxClaimService(IntegrationOutboxMapper outboxMapper) {
        this.outboxMapper = outboxMapper;
    }

    /**
     * 领取一批到期的 PENDING 记录，并把它们标记为 owner 持有、租约到 leaseUntil。
     * 没有可领取的记录时返回空列表。
     */
    @Transactional
    public List<IntegrationOutbox> claimDue(Date now, int limit, String owner, Date leaseUntil) {
        List<IntegrationOutbox> due = outboxMapper.lockDue(now, limit);
        if (due == null || due.isEmpty()) {
            return Collections.emptyList();
        }
        List<Integer> ids = new ArrayList<>(due.size());
        for (IntegrationOutbox o : due) {
            ids.add(o.getId());
        }
        outboxMapper.claim(ids, owner, leaseUntil);
        for (IntegrationOutbox o : due) {
            o.setClaimOwner(owner);
        }
        return due;
    }
}
