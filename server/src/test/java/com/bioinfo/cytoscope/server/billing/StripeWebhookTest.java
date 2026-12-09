package com.bioinfo.cytoscope.server.billing;

import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.deliver;
import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.event;
import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.fakeStripe;
import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.service;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bioinfo.cytoscope.server.HttpError;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A forged, altered, stale or replayed Stripe webhook must not change any balance. */
class StripeWebhookTest {

    private static final String SECRET = "whsec_test_signing_secret";
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @TempDir
    Path temp;

    private BillingService billing;
    private String code;
    private byte[] paid;

    @BeforeEach
    void startACheckout() throws IOException {
        billing = service(new CreditBook(), fakeStripe());
        code = billing.startCheckout("price_x", "lab@example.com", "https://ok",
                "https://cancel").accessCode();
        paid = event("evt_paid", "checkout.session.completed", checkoutSession())
                .getBytes(StandardCharsets.UTF_8);
    }

    private String checkoutSession() {
        return "{\"client_reference_id\":\"" + code + "\",\"payment_status\":\"paid\","
                + "\"customer\":\"cus_1\",\"subscription\":\"sub_1\","
                + "\"metadata\":{\"price_id\":\"price_x\"}}";
    }

    private void assertRefused(int status, byte[] body, String header) {
        HttpError error = assertThrows(HttpError.class,
                () -> billing.handleStripeWebhook(body, header));
        assertEquals(status, error.status());
        assertEquals(0, billing.balance(code).credits());
        assertEquals(1, billing.book().size());
    }

    @Test
    void grantsCreditsForAnEventStripeSigned() throws IOException {
        Map<String, Object> result = billing.handleStripeWebhook(paid,
                StripeSignature.header(SECRET, NOW.getEpochSecond(), paid));
        assertEquals(true, result.get("granted"));
        assertEquals(500, billing.balance(code).credits());
    }

    @Test
    void refusesAnEventWithoutASignature() {
        assertRefused(400, paid, null);
        assertRefused(400, paid, "");
    }

    @Test
    void refusesAnEventSignedWithAnotherSecret() {
        assertRefused(400, paid,
                StripeSignature.header("whsec_guessed", NOW.getEpochSecond(), paid));
    }

    @Test
    void refusesAnEventWhosePayloadWasAltered() {
        String header = StripeSignature.header(SECRET, NOW.getEpochSecond(),
                event("evt_paid", "invoice.paid", "{}").getBytes(StandardCharsets.UTF_8));
        assertRefused(400, paid, header);
        // One added space is enough: the body is checked byte for byte.
        byte[] spaced = (new String(paid, StandardCharsets.UTF_8) + " ")
                .getBytes(StandardCharsets.UTF_8);
        assertRefused(400, spaced, StripeSignature.header(SECRET, NOW.getEpochSecond(), paid));
    }

    @Test
    void refusesAnEventSignedTooLongAgo() {
        long stale = NOW.getEpochSecond() - StripeSignature.TOLERANCE.toSeconds() - 1;
        assertRefused(400, paid, StripeSignature.header(SECRET, stale, paid));
    }

    @Test
    void refusesEveryEventWhenTheSecretIsNotConfigured() {
        billing = new BillingService(new CreditBook(), fakeStripe());
        code = billing.book().createPending("lab@example.com").accessCode();
        paid = event("evt_paid", "checkout.session.completed", checkoutSession())
                .getBytes(StandardCharsets.UTF_8);
        assertRefused(503, paid, StripeSignature.header(SECRET, Instant.now().getEpochSecond(),
                paid));
        assertRefused(503, paid, null);
    }

    @Test
    void refusesASignedEventThatIsMalformed() {
        byte[] notJson = "{\"id\":".getBytes(StandardCharsets.UTF_8);
        assertRefused(400, notJson,
                StripeSignature.header(SECRET, NOW.getEpochSecond(), notJson));
        byte[] noId = ("{\"type\":\"checkout.session.completed\",\"data\":{\"object\":"
                + checkoutSession() + "}}").getBytes(StandardCharsets.UTF_8);
        assertRefused(400, noId, StripeSignature.header(SECRET, NOW.getEpochSecond(), noId));
    }

    @Test
    void appliesAReplayedEventOnlyOnce() throws IOException {
        assertEquals(true, deliver(billing, new String(paid, StandardCharsets.UTF_8))
                .get("granted"));
        billing.book().debit(code, 120);
        assertEquals(380, billing.balance(code).credits());

        // The same delivery again, then a redelivery that Stripe signs afresh.
        Map<String, Object> replayed = deliver(billing, new String(paid, StandardCharsets.UTF_8));
        assertEquals(true, replayed.get("duplicate"));
        assertEquals("evt_paid", replayed.get("eventId"));
        Map<String, Object> resent = billing.handleStripeWebhook(paid,
                StripeSignature.header(SECRET, NOW.getEpochSecond() + 60, paid));
        assertEquals(true, resent.get("duplicate"));
        assertEquals(380, billing.balance(code).credits());

        // A cancellation replayed after a renewal does not switch the account off again.
        String deleted = event("evt_deleted", "customer.subscription.deleted",
                "{\"id\":\"sub_1\"}");
        assertEquals(true, deliver(billing, deleted).get("deactivated"));
        String renewal = event("evt_renewal", "invoice.paid", "{\"subscription\":\"sub_1\","
                + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\"}}]}}");
        assertEquals(true, deliver(billing, renewal).get("renewed"));
        assertEquals(true, deliver(billing, deleted).get("duplicate"));
        assertTrue(billing.balance(code).active());
        billing.book().debit(code, 1);
        assertEquals(true, deliver(billing, renewal).get("duplicate"));
        assertEquals(499, billing.balance(code).credits());
    }

    @Test
    void retriesAnEventThatFailedTheFirstTime() throws IOException {
        boolean[] stripeDown = {true};
        billing = service(new CreditBook(), new StripeClient() {
            @Override
            public String createCheckoutSession(String priceId, String accessCode,
                                                String customerEmail, String successUrl,
                                                String cancelUrl) {
                return "https://checkout.test/" + accessCode;
            }

            @Override
            public Map<String, String> priceMetadata(String priceId) throws IOException {
                if (stripeDown[0]) {
                    throw new IOException("Stripe is unreachable");
                }
                return Map.of("credits_monthly", "500");
            }
        });
        code = billing.book().createPending("lab@example.com").accessCode();
        String json = event("evt_paid", "checkout.session.completed", checkoutSession());
        assertThrows(IOException.class, () -> deliver(billing, json));
        assertEquals(0, billing.balance(code).credits());

        stripeDown[0] = false;
        assertEquals(true, deliver(billing, json).get("granted"));
        assertEquals(500, billing.balance(code).credits());
    }

    @Test
    void remembersTheAppliedEventsAcrossRestarts() throws IOException {
        Path file = temp.resolve("state").resolve(BillingService.EVENTS_FILE);
        CreditBook book = new CreditBook();
        billing = service(book, fakeStripe(), new ProcessedEvents(file, CLOCK));
        code = book.createPending("lab@example.com").accessCode();
        String json = event("evt_paid", "checkout.session.completed", checkoutSession());
        assertEquals(true, deliver(billing, json).get("granted"));
        book.debit(code, 200);

        BillingService restarted = service(book, fakeStripe(), new ProcessedEvents(file, CLOCK));
        assertEquals(true, deliver(restarted, json).get("duplicate"));
        assertEquals(300, book.find(code).orElseThrow().credits());
    }

    @Test
    void forgetsTheEventsStripeCanNoLongerResend() throws IOException {
        Path file = temp.resolve(BillingService.EVENTS_FILE);
        ProcessedEvents old = new ProcessedEvents(file, CLOCK);
        old.add("evt_old");
        old.add("evt_recent");
        assertTrue(old.contains("evt_old"));

        Clock later = Clock.offset(CLOCK, ProcessedEvents.RETENTION);
        ProcessedEvents kept = new ProcessedEvents(file, later);
        kept.add("evt_today");
        assertTrue(kept.contains("evt_old"));
        ProcessedEvents pruned = new ProcessedEvents(file, Clock.offset(later,
                Duration.ofSeconds(1)));
        pruned.add("evt_tomorrow");
        assertFalse(pruned.contains("evt_old"));
        assertFalse(pruned.contains("evt_recent"));
        assertTrue(pruned.contains("evt_today"));
        assertTrue(new ProcessedEvents(file, CLOCK).contains("evt_tomorrow"));
        assertFalse(new ProcessedEvents(null, CLOCK).contains("evt_tomorrow"));

        Files.writeString(file, "not json");
        assertThrows(UncheckedIOException.class, () -> new ProcessedEvents(file, CLOCK));
        Path blocked = temp.resolve("blocked");
        Files.writeString(blocked, "a file, not a directory");
        ProcessedEvents unwritable = new ProcessedEvents(blocked.resolve("events.json"), CLOCK);
        assertThrows(UncheckedIOException.class, () -> unwritable.add("evt_1"));
    }
}
