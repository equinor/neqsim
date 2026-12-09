---
title: "Product-Calibrated Flocculant Response Model"
description: "Reference guide to the neqsim.process.chemistry.flocculation package: active-dose conversion, bridging flocculation with overdose, shear break-up, settling, calibration to bottle tests, independent held-out validation and P10/P50/P90 prediction for produced-water flocculants."
---

# Product-Calibrated Flocculant Response Model

`neqsim.process.chemistry.flocculation` turns bottle (jar) tests of one flocculant
product into a response model that predicts the residual oil or solids concentration
for a dose, a water and a mixing and settling duty.

The package holds **no parameters for any commercial product**. A model predicts only
after it has been fitted to bottle tests of the actual product and water, and every
prediction states whether the model passed an independent held-out validation and
whether the operating point lies inside the range of those tests. A qualified engineer
has to review the source data and the validation before a result is used for an
operational, allocation or environmental decision.

## When to use it

| Question | Use |
|----------|-----|
| What residual do we expect at this dose, and how uncertain is it? | `FlocculantResponseModel.predict` |
| Where is the optimum dose, and what does overdosing cost? | `FlocculantResponseModel.findOptimumDose` |
| Do our bottle tests support a model at all? | `FlocculantResponseCalibrator.calibrate` and its report |
| What is the active concentration of a dosed product? | `FlocculantProduct.toActiveDoseMgL` |

For demulsifier dose versus oil-in-water with dosing lag and monthly compliance, use the
classes in `neqsim.process.equipment.watertreatment` instead.

## Classes

| Class | Role |
|-------|------|
| `FlocculantProduct` | Product identity (name, batch, safety data sheet revision, chemistry class) and active-dose conversion |
| `FlocculationConditions` | Water chemistry, particle, mixing and settling inputs of a test or operating point |
| `BottleTestRecord` | One measured point with its campaign identifier |
| `FlocculantResponseParameters` | The nine model parameters; all unset until fitted or fixed |
| `FlocculantResponseCalibrator` | Fit, evidence checks and held-out validation |
| `FlocculantResponseModel` | Response equations, prediction, optimum dose |
| `FlocculationPrediction`, `FlocculationResult` | Prediction with band and flags; mechanistic breakdown |
| `FlocculantCalibrationReport` | Fitted values, standard errors, training and held-out errors, warnings |

## Model

**Active dose.** A product dose $q$ is converted to active concentration $C_a$ (mg/L)
with the product density $\rho_{prod}$ and active mass fraction $w_a$:

$$
C_a = q \, \frac{\rho_{prod}}{1000} \, w_a \quad \text{(ppm by volume)}, \qquad
C_a = q \, \frac{\rho_{w}}{1000} \, w_a \quad \text{(ppm by mass)}
$$

**Surface dose.** Polymer adsorbs on particle surface, so the dose is expressed per
surface area. With inlet concentration $C_{in}$, particle density $\rho_p$ and Sauter
diameter $d_{32} = d_{50} \exp(-0.5 \ln^2 \sigma_g)$:

$$
D = \frac{C_a}{C_{in} \cdot 6 / (\rho_p d_{32})}
$$

**Coverage and collision efficiency.** The covered surface fraction is
$\theta = D / (D + D_{opt})$. Bridging needs covered and bare surface, so the collision
efficiency follows the La Mer and Healy form, which is highest at half coverage and
falls again on overdosing:

$$
\alpha = \alpha_0 + (1 - \alpha_0) \, 4 \theta (1 - \theta)
$$

The optimum surface dose can shift with water chemistry through two empirical
coefficients, $D_{opt} = D_{opt}^{ref} \exp\left[k_{pH}(pH - pH_{ref}) + k_S \ln(S/S_{ref})\right]$.
They can only be fitted when the bottle tests vary pH or salinity.

**Flocculation with break-up.** Primary particles are captured by shear collisions at
the Smoluchowski rate and released by floc break-up (Argaman and Kaufman). With
velocity gradient $G$, particle volume fraction $\phi$ and mixing time $t_m$:

$$
k_a = \frac{4}{\pi} k_{agg} \, \alpha \, \phi \, G, \qquad k_b = K_B G^2, \qquad
f = r + (1 - r) e^{-k_a t_m}, \quad r = \min(1, k_b / k_a)
$$

where $f$ is the fraction of primary particles that is not in flocs after mixing.

**Separation.** Flocs have a shear-limited diameter
$d_f = d_{f,ref} (G_{ref}/G)^{\gamma}$ with $G_{ref} = 50\ \text{s}^{-1}$ and a fractal
excess density $\Delta\rho_f = \Delta\rho_p (d_f/d_{50})^{D_f - 3}$. Flocs and primary
particles move at their Stokes velocity $v = g \Delta\rho d^2 / (18 \mu)$ for the time
$t_s$ over the depth $H$. The removed fraction of a size class is $\min(1, v t_s / H)$
for a quiescent column and $1 - e^{-v t_s / H}$ for a vertically mixed zone. Primary
particles are integrated over their log-normal size distribution.

**Residual.** $C_{out} / C_{in} = f (1 - R_p) + (1 - f)(1 - R_f)$.

### Parameters

| Parameter | Symbol | Unit | Search range |
|-----------|--------|------|--------------|
| `OPTIMUM_SURFACE_DOSE_MG_PER_M2` | $D_{opt}^{ref}$ | mg/m2 | 0.001 to 100 |
| `AGGREGATION_RATE_FACTOR` | $k_{agg}$ | - | 0.001 to 1000 |
| `BASE_COLLISION_FRACTION` | $\alpha_0$ | - | 0 to 1 |
| `BREAKUP_CONSTANT_S` | $K_B$ | s | 1e-10 to 0.01 |
| `REFERENCE_FLOC_DIAMETER_UM` | $d_{f,ref}$ | um | 1 to 10000 |
| `FLOC_SHEAR_EXPONENT` | $\gamma$ | - | 0 to 2 |
| `FLOC_FRACTAL_DIMENSION` | $D_f$ | - | 1.5 to 3 |
| `PH_SENSITIVITY` | $k_{pH}$ | 1/pH | -3 to 3 |
| `SALINITY_SENSITIVITY` | $k_S$ | - | -3 to 3 |

The ranges bound the search. They are not estimates for any product.

## Evidence the calibrator requires

A `BottleTestRecord` takes a snapshot of the measured conditions when it is created.
`getConditions()` returns an independent copy, so reusing or editing a conditions
object for another test cannot silently alter existing calibration evidence.

`FlocculantResponseCalibrator.calibrate()` throws `IllegalStateException` when:

| Condition | Reason |
|-----------|--------|
| A product identity field is missing | A fit cannot be assigned to a product without name, batch, safety data sheet revision, chemistry class, active content and density |
| A parameter is neither fitted nor fixed | There are no default values |
| Fewer than three different doses | A dose response is not defined |
| Fewer than (fitted parameters + 2) training points | The fit would have no residual degrees of freedom |
| `PH_SENSITIVITY` is fitted without three pH values spanning 0.5 pH | The data cannot determine it; fix it to 0 to keep the model to the tested pH |
| `SALINITY_SENSITIVITY` is fitted without three salinities spanning a factor 1.5 | Same |
| Held-out points share a campaign with the training data | The validation would not be independent |
| Held-out points are given without acceptance criteria | Finite, positive criteria have to be stated before the validation runs; infinite limits are rejected |
| Fewer than three held-out points | Too few for an error statistic |

The resulting status is `CALIBRATED_UNVALIDATED` (no held-out data), `VALIDATED` or
`VALIDATION_FAILED`. The report lists fitted parameters that the data do not determine
well (`getPoorlyIdentified()`); fix those to a stated value or add tests that vary the
governing input. Floc size, shear exponent and fractal dimension are typically only
identifiable when settling time or velocity gradient is varied.

## Uncertainty

`predict` returns the 10th, 50th and 90th percentile of the outlet concentration. The
band combines the covariance of the fitted parameters (linearised) with the residual
scatter, taken as the larger of the training residual standard deviation and the
held-out root mean square error. Errors are stated as residual fraction
$C_{out}/C_{in}$. To propagate uncertainty in the inputs (dose, velocity gradient,
droplet size), wrap `predict` in `ChemistryUncertaintyAnalyzer`.

## Complete example

The bottle-test numbers below are **synthetic and illustrative**. They show the
workflow; they are not data for any product.

<!-- flocculant-response-example: complete -->
```java
import neqsim.process.chemistry.flocculation.BottleTestRecord;
import neqsim.process.chemistry.flocculation.FlocculantCalibrationReport;
import neqsim.process.chemistry.flocculation.FlocculantProduct;
import neqsim.process.chemistry.flocculation.FlocculantProduct.ChemistryClass;
import neqsim.process.chemistry.flocculation.FlocculantProduct.DoseBasis;
import neqsim.process.chemistry.flocculation.FlocculantResponseCalibrator;
import neqsim.process.chemistry.flocculation.FlocculantResponseModel;
import neqsim.process.chemistry.flocculation.FlocculantResponseModel.CalibrationStatus;
import neqsim.process.chemistry.flocculation.FlocculantResponseParameters.Parameter;
import neqsim.process.chemistry.flocculation.FlocculationConditions;
import neqsim.process.chemistry.flocculation.FlocculationConditions.SettlingRegime;
import neqsim.process.chemistry.flocculation.FlocculationPrediction;

public final class FlocculantResponseExample {
    private FlocculantResponseExample() {
    }

    private static FlocculationConditions conditions(double inletMgL, double velocityGradient) {
        return new FlocculationConditions()
                .setWaterChemistry(45.0, 7.0, 35000.0)       // degC, pH, TDS mg/L
                .setWaterProperties(1020.0, 6.0e-4)          // kg/m3, Pa s
                .setParticles(inletMgL, 8.0, 1.6, 850.0)     // mg/L, d50 um, sigma_g, kg/m3
                .setMixing(velocityGradient, 300.0)          // G 1/s, s
                .setSettling(600.0, 0.10, SettlingRegime.IDEAL_QUIESCENT); // s, m
    }

    public static void main(String[] args) {
        // 1. Product identity: every field is required before a calibration.
        FlocculantProduct product = new FlocculantProduct("EXAMPLE-FLOC")
                .setBatchId("LOT-0001")
                .setSafetyDataSheetRevision("rev 3, 2026-01-15")
                .setChemistryClass(ChemistryClass.CATIONIC_POLYELECTROLYTE)
                .setActiveMassFraction(0.30)
                .setProductDensityKgM3(1050.0);

        // 2. Bottle tests: two training campaigns and one independent held-out campaign.
        double[] doses = {0.0, 0.2, 0.4, 0.75, 1.5, 3.0, 6.0, 12.0};          // ppm by volume
        double[] outletA = {235.6, 42.5, 26.8, 21.6, 25.4, 52.1, 82.1, 130.6}; // mg/L
        double[] outletB = {179.9, 34.0, 24.3, 26.9, 38.0, 62.8, 90.7, 129.2};
        double[] holdoutDoses = {0.3, 0.6, 1.0, 2.0, 5.0};
        double[] outletC = {27.2, 22.4, 24.5, 29.7, 66.1};

        FlocculantResponseCalibrator calibrator = new FlocculantResponseCalibrator(product);
        for (int i = 0; i < doses.length; i++) {
            calibrator.addTrainingRecord(new BottleTestRecord("2026-01-A", doses[i],
                    DoseBasis.PPM_VOLUME, conditions(300.0, 40.0), outletA[i]));
            calibrator.addTrainingRecord(new BottleTestRecord("2026-01-B", doses[i],
                    DoseBasis.PPM_VOLUME, conditions(200.0, 80.0), outletB[i]));
        }
        for (int i = 0; i < holdoutDoses.length; i++) {
            calibrator.addHoldoutRecord(new BottleTestRecord("2026-02-C", holdoutDoses[i],
                    DoseBasis.PPM_VOLUME, conditions(250.0, 60.0), outletC[i]));
        }

        // 3. Decide every parameter: fit what the tests vary, fix the rest to stated values.
        calibrator.fit(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2, Parameter.AGGREGATION_RATE_FACTOR,
                Parameter.BASE_COLLISION_FRACTION, Parameter.BREAKUP_CONSTANT_S);
        calibrator.fix(Parameter.REFERENCE_FLOC_DIAMETER_UM, 150.0)   // from floc imaging
                .fix(Parameter.FLOC_SHEAR_EXPONENT, 0.5)
                .fix(Parameter.FLOC_FRACTAL_DIMENSION, 2.3)
                .fix(Parameter.PH_SENSITIVITY, 0.0)                   // tests at one pH
                .fix(Parameter.SALINITY_SENSITIVITY, 0.0);            // tests at one salinity

        // 4. State the acceptance criteria before validating (residual fraction units).
        calibrator.setAcceptanceCriteria(0.04, 0.03);

        FlocculantResponseModel model = calibrator.calibrate();
        FlocculantCalibrationReport report = model.getCalibrationReport();
        if (model.getCalibrationStatus() != CalibrationStatus.VALIDATED) {
            throw new IllegalStateException("Validation failed: " + report.getWarnings());
        }

        // 5. Predict inside the range of the tests.
        FlocculationConditions duty = conditions(250.0, 60.0);
        FlocculationPrediction prediction = model.predict(duty, 1.0, DoseBasis.PPM_VOLUME);
        double p10 = prediction.getOutletP10MgL();
        double p50 = prediction.getOutletP50MgL();
        double p90 = prediction.getOutletP90MgL();
        double optimumDose = model.findOptimumDose(duty, DoseBasis.PPM_VOLUME, 0.0, 12.0);

        if (!prediction.isQualified() || !(p10 < p50 && p50 < p90)) {
            throw new IllegalStateException("Unexpected prediction: " + prediction.toMap());
        }
        if (!(optimumDose > 0.3 && optimumDose < 1.5) || report.getHoldoutRmse() > 0.04) {
            throw new IllegalStateException("Unexpected calibration: " + report.toJson());
        }
    }
}
```

`prediction.isQualified()` is true only when the model status is `VALIDATED` and all
inputs lie inside the calibration envelope. `model.toJson()` and `report.toJson()` give
the full record for a task `results.json`.

## Units

| Quantity | Unit |
|----------|------|
| Product dose | as stated by `DoseBasis`: uL/L (`PPM_VOLUME`), mg/kg (`PPM_MASS`) or mg/L |
| Concentrations | mg/L |
| Particle diameter | um, volume median |
| Velocity gradient | 1/s |
| Times | s |
| Settling depth | m |
| Water viscosity | Pa s; `FlocculationConditions.freshWaterViscosityPas(tempC)` gives a fresh-water estimate |
| Errors in the report | residual fraction $C_{out}/C_{in}$; `getHoldoutRmseMgL()` gives mg/L |

## Limitations

- The model is a calibrated correlation with mechanistic structure. It interpolates
  between bottle tests; it does not predict a product from its chemistry.
- A fit belongs to one product batch, one water and one particle population. A change of
  any of them needs new tests.
- Bottle tests do not reproduce the shear history and residence time distribution of a
  vessel. Transfer to plant scale needs plant data.
- Stokes settling is assumed; a prediction warns when the floc Reynolds number exceeds 1.
- Dissolved-polymer thermodynamics of aqueous polyelectrolytes is not modelled. For
  oil-phase additives and polymers see
  [PC-SAFT for asphaltenes, additives and polymers](../pvtsimulation/flowassurance/pcsaft_complex_molecules.md).
- The tests of this package use synthetic data generated from the model equations. They
  verify the algorithms, not the physics for a product.

## References

1. Smoluchowski, M. (1917). Versuch einer mathematischen Theorie der Koagulationskinetik kolloider Loesungen. Z. Phys. Chem. 92, 129-168.
2. Camp, T.R., Stein, P.C. (1943). Velocity gradients and internal work in fluid motion. J. Boston Soc. Civ. Eng. 30, 219-237.
3. La Mer, V.K., Healy, T.W. (1963). Adsorption-flocculation reactions of macromolecules at the solid-liquid interface. Rev. Pure Appl. Chem. 13, 112-133.
4. Argaman, Y., Kaufman, W.J. (1970). Turbulence and flocculation. J. Sanit. Eng. Div. ASCE 96, 223-241.
5. Parker, D.S., Kaufman, W.J., Jenkins, D. (1972). Floc breakup in turbulent flocculation processes. J. Sanit. Eng. Div. ASCE 98, 79-99.
6. Hazen, A. (1904). On sedimentation. Trans. ASCE 53, 45-88.
7. ASTM D2035. Standard Practice for Coagulation-Flocculation Jar Test of Water.
