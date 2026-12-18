package jhx.design.springboot.entity;

/** 业务规则配置项（客户化配置），key-value 存储，改完即时生效。 */
public class BizConfig {
    private String confKey;
    private String confValue;
    private String confDesc;

    public String getConfKey() { return confKey; }
    public void setConfKey(String confKey) { this.confKey = confKey; }
    public String getConfValue() { return confValue; }
    public void setConfValue(String confValue) { this.confValue = confValue; }
    public String getConfDesc() { return confDesc; }
    public void setConfDesc(String confDesc) { this.confDesc = confDesc; }
}
