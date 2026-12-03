package com.forsaken.ecommerce.notification.configs.kafka;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * A renewable processing lease followed by a completed marker. All mutations compare the owner token.
 * Completion must be recorded after delivery/persistence and before acknowledging Kafka. SMTP remains
 * at least once: a crash after sending but before completion can result in a duplicate email.
 */
@Component
public class IdempotencyStore {
    static final DefaultRedisScript<Long> CLAIM = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            if value == 'DONE' then return 0 end
            if value then return 2 end
            redis.call('PSETEX', KEYS[1], ARGV[2], ARGV[1])
            return 1
            """, Long.class);
    static final DefaultRedisScript<Long> COMPLETE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('PSETEX', KEYS[1], ARGV[2], 'DONE')
            return 1
            """, Long.class);
    static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
            """, Long.class);
    static final DefaultRedisScript<Long> RENEW = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            """, Long.class);

    private final RedisTemplate<String, String> redis;
    private final ThreadLocal<Claim> current = new ThreadLocal<>();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(task -> {
        final Thread thread = new Thread(task, "notification-delivery-lease");
        thread.setDaemon(true);
        return thread;
    });
    @Value("${notification.delivery.lease:PT2M}")
    private Duration lease = Duration.ofMinutes(2);
    @Value("${notification.delivery.retention:P30D}")
    private Duration retention = Duration.ofDays(30);

    public IdempotencyStore(final RedisTemplate<String, String> redis) {
        this.redis = redis;
    }

    /** Returns false only for completed work. Busy/unknown outcomes must be retried, never acknowledged. */
    public boolean markIfNotProcessed(final IdempotencyScope scope, final String eventId) {
        if (current.get() != null) throw new IllegalStateException("Previous delivery lease was not closed");
        if (lease.toMillis() < 3000 || retention.isZero() || retention.isNegative()) {
            throw new IllegalStateException("Delivery lease must be at least 3s and retention must be positive");
        }
        final Claim claim = new Claim(key(scope, eventId), "PROCESSING:" + UUID.randomUUID());
        final Long result = redis.execute(CLAIM, List.of(claim.key), claim.owner, Long.toString(lease.toMillis()));
        if (Long.valueOf(0).equals(result)) return false;
        if (!Long.valueOf(1).equals(result)) {
            throw new DeliveryInProgressException("Delivery is busy or its lease could not be established");
        }
        current.set(claim);
        claim.heartbeat = heartbeat.scheduleAtFixedRate(() -> {
            try {
                if (!Long.valueOf(1).equals(redis.execute(RENEW, List.of(claim.key), claim.owner,
                        Long.toString(lease.toMillis())))) claim.lost = true;
            } catch (RuntimeException ex) {
                claim.lost = true;
            }
        }, lease.toMillis() / 3, lease.toMillis() / 3, TimeUnit.MILLISECONDS);
        return true;
    }

    public void complete(final IdempotencyScope scope, final String eventId) {
        final Claim claim = owned(scope, eventId);
        if (claim == null || claim.lost || !Long.valueOf(1).equals(redis.execute(COMPLETE,
                List.of(claim.key), claim.owner, Long.toString(retention.toMillis())))) {
            throw new DeliveryInProgressException("Delivery ownership was lost before completion");
        }
        clear(claim);
    }

    /** Releases only this thread's owner token; an expired worker cannot erase a replacement's lease. */
    public void remove(final IdempotencyScope scope, final String eventId) {
        final Claim claim = owned(scope, eventId);
        if (claim == null) return;
        try {
            redis.execute(RELEASE, List.of(claim.key), claim.owner);
        } finally {
            clear(claim);
        }
    }

    private Claim owned(final IdempotencyScope scope, final String eventId) {
        final Claim claim = current.get();
        if (claim != null && !claim.key.equals(key(scope, eventId))) {
            throw new IllegalStateException("Delivery lease does not match event");
        }
        return claim;
    }

    private void clear(final Claim claim) {
        claim.heartbeat.cancel(false);
        current.remove();
    }

    private static String key(final IdempotencyScope scope, final String eventId) {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("Event ID is required");
        // Version the key to avoid trusting pre-migration DONE-before-delivery markers.
        return "delivery:v2:" + scope.name().toLowerCase() + ":" + eventId;
    }

    @PreDestroy
    public void close() { heartbeat.shutdownNow(); }

    private static final class Claim {
        final String key;
        final String owner;
        volatile boolean lost;
        ScheduledFuture<?> heartbeat;
        Claim(String key, String owner) { this.key = key; this.owner = owner; }
    }
}
