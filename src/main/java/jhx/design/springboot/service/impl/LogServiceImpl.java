package jhx.design.springboot.service.impl;

import jhx.design.springboot.service.LogService;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.AccessLog;
import jhx.design.springboot.entity.Log;
import jhx.design.springboot.mapper.AccessLogMapper;
import jhx.design.springboot.mapper.LogMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.text.SimpleDateFormat;

@Service
public class LogServiceImpl implements LogService {

    @Autowired
    private LogMapper logMapper;

    @Autowired
    private AccessLogMapper accessLogMapper;
    @Override
    public PageInfo<Log> findLogPage(int pageNum, int pageSize, String keyword) {
        PageHelper.startPage(pageNum, pageSize);
        List<Log> list = logMapper.findByCondition(keyword);
        return new PageInfo<>(list);
    }
    @Override
    public PageInfo<AccessLog> findAccessPage(int pageNum, int pageSize, String keyword) {
        PageHelper.startPage(pageNum, pageSize);
        List<AccessLog> list = accessLogMapper.findByCondition(keyword);
        return new PageInfo<>(list);
    }
    @Override
    public List<Log> findAllLogs() {
        return logMapper.findAll();
    }

    @Override
    public List<AccessLog> findAllAccessLogs() {
        return accessLogMapper.findAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAddLogs(List<Log> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        return logMapper.batchInsert(list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int batchAddAccessLogs(List<AccessLog> list) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        return accessLogMapper.batchInsert(list);
    }

}
