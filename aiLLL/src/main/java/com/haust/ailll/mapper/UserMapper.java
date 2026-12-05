package com.haust.ailll.mapper;

import com.haust.ailll.entity.User;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UserMapper {

    User findByUsername(String username);
    User findById(Long id);   // ⭐加这一行
    User findByUsernameForLogin(String username);
    void insert(User user);

    @Select("SELECT EXISTS(SELECT 1 FROM `user` WHERE id = #{id} AND disabled_at IS NULL)")
    boolean isActive(long id);

    @Select("SELECT id FROM `user` WHERE id = #{id} AND disabled_at IS NULL FOR UPDATE")
    Long lockActive(long id);
}
