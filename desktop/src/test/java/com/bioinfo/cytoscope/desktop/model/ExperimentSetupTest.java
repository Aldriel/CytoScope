package com.bioinfo.cytoscope.desktop.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bioinfo.cytoscope.analysis.ApoptosisSettings;
import com.bioinfo.cytoscope.analysis.CellCyclePhase;
import com.bioinfo.cytoscope.analysis.CellCycleSettings;
import com.bioinfo.cytoscope.experiment.Experiment;
import com.bioinfo.cytoscope.experiment.Metric;
import com.bioinfo.cytoscope.fcs.Channel;
import com.bioinfo.cytoscope.gating.GatingTree;
import com.bioinfo.cytoscope.gating.Population;
import com.bioinfo.cytoscope.gating.RectangleGate;

import org.junit.jupiter.api.Test;

import java.util.List;

class ExperimentSetupTest {

    @Test
    void guessesTheAnalysesFromTheChannels() {
        Experiment empty = Experiment.empty("All");
        List<Channel> scatter = List.of(new Channel("FSC-A", "", 1000), new Channel("SSC-A", "",
                1000));
        assertNull(ExperimentSetup.defaultApoptosis(empty, scatter));
        assertNull(ExperimentSetup.defaultCellCycle(empty, scatter));
        assertTrue(ExperimentSetup.fluorescence(scatter).isEmpty());

        List<Channel> stains = List.of(new Channel("FSC-A", "", 1000),
                new Channel("FL1-A", "Annexin V", 1000), new Channel("FL2-A", "PI", 1000));
        ApoptosisSettings apoptosis = ExperimentSetup.defaultApoptosis(empty, stains);
        assertEquals("FL1-A", apoptosis.annexinChannel());
        assertEquals("FL2-A", apoptosis.piChannel());
        assertEquals(Population.ROOT_ID, apoptosis.parentId());
        CellCycleSettings cycle = ExperimentSetup.defaultCellCycle(empty, stains);
        assertEquals("FL2-A", cycle.dnaChannel());
        assertEquals(Population.ROOT_ID, cycle.parentId());
    }

    @Test
    void dropsAnalysesWhosePopulationIsGone() {
        Experiment empty = Experiment.empty("All")
                .withApoptosis(new ApoptosisSettings("p9", "FITC-A", "PI-A", 1, 1))
                .withCellCycle(new CellCycleSettings("p9", "PI-A"))
                .withComparison(Metric.population("p9"), "NC");
        Experiment cleaned = ExperimentSetup.withoutDanglingReferences(empty);
        assertNull(cleaned.apoptosis());
        assertNull(cleaned.cellCycle());
        assertNull(cleaned.metric());

        Experiment kept = Experiment.empty("All")
                .withApoptosis(new ApoptosisSettings(Population.ROOT_ID, "FITC-A", "PI-A", 1, 1))
                .withComparison(Metric.apoptotic(), "NC");
        assertEquals(Metric.apoptotic(),
                ExperimentSetup.withoutDanglingReferences(kept).metric());
        assertTrue(ExperimentSetup.metricOptions(kept).contains(Metric.apoptotic()));

        Experiment cycle = Experiment.empty("All")
                .withCellCycle(new CellCycleSettings(Population.ROOT_ID, "PI-A"))
                .withComparison(Metric.phase(CellCyclePhase.G0_G1), "NC");
        assertEquals(cycle.metric(), ExperimentSetup.withoutDanglingReferences(cycle).metric());
        Experiment population = Experiment.empty("All")
                .withGating(GatingTree.create("All").add(Population.ROOT_ID, "Cells",
                        new RectangleGate("FSC-A", "SSC-A", 0, 1, 0, 1)))
                .withComparison(Metric.population("p1"), "NC");
        assertEquals(Metric.population("p1"),
                ExperimentSetup.withoutDanglingReferences(population).metric());
    }
}
