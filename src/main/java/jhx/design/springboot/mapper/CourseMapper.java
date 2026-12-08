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
    int add(Course course);
    int batchAdd(List<Course> list);
    int update(Course course);
    int delete(Integer cid);
}
