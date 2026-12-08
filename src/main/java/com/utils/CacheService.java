package com.utils;

import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.alibaba.fastjson.JSON;

/**
 * 缓存服务
 *
 * 三个设计要点：
 * 1. 防穿透：查询结果为空时写入短 TTL 的空值占位，避免同一个不存在的 id 反复打到数据库；
 * 2. 防雪崩：过期时间在基础值上叠加随机抖动，避免大批 key 同时失效把请求瞬间压到数据库；
 * 3. 降级：Redis 不可用时只记日志并回源数据库，缓存层故障不影响主流程。
 *
 * 序列化统一用 fastjson 转字符串，不用 JDK 序列化：可读、可跨版本、不受实体类改动影响。
 */
@Component
public class CacheService {

    private static final Logger logger = LoggerFactory.getLogger(CacheService.class);

    /** 统一 key 前缀，便于按业务线排查和批量清理 */
    private static final String KEY_PREFIX = "jjy:";

    /** 空值占位符，配合短过期时间实现缓存穿透保护 */
    private static final String NULL_HOLDER = "__NULL__";

    /** 空结果缓存 60 秒：太短起不到保护作用，太长会让新写入的数据延迟可见 */
    private static final long NULL_TTL_SECONDS = 60L;

    /** 过期时间随机抖动上限（秒），用于打散失效时间 */
    private static final int TTL_JITTER_SECONDS = 300;

    private final Random random = new Random();

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    /**
     * 读缓存，未命中则回源并写入缓存
     *
     * @param key        业务 key（不含统一前缀）
     * @param ttlSeconds 命中真实数据时的过期时间
     * @param clazz      反序列化目标类型
     * @param loader     回源方法
     */
    public <T> T getOrLoad(String key, long ttlSeconds, Class<T> clazz, Supplier<T> loader) {
        String fullKey = KEY_PREFIX + key;

        String cached = safeGet(fullKey);
        if (NULL_HOLDER.equals(cached)) {
            // 命中空值占位：说明这个 id 确实不存在，直接返回 null，不再查库
            return null;
        }
        if (cached != null) {
            try {
                return JSON.parseObject(cached, clazz);
            } catch (Exception e) {
                // 缓存内容损坏或实体结构变更，当作未命中处理，回源后覆盖
                logger.warn("缓存反序列化失败，回源数据库。key={}", fullKey);
            }
        }

        T value = loader.get();
        if (value == null) {
            safeSet(fullKey, NULL_HOLDER, NULL_TTL_SECONDS);
        } else {
            safeSet(fullKey, JSON.toJSONString(value), ttlSeconds + random.nextInt(TTL_JITTER_SECONDS));
        }
        return value;
    }

    /**
     * 写入缓存
     */
    public void set(String key, Object value, long ttlSeconds) {
        safeSet(KEY_PREFIX + key, JSON.toJSONString(value), ttlSeconds + random.nextInt(TTL_JITTER_SECONDS));
    }

    /**
     * 删除单个缓存
     */
    public void delete(String key) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.delete(KEY_PREFIX + key);
        } catch (Exception e) {
            logger.warn("删除缓存失败，忽略。key={}, err={}", key, e.getMessage());
        }
    }

    /**
     * 按前缀批量删除（写操作后清理列表类缓存）
     *
     * 注意：这里用的是 keys 命令，数据量大时会阻塞 Redis 主线程，
     * 本项目缓存 key 数量在千级以内，可以接受；量级上去以后应换成 scan 游标遍历。
     */
    public void deleteByPrefix(String prefix) {
        if (redisTemplate == null) {
            return;
        }
        try {
            java.util.Set<String> keys = redisTemplate.keys(KEY_PREFIX + prefix + "*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        } catch (Exception e) {
            logger.warn("按前缀删除缓存失败，忽略。prefix={}, err={}", prefix, e.getMessage());
        }
    }

    private String safeGet(String fullKey) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            return redisTemplate.opsForValue().get(fullKey);
        } catch (Exception e) {
            // Redis 宕机 / 网络抖动：降级为直接回源，不阻塞业务
            logger.warn("读取缓存失败，降级回源数据库。key={}, err={}", fullKey, e.getMessage());
            return null;
        }
    }

    private void safeSet(String fullKey, String value, long ttlSeconds) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(fullKey, value, ttlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            logger.warn("写入缓存失败，忽略。key={}, err={}", fullKey, e.getMessage());
        }
    }
}
