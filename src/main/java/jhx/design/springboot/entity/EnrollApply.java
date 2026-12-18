package jhx.design.springboot.entity;

/** 选课申请单：DRAFT → PENDING → APPROVED / REJECTED / WITHDRAWN。 */
public class EnrollApply {
    private Integer id;
    private Integer sid;
    private Integer cid;
    private String reason;
    private String status;
    private Integer reviewerId;
    private String reviewerName;
    private String reviewComment;
    private String createTime;
    private String updateTime;
    private String finishTime;

    // 列表展示用（连表查询）
    private String sName;
    private String cName;
    private Integer courseTid;
    private String tName;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getSid() { return sid; }
    public void setSid(Integer sid) { this.sid = sid; }
    public Integer getCid() { return cid; }
    public void setCid(Integer cid) { this.cid = cid; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getReviewerId() { return reviewerId; }
    public void setReviewerId(Integer reviewerId) { this.reviewerId = reviewerId; }
    public String getReviewerName() { return reviewerName; }
    public void setReviewerName(String reviewerName) { this.reviewerName = reviewerName; }
    public String getReviewComment() { return reviewComment; }
    public void setReviewComment(String reviewComment) { this.reviewComment = reviewComment; }
    public String getCreateTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
    public String getUpdateTime() { return updateTime; }
    public void setUpdateTime(String updateTime) { this.updateTime = updateTime; }
    public String getFinishTime() { return finishTime; }
    public void setFinishTime(String finishTime) { this.finishTime = finishTime; }
    public String getSName() { return sName; }
    public void setSName(String sName) { this.sName = sName; }
    public String getCName() { return cName; }
    public void setCName(String cName) { this.cName = cName; }
    public Integer getCourseTid() { return courseTid; }
    public void setCourseTid(Integer courseTid) { this.courseTid = courseTid; }
    public String getTName() { return tName; }
    public void setTName(String tName) { this.tName = tName; }
}
