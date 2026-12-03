package com.forsaken.ecommerce.notification.configs.kafka;

/** Retryable contention/lost ownership; never classify this as a completed duplicate. */
public class DeliveryInProgressException extends RuntimeException {
    public DeliveryInProgressException(final String message) { super(message); }
}
