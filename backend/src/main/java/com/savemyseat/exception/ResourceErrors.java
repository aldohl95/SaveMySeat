package com.savemyseat.exception;

import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;

/**
 * Single source for "not found" errors, so a resource that is missing and one
 * the caller does not own cannot be told apart by their message.
 */
@Slf4j
public final class ResourceErrors {

    private ResourceErrors() {
    }

    public static EntityNotFoundException notFound(String resource, Long id) {
        return new EntityNotFoundException(resource + " not found: " + id);
    }

    /** Logs the denial and returns the same error as {@link #notFound}. */
    public static EntityNotFoundException notOwned(String resource, Long id, Long userId) {
        log.warn("Ownership check denied: resource={}, resourceId={}, userId={}",
                resource, id, userId);
        return notFound(resource, id);
    }
}
