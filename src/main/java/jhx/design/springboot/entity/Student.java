package jhx.design.springboot.entity;

public class Student {
    private Integer sid;
    // 学号：登录账号，同时是学生账号的唯一标识
    private String sNo;
    private String sName;
    private String sGender;
    private String sMajor;

    public Student() {}

    public Integer getSid() { return sid; }
    public void setSid(Integer sid) { this.sid = sid; }
    public String getsNo() { return sNo; }
    public void setsNo(String sNo) { this.sNo = sNo; }
    public String getsName() { return sName; }
    public void setsName(String sName) { this.sName = sName; }
    public String getsGender() { return sGender; }
    public void setsGender(String sGender) { this.sGender = sGender; }
    public String getsMajor() { return sMajor; }
    public void setsMajor(String sMajor) { this.sMajor = sMajor; }
}