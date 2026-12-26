package jhx.design.springboot.util;

import jhx.design.springboot.entity.Course;
import jhx.design.springboot.entity.User;
import jhx.design.springboot.service.ScoreService;
import org.apache.shiro.authz.UnauthorizedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CourseOwnershipGuardTest {

    @Mock
    private ScoreService scoreService;
    @InjectMocks
    private CourseOwnershipGuard guard;

    private static User user(int role, Integer refId) {
        User u = new User();
        u.setRole(role);
        u.setRefId(refId);
        return u;
    }

    private static Course course(int cid, int tid) {
        Course c = new Course();
        c.setCid(cid);
        c.setTid(tid);
        return c;
    }

    @Test
    @DisplayName("管理员放行；教师仅能操作本人所教课程，越权与改挂他人课程均被拒")
    void teacherOwnershipAndAdminBypass() {
        when(scoreService.findCoursesByTeacher(12)).thenReturn(Collections.singletonList(course(9, 12)));
        assertDoesNotThrow(() -> guard.assertCanOperateCourse(user(User.ROLE_ADMIN, null), 1));
        assertDoesNotThrow(() -> guard.assertCanOperateCourse(user(User.ROLE_TEACHER, 12), 9));
        assertThrows(UnauthorizedException.class,
                () -> guard.assertCanOperateCourse(user(User.ROLE_TEACHER, 12), 1));
        assertThrows(UnauthorizedException.class,
                () -> guard.assertCanUpdateCourse(user(User.ROLE_TEACHER, 12), course(9, 1)));
        assertDoesNotThrow(() -> guard.assertCanUpdateCourse(user(User.ROLE_ADMIN, null), course(9, 1)));
    }

    @Test
    @DisplayName("学生、未登录与课程编号缺失一律拒绝，且不查库")
    void studentAndAnonymousRejected() {
        assertThrows(UnauthorizedException.class,
                () -> guard.assertCanOperateCourse(user(User.ROLE_STUDENT, 1), 9));
        assertThrows(UnauthorizedException.class,
                () -> guard.assertCanOperateCourse(null, 9));
        assertThrows(UnauthorizedException.class,
                () -> guard.assertCanOperateCourse(user(User.ROLE_TEACHER, 12), null));
        verifyNoInteractions(scoreService);
    }
}
