package jhx.design.springboot.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;

/**
 * 登录失败计数持久化：多实例/重启后仍然能读到同一份失败次数与锁定截止时间。
 * 表 t_login_attempt 以 username 为主键，见 AccountDataMigration 与 sql/course_sys.sql。
 */
@Mapper
public interface LoginAttemptMapper {

    Map<String, Object> findAttempt(@Param("username") String username);

    /** 原子累加失败次数；达到阈值时写入锁定截止时间，锁定过期后下一次失败从 1 重新计 */
    int recordFailure(@Param("username") String username,
                      @Param("maxFails") int maxFails,
                      @Param("lockSeconds") long lockSeconds);

    int clearFailures(@Param("username") String username);
}