#!/usr/bin/env bash
# Run at repository root with JDK 21. Compare the old and new workspaces in the same Newton loop.
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
src=neqsim-process/src/main/java/neqsim/process/equipment/network
base=${1:-9f20b4c554df32fea54df62756edd584db7da293}
if [[ -z "${NETWORK_CP:-}" ]]; then
  bash ./mvnw -f neqsim-process/pom.xml -DskipTests compile dependency:build-classpath \
    -Dmdep.outputFile="$work/cp.txt"
  NETWORK_CP="neqsim-process/target/classes:$(cat "$work/cp.txt")"
fi
git show "$base:$src/NetworkLinearSolver.java" | sed 's/NetworkLinearSolver/PreviousNetworkLinearSolver/g' \
  > "$work/PreviousNetworkLinearSolver.java"
sed 's/NetworkLinearSolver.Workspace workspace = new NetworkLinearSolver.Workspace(nn)/BenchmarkSolver workspace = new BenchmarkSolver(nn)/' \
  "$src/LoopedPipeNetwork.java" > "$work/LoopedPipeNetwork.java"
test "$(grep -c 'new BenchmarkSolver(nn)' "$work/LoopedPipeNetwork.java")" -eq 1
# Keep the merged fixture and audit. Rotate two copies of each mode to expose order effects.
sed -e 's/{16, 48, 128}/{48, 54, 60}/' \
    -e 's/BenchmarkSolver.mode = mode;/BenchmarkSolver.mode = mode % 2;/' \
    -e '/private NetworkLinearSolver.Workspace candidate;/a\
  private PreviousNetworkLinearSolver.Workspace previous;' \
    -e '/this.n = n;/a\
    if (mode == 0) previous = new PreviousNetworkLinearSolver.Workspace(n);' \
    -e 's/y = NetworkLinearSolver.solve(m, r, n);/y = previous.solve(m, r);/' \
    devtools/benchmarks/NetworkWorkspaceBenchmark.java > "$work/NetworkWorkspaceBenchmark.java"
grep -q 'y = previous.solve' "$work/NetworkWorkspaceBenchmark.java"
javac --release 17 -proc:none -cp "$NETWORK_CP" -d "$work" "$work"/*.java "$src/NetworkLinearSolver.java"
echo 'bench freeNodes mode ms/run threadBytes/run (0,2 previous and 1,3 candidate)'
for fork in 0 1 2 3; do
  echo "fork $fork"
  java -XX:ActiveProcessorCount=2 -Xms512m -Xmx512m -cp "$work:$NETWORK_CP" \
    neqsim.process.equipment.network.NetworkWorkspaceBenchmark "$fork"
done
