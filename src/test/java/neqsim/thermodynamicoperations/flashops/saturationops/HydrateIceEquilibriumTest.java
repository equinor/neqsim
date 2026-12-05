package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentSolid;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Ice + hydrate + vapour equilibrium in the hydrate formation-temperature flash.
 *
 * <p>
 * Below the freezing point of the aqueous phase, liquid water is metastable with respect to ice, so the hydrate
 * equilibrium is against ice. The measured points are methane + water ice-hydrate-vapour data of Yasuda and Ohmura
 * (2008), J. Chem. Eng. Data 53, 2182, doi:10.1021/je800396v, Table 1. Before ice was used as the water reference the
 * calculated temperature at 0.971 MPa was 263.5 K against 244.2 K measured; with ice the error over the 19 measured
 * ice-region points of the methane hydrate benchmark is 0.55 K.
 * </p>
 *
 * @author HaidarAlg
 * @version $Id: $Id
 */
public class HydrateIceEquilibriumTest {
  /**
   * Builds and solves a methane + water (+ MEG) hydrate formation temperature with SRK-CPA.
   *
   * @param startK starting temperature in kelvin
   * @param pressureBar pressure in bara
   * @param megMassFraction MEG mass fraction in the aqueous solution
   * @return the solved flash operation, holding the fluid at the hydrate temperature
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  private static HydrateFormationTemperatureFlash solve(double startK, double pressureBar, double megMassFraction)
      throws IsNaNException {
    SystemInterface fluid = new SystemSrkCPAstatoil(startK, pressureBar);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", (1.0 - megMassFraction) / 0.01801528);
    if (megMassFraction > 0) {
      fluid.addComponent("MEG", megMassFraction / 0.06206784);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    fluid.setHydrateCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();
    HydrateFormationTemperatureFlash flash = (HydrateFormationTemperatureFlash) ops.getOperation();
    assertTrue(flash.getDiagnostics().isConverged(), "hydrate solve did not converge");
    return flash;
  }

  /**
   * The ice/liquid fugacity ratio equals the ratio of the vapour pressures of ice and supercooled water at 263.15 K,
   * 259.9 Pa / 286.5 Pa = 0.907 (Murphy and Koop, Q. J. R. Meteorol. Soc. 131 (2005) 1539).
   */
  @Test
  public void iceToLiquidFugacityRatioMatchesVapourPressureRatio() {
    double ratio = ComponentSolid.waterIceToLiquidFugacityRatio(263.15, 1.01325, 6010.0);
    assertEquals(259.9 / 286.5, ratio, 0.002);
    assertEquals(1.0, ComponentSolid.waterIceToLiquidFugacityRatio(273.16, 0.00611657, 6010.0), 1.0e-9);
  }

  /**
   * Measured ice-hydrate-vapour points: within 1.5 K of the measurement, with ice as the reference, and within 0.02 K
   * of the value recorded when the ice reference was introduced.
   *
   * @param measuredK measured temperature in kelvin
   * @param pressureBar measured pressure in bara
   * @param baselineK calculated temperature recorded with this implementation in kelvin
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  @ParameterizedTest(name = "Yasuda and Ohmura (2008): {0} K at {1} bar")
  @CsvSource({"244.2, 9.71, 245.4751", "252.9, 13.24, 253.5659", "262.6, 18.29, 262.8030", "269.1, 22.36, 269.0125"})
  public void iceHydrateVapourMatchesMeasurement(double measuredK, double pressureBar, double baselineK)
      throws IsNaNException {
    HydrateFormationTemperatureFlash flash = solve(measuredK, pressureBar, 0.0);
    double calculatedK = flash.getDiagnostics().getTemperature();
    assertTrue(flash.isIceReference(), "ice should set the water fugacity below the quadruple point");
    assertTrue(flash.getDiagnostics().isIceReference());
    assertEquals(baselineK, calculatedK, 0.02, "regression");
    assertEquals(measuredK, calculatedK, 1.5, "measurement");
  }

  /**
   * The result does not depend on the starting temperature, so a warm start still finds the ice equilibrium.
   *
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  @Test
  public void iceEquilibriumIsFoundFromAWarmStart() throws IsNaNException {
    double cold = solve(244.2, 9.71, 0.0).getDiagnostics().getTemperature();
    double warm = solve(290.0, 9.71, 0.0).getDiagnostics().getTemperature();
    assertEquals(cold, warm, 1.0e-3);
  }

  /**
   * Above the quadruple point liquid water stays the reference and the result is unchanged.
   *
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  @Test
  public void liquidWaterRegionIsUnchanged() throws IsNaNException {
    HydrateFormationTemperatureFlash flash = solve(274.3, 29.03, 0.0);
    assertFalse(flash.isIceReference());
    assertEquals(274.2768, flash.getDiagnostics().getTemperature(), 0.02);
  }

  /**
   * MEG depresses the freezing point, so a sub-zero MEG hydrate point is still against the liquid solution.
   *
   * @throws IsNaNException if the hydrate calculation cannot return a result
   */
  @Test
  public void inhibitedSolutionBelowZeroStaysLiquid() throws IsNaNException {
    HydrateFormationTemperatureFlash flash = solve(266.32, 140.8, 0.5);
    assertFalse(flash.isIceReference());
    assertEquals(265.0336, flash.getDiagnostics().getTemperature(), 0.02);
  }
}
