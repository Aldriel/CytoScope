package com.bioinfo.cytoscope.server.billing;

import com.bioinfo.cytoscope.fcs.FcsSample;
import com.bioinfo.cytoscope.server.HttpError;
import com.bioinfo.cytoscope.server.Json;
import com.bioinfo.cytoscope.server.workspace.Workspace;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;

/**
 * Credits and Stripe Checkout for CytoScope: free trial of
 * {@link CreditMeter#FREE_TRIAL_FILES} own files, then an access code with a monthly balance.
 */
public final class BillingService {

    /** Name of the file of applied Stripe event ids, kept next to the credits file. */
    static final String EVENTS_FILE = "stripe-events.json";

    private static final Logger LOG = Logger.getLogger(BillingService.class.getName());

    /** Checkout payment states for which the buyer owes nothing more for the first period. */
    private static final Set<String> SETTLED = Set.of("paid", "no_payment_required");

    private final CreditBook book;
    private final StripeClient stripe;
    private final PriceCatalog prices;
    private final StripeSignature signature;
    private final ProcessedEvents events;
    private final ReentrantLock webhooks = new ReentrantLock();
    private final ConcurrentHashMap<String, AtomicInteger> trialUploads =
            new ConcurrentHashMap<>();

    /**
     * Creates a service that refuses every Stripe webhook, for lack of a signing secret.
     *
     * @param book ledger of access codes
     * @param stripe Stripe client; may be {@link StripeClient#disabled()}
     */
    public BillingService(CreditBook book, StripeClient stripe) {
        this(book, stripe, null);
    }

    /**
     * Creates the service.
     *
     * @param book ledger of access codes
     * @param stripe Stripe client; may be {@link StripeClient#disabled()}
     * @param webhookSecret signing secret of the Stripe webhook endpoint; null or blank to
     *     refuse every webhook
     */
    public BillingService(CreditBook book, StripeClient stripe, String webhookSecret) {
        this(book, stripe, PriceCatalog.cad(),
                new StripeSignature(webhookSecret, Clock.systemUTC()),
                new ProcessedEvents(null, Clock.systemUTC()));
    }

    /**
     * Creates the service with an explicit price catalog, signature check and event record.
     *
     * @param book ledger of access codes
     * @param stripe Stripe client
     * @param prices Stripe price ids
     * @param signature check of the webhook signatures
     * @param events ids of the webhook events already applied
     */
    BillingService(CreditBook book, StripeClient stripe, PriceCatalog prices,
                   StripeSignature signature, ProcessedEvents events) {
        this.book = Objects.requireNonNull(book, "book");
        this.stripe = Objects.requireNonNull(stripe, "stripe");
        this.prices = Objects.requireNonNull(prices, "prices");
        this.signature = Objects.requireNonNull(signature, "signature");
        this.events = Objects.requireNonNull(events, "events");
    }

    /**
     * Builds a service from environment variables: {@code STRIPE_SECRET_KEY},
     * {@code STRIPE_WEBHOOK_SECRET} (without it every Stripe webhook is refused) and
     * {@code CYTOSCOPE_CREDITS_FILE}.
     *
     * @return the service
     */
    public static BillingService fromEnvironment() {
        return fromSettings(System::getenv);
    }

    /**
     * Builds a service from named settings; see {@link #fromEnvironment()}.
     *
     * @param settings returns the value of a setting, or null when it is not set
     * @return the service
     */
    static BillingService fromSettings(UnaryOperator<String> settings) {
        Optional<StripeClient> client =
                StripeClient.fromSecret(settings.apply("STRIPE_SECRET_KEY"));
        Clock clock = Clock.systemUTC();
        StripeSignature signature = new StripeSignature(settings.apply("STRIPE_WEBHOOK_SECRET"),
                clock);
        if (client.isPresent() && !signature.configured()) {
            LOG.warning("STRIPE_WEBHOOK_SECRET is not set: every Stripe webhook is refused, so "
                    + "no payment grants credits");
        }
        String creditsFile = settings.apply("CYTOSCOPE_CREDITS_FILE");
        boolean inMemory = creditsFile == null || creditsFile.isBlank();
        Path store = inMemory ? null : Path.of(creditsFile.strip());
        return new BillingService(new CreditBook(store),
                client.orElseGet(StripeClient::disabled), PriceCatalog.cad(), signature,
                new ProcessedEvents(inMemory ? null : store.resolveSibling(EVENTS_FILE), clock));
    }

    /**
     * Returns the credit book.
     *
     * @return the book
     */
    public CreditBook book() {
        return book;
    }

    /**
     * Starts Checkout for a Stripe price and returns the URL plus a new access code.
     *
     * @param priceId Stripe price id; must be one of the subscription prices of the catalog
     * @param email optional buyer email
     * @param successUrl success redirect
     * @param cancelUrl cancel redirect
     * @return access code and Checkout URL
     * @throws IllegalArgumentException if the price is not in the catalog
     * @throws IOException if Stripe fails
     */
    public CheckoutStart startCheckout(String priceId, String email, String successUrl,
                                       String cancelUrl) throws IOException {
        requireNonBlank(priceId, "priceId");
        requireNonBlank(successUrl, "successUrl");
        requireNonBlank(cancelUrl, "cancelUrl");
        if (!prices.contains(priceId)) {
            throw new IllegalArgumentException("Unknown price");
        }
        AccessAccount pending = book.createPending(email == null ? "" : email);
        String url = stripe.createCheckoutSession(priceId, pending.accessCode(), email,
                successUrl, cancelUrl);
        return new CheckoutStart(pending.accessCode(), url);
    }

    /**
     * Starts Checkout from a Metabolix plan selection.
     *
     * @param plan individual, group or unlimited
     * @param level basic, premium or ultimate
     * @param period monthly or annual
     * @param academic true for the academic tier
     * @param email optional buyer email
     * @param successUrl success redirect
     * @param cancelUrl cancel redirect
     * @return access code and Checkout URL
     * @throws IOException if Stripe fails
     */
    public CheckoutStart startCheckoutForPlan(String plan, String level, String period,
                                              boolean academic, String email, String successUrl,
                                              String cancelUrl) throws IOException {
        return startCheckoutForPlan(plan, level, period, academic, email, successUrl, cancelUrl,
                "cad");
    }

    /**
     * Starts Checkout for the plan at the site price in the given currency.
     *
     * @param plan individual, group or unlimited
     * @param level basic, premium or ultimate
     * @param period monthly or annual
     * @param academic true for the academic tier
     * @param email optional buyer email
     * @param successUrl success redirect
     * @param cancelUrl cancel redirect
     * @param currency usd, cad, eur, gbp or chf
     * @return access code and Checkout URL
     * @throws IOException if Stripe fails
     */
    public CheckoutStart startCheckoutForPlan(String plan, String level, String period,
                                              boolean academic, String email, String successUrl,
                                              String cancelUrl, String currency)
            throws IOException {
        String tier = academic ? "academic" : "standard";
        return startCheckout(prices.priceId(currency, plan, level, period, tier), email,
                successUrl, cancelUrl);
    }

    /**
     * Returns the balance for an access code.
     *
     * @param accessCode the code
     * @return the account
     * @throws HttpError 404 when unknown
     */
    public AccessAccount balance(String accessCode) {
        return book.find(accessCode)
                .orElseThrow(() -> new HttpError(404, "Unknown access code"));
    }

    /**
     * Applies a Stripe webhook (Checkout paid, invoice paid or subscription deleted), once its
     * signature is verified. An event already applied is acknowledged without any change.
     *
     * @param payload webhook body, exactly as received
     * @param signatureHeader value of the {@code Stripe-Signature} header; may be blank
     * @return a short status for the HTTP response
     * @throws HttpError 503 when no signing secret is configured, 400 when the signature is
     *     missing, wrong or too old, or when the event is malformed
     * @throws IOException if price metadata cannot be loaded
     */
    public Map<String, Object> handleStripeWebhook(byte[] payload, String signatureHeader)
            throws IOException {
        signature.verify(signatureHeader, payload);
        JsonNode root;
        try {
            root = Json.mapper().readTree(payload);
        } catch (JsonProcessingException e) {
            throw new HttpError(400, "Stripe event is not valid JSON");
        }
        String type = root.path("type").asText("");
        String eventId = root.path("id").asText("");
        JsonNode object = root.path("data").path("object");
        return switch (type) {
            case "checkout.session.completed", "checkout.session.async_payment_succeeded" ->
                    once(eventId, () -> onCheckoutCompleted(object));
            case "customer.subscription.deleted" ->
                    once(eventId, () -> onSubscriptionDeleted(object));
            case "invoice.paid" -> once(eventId, () -> onInvoicePaid(object));
            default -> Map.of("ignored", type.isEmpty() ? "unknown" : type);
        };
    }

    /** Applies an event unless its id was already applied; one event at a time. */
    private Map<String, Object> once(String eventId, EventHandler handler) throws IOException {
        if (eventId.isBlank()) {
            throw new HttpError(400, "Stripe event has no id");
        }
        webhooks.lock();
        try {
            if (events.contains(eventId)) {
                return Map.of("duplicate", true, "eventId", eventId);
            }
            Map<String, Object> result = handler.apply();
            events.add(eventId);
            return result;
        } finally {
            webhooks.unlock();
        }
    }

    /** The change an event makes to the credit book. */
    @FunctionalInterface
    private interface EventHandler {
        Map<String, Object> apply() throws IOException;
    }

    /**
     * Checks the free trial or debits credits before an FCS file is kept in a workspace.
     *
     * @param workspace the workspace
     * @param sample the file about to be stored
     * @param accessCode optional access code from the client
     * @throws HttpError 402 when the trial is spent and credits are missing
     */
    public void authorizeUpload(Workspace workspace, FcsSample sample, String accessCode) {
        if (workspace.example().isPresent()) {
            return;
        }
        int cost = CreditMeter.creditsFor(sample.eventCount());
        if (accessCode != null && !accessCode.isBlank()) {
            book.debit(accessCode, cost);
            return;
        }
        AtomicInteger used = trialUploads.computeIfAbsent(workspace.id(),
                id -> new AtomicInteger());
        int next = used.incrementAndGet();
        if (next > CreditMeter.FREE_TRIAL_FILES) {
            used.decrementAndGet();
            throw new HttpError(402, "Free trial is five files; subscribe for an access code");
        }
    }

    private Map<String, Object> onCheckoutCompleted(JsonNode session) throws IOException {
        if (!SETTLED.contains(session.path("payment_status").asText(""))) {
            // A delayed payment method: checkout.session.async_payment_succeeded follows.
            return Map.of("ignored", "checkout-not-paid");
        }
        String accessCode = firstNonBlank(
                session.path("client_reference_id").asText(""),
                session.path("metadata").path("access_code").asText(""));
        String email = session.path("customer_details").path("email").asText(
                session.path("customer_email").asText(""));
        String customerId = session.path("customer").asText("");
        String subscriptionId = session.path("subscription").asText("");
        String priceId = session.path("metadata").path("price_id").asText("");
        if (priceId.isEmpty()) {
            // Checkout line items are not always expanded; clients put price in metadata too.
            priceId = session.path("metadata").path("priceId").asText("");
        }
        int allowance = 0;
        String plan = "";
        String level = "";
        if (!priceId.isEmpty()) {
            Map<String, String> meta = stripe.priceMetadata(priceId);
            allowance = parseInt(meta.get("credits_monthly"), 0);
            plan = meta.getOrDefault("plan", "");
            level = meta.getOrDefault("level", "");
        }
        if (allowance <= 0) {
            allowance = parseInt(session.path("metadata").path("credits_monthly").asText(""), 0);
            plan = firstNonBlank(plan, session.path("metadata").path("plan").asText(""));
            level = firstNonBlank(level, session.path("metadata").path("level").asText(""));
        }
        if (allowance <= 0) {
            throw new HttpError(400, "Checkout session has no credits_monthly metadata");
        }
        AccessAccount granted = book.grant(accessCode.isEmpty() ? null : accessCode, email,
                allowance, plan, level, customerId, subscriptionId);
        return Map.of(
                "granted", true,
                "accessCode", granted.accessCode(),
                "credits", granted.credits(),
                "allowance", granted.allowance());
    }

    /**
     * Refills the account of the subscription an invoice was paid for. Stripe moved two fields
     * of the invoice in API version {@code 2025-03-31.basil}; both layouts are read, the newer
     * first:
     *
     * <ul>
     *   <li>the subscription: {@code parent.subscription_details.subscription}, formerly
     *       {@code subscription};
     *   <li>the price of a line: {@code pricing.price_details.price}, which is the id of the
     *       price, formerly {@code price}, which was the price itself with its metadata.
     * </ul>
     */
    private Map<String, Object> onInvoicePaid(JsonNode invoice) throws IOException {
        String subscriptionId = firstNonBlank(
                idOf(invoice.path("parent").path("subscription_details").path("subscription")),
                idOf(invoice.path("subscription")));
        String customerId = invoice.path("customer").asText("");
        String email = invoice.path("customer_email").asText("");
        JsonNode line = invoice.path("lines").path("data");
        if (!line.isArray() || line.isEmpty()) {
            return Map.of("ignored", "invoice.paid-without-lines");
        }
        JsonNode price = line.get(0).path("pricing").path("price_details").path("price");
        if (idOf(price).isEmpty()) {
            price = line.get(0).path("price");
        }
        String priceId = idOf(price);
        Map<String, String> meta = price.path("metadata").isObject()
                ? flatten(price.path("metadata"))
                : (!priceId.isEmpty() ? stripe.priceMetadata(priceId) : Map.of());
        int allowance = parseInt(meta.get("credits_monthly"), 0);
        if (allowance <= 0) {
            return Map.of("ignored", "invoice.paid-without-credits");
        }
        String accessCode = firstNonBlank(meta.get("access_code"),
                invoice.path("metadata").path("access_code").asText(""));
        AccessAccount existing = subscriptionId.isEmpty() ? null
                : book.findBySubscription(subscriptionId).orElse(null);
        String code = existing != null ? existing.accessCode()
                : (accessCode.isEmpty() ? null : accessCode);
        AccessAccount granted = book.grant(code,
                firstNonBlank(email, existing == null ? "" : existing.email()),
                allowance,
                meta.getOrDefault("plan", existing == null ? "" : existing.plan()),
                meta.getOrDefault("level", existing == null ? "" : existing.level()),
                firstNonBlank(customerId, existing == null ? "" : existing.stripeCustomerId()),
                firstNonBlank(subscriptionId,
                        existing == null ? "" : existing.stripeSubscriptionId()));
        return Map.of("renewed", true, "accessCode", granted.accessCode(),
                "credits", granted.credits());
    }

    private Map<String, Object> onSubscriptionDeleted(JsonNode subscription) {
        String subscriptionId = subscription.path("id").asText("");
        return book.deactivateSubscription(subscriptionId)
                .<Map<String, Object>>map(a -> Map.of("deactivated", true,
                        "accessCode", a.accessCode()))
                .orElseGet(() -> Map.of("ignored", "unknown-subscription"));
    }

    /** Returns the id of a related object, which Stripe sends as the id or as the object. */
    private static String idOf(JsonNode reference) {
        return (reference.isObject() ? reference.path("id") : reference).asText("").strip();
    }

    private static Map<String, String> flatten(JsonNode metadata) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        metadata.fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText("")));
        return out;
    }

    private static int parseInt(String value, int defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.strip();
        }
        return b == null ? "" : b.strip();
    }

    private static void requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    /**
     * Result of starting Checkout.
     *
     * @param accessCode code to show the buyer
     * @param checkoutUrl Stripe-hosted Checkout URL
     */
    public record CheckoutStart(String accessCode, String checkoutUrl) {}
}
