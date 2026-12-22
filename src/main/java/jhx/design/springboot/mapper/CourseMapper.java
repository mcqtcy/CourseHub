package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.Course;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CourseMapper {
    List<Course> findAll();

    List<Course> findPageList(@Param("cname") String cname, @Param("tname") String tname);
    Course findById(Integer cid);
    /** 锁定课程行：同一门课的选课事务串行执行，用于容量校验防超卖。 */
    Course lockByIdForUpdate(Integer cid);
    int add(Course course);
    int batchAdd(List<Course> list);
    int update(Course course);
    int delete(Integer cid);
}
