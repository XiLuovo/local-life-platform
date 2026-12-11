package com.sky.cache;

import com.sky.constant.RedisConstants;
import com.sky.entity.SeckillVoucher;
import com.sky.mapper.SeckillVoucherMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

/** Caches immutable activity times only. Reserved stock must never be rebuilt here. */
@Component
public class SeckillActivityCache {
    private static final Duration TTL = Duration.ofHours(24);
    private static final Duration ABSENT_TTL = Duration.ofSeconds(30);
    private final StringRedisTemplate redis;
    private final SeckillVoucherMapper mapper;
    private final Object[] loadLocks = new Object[64];

    public SeckillActivityCache(StringRedisTemplate redis, SeckillVoucherMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
        for (int i = 0; i < loadLocks.length; i++) loadLocks[i] = new Object();
    }

    public SeckillVoucher find(Long voucherId) {
        String key = RedisConstants.SECKILL_ACTIVITY_KEY + voucherId;
        String value = redis.opsForValue().get(key);
        if (value != null) return decode(voucherId, value);
        // Coalesce concurrent misses in this application; no lock on cache hits.
        synchronized (loadLocks[Math.floorMod(voucherId.hashCode(), loadLocks.length)]) {
            value = redis.opsForValue().get(key);
            if (value != null) return decode(voucherId, value);
            SeckillVoucher voucher = mapper.getByVoucherId(voucherId);
            if (voucher == null) {
                redis.opsForValue().set(key, "", ABSENT_TTL);
                return null;
            }
            warm(voucher);
            return voucher;
        }
    }

    public void warm(SeckillVoucher voucher) {
        redis.opsForValue().set(RedisConstants.SECKILL_ACTIVITY_KEY + voucher.getVoucherId(),
                voucher.getBeginTime() + "|" + voucher.getEndTime(), TTL);
    }

    private SeckillVoucher decode(Long voucherId, String value) {
        if (value.isEmpty()) return null;
        String[] times = value.split("\\|", -1);
        if (times.length != 2) throw new IllegalStateException("Invalid cached seckill activity");
        return SeckillVoucher.builder().voucherId(voucherId)
                .beginTime(LocalDateTime.parse(times[0]))
                .endTime(LocalDateTime.parse(times[1])).build();
    }
}
