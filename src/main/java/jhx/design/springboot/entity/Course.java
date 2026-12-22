package jhx.design.springboot.entity;

public class Course {
    private Integer cid;
    private String cname;
    private Double credit;
    private Integer tid;
    private String tname;
    private Integer dayOfWeek;
    private Integer startSection;
    private Integer endSection;
    private Integer capacity;
    // 选课列表展示用：当前已选人数（由子查询统计，不落冗余列）
    private Integer enrolled;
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
    public Integer getDayOfWeek() { return dayOfWeek; }
    public void setDayOfWeek(Integer dayOfWeek) { this.dayOfWeek = dayOfWeek; }
    public Integer getStartSection() { return startSection; }
    public void setStartSection(Integer startSection) { this.startSection = startSection; }
    public Integer getEndSection() { return endSection; }
    public void setEndSection(Integer endSection) { this.endSection = endSection; }
    public Integer getCapacity() { return capacity; }
    public void setCapacity(Integer capacity) { this.capacity = capacity; }
    public Integer getEnrolled() { return enrolled; }
    public void setEnrolled(Integer enrolled) { this.enrolled = enrolled; }
    public Double getScore() { return score; }
    public void setScore(Double score) { this.score = score; }

    /** 判断与另一门课是否存在上课时间冲突 */
    public boolean hasTimeConflict(Course other) {
        if (other == null || this.dayOfWeek == null || other.dayOfWeek == null) return false;
        if (this.startSection == null || this.endSection == null
                || other.startSection == null || other.endSection == null) return false;
        if (!this.dayOfWeek.equals(other.dayOfWeek)) return false;
        return this.startSection <= other.endSection && other.startSection <= this.endSection;
    }
}