#!/bin/bash

# Script to process multiple competition PDFs from URLs listed in a file
# Usage: ./process-competitions.sh <excel-template-path> [urls-file]
#
# Arguments:
#   excel-template-path - Path to the Excel template file (e.g., /path/to/template.xlsx)
#   urls-file          - Path to file containing PDF URLs (optional, defaults to urls.txt)
#
# Example:
#   ./process-competitions.sh /tmp/Competition_results.xlsx urls.txt

set -e  # Exit on error

# Check if at least one argument is provided
if [ $# -lt 1 ]; then
    echo "Error: Missing required argument"
    echo ""
    echo "Usage: $0 <excel-template-path> [urls-file]"
    echo ""
    echo "Arguments:"
    echo "  excel-template-path  - Path to the Excel template file"
    echo "  urls-file           - Path to file containing PDF URLs (default: urls.txt)"
    echo ""
    echo "Example:"
    echo "  $0 /tmp/Competition_results.xlsx urls.txt"
    exit 1
fi

EXCEL_PATH="$1"
URLS_FILE="${2:-urls.txt}"
CLUB_NAME="PARDU"
JAR_PATH="target/competition-exporter.jar"

# Check if Excel file exists
if [ ! -f "$EXCEL_PATH" ]; then
    echo "Error: Excel template file not found: $EXCEL_PATH"
    exit 1
fi

# Check if URLs file exists
if [ ! -f "$URLS_FILE" ]; then
    echo "Error: URLs file not found: $URLS_FILE"
    exit 1
fi

# Check if JAR file exists
if [ ! -f "$JAR_PATH" ]; then
    echo "Error: JAR file not found: $JAR_PATH"
    echo "Please build the project first with: mvn clean package"
    exit 1
fi

echo "Competition Results Processor"
echo "============================="
echo "Excel template: $EXCEL_PATH"
echo "URLs file:      $URLS_FILE"
echo "Club name:      $CLUB_NAME"
echo ""

# Count total URLs
TOTAL_URLS=$(grep -c -v '^[[:space:]]*$' "$URLS_FILE" || true)
echo "Found $TOTAL_URLS URL(s) to process"
echo ""

# Process each URL
CURRENT=0
SUCCESS=0
FAILED=0

while IFS= read -r url || [ -n "$url" ]; do
    # Skip empty lines and comments
    [[ -z "$url" || "$url" =~ ^[[:space:]]*# ]] && continue

    CURRENT=$((CURRENT + 1))
    echo "----------------------------------------"
    echo "Processing [$CURRENT/$TOTAL_URLS]: $url"
    echo "----------------------------------------"

    if java -jar "$JAR_PATH" "$url" "$CLUB_NAME" "$EXCEL_PATH"; then
        SUCCESS=$((SUCCESS + 1))
        echo "✓ Successfully processed"
    else
        FAILED=$((FAILED + 1))
        echo "✗ Failed to process"
    fi
    echo ""
done < "$URLS_FILE"

echo "========================================"
echo "Processing complete!"
echo "========================================"
echo "Total:   $TOTAL_URLS"
echo "Success: $SUCCESS"
echo "Failed:  $FAILED"
echo ""
echo "Results saved to: $EXCEL_PATH"
