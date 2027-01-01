package jhx.design.springboot.service;

import jhx.design.springboot.entity.BizConfig;
import jhx.design.springboot.mapper.BizConfigMapper;
import jhx.design.springboot.util.EnrollPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 选课业务规则（客户化配置）读写。每次调用都直接查 t_biz_config，不做本地缓存，
 * 管理员保存后下一次请求立即生效，无需重启应用或改代码。
 */
@Service
public class BizConfigService {

    @Autowired
    private BizConfigMapper bizConfigMapper;

    /** 默认值 + 数据库覆盖值（空串也视为有效覆盖，例如清空时间窗）。 */
    public Map<String, String> all() {
        Map<String, String> map = EnrollPolicy.defaults();
        for (BizConfig c : bizConfigMapper.findAll()) {
            if (c.getConfKey() != null && map.containsKey(c.getConfKey())) {
                map.put(c.getConfKey(), c.getConfValue() == null ? "" : c.getConfValue());
            }
        }
        return map;
    }

    public String get(String key) {
        return all().getOrDefault(key, "");
    }

    public boolean conflictCheckEnabled() {
        return EnrollPolicy.toBool(get(EnrollPolicy.K_CONFLICT), true);
    }

    public boolean approvalRequired() {
        return EnrollPolicy.toBool(get(EnrollPolicy.K_APPROVAL), false);
    }

    /** 容量满时是否允许进候补队列（默认开启）。 */
    public boolean waitlistEnabled() {
        return EnrollPolicy.toBool(get(EnrollPolicy.K_WAITLIST), true);
    }

    public int maxCourses() {
        return EnrollPolicy.toInt(get(EnrollPolicy.K_MAX_COURSES), 0);
    }

    public String windowStart() {
        return get(EnrollPolicy.K_WINDOW_START);
    }

    public String windowEnd() {
        return get(EnrollPolicy.K_WINDOW_END);
    }

    /** 保存配置：先按规则校验整体合法性，再逐项 upsert。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, String> save(Map<String, String> values) {
        Map<String, String> current = all();
        Map<String, String> merged = new LinkedHashMap<>(current);
        if (values != null) {
            for (Map.Entry<String, String> e : values.entrySet()) {
                if (e.getKey() != null && merged.containsKey(e.getKey()) && e.getValue() != null) {
                    merged.put(e.getKey(), e.getValue().trim());
                }
            }
        }
        // 开关项统一存成 0/1
        merged.put(EnrollPolicy.K_CONFLICT,
                EnrollPolicy.toBool(merged.get(EnrollPolicy.K_CONFLICT), true) ? "1" : "0");
        merged.put(EnrollPolicy.K_APPROVAL,
                EnrollPolicy.toBool(merged.get(EnrollPolicy.K_APPROVAL), false) ? "1" : "0");
        String err = EnrollPolicy.validateConfig(merged);
        if (err != null) {
            throw new IllegalArgumentException(err);
        }
        for (Map.Entry<String, String> e : EnrollPolicy.defaults().entrySet()) {
            BizConfig c = new BizConfig();
            c.setConfKey(e.getKey());
            c.setConfValue(merged.get(e.getKey()) == null ? "" : merged.get(e.getKey()));
            c.setConfDesc(EnrollPolicy.description(e.getKey()));
            bizConfigMapper.upsert(c);
        }
        return all();
    }
}
