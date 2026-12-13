/*
 * MagicCarpet - one-shot fall-damage protection for riders whose flight was revoked mid-air.
 * Copyright (C) 2026 Carmelo Santana
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file at the project root for the full license text.
 */
package org.xpfarm.magiccarpet.session;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks players who were taken off their carpet by the server rather than by their own
 * choice or by running out of fuel (permission revoked, flew into a denied world or region),
 * so the fall that follows does not hurt them. Each grant is consumed by the first fall-damage
 * event, cleared once the player is seen on the ground, and expires after a fixed number of
 * ticks regardless, so it can never shield an unrelated later fall. No Bukkit dependency.
 */
public final class FallProtection {

    private final Map<UUID, Long> expiresAtTick = new ConcurrentHashMap<>();

    /** Protects {@code id}'s next fall until {@code nowTick + durationTicks}. */
    public void grant(UUID id, long nowTick, int durationTicks) {
        expiresAtTick.put(id, nowTick + Math.max(1, durationTicks));
    }

    /**
     * Uses up {@code id}'s protection. Returns {@code true} when a grant existed and had not
     * expired at {@code nowTick}; the grant is removed either way.
     */
    public boolean consume(UUID id, long nowTick) {
        Long expiry = expiresAtTick.remove(id);
        return expiry != null && nowTick <= expiry;
    }

    /** Whether {@code id} currently holds an unexpired grant. */
    public boolean isProtected(UUID id, long nowTick) {
        Long expiry = expiresAtTick.get(id);
        return expiry != null && nowTick <= expiry;
    }

    /** Drops {@code id}'s grant, if any (landed safely, quit). */
    public void clear(UUID id) {
        expiresAtTick.remove(id);
    }

    /** Drops every grant that expired before {@code nowTick}. */
    public void expire(long nowTick) {
        for (Iterator<Long> it = expiresAtTick.values().iterator(); it.hasNext(); ) {
            if (nowTick > it.next()) {
                it.remove();
            }
        }
    }

    /** Live view of the protected player ids, for the tick loop's grounded check. */
    public Iterable<UUID> ids() {
        return expiresAtTick.keySet();
    }

    public boolean isEmpty() {
        return expiresAtTick.isEmpty();
    }
}
