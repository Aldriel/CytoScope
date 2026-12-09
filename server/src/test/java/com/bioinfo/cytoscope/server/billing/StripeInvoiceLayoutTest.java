package com.bioinfo.cytoscope.server.billing;

import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.deliver;
import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.event;
import static com.bioinfo.cytoscope.server.billing.BillingServiceTest.service;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@code invoice.paid} is read in the two layouts Stripe has used for an invoice: the one of API
 * version {@code 2026-09-30.endive}, which the webhook endpoint of CytoScope is set to, and the
 * one before {@code 2025-03-31.basil}.
 *
 * <p>The invoices of the newer layout below are written by hand from the schemas {@code invoice}
 * and {@code line_item} of the OpenAPI description Stripe publishes for
 * {@code 2026-09-30.endive} (github.com/stripe/openapi, {@code openapi/spec3.json}). They are not
 * deliveries captured from Stripe.
 */
class StripeInvoiceLayoutTest {

    /** Subscription invoice of {@code 2026-09-30.endive}: no {@code subscription}, no price. */
    private static final String ENDIVE_INVOICE = """
            {
              "id": "in_1", "object": "invoice", "status": "paid",
              "billing_reason": "subscription_cycle",
              "customer": "cus_1", "customer_email": "lab@example.com", "metadata": {},
              "parent": {
                "type": "subscription_details",
                "quote_details": null,
                "subscription_details": {
                  "subscription": %s,
                  "metadata": {"plan": "individual", "level": "basic"}
                }
              },
              "lines": {"object": "list", "has_more": false, "data": [{
                "id": "il_1", "object": "line_item", "amount": 49900, "currency": "cad",
                "metadata": {}, "quantity": 1, "subscription": "sub_1",
                "parent": {
                  "type": "subscription_item_details",
                  "invoice_item_details": null,
                  "subscription_item_details": {
                    "subscription": "sub_1", "subscription_item": "si_1",
                    "invoice_item": null, "proration": false, "proration_details": null
                  }
                },
                "pricing": {
                  "type": "price_details",
                  "price_details": {"price": %s, "product": "prod_1"},
                  "unit_amount_decimal": "49900"
                }
              }]}
            }
            """;

    /** Subscription invoice as sent before {@code 2025-03-31.basil}. */
    private static final String EARLIER_INVOICE = """
            {
              "id": "in_1", "object": "invoice", "status": "paid", "paid": true,
              "billing_reason": "subscription_cycle",
              "customer": "cus_1", "customer_email": "lab@example.com", "metadata": {},
              "subscription": %s,
              "lines": {"object": "list", "has_more": false, "data": [{
                "id": "il_1", "object": "line_item", "type": "subscription",
                "amount": 49900, "currency": "cad", "metadata": {}, "quantity": 1,
                "subscription": "sub_1", "subscription_item": "si_1",
                "price": %s
              }]}
            }
            """;

    private final List<String> pricesAskedToStripe = new ArrayList<>();
    private BillingService billing;
    private String code;

    @BeforeEach
    void subscribe() throws IOException {
        billing = service(new CreditBook(), new StripeClient() {
            @Override
            public String createCheckoutSession(String priceId, String accessCode,
                                                String customerEmail, String successUrl,
                                                String cancelUrl) {
                return "https://checkout.test/" + accessCode;
            }

            @Override
            public Map<String, String> priceMetadata(String priceId) {
                pricesAskedToStripe.add(priceId);
                return priceId.equals("price_premium")
                        ? Map.of("credits_monthly", "2000", "plan", "individual",
                                "level", "premium")
                        : Map.of("credits_monthly", "500", "plan", "individual",
                                "level", "basic");
            }
        });
        code = billing.startCheckout("price_x", "lab@example.com", "https://ok",
                "https://cancel").accessCode();
        assertEquals(true, deliver(billing, event("evt_checkout", "checkout.session.completed",
                "{\"client_reference_id\":\"" + code + "\",\"payment_status\":\"paid\","
                        + "\"customer\":\"cus_1\",\"subscription\":\"sub_1\","
                        + "\"metadata\":{\"price_id\":\"price_x\"}}")).get("granted"));
        billing.book().debit(code, 123);
        pricesAskedToStripe.clear();
    }

    private Map<String, Object> paid(String eventId, String invoice) throws IOException {
        return deliver(billing, event(eventId, "invoice.paid", invoice));
    }

    private void assertRenewed(Map<String, Object> result, int credits, String level) {
        assertEquals(true, result.get("renewed"), result.toString());
        assertEquals(code, result.get("accessCode"));
        AccessAccount account = billing.balance(code);
        assertEquals(credits, account.credits());
        assertEquals(level, account.level());
        assertEquals("sub_1", account.stripeSubscriptionId());
        assertEquals(1, billing.book().size(), "no second account for the subscription");
    }

    @Test
    void refillsFromAnInvoiceOfTheNewerLayout() throws IOException {
        assertRenewed(paid("evt_1", ENDIVE_INVOICE.formatted("\"sub_1\"", "\"price_premium\"")),
                2000, "premium");
        // The line carries the id of the price only, so its credits are read from Stripe.
        assertEquals(List.of("price_premium"), pricesAskedToStripe);
    }

    @Test
    void refillsFromAnInvoiceOfTheEarlierLayout() throws IOException {
        assertRenewed(paid("evt_1", EARLIER_INVOICE.formatted("\"sub_1\"",
                "{\"id\":\"price_premium\",\"object\":\"price\",\"metadata\":"
                        + "{\"credits_monthly\":\"750\",\"level\":\"premium\"}}")),
                750, "premium");
        assertTrue(pricesAskedToStripe.isEmpty(), "the line carries the price and its metadata");

        billing.book().debit(code, 5);
        assertRenewed(paid("evt_2", EARLIER_INVOICE.formatted("\"sub_1\"",
                "{\"id\":\"price_x\",\"object\":\"price\"}")), 500, "basic");
        assertEquals(List.of("price_x"), pricesAskedToStripe);
    }

    @Test
    void readsExpandedObjectsInBothLayouts() throws IOException {
        String subscription = "{\"id\":\"sub_1\",\"object\":\"subscription\"}";
        String price = "{\"id\":\"price_premium\",\"object\":\"price\",\"metadata\":"
                + "{\"credits_monthly\":\"900\",\"level\":\"premium\"}}";
        assertRenewed(paid("evt_1", ENDIVE_INVOICE.formatted(subscription, price)), 900,
                "premium");
        billing.book().debit(code, 5);
        assertRenewed(paid("evt_2", EARLIER_INVOICE.formatted(subscription, price)), 900,
                "premium");
        assertTrue(pricesAskedToStripe.isEmpty());
    }

    @Test
    void prefersTheNewerFieldsWhenAnInvoiceCarriesBoth() throws IOException {
        // The sample invoice Stripe publishes for 2026-09-30.endive still has "subscription":
        // null next to "parent"; a stale value must not win either.
        String invoice = ENDIVE_INVOICE.formatted("\"sub_1\"", "\"price_premium\"");
        assertRenewed(paid("evt_1", invoice.replace("\"billing_reason\"",
                "\"subscription\": null, \"billing_reason\"")), 2000, "premium");
        billing.book().debit(code, 5);
        assertRenewed(paid("evt_2", invoice
                .replace("\"billing_reason\"",
                        "\"subscription\": \"sub_other\", \"billing_reason\"")
                .replace("\"pricing\"", "\"price\": {\"id\": \"price_x\"}, \"pricing\"")),
                2000, "premium");
        assertEquals(List.of("price_premium", "price_premium"), pricesAskedToStripe);
    }

    @Test
    void ignoresAnInvoiceWithoutASubscriptionPrice() throws IOException {
        // An invoice Stripe did not create for a subscription: no parent subscription, and a
        // line without a price.
        String manual = """
                {
                  "id": "in_2", "object": "invoice", "status": "paid", "billing_reason": "manual",
                  "customer": "cus_1", "metadata": {}, "parent": null,
                  "lines": {"object": "list", "data": [{
                    "id": "il_2", "object": "line_item", "metadata": {}, "subscription": null,
                    "parent": {
                      "type": "invoice_item_details",
                      "invoice_item_details": {"invoice_item": "ii_1", "proration": false,
                                               "subscription": null},
                      "subscription_item_details": null
                    },
                    "pricing": %s
                  }]}
                }
                """;
        assertEquals("invoice.paid-without-credits",
                paid("evt_1", manual.formatted("null")).get("ignored"));
        assertEquals("invoice.paid-without-credits", paid("evt_2", manual.formatted(
                "{\"type\": \"price_details\", \"unit_amount_decimal\": null}")).get("ignored"));
        assertTrue(pricesAskedToStripe.isEmpty());
        assertEquals(500 - 123, billing.balance(code).credits());
        assertEquals(1, billing.book().size());
    }
}
