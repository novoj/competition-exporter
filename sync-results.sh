#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 || $# -gt 2 || ( $# -eq 2 && $2 != --dry-run ) || $1 == --help ]]; then
    echo "Použití: $0 URL_PDF [--dry-run]" >&2
    exit 2
fi

project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
jar_path="$project_dir/target/competition-exporter.jar"
credentials_path="$project_dir/.local-secrets/google-service-account.json"
spreadsheet_id="1GsZV_E4kWO1Ila3yKu54H2_FXfOp5k94U9zHhZZXpwM"

if [[ ! -r "$credentials_path" ]]; then
    echo "Chybí čitelný klíč: $credentials_path" >&2
    exit 1
fi
if [[ ! -f "$jar_path" ]]; then
    (cd "$project_dir" && mvn -q package)
fi

java -jar "$jar_path" "$1" PARDU "$spreadsheet_id" "$credentials_path" "${@:2}"
