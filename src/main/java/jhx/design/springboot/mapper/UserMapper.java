package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface UserMapper {

    User findByUsername(@Param("username") String username);

    User findById(@Param("id") Integer id);

    /** 按业务身份查账号：role=0 学生(refId=sid)，role=2 教师(refId=tid) */
    User findByRefId(@Param("role") Integer role, @Param("refId") Integer refId);

    int insert(User user);

    List<User> findPageList(@Param("keyword") String keyword);

    List<User> findAll();

    int updateRole(@Param("id") Integer id, @Param("role") Integer role);

    /** 修改密码（同时换盐，旧盐失效） */
    int updatePassword(@Param("id") Integer id, @Param("password") String password, @Param("salt") String salt);

    /** 同步登录账号（学号/教工号变更时使用） */
    int updateUsername(@Param("id") Integer id, @Param("username") String username);

    /** 同步姓名 */
    int updateRealName(@Param("id") Integer id, @Param("realName") String realName);

    int delete(@Param("id") Integer id);
}