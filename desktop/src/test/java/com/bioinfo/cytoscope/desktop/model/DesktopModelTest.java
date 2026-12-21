package com.bioinfo.cytoscope.desktop.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bioinfo.cytoscope.desktop.FxThread;
import com.bioinfo.cytoscope.fcs.Channel;
import com.bioinfo.cytoscope.fcs.FcsSample;
import com.bioinfo.cytoscope.fcs.FcsWriter;
import com.bioinfo.cytoscope.service.CytoService;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class DesktopModelTest {

    @BeforeAll
    static void startJavaFx() {
        FxThread.start();
    }

    private static DesktopModel model() {
        return new DesktopModel(new CytoService(), Runnable::run, Runnable::run, "1.0",
                "All events");
    }

    @Test
    void ignoresUnknownTubesAndReportsWithoutFiles(@TempDir Path dir) throws Exception {
        DesktopModel model = model();
        FxThread.run(
                () -> {
                    assertEquals(0, model.eventCount("missing"));
                    model.suggestThresholds();
                    model.writeReport(dir.resolve("empty.pdf"),
                            new ReportOptions("t", java.util.Locale.ENGLISH, "", ""),
                            path -> {});
                    assertEquals("error.noTubes", model.statusProperty().get().key());
                    model.useFileMatrix();
                    assertEquals("error.noFileMatrix", model.statusProperty().get().key());
                });
    }

    @Test
    void exportsAPopulationAndWritesAReportOfLoadedFiles(@TempDir Path dir) throws Exception {
        FcsSample sample = new FcsSample("tube", Map.of(),
                List.of(new Channel("FL1-A", "", 1000), new Channel("FL2-A", "", 1000)),
                new float[][] {{10, 20, 30}, {40, 50, 60}});
        Path fcs = dir.resolve("tube.fcs");
        Files.write(fcs, FcsWriter.write(sample));
        DesktopModel model = model();
        Path export = dir.resolve("cells.fcs");
        Path report = dir.resolve("report.pdf");
        FxThread.run(() -> model.openFiles(List.of(fcs), "All events"));
        String id = FxThread.call(() -> model.experimentProperty().get().samples().getFirst().id());
        FxThread.run(() -> model.exportPopulation(id, "all", export));
        assertTrue(Files.size(export) > 0);
        FxThread.run(
                () ->
                        model.writeReport(
                                report,
                                new ReportOptions("Title", java.util.Locale.ENGLISH, "A", "N"),
                                path -> {}));
        assertTrue(Files.size(report) > 0);
        FxThread.run(() -> model.exportPopulation(id, "missing", dir.resolve("no.fcs")));
        assertTrue(model.statusProperty().get().key().startsWith("error")
                || model.statusProperty().get().key().startsWith("status"));
    }

    @Test
    void staysBusyUntilTheLastBackgroundTaskEnds(@TempDir Path dir) throws Exception {
        FcsSample sample = new FcsSample("tube", Map.of(),
                List.of(new Channel("FL1-A", "", 1000)), new float[][] {{10, 20}});
        Path fcs = dir.resolve("tube.fcs");
        Files.write(fcs, FcsWriter.write(sample));
        List<Runnable> queued = new ArrayList<>();
        DesktopModel model = new DesktopModel(new CytoService(), queued::add, Runnable::run,
                "1.0", "All events");
        FxThread.run(() -> {
            model.openFiles(List.of(fcs), "All events");
            model.openFiles(List.of(fcs), "All events");
        });
        assertEquals(2, queued.size());
        assertTrue(model.busyProperty().get());
        queued.getFirst().run();
        assertTrue(model.busyProperty().get());
        queued.getLast().run();
        assertTrue(!model.busyProperty().get());
    }
}
