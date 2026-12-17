package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Student;
import java.util.List;


public interface StudentService {
    List<Student> findAll();
    PageInfo<Student> findPage(int pageNum, int pageSize, String sName, String sMajor);
    Student findById(Integer sid);
    /** 按学号查询 */
    Student findBySNo(String sNo);
    /** 查还没有开通账号的学生 */
    List<Student> findWithoutAccount();
    boolean add(Student student);
    int batchAdd(List<Student> list);
    boolean update(Student student);
    boolean delete(Integer sid);
}
