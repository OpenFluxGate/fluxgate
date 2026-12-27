#!/usr/bin/env bash
set -euo pipefail
repo=${1:?absolute candidate Maven repository}
out=${2:?absolute output directory}
root=$(cd "$(dirname "$0")/../.." && pwd)
probe=(python3 "$root/.github/scripts/test-starter-consumer.py" --repository "$repo")
modern=(--java-home "$JAVA17_HOME" --java-home "$JAVA21_HOME" --java-home "$JAVA25_HOME")
legacy=(--java-home "$JAVA11_HOME" --java-home "$JAVA17_HOME" --java-home "$JAVA21_HOME")
"${probe[@]}" --boot 2.7.18 --output "$out/2.7.18" "${legacy[@]}"
"${probe[@]}" --boot 2.7.18 --aligned-boot2 --output "$out/2.7.18-aligned" "${legacy[@]}"
"${probe[@]}" --boot 3.5.16 --output "$out/3.5.16" "${modern[@]}"
"${probe[@]}" --boot 2.7.18 --adapters --output "$out/2.7.18-adapters" "${legacy[@]}"
"${probe[@]}" --boot 3.5.16 --adapters --output "$out/3.5.16-adapters" "${modern[@]}"
for boot in 4.0.10 4.1.3 4.2.0; do
  "${probe[@]}" --boot "$boot" --output "$out/$boot" "${modern[@]}"
  "${probe[@]}" --boot "$boot" --adapters --output "$out/$boot-adapters" "${modern[@]}"
done
bash "$root/.github/scripts/check-minimal-consumers.sh" "$repo" "$out"
