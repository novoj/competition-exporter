package net.novoj.competition;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Synchronizes the club workbook layout without touching training or statistics tabs. */
final class SheetsSynchronizer {
    static final String ATTENDANCE = "☑️ Docházka";
    static final String DISCIPLINE_PREFIX = "⏲ ";
    private static final Pattern YEAR = Pattern.compile("\\s*\\(\\d{4}\\)\\s*$");
    private static final Locale CZECH = Locale.forLanguageTag("cs-CZ");

    interface Store {
        Map<String, Sheet> read() throws IOException;
        void prepare(List<Layout> layouts, Map<String, Sheet> current) throws IOException;
        void write(List<Cell> cells) throws IOException;
        void finish(List<Layout> layouts) throws IOException;
    }

    record Sheet(int id, int rowCount, int columnCount, List<List<String>> rows) { }
    record Cell(String sheet, int row, int column, String value) { }
    record Layout(String title, int firstDataRow, int existingCount, int finalCount,
                  List<Integer> deleteRows, List<String> addNames, int requiredColumns,
                  int competitionColumn, boolean create) { }
    record Report(int writtenResults, int skippedResults, List<String> proposedNewNames,
                  int removedRows, int addedRosterRows, int newSheets) { }

    private final Store store;
    private final Set<String> inactive;

    SheetsSynchronizer(Store store, Set<String> inactiveNames) {
        this.store = store;
        this.inactive = new LinkedHashSet<>();
        for (String name : inactiveNames) inactive.add(normalized(name));
    }

    Report synchronize(PDFParser.ParsedData data, Set<String> approvedNewNames, boolean dryRun) throws IOException {
        Map<String, Sheet> current = store.read();
        Sheet attendance = current.get(ATTENDANCE);
        if (attendance == null || !"Závodník".equals(cell(attendance.rows(), 1, 1))) {
            throw new IllegalArgumentException("Missing attendance sheet or its Závodník header");
        }

        Map<String, String> active = new LinkedHashMap<>();
        Map<String, String> historical = new LinkedHashMap<>();
        for (int row = 4; row <= attendance.rows().size(); row++) {
            String name = cell(attendance.rows(), row, 1);
            if (name.isBlank()) continue;
            String key = normalized(name);
            if (!inactive.contains(key) && active.putIfAbsent(key, name) != null) {
                throw new IllegalArgumentException("Duplicate attendance name: " + name);
            }
        }
        for (var entry : current.entrySet()) {
            if (!entry.getKey().startsWith(DISCIPLINE_PREFIX)) continue;
            validateDiscipline(entry.getKey(), entry.getValue());
            for (int row = 3; row <= entry.getValue().rows().size(); row++) {
                String name = cell(entry.getValue().rows(), row, 1);
                if (!name.isBlank()) historical.putIfAbsent(normalized(name), name);
            }
        }

        Set<String> approved = new LinkedHashSet<>();
        for (String name : approvedNewNames) approved.add(normalized(name));
        Map<String, String> proposed = new LinkedHashMap<>();
        Map<String, String> identities = new LinkedHashMap<>();
        List<CompetitorResult> accepted = new ArrayList<>();
        int skipped = 0;
        for (CompetitorResult result : data.results()) {
            String key = normalized(result.competitorName());
            String previous = identities.putIfAbsent(key, result.competitorName());
            if (previous != null && !previous.equals(result.competitorName())) {
                throw new IllegalArgumentException("Ambiguous competitors: " + previous + " and " + result.competitorName());
            }
            if (inactive.contains(key) || (historical.containsKey(key) && !active.containsKey(key))) {
                skipped++;
            } else if (active.containsKey(key)) {
                accepted.add(result);
            } else if (approved.contains(key)) {
                active.put(key, displayName(result.competitorName()));
                accepted.add(result);
            } else {
                proposed.putIfAbsent(key, result.competitorName());
                skipped++;
            }
        }

        List<Layout> layouts = new ArrayList<>();
        List<Cell> writes = new ArrayList<>();
        layouts.add(layout(ATTENDANCE, 4, attendance, active, writes));

        Map<String, List<CompetitorResult>> bySheet = new LinkedHashMap<>();
        for (CompetitorResult result : accepted) {
            bySheet.computeIfAbsent(sheetName(result.discipline()), unused -> new ArrayList<>()).add(result);
        }
        Set<String> disciplineNames = new LinkedHashSet<>();
        for (String name : current.keySet()) if (name.startsWith(DISCIPLINE_PREFIX)) disciplineNames.add(name);
        disciplineNames.addAll(bySheet.keySet());
        for (String name : disciplineNames) {
            Sheet sheet = current.get(name);
            Layout layout = layout(name, 3, sheet, active, writes);
            layouts.add(layout);
            if (sheet == null) {
                writes.add(new Cell(name, 1, 1, "Závodník"));
                writes.add(new Cell(name, 1, 3, "Datum měření"));
                writes.add(new Cell(name, 2, 2, "Nejlepší čas"));
            }
            List<CompetitorResult> results = bySheet.getOrDefault(name, List.of());
            if (results.isEmpty()) continue;
            int column = findHeader(sheet == null ? List.of() : sheet.rows(), data.competitionTitle());
            if (column < 0) {
                column = Math.max(3, sheet == null ? 3 : maxUsedColumn(sheet.rows()) + 1);
                writes.add(new Cell(name, 2, column, data.competitionTitle()));
            }
            // The names will be sorted after these values are written. Rows move together.
            Map<String, Integer> unsortedRows = rowsAfterReconcile(name, 3, sheet, layout);
            for (CompetitorResult result : results) {
                Integer row = unsortedRows.get(normalized(result.competitorName()));
                if (row == null) throw new IllegalStateException("No row for " + result.competitorName());
                writes.add(new Cell(name, row, column, result.resultTime()));
            }
            layouts.set(layouts.size() - 1, new Layout(name, layout.firstDataRow(), layout.existingCount(),
                layout.finalCount(), layout.deleteRows(), layout.addNames(), Math.max(layout.requiredColumns(), column),
                column, layout.create()));
        }

        Report report = new Report(accepted.size(), skipped, List.copyOf(proposed.values()),
            layouts.stream().mapToInt(l -> l.deleteRows().size()).sum(),
            layouts.stream().mapToInt(l -> l.addNames().size()).sum(),
            (int) layouts.stream().filter(Layout::create).count());
        if (!dryRun) {
            store.prepare(layouts, current);
            store.write(writes);
            store.finish(layouts);
        }
        return report;
    }

    private static Layout layout(String title, int firstDataRow, Sheet sheet,
                                 Map<String, String> active, List<Cell> writes) {
        List<Integer> deleteRows = new ArrayList<>();
        Map<String, Integer> remaining = new LinkedHashMap<>();
        int existingCount = 0;
        if (sheet != null) {
            for (int row = firstDataRow; row <= sheet.rows().size(); row++) {
                String name = cell(sheet.rows(), row, 1);
                if (name.isBlank()) throw new IllegalArgumentException("Blank competitor row on " + title + ": " + row);
                existingCount++;
                String key = normalized(name);
                if (!active.containsKey(key)) deleteRows.add(row);
                else if (remaining.putIfAbsent(key, row) != null)
                    throw new IllegalArgumentException("Duplicate name on " + title + ": " + name);
            }
        }
        List<String> addNames = new ArrayList<>();
        for (var entry : active.entrySet()) {
            if (!remaining.containsKey(entry.getKey())) addNames.add(entry.getValue());
        }
        int nextRow = firstDataRow + existingCount - deleteRows.size();
        for (String name : addNames) writes.add(new Cell(title, nextRow++, 1, name));
        return new Layout(title, firstDataRow, existingCount, active.size(), deleteRows,
            addNames, sheet == null ? 3 : sheet.columnCount(), 0, sheet == null);
    }

    private static Map<String, Integer> rowsAfterReconcile(String title, int firstDataRow,
                                                            Sheet sheet, Layout layout) {
        Map<String, Integer> rows = new LinkedHashMap<>();
        if (sheet != null) {
            Set<Integer> deleted = new LinkedHashSet<>(layout.deleteRows());
            int next = firstDataRow;
            for (int row = firstDataRow; row <= sheet.rows().size(); row++) {
                String name = cell(sheet.rows(), row, 1);
                if (!name.isBlank() && !deleted.contains(row)) rows.put(normalized(name), next++);
            }
        }
        int next = firstDataRow + layout.existingCount() - layout.deleteRows().size();
        for (String name : layout.addNames()) rows.put(normalized(name), next++);
        return rows;
    }

    private static void validateDiscipline(String title, Sheet sheet) {
        if (!"Závodník".equals(cell(sheet.rows(), 1, 1)) || !"Nejlepší čas".equals(cell(sheet.rows(), 2, 2))) {
            throw new IllegalArgumentException("Unexpected layout on " + title);
        }
    }

    static String normalized(String name) {
        String bare = YEAR.matcher(name).replaceFirst("").trim();
        // Diacritics are dropped on purpose: PDFs and the sheet spell the same name differently (ľ/l, ĺ/ľ).
        String[] words = Normalizer.normalize(bare.toLowerCase(CZECH), Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "").split("\\s+");
        List<String> sorted = new ArrayList<>(List.of(words));
        sorted.sort(Comparator.naturalOrder());
        return String.join(" ", sorted);
    }

    private static String displayName(String pdfName) {
        String[] words = YEAR.matcher(pdfName).replaceFirst("").trim().split("\\s+");
        for (int i = 0; i < words.length; i++) {
            if (words[i].equals(words[i].toUpperCase(CZECH))) {
                String lower = words[i].toLowerCase(CZECH);
                words[i] = lower.substring(0, 1).toUpperCase(CZECH) + lower.substring(1);
            }
        }
        return String.join(" ", words);
    }

    private static String sheetName(String discipline) {
        String code = discipline.replaceAll("\\s+", "").replace('/', '-');
        return DISCIPLINE_PREFIX + code;
    }

    private static int findHeader(List<List<String>> rows, String title) {
        if (rows.size() < 2) return -1;
        for (int i = 2; i < rows.get(1).size(); i++) {
            if (title.equals(rows.get(1).get(i))) return i + 1;
        }
        return -1;
    }

    private static int maxUsedColumn(List<List<String>> rows) {
        int max = 2;
        for (List<String> row : rows) {
            for (int i = row.size() - 1; i >= 2; i--) {
                if (!row.get(i).isBlank()) { max = Math.max(max, i + 1); break; }
            }
        }
        return max;
    }

    private static String cell(List<List<String>> rows, int row, int column) {
        if (rows.size() < row || rows.get(row - 1).size() < column) return "";
        return rows.get(row - 1).get(column - 1);
    }
}
