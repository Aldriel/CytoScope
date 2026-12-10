package com.bioinfo.cytoscope.server.billing;

import com.bioinfo.cytoscope.server.HttpError;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks that a webhook really comes from Stripe: the {@code Stripe-Signature} header carries a
 * timestamp and an HMAC-SHA256 of {@code timestamp.body}, keyed with the signing secret of the
 * webhook endpoint. Without a secret every webhook is refused.
 */
public final class StripeSignature {

    /** Name of the HTTP header Stripe signs its webhooks with. */
    public static final String HEADER = "Stripe-Signature";

    /** Largest accepted distance between the signed timestamp and the clock of the server. */
    public static final Duration TOLERANCE = Duration.ofMinutes(5);

    private static final Logger LOG = Logger.getLogger(StripeSignature.class.getName());
    private static final String ALGORITHM = "HmacSHA256";
    private static final String REJECTED = "Invalid Stripe signature";

    private final byte[] secret;
    private final Clock clock;

    /**
     * Creates the check.
     *
     * @param secret signing secret of the webhook endpoint ({@code whsec_...}); null or blank
     *     when it is not configured, in which case every webhook is refused
     * @param clock time source for the tolerance on the signed timestamp
     */
    public StripeSignature(String secret, Clock clock) {
        this.secret = secret == null ? new byte[0]
                : secret.strip().getBytes(StandardCharsets.UTF_8);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Tells whether a signing secret is configured.
     *
     * @return false when every webhook is refused
     */
    public boolean configured() {
        return secret.length > 0;
    }

    /**
     * Refuses a webhook that Stripe did not sign with the configured secret, or signed more than
     * {@link #TOLERANCE} away from now.
     *
     * @param header value of the {@code Stripe-Signature} header; may be null or blank
     * @param payload request body, exactly as received
     * @throws HttpError 503 when no secret is configured, 400 when the signature is missing,
     *     malformed, wrong or too old
     */
    public void verify(String header, byte[] payload) {
        if (!configured()) {
            LOG.warning("Stripe webhook refused: STRIPE_WEBHOOK_SECRET is not set");
            throw new HttpError(503, "Stripe webhook signing secret is not configured");
        }
        String timestamp = "";
        List<String> candidates = new ArrayList<>();
        for (String part : header == null ? new String[0] : header.split(",")) {
            int eq = part.indexOf('=');
            String key = eq < 0 ? "" : part.substring(0, eq).strip();
            if (key.equals("t")) {
                timestamp = part.substring(eq + 1).strip();
            } else if (key.equals("v1")) {
                candidates.add(part.substring(eq + 1).strip());
            }
        }
        if (timestamp.isEmpty() || candidates.isEmpty()) {
            throw reject("header missing or incomplete");
        }
        long signedAt;
        try {
            signedAt = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw reject("timestamp is not a number");
        }
        byte[] expected = hex(secret, timestamp, payload).getBytes(StandardCharsets.US_ASCII);
        boolean matches = false;
        for (String candidate : candidates) {
            // No early exit: MessageDigest.isEqual compares in constant time.
            matches |= MessageDigest.isEqual(expected,
                    candidate.getBytes(StandardCharsets.US_ASCII));
        }
        if (!matches) {
            throw reject("signature does not match");
        }
        if (Math.abs(clock.instant().getEpochSecond() - signedAt) > TOLERANCE.toSeconds()) {
            throw reject("timestamp outside the tolerance");
        }
    }

    /**
     * Builds the header Stripe would send for a payload, as needed to exercise a webhook.
     *
     * @param secret signing secret of the webhook endpoint
     * @param timestamp signing time, in seconds since the epoch
     * @param payload request body
     * @return the header value, {@code t=<timestamp>,v1=<hex signature>}
     */
    public static String header(String secret, long timestamp, byte[] payload) {
        return "t=" + timestamp + ",v1=" + hex(secret.getBytes(StandardCharsets.UTF_8),
                Long.toString(timestamp), payload);
    }

    private static String hex(byte[] key, String timestamp, byte[] payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            mac.update(timestamp.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            return HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", e);
        }
    }

    private static HttpError reject(String reason) {
        LOG.warning(() -> "Stripe webhook refused: " + reason);
        return new HttpError(400, REJECTED);
    }
}
