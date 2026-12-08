package jhx.design.springboot.service;

import com.github.pagehelper.PageInfo;
import jhx.design.springboot.entity.Log;
import jhx.design.springboot.entity.AccessLog;
import java.util.List;


public interface LogService {
    PageInfo<Log> findLogPage(int pageNum, int pageSize, String keyword);
    PageInfo<AccessLog> findAccessPage(int pageNum, int pageSize, String keyword);
    List<Log> findAllLogs();
    List<AccessLog> findAllAccessLogs();
    int batchAddLogs(List<Log> list);
    int batchAddAccessLogs(List<AccessLog> list);
}
