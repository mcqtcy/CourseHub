package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.Student;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface StudentMapper {
    List<Student> findAll();
    List<Student> findPageList(@Param("sName") String sName, @Param("sMajor") String sMajor);
    Student findById(Integer sid);
    int add(Student student);
    int batchAdd(@Param("list") List<Student> list);
    int update(Student student);
    int delete(Integer sid);
}