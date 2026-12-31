#!/usr/bin/env bash
# Run from a NeqSim checkout with JAVA_HOME set to JDK 17, 21 or 25.
# Use the same benchmark source and JVM flags for both revisions.
set -euo pipefail
src="$(cd "$(dirname "$0")" && pwd)/ClassicMixingBenchmark.java"
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
mvn=(./mvnw -q -f neqsim-process/pom.xml)
"${mvn[@]}" compile dependency:build-classpath -DincludeScope=runtime -Dmdep.outputFile="$out/cp"
for artifact in org.openjdk.jmh:jmh-core:1.37 org.openjdk.jmh:jmh-generator-annprocess:1.37 \
  net.sf.jopt-simple:jopt-simple:5.0.4 org.apache.commons:commons-math3:3.6.1; do
  "${mvn[@]}" dependency:copy -Dartifact="$artifact" -DoutputDirectory="$out"
done
cp="$out:$out/*:neqsim-process/target/classes:$(cat "$out/cp")"
"$JAVA_HOME/bin/javac" --release 17 -cp "$cp" -d "$out" \
  -processor org.openjdk.jmh.generators.BenchmarkProcessor "$src"
"$JAVA_HOME/bin/java" -cp "$cp" org.openjdk.jmh.Main ClassicMixingBenchmark \
  -bm avgt -tu us -f 3 -wi 5 -i 8 -w 1s -r 1s -prof gc "$@"
