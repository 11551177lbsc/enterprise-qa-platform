package com.haust.ailll.service.impl;

import com.haust.ailll.dto.LoginDTO;
import com.haust.ailll.entity.User;
import com.haust.ailll.mapper.UserMapper;
import com.haust.ailll.service.AuthService;
import com.haust.ailll.util.JwtUtil;
import com.haust.ailll.util.RedisUtil;
import com.haust.ailll.vo.LoginVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.dao.DuplicateKeyException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Service
public class AuthServiceImpl implements AuthService {

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtUtil jwtUtil;
    @Autowired
    private RedisUtil redisUtil;
    @Override
    @Transactional
    public LoginVO login(LoginDTO loginDTO) {

        if (loginDTO.getUsername() == null || loginDTO.getPassword() == null) {
            throw new IllegalArgumentException("请填写用户名和密码");
        }
        User user = userMapper.findByUsernameForLogin(loginDTO.getUsername());

        if(user == null){
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"用户不存在");
        }

        if(!BCrypt.checkpw(loginDTO.getPassword(),user.getPassword())){
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"密码错误");
        }

        String token = jwtUtil.generateToken(user.getId());

        // Redis保存token
        redisUtil.set("login:" + user.getId(), token, Duration.ofDays(1).toSeconds());

        LoginVO vo = new LoginVO();
        vo.setToken(token);
        vo.setUserId(user.getId());

        return vo;
    }

    @Override
    public void register(User user) {
        if (user.getUsername() == null || user.getUsername().isBlank() || user.getUsername().length() > 64) {
            throw new IllegalArgumentException("请填写 1 至 64 个字符的用户名");
        }
        if (user.getPassword() == null || user.getPassword().isBlank()
                || user.getPassword().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("密码不能为空，且 UTF-8 编码最多 72 字节");
        }

        // 密码加密
        String encodePwd = BCrypt.hashpw(user.getPassword(), BCrypt.gensalt());

        user.setPassword(encodePwd);

        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已存在");
        }
    }

}
