package com.haust.ailll.util;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.List;

@Component
public class RedisUtil {
    private static final DefaultRedisScript<Long> WINDOW = new DefaultRedisScript<>("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], 60) end
            return count
            """, Long.class);

    public Long incrementWindow(String key) {
        return stringRedisTemplate.execute(WINDOW, List.of(key));
    }

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    // 存数据
    public void set(String key,String value,long time){

        stringRedisTemplate.opsForValue().set(key,value,time, TimeUnit.MINUTES);

    }

    // 取数据
    public String get(String key){

        return stringRedisTemplate.opsForValue().get(key);

    }

    // 删除
    public void delete(String key){

        stringRedisTemplate.delete(key);

    }

    // 自增
    public Long incr(String key){

        return stringRedisTemplate.opsForValue().increment(key);

    }

}
