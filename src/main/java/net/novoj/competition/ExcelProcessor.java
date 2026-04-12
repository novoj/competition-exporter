package net.novoj.competition;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.*;
import java.util.*;

/**
 * Processes Excel files to add competition results.
 * Creates new sheets for disciplines if needed, or adds columns to existing sheets.
 */
public class ExcelProcessor {

    private final String templatePath;
    private Workbook workbook;
    private Sheet templateSheet;
    private List<String> templateCompetitorNames;

    public ExcelProcessor(String templatePath) {
        this.templatePath = templatePath;
    }

    /**
     * Loads the Excel template file.
     * @throws IOException if file cannot be read
     */
    public void loadTemplate() throws IOException {
        ZipSecureFile.setMinInflateRatio(0.005);
        try (FileInputStream fis = new FileInputStream(templatePath)) {
            workbook = new XSSFWorkbook(fis);
            templateSheet = workbook.getSheetAt(0);
            templateCompetitorNames = loadCompetitorNames();
        }
    }

    /**
     * Loads competitor names from the first column of the template sheet.
     * Assumes first row is header with "Závodník".
     */
    private List<String> loadCompetitorNames() {
        List<String> names = new ArrayList<>();

        // Skip header row (row 0), start from row 1
        for (int i = 1; i <= templateSheet.getLastRowNum(); i++) {
            Row row = templateSheet.getRow(i);
            if (row != null) {
                Cell cell = row.getCell(0);
                if (cell != null && cell.getCellType() == CellType.STRING) {
                    String name = cell.getStringCellValue();
                    if (name != null && !name.trim().isEmpty()) {
                        names.add(name.trim());
                    }
                }
            }
        }

        return names;
    }

    /**
     * Processes competition results and updates the Excel file.
     * Groups results by discipline and creates/updates sheets accordingly.
     *
     * @param parsedData Parsed data from PDF containing competition title and results
     * @throws IOException if file operations fail
     */
    public void processResults(PDFParser.ParsedData parsedData) throws IOException {
        System.out.println("Processing " + parsedData.results().size() + " total results");

        // Validate that all competitor names can be matched
        validateCompetitorNames(parsedData.results());

        // Group results by discipline
        Map<String, List<CompetitorResult>> resultsByDiscipline = new HashMap<>();
        for (CompetitorResult result : parsedData.results()) {
            resultsByDiscipline.computeIfAbsent(result.discipline(), k -> new ArrayList<>()).add(result);
        }

        System.out.println("Grouped into " + resultsByDiscipline.size() + " disciplines: " + resultsByDiscipline.keySet());

        // Process each discipline
        for (Map.Entry<String, List<CompetitorResult>> entry : resultsByDiscipline.entrySet()) {
            String discipline = entry.getKey();
            List<CompetitorResult> results = entry.getValue();

            System.out.println("Processing discipline '" + discipline + "' with " + results.size() + " results");

            Sheet disciplineSheet = getOrCreateDisciplineSheet(discipline, parsedData.competitionTitle());
            addResultsToSheet(disciplineSheet, results, parsedData.competitionTitle());
        }
    }

    /**
     * Validates that all competitor names from PDF can be matched to template names.
     * Prints warnings for unmatched names but does not throw an exception.
     */
    private void validateCompetitorNames(List<CompetitorResult> results) {
        Set<String> uniqueCompetitors = new HashSet<>();
        List<String> unmatchedNames = new ArrayList<>();

        for (CompetitorResult result : results) {
            if (uniqueCompetitors.add(result.competitorName())) {
                int rowIndex = NameMatcher.findMatchingRow(result.competitorName(), templateCompetitorNames);
                if (rowIndex < 0) {
                    unmatchedNames.add(result.competitorName());
                }
            }
        }

        if (!unmatchedNames.isEmpty()) {
            System.err.println("WARNING: The following competitors from PDF could not be matched to template:");
            for (String name : unmatchedNames) {
                System.err.println("  - " + name);
            }
            System.err.println("These competitors will be skipped.");
        }

        int matchedCount = uniqueCompetitors.size() - unmatchedNames.size();
        System.out.println("✓ Matched " + matchedCount + " out of " + uniqueCompetitors.size() + " competitors to template");
    }

    /**
     * Gets existing sheet for discipline or creates a new one by copying from template.
     *
     * @param discipline Name of the discipline
     * @param competitionTitle Title of the competition for the first column header
     * @return Sheet for the discipline
     */
    private Sheet getOrCreateDisciplineSheet(String discipline, String competitionTitle) {
        // Sanitize sheet name - Excel doesn't allow: / \ ? * [ ] :
        String sanitizedName = sanitizeSheetName(discipline);

        Sheet sheet = workbook.getSheet(sanitizedName);

        if (sheet == null) {
            // Create new sheet
            sheet = workbook.createSheet(sanitizedName);

            // Copy competitor names from template
            copyCompetitorNamesColumn(sheet);
        }

        return sheet;
    }

    /**
     * Sanitizes a sheet name by replacing invalid characters.
     * Excel sheet names cannot contain: / \ ? * [ ] :
     * Also, sheet names must be <= 31 characters.
     */
    private String sanitizeSheetName(String name) {
        // Replace forward slashes with dashes
        String sanitized = name.replace("/", "-");

        // Replace other invalid characters
        sanitized = sanitized.replaceAll("[\\\\?*\\[\\]:]", "-");

        // Trim to 31 characters (Excel limit)
        if (sanitized.length() > 31) {
            sanitized = sanitized.substring(0, 31);
        }

        return sanitized;
    }

    /**
     * Copies the competitor names column from template sheet to a new sheet.
     */
    private void copyCompetitorNamesColumn(Sheet targetSheet) {
        // Copy header
        Row headerRow = targetSheet.createRow(0);
        Cell headerCell = headerRow.createCell(0);
        headerCell.setCellValue("Závodník");

        // Copy cell style if available
        Row templateHeaderRow = templateSheet.getRow(0);
        if (templateHeaderRow != null) {
            Cell templateHeaderCell = templateHeaderRow.getCell(0);
            if (templateHeaderCell != null) {
                CellStyle style = workbook.createCellStyle();
                style.cloneStyleFrom(templateHeaderCell.getCellStyle());
                headerCell.setCellStyle(style);
            }
        }

        // Copy competitor names
        for (int i = 0; i < templateCompetitorNames.size(); i++) {
            Row row = targetSheet.createRow(i + 1);
            Cell cell = row.createCell(0);
            cell.setCellValue(templateCompetitorNames.get(i));

            // Copy cell style if available
            Row templateRow = templateSheet.getRow(i + 1);
            if (templateRow != null) {
                Cell templateCell = templateRow.getCell(0);
                if (templateCell != null) {
                    CellStyle style = workbook.createCellStyle();
                    style.cloneStyleFrom(templateCell.getCellStyle());
                    cell.setCellStyle(style);
                }
            }
        }
    }

    /**
     * Adds results to a discipline sheet in a new column.
     *
     * @param sheet Sheet to add results to
     * @param results List of results for this discipline
     * @param competitionTitle Title for the column header
     */
    private void addResultsToSheet(Sheet sheet, List<CompetitorResult> results, String competitionTitle) {
        // Find the next available column
        int columnIndex = findNextAvailableColumn(sheet);

        // Add column header
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            headerRow = sheet.createRow(0);
        }
        Cell headerCell = headerRow.createCell(columnIndex);
        headerCell.setCellValue(competitionTitle);

        // Add results by matching names
        int matchedCount = 0;
        for (CompetitorResult result : results) {
            int rowIndex = NameMatcher.findMatchingRow(result.competitorName(), templateCompetitorNames);

            if (rowIndex >= 0) {
                // rowIndex is 0-based in the list, but we need to add 1 for Excel (header is row 0)
                Row row = sheet.getRow(rowIndex + 1);
                if (row == null) {
                    row = sheet.createRow(rowIndex + 1);
                }

                Cell cell = row.createCell(columnIndex);
                cell.setCellValue(result.resultTime());
                matchedCount++;
            } else {
                System.err.println("Warning: Could not find matching name for: " + result.competitorName());
            }
        }

        System.out.println("  Added " + matchedCount + " results to sheet '" + sheet.getSheetName() + "'");

        // Auto-size the new column
        sheet.autoSizeColumn(columnIndex);
    }

    /**
     * Finds the next available column index in a sheet.
     */
    private int findNextAvailableColumn(Sheet sheet) {
        Row headerRow = sheet.getRow(0);
        if (headerRow == null) {
            return 1; // First column after competitor names
        }

        int maxColumn = 0;
        for (Cell cell : headerRow) {
            if (cell.getColumnIndex() > maxColumn) {
                maxColumn = cell.getColumnIndex();
            }
        }

        return maxColumn + 1;
    }

    /**
     * Saves the modified workbook to the same file.
     * @throws IOException if file cannot be written
     */
    public void save() throws IOException {
        System.out.println("Saving workbook to: " + templatePath);
        try (FileOutputStream fos = new FileOutputStream(templatePath)) {
            workbook.write(fos);
        }
    }

    /**
     * Closes the workbook and releases resources.
     * @throws IOException if resources cannot be closed
     */
    public void close() throws IOException {
        if (workbook != null) {
            workbook.close();
        }
    }
}
