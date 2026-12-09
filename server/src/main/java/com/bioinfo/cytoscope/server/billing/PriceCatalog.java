package com.bioinfo.cytoscope.server.billing;

import com.bioinfo.cytoscope.server.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Objects;

/**
 * Maps Metabolix plan / level / period / tier to the Stripe price ids created for CAD.
 */
public final class PriceCatalog {

    private final JsonNode prices;

    /**
     * Loads the bundled CAD price table.
     *
     * @return the catalog
     */
    public static PriceCatalog cad() {
        try (InputStream in = PriceCatalog.class.getResourceAsStream("stripe-prices-cad.json")) {
            if (in == null) {
                throw new IllegalStateException("Missing stripe-prices-cad.json");
            }
            return new PriceCatalog(Json.mapper().readTree(in));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private final JsonNode currencies;

    PriceCatalog(JsonNode root) {
        JsonNode node = Objects.requireNonNull(root, "root");
        this.prices = node.path("prices");
        this.currencies = node.path("currencies");
    }

    /**
     * Resolves a subscription price id.
     *
     * @param plan individual, group or unlimited
     * @param level basic, premium or ultimate
     * @param period monthly or annual
     * @param tier standard or academic
     * @return the Stripe price id
     * @throws IllegalArgumentException when the combination is unknown
     */
    public String priceId(String plan, String level, String period, String tier) {
        return priceId("cad", plan, level, period, tier);
    }

    /**
     * Resolves a subscription price id in the currency displayed on the site.
     *
     * @param currency usd, cad, eur, gbp or chf; blank means cad
     * @param plan individual, group or unlimited
     * @param level basic, premium or ultimate
     * @param period monthly or annual
     * @param tier standard or academic
     * @return the Stripe price id
     * @throws IllegalArgumentException when the combination is unknown
     */
    public String priceId(String currency, String plan, String level, String period, String tier) {
        String code = currency == null || currency.isBlank()
                ? "cad"
                : currency.strip().toLowerCase(Locale.ROOT);
        String key = String.join("_",
                require(plan, "plan").toLowerCase(Locale.ROOT),
                require(level, "level").toLowerCase(Locale.ROOT),
                require(period, "period").toLowerCase(Locale.ROOT),
                require(tier, "tier").toLowerCase(Locale.ROOT));
        JsonNode table = "cad".equals(code) ? prices : currencies.path(code);
        JsonNode id = table.get(key);
        if (id == null || id.asText("").isBlank()) {
            throw new IllegalArgumentException("Unknown price " + code + "_" + key);
        }
        return id.asText();
    }

    /**
     * Tells whether a Stripe price id is one of the subscription prices of the catalog, in CAD
     * or in one of the other currencies of the site.
     *
     * @param priceId Stripe price id; may be null
     * @return true when the catalog lists it
     */
    public boolean contains(String priceId) {
        if (lists(prices, priceId)) {
            return true;
        }
        for (JsonNode table : currencies) {
            if (lists(table, priceId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean lists(JsonNode table, String priceId) {
        for (JsonNode id : table) {
            if (id.asText().equals(priceId)) {
                return true;
            }
        }
        return false;
    }

    private static String require(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.strip();
    }
}
