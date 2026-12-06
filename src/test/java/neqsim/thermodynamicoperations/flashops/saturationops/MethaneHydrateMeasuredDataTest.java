package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Methane hydrate formation temperature against measured three-phase (Lw-H-V) points for methane + water and methane +
 * water + MEG.
 *
 * <p>
 * The points are a representative subset of the methane hydrate benchmark built from the data sets indexed by Zhu et
 * al. (2023), PCCP 25, 16807, doi:10.1039/D3CP01465G (supporting information tables S9 and S32). Values are from the
 * original papers or from NIST SRD 156; the full dataset is in equinor/neqsim-parameterfitting,
 * data/thermodynamics/hydrate/.
 * </p>
 *
 * <p>
 * Two checks per point: the calculated temperature stays within 0.02 K of the value recorded with NeqSim 3.30.0
 * (regression), and within the stated tolerance of the measurement (1 K without inhibitor, 1.5 K with MEG; NeqSim CPA
 * is about 0.3-1.3 K cold for 10-50 wt% MEG).
 * </p>
 *
 * @author NeqSim hydrate benchmark contributors
 */
public class MethaneHydrateMeasuredDataTest {
  /** Excess methane per kg of aqueous solution; the result is insensitive above about 1 mol/kg. */
  private static final double METHANE_MOL_PER_KG = 5.0;

  /**
   * Evaluates the measured state with the standard hydrate temperature operation.
   *
   * @param measuredK measured temperature in K
   * @param pressureBar measured pressure in bara
   * @param megMassFraction MEG mass fraction of the aqueous solution
   * @return verified diagnostic snapshot
   * @throws Exception on flash failure
   */
  private static HydrateEquilibriumDiagnostics hydrateBoundary(double measuredK, double pressureBar,
      double megMassFraction) throws Exception {
    SystemInterface fluid = new SystemSrkCPAstatoil(measuredK, pressureBar);
    fluid.addComponent("methane", METHANE_MOL_PER_KG);
    fluid.addComponent("water", (1.0 - megMassFraction) / 0.01801528);
    if (megMassFraction > 0) {
      fluid.addComponent("MEG", megMassFraction / 0.06206784);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();
    HydrateEquilibriumDiagnostics result = ops.getHydrateEquilibriumDiagnostics();
    assertTrue(result.isConverged(), "hydrate solve did not converge");
    return result;
  }

  @ParameterizedTest(name = "{0}: {1} K at {2} bar, MEG {3}")
  @CsvSource({
      // reference, measured T (K), P (bar), MEG mass fraction, NeqSim result (K): NeqSim 3.30.0 without MEG,
      // the SRK-CPA water-MEG pair fitted to binary water + MEG data with MEG
      "Deaton and Frost (1946), 274.30, 29.03, 0.0, 274.2768",
      "Nixdorf and Oellrich (1997), 283.04, 71.39, 0.0, 282.9064",
      "Nixdorf and Oellrich (1997), 293.57, 249.59, 0.0, 293.2635",
      "Jager and Sloan (2001), 297.58, 423.50, 0.0, 297.4342", "Marshall et al. (1964), 306.70, 1108.33, 0.0, 306.0688",
      "Nakano et al. (1999), 308.74, 1380.00, 0.0, 308.2158", "Ohgaki et al. (1996), 280.30, 54.60, 0.0, 280.4073",
      "Robinson and Ng (1986), 280.19, 65.30, 0.1, 279.5698", "Robinson and Ng (1986), 274.36, 78.60, 0.3, 273.7447",
      "Robinson and Ng (1986), 266.32, 140.80, 0.5, 266.0286"})
  public void hydrateTemperatureMatchesMeasurement(String reference, double measuredK, double pressureBar, double meg,
      double baselineK) throws Exception {
    double calculatedK = hydrateBoundary(measuredK, pressureBar, meg).getTemperature();
    assertEquals(baselineK, calculatedK, 0.02, "regression");
    double tolerance = 1.0;
    assertEquals(measuredK, calculatedK, tolerance, reference);
  }

  /**
   * Yasuda and Ohmura (2008) measured methane hydrate in equilibrium with ice at 244.2 K and 0.971 MPa.
   *
   * @throws Exception on flash failure
   */
  @Test
  public void selectsIceAtMeasuredMethaneBoundary() throws Exception {
    HydrateEquilibriumDiagnostics result = hydrateBoundary(244.2, 9.71, 0.0);
    assertEquals(244.2, result.getTemperature(), 0.55);
    assertEquals(HydrateEquilibriumDiagnostics.WaterReference.ICE_IH, result.getWaterReference());
    assertEquals(1, result.getHydrateStructure());
  }
}
