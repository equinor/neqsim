# Devtools examples

Runnable scripts and synthetic input data used by the devtools workflows and
tests are grouped here. The inputs are educational fixtures, not plant data or
design criteria.

| Area | Contents |
| --- | --- |
| Root | Layout, PFD, process-overview, process-report, and field-to-facility examples |
| `fa_examples/` | Flow-assurance synthetic study inputs |
| `layout_example_specs/` | Plant-layout demonstration specifications |
| `neqsim_runner/` | Job scripts for the NeqSim Runner |
| `pfd_layout_examples/` | PFD layout-check fixtures |
| `psr_examples/` | Process-study-report synthetic data and basis |
| `pvt_examples/` | PVT and reservoir-intake examples and regression fixtures |
| `pvt_proxy/` | PVT forward-proxy configurations |
| `surf_examples/` | SURF design-study specification |

Use the corresponding devtools command with `--demo` where supported. The
examples that are Python modules can be imported from the devtools environment
as `examples.<module>`.
