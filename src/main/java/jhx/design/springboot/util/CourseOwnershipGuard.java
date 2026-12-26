package jhx.design.springboot.util;

import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.ScoreService;
import org.apache.shiro.authz.UnauthorizedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 课程归属校验：管理员放行；教师仅能操作本人所教课程；学生一律拒绝。
 * 抛出 Shiro 的 UnauthorizedException，由 PermissionModelAdvice 统一转成 403。
 */
@Component
public class CourseOwnershipGuard {
    @Autowired
    private ScoreService scoreService;

    public void assertCanOperateCourse(User user, Integer cid) {
        if (user == null || cid == null) {
            throw new UnauthorizedException("未登录或课程编号缺失，无权操作该课程");
        }
        if (user.isAdmin()) return;
        if (!user.isTeacher() || user.getRefId() == null) {
            throw new UnauthorizedException("仅教师或管理员可操作课程与成绩");
        }
        List<Course> mine = scoreService.findCoursesByTeacher(user.getRefId());
        if (mine == null) {
            throw new UnauthorizedException("越权拦截：只能操作本人所教课程");
        }
        for (Course c : mine) {
            if (cid.equals(c.getCid())) return;
        }
        throw new UnauthorizedException("越权拦截：只能操作本人所教课程");
    }

    /** 教师更新课程时，还不允许把课程改挂到别的教师名下。 */
    public void assertCanUpdateCourse(User user, Course course) {
        assertCanOperateCourse(user, course == null ? null : course.getCid());
        if (user != null && user.isTeacher()
                && course.getTid() != null && !course.getTid().equals(user.getRefId())) {
            throw new UnauthorizedException("越权拦截：不能把本人课程改挂到其他教师名下");
        }
    }
}
