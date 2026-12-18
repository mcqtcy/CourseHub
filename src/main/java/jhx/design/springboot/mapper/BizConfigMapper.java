package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.BizConfig;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BizConfigMapper {
    List<BizConfig> findAll();
    String findValue(@Param("key") String key);
    int upsert(BizConfig config);
}
