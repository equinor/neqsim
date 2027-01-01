# Raw LU for medium looped gas networks

Run `bash devtools/benchmarks/run_network_raw_lu.sh` from the repository root with a JDK 21
checkout containing commit `9f20b4c554df32fea54df62756edd584db7da293`. Fetch this commit if
using a shallow clone. Optionally set `NETWORK_CP` to precompiled process classes, resources
and dependencies. The script builds the previous workspace under a different class name
and injects a comparison adapter into a temporary copy of the same hydraulic Newton loop.

## Scope and rationale

For 48 through 60 unknown pressures, wrap the current double array and let ojAlgo's LU
copy it into its reusable row storage. Factor each changed matrix and solve one private
copy of the right-hand side in place. This avoids the intermediate dense matrix copy.
On a rejected or nonfinite result, retry the existing one-shot path. The public solver and
its singular-system behavior are unchanged. The workspace belongs to one hydraulic solve.

The bounds come from the [#6598](https://github.com/equinor/neqsim/issues/6598) study.
The duplicate-mode screen at 32 nodes gave a timing tie (two wins in four JVMs).
At 48 and 60 nodes the direct path won all four pairs in that screen. The square LU
factory in ojAlgo 57.7.0 switches from RawLU to DenseLU at 61. Above this range the
existing EJML paths remain in use. Recheck the range after dependency upgrades.

## Paired measurement on 1 January 2027

OpenJDK 21.0.13.1, Java 17 source and target, EJML 0.46.1, ojAlgo 57.7.0,
512 MiB fixed heap and two active processors per JVM on a shared host. The local
run used the exact base file from the source archive and the JDK compiler main class
with source and target 17 because the release 17 symbol file was unavailable.

The [network fixture](network_workspace.md) uses 55 bara SRK gas and bypasses every
four pipes. Time one fresh single-unit ProcessSystem.run including all Newton iterations.
Construction and reporting are excluded. Allocation counts only the calling thread.
Each of four JVMs rotates two copies of each backend through 12 warm-up batches
and 12 measured batches of four runs per mode. Take the median of batch means
per mode, average modes 0 and 2 for the previous workspace and 1 and 3 for the
candidate within each fork, then compare the medians of the four fork results.

| Free nodes | Previous ms | Candidate ms | Previous bytes | Candidate bytes | Faster forks |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 48 | 11.649 | 10.462 | 637820 | 619068 | 3/4 |
| 54 | 8.351 | 7.058 | 695647 | 672045 | 4/4 |
| 60 | 7.958 | 6.974 | 758024 | 728808 | 4/4 |

The first 48-node fork regressed from 13.917 to 14.053 ms. Absolute times varied
considerably on this host. These results apply to this particular one-unit process.
All runs took seven corrections and met the 1 Pa tolerance. The largest differences
in audited pressures and pipe flows were zero bar and 5.46e-12 kg/h respectively.
Maximum nodal imbalance was 7.28e-12 kg/h and row-scaled backward error was at most
1.96e-16. The focused NetworkLinearWorkspaceTest covers the boundaries, changing
pivots, input and result ownership and recovery after a singular system.

### Raw fork medians

Columns are free nodes, mode, milliseconds and allocated bytes per run.

```text
fork 0
bench 48 0 13.750 638408.0
bench 48 1 13.526 619656.0
bench 48 2 14.084 638408.0
bench 48 3 14.580 619656.0
bench 54 0 8.212 696513.0
bench 54 1 6.936 673580.0
bench 54 2 6.959 697276.0
bench 54 3 6.387 673194.0
bench 60 0 6.830 758024.0
bench 60 1 6.184 728808.0
bench 60 2 6.898 758024.0
bench 60 3 5.833 728808.0
fork 1
bench 48 0 12.467 636888.0
bench 48 1 12.140 618136.0
bench 48 2 12.982 636888.0
bench 48 3 11.985 618136.0
bench 54 0 16.126 694400.0
bench 54 1 13.466 670704.0
bench 54 2 13.974 694400.0
bench 54 3 13.464 670704.0
bench 60 0 11.420 758024.0
bench 60 1 11.720 728808.0
bench 60 2 12.580 758024.0
bench 60 3 10.964 728808.0
fork 2
bench 48 0 8.383 638408.0
bench 48 1 6.987 619656.0
bench 48 2 7.707 638408.0
bench 48 3 7.254 619656.0
bench 54 0 8.167 698048.0
bench 54 1 7.278 674352.0
bench 54 2 10.067 698048.0
bench 54 3 7.631 674352.0
bench 60 0 6.212 758024.0
bench 60 1 5.626 728808.0
bench 60 2 6.533 758024.0
bench 60 3 6.063 728808.0
fork 3
bench 48 0 9.632 637576.0
bench 48 1 9.181 618824.0
bench 48 2 11.516 636888.0
bench 48 3 8.543 618136.0
bench 54 0 6.517 694400.0
bench 54 1 5.103 670704.0
bench 54 2 6.348 694400.0
bench 54 3 5.800 670704.0
bench 60 0 8.933 757544.0
bench 60 1 8.150 728328.0
bench 60 2 9.171 757544.0
bench 60 3 7.729 728328.0
```
