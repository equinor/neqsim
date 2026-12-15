# Cubic volume solver benchmark

Run outside the checkout. This isolates the PhaseEos change on a common source-built NeqSim JAR. It checks numerical consistency and runtime. The synthetic grids do not measure experimental accuracy.

## Reproduce offline

Use Bash, an existing clone containing both Git revisions, a shaded NeqSim JAR and the ASM core JAR. Set REPO, JAR and ASM to their absolute paths and CANDIDATE to the commit containing the solver under test. Use an empty working directory with these three files. The measured setup used Temurin 21.0.13.1+2 on Linux, ASM 9.11.1, Python 3.12.16 and NumPy 2.3.5. Both classes target Java 8 and run on Java 21.

The comparison starts at the earlier PR head. The common JAR was built from master a64e3225872b266263a33153714f020e13d8da81, SHA-256 181589270a702d2dd9d30312f8295fbe7761d30afa09b0332b4e9d2f853f46ad. The measured candidate PhaseEos.java has Git blob 0c054a093a3634b1dd9e67bb6bf074fdcc2b269c. Record the actual blob hashes if replaying later edits.

```bash
set -eu
: "${REPO:?}" "${JAR:?}" "${ASM:?}" "${CANDIDATE:?}"
source_file=src/main/java/neqsim/thermo/phase/PhaseEos.java
baseline=474c1ca2487ed1739841e5459789afb449a8fb8f
mkdir before after classes
git -C "$REPO" show "$baseline:$source_file" >before/PhaseEos.java
git -C "$REPO" show "$CANDIDATE:$source_file" >after/PhaseEos.java
git hash-object before/PhaseEos.java after/PhaseEos.java
for variant in before after; do
  javac -proc:none --release 8 -cp "$JAR" -d "$variant" "$variant/PhaseEos.java"
done
cp VolumeBench.java.txt VolumeBench.java
javac -proc:none --release 8 -cp "$ASM:$JAR" -d classes VolumeBench.java
python3 fixtures.py.txt
flags=(-XX:ActiveProcessorCount=2 -XX:+UseSerialGC -Xms96m -Xmx256m)
main=neqsim.thermo.phase.VolumeBench
for pair in 1 2 3 4 5; do
  order=(before after)
  if ((pair % 2 == 0)); then order=(after before); fi
  for variant in "${order[@]}"; do
    java "${flags[@]}" -cp "$variant:classes:$JAR" "$main" full "$variant.$pair.csv"
  done
done
python3 fixtures.py.txt --summarize
grep '^#' before.1.csv after.1.csv
```

## Count work separately

The ASM utility instruments disposable class copies. Disregard timings and allocation fields from this step. The cubic count combines the two distinct entry methods and excludes their shared implementation.

```bash
phase=neqsim/thermo/phase/PhaseEos.class
flash=neqsim/thermodynamicoperations/flashops/TPflash.class
instrument=(java -cp "classes:$ASM" neqsim.thermo.phase.Instrument)
jar xf "$JAR" "$flash"
"${instrument[@]}" "$flash" "counts/$flash"
for variant in before after; do
  "${instrument[@]}" "$variant/$phase" "counts/$variant/$phase"
  java "${flags[@]}" -cp "counts/$variant:counts:$variant:classes:$JAR" "$main" counts "$variant.counts.csv"
done
```

## Interpret the output

The generator forms 2,170 ordinary cubics per EOS, the earlier 5,110-point algebraic regression, and 1,170 cases at both positive-volume PR tangencies. It converts each binary64 coefficient to an exact rational to determine the expected real-root count including multiplicity. Inspect countErrors separately from the worst scaled residual. A nonzero count is reported so the known failing baseline can still be timed.

| Workload | Warmup batches | Operations per measured batch |
|---|---:|---:|
| Ordinary cubics per EOS | 20 | 86,800 |
| Earlier boundary grid | 20 | 10,220 |
| Positive PR boundaries | 20 | 4,680 |
| Methane gas/liquid analytical volume | 48 | 40,000 |
| Binary TP flash with init(3) | 120 | 120 |
| PR heater, valve and separator | 80 | 12 |

Each fresh JVM measures 11 batches per workload. Compare medians within each JVM, then across the five pairs. Inspect paired CPU ratios and timing spread before inferring speedup. CPU time and allocation refer to the calling thread. Timings are per operation and exclude setup. Verify physical volume, flash and plant checksums agree. Boundary checksums can change when counts or close roots are corrected. The program checks 384 physical branch requests, pressure, stability, flash balances, fugacities, plant mass balance and valve enthalpy outside timing.

## Longer process control

The short flowsheet timings were variable. To focus on steady-state performance, the separate `plant` mode runs only the process, with 50 warmup batches followed by 25 measured batches of 128 runs. Change the example CPU list to two available CPUs on your machine. Use the same two for both variants.

```bash
for pair in 1 2 3 4 5 6; do
  order=(before after)
  if ((pair % 2 == 0)); then order=(after before); fi
  for variant in "${order[@]}"; do
    taskset -c 6,7 java -Xbatch -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -Xms192m -Xmx256m \
      -cp "$variant:classes:$JAR" "$main" plant "plant.$variant.$pair.csv"
    grep '^processPR,' "plant.$variant.$pair.csv" | cut -d, -f4 | sort -n | sed -n '13p'
  done
done
```

## Measurements for the source blobs above

The table reports medians of per-JVM median thread CPU times. The process-only run was originally a separate copy of the same process loop, now selectable with `plant`. Timings depend on JVM compilation, CPU and host load.

| Workload | Earlier PR | Revised | Observation |
|---|---:|---:|---|
| Analytical PR methane, alternating branches | 86.02 ns | 70.98 ns | 40 → 0 B/call |
| Analytical SRK methane, alternating branches | 90.00 ns | 71.07 ns | 40 → 0 B/call |
| All roots, ordinary PR | 49.32 ns | 49.61 ns | 2,170 states |
| All roots, ordinary SRK | 48.27 ns | 45.86 ns | 2,170 states |
| All roots, earlier boundary grid | 416.86 ns | 155.87 ns | 132 → 0 exact classifications per grid |
| All roots, positive PR boundaries | 599.60 ns | 188.88 ns | 2 → 0 count errors, 71 → 1 exact classifications per grid |
| PR flash | 25.31 µs | 23.49 µs | No analytical fallback calls |
| SRK flash | 28.51 µs | 27.10 µs | No analytical fallback calls |
| PR flowsheet, short | 466.82 µs | 547.14 µs | Paired CPU ratios 0.815–1.514 |
| PR flowsheet, longer | 264.91 µs | 263.64 µs | Paired CPU ratios 0.945–1.101 |

Both volume timings improved in all five pairs at 150 K and 10 bara. Ordinary, volume, flash and process checksums matched. The process used nine analytical requests per run, consistent with the observed saving of 360 bytes per run. The spread in process timings exceeds the median difference on the longer control. These measurements support a speedup for the analytical volume calculation alone.
