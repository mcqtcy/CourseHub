package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Student;
import java.util.List;


public interface StudentService {
    List<Student> findAll();
    PageInfo<Student> findPage(int pageNum, int pageSize, String sName, String sMajor);
    Student findById(Integer sid);
    boolean add(Student student);
    int batchAdd(List<Student> list);
    boolean update(Student student);
    boolean delete(Integer sid);
}
