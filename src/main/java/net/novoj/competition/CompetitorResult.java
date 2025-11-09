package net.novoj.competition;

/**
 * Represents a single competitor result from the PDF.
 * Contains the competitor name, discipline, and result time.
 */
public record CompetitorResult(
    String competitorName,  // e.g., "VESELÝ Jan (2011)"
    String discipline,      // e.g., "50 PP"
    String resultTime       // e.g., "00:14,00"
) {
    /**
     * Extracts the name without birth year for matching purposes.
     * @return Name without the year in brackets
     */
    public String getNameWithoutYear() {
        int bracketIndex = competitorName.indexOf('(');
        if (bracketIndex > 0) {
            return competitorName.substring(0, bracketIndex).trim();
        }
        return competitorName.trim();
    }
}
