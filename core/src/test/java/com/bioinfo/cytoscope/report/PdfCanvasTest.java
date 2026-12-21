package com.bioinfo.cytoscope.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class PdfCanvasTest {

    private static final PDType1Font FONT = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    @Test
    void wrapsLongWordsAndFitsAWidth() throws IOException {
        List<String> wrapped = PdfCanvas.wrap("ab  cdefghijklmnop", FONT, 12, 20);
        assertTrue(wrapped.size() > 1, wrapped.toString());
        assertEquals(List.of(""), PdfCanvas.wrap("   ", FONT, 12, 40));
        String fitted = PdfCanvas.fit("abcdefghijklmnop", FONT, 12, 30);
        assertTrue(fitted.endsWith("…"), fitted);
        assertEquals("ok", PdfCanvas.fit("ok", FONT, 12, 40));
        assertEquals("a?b", PdfCanvas.encodable("a\u0001b", FONT));
        assertEquals("a b", PdfCanvas.encodable("a\nb", FONT));
    }
}
