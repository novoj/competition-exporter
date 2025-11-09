package net.novoj.competition;

import java.util.*;

/**
 * Utility class for matching competitor names between PDF and Excel.
 * Names are compared by splitting into words, lowercasing (Czech locale),
 * and comparing regardless of word order.
 */
public class NameMatcher {

    private static final Locale CZECH_LOCALE = new Locale("cs", "CZ");

    // Maximum Levenshtein distance to consider names similar (allows for typos)
    private static final int MAX_LEVENSHTEIN_DISTANCE = 2;

    /**
     * Checks if two names match by comparing their words regardless of order.
     * Both names are split into words, lowercased using Czech locale, and compared as sets.
     * If exact match fails, tries fuzzy matching using Levenshtein distance.
     *
     * @param name1 First name to compare
     * @param name2 Second name to compare
     * @return true if names match, false otherwise
     */
    public static boolean namesMatch(String name1, String name2) {
        if (name1 == null || name2 == null) {
            return false;
        }

        Set<String> words1 = extractWords(name1);
        Set<String> words2 = extractWords(name2);

        // Try exact match first
        if (words1.equals(words2)) {
            return true;
        }

        // If sets have different sizes, they can't match
        if (words1.size() != words2.size()) {
            return false;
        }

        // Try fuzzy matching using Levenshtein distance
        return fuzzyMatch(words1, words2);
    }

    /**
     * Performs fuzzy matching between two sets of words using Levenshtein distance.
     * Each word in set1 must have a close match in set2.
     *
     * @param words1 First set of words
     * @param words2 Second set of words
     * @return true if all words have close matches
     */
    private static boolean fuzzyMatch(Set<String> words1, Set<String> words2) {
        List<String> list1 = new ArrayList<>(words1);
        List<String> list2 = new ArrayList<>(words2);

        // Try to find a matching for each word in list1 to a word in list2
        boolean[] used = new boolean[list2.size()];

        for (String word1 : list1) {
            boolean foundMatch = false;

            for (int i = 0; i < list2.size(); i++) {
                if (used[i]) continue;

                String word2 = list2.get(i);
                int distance = levenshteinDistance(word1, word2);

                if (distance <= MAX_LEVENSHTEIN_DISTANCE) {
                    used[i] = true;
                    foundMatch = true;
                    break;
                }
            }

            if (!foundMatch) {
                return false;
            }
        }

        return true;
    }

    /**
     * Calculates the Levenshtein distance between two strings.
     * The Levenshtein distance is the minimum number of single-character edits
     * (insertions, deletions, or substitutions) required to change one word into another.
     *
     * @param s1 First string
     * @param s2 Second string
     * @return The Levenshtein distance
     */
    private static int levenshteinDistance(String s1, String s2) {
        int len1 = s1.length();
        int len2 = s2.length();

        int[][] dp = new int[len1 + 1][len2 + 1];

        for (int i = 0; i <= len1; i++) {
            dp[i][0] = i;
        }

        for (int j = 0; j <= len2; j++) {
            dp[0][j] = j;
        }

        for (int i = 1; i <= len1; i++) {
            for (int j = 1; j <= len2; j++) {
                int cost = (s1.charAt(i - 1) == s2.charAt(j - 1)) ? 0 : 1;

                dp[i][j] = Math.min(
                    Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                );
            }
        }

        return dp[len1][len2];
    }

    /**
     * Extracts and normalizes words from a name string.
     * Removes birth year in brackets, splits by whitespace, and lowercases using Czech locale.
     *
     * @param name Name to process
     * @return Set of normalized words
     */
    private static Set<String> extractWords(String name) {
        // Remove birth year in brackets if present
        String nameWithoutYear = name;
        int bracketIndex = name.indexOf('(');
        if (bracketIndex > 0) {
            nameWithoutYear = name.substring(0, bracketIndex).trim();
        }

        // Split by whitespace and lowercase each word
        String[] words = nameWithoutYear.split("\\s+");
        Set<String> wordSet = new HashSet<>();

        for (String word : words) {
            String normalized = word.toLowerCase(CZECH_LOCALE).trim();
            if (!normalized.isEmpty()) {
                wordSet.add(normalized);
            }
        }

        return wordSet;
    }

    /**
     * Finds a matching row index in the competitor list.
     *
     * @param competitorName Name from PDF to find
     * @param templateNames List of names from Excel template
     * @return Index of matching row, or -1 if not found
     */
    public static int findMatchingRow(String competitorName, List<String> templateNames) {
        for (int i = 0; i < templateNames.size(); i++) {
            if (namesMatch(competitorName, templateNames.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
