package com.bioinfo.cytoscope.desktop.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

class TubesFilesTest {

    @Test
    void keepsOnlyTheFcsFiles() {
        List<java.nio.file.Path> kept = TubesTabController.fcsFiles(
                List.of(new File("a.FCS"), new File("b.txt"), new File("c.fcs")));
        assertEquals(2, kept.size());
        assertEquals("a.FCS", kept.get(0).getFileName().toString());
        assertEquals("c.fcs", kept.get(1).getFileName().toString());
    }
}
