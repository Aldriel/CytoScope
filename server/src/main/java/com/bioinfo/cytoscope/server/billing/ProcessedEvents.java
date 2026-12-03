package com.bioinfo.cytoscope.server.billing;

import com.bioinfo.cytoscope.server.Json;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Ids of the Stripe events already applied, so that an event delivered twice (a retry, a resend
 * from the dashboard, a replay) changes the balances only once. When a store path is set, the ids
 * survive a restart.
 */
final class ProcessedEvents {

    /**
     * How long an id is remembered. Stripe retries a delivery for three days and keeps an event
     * available for resending for thirty.
     */
    static final Duration RETENTION = Duration.ofDays(35);

    private final Map<String, Long> seen = new LinkedHashMap<>();
    private final Path store;
    private final Clock clock;

    /**
     * Creates the record of applied events.
     *
     * @param store JSON file of event ids; null for memory only
     * @param clock time source used to forget the old ids
     */
    ProcessedEvents(Path store, Clock clock) {
        this.store = store;
        this.clock = Objects.requireNonNull(clock, "clock");
        if (store != null && Files.isRegularFile(store)) {
            try {
                seen.putAll(Json.mapper().readValue(store.toFile(),
                        new TypeReference<LinkedHashMap<String, Long>>() {}));
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot load Stripe event ids from " + store, e);
            }
        }
    }

    /**
     * Tells whether an event was already applied.
     *
     * @param eventId Stripe event id
     * @return true when {@link #add} was called with this id
     */
    synchronized boolean contains(String eventId) {
        return seen.containsKey(eventId);
    }

    /**
     * Remembers an applied event, and forgets those older than {@link #RETENTION}.
     *
     * @param eventId Stripe event id
     */
    synchronized void add(String eventId) {
        long now = clock.instant().getEpochSecond();
        seen.values().removeIf(appliedAt -> now - appliedAt > RETENTION.toSeconds());
        seen.put(eventId, now);
        if (store == null) {
            return;
        }
        try {
            Path parent = store.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = store.resolveSibling(store.getFileName() + ".tmp");
            Json.mapper().writeValue(temp.toFile(), seen);
            try {
                Files.move(temp, store, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(temp, store, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot save Stripe event ids to " + store, e);
        }
    }
}
