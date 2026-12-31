# Newton workspace in a looped gas network

Run `bash devtools/benchmarks/run_network_workspace.sh` at the repository root with JDK 21.
Set `NETWORK_CP` to an existing process build with its resources and dependencies to skip Maven.
The script injects a comparison adapter into a temporary copy of the hydraulic loop.
Mode 0 calls the unchanged one-shot dispatch. Mode 1 uses the proposed workspace.
Modes 2 and 3 reuse dense ojAlgo and EJML LU respectively. Every correction copies
current inputs, factors once for one right-hand side and returns an independent array.
The candidate packs CSC directly for low-degree networks above 100 unknowns.
If more than five entries per unknown are needed in total, the original dispatch handles the matrix.
There is no fixed sparsity assumption. All modes use Gaussian elimination at 16 unknowns.

## Measurement on 31 December 2026

Base `96e0068b40266856d3afd60c3cdd9afe8fdf62ee`, OpenJDK 21.0.13.1, Java 17 source and target,
EJML 0.46.1, ojAlgo 57.7.0, shared Xeon Platinum 8573C, 512 MiB heap, two active processors.
Four serial JVMs, rotating order within each fork, 12 warm-up and 12 timed batches
of four fresh runs per mode and size. Each value is the median of the batch means.
The last two columns are medians across forks. Allocations cover only the calling thread.

Time covers one complete `ProcessSystem.run()` containing one new `LoopedPipeNetwork`.
Network construction, checks and reporting are excluded. Feed is 90/7/3 mol% methane,
ethane and propane at 298.15 K and 55 bara, with an 18,000 kg/h withdrawal. A bypass
spans each group of four serial pipes. These data apply only to this hydraulic fixture.

|Free nodes|Mode|Fork 1 ms|Fork 2 ms|Fork 3 ms|Fork 4 ms|Median ms|Bytes/run|
|---:|---|---:|---:|---:|---:|---:|---:|
|16|0 control|6.991|12.429|4.116|5.371|6.1810|422120|
|16|1 control|5.771|10.514|4.053|5.058|5.4145|422160|
|16|2 control|4.879|13.503|4.246|4.661|4.7700|422120|
|16|3 control|7.111|10.073|3.443|5.007|6.0590|422120|
|48|One-shot|16.532|20.501|12.025|16.534|16.5330|869824|
|48|Workspace|14.439|17.156|10.200|13.362|13.9005|637506|
|48|ojAlgo dense|15.524|18.721|10.198|14.830|15.1770|638160|
|48|EJML dense|15.088|17.859|11.382|14.399|14.7435|637376|
|128|One-shot|23.334|21.333|17.028|47.464|22.3335|2014816|
|128|Workspace|21.440|20.806|16.018|56.829|21.1230|1642326|
|128|ojAlgo dense|32.111|26.619|22.118|73.215|29.3650|1855416|
|128|EJML dense|27.566|21.041|19.331|59.713|24.3035|1845696|

The strongest evidence is allocation reduction at 48 and 128 nodes (26.7% and 18.5%).
The 16-node control adds 40 bytes for the workspace. Timing noise is visible even
with the same Gaussian solver. Workspace time fell in 4/4 forks at 48 nodes and 3/4 at
128 nodes. The fourth 128-node fork regressed. There is no general speed guarantee.
There is no case here for replacing EJML with dense ojAlgo.

## Correctness

Each run converged in seven Newton corrections with residual at most 0.699 Pa
(1 Pa tolerance). Final audited matrices had 52, 164 and 444 nonzeros respectively.
The candidate reproduced every audited pressure and flow exactly. Over all modes,
the largest differences were 1.42e-14 bar and 1.00e-11 kg/h. Maximum nodal imbalance
was 7.28e-12 kg/h. Maximum row-scaled linear backward error was 2.65e-16.
Detailed solution checks run before timing. Convergence and correction counts are
checked for every timed run.

Run the focused tests with
`bash mvnw -pl :neqsim-process -Dtest=NetworkLinearSolverTest,NetworkLinearWorkspaceTest,LoopedPipeNetworkTest,LoopedPipeNetworkEnergyBalanceTest test`.
The workspace tests exercise changing sparsity, the capacity fallback, output ownership,
a singular correction and a subsequent repaired system. Existing singular behavior is
preserved. A failed factorization may still yield a non-finite result on the one-shot path.

### Separate untimed thermal cross-check

For a shorter path, use independent groups of four free nodes in parallel from
the same source. In each group keep four serial pipes and the source-to-end bypass
with the benchmark dimensions. Split the withdrawal equally between group ends,
set the source node fluid to a feed clone and enable thermal hydraulics. Set coupling
limits to 40 outer and 160 composition iterations and call
`setCouplingTolerances(1e-5, 1)`. Use the detailed checks with group-local balances.
Compare inlet and outlet specific enthalpy on each adiabatic pipe.

At both sizes all four modes took five outer iterations and eleven linear solves.
The workspace reproduced the one-shot pressures and flows exactly. Largest absolute
pipe enthalpy differences were 1.46e-10 J/kg at 48 nodes and 3.37e-10 J/kg at 128.
Maximum nodal mass imbalance was zero at reported precision. This additional fixture
is separate from the timing script. It does not qualify a full plant energy balance.
