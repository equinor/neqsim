#!/usr/bin/env bash
# From the repository root with JDK 21. NETWORK_CP can point to precompiled
# candidate classes, resources and dependencies instead of building with Maven.
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
if [[ -z "${NETWORK_CP:-}" ]]; then
  bash ./mvnw -f neqsim-process/pom.xml -DskipTests compile dependency:build-classpath \
    -Dmdep.outputFile="$work/cp.txt"
  NETWORK_CP="neqsim-process/target/classes:$(cat "$work/cp.txt")"
fi
src=neqsim-process/src/main/java/neqsim/process/equipment/network
# Only the temporary copy has a backend selector. Fail if the call site moves.
sed 's/NetworkLinearSolver.Workspace workspace = new NetworkLinearSolver.Workspace(nn)/BenchmarkSolver workspace = new BenchmarkSolver(nn)/' \
  "$src/LoopedPipeNetwork.java" > "$work/LoopedPipeNetwork.java"
test "$(grep -c 'new BenchmarkSolver(nn)' "$work/LoopedPipeNetwork.java")" -eq 1
javac --release 17 -proc:none -cp "$NETWORK_CP" -d "$work" "$work/LoopedPipeNetwork.java" \
  "$src/NetworkLinearSolver.java" devtools/benchmarks/NetworkWorkspaceBenchmark.java
echo 'Modes 0 current one-shot, 1 candidate reuse, 2 ojAlgo dense reuse, 3 EJML dense reuse'
echo 'bench freeNodes mode ms/run threadBytes/run'
for fork in 0 1 2 3; do
  echo "fork $fork"
  java -XX:ActiveProcessorCount=2 -Xms512m -Xmx512m -cp "$work:$NETWORK_CP" \
    neqsim.process.equipment.network.NetworkWorkspaceBenchmark "$fork"
done
