package jhx.design.springboot.entity;

/** 审批日志：谁在什么时候把申请单从什么状态改成了什么状态。 */
public class ApprovalLog {
    private Integer id;
    private Integer applyId;
    private String action;
    private String fromStatus;
    private String toStatus;
    private Integer operatorId;
    private String operatorName;
    private String comment;
    private String createTime;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getApplyId() { return applyId; }
    public void setApplyId(Integer applyId) { this.applyId = applyId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getFromStatus() { return fromStatus; }
    public void setFromStatus(String fromStatus) { this.fromStatus = fromStatus; }
    public String getToStatus() { return toStatus; }
    public void setToStatus(String toStatus) { this.toStatus = toStatus; }
    public Integer getOperatorId() { return operatorId; }
    public void setOperatorId(Integer operatorId) { this.operatorId = operatorId; }
    public String getOperatorName() { return operatorName; }
    public void setOperatorName(String operatorName) { this.operatorName = operatorName; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public String getCreateTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
}
