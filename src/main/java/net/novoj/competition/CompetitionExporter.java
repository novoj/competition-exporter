package net.novoj.competition;

import java.io.IOException;

/**
 * Main CLI application for exporting competition results from PDF to Excel.
 *
 * Usage:
 *   java -jar competition-exporter.jar <PDF_URL> <CLUB_NAME> <EXCEL_TEMPLATE_PATH>
 *
 * Arguments:
 *   PDF_URL              - URL of the remote PDF file containing competition results
 *   CLUB_NAME            - Name of the club to extract results for (e.g., "PARDU")
 *   EXCEL_TEMPLATE_PATH  - Path to the Excel template file (e.g., "/tmp/template.xlsx")
 *
 * Example:
 *   java -jar competition-exporter.jar \
 *     https://polistime.cz/wp-content/uploads/2025/11/2025-11-08_Vysledky-klubu.pdf \
 *     PARDU \
 *     /tmp/template.xlsx
 */
public class CompetitionExporter {

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("Error: Invalid number of arguments");
            System.err.println();
            System.err.println("Usage: java -jar competition-exporter.jar <PDF_URL> <CLUB_NAME> <EXCEL_TEMPLATE_PATH>");
            System.err.println();
            System.err.println("Arguments:");
            System.err.println("  PDF_URL              - URL of the remote PDF file containing competition results");
            System.err.println("  CLUB_NAME            - Name of the club to extract results for (e.g., 'PARDU')");
            System.err.println("  EXCEL_TEMPLATE_PATH  - Path to the Excel template file (e.g., '/tmp/template.xlsx')");
            System.err.println();
            System.err.println("Example:");
            System.err.println("  java -jar competition-exporter.jar \\");
            System.err.println("    https://polistime.cz/wp-content/uploads/2025/11/2025-11-08_Vysledky-klubu.pdf \\");
            System.err.println("    PARDU \\");
            System.err.println("    /tmp/template.xlsx");
            System.exit(1);
        }

        String pdfUrl = args[0];
        String clubName = args[1];
        String excelPath = args[2];

        System.out.println("Competition Results Exporter");
        System.out.println("============================");
        System.out.println("PDF URL:        " + pdfUrl);
        System.out.println("Club:           " + clubName);
        System.out.println("Template Excel: " + excelPath);
        System.out.println();

        try {
            // Step 1: Parse PDF
            System.out.println("Step 1: Parsing PDF...");
            PDFParser parser = new PDFParser(pdfUrl, clubName);
            PDFParser.ParsedData parsedData = parser.parse();
            System.out.println("  - Found competition: " + parsedData.competitionTitle());
            System.out.println("  - Extracted " + parsedData.results().size() + " results");
            System.out.println();

            // Step 2: Process Excel
            System.out.println("Step 2: Processing Excel template...");
            ExcelProcessor excelProcessor = new ExcelProcessor(excelPath);
            excelProcessor.loadTemplate();
            System.out.println("  - Template loaded successfully");

            // Step 3: Add results
            System.out.println("Step 3: Adding results to Excel...");
            excelProcessor.processResults(parsedData);
            System.out.println("  - Results added to discipline sheets");

            // Step 4: Save
            System.out.println("Step 4: Saving Excel file...");
            excelProcessor.save();
            excelProcessor.close();
            System.out.println("  - File saved successfully");

            System.out.println();
            System.out.println("Export completed successfully!");

        } catch (IllegalArgumentException e) {
            System.err.println("Error: " + e.getMessage());
            System.exit(1);
        } catch (IOException e) {
            System.err.println("Error: Failed to process files");
            System.err.println("Details: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        } catch (Exception e) {
            System.err.println("Error: Unexpected error occurred");
            System.err.println("Details: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
