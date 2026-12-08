package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.entity.Course;
import java.util.List;
import java.util.Map;


public interface ScoreService {
    List<Score> findAll();
    List<Course> findUnselectedCourses(Integer sid);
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
