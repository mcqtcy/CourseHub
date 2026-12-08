package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.ScoreService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.Score;
import jhx.design.springboot.mapper.ScoreMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class ScoreServiceImpl implements ScoreService {
    @Autowired
    private ScoreMapper scoreMapper;
    @Override
    public List<Score> findAll() { return scoreMapper.findAll(); }
    @Override
    public List<Course> findUnselectedCourses(Integer sid) {
        return scoreMapper.findUnselectedCourses(sid);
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
