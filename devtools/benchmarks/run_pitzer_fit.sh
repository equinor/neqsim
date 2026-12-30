#!/usr/bin/env bash
# Run from the repository root with JDK 21 and the three jars on PITZER_CP.
# EJML core + ddense 0.46.1, ojAlgo 57.0.0. No production backend toggle.
set -euo pipefail
: "${PITZER_CP:?Set PITZER_CP to the three jar paths separated by colons}"
base=${1:-9d059bad6df8a9de01a0cb756d1500d57120f02f}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
src=neqsim-process/src/main/java/neqsim
fit=$src/thermo/phase/PitzerBinaryVolumetricRegression.java
git show "$base:$fit" > "$work/base.java"
cp "$fit" "$work/reuse.java"
javac --release 17 -cp "$PITZER_CP" -d "$work/common" \
  "$src"/util/util/ArrayUtils.java \
  "$src"/mathlib/linearalgebra/{EjmlLinearAlgebra,LinearAlgebra*,OjAlgoLinearAlgebra,Real*,Singular*}.java \
  "$src"/thermo/phase/{PitzerBinaryVolumetricModel,PitzerAttenuation}.java
cp="$work/common:$PITZER_CP"
for version in base reuse; do
  for backend in OjAlgo Ejml; do
    dir="$work/$version$backend"
    mkdir "$dir"
    sed -E "s/(OjAlgo|Ejml)LinearAlgebra/${backend}LinearAlgebra/g" "$work/$version.java" > "$dir/${fit##*/}"
    javac --release 17 -cp "$cp" -d "$dir" "$dir/${fit##*/}" devtools/benchmarks/PitzerFitBenchmark.java
  done
done
echo 'variant ns/fit bytes/fit'
for fork in {1..5}; do
  while read -r variant; do
    printf '%s ' "$variant"
    java -Xms256m -Xmx256m -XX:ActiveProcessorCount=2 -cp "$work/$variant:$cp" PitzerFitBenchmark
  done < <(printf '%s\n' {base,reuse}{OjAlgo,Ejml} | shuf)
done
