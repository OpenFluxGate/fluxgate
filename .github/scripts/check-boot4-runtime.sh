#!/usr/bin/env bash
# Include optional artifacts declared by the starter. The resolved tree is used for version checks,
# and the verbose tree also exposes a runtime MVC edge hidden by Maven conflict resolution.
set -euo pipefail
module=fluxgate-spring-boot4-starter
tree=org.apache.maven.plugins:maven-dependency-plugin:3.8.1:tree
./mvnw -B -ntp -pl "$module" -am "$tree" -Dscope=runtime -DoutputType=json -DoutputFile=target/boot4-runtime.json "$@"
./mvnw -B -ntp -pl "$module" -am "$tree" -Dscope=runtime -Dverbose -DoutputFile=target/boot4-runtime.txt "$@"
python3 .github/scripts/check-boot4-dependencies.py "$module/target/boot4-runtime.json" "$module/target/boot4-runtime.txt"
