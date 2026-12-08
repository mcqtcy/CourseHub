package jhx.design.springboot.mapper;

import jhx.design.springboot.entity.Menu;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface MenuMapper {
    List<Menu> findAll();

    List<Integer> findMenuIdsByUid(@Param("uid") Integer uid);

    List<Menu> findMenusByUid(@Param("uid") Integer uid);

    int deleteByUid(@Param("uid") Integer uid);

    int addUserMenu(@Param("uid") Integer uid, @Param("mid") Integer mid);
}
