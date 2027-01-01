package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.EnrollWait;
import java.util.List;
import java.util.Map;


public interface ScoreService {
    List<Score> findAll();
    List<Course> findUnselectedCourses(Integer sid);
    List<Course> findSelectedCourses(Integer sid);
    List<Course> findCoursesByTeacher(Integer tid);
    List<Integer> findStudentIdsByTeacher(Integer tid);
    // 学生自助选课/退课：sid 由服务端从会话取得，重复选课/无成绩校验
    boolean enroll(Integer sid, Integer cid);
    boolean drop(Integer sid, Integer cid);
    // 选课（容量满且候补开启时进候补队列）：返回 "OK" / "WAITLISTED" / "FAIL"；规则不满足抛 IllegalArgumentException
    String enrollOrWaitlist(Integer sid, Integer cid);
    // 候补队列：我的候补（带排位）、取消候补、某课程当前候补人数
    List<EnrollWait> findMyWaitlist(Integer sid);
    boolean cancelWaitlist(Integer sid, Integer cid);
    int countWaiting(Integer cid);
    // 个人成绩单：成绩明细 + 加权均分 + GPA + 年级排名
    Map<String, Object> myReport(Integer sid);
    PageInfo<Score> findPage(int pageNum, int pageSize, String sName, String cname);
    Score findBySidAndCid(Integer sid, Integer cid);
    boolean add(Score sc);
    int batchAdd(List<Score> list);
    boolean update(Score sc);
    boolean delete(Integer sid, Integer cid);
    boolean batchDelete(List<Integer> sids, List<Integer> cids);


    List<Map<String, Object>> countEnrollmentByCourse();


    List<Map<String, Object>> countScoreDistribution();
}
