package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.EnrollWait;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface EnrollWaitMapper {

    int insert(@Param("sid") Integer sid, @Param("cid") Integer cid);

    /** 某学生在某课程上的候补记录（仅 WAITING）。 */
    EnrollWait findWaiting(@Param("sid") Integer sid, @Param("cid") Integer cid);

    /** 锁定并返回该课程排在最前面的候补记录；调用前已持有课程行锁。 */
    EnrollWait lockNextWaiting(@Param("cid") Integer cid);

    /** 学生在排的候补（带课程名、教师、当前排位）。 */
    List<EnrollWait> findActiveBySid(@Param("sid") Integer sid);

    int cancel(@Param("sid") Integer sid, @Param("cid") Integer cid);

    int markStatus(@Param("id") Integer id, @Param("status") String status);

    int countWaiting(@Param("cid") Integer cid);
}
