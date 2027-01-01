package jhx.design.springboot.entity;

import lombok.Getter;
import lombok.Setter;

import java.util.Date;

@Getter
@Setter
public class AccessLog {
    private Integer id;
    private String username;
    private String requestUri;
    private String requestMethod;
    private String ip;
    private Date createTime;
    private String traceId;

    public AccessLog() {}
}
