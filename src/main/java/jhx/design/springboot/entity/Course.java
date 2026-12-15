package jhx.design.springboot.entity;

public class Course {
    private Integer cid;
    private String cname;
    private Double credit;
    private Integer tid;
    private String tname;
    // 学生选课视图用：该课程的成绩（未出成绩为 null）
    private Double score;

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
    public Double getScore() { return score; }
    public void setScore(Double score) { this.score = score; }
}