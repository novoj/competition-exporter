package net.novoj.competition;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;

/**
 * Debug utility to examine PDF structure and content.
 */
public class PDFDebugger {

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.err.println("Usage: java PDFDebugger <PDF_URL>");
            System.exit(1);
        }

        String pdfUrl = args[0];
        String clubName = args.length > 1 ? args[1] : null;

        try (InputStream inputStream = URI.create(pdfUrl).toURL().openStream();
             PDDocument document = Loader.loadPDF(inputStream.readAllBytes())) {

            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(document);

            System.out.println("=== FULL PDF TEXT ===");
            System.out.println(text);
            System.out.println("\n=== END OF PDF TEXT ===\n");

            if (clubName != null) {
                System.out.println("\n=== SEARCHING FOR CLUB: " + clubName + " ===");
                String[] lines = text.split("\\r?\\n");
                for (int i = 0; i < lines.length; i++) {
                    if (lines[i].contains(clubName)) {
                        System.out.println("Found at line " + i + ": " + lines[i]);
                        // Print surrounding lines
                        System.out.println("Context (5 lines before and after):");
                        for (int j = Math.max(0, i - 5); j < Math.min(lines.length, i + 20); j++) {
                            System.out.println(j + ": " + lines[j]);
                        }
                        break;
                    }
                }
            }
        }
    }
}
