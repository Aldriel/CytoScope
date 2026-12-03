package com.bioinfo.cytoscope.server.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
