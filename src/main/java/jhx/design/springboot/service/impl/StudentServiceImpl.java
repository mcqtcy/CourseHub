package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.StudentService;
import jhx.design.springboot.entity.Student;
import jhx.design.springboot.mapper.StudentMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import java.util.List;

@Service
public class StudentServiceImpl implements StudentService {

    @Autowired
    private StudentMapper studentMapper;
    @Override
    public List<Student> findAll() { return studentMapper.findAll(); }
    @Override
    public PageInfo<Student> findPage(int pageNum, int pageSize, String sName, String sMajor) {
        PageHelper.startPage(pageNum, pageSize);
        List<Student> list = studentMapper.findPageList(sName, sMajor);
        return new PageInfo<>(list);
    }
    @Override
    public Student findById(Integer sid) { return studentMapper.findById(sid); }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(Student student) { return studentMapper.add(student) > 0; }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAdd(List<Student> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        return studentMapper.batchAdd(list);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(Student student) { return studentMapper.update(student) > 0; }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer sid) { return studentMapper.delete(sid) > 0; }
}
