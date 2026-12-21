package com.bioinfo.cytoscope.desktop.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bioinfo.cytoscope.desktop.i18n.Messages;
import com.bioinfo.cytoscope.service.ExampleLibrary;

import org.junit.jupiter.api.Test;

import java.util.Locale;

class TextsTest {

    @Test
    void formatsMissingValuesAndPresetNames() {
        Messages en = Messages.forLocale(Locale.ENGLISH);
        Messages fr = Messages.forLocale(Locale.FRENCH);
        assertEquals(Texts.DASH, Texts.percent(en, Double.NaN));
        assertEquals(Texts.DASH, Texts.number(en, Double.NaN, 1));
        assertEquals(ExampleLibrary.PresetNames.ENGLISH, Texts.presetNames(en));
        assertEquals(ExampleLibrary.PresetNames.FRENCH, Texts.presetNames(fr));
        assertEquals("All events", Texts.rootName(en));
        assertTrue(Texts.parse("").isNaN());
        assertEquals(1.5, Texts.parse("1,5"));
        assertNull(Texts.parse("Infinity"));
        assertNull(Texts.parse("abc"));
    }
}
