package com.bioinfo.cytoscope.server.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bioinfo.cytoscope.experiment.Experiment;
import com.bioinfo.cytoscope.fcs.Channel;
import com.bioinfo.cytoscope.fcs.FcsSample;
import com.bioinfo.cytoscope.server.HttpError;
import com.bioinfo.cytoscope.server.Json;
import com.bioinfo.cytoscope.server.workspace.WorkspaceRegistry;
import com.bioinfo.cytoscope.service.Example;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BillingServiceTest {

    private static final String SECRET = "whsec_test_signing_secret";
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @TempDir
    Path temp;

    @Test
    void allowsFiveTrialUploadsThenRequiresCredits() {
        BillingService billing = new BillingService(new CreditBook(), StripeClient.disabled());
        var workspace = new WorkspaceRegistry().create(null, "en",
                Experiment.empty("All events"), Map.of());
        FcsSample sample = tube(100_000);
        for (int i = 0; i < CreditMeter.FREE_TRIAL_FILES; i++) {
            billing.authorizeUpload(workspace, sample, "");
        }
        HttpError blocked = assertThrows(HttpError.class,
                () -> billing.authorizeUpload(workspace, sample, ""));
        assertEquals(402, blocked.status());

        AccessAccount account = billing.book().grant(null, "a@b.c", 5, "individual", "basic",
                "", "");
        billing.authorizeUpload(workspace, sample, account.accessCode());
        assertEquals(4, billing.balance(account.accessCode()).credits());
        assertEquals(404, assertThrows(HttpError.class, () -> billing.balance("MISSING"))
                .status());
    }

    @Test
    void ignoresUploadsOnExampleWorkspaces() {
        BillingService billing = new BillingService(new CreditBook(), StripeClient.disabled());
        var workspace = new WorkspaceRegistry().create(Example.CADMIUM, "en",
                Experiment.empty("All events"), Map.of());
        for (int i = 0; i < 20; i++) {
            billing.authorizeUpload(workspace, tube(1), "");
        }
    }

    @Test
    void grantsCreditsFromCheckoutAndInvoiceWebhooks() throws IOException {
        CreditBook book = new CreditBook();
        BillingService billing = service(book, fakeStripe());
        assertThrows(IllegalArgumentException.class,
                () -> billing.startCheckout("", "a@b.c", "https://ok", "https://no"));
        assertThrows(IllegalStateException.class,
                () -> service(book, StripeClient.disabled())
                        .startCheckout("price_x", "a@b.c", "https://ok", "https://no"));

        BillingService.CheckoutStart started = billing.startCheckout("price_x", "lab@example.com",
                "https://ok", "https://cancel");
        assertTrue(started.checkoutUrl().contains(started.accessCode()));

        Map<String, Object> granted = deliver(billing, """
                {"id":"evt_1","type":"checkout.session.completed","data":{"object":{
                  "client_reference_id":"%s",
                  "payment_status":"paid",
                  "customer_email":"lab@example.com",
                  "customer":"cus_1",
                  "subscription":"sub_1",
                  "metadata":{"price_id":"price_x"}
                }}}
                """.formatted(started.accessCode()));
        assertEquals(true, granted.get("granted"));
        assertEquals(500, billing.balance(started.accessCode()).credits());

        Map<String, Object> renewed = deliver(billing,
                "{\"id\":\"evt_2\",\"type\":\"invoice.paid\",\"data\":{\"object\":{"
                        + "\"subscription\":\"sub_1\",\"customer\":\"cus_1\","
                        + "\"customer_email\":\"lab@example.com\","
                        + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\","
                        + "\"metadata\":{\"credits_monthly\":\"750\",\"plan\":\"individual\","
                        + "\"level\":\"premium\"}}}]}}}}");
        assertEquals(true, renewed.get("renewed"));
        assertEquals(750, billing.balance(started.accessCode()).credits());

        assertEquals("invoice.paid-without-lines", deliver(billing,
                "{\"id\":\"evt_3\",\"type\":\"invoice.paid\","
                        + "\"data\":{\"object\":{\"lines\":{\"data\":[]}}}}")
                .get("ignored"));
        assertEquals("invoice.paid-without-credits", deliver(billing,
                "{\"id\":\"evt_4\",\"type\":\"invoice.paid\",\"data\":{\"object\":{"
                        + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\","
                        + "\"metadata\":{}}}]}}}}").get("ignored"));
        assertEquals("invoice.paid-without-credits", deliver(billing,
                "{\"id\":\"evt_4b\",\"type\":\"invoice.paid\",\"data\":{\"object\":{"
                        + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\","
                        + "\"metadata\":{\"credits_monthly\":\"nope\"}}}]}}}}")
                .get("ignored"));

        deliver(billing, """
                {"id":"evt_5","type":"customer.subscription.deleted",
                 "data":{"object":{"id":"sub_1"}}}
                """);
        assertFalse(billing.balance(started.accessCode()).active());
        assertEquals("unknown-subscription", deliver(billing,
                "{\"id\":\"evt_6\",\"type\":\"customer.subscription.deleted\","
                        + "\"data\":{\"object\":{\"id\":\"x\"}}}")
                .get("ignored"));
        assertEquals("other", deliver(billing,
                "{\"type\":\"other\",\"data\":{\"object\":{}}}").get("ignored"));
        assertEquals("unknown", deliver(billing, "{}").get("ignored"));
    }

    @Test
    void checkoutWithoutCreditsMetadataFails() throws IOException {
        BillingService billing = service(new CreditBook(), new StripeClient() {
            @Override
            public String createCheckoutSession(String priceId, String accessCode,
                                                String customerEmail, String successUrl,
                                                String cancelUrl) {
                return "https://checkout.test/" + accessCode;
            }

            @Override
            public Map<String, String> priceMetadata(String priceId) {
                return Map.of();
            }
        });
        BillingService.CheckoutStart started = billing.startCheckout("price_x", "",
                "https://ok", "https://cancel");
        HttpError error = assertThrows(HttpError.class, () -> deliver(billing, """
                {"id":"evt_1","type":"checkout.session.completed","data":{"object":{
                  "client_reference_id":"%s",
                  "payment_status":"paid",
                  "metadata":{}
                }}}
                """.formatted(started.accessCode())));
        assertEquals(400, error.status());
    }

    @Test
    void stripeClientHelpers() throws IOException {
        assertTrue(StripeClient.fromSecret(null).isEmpty());
        assertTrue(StripeClient.fromSecret(" ").isEmpty());
        assertTrue(StripeClient.fromSecret("sk_test_x").isPresent());
        Exception disabled = assertThrows(Exception.class,
                () -> StripeClient.disabled().createCheckoutSession("p", "c", "", "s", "n"));
        assertTrue(disabled instanceof IllegalStateException);
        assertEquals(Map.of(), StripeClient.disabled().priceMetadata("p"));
    }

    @Test
    void accessAccountRejectsBlankCodes() {
        assertThrows(IllegalArgumentException.class,
                () -> new AccessAccount(" ", "", 0, 0, "", "", "", "", true));
        assertThrows(IllegalArgumentException.class,
                () -> new AccessAccount("ABC", "", -1, 0, "", "", "", "", true));
        assertThrows(IllegalArgumentException.class,
                () -> new AccessAccount("ABC", "", 0, -1, "", "", "", "", true));
        AccessAccount account = new AccessAccount("ABC", null, 1, 1, null, null, null, null, true);
        assertEquals("", account.email());
        assertEquals(0, account.withCredits(0).credits());
        assertFalse(account.deactivated().active());
    }

    @Test
    void buildsFromEnvironmentWithoutStripeKey() {
        BillingService service = BillingService.fromEnvironment();
        assertEquals(0, service.book().size());
    }

    @Test
    void readsItsSettingsAndKeepsTheAppliedEventsNextToTheCredits() throws IOException {
        Path credits = temp.resolve("credits.json");
        Map<String, String> settings = new HashMap<>();
        settings.put("STRIPE_SECRET_KEY", "sk_test_x");
        settings.put("CYTOSCOPE_CREDITS_FILE", " " + credits + " ");

        // A Stripe key without the signing secret: the service starts, and refuses the webhooks.
        BillingService unsigned = BillingService.fromSettings(settings::get);
        byte[] body = INVOICE_FOR_A_NEW_SUBSCRIPTION.getBytes(StandardCharsets.UTF_8);
        String header = StripeSignature.header(SECRET, Instant.now().getEpochSecond(), body);
        assertEquals(503, assertThrows(HttpError.class,
                () -> unsigned.handleStripeWebhook(body, header)).status());
        assertEquals(0, unsigned.book().size());

        settings.put("STRIPE_WEBHOOK_SECRET", " " + SECRET + "\n");
        BillingService signed = BillingService.fromSettings(settings::get);
        assertEquals(true, signed.handleStripeWebhook(body, header).get("renewed"));
        assertEquals(credits, signed.book().store().orElseThrow());
        assertTrue(Files.isRegularFile(temp.resolve(BillingService.EVENTS_FILE)));

        // After a restart the event is still known, and the balance is not granted again.
        BillingService restarted = BillingService.fromSettings(settings::get);
        assertEquals(true, restarted.handleStripeWebhook(body, header).get("duplicate"));
        assertEquals(1, restarted.book().size());

        settings.put("CYTOSCOPE_CREDITS_FILE", " ");
        assertTrue(BillingService.fromSettings(settings::get).book().store().isEmpty());
    }

    @Test
    void sellsOnlyThePricesOfTheCatalog() {
        BillingService billing = service(new CreditBook(), fakeStripe());
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> billing.startCheckout("price_other", "", "https://ok", "https://no"));
        assertEquals("Unknown price", unknown.getMessage());
        assertEquals(0, billing.book().size());
    }

    @Test
    void startsPlanCheckoutInTheCurrencyOfTheSite() throws IOException {
        BillingService billing = service(new CreditBook(), fakeStripe());
        BillingService.CheckoutStart cad = billing.startCheckoutForPlan("individual", "basic",
                "monthly", false, "", "https://ok", "https://no");
        assertTrue(cad.checkoutUrl().contains(cad.accessCode()));
        BillingService.CheckoutStart usd = billing.startCheckoutForPlan("individual", "basic",
                "monthly", false, "", "https://ok", "https://no", "usd");
        assertTrue(usd.checkoutUrl().contains(usd.accessCode()));
        assertEquals(2, billing.book().size());

        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> billing.startCheckoutForPlan("individual", "basic", "monthly", false, "",
                        "https://ok", "https://no", "jpy"));
        assertEquals("Unknown price jpy_individual_basic_monthly_standard",
                unknown.getMessage());
        assertEquals(2, billing.book().size());
    }

    @Test
    void grantsNothingForACheckoutThatIsNotPaidYet() throws IOException {
        BillingService billing = service(new CreditBook(), fakeStripe());
        BillingService.CheckoutStart started = billing.startCheckout("price_x", "",
                "https://ok", "https://cancel");
        String session = "{\"client_reference_id\":\"" + started.accessCode() + "\","
                + "\"payment_status\":\"%s\",\"subscription\":\"sub_1\","
                + "\"metadata\":{\"price_id\":\"price_x\"}}";

        assertEquals("checkout-not-paid", deliver(billing, event("evt_1",
                "checkout.session.completed", session.formatted("unpaid"))).get("ignored"));
        assertEquals("checkout-not-paid", deliver(billing, event("evt_2",
                "checkout.session.completed", "{\"client_reference_id\":\""
                        + started.accessCode() + "\",\"metadata\":{\"price_id\":\"price_x\"}}"))
                .get("ignored"));
        assertEquals(0, billing.balance(started.accessCode()).credits());

        assertEquals(true, deliver(billing, event("evt_3",
                "checkout.session.async_payment_succeeded", session.formatted("paid")))
                .get("granted"));
        assertEquals(500, billing.balance(started.accessCode()).credits());

        // A first period that costs nothing (trial, full discount) is settled as well.
        billing.book().debit(started.accessCode(), 100);
        assertEquals(true, deliver(billing, event("evt_4", "checkout.session.completed",
                session.formatted("no_payment_required"))).get("granted"));
        assertEquals(500, billing.balance(started.accessCode()).credits());
    }

    @Test
    void checkoutCanMintAccessCodeWhenWebhookOmitsIt() throws IOException {
        BillingService billing = service(new CreditBook(), fakeStripe());
        Map<String, Object> granted = deliver(billing,
                "{\"id\":\"evt_1\",\"type\":\"checkout.session.completed\","
                        + "\"data\":{\"object\":{\"payment_status\":\"paid\","
                        + "\"customer_details\":{\"email\":\"new@lab.com\"},"
                        + "\"customer\":\"cus_9\",\"subscription\":\"sub_9\","
                        + "\"metadata\":{\"credits_monthly\":\"2000\",\"plan\":\"group\","
                        + "\"level\":\"basic\"}}}}");
        assertEquals(true, granted.get("granted"));
        String code = granted.get("accessCode").toString();
        assertEquals(2000, billing.balance(code).credits());
        assertEquals("group", billing.balance(code).plan());

        Map<String, Object> fromPriceId = deliver(billing,
                "{\"id\":\"evt_2\",\"type\":\"checkout.session.completed\","
                        + "\"data\":{\"object\":{\"payment_status\":\"paid\","
                        + "\"metadata\":{\"priceId\":\"price_x\",\"access_code\":\"\"},"
                        + "\"customer_email\":\"solo@lab.com\"}}}");
        assertEquals(500, fromPriceId.get("credits"));

        Map<String, Object> invoiceNew = deliver(billing,
                "{\"id\":\"evt_3\",\"type\":\"invoice.paid\",\"data\":{\"object\":{"
                        + "\"subscription\":\"sub_new\",\"customer\":\"cus_new\","
                        + "\"customer_email\":\"renew@lab.com\","
                        + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\"}}]}}}}");
        assertEquals(true, invoiceNew.get("renewed"));
        assertEquals(500, billing.balance(invoiceNew.get("accessCode").toString()).credits());

        Map<String, Object> unnamed = deliver(billing,
                "{\"id\":\"evt_4c\",\"type\":\"invoice.paid\",\"data\":{\"object\":{"
                        + "\"customer_email\":\"fresh@lab.com\","
                        + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\","
                        + "\"metadata\":{\"credits_monthly\":\"500\"}}}]}}}}");
        assertEquals(true, unnamed.get("renewed"));
        assertEquals(500, billing.balance(unnamed.get("accessCode").toString()).credits());
    }

    @Test
    void blankAccessCodeUsesTheFreeTrial() {
        BillingService billing = new BillingService(new CreditBook(), StripeClient.disabled());
        var workspace = new WorkspaceRegistry().create(null, "en",
                Experiment.empty("All events"), Map.of());
        billing.authorizeUpload(workspace, tube(1), "  ");
    }

    private static final String INVOICE_FOR_A_NEW_SUBSCRIPTION =
            "{\"id\":\"evt_invoice_new\",\"type\":\"invoice.paid\",\"data\":{\"object\":{"
                    + "\"subscription\":\"sub_new\",\"customer\":\"cus_new\","
                    + "\"customer_email\":\"renew@lab.com\","
                    + "\"lines\":{\"data\":[{\"price\":{\"id\":\"price_x\","
                    + "\"metadata\":{\"credits_monthly\":\"500\"}}}]}}}}";

    /**
     * A service whose catalog sells {@code price_x}, and {@code price_usd} in USD, with a fixed
     * clock and signing secret.
     */
    static BillingService service(CreditBook book, StripeClient stripe) {
        return service(book, stripe, new ProcessedEvents(null, CLOCK));
    }

    static BillingService service(CreditBook book, StripeClient stripe, ProcessedEvents events) {
        try {
            PriceCatalog catalog = new PriceCatalog(Json.mapper().readTree(
                    "{\"prices\":{\"individual_basic_monthly_standard\":\"price_x\"},"
                            + "\"currencies\":{\"usd\":"
                            + "{\"individual_basic_monthly_standard\":\"price_usd\"}}}"));
            return new BillingService(book, stripe, catalog, new StripeSignature(SECRET, CLOCK),
                    events);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Delivers an event the way Stripe does: signed now with the secret of the endpoint. */
    static Map<String, Object> deliver(BillingService billing, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        return billing.handleStripeWebhook(body,
                StripeSignature.header(SECRET, NOW.getEpochSecond(), body));
    }

    static String event(String id, String type, String object) {
        return "{\"id\":\"" + id + "\",\"type\":\"" + type + "\",\"data\":{\"object\":"
                + object + "}}";
    }

    static StripeClient fakeStripe() {
        return new StripeClient() {
            @Override
            public String createCheckoutSession(String priceId, String accessCode,
                                                String customerEmail, String successUrl,
                                                String cancelUrl) {
                return "https://checkout.test/" + accessCode;
            }

            @Override
            public Map<String, String> priceMetadata(String priceId) {
                return Map.of("credits_monthly", "500", "plan", "individual", "level", "basic");
            }
        };
    }

    private static FcsSample tube(int events) {
        float[] values = new float[events];
        return new FcsSample("t", Map.of("$TOT", Integer.toString(events)),
                List.of(new Channel("FSC-A", "", 262144)), new float[][] {values});
    }
}
