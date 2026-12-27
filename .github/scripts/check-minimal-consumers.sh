#!/usr/bin/env bash
# Resolve only the dependencies explicitly declared by each independent application.
set -euo pipefail
repo=${1:?absolute candidate Maven repository}
out=${2:?absolute output directory}
root=$(cd "$(dirname "$0")/../.." && pwd)
version=$(python3 -c 'import sys, xml.etree.ElementTree as E; print(E.parse(sys.argv[1]).findtext("{*}version"))' "$root/pom.xml")
classpath() {
  "$root/mvnw" -B -ntp -f "$1/pom.xml" "-Dmaven.repo.local=$repo" "-Dfluxgate.version=$version" \
    "-Dboot.version=$2" org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath "-Dmdep.outputFile=$1/libs.txt" > "$1/maven.log"
}
mkdir -p "$out/plain"
cp -R "$root/.github/tests/plain-sdk/." "$out/plain"
classpath "$out/plain" ""
libs=$(cat "$out/plain/libs.txt")
if [[ "$libs" == *"/org/springframework/"* ]]; then echo "Unexpected Spring dependency in the plain Java SDK"; exit 1; fi
"$JAVA11_HOME/bin/javac" --release 11 -cp "$libs" "$out/plain/PlainSdk.java"
for jvm in "$JAVA11_HOME" "$JAVA17_HOME" "$JAVA21_HOME"; do
  "$jvm/bin/java" -cp "$out/plain:$libs" PlainSdk
done
for boot in 4.0.10 4.1.3 4.2.0; do
  work="$out/minimal-$boot"
  mkdir -p "$work"
  cp -R "$root/.github/tests/boot4-minimal/." "$work"
  classpath "$work" "$boot"
  libs=$(cat "$work/libs.txt")
  "$JAVA17_HOME/bin/javac" --release 17 -cp "$libs" "$work/Minimal.java"
  "$JAVA17_HOME/bin/java" -cp "$work:$libs" Minimal --fluxgate.ratelimit.filter-order=19 \
    --fluxgate.ratelimit.mode=IN_MEMORY --fluxgate.reload.strategy=NONE
done
