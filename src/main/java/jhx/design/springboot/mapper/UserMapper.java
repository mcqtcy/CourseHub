package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface UserMapper {

    User findByUsername(@Param("username") String username);

    User findById(@Param("id") Integer id);

    int insert(User user);

    List<User> findPageList(@Param("keyword") String keyword);

    List<User> findAll();

    int updateRole(@Param("id") Integer id, @Param("role") Integer role);

    int delete(@Param("id") Integer id);
}
