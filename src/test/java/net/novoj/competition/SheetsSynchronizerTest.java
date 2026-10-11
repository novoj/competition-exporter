package net.novoj.competition;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SheetsSynchronizerTest {
    private static class MemoryStore implements SheetsSynchronizer.Store {
        final Map<String, SheetsSynchronizer.Sheet> sheets = new LinkedHashMap<>();
        List<SheetsSynchronizer.Cell> lastWrite = List.of();

        @Override public Map<String, SheetsSynchronizer.Sheet> read() { return new LinkedHashMap<>(sheets); }

        @Override public void prepare(Map<String, SheetsSynchronizer.Dimensions> dimensions,
                                      Map<String, SheetsSynchronizer.Sheet> current) {
            dimensions.forEach((name, size) -> sheets.computeIfAbsent(name,
                key -> new SheetsSynchronizer.Sheet(sheets.size() + 1, size.rows(), size.columns(), new ArrayList<>())));
        }

        @Override public void write(List<SheetsSynchronizer.Cell> cells) {
            lastWrite = List.copyOf(cells);
            for (var cell : cells) {
                var sheet = sheets.get(cell.sheet());
                while (sheet.rows().size() < cell.row()) sheet.rows().add(new ArrayList<>());
                var row = sheet.rows().get(cell.row() - 1);
                while (row.size() < cell.column()) row.add("");
                row.set(cell.column() - 1, cell.value());
            }
        }
    }

    @Test void createsCompetitorAndDisciplineThenUpdatesSameCompetition() throws Exception {
        MemoryStore store = new MemoryStore();
        store.sheets.put(SheetsSynchronizer.ROSTER, new SheetsSynchronizer.Sheet(1, 100, 26,
            new ArrayList<>(List.of(new ArrayList<>(List.of("Závodník")), new ArrayList<>(List.of("Veselý Jan"))))));
        SheetsSynchronizer sync = new SheetsSynchronizer(store);
        var data = new PDFParser.ParsedData("Jarní závod\n18.4.2026", List.of(
            new CompetitorResult("VESELÝ Jan (2011)", "50 PP", "00:28,20"),
            new CompetitorResult("NOVÁ Alice (2012)", "50 PP", "00:30,10")));

        assertEquals(new SheetsSynchronizer.Report(2, 1, 1), sync.synchronize(data));
        assertEquals("NOVÁ Alice (2012)", store.sheets.get(SheetsSynchronizer.ROSTER).rows().get(2).get(0));
        assertEquals("00:30,10", store.sheets.get("50 PP").rows().get(2).get(1));

        assertEquals(new SheetsSynchronizer.Report(2, 0, 0), sync.synchronize(data));
        assertTrue(store.lastWrite.isEmpty(), "repeating an import must not create cells");

        var corrected = new PDFParser.ParsedData(data.competitionTitle(), List.of(
            new CompetitorResult("VESELÝ Jan (2011)", "50 PP", "00:27,99")));
        sync.synchronize(corrected);
        assertEquals("00:27,99", store.sheets.get("50 PP").rows().get(1).get(1));
        assertEquals(2, store.sheets.get("50 PP").rows().get(0).size());
    }

    @Test void preservesSparseRowsAndOtherColumns() throws Exception {
        MemoryStore store = new MemoryStore();
        store.sheets.put(SheetsSynchronizer.ROSTER, new SheetsSynchronizer.Sheet(1, 100, 26,
            new ArrayList<>(List.of(new ArrayList<>(List.of("Závodník")), new ArrayList<>(List.of("")),
                new ArrayList<>(List.of("Beránek Petr"))))));
        store.sheets.put("50 PP", new SheetsSynchronizer.Sheet(2, 100, 26,
            new ArrayList<>(List.of(new ArrayList<>(List.of("Závodník", "Old race")),
                new ArrayList<>(List.of("", "old value")), new ArrayList<>(List.of("Beránek Petr", "00:33,00"))))));
        new SheetsSynchronizer(store).synchronize(new PDFParser.ParsedData("New race", List.of(
            new CompetitorResult("BERÁNEK Petr (2010)", "50 PP", "00:32,00"))));
        assertEquals("old value", store.sheets.get("50 PP").rows().get(1).get(1));
        assertEquals("00:32,00", store.sheets.get("50 PP").rows().get(2).get(2));
    }

    @Test void refusesIndistinguishableCompetitors() {
        MemoryStore store = new MemoryStore();
        var data = new PDFParser.ParsedData("Race", List.of(
            new CompetitorResult("NOVÁ Alice (2011)", "50 PP", "00:30,10"),
            new CompetitorResult("NOVÁ Alice (2012)", "50 PP", "00:31,10")));
        assertThrows(IllegalArgumentException.class, () -> new SheetsSynchronizer(store).synchronize(data));
        assertTrue(store.sheets.isEmpty());
    }
}
