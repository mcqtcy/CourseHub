package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Course;
import java.util.List;


public interface CourseService {
    List<Course> findAll();
    PageInfo<Course> findPage(int pageNum, int pageSize, String cname, String tname);

    PageInfo<Course> findPageByTeacher(Integer tid, int pageNum, int pageSize, String cname, String tname);
    Course findById(Integer cid);
    boolean add(Course course);
    int batchAdd(List<Course> list);
    boolean update(Course course);
    boolean delete(Integer cid);
}
