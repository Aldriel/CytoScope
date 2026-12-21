package com.bioinfo.cytoscope.desktop.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bioinfo.cytoscope.desktop.FxThread;

import javafx.scene.control.ComboBox;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ControlsTest {

    @BeforeAll
    static void startJavaFx() {
        FxThread.start();
    }

    @Test
    void comboBoxesAreNotEditedAsText() {
        ComboBox<String> box = FxThread.call(ComboBox::new);
        FxThread.run(() -> Controls.labels(box, value -> "label " + value));
        assertEquals("", FxThread.call(() -> box.getConverter().toString(null)));
        assertEquals("label A", FxThread.call(() -> box.getConverter().toString("A")));
        assertThrows(
                UnsupportedOperationException.class,
                () -> FxThread.call(() -> box.getConverter().fromString("A")));
    }
}
