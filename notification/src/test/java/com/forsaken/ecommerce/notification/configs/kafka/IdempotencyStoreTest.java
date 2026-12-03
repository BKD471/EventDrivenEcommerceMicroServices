package com.forsaken.ecommerce.notification.configs.kafka;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class IdempotencyStoreTest {
    @SuppressWarnings("unchecked")
    final RedisTemplate<String, String> redis = mock(RedisTemplate.class);
    final IdempotencyStore store = new IdempotencyStore(redis);
    @AfterEach void close() { store.close(); }
    @Test void onlyCompletedWorkIsSkipped() {
        when(redis.execute(eq(IdempotencyStore.CLAIM), anyList(), any(), any())).thenReturn(0L);
        assertFalse(store.markIfNotProcessed(IdempotencyScope.ORDER, "one"));
    }
    @Test void unknownClaimResultIsRetried() {
        assertThrows(DeliveryInProgressException.class, () -> store.markIfNotProcessed(IdempotencyScope.ORDER, "one"));
    }
    @Test void activeOwnerIsRetried() {
        when(redis.execute(eq(IdempotencyStore.CLAIM), anyList(), any(), any())).thenReturn(2L);
        assertThrows(DeliveryInProgressException.class, () -> store.markIfNotProcessed(IdempotencyScope.ORDER, "one"));
        store.remove(IdempotencyScope.ORDER, "one");
        verify(redis, never()).execute(eq(IdempotencyStore.RELEASE), anyList(), any());
    }
    @Test void successfulWorkCompletesWithSameOwner() {
        final String[] owner = new String[1];
        when(redis.execute(eq(IdempotencyStore.CLAIM), anyList(), any(), any())).thenAnswer(call -> {
            owner[0] = call.getArgument(2); return 1L;
        });
        when(redis.execute(eq(IdempotencyStore.COMPLETE), anyList(), any(), any())).thenReturn(1L);
        assertTrue(store.markIfNotProcessed(IdempotencyScope.PAYMENT, "one"));
        store.complete(IdempotencyScope.PAYMENT, "one");
        verify(redis).execute(eq(IdempotencyStore.COMPLETE), eq(java.util.List.of("delivery:v2:payment:one")), eq(owner[0]), any());
    }
    @Test void expiredOwnershipCannotComplete() {
        when(redis.execute(eq(IdempotencyStore.CLAIM), anyList(), any(), any())).thenReturn(1L);
        when(redis.execute(eq(IdempotencyStore.COMPLETE), anyList(), any(), any())).thenReturn(0L);
        store.markIfNotProcessed(IdempotencyScope.ORDER, "one");
        assertThrows(DeliveryInProgressException.class, () -> store.complete(IdempotencyScope.ORDER, "one"));
        store.remove(IdempotencyScope.ORDER, "one");
        verify(redis).execute(eq(IdempotencyStore.RELEASE), anyList(), startsWith("PROCESSING:"));
    }
    @Test void failedWorkCanBeClaimedAgainAfterOwnerCleanup() {
        when(redis.execute(eq(IdempotencyStore.CLAIM), anyList(), any(), any())).thenReturn(1L);
        assertTrue(store.markIfNotProcessed(IdempotencyScope.ORDER, "one"));
        store.remove(IdempotencyScope.ORDER, "one");
        assertTrue(store.markIfNotProcessed(IdempotencyScope.ORDER, "one"));
        store.remove(IdempotencyScope.ORDER, "one");
    }
}
