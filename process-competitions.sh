#!/usr/bin/env bash
# Usage: ./process-competitions.sh SPREADSHEET_ID SERVICE_ACCOUNT_JSON [URLS_FILE] [CLUB_NAME]
set -u

if [ "$#" -lt 2 ]; then
    echo "Usage: $0 SPREADSHEET_ID SERVICE_ACCOUNT_JSON [URLS_FILE] [CLUB_NAME]" >&2
    exit 1
fi

SPREADSHEET_ID="$1"
CREDENTIALS="$2"
URLS_FILE="${3:-urls.txt}"
CLUB_NAME="${4:-PARDU}"
JAR_PATH="target/competition-exporter.jar"

if [ ! -r "$CREDENTIALS" ] || [ ! -r "$URLS_FILE" ] || [ ! -f "$JAR_PATH" ]; then
    echo "Credentials, URL list, or built JAR is missing. Build with: mvn package" >&2
    exit 1
fi

success=0
failed=0
while IFS= read -r url || [ -n "$url" ]; do
    [[ "$url" =~ ^[[:space:]]*(#|$) ]] && continue
    echo "Processing: $url"
    if java -jar "$JAR_PATH" "$url" "$CLUB_NAME" "$SPREADSHEET_ID" "$CREDENTIALS"; then
        success=$((success + 1))
    else
        failed=$((failed + 1))
    fi
done < "$URLS_FILE"

echo "Completed: $success succeeded, $failed failed"
[ "$failed" -eq 0 ]
