package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.EnrollApply;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface EnrollApplyMapper {
    int insert(EnrollApply apply);
    EnrollApply findById(@Param("id") Integer id);
    List<EnrollApply> findActiveBySidAndCid(@Param("sid") Integer sid, @Param("cid") Integer cid);
    List<EnrollApply> findBySid(@Param("sid") Integer sid);
    /** 教师看自己所教课程的申请（teacherTid 为空表示管理员看全部）；可按状态过滤。 */
    List<EnrollApply> findForReview(@Param("status") String status, @Param("teacherTid") Integer teacherTid);

    /** CAS 状态流转：仅当当前状态等于 from 时才更新，返回受影响行数（防并发重复审批）。 */
    int transition(@Param("id") Integer id, @Param("from") String from, @Param("to") String to,
                   @Param("reviewerId") Integer reviewerId, @Param("reviewerName") String reviewerName,
                   @Param("comment") String comment, @Param("finish") boolean finish);

    int submitDraft(@Param("id") Integer id, @Param("from") String from, @Param("to") String to);
}
