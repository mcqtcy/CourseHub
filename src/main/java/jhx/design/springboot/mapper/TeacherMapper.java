package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.Teacher;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
@Mapper
public interface TeacherMapper {
    List<Teacher> findAll();
    List<Teacher> findPageList(@Param("tName") String tName, @Param("tDept") String tDept);
    Teacher findById(Integer tid);
    int add(Teacher teacher);
    int batchAdd(List<Teacher> list);
    int update(Teacher teacher);
    int delete(Integer tid);
}