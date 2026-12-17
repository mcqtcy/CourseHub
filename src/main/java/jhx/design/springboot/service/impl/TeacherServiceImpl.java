package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.TeacherService;
import jhx.design.springboot.service.UserService;
import jhx.design.springboot.entity.Teacher;
import jhx.design.springboot.mapper.TeacherMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import java.util.List;

@Service
public class TeacherServiceImpl implements TeacherService {

    /** 教工号前缀：T2024 + 3 位序号，例如 T2024001 */
    private static final String TNO_PREFIX = "T2024";

    @Autowired
    private TeacherMapper teacherMapper;

    @Autowired
    private UserService userService;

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
    public Teacher findByTNo(String tNo) {
        if (tNo == null || tNo.trim().isEmpty()) return null;
        return teacherMapper.findByTNo(tNo.trim());
    }
    @Override
    public List<Teacher> findWithoutAccount() { return teacherMapper.findWithoutAccount(); }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(Teacher teacher) {
        return addOne(teacher) > 0;
    }

    /**
     * 插入一个教师并开通登录账号：
     * 教工号留空时自动生成（T2024 + 3 位序号），教工号即登录账号，初始密码 123456。
     * 返回 0 表示教工号重复或插入失败。
     */
    private int addOne(Teacher teacher) {
        if (teacher == null) return 0;
        teacher.setTname(trim(teacher.getTname()));
        teacher.setTdept(trim(teacher.getTdept()));
        teacher.setTNo(trim(teacher.getTNo()));
        if (!teacher.getTNo().isEmpty() && teacherMapper.findByTNo(teacher.getTNo()) != null) {
            return 0;
        }
        int rows = teacherMapper.add(teacher);
        if (rows <= 0) return 0;
        // 没填教工号时按序号自动生成，保证每个教师都有唯一登录账号
        if (teacher.getTNo().isEmpty()) {
            String no = generateTno(teacher.getTid());
            teacher.setTNo(no);
            teacherMapper.updateTno(teacher.getTid(), no);
        }
        // 自动开通登录账号：账号=教工号，初始密码 123456
        userService.createAccountForTeacher(teacher);
        return rows;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAdd(List<Teacher> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Teacher t : list) {
            if (addOne(t) > 0) {
                count++;
            }
        }
        return count;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(Teacher teacher) {
        if (teacher == null || teacher.getTid() == null) return false;
        teacher.setTname(trim(teacher.getTname()));
        teacher.setTdept(trim(teacher.getTdept()));
        teacher.setTNo(trim(teacher.getTNo()));
        if (teacher.getTNo().isEmpty()) {
            // 教工号不能为空：留空则沿用原教工号
            Teacher old = teacherMapper.findById(teacher.getTid());
            teacher.setTNo(old == null ? "" : old.getTNo());
        }
        if (teacherMapper.update(teacher) > 0) {
            // 教工号/姓名变更后同步登录账号
            userService.syncAccountForTeacher(teacher);
            return true;
        }
        return false;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer tid) {
        // 教师删除后，其登录账号一并删除，避免留下无主账号
        userService.removeAccountForTeacher(tid);
        return teacherMapper.delete(tid) > 0;
    }

    private String generateTno(Integer tid) {
        int n = tid == null ? 0 : tid;
        return TNO_PREFIX + String.format("%03d", n);
    }

    private String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
