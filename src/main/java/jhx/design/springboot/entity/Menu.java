package jhx.design.springboot.entity;

public class Menu {
    private Integer id;
    private Integer pid;
    private String name;
    private String url;

    public Integer getId() { return id; }
    public void setId(Integer id) { this.id = id; }
    public Integer getPid() { return pid; }
    public void setPid(Integer pid) { this.pid = pid; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
}
