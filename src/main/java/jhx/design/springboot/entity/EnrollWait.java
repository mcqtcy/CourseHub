package jhx.design.springboot.entity;

/** 候补队列记录：WAITING → PROMOTED（递补成功）/ SKIPPED（轮到但规则不满足）/ CANCELLED（自己取消）。 */
public class EnrollWait {
    private Integer id;
    private Integer sid;
    private Integer cid;
    private String status;
    private String createTime;
    private String updateTime;
    private String finishTime;

    // 列表展示用（连表查询）
    private String cname;
    private Double credit;
    private String tname;
    private Integer rank;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getSid() { return sid; }
    public void setSid(Integer sid) { this.sid = sid; }
    public Integer getCid() { return cid; }
    public void setCid(Integer cid) { this.cid = cid; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCreateTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
    public String getUpdateTime() { return updateTime; }
    public void setUpdateTime(String updateTime) { this.updateTime = updateTime; }
    public String getFinishTime() { return finishTime; }
    public void setFinishTime(String finishTime) { this.finishTime = finishTime; }
    public String getCname() { return cname; }
    public void setCname(String cname) { this.cname = cname; }
    public Double getCredit() { return credit; }
    public void setCredit(Double credit) { this.credit = credit; }
    public String getTname() { return tname; }
    public void setTname(String tname) { this.tname = tname; }
    public Integer getRank() { return rank; }
    public void setRank(Integer rank) { this.rank = rank; }
}
