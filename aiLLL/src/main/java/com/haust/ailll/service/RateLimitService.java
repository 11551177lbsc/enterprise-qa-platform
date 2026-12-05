package com.haust.ailll.service;

import com.haust.ailll.util.RedisUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class RateLimitService {

    private static final long LIMIT = 10L; // 每分钟限制次数

    @Autowired(required = false)
    private RedisUtil redisUtil;

    /**
     * 检查 userId 是否在允许范围内。返回 true 表示允许，false 表示被限流。
     */
    public boolean isAllowed(String userId) {
        return allow("ai", userId, LIMIT);
    }

    public boolean allowWorkbench(String userId) {
        return allow("workbench", userId, 120L);
    }

    private boolean allow(String scope, String userId, long limit) {
        if (userId == null || userId.isEmpty()) {
            userId = "anonymous";
        }
        long minuteBucket = System.currentTimeMillis() / 60000;
        String key = "rate:" + scope + ":" + userId + ":" + minuteBucket;
        Long count = redisUtil == null ? null : redisUtil.incrementWindow(key);
        return count == null || count <= limit;
    }//作用 ：检查用户是否在允许范围内

    public long getCurrentCount(String userId) {
        if (userId == null || userId.isEmpty()) {
            userId = "anonymous";
        }
        long minuteBucket = System.currentTimeMillis() / 60000;
        String key = "rate:ai:" + userId + ":" + minuteBucket;
        try {
            String v = redisUtil == null ? null : redisUtil.get(key);
            return v == null ? 0L : Long.parseLong(v);
        } catch (Exception e) {
            return 0L;
        }
    }//作用 ：获取当前用户在当前时间段内的调用次数
}

