package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.ScoreService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.mapper.CourseMapper;
import jhx.design.springboot.mapper.ScoreMapper;
import jhx.design.springboot.service.BizConfigService;
import jhx.design.springboot.util.EnrollPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class ScoreServiceImpl implements ScoreService {
    @Autowired
    private ScoreMapper scoreMapper;
    @Autowired
    private CourseMapper courseMapper;
    @Autowired
    private BizConfigService bizConfigService;
    @Override
    public List<Score> findAll() { return scoreMapper.findAll(); }
    @Override
    public List<Course> findUnselectedCourses(Integer sid) {
        return scoreMapper.findUnselectedCourses(sid);
    }
    @Override
    public List<Course> findSelectedCourses(Integer sid) {
        return scoreMapper.findSelectedCourses(sid);
    }
    @Override
    public List<Course> findCoursesByTeacher(Integer tid) {
        return scoreMapper.findCoursesByTeacher(tid);
    }
    @Override
    public List<Integer> findStudentIdsByTeacher(Integer tid) {
        return scoreMapper.findStudentIdsByTeacher(tid);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean enroll(Integer sid, Integer cid) {
        if (sid == null || cid == null) return false;
        // 同一学生的选课事务串行化：锁学生行，防止并发提交两门时间冲突课程时都通过检查
        scoreMapper.lockStudentForUpdate(sid);
        // 同一门课的选课再串行化：先锁课程行，再读最新已选人数，防止并发抢最后一个名额超卖
        Course target = courseMapper.lockByIdForUpdate(cid);
        if (target == null) return false;                                // 课程不存在
        if (scoreMapper.findBySidAndCid(sid, cid) != null) return false; // 已选，防重复
        String capacityErr = EnrollPolicy.checkCapacity(
                target.getCapacity(), scoreMapper.lockEnrolledStudentIds(cid).size());
        if (capacityErr != null) {
            throw new IllegalArgumentException(capacityErr);
        }
        // 客户化业务规则（t_biz_config，改完即时生效）：时间窗、门数上限、冲突校验开关
        String windowErr = EnrollPolicy.checkWindow(bizConfigService.windowStart(),
                bizConfigService.windowEnd(), LocalDateTime.now());
        if (windowErr != null) {
            throw new IllegalArgumentException(windowErr);
        }
        List<Course> selected = scoreMapper.findSelectedCourses(sid);
        String maxErr = EnrollPolicy.checkMaxCourses(bizConfigService.maxCourses(), selected.size());
        if (maxErr != null) {
            throw new IllegalArgumentException(maxErr);
        }
        // 选课时间冲突检测：与该生已选课程比对星期与节次（可由配置关闭）
        if (bizConfigService.conflictCheckEnabled()) {
            for (Course sc : selected) {
                if (target.hasTimeConflict(sc)) {
                    throw new IllegalArgumentException("选课时间冲突：与已选课程《" + sc.getCname() + "》上课时间重叠");
                }
            }
        }
        Score sc = new Score();
        sc.setSid(sid);
        sc.setCid(cid);
        try {
            return scoreMapper.add(sc) > 0;
        } catch (DuplicateKeyException e) {
            // 并发重复提交同一课程时主键 (sid, cid) 兜底，按已选过处理，返回统一业务错误而非 500 异常页
            return false;
        }
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean drop(Integer sid, Integer cid) {
        if (sid == null || cid == null) return false;
        scoreMapper.lockStudentForUpdate(sid);
        Score sc = scoreMapper.findBySidAndCid(sid, cid);
        if (sc == null) return false;                    // 没选这门课
        if (sc.getScore() != null) return false;         // 已有成绩，不允许退（防止抹掉成绩）
        return scoreMapper.delete(sid, cid) > 0;
    }
    @Override
    public Map<String, Object> myReport(Integer sid) {
        Map<String, Object> report = new HashMap<>();
        List<Score> mine = new ArrayList<>();
        for (Score sc : scoreMapper.findAll()) {
            if (sc.getSid() != null && sc.getSid().equals(sid) && sc.getScore() != null) {
                mine.add(sc);
            }
        }
        // 加权 GPA：90+ =4.0, 80+=3.0, 70+=2.0, 60+=1.0, 其余 0
        double creditSum = 0, gpaSum = 0, scoreSum = 0;
        for (Score sc : mine) {
            Course c = courseMapper.findById(sc.getCid());
            double credit = (c != null && c.getCredit() != null) ? c.getCredit() : 0;
            double g = sc.getScore() >= 90 ? 4.0 : sc.getScore() >= 80 ? 3.0
                     : sc.getScore() >= 70 ? 2.0 : sc.getScore() >= 60 ? 1.0 : 0;
            creditSum += credit;
            gpaSum += g * credit;
            scoreSum += sc.getScore() * credit;
        }
        double gpa = creditSum > 0 ? gpaSum / creditSum : 0;
        double avg = creditSum > 0 ? scoreSum / creditSum : 0;
        report.put("courses", mine);
        report.put("gpa", Math.round(gpa * 100) / 100.0);
        report.put("avg", Math.round(avg * 100) / 100.0);
        report.put("creditSum", creditSum);
        report.put("courseCount", mine.size());

        // 年级排名：按每人的加权均分排序，取当前学生名次
        Map<Integer, Double> avgBySid = new HashMap<>();
        Map<Integer, Double> creditBySid = new HashMap<>();
        for (Score sc : scoreMapper.findAll()) {
            if (sc.getSid() == null || sc.getScore() == null) continue;
            Course c = courseMapper.findById(sc.getCid());
            double credit = (c != null && c.getCredit() != null) ? c.getCredit() : 0;
            creditBySid.merge(sc.getSid(), credit, Double::sum);
            avgBySid.merge(sc.getSid(), sc.getScore() * credit, Double::sum);
        }
        List<Map.Entry<Integer, Double>> ranking = new ArrayList<>();
        for (Map.Entry<Integer, Double> e : avgBySid.entrySet()) {
            double cr = creditBySid.getOrDefault(e.getKey(), 0.0);
            ranking.add(new AbstractMap.SimpleEntry<>(e.getKey(), cr > 0 ? e.getValue() / cr : 0));
        }
        ranking.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        int rank = 0;
        for (Map.Entry<Integer, Double> e : ranking) {
            rank++;
            if (e.getKey().equals(sid)) break;
        }
        report.put("rank", rank);
        report.put("totalStudents", ranking.size());
        return report;
    }
    @Override
    public PageInfo<Score> findPage(int pageNum, int pageSize, String sName, String cname) {
        PageHelper.startPage(pageNum, pageSize);
        List<Score> list = scoreMapper.findPageList(sName, cname);
        return new PageInfo<>(list);
    }
    @Override
    public Score findBySidAndCid(Integer sid, Integer cid) {
        return scoreMapper.findBySidAndCid(sid, cid);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(Score sc) { return scoreMapper.add(sc) > 0; }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAdd(List<Score> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        return scoreMapper.batchAdd(list);
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(Score sc) { return scoreMapper.update(sc) > 0; }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer sid, Integer cid) {
        return scoreMapper.delete(sid, cid) > 0;
    }
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean batchDelete(List<Integer> sids, List<Integer> cids) {
        if (sids == null || cids == null || sids.size() != cids.size() || sids.isEmpty()) {
            return false;
        }
        int rows = scoreMapper.batchDelete(sids, cids);
        if (rows < sids.size()) {
            throw new RuntimeException("批量删除异常：预期删除 " + sids.size() + " 条，实际删除 " + rows + " 条");
        }
        return rows > 0;
    }
    @Override
    public List<Map<String, Object>> countEnrollmentByCourse() {
        return scoreMapper.countEnrollmentByCourse();
    }

    @Override
    public List<Map<String, Object>> countScoreDistribution() {
        return scoreMapper.countScoreDistribution();
    }
}
