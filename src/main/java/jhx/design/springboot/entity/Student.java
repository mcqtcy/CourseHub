package jhx.design.springboot.entity;

public class Student {
    private Integer sid;
    private String sName;
    private String sGender;
    private String sMajor;

    public Student() {}

    public Integer getSid() { return sid; }
    public void setSid(Integer sid) { this.sid = sid; }
    public String getsName() { return sName; }
    public void setsName(String sName) { this.sName = sName; }
    public String getsGender() { return sGender; }
    public void setsGender(String sGender) { this.sGender = sGender; }
    public String getsMajor() { return sMajor; }
    public void setsMajor(String sMajor) { this.sMajor = sMajor; }
}