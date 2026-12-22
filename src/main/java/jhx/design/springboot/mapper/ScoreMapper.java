package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Score;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
@Mapper
public interface ScoreMapper {
    List<Score> findAll();
    List<Score> findPageList(@Param("sName") String sName, @Param("cname") String cname);
    Integer lockStudentForUpdate(@Param("sid") Integer sid);
    List<Course> findUnselectedCourses(@Param("sid") Integer sid);
    List<Course> findSelectedCourses(@Param("sid") Integer sid);
    List<Course> findCoursesByTeacher(@Param("tid") Integer tid);
    List<Integer> findStudentIdsByTeacher(@Param("tid") Integer tid);
    Score findBySidAndCid(Integer sid, Integer cid);
    /** 锁定并返回某课程已选学生 sid，用于容量校验前读取最新已选人数。 */
    List<Integer> lockEnrolledStudentIds(Integer cid);
    int add(Score sc);
    int batchAdd(List<Score> list);
    int update(Score sc);
    int delete(Integer sid, Integer cid);

    int batchDelete(@Param("sids") List<Integer> sids,
                    @Param("cids") List<Integer> cids);

    List<Map<String, Object>> countEnrollmentByCourse();

    List<Map<String, Object>> countScoreDistribution();
}
