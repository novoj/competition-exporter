package net.novoj.competition;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Set;

/** Synchronizes results from one competition PDF into one Google spreadsheet. */
public class CompetitionExporter {
    public static void main(String[] args) {
        if (args.length < 4) {
            System.err.println("Usage: java -jar competition-exporter.jar <PDF_URL> <CLUB_NAME> <SPREADSHEET_ID> <SERVICE_ACCOUNT_JSON> [--dry-run] [--approve-new NAME] [--inactive-file PATH]");
            System.exit(1);
        }

        try {
            boolean dryRun = false;
            Set<String> approved = new LinkedHashSet<>();
            Path inactiveFile = Path.of("inactive-competitors.txt");
            for (int i = 4; i < args.length; i++) {
                switch (args[i]) {
                    case "--dry-run" -> dryRun = true;
                    case "--approve-new" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("Missing name after --approve-new");
                        approved.add(args[i]);
                    }
                    case "--inactive-file" -> {
                        if (++i >= args.length) throw new IllegalArgumentException("Missing path after --inactive-file");
                        inactiveFile = Path.of(args[i]);
                    }
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            Set<String> inactive = new LinkedHashSet<>();
            for (String line : Files.readAllLines(inactiveFile)) {
                String name = line.trim();
                if (!name.isEmpty() && !name.startsWith("#")) inactive.add(name);
            }
            PDFParser.ParsedData data = new PDFParser(args[0], args[1]).parse();
            if (data.results().isEmpty()) {
                throw new IllegalArgumentException("PDF contains no results for club " + args[1]);
            }
            // A missing title must never merge unrelated competitions into one column.
            String title = data.competitionTitle().equals("Unknown Competition")
                ? "PDF: " + args[0] : data.competitionTitle();
            try (GoogleSheets sheets = new GoogleSheets(args[2], Path.of(args[3]))) {
                SheetsSynchronizer.Report report = new SheetsSynchronizer(sheets, inactive)
                    .synchronize(new PDFParser.ParsedData(title, data.results()), approved, dryRun);
                System.out.printf("%s %d results; skipped %d; removed %d former-member rows; added %d roster cells; created %d discipline sheets.%n",
                    dryRun ? "Would synchronize" : "Synchronized", report.writtenResults(),
                    report.skippedResults(), report.removedRows(), report.addedRosterRows(), report.newSheets());
                if (!report.proposedNewNames().isEmpty()) {
                    System.out.println("Unknown names pending approval (not added): " + report.proposedNewNames());
                }
            }
        } catch (Exception e) {
            System.err.println("Synchronization failed: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
