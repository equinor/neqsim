---
title: Pipeline Mechanical Design - Mathematical Methods Reference
description: Complete mathematical reference for pipeline mechanical design calculations in NeqSim.
---

# Pipeline Mechanical Design - Mathematical Methods Reference

Complete mathematical reference for pipeline mechanical design calculations in NeqSim.

## Table of Contents

- [Constants and Parameters](#constants-and-parameters)
- [Wall Thickness Formulas](#wall-thickness-formulas)
- [Stress Analysis Formulas](#stress-analysis-formulas)
- [External Pressure and Buckling](#external-pressure-and-buckling)
- [Weight and Buoyancy Formulas](#weight-and-buoyancy-formulas)
- [Thermal Design Formulas](#thermal-design-formulas)
- [Structural Design Formulas](#structural-design-formulas)
- [Fatigue Analysis](#fatigue-analysis)
- [Cost Estimation Formulas](#cost-estimation-formulas)

---

## Constants and Parameters

### Physical Constants

| Symbol | Value | Unit | Description |
|--------|-------|------|-------------|
| $g$ | 9.81 | m/s² | Gravitational acceleration |
| $\rho_{sw}$ | 1025 | kg/m³ | Seawater density |
| $\rho_{steel}$ | 7850 | kg/m³ | Carbon steel density |
| $\rho_{conc}$ | 3040 | kg/m³ | Concrete coating density |
| $E$ | 207,000 | MPa | Young's modulus (steel) |
| $\nu$ | 0.3 | - | Poisson's ratio |
| $\alpha$ | 11.7×10⁻⁶ | 1/K | Thermal expansion coefficient |

### API 5L Material Grades

| Grade | $S_y$ (MPa) | $S_u$ (MPa) | Grade | $S_y$ (MPa) | $S_u$ (MPa) |
|-------|-------------|-------------|-------|-------------|-------------|
| A25 | 172 | 310 | X60 | 414 | 517 |
| B | 241 | 414 | X65 | 448 | 531 |
| X42 | 290 | 414 | X70 | 483 | 565 |
| X52 | 359 | 455 | X80 | 552 | 621 |

### Design Factors

| Code | Factor | Value | Condition |
|------|--------|-------|-----------|
| ASME B31.8 | $F$ | 0.80 | Class 1 Division 1, explicitly selected |
| ASME B31.8 | $F$ | 0.72 | Class 1 Division 2, default |
| ASME B31.8 | $F$ | 0.60 | Class 2 (semi-developed) |
| ASME B31.8 | $F$ | 0.50 | Class 3 (developed) |
| ASME B31.8 | $F$ | 0.40 | Class 4 (high-density) |
| DNV-OS-F101 | $\gamma_m$ | 1.15 | Material factor |
| Legacy DNV-OS-F101 screen | $\gamma_{SC}$ | 1.04 | Fixed screening assumption |

These are implementation inputs/ceilings, not edition-qualified code-table evidence. Project
applicability and factor-table verification remain external. Source-labelled stress, test-pressure,
bend and high-temperature factors must be supplied explicitly; missing bases remain `NOT_EVALUATED`.

---

## Wall Thickness Formulas

### ASME B31.8 - Gas Transmission Pipelines

**Minimum wall thickness (Barlow formula):**

$$t_{min} = \frac{P_d \cdot D}{2 \cdot S_y \cdot F \cdot E \cdot T}$$

| Symbol | Description | Typical Values |
|--------|-------------|----------------|
| $P_d$ | Design pressure | MPa |
| $D$ | Outside diameter | m |
| $S_y$ | SMYS | 290-827 MPa |
| $F$ | Design factor | 0.40-0.80 |
| $E$ | Joint factor | 1.0 (seamless) |
| $T$ | Temperature derating | 1.0 through 121 C, or interpolation inside an explicit B31.8 table |

**Maximum Allowable Operating Pressure:**

$$MAOP = \frac{2 \cdot S_y \cdot t_{eff} \cdot F \cdot E \cdot T}{D}$$

Here $t_{eff}=f_{fab}t_{nom}-t_{corr}$. B31.4/B31.8 default to nominal wall with
$f_{fab}=1$; an extra wall allowance requires an explicit project override.

**Test Pressure:**

$$P_{test,min} = k_{test}\,P_{basis}.$$

$P_{basis}$ is design pressure or an explicitly supplied intended MOP, not the calculated installed-wall
capacity. `setTestPressureBasis` records the reviewed factor, code/class/division, medium, edition
and source. B31.3 additionally multiplies by a reviewed test-to-design allowable-stress ratio.
The calculator does not infer a licensed table from the source label. Upper test limits and a
hydrotest section plan are separate checks and remain unevaluated here.

### ASME B31.3 - Process Piping

**Minimum wall thickness:**

$$t_{min} = \frac{P_d \cdot D}{2 \cdot (S_a \cdot E + P_d \cdot Y)}$$

| Symbol | Description | Value |
|--------|-------------|-------|
| $S_a$ | Allowable stress | Explicit reviewed material/temperature input |
| $Y$ | Screening coefficient | 0.4; applicability requires project review |

No yield-strength fraction substitutes for the reviewed allowable stress. The pressure inverse is

$$MAOP = \frac{2 S_a E t_{eff}}{D-2Yt_{eff}},$$

with a positive denominator and the same allowance/tolerance convention as the forward calculation.

### ASME B31.4 - Liquid Pipelines

**Minimum wall thickness:**

$$t_{min} = \frac{P_d \cdot D}{2 \cdot S_y \cdot F \cdot E \cdot T}$$

Default design factor $F = 0.72$. The independent B31.4 temperature screen uses $T=1$ through
120 C and refuses higher temperatures without another reviewed method. It does not reuse the
B31.8 table. A B31.8 supplied table interpolates linearly between adjacent points,

$$T(\theta)=T_i+\frac{\theta-\theta_i}{\theta_{i+1}-\theta_i}(T_{i+1}-T_i),$$

only inside its supplied domain. No extrapolation or stepwise temperature bands are used.

### DNV-OS-F101 - Submarine Pipelines

The legacy implementation uses this preliminary forward/inverse pair:

$$t_{min}=\frac{P_dD\,(1.04)}{2(S_y/1.15)F},\qquad
P_{capacity}=\frac{2(S_y/1.15)Ft_{eff}}{D\,(1.04)}.$$

The inverse now preserves both fixed factors and the same wall convention. This legacy path
does not implement current DNV-ST-F101 pressure containment, incidental/external pressure,
fabrication routes or safety-class selection. Use the [typed current screening kernel](dnv_st_f101_pipeline_screening)
for those inputs and its separate limitations.

### Nominal Wall Thickness

After calculating $t_{min}$:

$$t_{nom} = \frac{t_{min} + t_{corr}}{f_{fab}}$$

| Symbol | Description | Typical Value |
|--------|-------------|---------------|
| $t_{corr}$ | Corrosion allowance | 3 mm |
| $f_{fab}$ | Remaining-wall factor | B31.4/B31.8: 1.0; B31.3 and legacy DNV: 0.875 unless explicitly overridden |

Mass and contents volume use $t_{nom}$, not $t_{eff}$. An explicit company/database/project
factor continues to override the standalone default and is reported with its input source.

---

## Stress Analysis Formulas

### Hoop Stress (Barlow's Equation)

$$\sigma_h = \frac{P \cdot D}{2 \cdot t}$$

This calculator uses outside diameter and the effective pressure wall. It does not switch
to an internal-diameter convention between sizing and stress calculations.

### Longitudinal Stress - Restrained Pipe

For full axial restraint, thermal and elastic axial strains sum to zero.

$$\epsilon_L = \frac{\sigma_L-\nu\sigma_h}{E}+\alpha\Delta T = 0
\quad\Rightarrow\quad \sigma_L = \nu\sigma_h-E\alpha\Delta T$$

Use the free end-cap expression only for an unrestrained closed end.

### Longitudinal Stress - Unrestrained Pipe

$$\sigma_L = \frac{P \cdot D}{4 \cdot t}$$

### Von Mises Equivalent Stress

**General form:**

$$\sigma_{vm} = \sqrt{\sigma_1^2 + \sigma_2^2 + \sigma_3^2 - \sigma_1\sigma_2 - \sigma_2\sigma_3 - \sigma_1\sigma_3 + 3(\tau_{12}^2 + \tau_{23}^2 + \tau_{13}^2)}$$

**For biaxial stress state (pipeline):**

$$\sigma_{vm} = \sqrt{\sigma_h^2 + \sigma_L^2 - \sigma_h \cdot \sigma_L}$$

### Explicit Stress Acceptance and Margin

`setStressLimits(k_L, k_VM, source)` supplies the two reviewed load-case limits:

$$U_L=\frac{|\sigma_L|}{k_L S_y T},\qquad
U_{VM}=\frac{\sigma_{vm}}{k_{VM}S_yT},\qquad
margin=1-\max(U_L,U_{VM}).$$

The boolean stress screen passes when both utilisations are at most one. Missing reviewed
limits produce `NOT_EVALUATED`, not an implicit 90%-of-yield acceptance. This screen excludes
other applicable criteria and does not establish code conformity.

---

## External Pressure and Buckling

### External Pressure at Depth

$$P_e = \rho_{sw} \cdot g \cdot h$$

Convert to MPa: $P_e = \frac{\rho_{sw} \cdot g \cdot h}{10^6}$

### Elastic Collapse Pressure (Timoshenko)

$$P_{el} = \frac{2 \cdot E}{1 - \nu^2} \cdot \left(\frac{t}{D}\right)^3$$

### Plastic collapse and propagation buckling

The [typed screening calculator](dnv_st_f101_pipeline_screening.md) uses the derated
yield strength $f_y$, fabrication factor $\alpha_{fab}$ and distinct reviewed
wall thicknesses $t_c$ and $t_p$. Use $t_c$ for the elastic pressure above.

$$P_p = 2 f_y \alpha_{fab} t_c/D$$

For ovality $f_o$, solve the cubic on $[0,\min(P_{el}, P_p)]$.

$$(P_c-P_{el})(P_c^2-P_p^2) = P_c P_{el} P_p f_o D/t_c$$

$$P_{pr} = 35 f_y \alpha_{fab} (t_p/D)^{2.5}$$

These are characteristic values before resistance factors. The deprecated piecewise
collapse and propagation estimates in the legacy pipe calculator use different assumptions.

---

## Weight and Buoyancy Formulas

The calculator reports mass per length in kg/m, including the mass
equivalent of displaced water. Multiply the complete balance by $g$
to obtain force per length in N/m. Here $t$ is the nominal wall, or
the minimum wall if the nominal value is unset.

### Cross-Sectional Areas

**Steel cross-section:**

$$A_{steel} = \frac{\pi}{4} \left[ D^2 - (D - 2t)^2 \right] = \pi \cdot t \cdot (D - t)$$

**Internal cross-section:**

$$A_{int} = \frac{\pi}{4} (D - 2t)^2$$

**Coating cross-section:**

$$A_{coat} = \frac{\pi}{4} \left[ (D + 2t_{coat})^2 - D^2 \right]$$

**Insulation and concrete cross-sections:**

Let $D_i = D + 2t_{coat} + 2t_{ins}$ denote the diameter over insulation.

$$A_{ins} = \frac{\pi}{4} [D_i^2 - (D + 2t_{coat})^2]$$

$$A_{conc} = \frac{\pi}{4} \left[ (D_i + 2t_{conc})^2 - D_i^2 \right]$$

### Weights per Unit Length

**Steel weight:**

$$w_{steel} = \rho_{steel} \cdot A_{steel}$$

**Coating weight:**

$$w_{coat} = \rho_{coat} \cdot A_{coat}$$

**Insulation weight:**

$$w_{ins} = \rho_{ins} \cdot A_{ins}$$

**Concrete weight:**

$$w_{conc} = \rho_{conc} \cdot A_{conc}$$

**Contents weight:**

$$w_{cont} = \rho_{fluid} \cdot A_{int}$$

**Total dry weight:**

$$w_{dry} = w_{steel} + w_{coat} + w_{ins} + w_{conc}$$

### Displaced Volume per Unit Length

$$V_{disp} = \frac{\pi}{4} \cdot D_{total}^2$$

where $D_{total} = D_i + 2t_{conc}$

### Submerged Weight

$$w_{sub} = w_{dry} + w_{cont} - \rho_{sw} \cdot V_{disp}$$

All these API values are in kg/m. Multiply the complete expression by $g$ to obtain N/m.
Insulation, when present, contributes its annular mass and thickness to the displaced diameter.
Mass and area reads use current geometry immediately. After a buoyancy calculation, subsequent
reads retain the supplied contents density. Empty contents and negative submerged mass remain valid.

- $w_{sub} > 0$: Pipeline sinks
- $w_{sub} < 0$: Pipeline is buoyant

### Required Concrete Thickness for Stability

Solve for $t_{conc}$:

$$w_{target} = w_{dry} + w_{cont} - \rho_{sw} \cdot V_{disp}(t_{conc})$$

---

## Thermal Design Formulas

### Thermal Expansion

**Free expansion:**

$$\Delta L = \alpha \cdot L \cdot \Delta T$$

**Restrained thermal stress:**

$$\sigma_{thermal} = E \cdot \alpha \cdot \Delta T$$

### Overall Heat Transfer Coefficient

$$\frac{1}{U \cdot D_o} = \frac{1}{h_i \cdot D_i} + \sum_j \frac{\ln(D_{j+1}/D_j)}{2\pi k_j} + \frac{1}{h_o \cdot D_o}$$

| Layer | Thermal conductivity $k$ (W/m·K) |
|-------|----------------------------------|
| Steel | 50 |
| 3LPE | 0.4 |
| PUF | 0.025 |
| Concrete | 1.5 |

### Temperature Profile

$$T(x) = T_{ambient} + (T_{inlet} - T_{ambient}) \cdot e^{-\frac{U \cdot \pi \cdot D \cdot x}{\dot{m} \cdot c_p}}$$

### Required Insulation Thickness

Solve for $t_{ins}$:

$$T_{arrival} = T_{ambient} + (T_{inlet} - T_{ambient}) \cdot e^{-\frac{U(t_{ins}) \cdot \pi \cdot D \cdot L}{\dot{m} \cdot c_p}}$$

---

## Structural Design Formulas

### Moment of Inertia

$$I = \frac{\pi}{64} \left[ D^4 - (D - 2t)^4 \right]$$

### Support Spacing (Deflection-Based)

**Simply supported span:**

$$L = \left( \frac{384 \cdot E \cdot I \cdot \delta_{max}}{5 \cdot w} \right)^{0.25}$$

**Fixed ends:**

$$L = \left( \frac{384 \cdot E \cdot I \cdot \delta_{max}}{w} \right)^{0.25}$$

| Symbol | Description |
|--------|-------------|
| $\delta_{max}$ | Maximum allowable deflection |
| $w$ | Weight per unit length (N/m) |

### Expansion Loop Length

**U-loop:**

$$L_{loop} = \sqrt{\frac{3 \cdot E \cdot D \cdot \Delta L}{\sigma_{allow}}}$$

where $\Delta L = \alpha \cdot \Delta T \cdot L_{anchor}$

**Z-loop:** $L_{loop} = 1.2 \times$ U-loop result

**Omega loop:** $L_{loop} = 0.9 \times$ U-loop result

### Minimum Bend Radius

The legacy 18-diameter estimate is deprecated. Bend selection depends on pipe size,
forming method, qualification and the applicable project requirements.

### Natural Frequency (Simply Supported)

$$f_n = \frac{\pi}{2L^2} \sqrt{\frac{E \cdot I}{m_e}}$$

where $m_e$ = effective mass including added mass for subsea.

### Vortex Shedding Frequency

$$f_s = \frac{St \cdot V}{D_{total}}$$

Strouhal number $St \approx 0.2$ for cylinders.

### VIV Avoidance Criterion

$$f_n > 1.3 \cdot f_s$$

This criterion documents the legacy `PipeMechanicalDesignCalculator` estimate. Its fixed Strouhal
and frequency-margin assumptions, arbitrary fallback, and cap are not a current-edition DNV method.
Do not report it as DNV-RP-F105 evidence.

For an explicit `DNV-RP-F105 2025-12` basis, use `DnvRpF105FreeSpanScreeningKernel`. Its simply
supported first mode includes externally derived effective axial force and mass, and it reports
current/wave frequency ratios, reduced velocities, and Keulegan-Carpenter number. Response triggers
are caller-controlled escalation criteria, not DNV limits. Soil/shoulder stiffness, multi-spans,
detailed VIV/direct-wave response, ULS/FLS, and fatigue remain external. See the
[DNV-RP-F105 free-span guide](mechanical_design/dnv_rp_f105_free_span).

---

## Fatigue Analysis

### Legacy embedded S-N examples

$$N = \frac{a}{S^m}$$

| Curve | $a$ | $m$ | Application |
|-------|-----|-----|-------------|
| B1 | $4.0 \times 10^{15}$ | 4.0 | Parent metal, good conditions |
| D | $10^{11.764}$ | 3.0 | Welded joints |
| E | $10^{11.610}$ | 3.0 | Butt welds |
| F | $10^{11.455}$ | 3.0 | Fillet welds |
| W3 | $10^{10.970}$ | 3.0 | Poor quality welds |

These values document legacy NeqSim examples and are not a controlled transcription of the current
DNV-RP-C203 edition. They differ from parameters embedded elsewhere in the legacy riser path. For an
explicit `DNV-RP-C203 2024-10+AMD:2025-10` basis, obtain the applicable curve from the licensed
project source and pass it to `DnvRpC203FatigueDesignKernel`. The kernel performs the S-N and
Palmgren-Miner arithmetic but deliberately does not select a curve or detail category.

### Fatigue Life

$$\text{Life} = \frac{N}{\text{cycles per year}}$$

### Miner's Rule (Cumulative Damage)

$$D = \sum_i \frac{n_i}{N_i} \leq 1.0$$

where:
- $n_i$ = number of cycles at stress range $S_i$
- $N_i$ = allowable cycles at stress range $S_i$

---

## Cost Estimation Formulas

### Material Cost

$$C_{steel} = w_{steel} \cdot L \cdot P_{steel}$$

$$C_{coating} = A_{surface} \cdot L \cdot P_{coating}$$

where $A_{surface} = \pi \cdot D$ (external surface area per meter)

### Fabrication Cost

$$C_{welds} = N_{welds} \cdot P_{weld}$$

$$N_{joints} = \frac{L}{L_{joint}} + 1$$

$$N_{field welds} = N_{joints} - \frac{L}{L_{stalk}}$$

Typical pipe joint length: $L_{joint} = 12.2$ m (40 ft)

### Installation Cost

$$C_{install} = L \cdot R_{base} \cdot (1 + f_{depth})$$

| Method | $R_{base}$ ($/m) | $f_{depth}$ |
|--------|------------------|-------------|
| Onshore | 300 | $50 \times$ burial depth |
| S-lay | 800 | $2 \times$ water depth / 1000 |
| J-lay | 1200 | $3 \times$ water depth / 1000 |
| Reel-lay | 600 | $1.5 \times$ water depth / 1000 |

### Accessories Cost

$$C_{flanges} = N_{flanges} \cdot P_{flange}(class, size)$$

$$C_{valves} = N_{valves} \cdot P_{valve}(type, size)$$

### Total Project Cost

$$C_{direct} = C_{steel} + C_{coating} + C_{welds} + C_{install} + C_{accessories}$$

$$C_{indirect} = C_{direct} \cdot (f_{eng} + f_{test} + f_{conting})$$

$$C_{total} = C_{direct} + C_{indirect}$$

| Factor | Typical Value |
|--------|---------------|
| Engineering ($f_{eng}$) | 10% |
| Testing ($f_{test}$) | 5% |
| Contingency ($f_{conting}$) | 15% |

### Labor Hours

$$H_{total} = H_{welding} + H_{coating} + H_{install} + H_{testing}$$

$$H_{welding} = N_{welds} \cdot h_{weld}$$

where $h_{weld}$ = hours per weld (typically 4-8 hours depending on diameter).

---

## Unit Conversions

| From | To | Multiply by |
|------|----|----|
| bar | MPa | 0.1 |
| psi | MPa | 0.006895 |
| inch | m | 0.0254 |
| ft | m | 0.3048 |
| lb/ft | kg/m | 1.488 |
| $/ft | $/m | 3.281 |

---

## References

1. **ASME B31.3** - Process Piping (2022)
2. **ASME B31.4** - Pipeline Transportation Systems for Liquids and Slurries (2022)
3. **ASME B31.8** - Gas Transmission and Distribution Piping Systems (2022)
4. **DNV-OS-F101** - Submarine Pipeline Systems (2021)
5. **DNV-RP-C203** - Fatigue Design of Offshore Steel Structures (edition 2024-10, amended 2025-10; licensed project source required)
6. **DNV-RP-F105** - Free Spanning Pipelines (edition 2025-12; licensed project source required)
7. **DNV-RP-F101** - Corroded Pipelines (edition 2019-09, amended 2025-09; licensed project source required)
8. **API 5L** - Specification for Line Pipe (2018)
9. **ISO 13623** - Petroleum and Natural Gas Industries — Pipeline Transportation Systems (2017)
10. **Timoshenko, S.P.** - Theory of Elastic Stability (1961)
11. **Palmer, A.C. & King, R.A.** - Subsea Pipeline Engineering (2008)
