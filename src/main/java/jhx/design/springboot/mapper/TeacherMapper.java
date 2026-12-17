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
    /** 按教工号查教师（登录账号匹配 / 账号查重） */
    Teacher findByTNo(@Param("tNo") String tNo);
    /** 查还没有开通账号的教师 */
    List<Teacher> findWithoutAccount();
    int add(Teacher teacher);
    int batchAdd(@Param("list") List<Teacher> list);
    int update(Teacher teacher);
    /** 仅更新教工号（新增后回填自动教工号时使用） */
    int updateTno(@Param("tid") Integer tid, @Param("tNo") String tNo);
    int delete(Integer tid);
}