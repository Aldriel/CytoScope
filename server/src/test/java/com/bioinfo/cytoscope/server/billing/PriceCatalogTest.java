package com.bioinfo.cytoscope.server.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class PriceCatalogTest {

    @Test
    void resolvesCadSubscriptionPrices() {
        PriceCatalog catalog = PriceCatalog.cad();
        assertTrue(catalog.priceId("individual", "basic", "monthly", "standard")
                .startsWith("price_"));
        assertEquals(catalog.priceId("GROUP", "Premium", "annual", "academic"),
                catalog.priceId("group", "premium", "annual", "academic"));
        assertThrows(IllegalArgumentException.class,
                () -> catalog.priceId("solo", "basic", "monthly", "standard"));
        assertThrows(IllegalArgumentException.class,
                () -> catalog.priceId("", "basic", "monthly", "standard"));
    }

    @Test
    void knowsWhichPricesItSells() {
        PriceCatalog catalog = PriceCatalog.cad();
        assertTrue(catalog.contains(
                catalog.priceId("unlimited", "ultimate", "annual", "academic")));
        assertFalse(catalog.contains("price_of_another_product"));
        assertFalse(catalog.contains(" "));
        assertFalse(catalog.contains(null));
    }

    @Test
    void resolvesAndSellsThePricesOfTheOtherCurrencies() {
        PriceCatalog catalog = PriceCatalog.cad();
        String cad = catalog.priceId("individual", "basic", "monthly", "standard");
        assertEquals(cad, catalog.priceId(null, "individual", "basic", "monthly", "standard"));
        assertEquals(cad, catalog.priceId(" ", "individual", "basic", "monthly", "standard"));
        assertEquals(cad, catalog.priceId("CAD", "individual", "basic", "monthly", "standard"));
        for (String currency : List.of("usd", "eur", "gbp", "chf")) {
            String price = catalog.priceId(currency, "individual", "basic", "monthly",
                    "standard");
            assertTrue(price.startsWith("price_"), currency);
            assertNotEquals(cad, price, currency);
            assertEquals(price, catalog.priceId(" " + currency.toUpperCase(Locale.ROOT) + " ",
                    "individual", "basic", "monthly", "standard"));
            assertTrue(catalog.contains(price), currency);
        }
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> catalog.priceId("jpy", "individual", "basic", "monthly", "standard"));
        assertEquals("Unknown price jpy_individual_basic_monthly_standard",
                unknown.getMessage());
    }
}
