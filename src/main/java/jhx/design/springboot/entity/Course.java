package jhx.design.springboot.entity;

public class Course {
    private Integer cid;
    private String cname;
    private Double credit;
    private Integer tid;
    private String tname;

    public Course() {}

    public Integer getCid() { return cid; }
    public void setCid(Integer cid) { this.cid = cid; }
    public String getCname() { return cname; }
    public void setCname(String cname) { this.cname = cname; }
    public Double getCredit() { return credit; }
    public void setCredit(Double credit) { this.credit = credit; }
    public Integer getTid() { return tid; }
    public void setTid(Integer tid) { this.tid = tid; }
    public String getTname() { return tname; }
    public void setTname(String tname) { this.tname = tname; }
}