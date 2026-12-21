package com.bioinfo.cytoscope.plot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.bioinfo.cytoscope.scale.LinearScale;
import org.junit.jupiter.api.Test;

class DensityTest {

    @Test
    void copiesTheGridAndRejectsABadShape() {
        int[] counts = {1, 0, 0, 2};
        Density density = new Density(2, counts, 2);
        counts[0] = 9;
        assertEquals(1, density.count(0, 0));
        int[] copy = density.counts();
        copy[0] = 8;
        assertEquals(1, density.count(0, 0));
        assertArrayEquals(new int[] {1, 0, 0, 2}, density.counts());
        assertThrows(IllegalArgumentException.class, () -> new Density(0, new int[0], 0));
        assertThrows(IllegalArgumentException.class, () -> new Density(2, new int[3], 0));
    }

    @Test
    void countsOnAGridAndAHistogram() {
        LinearScale scale = new LinearScale(0, 10);
        Density density = Density.of(new double[] {0, 10}, new double[] {0, 10}, scale, scale, 2);
        assertEquals(1, density.count(0, 0));
        assertEquals(1, density.count(1, 1));
        assertEquals(1, density.max());
        assertThrows(IllegalArgumentException.class,
                () -> Density.of(new double[] {1}, new double[] {1, 2}, scale, scale, 2));
        assertArrayEquals(new int[] {1, 0}, Density.histogram(new double[] {1, -1, 10}, scale, 2));
    }
}
