# Compare complete TP flashes

Build the NeqSim core at both revisions. Run the following from the candidate
root with JDK 21, Python 3.11 or newer and two compiled core directories including
resources. Supply the same dependencies to both JVMs. The classpath must exclude
NeqSim itself. A candidate build can produce it with the Maven dependency plugin.

```bash
./mvnw -pl :neqsim-process -DskipTests compile dependency:build-classpath \
  -Dmdep.outputFile=target/flash-dependencies.txt
python3 devtools/benchmarks/compare_flash.py \
  ../baseline/neqsim-process/target/classes neqsim-process/target/classes \
  --dependencies "$(cat neqsim-process/target/flash-dependencies.txt)" \
  --pairs 5 --output flash-comparison.json
```

Use `--cases pr-co2-rich` to isolate the 96/3/1 mol% CO₂/methane/nitrogen
case at 298.15 K and 70 bara. The default matrix includes controls with water,
electrolytes, CPA, GERG-2008 and EOS-CG. All input cases come from
`StabilityOptimizationBenchmark` and `TPflashIncipientVlePerformanceBenchmark`.

The runner compiles one copy of the fixtures for both revisions, alternates
fork order and times full TP flashes on fresh copies. It excludes setup, cloning
and validation. Each case has 32 warm-up batches followed by 15 measured batches.
The last state of every measured batch must pass the existing numerical checks.
The report stores the last snapshot, mean main-loop iterations for that batch,
and the medians of elapsed time and thread allocation. Main-loop counts exclude
final polishing, line search and separate phase-stability trials.

A phase, composition, property or numerical mismatch fails the comparison.
For a deliberate physical correction, investigate the states before comparing
timings. A median of paired candidate/base time ratios above 1.05 prints
`INVESTIGATE` and sets the JSON flag. This is a profiling trigger. Repeat on a
quiet machine with the same JDK and compare allocations, work counts, phase
equilibrium and a representative process before attributing a slowdown.
