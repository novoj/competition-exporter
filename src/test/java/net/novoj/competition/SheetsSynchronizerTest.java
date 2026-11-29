package net.novoj.competition;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SheetsSynchronizerTest {
    private static class MemoryStore implements SheetsSynchronizer.Store {
        final Map<String, SheetsSynchronizer.Sheet> sheets = new LinkedHashMap<>();
        int calls;

        void put(String title, String... names) {
            List<List<String>> rows = new ArrayList<>();
            if (title.equals(SheetsSynchronizer.ATTENDANCE)) {
                rows.add(new ArrayList<>(List.of("Závodník")));
                rows.add(new ArrayList<>(List.of("")));
                rows.add(new ArrayList<>(List.of("")));
            } else {
                rows.add(new ArrayList<>(List.of("Závodník", "", "Datum měření")));
                rows.add(new ArrayList<>(List.of("", "Nejlepší čas")));
            }
            for (String name : names) rows.add(new ArrayList<>(List.of(name)));
            sheets.put(title, new SheetsSynchronizer.Sheet(sheets.size() + 1, 100, 30, rows));
        }

        @Override public Map<String, SheetsSynchronizer.Sheet> read() { return new LinkedHashMap<>(sheets); }

        @Override public void prepare(List<SheetsSynchronizer.Layout> layouts,
                                      Map<String, SheetsSynchronizer.Sheet> current) {
            calls++;
            for (var layout : layouts) {
                if (layout.create()) put(layout.title());
                List<List<String>> rows = sheets.get(layout.title()).rows();
                for (int i = layout.deleteRows().size() - 1; i >= 0; i--) rows.remove(layout.deleteRows().get(i) - 1);
            }
        }

        @Override public void write(List<SheetsSynchronizer.Cell> cells) {
            calls++;
            for (var cell : cells) {
                var rows = sheets.get(cell.sheet()).rows();
                while (rows.size() < cell.row()) rows.add(new ArrayList<>());
                var row = rows.get(cell.row() - 1);
                while (row.size() < cell.column()) row.add("");
                row.set(cell.column() - 1, cell.value());
            }
        }

        @Override public void finish(List<SheetsSynchronizer.Layout> layouts) {
            calls++;
            for (var layout : layouts) {
                var rows = sheets.get(layout.title()).rows();
                int start = layout.firstDataRow() - 1;
                rows.subList(start, start + layout.finalCount()).sort(Comparator.comparing(
                    row -> row.isEmpty() ? "" : row.get(0), String.CASE_INSENSITIVE_ORDER));
            }
        }

        List<String> names(String title, int firstDataRow) {
            return sheets.get(title).rows().subList(firstDataRow - 1, sheets.get(title).rows().size())
                .stream().map(row -> row.get(0)).toList();
        }
    }

    @Test void nameMatchingIgnoresWordOrderCaseAndDiacritics() {
        assertEquals(SheetsSynchronizer.normalized("KOĽÁŘOVÁ Jana (2017)"),
            SheetsSynchronizer.normalized("Jana Kolářová"));
    }

    @Test void attendanceDefinesAllRostersAndKeepsResultsWithPeople() throws Exception {
        MemoryStore store = new MemoryStore();
        store.put(SheetsSynchronizer.ATTENDANCE, "Veselý Jan", "Horák Pavel", "Beránek Petr");
        store.put("⏲ 50PP", "Beránek Petr", "Starý Adam", "Veselý Jan", "Horák Pavel");
        store.put("⏲ 25RP", "Veselý Jan", "Starý Adam");
        store.sheets.get("⏲ 50PP").rows().get(2).addAll(List.of("", "00:39,50"));
        var sync = new SheetsSynchronizer(store, Set.of("Horák Pavel", "Starý Adam", "Svobodná Hana"));
        var data = new PDFParser.ParsedData("Race", List.of(
            new CompetitorResult("BERÁNEK Petr (2018)", "50 PP", "00:38,00"),
            new CompetitorResult("SVOBODNÁ Hana (2011)", "50 PP", "00:40,00")));

        var preview = sync.synchronize(data, Set.of(), true);
        assertEquals(0, store.calls);
        assertEquals(1, preview.writtenResults());
        assertEquals(1, preview.skippedResults());
        assertEquals(4, preview.removedRows());

        sync.synchronize(data, Set.of(), false);
        assertEquals(List.of("Beránek Petr", "Veselý Jan"), store.names(SheetsSynchronizer.ATTENDANCE, 4));
        assertEquals(store.names(SheetsSynchronizer.ATTENDANCE, 4), store.names("⏲ 50PP", 3));
        assertEquals(store.names(SheetsSynchronizer.ATTENDANCE, 4), store.names("⏲ 25RP", 3));
        assertEquals("00:38,00", store.sheets.get("⏲ 50PP").rows().get(2).get(3));
        assertEquals("00:39,50", store.sheets.get("⏲ 50PP").rows().get(2).get(2));
    }

    @Test void unknownNamesNeedExplicitApprovalThenAppearOnEveryDiscipline() throws Exception {
        MemoryStore store = new MemoryStore();
        store.put(SheetsSynchronizer.ATTENDANCE, "Beránek Petr");
        store.put("⏲ 50PP", "Beránek Petr");
        var sync = new SheetsSynchronizer(store, Set.of());
        var data = new PDFParser.ParsedData("Race", List.of(
            new CompetitorResult("NOVÁ Alice (2012)", "50 PP", "00:30,10")));

        var pending = sync.synchronize(data, Set.of(), true);
        assertEquals(List.of("NOVÁ Alice (2012)"), pending.proposedNewNames());
        assertEquals(0, pending.writtenResults());
        assertEquals(0, store.calls);

        sync.synchronize(data, Set.of("Nová Alice"), false);
        assertEquals(List.of("Beránek Petr", "Nová Alice"), store.names(SheetsSynchronizer.ATTENDANCE, 4));
        assertEquals(store.names(SheetsSynchronizer.ATTENDANCE, 4), store.names("⏲ 50PP", 3));
        assertEquals("00:30,10", store.sheets.get("⏲ 50PP").rows().get(3).get(3));
    }

    @Test void rejectsTwoBirthYearsForTheSameNameBeforeWriting() {
        MemoryStore store = new MemoryStore();
        store.put(SheetsSynchronizer.ATTENDANCE, "Nová Alice");
        store.put("⏲ 50PP", "Nová Alice");
        var data = new PDFParser.ParsedData("Race", List.of(
            new CompetitorResult("NOVÁ Alice (2011)", "50 PP", "00:30,10"),
            new CompetitorResult("NOVÁ Alice (2012)", "50 PP", "00:31,10")));
        assertThrows(IllegalArgumentException.class,
            () -> new SheetsSynchronizer(store, Set.of()).synchronize(data, Set.of(), false));
        assertEquals(0, store.calls);
    }
}
