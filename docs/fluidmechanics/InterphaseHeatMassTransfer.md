---
title: Interphase Multicomponent Mass and Heat Transfer in Two-Phase Pipe Flow
description: "Theory and numerical methods for non-equilibrium interphase mass and heat transfer in two-phase gas-liquid pipe flow."
---

## Overview

The corrected film factors change finite-rate dissolution distances. In the
synthetic methane-bubble/oil regression, the 1% remaining injected-gas mass
criterion is reached after approximately 3.82 m; a 0.10 m segment retains about
94.2% of the tracked gas mass. The completion test therefore uses a 5 m domain
and checks axial-step refinement, component conservation and energy closure.
These are numerical regression results, not experimental validation of the
mass-transfer correlations.

This document provides a detailed description of the theoretical models and numerical methods used in NeqSim for calculating **interphase mass and heat transfer** in two-phase gas-liquid pipe flow. The approach is based on **non-equilibrium thermodynamics** where the bulk phases may be out of equilibrium while the interface satisfies fugacity equilibrium.

**Related Documentation:**
- [MassTransferAPI.md](MassTransferAPI) - API reference for mass transfer methods
- [mass_transfer.md](mass_transfer) - Diffusivity correlations
- [EvaporationDissolutionTutorial.md](EvaporationDissolutionTutorial) - Practical tutorial
- [heat_transfer.md](heat_transfer) - Heat transfer correlations
- [droplet_flow_correlations.md](droplet_flow_correlations) - Ranz-Marshall, Kronig-Brink, and Abramzon-Sirignano for dispersed flow

**Key Concepts:**
- Phases exchange mass and heat across the interface
- Interface is assumed to be at thermodynamic equilibrium
- Bulk phases may have different temperatures and compositions from the interface
- Transport is driven by concentration and temperature gradients

---

## 1. Non-Equilibrium vs Equilibrium Models

### 1.1 Equilibrium Model (Flash Calculation)

In the equilibrium approach, phases are assumed to be in complete thermodynamic equilibrium:

$$y_i = K_i(T, P) \cdot x_i \quad \text{for all components } i$$

$$T_G = T_L = T$$

This is computationally simple but fails when:
- Residence time is short
- Interfacial area is limited
- Transport resistances are significant

### 1.2 Non-Equilibrium Model

The non-equilibrium model accounts for finite-rate mass and heat transfer:

$$y_i^{bulk} \neq K_i \cdot x_i^{bulk}$$

$$T_G^{bulk} \neq T_L^{bulk}$$

**Interface Equilibrium:**
$$y_i^{int} = K_i(T^{int}, P) \cdot x_i^{int}$$

The driving forces are:
- **Mass transfer:** $(y_i^{bulk} - y_i^{int})$ and $(x_i^{int} - x_i^{bulk})$
- **Heat transfer:** $(T_G^{bulk} - T^{int})$ and $(T^{int} - T_L^{bulk})$

---

## 2. Multicomponent Mass Transfer Theory

### 2.1 Maxwell-Stefan Equations

For multicomponent diffusion, the Maxwell-Stefan equations describe the relationship between fluxes and driving forces:

$$-\frac{x_i}{RT}\nabla\mu_i = \sum_{j=1, j\neq i}^{n} \frac{x_i N_j - x_j N_i}{c_t D_{ij}}$$

| Symbol | Description | Units |
|--------|-------------|-------|
| $x_i$ | Mole fraction of component $i$ | [-] |
| $\mu_i$ | Chemical potential of component $i$ | [J/mol] |
| $N_i$ | Molar flux of component $i$ | [mol/(m²·s)] |
| $c_t$ | Total molar concentration | [mol/m³] |
| $D_{ij}$ | Maxwell-Stefan diffusivity | [m²/s] |
| $R$ | Gas constant | [J/(mol·K)] |
| $T$ | Temperature | [K] |

> **📘 Diffusivity Models:** The Maxwell-Stefan diffusivities $D_{ij}$ are calculated using correlations documented in [mass_transfer.md](mass_transfer). NeqSim provides multiple models:
> - **Gas phase:** Chapman-Enskog kinetic theory
> - **Liquid phase:** Siddiqi-Lucas, Hayduk-Minhas (hydrocarbons), CO2-water (Tamimi)
> - **High pressure:** Mathur-Thodos correction for P > 100 bar
>
> See the [Model Selection Guide](mass_transfer#model-selection-guide) for recommendations.

### 2.2 Matrix Formulation

The Maxwell-Stefan equations can be written in matrix form:

$$(\mathbf{J}) = -c_t [\mathbf{B}]^{-1} [\mathbf{\Gamma}] \nabla(\mathbf{x})$$

Where:
- $\mathbf{J}$ = vector of diffusive fluxes (n-1 components)
- $[\mathbf{B}]$ = matrix of inverse diffusivities
- $[\mathbf{\Gamma}]$ = thermodynamic factor matrix (accounts for non-ideal behavior)
- $\nabla(\mathbf{x})$ = mole fraction gradients

**Elements of [B]:**

$$B_{ii} = \frac{x_i}{D_{i,n}} + \sum_{k=1, k\neq i}^{n} \frac{x_k}{D_{ik}}$$

$$B_{ij} = -x_i \left(\frac{1}{D_{ij}} - \frac{1}{D_{i,n}}\right), \quad i \neq j$$

**Thermodynamic Factor Matrix:**

$$\Gamma_{ij} = \delta_{ij} + x_i \frac{\partial \ln \gamma_i}{\partial x_j}$$

Here $\delta_{ij}$ is the Kronecker delta. In the film model the last species $r$ is dependent.
At fixed temperature, pressure and total phase moles $n$, increasing $x_j$ displaces $x_r$.
For EOS fugacity coefficients $\phi_i$ this gives

$$\Gamma_{ij}=\delta_{ij}+x_i n\left(\frac{\partial\ln\phi_i}{\partial n_j}-\frac{\partial\ln\phi_i}{\partial n_r}\right).$$

The film refreshes the bulk-phase fugacity derivatives when the thermodynamic correction is enabled.
Its pair transport inputs remain the kinetic Maxwell–Stefan diffusivities.

### 2.3 Film Theory

Film theory assumes that mass transfer resistance is confined to a thin stagnant film at the interface:

```
     Bulk Gas     |  Gas Film  | Interface |  Liquid Film  |   Bulk Liquid
    ─────────────┼────────────┼───────────┼───────────────┼─────────────
    y_i^bulk      →  y_i^int    =    K_i    ·   x_i^int     ←   x_i^bulk
    T_G^bulk      →  T^int      =   T^int   =   T^int       ←   T_L^bulk
```

**Film thickness:**
- Gas film: $\delta_G$
- Liquid film: $\delta_L$

### 2.4 Krishna-Standart Film Model

The Krishna-Standart model extends the Maxwell-Stefan equations to film theory for multicomponent systems:

$$(\mathbf{N}) = c_t [\mathbf{k}](\mathbf{x}^{int} - \mathbf{x}^{bulk}) + x_t^{avg} N_t$$

The implementation uses column-vector composition differences. Let $K=R^{-1}$
be the inverse film resistance matrix formed from the binary transfer coefficients,
$\Gamma$ the thermodynamic factor, and $\Xi$ the finite-flux correction. Its
composition is

$$k_{\mathrm{total}}=\Xi K\Gamma.$$

The zero-flux Maxwell–Stefan relation $R J=c_t\Gamma\Delta x$ gives
$J=c_t K\Gamma\Delta x$. Thus $\Gamma$ acts on the composition driving force
before the inverse resistance. The finite-flux correction is applied on the left,
consistent with the existing finite-flux-only branch. Each disabled correction is
an identity matrix. A zero **total** flux does not disable either correction:
individual component fluxes can remain nonzero during counterdiffusion.

For the matrix of dimensionless component fluxes $\Phi$, the eigenvalue function is

$$f(z)=\frac{z\exp(z)}{\exp(z)-1},\qquad f(0)=1.$$

The implementation uses the analytic continuation $1+z/2+z^2/12$ near zero and
`expm1` away from zero. When every component flux vanishes, $\Xi=I$. For equal
binary transfer coefficients, equimolar counterdiffusion also gives $\Phi=0$:
its diagonal contains the sum of the *other* component fluxes plus the reference
component term, rather than repeated copies of one component's flux.

**Compatibility and validation:** older code used $K\Gamma$ for thermodynamic
correction alone but $\Xi\Gamma K$ when both corrections were enabled, and skipped
all corrections at zero net flux. Those branches disagreed even with $\Xi=I$.
Corrected matrices now use one order and own their storage; repeated reactive
row enhancement cannot overwrite or compound the unenhanced matrix. Results can
change when corrections are enabled or reactive coefficients are recalculated.

These conventions are tested using noncommuting matrices, zero-flux limits,
equal-diffusivity counterdiffusion, repeated enhancement and existing multicomponent
transfer tests. They do not establish experimental accuracy at high flux and strong
nonideality. Solbraa (2002), equation 4.62, prints a different product order;
agreement with that printed expression alone is not a validation criterion. The
finite-flux/nonideality approximation requires domain review against the flux
variables used by the solver.

### 2.5 Mass Transfer Coefficients

**Gas-phase mass transfer coefficient:**

$$k_G = \frac{Sh \cdot D_G}{D_h}$$

**Liquid-phase mass transfer coefficient:**

$$k_L = \frac{Sh \cdot D_L}{D_h}$$

**Sherwood Number Correlations (Stratified / Annular Flow):**

| Flow Regime | Correlation |
|------------|-------------|
| Turbulent (Re > 10,000) | $Sh = 0.023 \cdot Re^{0.83} \cdot Sc^{0.44}$ |
| Transitional | Interpolation |
| Laminar (Re < 2,300) | $Sh = 3.66$ (constant wall) |

**Sherwood Number Correlations (Dispersed Flow — Droplet/Bubble):**

For droplet and bubble flow regimes, the characteristic length is the **particle diameter** $d_p$ (not the pipe hydraulic diameter), and the Ranz-Marshall correlation is used:

$$Sh = 2 + 0.6 \cdot Re_p^{0.5} \cdot Sc^{0.33}$$

where $Re_p = u_{rel} \cdot d_p / \nu_c$ is the particle Reynolds number. For the dispersed phase interior (internal circulation), the Kronig-Brink asymptote is used: $Sh_{KB} = 17.66$. An optional Abramzon-Sirignano correction accounts for Stefan flow (blowing) during vigorous evaporation.

> See [droplet_flow_correlations.md](droplet_flow_correlations) for the full derivation and API usage.

### 2.6 Interface Composition Calculation

The interface compositions $(x_i^{int}, y_i^{int})$ are found by solving simultaneously:

1. **Flux continuity:**
$$N_i^G = N_i^L \quad \text{for each component}$$

2. **Interface equilibrium:**
$$y_i^{int} = K_i(T^{int}, P) \cdot x_i^{int}$$

3. **Summation constraints:**
$$\sum_{i=1}^n x_i^{int} = 1, \quad \sum_{i=1}^n y_i^{int} = 1$$

This requires iterative solution (Newton-Raphson method).

---

## 3. Interphase Heat Transfer Theory

### 3.1 Heat Transfer Resistances

Heat flows from bulk gas → interface → bulk liquid (or reverse):

$$q = h_G (T_G^{bulk} - T^{int}) = h_L (T^{int} - T_L^{bulk})$$

**Overall heat transfer coefficient:**

$$\frac{1}{h_{overall}} = \frac{1}{h_G} + \frac{1}{h_L}$$

### 3.2 Heat Transfer with Mass Transfer

When mass transfer occurs, the energy balance includes:
1. Sensible heat transfer (conduction/convection)
2. Latent heat of phase change
3. Enthalpy carried by transferred mass

**Total interfacial heat flux:**

$$Q^{int} = h_{GL}(T_G - T_L) + \sum_{i=1}^n N_i \cdot \Delta H_{vap,i}$$

Where:
- $h_{GL}$ = sensible heat transfer coefficient [W/(m²·K)]
- $N_i$ = molar flux of component $i$ [mol/(m²·s)]
- $\Delta H_{vap,i}$ = heat of vaporization of component $i$ [J/mol]

### 3.3 Interface Temperature

The interface temperature $T^{int}$ is found from the energy balance:

$$h_G (T_G^{bulk} - T^{int}) + \sum_{i=1}^n N_i H_i^G = h_L (T^{int} - T_L^{bulk}) + \sum_{i=1}^n N_i H_i^L$$

Rearranging:

$$T^{int} = \frac{h_G T_G^{bulk} + h_L T_L^{bulk} + \sum_i N_i (H_i^G - H_i^L)}{h_G + h_L}$$

### 3.4 Heat Transfer Coefficients

**Dittus-Boelter Correlation (Turbulent):**

$$Nu = 0.023 \cdot Re^{0.8} \cdot Pr^n$$

Where:
- $n = 0.4$ for heating (fluid being heated)
- $n = 0.3$ for cooling (fluid being cooled)

$$h = \frac{Nu \cdot k_{thermal}}{D_h}$$

**Gnielinski Correlation (Transitional, 2300 < Re < 10,000):**

$$Nu = \frac{(f/8)(Re - 1000)Pr}{1 + 12.7\sqrt{f/8}(Pr^{2/3} - 1)}$$

**Laminar Flow (Re < 2,300):**

$$Nu = 3.66 \quad \text{(constant wall temperature)}$$
$$Nu = 4.36 \quad \text{(constant heat flux)}$$

### 3.5 Chilton-Colburn Analogy

Heat and mass transfer are related through:

$$\frac{h}{c_p G} Pr^{2/3} = \frac{k_m}{u} Sc^{2/3} = \frac{f}{2}$$

Here $f$ is the Fanning friction factor. With the Darcy factor $f_D = 4f$ that the flow nodes return
(64/Re, Haaland) the right-hand side is $f_D/8$. All transport-coefficient classes (single-phase pipe,
stratified and annular, slug, droplet, stirred cell) apply $f_D/8$ since 2026-11-28 through
`InterphaseTransportCoefficientBaseClass.chiltonColburnStanton`. Before that they applied $f_D/2$, which
made every turbulent wall and gas-side interphase heat and mass transfer coefficient four times too high.
For a nearly smooth pipe the corrected form reproduces Dittus-Boelter, $0.023\,Re^{0.8}X^{1/3}$, within
20 % for $Re = 10^4$ to $5\times10^6$ (`ChiltonColburnAnalogyTest`, `InterphaseStratifiedFlowAnalogyTest`).
The slug class keeps its own factors on top (1.2 on friction, 1.4 to 2.0 on transfer).

**Stratified and annular interphase coefficients (2026-11-28).** `InterphaseStratifiedFlow` and
`InterphaseAnnularFlow` now build the interphase coefficients as follows.

| Side | Mass transfer | Heat transfer |
|------|---------------|---------------|
| Gas, turbulent | $k_G = (f_i/8)\,Sc^{-2/3}\,\lvert u_G\rvert$ | $h_G = (f_i/8)\,Pr^{-2/3}\,\rho c_p \lvert u_G\rvert$ |
| Gas, laminar ($Re < 2300$) | $Sh = 3.66$ | $Nu = 3.66$ |
| Gas, natural convection | $k = 0.15\,(g\,\Delta\rho/\rho)^{1/3}\nu^{1/3}Sc^{-2/3}$ | same with $Pr$, times $\rho c_p$ |
| Liquid film | Yih and Chen: $k_L(\nu^2/g)^{1/3}/D = a\,Re^b\,Sc^{1/2}$ | $h_L(\nu^2/g)^{1/3}/\lambda = a\,Re^b\,Pr^{1/2}$ |
| Liquid at rest | $k_L \ge 3.41\,D/\delta$ | $h_L \ge 3.41\,\lambda/\delta$ |

- $f_i$ is the **interfacial** Darcy friction factor, because the gas exchanges with the liquid surface and
  not with the pipe wall: $f_i = f_w(1 + 75\alpha_L)$ in stratified flow and the Wallis form
  $f_i = f_w(1 + 300\,\delta/D)$, capped at 50, in annular flow. Wall coefficients keep $f_w$.
- Forced and natural convection on the gas side combine as $(k_f^3 + k_n^3)^{1/3}$. The natural-convection
  relation is the turbulent one for an unstably stratified horizontal layer (McAdams; the length cancels).
  $\Delta\rho$ is the gas density difference between the bulk and the interface of the current film solution.
  In stratified flow it counts only when the interface gas is lighter than the bulk gas; a heavier interface
  gas, as above an evaporating condensate, is stably stratified and gives none. Around an annular film either
  sign counts.
- The liquid-side heat transfer coefficient is the heat counterpart of the liquid-side mass transfer
  coefficient (same film correlation with $Pr$ for $Sc$). Before, it used the gas-type analogy on the liquid
  Reynolds number, which gave interface temperatures up to 1 K from the bulk at the pipe states of a 707 km
  rich-gas case; with the consistent form they are within 0.1 K.
- None of these closures is validated here against measured interphase transfer in pipes.

Results that depend on these coefficients change. A turbulent inner-film heat transfer coefficient is now a
quarter of its old value, so a pipe whose heat loss is controlled by the inner film loses heat more slowly;
where an outer resistance dominates (insulation, burial, an overall coefficient of a few W/m²K) the overall
coefficient hardly moves. Friction factors and transfer coefficients also use the magnitude of the phase
Reynolds number and speed, so a reversed phase no longer gives a negative or undefined coefficient.

This allows estimation of mass transfer coefficients from heat transfer data:

$$k_m = h \cdot \frac{1}{\rho c_p} \left(\frac{Sc}{Pr}\right)^{-2/3}$$

Or equivalently:

$$Sh = Nu \cdot \left(\frac{Sc}{Pr}\right)^{1/3}$$

---

## 4. Specific Interfacial Area

The interfacial area per unit volume depends on the flow pattern:

$$a = \frac{\text{Interface Area}}{\text{Pipe Volume}} \quad [m^2/m^3]$$

### 4.1 Stratified Flow

For stratified flow with liquid height $h_L$:

$$a = \frac{S_i}{A} = \frac{2\sqrt{h_L(D - h_L)}}{\frac{\pi D^2}{4}}$$

Where $S_i$ is the interfacial chord length.

### 4.2 Annular Flow

For annular flow with liquid film thickness $\delta$:

$$a = \frac{\pi (D - 2\delta)}{\frac{\pi D^2}{4}} = \frac{4(D - 2\delta)}{D^2}$$

For thin films: $a \approx \frac{4}{D}$

### 4.3 Bubble Flow

For spherical bubbles of diameter $d_b$:

$$a = \frac{6\alpha_G}{d_b}$$

Bubble size can be estimated from the Weber number:

$$d_b = \frac{We_{crit} \cdot \sigma}{\rho_L u_L^2}$$

### 4.4 Slug Flow

Slug flow has complex geometry. The effective interfacial area includes:
- Taylor bubble surface
- Small bubbles in liquid slug

$$a_{slug} = \alpha_{Taylor} \cdot a_{Taylor} + \alpha_{dispersed} \cdot a_{dispersed}$$

---

## 5. Coupled Heat and Mass Transfer Solution

### 5.1 Solution Algorithm

The coupled heat and mass transfer problem requires iterative solution:

```
1. Initialize: Guess T^int, x_i^int, y_i^int

2. Calculate K-values:
   K_i = K_i(T^int, P)

3. Calculate diffusivities:
   D_ij^G, D_ij^L at current T^int

4. Calculate mass transfer coefficients:
   [k_G], [k_L] from correlations

5. Calculate component fluxes:
   N_i^G = c_G [k_G](y_i^bulk - y_i^int)
   N_i^L = c_L [k_L](x_i^int - x_i^bulk)

6. Check flux balance:
   If |N_i^G - N_i^L| > tolerance, update x_i^int, y_i^int

7. Calculate heat transfer coefficients:
   h_G, h_L from correlations

8. Calculate interface temperature:
   T^int from energy balance

9. Check convergence:
   If T^int, x_i^int, y_i^int converged, exit
   Else goto step 2
```

### 5.2 Newton-Raphson Solution

For efficiency, the interface conditions can be solved using Newton-Raphson:

$$\mathbf{F}(\mathbf{X}) = \mathbf{0}$$

Where:
$$\mathbf{X} = [T^{int}, x_1^{int}, x_2^{int}, ..., x_{n-1}^{int}]^T$$

$$\mathbf{F} = \begin{bmatrix}
Q^G - Q^L \\
N_1^G - N_1^L \\
N_2^G - N_2^L \\
\vdots \\
N_{n-1}^G - N_{n-1}^L
\end{bmatrix}$$

Update: $\mathbf{X}^{new} = \mathbf{X}^{old} - [\mathbf{J}]^{-1} \mathbf{F}$

Where $[\mathbf{J}]$ is the Jacobian matrix.

### Residual-based gas/oil option

`FluidBoundaryInterface.setCoupledMassHeatTransferEnabled(true)` selects a simultaneous
Newton solution in `KrishnaStandartFilmModel`. It is **off by default** and separate from
`MassTransferConfig` and the transient `TwoFluidPipe` source. Enable both mass and heat
calculation before solving. The current supported numerical range is nonreactive,
strictly positive-composition gas/oil of hydrocarbons and inert gases (component type
`inert`: nitrogen, carbon dioxide, hydrogen sulfide and similar) with positive finite
binary transport and heat conductances. Aqueous/reactive systems, exactly pure phase
compositions, phase disappearance and strong disequilibrium are not qualified by this
option.

The unknowns are both complete interface composition vectors, every component molar
flux and interface temperature: $3n+1$ variables. The existing fugacity, normalization
and two-film equations are augmented by one interface heat balance:

$$q_g+q_o=\sum_i N_i(\bar h_{g,i}-\bar h_{o,i}).$$

Here $N_i$ is positive from gas to oil in mol/(m² s), $q_k$ is the existing heat-flux
sign convention in W/m², and the EOS partial molar enthalpies use each bulk phase's
own temperature. This local balance is not an additional total-energy source in a
pipeline. The option itself does not advance a pipeline; the `TwoFluidPipe` closure
`FilmInterphaseTransfer` calls it for every wet cell (see
[TwoFluidPipe](../process/TWOFLUIDPIPE_MODEL.md#film-model-interphase-transfer)).

Every equation is checked before taking a Newton step: maximum absolute log-fugacity
residual 1e-10, composition-sum residual 1e-12, film-flux residual 1e-10 mol/(m² s),
and heat residual 1e-6 W/m². A centered finite-difference Jacobian includes coefficient
and heat coupling; row scaling and a residual-decreasing line search enforce finite,
positive states. Iteration exhaustion, invalid transport and failed line search throw;
they do not return an apparently converged flux. On failure the coupled route restores
its published interface temperature, composition, flux and heat state. Bulk inventories
are not advanced by this local routine. Fluxes are never zeroed after solving.

The historical segregated route uses relative changes and mandatory iterations; on the
six-component SRK equilibrium fixture these iterations can create a small spurious
flux and amplify it through temperature coupling. That route remains the compatibility
default, not evidence of full residual convergence. Use the explicit option only within
its tested numerical range, and independently audit its results.

`CoupledGasOilFilmTest` checks binary and public six-component equilibrium, signed
1% heptane perturbations, 276.15–278.15 K, 45–55 bara, unequal bulk temperatures,
repeated solves and halved Jacobian intervals. These are equation/analytical-limit
checks, not measured transfer rates or a calibrated evaporation time.

For **all routes**, a nonfinite resistance inverse rejects instead of substituting an
identity coefficient matrix.

**Liquid at rest and reversed phases (2026-11-28).** The stratified liquid correlation of
Yih and Chen gives zero transport at zero liquid Reynolds number. The coefficient is
therefore bounded below by the diffusion limit of a laminar layer,
$k_L \ge 3.41\,D_{ij}/\delta$, with the depth $\delta$ taken as a quarter of the liquid
hydraulic diameter. Friction factors and transfer coefficients use the magnitude of the
phase Reynolds number and speed, so a phase flowing backwards has the film of one flowing
forwards. Both cases previously threw. The laminar-layer limit is a textbook result for a
falling film at long exposure; it is not validated here against stagnant-pool data, and it
contains no natural convection. Gas at rest keeps the laminar duct limit $Sh = 3.66$.
Interfacial area, film depth and phase appearance still need independent closure
qualification before predicting seabed pool depletion.

**Gas over an aqueous liquid, and trace components (2026-11-28).** The coupled route
accepts a gas/aqueous pair as well as gas/oil, and any molecular component (water, glycols,
alcohols); ions are refused, and so is a bulk that holds oil and aqueous liquid together.
Interface mole fractions then span nine orders of magnitude (a glycol in the gas, a
hydrocarbon in the water). The Newton step is therefore taken in the logarithm of the
interface fractions, limited to a factor $e^2$ per step: a trace component keeps its sign
and its relative accuracy. With a linear update 4 of 16 gas/water/TEG states (CPA) stopped
in the line search; with the logarithmic update all 16 converge
(`CoupledGasAqueousFilmTest`). A line search that stalls with a scaled residual below 100
(1e-8 in log fugacity and flux, 1e-4 W/m² in heat) is accepted: an association model solves
its site fractions iteratively and does not reproduce residuals below that. The iteration
limit is 150.

**Interface start when the bulk is single phase (2026-11-28).** `initInterphaseSystem()`
flashes the bulk as a whole to start the interface. A liquid evaporating into gas that can
hold all of it is single phase as a whole, although an interface exists. The start then
used the bulk compositions, which are not in equilibrium with each other. It now flashes
mixtures of the two bulk phases (50, 25, 75, 10 and 90 mol% liquid) and takes the first
that splits: a tie line on the mixing line (`InterfaceTieLineInitialisationTest`: equal
fugacities to 1e-6). In a 50 km blowdown and refill test this cut failed coupled solves
from 11 to 5 of about 600.

Where the two bulk fluids are miscible at first contact (no mixture of them splits; above
the critical pressure of the mixing line) no interface equilibrium exists. The coupled
route then fails, or converges to an interface with identical phases on its two sides and
a meaningless flux. A caller must test for miscibility and treat that state separately;
`FilmInterphaseTransfer` does (mode `MISCIBLE`), and `PipelineEvaporationStudy` stops with a warning.

**Start from a given interface (2027-01-02).** At the mean temperature of the two bulk phases, a volatile liquid in
warm gas can have no tie line at all: evaporation cools the interface below both of them.
`NonEquilibriumFluidBoundary.setCoupledFilmStart(interfaceState, molarFluxes)` therefore sets another start, such as the
converged interface of the previous position, or a tie line from `findTieLineOnMixingLine(temperature)`. A null state
restores the default start.

**Finite-flux correction (2027-01-02).** The coupled route calculates
$\mathbf{\Xi}=\mathbf{\Phi}\,e^{\mathbf{\Phi}}\,(e^{\mathbf{\Phi}}-\mathbf{I})^{-1}$ as a full matrix function, with a
scaled series and repeated doubling. The segregated route keeps its eigenvalue form, which uses only the real part of a
conjugate pair. Both are equal for real eigenvalues. The real-part form jumps by some percent where two eigenvalues
merge into a pair, and that jump stopped the line search for ethane droplets at 40 bara.

### 5.3 Numerical Stability

**Under-relaxation:** To improve convergence stability:

$$\mathbf{X}^{new} = \omega \cdot \mathbf{X}^{calc} + (1-\omega) \cdot \mathbf{X}^{old}$$

Typical $\omega = 0.3$ to $0.7$.

**Damping:** Limit changes per iteration:

$$|\Delta T^{int}| < \Delta T_{max}$$
$$|\Delta x_i^{int}| < \Delta x_{max}$$

---

## 6. Condensation and Evaporation

### 6.1 Total Mass Transfer Rate

The total interphase mass transfer rate:

$$\Gamma = \sum_{i=1}^n M_i \cdot N_i \cdot a \quad [kg/(m^3 \cdot s)]$$

Where:
- $M_i$ = molecular weight of component $i$ [kg/mol]
- $N_i$ = molar flux [mol/(m²·s)]
- $a$ = specific interfacial area [m²/m³]

### 6.2 Condensation (Vapor → Liquid)

Condensation occurs when:
- $T_G > T_L$ (sensible cooling)
- $y_i^{bulk} > y_i^{int}$ (supersaturation in gas)

Heat released:
$$Q_{cond} = \sum_i N_i \cdot \Delta H_{vap,i}$$

### 6.3 Evaporation (Liquid → Vapor)

Evaporation occurs when:
- $T_L > T_G$ (sensible heating)
- $x_i^{bulk} > x_i^{int}$ (supersaturation in liquid)

Heat absorbed:
$$Q_{evap} = -\sum_i N_i \cdot \Delta H_{vap,i}$$

### 6.4 Component Selectivity

In multicomponent systems, components transfer at different rates based on:
- Volatility differences ($K_i$ values)
- Diffusivity differences ($D_{ij}$)
- Bulk composition gradients

Light components (high $K$) tend to evaporate preferentially.
Heavy components (low $K$) tend to condense preferentially.

---

## 7. Physical Properties

### 7.1 Binary Diffusion Coefficients

**Gas Phase (Chapman-Enskog):**

$$D_{ij}^G = \frac{0.00266 T^{3/2}}{P M_{ij}^{1/2} \sigma_{ij}^2 \Omega_D}$$

Where:
- $M_{ij} = 2/(1/M_i + 1/M_j)$ = reduced molecular weight
- $\sigma_{ij}$ = collision diameter [Å]
- $\Omega_D$ = collision integral

**Liquid Phase (Wilke-Chang):**

$$D_{ij}^L = \frac{7.4 \times 10^{-8} (\phi M_j)^{1/2} T}{\mu_L V_i^{0.6}}$$

Where:
- $\phi$ = association parameter (2.6 for water)
- $M_j$ = molecular weight of solvent
- $\mu_L$ = liquid viscosity [cP]
- $V_i$ = molar volume at boiling point [cm³/mol]

### 7.2 Thermal Conductivity

**Gas Phase (Eucken correlation):**

$$k_G = \mu_G \left(c_{p,G} + \frac{5R}{4M}\right)$$

**Liquid Phase:**
From NeqSim thermodynamic model or correlations.

### 7.3 Heat of Vaporization

From equation of state:

$$\Delta H_{vap,i} = H_i^{vapor} - H_i^{liquid}$$

Or from Watson correlation for pure components:

$$\Delta H_{vap} = \Delta H_{vap,0} \left(\frac{1 - T_r}{1 - T_{r,0}}\right)^{0.38}$$

---

## 8. Implementation in NeqSim

### 8.1 Enabling Non-Equilibrium Transfer

```java
TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.builder()
    .withFluid(fluid)
    .withDiameter(0.1, "m")
    .withLength(100, "m")
    .withNodes(50)
    .enableNonEquilibriumMassTransfer()  // Enable mass transfer calculation
    .enableNonEquilibriumHeatTransfer()  // Enable heat transfer calculation
    .build();
```

### 8.2 Accessing Mass Transfer Results

```java
// Get mass transfer rates
double[] massTransferRate = pipe.getInterphaseMassTransferRate();

// Get component fluxes at each node
double[][] componentFluxes = pipe.getComponentFluxProfile();

// Get interfacial area profile
double[] interfacialArea = pipe.getInterfacialAreaProfile();

// Get mass transfer coefficients
double[] k_G = pipe.getGasMassTransferCoefficientProfile();
double[] k_L = pipe.getLiquidMassTransferCoefficientProfile();
```

### 8.3 Accessing Heat Transfer Results

```java
// Get heat transfer coefficients
double[] h_G = pipe.getGasHeatTransferCoefficientProfile();
double[] h_L = pipe.getLiquidHeatTransferCoefficientProfile();
double[] h_overall = pipe.getOverallInterphaseHeatTransferCoefficientProfile();

// Get interface temperature
double[] T_interface = pipe.getInterfaceTemperatureProfile();

// Get heat flux
double[] q = pipe.getInterphaseHeatFluxProfile();

// Get total heat transferred
double totalHeat = pipe.getTotalInterphaseHeatTransfer();
```

### 8.4 Relevant Classes

| Class | Description |
|-------|-------------|
| `FluidBoundaryInterface` | Interface between phases, calculates mass/heat transfer |
| `HeatTransferCoefficientCalculator` | Heat transfer coefficient correlations |
| `InterphaseTwoPhase` | Interphase calculations for two-phase flow |
| `FluidBoundaryInterfaceHMT` | Heat and mass transfer at interface |

### 8.5 Complete Example

```java
import neqsim.fluidmechanics.flowsystem.twophaseflowsystem.twophasepipeflowsystem.*;
import neqsim.thermo.system.*;

public class HeatMassTransferExample {
    public static void main(String[] args) {
        // Create multicomponent fluid
        SystemInterface fluid = new SystemSrkEos(300.0, 50.0);
        fluid.addComponent("methane", 0.70, 0);
        fluid.addComponent("ethane", 0.15, 0);
        fluid.addComponent("propane", 0.05, 0);
        fluid.addComponent("water", 0.10, 1);
        fluid.createDatabase(true);
        fluid.setMixingRule(2);

        // Build pipe with heat/mass transfer using builder
        TwoPhasePipeFlowSystem pipe = TwoPhasePipeFlowSystem.builder()
            .withFluid(fluid)
            .withDiameter(0.1, "m")
            .withLength(500, "m")
            .withNodes(100)
            .withFlowPattern(FlowPattern.ANNULAR)
            .withConvectiveBoundary(278.15, "K", 15.0)  // Cold ambient
            .build();

        // Solve with heat and mass transfer, get structured results
        PipeFlowResult result = pipe.solveWithHeatAndMassTransfer();

        // Access results via PipeFlowResult container
        System.out.println("Temperature change: " + result.getTemperatureChange() + " K");
        System.out.println("Pressure drop: " + result.getTotalPressureDrop() + " bar");
        System.out.println("Total heat loss: " + result.getTotalHeatLoss() + " W");
        System.out.println(result);  // Formatted summary

        // Export profiles for analysis
        Map<String, double[]> profiles = result.toMap();
    }
}
```

---

### 8.6 Reactive enhancement selection

`ReactiveKrishnaStandartFilmModel` supports algebraic enhancement, selected by
`setEnhancementType(1)` and used by default. It estimates CO2 enhancement in the
liquid phase using the configured reaction kinetics; other components and the gas
phase receive unit enhancement.

Numerical reactive enhancement is **not implemented**. Previously, any type other
than `1` selected an unfinished class whose zero-initialized enhancement vector
silently suppressed mass transfer. Such selections now throw
`UnsupportedOperationException` immediately and retain the previously selected
model. Direct construction of `EnhancementFactorNumeric` also throws. Existing
callers requesting type `0`, `2`, or another value must explicitly choose the
algebraic model if its assumptions suit their application. This correction does
not supply or validate a numerical reaction-diffusion solver.

## 9. Validation and Benchmarks

### 9.1 Literature Validation

| Test Case | Literature | NeqSim | Deviation |
|-----------|------------|--------|-----------|
| Dittus-Boelter (turbulent) | Experimental | +3.2% | Within uncertainty |
| Lockhart-Martinelli | Original data | +8.5% | Acceptable |
| Stratified flow transition | Taitel-Dukler | Good agreement | - |

---

## 10. References

1. **Krishna, R. and Standart, G.L. (1976)**. "A multicomponent film model incorporating a general matrix method of solution to the Maxwell-Stefan equations." AIChE Journal, 22(2), 383-389.

2. **Taylor, R. and Krishna, R. (1993)**. *Multicomponent Mass Transfer*. Wiley Series in Chemical Engineering.

3. **Bird, R.B., Stewart, W.E., and Lightfoot, E.N. (2002)**. *Transport Phenomena*, 2nd Edition. John Wiley & Sons.

4. **Chilton, T.H. and Colburn, A.P. (1934)**. "Mass Transfer (Absorption) Coefficients Prediction from Data on Heat Transfer and Fluid Friction." Industrial & Engineering Chemistry, 26(11), 1183-1187.

5. **Incropera, F.P. and DeWitt, D.P. (2002)**. *Fundamentals of Heat and Mass Transfer*, 5th Edition. John Wiley & Sons.

6. **Solbraa, E. (2002)**. "Measurement and Calculation of Two-Phase Flow in Pipes." PhD Thesis, Norwegian University of Science and Technology.

7. **Dittus, F.W. and Boelter, L.M.K. (1930)**. "Heat transfer in automobile radiators of the tubular type." University of California Publications in Engineering, 2, 443-461.

8. **Gnielinski, V. (1976)**. "New equations for heat and mass transfer in turbulent pipe and channel flow." International Chemical Engineering, 16(2), 359-368.

---

*Document generated for NeqSim Interphase Heat and Mass Transfer Module*
