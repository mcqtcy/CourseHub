package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.CourseService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.mapper.CourseMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CourseServiceImpl implements CourseService {
    @Autowired
    private CourseMapper courseMapper;
    @Override
    public List<Course> findAll() { return courseMapper.findAll(); }
    @Override
    public PageInfo<Course> findPage(int pageNum, int pageSize, String cname, String tname) {
        PageHelper.startPage(pageNum, pageSize);
        List<Course> list = courseMapper.findPageList(cname, tname);
        return new PageInfo<>(list);
    }
    @Override
    public PageInfo<Course> findPageByTeacher(Integer tid, int pageNum, int pageSize, String cname, String tname) {
        PageHelper.startPage(pageNum, pageSize);
        List<Course> list = courseMapper.findPageByTeacher(tid, cname, tname);
        return new PageInfo<>(list);
    }
    @Override
    public Course findById(Integer cid) { return courseMapper.findById(cid); }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(Course course) {
        normalizeCapacity(course);
        return courseMapper.add(course) > 0;
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAdd(List<Course> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        for (Course c : list) normalizeCapacity(c);
        return courseMapper.batchAdd(list);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(Course course) {
        normalizeCapacity(course);
        return courseMapper.update(course) > 0;
    }

    private void normalizeCapacity(Course course) {
        if (course != null && course.getCapacity() != null && course.getCapacity() < 1) {
            course.setCapacity(1);
        }
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer cid) { return courseMapper.delete(cid) > 0; }
}
