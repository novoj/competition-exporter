package net.novoj.competition;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Plans all cell changes before sending them to Google Sheets. */
final class SheetsSynchronizer {
    static final String ROSTER = "Seznam Závodníků";
    private static final Pattern YEAR = Pattern.compile("\\s*\\((\\d{4})\\)\\s*$");

    interface Store {
        Map<String, Sheet> read() throws IOException;
        void prepare(Map<String, Dimensions> dimensions, Map<String, Sheet> current) throws IOException;
        void write(List<Cell> cells) throws IOException;
    }

    record Sheet(int id, int rowCount, int columnCount, List<List<String>> rows) { }
    record Dimensions(int rows, int columns) { }
    record Cell(String sheet, int row, int column, String value) { }
    record Report(int results, int newCompetitors, int newSheets) { }

    private final Store store;

    SheetsSynchronizer(Store store) { this.store = store; }

    Report synchronize(PDFParser.ParsedData data) throws IOException {
        Map<String, Sheet> current = store.read();
        Map<String, List<List<String>>> rows = new LinkedHashMap<>();
        current.forEach((name, sheet) -> rows.put(name, copy(sheet.rows())));
        rows.putIfAbsent(ROSTER, new ArrayList<>());
        Map<String, Dimensions> needed = new LinkedHashMap<>();
        Map<String, Cell> changes = new LinkedHashMap<>();

        set(rows, changes, ROSTER, 1, 1, "Závodník");
        List<String> roster = names(rows.get(ROSTER));
        Set<String> entrants = new LinkedHashSet<>();
        for (CompetitorResult result : data.results()) entrants.add(result.competitorName());

        // Without birth years in an old roster, two people with the same name cannot be distinguished.
        Map<String, String> identities = new LinkedHashMap<>();
        for (String entrant : entrants) {
            String key = normalized(entrant);
            String previous = identities.putIfAbsent(key, entrant);
            if (previous != null && !previous.equals(entrant)) {
                throw new IllegalArgumentException("Ambiguous competitors: " + previous + " and " + entrant);
            }
        }

        int added = 0;
        for (String entrant : entrants) {
            if (findName(entrant, roster) < 0) {
                int row = Math.max(rows.get(ROSTER).size() + 1, 2);
                set(rows, changes, ROSTER, row, 1, entrant);
                roster.add(entrant);
                added++;
            }
        }

        Map<String, List<CompetitorResult>> byDiscipline = new LinkedHashMap<>();
        for (CompetitorResult result : data.results()) {
            byDiscipline.computeIfAbsent(sheetName(result.discipline()), unused -> new ArrayList<>()).add(result);
        }

        // Keep the roster visible on every discipline sheet, including existing ones.
        for (String discipline : byDiscipline.keySet()) rows.putIfAbsent(discipline, new ArrayList<>());
        for (String title : rows.keySet()) {
            if (title.equals(ROSTER) || !isDiscipline(title, current, byDiscipline)) continue;
            List<List<String>> sheet = rows.get(title);
            set(rows, changes, title, 1, 1, "Závodník");
            List<String> sheetNames = names(sheet);
            for (String name : roster) {
                if (name.isBlank()) continue;
                if (findName(name, sheetNames) < 0) {
                    int row = Math.max(sheet.size() + 1, 2);
                    set(rows, changes, title, row, 1, name);
                    sheetNames.add(name);
                }
            }
        }

        for (var entry : byDiscipline.entrySet()) {
            String title = entry.getKey();
            List<List<String>> sheet = rows.get(title);
            int column = findHeader(sheet, data.competitionTitle());
            if (column < 0) {
                column = Math.max(cellCount(sheet, 1) + 1, 2);
                set(rows, changes, title, 1, column, data.competitionTitle());
            }
            List<String> sheetNames = names(sheet);
            for (CompetitorResult result : entry.getValue()) {
                int row = findName(result.competitorName(), sheetNames);
                if (row < 0) throw new IllegalStateException("Missing competitor: " + result.competitorName());
                set(rows, changes, title, row + 2, column, result.resultTime());
            }
        }

        for (var entry : rows.entrySet()) {
            int width = entry.getValue().stream().mapToInt(List::size).max().orElse(1);
            needed.put(entry.getKey(), new Dimensions(Math.max(1, entry.getValue().size()), Math.max(1, width)));
        }
        store.prepare(needed, current);
        store.write(new ArrayList<>(changes.values()));
        return new Report(data.results().size(), added, (int) byDiscipline.keySet().stream().filter(d -> !current.containsKey(d)).count());
    }

    private static boolean isDiscipline(String title, Map<String, Sheet> current,
                                        Map<String, List<CompetitorResult>> results) {
        return results.containsKey(title) || (current.containsKey(title)
            && "Závodník".equals(cell(current.get(title).rows(), 1, 1)));
    }

    private static List<List<String>> copy(List<List<String>> original) {
        List<List<String>> result = new ArrayList<>();
        for (List<String> row : original) result.add(new ArrayList<>(row));
        return result;
    }

    private static List<String> names(List<List<String>> rows) {
        List<String> result = new ArrayList<>();
        for (int i = 1; i < rows.size(); i++) {
            String name = cell(rows, i + 1, 1);
            result.add(name);
        }
        return result;
    }

    private static int findName(String name, List<String> names) {
        String key = normalized(name);
        int match = -1;
        for (int i = 0; i < names.size(); i++) {
            if (!key.equals(normalized(names.get(i)))) continue;
            String a = year(name), b = year(names.get(i));
            if (a != null && b != null && !a.equals(b)) continue;
            if (match >= 0) throw new IllegalArgumentException("Duplicate roster name: " + name);
            match = i;
        }
        return match;
    }

    private static String normalized(String name) {
        String withoutYear = YEAR.matcher(name).replaceFirst("");
        List<String> words = new ArrayList<>(List.of(withoutYear.trim().toLowerCase(Locale.forLanguageTag("cs-CZ")).split("\\s+")));
        words.sort(Comparator.naturalOrder());
        return String.join(" ", words);
    }

    private static String year(String name) {
        var match = YEAR.matcher(name);
        return match.find() ? match.group(1) : null;
    }

    private static String sheetName(String discipline) {
        String title = discipline.replaceAll("[\\[\\]*/\\\\?:]", "-").trim();
        if (title.isEmpty() || title.length() > 100) throw new IllegalArgumentException("Invalid discipline: " + discipline);
        return title;
    }

    private static int findHeader(List<List<String>> rows, String header) {
        if (rows.isEmpty()) return -1;
        for (int i = 1; i < rows.get(0).size(); i++) {
            if (header.equals(rows.get(0).get(i))) return i + 1;
        }
        return -1;
    }

    private static int cellCount(List<List<String>> rows, int row) {
        return rows.size() < row ? 0 : rows.get(row - 1).size();
    }

    private static String cell(List<List<String>> rows, int row, int column) {
        if (rows.size() < row || rows.get(row - 1).size() < column) return "";
        return rows.get(row - 1).get(column - 1);
    }

    private static void set(Map<String, List<List<String>>> rows, Map<String, Cell> changes,
                            String sheet, int row, int column, String value) {
        List<List<String>> sheetRows = rows.get(sheet);
        while (sheetRows.size() < row) sheetRows.add(new ArrayList<>());
        List<String> cells = sheetRows.get(row - 1);
        while (cells.size() < column) cells.add("");
        if (value.equals(cells.get(column - 1))) return;
        cells.set(column - 1, value);
        Cell change = new Cell(sheet, row, column, value);
        changes.put(sheet + "!" + row + ":" + column, change);
    }
}
