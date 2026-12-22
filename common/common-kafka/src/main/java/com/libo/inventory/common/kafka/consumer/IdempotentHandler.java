package com.libo.inventory.common.kafka.consumer;

import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;

/** Run within the service's transaction. The database must allow reads after a duplicate key. */
public abstract class IdempotentHandler<T> {
    /** Returns true only for a new event. Apply additional business changes only in that case. */
    protected final boolean insertOnce(UUID eventId, T event) {
        try {
            insert(event);
            return true;
        } catch (DuplicateKeyException conflict) {
            if (!isReplay(event)) {
                throw new ConflictingEventException(eventId, conflict);
            }
            return false;
        }
    }

    /** Only the unique event insert belongs here. Other writes must not be treated as duplicates. */
    protected abstract void insert(T event);

    /** Verify the original event ID, version and business data, including other unique-key collisions. */
    protected abstract boolean isReplay(T event);
}
