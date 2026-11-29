package net.novoj.competition;

import com.google.auth.oauth2.ServiceAccountCredentials;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Helper of the competition-import skill. Run from the project root.
 * pdf URL           - prints the club section of the PDF (read-only)
 * plan URL          - prints parsed results and planned sheet changes (read-only)
 * backup FILE       - saves the whole spreadsheet including grid data (read-only, never overwrites)
 * rename OLD NEW    - renames a person on attendance and all discipline sheets, matching OLD like the sync does,
 *                     i.e. regardless of word order, case and diacritics (WRITES)
 */
public class SheetTool {
    private static final String ID = "1GsZV_E4kWO1Ila3yKu54H2_FXfOp5k94U9zHhZZXpwM";
    private static final Path KEY = Path.of(".local-secrets/google-service-account.json");
    private static final String CLUB = "PARDU";

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "pdf" -> pdf(args[1]);
            case "plan" -> plan(args[1]);
            case "backup" -> backup(Path.of(args[1]));
            case "rename" -> rename(args[1], args[2]);
            default -> throw new IllegalArgumentException("Unknown command: " + args[0]);
        }
    }

    private static void pdf(String url) throws Exception {
        try (var input = URI.create(url).toURL().openStream();
             var document = Loader.loadPDF(input.readAllBytes())) {
            boolean inClub = false;
            for (String line : new PDFTextStripper().getText(document).split("\\R")) {
                if (line.contains("Výsledky -")) inClub = line.contains(CLUB);
                if (inClub) System.out.println(line);
            }
        }
    }

    private static void plan(String url) throws Exception {
        Set<String> inactive = new LinkedHashSet<>();
        for (String line : Files.readAllLines(Path.of("inactive-competitors.txt"))) {
            if (!line.isBlank() && !line.startsWith("#")) inactive.add(line.trim());
        }
        var data = new PDFParser(url, CLUB).parse();
        System.out.println("TITLE: " + data.competitionTitle().replace("\n", " | "));
        data.results().stream()
            .sorted(Comparator.comparing(CompetitorResult::competitorName).thenComparing(CompetitorResult::discipline))
            .forEach(r -> System.out.println("RESULT " + r.competitorName() + " | " + r.discipline() + " | " + r.resultTime()));
        try (GoogleSheets sheets = new GoogleSheets(ID, KEY)) {
            var snapshot = sheets.read();
            // In-memory store: it prints the layouts and never writes.
            var printing = new SheetsSynchronizer.Store() {
                public Map<String, SheetsSynchronizer.Sheet> read() { return snapshot; }
                public void prepare(List<SheetsSynchronizer.Layout> layouts,
                                    Map<String, SheetsSynchronizer.Sheet> current) {
                    for (var layout : layouts) {
                        if (layout.create()) System.out.println("NEW SHEET " + layout.title());
                        if (!layout.addNames().isEmpty())
                            System.out.println("ADD " + layout.title() + " " + layout.addNames());
                        for (int row : layout.deleteRows())
                            System.out.println("DELETE " + layout.title() + " row " + row + " "
                                + current.get(layout.title()).rows().get(row - 1));
                    }
                }
                public void write(List<SheetsSynchronizer.Cell> cells) { }
                public void finish(List<SheetsSynchronizer.Layout> layouts) { }
            };
            var report = new SheetsSynchronizer(printing, inactive).synchronize(data, Set.of(), false);
            System.out.println(report);
            var attendance = snapshot.get(SheetsSynchronizer.ATTENDANCE).rows();
            for (int i = 3; i < attendance.size(); i++) {
                if (!attendance.get(i).isEmpty()) System.out.println("ROSTER " + attendance.get(i).get(0));
            }
        }
    }

    private static void backup(Path file) throws Exception {
        if (Files.exists(file)) throw new IllegalStateException("Backup already exists: " + file);
        var credentials = (ServiceAccountCredentials) ServiceAccountCredentials.fromStream(Files.newInputStream(KEY))
            .createScoped(List.of("https://www.googleapis.com/auth/spreadsheets.readonly"));
        credentials.refreshIfExpired();
        Files.createFile(file, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
            java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
        var request = HttpRequest.newBuilder(URI.create(
                "https://sheets.googleapis.com/v4/spreadsheets/" + ID + "?includeGridData=true"))
            .header("Authorization", "Bearer " + credentials.getAccessToken().getTokenValue()).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofFile(file));
        if (response.statusCode() != 200) {
            Files.delete(file);
            throw new IllegalStateException("Backup failed: HTTP " + response.statusCode());
        }
        System.out.println("Backup saved: " + file + " (" + Files.size(file) + " bytes)");
    }

    private static void rename(String oldName, String newName) throws Exception {
        try (GoogleSheets sheets = new GoogleSheets(ID, KEY)) {
            String oldKey = SheetsSynchronizer.normalized(oldName);
            String newKey = SheetsSynchronizer.normalized(newName);
            List<SheetsSynchronizer.Cell> cells = new ArrayList<>();
            Set<String> replaced = new LinkedHashSet<>();
            for (var entry : sheets.read().entrySet()) {
                String title = entry.getKey();
                if (!title.equals(SheetsSynchronizer.ATTENDANCE)
                    && !title.startsWith(SheetsSynchronizer.DISCIPLINE_PREFIX)) continue;
                var rows = entry.getValue().rows();
                int found = 0;
                for (int row = 0; row < rows.size(); row++) {
                    if (rows.get(row).isEmpty()) continue;
                    String name = rows.get(row).get(0);
                    String key = SheetsSynchronizer.normalized(name);
                    if (!key.equals(oldKey) && !key.equals(newKey)) continue;
                    found++;
                    if (!name.equals(newName)) {
                        cells.add(new SheetsSynchronizer.Cell(title, row + 1, 1, newName));
                        replaced.add(name);
                    }
                }
                if (found > 1) throw new IllegalStateException("Both or duplicate names on " + title);
            }
            if (cells.isEmpty()) throw new IllegalStateException("Nothing to rename: " + oldName);
            sheets.write(cells);
            System.out.println("Renamed " + cells.size() + " cells to " + newName + "; replaced spellings: " + replaced);
        }
    }
}
