package net.novoj.competition;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser for extracting competition results from PDF files.
 * Parses competitor names, disciplines, and result times based on the specified club.
 */
public class PDFParser {

    // Pattern to match club section headers like "Výsledky - PARDU (KP Pardubice)"
    private static final Pattern CLUB_HEADER_PATTERN = Pattern.compile("Výsledky\\s*-\\s*([^(]+)\\s*\\(");

    // Pattern to match competition title with location: "Title - DD. month YYYY Location"
    private static final Pattern COMPETITION_TITLE_WITH_LOCATION = Pattern.compile("([^-]+)-\\s*(\\d+)\\.\\s*(\\S+)\\s+(\\d{4})\\s+(.+)");

    // Pattern to match competition title without location: "Title - DD. month YYYY"
    private static final Pattern COMPETITION_TITLE_WITHOUT_LOCATION = Pattern.compile("([^-]+)-\\s*(\\d+)\\.\\s*(\\S+)\\s+(\\d{4})\\s*$");

    // Newer PDFs use a numeric date, e.g. "Česká liga mládeže 3. kolo - 18.4.2026 Pardubice".
    private static final Pattern COMPETITION_TITLE_NUMERIC_DATE = Pattern.compile("^(.+?)\\s+-\\s+(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})(?:\\s+(.+))?$");

    // Some PDFs put the title on its own line and the date first on the next one: "24. října 2026 - Rumburk".
    private static final Pattern COMPETITION_DATE_LINE = Pattern.compile("^(\\d{1,2})\\.\\s*(\\S+)\\s+(\\d{4})\\s+-\\s+(.+)$");

    // A two-day competition, title on its own line: "12. a 13. prosince 2026 Most". The last day identifies it.
    private static final Pattern COMPETITION_TWO_DAY_LINE = Pattern.compile("^\\d{1,2}\\.\\s*a\\s+(\\d{1,2})\\.\\s*(\\S+)\\s+(\\d{4})\\s+(.+)$");

    // Pattern to match competitor names with birth year like "VESELÝ Jan (2011)"
    private static final Pattern COMPETITOR_NAME_PATTERN = Pattern.compile("^(\\p{Lu}+(?:\\s+\\p{L}+)+)\\s*\\((\\d{4})\\)");

    // Pattern to match discipline like "2) 50 PP" or "8) 15/10 RP/PP"
    private static final Pattern DISCIPLINE_PATTERN = Pattern.compile("^\\d+\\)\\s+(.+)$");

    // Pattern to match time results like "00:14,00" or "DNF" or "DNS"
    private static final Pattern TIME_PATTERN = Pattern.compile("^(\\d{2}:\\d{2},\\d{2}|DNF|DNS|DQ)$");

    private final String pdfUrl;
    private final String clubName;

    public PDFParser(String pdfUrl, String clubName) {
        this.pdfUrl = pdfUrl;
        this.clubName = clubName;
    }

    /**
     * Parses the PDF and extracts competition results for the specified club.
     * @return ParsedData containing competition title and list of competitor results
     * @throws IOException if PDF cannot be read
     */
    public ParsedData parse() throws IOException {
        try (InputStream inputStream = URI.create(pdfUrl).toURL().openStream();
             PDDocument document = Loader.loadPDF(inputStream.readAllBytes())) {

            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(document);

            // Find competition title
            String competitionTitle = extractCompetitionTitle(text);

            // Find the club section
            String clubSection = extractClubSection(text);
            if (clubSection == null) {
                // Debug: print first 50 lines to understand structure
                System.err.println("DEBUG: Club section not found. First 50 lines of PDF:");
                String[] lines = text.split("\\r?\\n");
                for (int i = 0; i < Math.min(50, lines.length); i++) {
                    System.err.println(i + ": " + lines[i]);
                }
                throw new IllegalArgumentException("Club section not found for: " + clubName);
            }


            // Parse results from the club section
            List<CompetitorResult> results = parseClubSection(clubSection);

            // Remove duplicates - keep the best (lowest) time for each competitor-discipline pair
            results = removeDuplicates(results);

            System.out.println("Parsed " + results.size() + " unique results from PDF");

            return new ParsedData(competitionTitle, results);
        }
    }

    /**
     * Extracts the competition title from the PDF text.
     * Formats:
     * - "Title - DD. month YYYY Location" -> "Title\nLocation\nDD.MM.YYYY"
     * - "Title - DD. month YYYY" -> "Title\nDD.MM.YYYY"
     *
     * Strategy: Find the title line that appears before "Výsledky - CLUBNAME" section.
     */
    String extractCompetitionTitle(String text) {
        String[] lines = text.split("\\r?\\n");

        // Find the "Výsledky - CLUBNAME" line first
        int resultsLineIndex = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains("Výsledky -") && lines[i].contains(clubName)) {
                resultsLineIndex = i;
                break;
            }
        }

        if (resultsLineIndex == -1) {
            return "Unknown Competition";
        }

        // Search back to the latest page heading; a club section can start deep into a page.
        for (int i = resultsLineIndex - 1; i >= 0; i--) {
            String line = lines[i].trim();

            // Skip empty lines, page numbers, timestamps, and "Swim Meet Manager" lines
            if (line.isEmpty() ||
                line.matches("^\\d+$") || // Just a number (page number)
                line.matches(".*\\d{2}:\\d{2}:\\d{2}.*") || // Contains timestamp
                line.contains("Swim Meet Manager") ||
                line.contains("https://") ||
                line.startsWith("Závodník")) {
                continue;
            }

            Matcher dateLine = COMPETITION_DATE_LINE.matcher(line);
            if (!dateLine.matches()) dateLine = COMPETITION_TWO_DAY_LINE.matcher(line);
            if (dateLine.matches() && convertMonthToNumber(dateLine.group(2)) > 0) {
                for (int j = i - 1; j >= 0; j--) {
                    String title = lines[j].trim();
                    if (title.isEmpty()) continue;
                    return String.format("%s\n%s\n%s.%d.%s", title, dateLine.group(4).trim(),
                        Integer.parseInt(dateLine.group(1)), convertMonthToNumber(dateLine.group(2)), dateLine.group(3));
                }
            }

            Matcher numeric = COMPETITION_TITLE_NUMERIC_DATE.matcher(line);
            if (numeric.matches()) {
                String title = numeric.group(1).trim();
                String date = Integer.parseInt(numeric.group(2)) + "." + Integer.parseInt(numeric.group(3)) + "." + numeric.group(4);
                String location = numeric.group(5);
                return location == null ? title + "\n" + date : title + "\n" + location.trim() + "\n" + date;
            }

            // Try pattern with location first
            Matcher matcher = COMPETITION_TITLE_WITH_LOCATION.matcher(line);
            if (matcher.find()) {
                String title = matcher.group(1).trim();
                String day = matcher.group(2);
                String month = matcher.group(3);
                String year = matcher.group(4);
                String location = matcher.group(5).trim();

                // Validate that the location is reasonable (not a page footer artifact)
                if (location.length() > 2 && !location.matches(".*\\d{2}:\\d{2}.*")) {
                    int monthNumber = convertMonthToNumber(month);
                    return String.format("%s\n%s\n%s.%d.%s", title, location, day, monthNumber, year);
                }
            }

            // Try pattern without location
            matcher = COMPETITION_TITLE_WITHOUT_LOCATION.matcher(line);
            if (matcher.find()) {
                String title = matcher.group(1).trim();
                String day = matcher.group(2);
                String month = matcher.group(3);
                String year = matcher.group(4);

                int monthNumber = convertMonthToNumber(month);
                return String.format("%s\n%s.%d.%s", title, day, monthNumber, year);
            }
        }

        return "Unknown Competition";
    }

    /**
     * Converts Czech month name to month number.
     */
    private int convertMonthToNumber(String monthName) {
        return switch (monthName.toLowerCase()) {
            case "ledna" -> 1;
            case "února" -> 2;
            case "března" -> 3;
            case "dubna" -> 4;
            case "května" -> 5;
            case "června" -> 6;
            case "července" -> 7;
            case "srpna" -> 8;
            case "září" -> 9;
            case "října" -> 10;
            case "listopadu" -> 11;
            case "prosince" -> 12;
            default -> 0;
        };
    }

    /**
     * Extracts the section of text for the specified club.
     */
    private String extractClubSection(String text) {
        String[] lines = text.split("\\r?\\n");
        StringBuilder clubSection = new StringBuilder();
        boolean inClubSection = false;

        for (String line : lines) {
            // Check if this is our club header
            Matcher headerMatcher = CLUB_HEADER_PATTERN.matcher(line);
            if (headerMatcher.find()) {
                String foundClub = headerMatcher.group(1).trim();
                if (foundClub.equals(clubName)) {
                    inClubSection = true;
                    clubSection.append(line).append("\n");
                    continue;
                } else if (inClubSection) {
                    // We've reached a different club section, stop
                    break;
                }
            }

            if (inClubSection) {
                // Check if we've reached another club's section
                if (headerMatcher.matches() && !headerMatcher.group(1).trim().equals(clubName)) {
                    break;
                }
                clubSection.append(line).append("\n");
            }
        }

        return inClubSection ? clubSection.toString() : null;
    }

    /**
     * Parses the club section to extract competitor results.
     * Format with dash: "2) 50 PP - 1/5 00:53,83 21 17. -"
     *   => discipline_name - lane result_time points place improvement
     * Format without dash: "4) 400 PP 05:59,51 2/8 06:01,73 114 5. 99,39%"
     *   => discipline_name registered_time lane result_time points place percentage
     */
    List<CompetitorResult> parseClubSection(String clubSection) {
        List<CompetitorResult> results = new ArrayList<>();
        String[] lines = clubSection.split("\\r?\\n");

        String currentCompetitorName = null;

        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("Jméno") || line.startsWith("čas")) {
                continue;
            }

            // Check if this line starts with a competitor name
            Matcher nameMatcher = COMPETITOR_NAME_PATTERN.matcher(line);
            String remainingLine;

            if (nameMatcher.find()) {
                // New competitor found
                currentCompetitorName = nameMatcher.group(1) + " (" + nameMatcher.group(2) + ")";
                remainingLine = line.substring(nameMatcher.end()).trim();
            } else if (currentCompetitorName != null && line.matches("^\\d+\\).*")) {
                // Continuation line for current competitor (starts with discipline number)
                remainingLine = line;
            } else {
                // Skip lines that don't match either pattern
                continue;
            }

            // Split by discipline markers (digit followed by closing parenthesis)
            // Use lookahead to keep the delimiter
            String[] disciplineParts = remainingLine.split("(?=\\d+\\))");

            for (String part : disciplineParts) {
                part = part.trim();
                if (part.isEmpty()) continue;

                if (!part.matches("^\\d+\\).*")) {
                    continue;
                }

                // Match discipline pattern: "number) discipline_name rest"
                // Discipline name can contain letters, numbers, and slashes (e.g., "50 PP", "15/10 RP/PP", "25 RP")
                Pattern discPattern = Pattern.compile("^\\d+\\)\\s+([\\dA-Z/]+(?:\\s+[\\dA-Z/]+)*)(?:\\s+(.*))?$");
                Matcher discMatcher = discPattern.matcher(part);

                if (!discMatcher.find()) {
                    continue;
                }

                String disciplineName = discMatcher.group(1).trim();
                String datapart = discMatcher.group(2) != null ? discMatcher.group(2).trim() : "";

                // Check if this entry has a dash (meaning no registered time)
                boolean hasDash = datapart.startsWith("-");

                // Find all times in the data part
                Pattern timePattern = Pattern.compile("\\d{2}:\\d{2},\\d{2}");
                Matcher timeMatcher = timePattern.matcher(datapart);

                List<String> times = new ArrayList<>();
                while (timeMatcher.find()) {
                    times.add(timeMatcher.group());
                }

                String resultTime = null;

                if (hasDash) {
                    // Format: "- lane time points place improvement"
                    // First time after dash is the result time
                    if (!times.isEmpty()) {
                        resultTime = times.get(0);
                    }
                } else {
                    // Format: "registered_time lane result_time points place percentage"
                    // or: "time1 lane time2 points place ..."
                    // Only the second time is a result; a lone registered time is followed by a status (CHS, DNF...)
                    if (times.size() >= 2) {
                        resultTime = times.get(1);
                    }
                }

                if (resultTime != null) {
                    results.add(new CompetitorResult(currentCompetitorName, disciplineName, resultTime));
                }
            }
        }

        return results;
    }

    /**
     * Removes duplicate results for the same competitor-discipline pair.
     * Keeps the best (lowest) time.
     */
    private List<CompetitorResult> removeDuplicates(List<CompetitorResult> results) {
        Map<String, CompetitorResult> bestResults = new HashMap<>();

        for (CompetitorResult result : results) {
            String key = result.competitorName() + "|" + result.discipline();

            if (!bestResults.containsKey(key)) {
                bestResults.put(key, result);
            } else {
                // Compare times and keep the better one
                CompetitorResult existing = bestResults.get(key);
                if (compareTime(result.resultTime(), existing.resultTime()) < 0) {
                    bestResults.put(key, result);
                }
            }
        }

        return new ArrayList<>(bestResults.values());
    }

    /**
     * Compares two time strings in format "MM:SS,DD".
     * Returns negative if time1 is better (lower), positive if time2 is better, 0 if equal.
     */
    private int compareTime(String time1, String time2) {
        // Convert time to comparable format (remove comma, treat as number)
        String t1 = time1.replace(":", "").replace(",", "");
        String t2 = time2.replace(":", "").replace(",", "");

        try {
            int val1 = Integer.parseInt(t1);
            int val2 = Integer.parseInt(t2);
            return Integer.compare(val1, val2);
        } catch (NumberFormatException e) {
            return time1.compareTo(time2);
        }
    }

    /**
     * Data structure to hold parsed PDF data.
     */
    public record ParsedData(String competitionTitle, List<CompetitorResult> results) {}
}
