package net.novoj.competition;

import java.nio.file.Path;

/** Synchronizes results from one competition PDF into one Google spreadsheet. */
public class CompetitionExporter {
    public static void main(String[] args) {
        if (args.length != 4) {
            System.err.println("Usage: java -jar competition-exporter.jar <PDF_URL> <CLUB_NAME> <SPREADSHEET_ID> <SERVICE_ACCOUNT_JSON>");
            System.exit(1);
        }

        try {
            PDFParser.ParsedData data = new PDFParser(args[0], args[1]).parse();
            if (data.results().isEmpty()) {
                throw new IllegalArgumentException("PDF contains no results for club " + args[1]);
            }
            // A missing title must never merge unrelated competitions into one column.
            String title = data.competitionTitle().equals("Unknown Competition")
                ? "PDF: " + args[0] : data.competitionTitle();
            try (GoogleSheets sheets = new GoogleSheets(args[2], Path.of(args[3]))) {
                SheetsSynchronizer.Report report = new SheetsSynchronizer(sheets)
                    .synchronize(new PDFParser.ParsedData(title, data.results()));
                System.out.printf("Synchronized %d results, added %d competitors, created %d discipline sheets.%n",
                    report.results(), report.newCompetitors(), report.newSheets());
            }
        } catch (Exception e) {
            System.err.println("Synchronization failed: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
