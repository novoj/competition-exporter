package net.novoj.competition;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PDFParserTest {
    @Test void doesNotReportRegisteredTimeAsResultWhenStartWasDisqualified() {
        var results = new PDFParser("unused", "PARDU").parseClubSection("""
            NOVÁK Jan (2013) 2) 50 PP 00:30,58 2/5 00:31,43 108 13. 97,30%
            10) 25 RP 00:14,41 1/2 CHS 0 - -
            21) 100 PP - 1/7 00:57,08 205 2. -
            """);

        assertEquals(List.of(
            new CompetitorResult("NOVÁK Jan (2013)", "50 PP", "00:31,43"),
            new CompetitorResult("NOVÁK Jan (2013)", "100 PP", "00:57,08")), results);
    }
}
