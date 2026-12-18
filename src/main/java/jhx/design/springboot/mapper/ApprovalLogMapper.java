package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.ApprovalLog;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ApprovalLogMapper {
    int insert(ApprovalLog log);
    List<ApprovalLog> findByApplyId(@Param("applyId") Integer applyId);
}
