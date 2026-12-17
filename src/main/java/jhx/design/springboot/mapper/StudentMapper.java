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
    /** 按学号查学生（登录账号匹配 / 账号查重） */
    Student findBySNo(@Param("sNo") String sNo);
    /** 查还没有开通账号的学生 */
    List<Student> findWithoutAccount();
    int add(Student student);
    int batchAdd(@Param("list") List<Student> list);
    int update(Student student);
    /** 仅更新学号（新增后回填自动学号时使用） */
    int updateSno(@Param("sid") Integer sid, @Param("sNo") String sNo);
    int delete(Integer sid);
}