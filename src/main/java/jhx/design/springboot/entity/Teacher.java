package jhx.design.springboot.entity;

public class Teacher {
    private Integer tid;
    // 教工号：登录账号，同时是教师账号的唯一标识
    private String tNo;
    private String tname;
    private String tsex;
    private Integer tage;
    private String tphone;
    private String tdept;

    public Teacher() {}
    public Teacher(Integer tid, String tname, String tsex, Integer tage, String tphone, String tdept) {
        this.tid = tid;
        this.tname = tname;
        this.tsex = tsex;
        this.tage = tage;
        this.tphone = tphone;
        this.tdept = tdept;
    }

    public Integer getTid() { return tid; }
    public void setTid(Integer tid) { this.tid = tid; }
    public String getTNo() { return tNo; }
    public void setTNo(String tNo) { this.tNo = tNo; }
    public String getTname() { return tname; }
    public void setTname(String tname) { this.tname = tname; }
    public String getTsex() { return tsex; }
    public void setTsex(String tsex) { this.tsex = tsex; }
    public Integer getTage() { return tage; }
    public void setTage(Integer tage) { this.tage = tage; }
    public String getTphone() { return tphone; }
    public void setTphone(String tphone) { this.tphone = tphone; }
    public String getTdept() { return tdept; }
    public void setTdept(String tdept) { this.tdept = tdept; }
}