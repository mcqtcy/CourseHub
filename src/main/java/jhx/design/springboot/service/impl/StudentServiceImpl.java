package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.StudentService;
import jhx.design.springboot.service.UserService;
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

    /** 学号前缀：2024 + 4 位序号，例如 20240001 */
    private static final String SNO_PREFIX = "2024";

    @Autowired
    private StudentMapper studentMapper;

    @Autowired
    private UserService userService;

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
    public Student findBySNo(String sNo) {
        if (sNo == null || sNo.trim().isEmpty()) return null;
        return studentMapper.findBySNo(sNo.trim());
    }
    @Override
    public List<Student> findWithoutAccount() { return studentMapper.findWithoutAccount(); }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(Student student) {
        return addOne(student) > 0;
    }

    /**
     * 插入一个学生并开通登录账号：
     * 学号留空时自动生成（2024 + 4 位序号），学号即登录账号，初始密码 123456。
     * 返回 0 表示学号重复或插入失败。
     */
    private int addOne(Student student) {
        if (student == null) return 0;
        student.setsName(trim(student.getsName()));
        student.setsMajor(trim(student.getsMajor()));
        student.setsNo(trim(student.getsNo()));
        if (!student.getsNo().isEmpty() && studentMapper.findBySNo(student.getsNo()) != null) {
            return 0;
        }
        int rows = studentMapper.add(student);
        if (rows <= 0) return 0;
        // 没填学号时按序号自动生成，保证每个学生都有唯一登录账号
        if (student.getsNo().isEmpty()) {
            String no = generateSno(student.getSid());
            student.setsNo(no);
            studentMapper.updateSno(student.getSid(), no);
        }
        // 自动开通登录账号：账号=学号，初始密码 123456
        userService.createAccountForStudent(student);
        return rows;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAdd(List<Student> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Student s : list) {
            if (addOne(s) > 0) {
                count++;
            }
        }
        return count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(Student student) {
        if (student == null || student.getSid() == null) return false;
        student.setsName(trim(student.getsName()));
        student.setsMajor(trim(student.getsMajor()));
        student.setsNo(trim(student.getsNo()));
        if (student.getsNo().isEmpty()) {
            // 学号不能为空：留空则沿用原学号，避免唯一索引冲突、账号失去登录名
            Student old = studentMapper.findById(student.getSid());
            student.setsNo(old == null ? "" : old.getsNo());
        }
        if (studentMapper.update(student) > 0) {
            // 学号/姓名变更后同步登录账号
            userService.syncAccountForStudent(student);
            return true;
        }
        return false;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer sid) {
        // 学生删除后，其登录账号一并删除，避免留下无主账号
        userService.removeAccountForStudent(sid);
        return studentMapper.delete(sid) > 0;
    }

    private String generateSno(Integer sid) {
        int n = sid == null ? 0 : sid;
        return SNO_PREFIX + String.format("%04d", n);
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
