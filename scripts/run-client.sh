#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
unset OPENAI_API_KEY
exec java -jar client/target/client-1.0.0-SNAPSHOT-shaded.jar
