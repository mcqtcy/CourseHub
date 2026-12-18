package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.IntegrationOutbox;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface IntegrationOutboxMapper {
    int insert(IntegrationOutbox outbox);
    IntegrationOutbox findByEventId(@Param("eventId") String eventId);
    List<IntegrationOutbox> findDue(@Param("now") Date now, @Param("limit") int limit);
    List<IntegrationOutbox> findAll();
    List<Map<String, Object>> summary();

    int markSent(@Param("id") Integer id, @Param("httpStatus") Integer httpStatus,
                 @Param("receiptId") String receiptId);
    int markRetry(@Param("id") Integer id, @Param("retryCount") int retryCount,
                  @Param("nextRetryTime") Date nextRetryTime, @Param("httpStatus") Integer httpStatus,
                  @Param("error") String error);
    int markDead(@Param("id") Integer id, @Param("retryCount") int retryCount,
                 @Param("httpStatus") Integer httpStatus, @Param("error") String error);
    int resetForRetry(@Param("id") Integer id);
}
