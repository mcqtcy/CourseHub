package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.entity.Course;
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
