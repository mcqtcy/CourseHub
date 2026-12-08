package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.AccessLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface AccessLogMapper {
    int insert(AccessLog accessLog);
    List<AccessLog> findAll();

    List<AccessLog> findByCondition(@Param("keyword") String keyword);

    int batchInsert(@Param("list") List<AccessLog> list);
}
