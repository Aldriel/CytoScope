package com.bioinfo.cytoscope.server.billing;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bioinfo.cytoscope.server.HttpError;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class StripeSignatureTest {

    private static final String SECRET = "whsec_test_signing_secret";
    private static final long NOW = Instant.parse("2026-12-03T12:00:00Z").getEpochSecond();
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC);
    private static final byte[] BODY =
            "{\"id\":\"evt_1\",\"type\":\"invoice.paid\"}".getBytes(StandardCharsets.UTF_8);

    private final StripeSignature signature = new StripeSignature(SECRET, CLOCK);

    private void assertRejected(String header, byte[] payload) {
        HttpError error = assertThrows(HttpError.class, () -> signature.verify(header, payload));
        assertEquals(400, error.status());
        assertEquals("Invalid Stripe signature", error.getMessage());
    }

    @Test
    void signsTheTimestampADotAndThePayloadWithHmacSha256() {
        // Reference value from OpenSSL:
        //   printf '%s' '1614556800.{"id":"evt_test","type":"invoice.paid"}' \
        //     | openssl dgst -sha256 -hmac whsec_test
        byte[] payload = "{\"id\":\"evt_test\",\"type\":\"invoice.paid\"}"
                .getBytes(StandardCharsets.UTF_8);
        String header = "t=1614556800,"
                + "v1=a5e73be6971cfce27b46f996ace1e650c30b9bfcdb2fdb7b22a5b549708fd734";
        assertEquals(header, StripeSignature.header("whsec_test", 1614556800L, payload));
        StripeSignature then = new StripeSignature("whsec_test",
                Clock.fixed(Instant.ofEpochSecond(1614556800L), ZoneOffset.UTC));
        assertDoesNotThrow(() -> then.verify(header, payload));
    }

    @Test
    void acceptsAPayloadSignedWithTheSecret() {
        assertTrue(signature.configured());
        assertDoesNotThrow(() -> signature.verify(StripeSignature.header(SECRET, NOW, BODY),
                BODY));
        // Stripe also sends older schemes, and two v1 signatures while a secret is rolled.
        String valid = StripeSignature.header(SECRET, NOW, BODY);
        String v1 = valid.substring(valid.indexOf("v1="));
        assertDoesNotThrow(() -> signature.verify(
                "t=" + NOW + ", v0=abc, v1=" + "0".repeat(64) + ", " + v1 + ",junk", BODY));
    }

    @Test
    void acceptsATimestampWithinFiveMinutesOnly() {
        long limit = StripeSignature.TOLERANCE.toSeconds();
        assertEquals(300, limit);
        assertDoesNotThrow(() -> signature.verify(
                StripeSignature.header(SECRET, NOW - limit, BODY), BODY));
        assertDoesNotThrow(() -> signature.verify(
                StripeSignature.header(SECRET, NOW + limit, BODY), BODY));
        assertRejected(StripeSignature.header(SECRET, NOW - limit - 1, BODY), BODY);
        assertRejected(StripeSignature.header(SECRET, NOW + limit + 1, BODY), BODY);
    }

    @Test
    void rejectsAMissingOrMalformedHeader() {
        String valid = StripeSignature.header(SECRET, NOW, BODY);
        assertRejected(null, BODY);
        assertRejected("", BODY);
        assertRejected("  ", BODY);
        assertRejected("garbage", BODY);
        assertRejected("t=" + NOW, BODY);
        assertRejected(valid.substring(valid.indexOf("v1=")), BODY);
        assertRejected(valid.replace("t=" + NOW, "t=soon"), BODY);
        assertRejected(valid.replace("v1=", "v0="), BODY);
    }

    @Test
    void rejectsAnotherSecretAnAlteredPayloadOrAnAlteredTimestamp() {
        String valid = StripeSignature.header(SECRET, NOW, BODY);
        assertRejected(StripeSignature.header("whsec_another_secret", NOW, BODY), BODY);
        byte[] altered = new String(BODY, StandardCharsets.UTF_8).replace("evt_1", "evt_2")
                .getBytes(StandardCharsets.UTF_8);
        assertRejected(valid, altered);
        assertRejected(valid, new byte[0]);
        assertRejected(valid.replace("t=" + NOW, "t=" + (NOW + 1)), BODY);
        assertRejected(valid.substring(0, valid.length() - 1), BODY);
        assertRejected(valid.toUpperCase().replace("T=", "t=").replace("V1=", "v1="), BODY);
    }

    @Test
    void refusesEverythingWithoutASecret() {
        for (String missing : new String[] {null, "", "   "}) {
            StripeSignature unset = new StripeSignature(missing, CLOCK);
            assertFalse(unset.configured());
            HttpError error = assertThrows(HttpError.class,
                    () -> unset.verify(StripeSignature.header(SECRET, NOW, BODY), BODY));
            assertEquals(503, error.status());
            assertEquals(503, assertThrows(HttpError.class, () -> unset.verify(null, BODY))
                    .status());
        }
    }
}
