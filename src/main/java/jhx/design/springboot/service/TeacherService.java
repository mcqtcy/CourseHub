package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Teacher;
import java.util.List;


public interface TeacherService {
    PageInfo<Teacher> findPage(int pageNum, int pageSize, String tName, String tDept);
    List<Teacher> findAll();
    Teacher findById(Integer tid);
    boolean add(Teacher teacher);
    int batchAdd(List<Teacher> list);
    boolean update(Teacher teacher);
    boolean delete(Integer tid);
}
