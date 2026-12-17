package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Teacher;
import java.util.List;


public interface TeacherService {
    List<Teacher> findAll();
    PageInfo<Teacher> findPage(int pageNum, int pageSize, String tName, String tDept);
    Teacher findById(Integer tid);
    /** 按教工号查询 */
    Teacher findByTNo(String tNo);
    /** 查还没有开通账号的教师 */
    List<Teacher> findWithoutAccount();
    boolean add(Teacher teacher);
    int batchAdd(List<Teacher> list);
    boolean update(Teacher teacher);
    boolean delete(Integer tid);
}
