/*
 * MagicCarpet - tests for the one-shot fall protection granted on a server-forced dismissal.
 * Copyright (C) 2026 Carmelo Santana
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file at the project root for the full license text.
 */
package org.xpfarm.magiccarpet.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

final class FallProtectionTest {

    private final UUID rider = UUID.randomUUID();

    @Test
    void startsEmptySoTheIdleTickCanSkipIt() {
        assertTrue(new FallProtection().isEmpty());
    }

    @Test
    void grantShieldsExactlyOneFall() {
        FallProtection protection = new FallProtection();
        protection.grant(rider, 100, 600);
        assertTrue(protection.consume(rider, 150));
        assertFalse(protection.consume(rider, 160), "second fall is not shielded");
        assertTrue(protection.isEmpty());
    }

    @Test
    void expiredGrantDoesNotShield() {
        FallProtection protection = new FallProtection();
        protection.grant(rider, 100, 600);
        assertFalse(protection.consume(rider, 701));
        assertTrue(protection.isEmpty(), "consume removes even an expired grant");
    }

    @Test
    void expirePrunesOnlyStaleGrants() {
        FallProtection protection = new FallProtection();
        UUID other = UUID.randomUUID();
        protection.grant(rider, 0, 10);
        protection.grant(other, 0, 1000);
        protection.expire(11);
        assertFalse(protection.isProtected(rider, 11));
        assertTrue(protection.isProtected(other, 11));
    }

    @Test
    void clearDropsGrantOnLandingOrQuit() {
        FallProtection protection = new FallProtection();
        protection.grant(rider, 0, 600);
        protection.clear(rider);
        assertTrue(protection.isEmpty());
        assertFalse(protection.consume(rider, 1));
    }

    @Test
    void someoneNeverGrantedIsNeverShielded() {
        assertFalse(new FallProtection().consume(rider, 0));
    }
}
