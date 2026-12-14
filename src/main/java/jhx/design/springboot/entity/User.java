package jhx.design.springboot.entity;

public class User {
    // 角色：1=管理员（全部权限） 2=教师（教学数据增删改 + 查看） 0=学生（只读查看）
    public static final int ROLE_ADMIN = 1;
    public static final int ROLE_TEACHER = 2;
    public static final int ROLE_STUDENT = 0;

    private Integer id;
    private String username;
    private String password;
    private Integer role;
    private String salt;

    public User() {}

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public Integer getRole() { return role; }
    public void setRole(Integer role) { this.role = role; }
    public String getSalt() { return salt; }
    public void setSalt(String salt) { this.salt = salt; }

    public boolean isAdmin() { return role != null && role == ROLE_ADMIN; }
    public boolean isTeacher() { return role != null && role == ROLE_TEACHER; }
    public boolean isStudent() { return role == null || role == ROLE_STUDENT; }

    // 供页面显示的角色名称
    public String getRoleName() {
        if (isAdmin()) return "管理员";
        if (isTeacher()) return "教师";
        return "学生";
    }
}
