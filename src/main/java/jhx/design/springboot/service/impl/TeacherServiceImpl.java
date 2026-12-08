package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.TeacherService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.mapper.TeacherMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class TeacherServiceImpl implements TeacherService {
    @Autowired
    private TeacherMapper teacherMapper;
    @Override
    public PageInfo<Teacher> findPage(int pageNum, int pageSize, String tName, String tDept) {
        PageHelper.startPage(pageNum, pageSize);
        List<Teacher> list = teacherMapper.findPageList(tName, tDept);
        return new PageInfo<>(list);
    }
    @Override
    public List<Teacher> findAll() { return teacherMapper.findAll(); }
    @Override
    public Teacher findById(Integer tid) { return teacherMapper.findById(tid); }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(Teacher teacher) { return teacherMapper.add(teacher) > 0; }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAdd(List<Teacher> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        return teacherMapper.batchAdd(list);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(Teacher teacher) { return teacherMapper.update(teacher) > 0; }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer tid) { return teacherMapper.delete(tid) > 0; }
}
