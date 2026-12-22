package com.libo.inventory.common.kafka.consumer;

import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;

public final class ConflictingEventException extends IllegalStateException {
    ConflictingEventException(UUID eventId, DuplicateKeyException cause) {
        super("Conflicting event " + eventId, cause);
    }
}
