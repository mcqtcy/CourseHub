package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.Log;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface LogMapper {
    int insert(Log log);
    List<Log> findAll();

    List<Log> findByCondition(@Param("keyword") String keyword);

    int batchInsert(@Param("list") List<Log> list);
}
