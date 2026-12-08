package jhx.design.springboot.entity;

public class Score {
    private Integer sid;
    private Integer cid;
    private Double score;
    private String sName;
    private String cname;

    public Score() {}

    public Integer getSid() { return sid; }
    public void setSid(Integer sid) { this.sid = sid; }
    public Integer getCid() { return cid; }
    public void setCid(Integer cid) { this.cid = cid; }
    public Double getScore() { return score; }
    public void setScore(Double score) { this.score = score; }
    public String getsName() { return sName; }
    public void setsName(String sName) { this.sName = sName; }
    public String getCname() { return cname; }
    public void setCname(String cname) { this.cname = cname; }
}