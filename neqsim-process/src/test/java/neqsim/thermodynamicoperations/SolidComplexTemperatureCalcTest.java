package neqsim.thermodynamicoperations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.WaterPhaseBoundaryResult;
import neqsim.thermodynamicoperations.WaterPhaseBoundaryResult.BoundaryResult;
import neqsim.thermodynamicoperations.flashops.saturationops.FreezingPointResult;
import neqsim.thermodynamicoperations.flashops.saturationops.SolidComplexTemperatureResult;
import neqsim.util.exception.IsNaNException;

/**
 * Regression tests for bracketed aqueous glycol-water solid-complex equilibrium temperatures.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SolidComplexTemperatureCalcTest {
  /**
   * Checks that both MEG-water and TEG-water complex equilibria converge and pass final residual verification.
   *
   * @param glycol glycol component name
   * @param glycolWeightPercent glycol mass fraction of the glycol-water mixture
   */
  @ParameterizedTest
  @CsvSource({"MEG, 60.0", "TEG, 80.0"})
  void calculatesGlycolWaterComplexTemperature(String glycol, double glycolWeightPercent) {
    double waterMolarMass = 0.01801528;
    double glycolMolarMass = "MEG".equals(glycol) ? 0.06206784 : 0.15017;
    double waterMassKg = (100.0 - glycolWeightPercent) / 100.0;
    double glycolMassKg = glycolWeightPercent / 100.0;
    SystemInterface fluid = new SystemSrkCPAstatoil(250.0, 1.01325);
    fluid.addComponent("water", waterMassKg / waterMolarMass);
    fluid.addComponent(glycol, glycolMassKg / glycolMolarMass);
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    fluid.init(0);
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);

    SolidComplexTemperatureResult result = operations.calcSolidComplexTemperatureWithDiagnostics(glycol, "water");

    assertTrue(result.isConverged(), result.getFailureReason());
    assertEquals(glycol, result.getComponent1());
    assertEquals("water", result.getComponent2());
    assertTrue(Double.isFinite(result.getTemperatureK()));
    assertTrue(result.getTemperatureK() >= 0.5 && result.getTemperatureK() <= 5000.0);
    assertTrue(result.getIterations() > 0);
    assertTrue(Math.abs(result.getResidual()) < 1.0e-10, "Final dimensionless residual must meet tolerance");
    assertEquals(result.getTemperatureK(), fluid.getTemperature(), 1.0e-10);
  }

  @ParameterizedTest
  @ValueSource(strings = {"MEG", "TEG", "methanol"})
  void usesSameComplexParametersInBothOrders(String solute) {
    SystemInterface fluid = binaryFeed(245.0, solute);
    SystemInterface reverseFluid = fluid.clone();
    SolidComplexTemperatureResult forward = new ThermodynamicOperations(fluid)
        .calcSolidComplexTemperatureWithDiagnostics(solute, "water");
    SolidComplexTemperatureResult reverse = new ThermodynamicOperations(reverseFluid)
        .calcSolidComplexTemperatureWithDiagnostics("water", solute);

    assertTrue(forward.isConverged(), forward.getFailureReason());
    assertTrue(reverse.isConverged(), reverse.getFailureReason());
    assertEquals(forward.getTemperatureK(), reverse.getTemperatureK(), 1.0e-7);
    assertEquals("water", reverse.getComponent1());
    assertEquals(solute, reverse.getComponent2());
  }

  @Tag("slow")
  @ParameterizedTest
  @ValueSource(doubles = {100.0, 400.0})
  void findsMegComplexFromColdAndWarmStarts(double temperature) {
    SystemInterface fluid = binaryFeed(temperature, "MEG");
    SolidComplexTemperatureResult result = new ThermodynamicOperations(fluid)
        .calcSolidComplexTemperatureWithDiagnostics("MEG", "water");

    assertTrue(result.isConverged(), result.getFailureReason());
    assertEquals(220.56723, result.getTemperatureK(), 0.0001);
    assertEquals(result.getTemperatureK(), fluid.getTemperature(), 1.0e-10);
    assertTrue(Math.abs(result.getResidual()) < 1.0e-10);
  }

  @Test
  void returnsFailureWithoutChangingInputWhenNoAqueousPhaseIsAvailable() {
    SystemInterface fluid = binaryFeed(100.0, "MEG");
    fluid.setForceSinglePhase(PhaseType.GAS);
    SolidComplexTemperatureResult result = new ThermodynamicOperations(fluid)
        .calcSolidComplexTemperatureWithDiagnostics("MEG", "water");

    assertFalse(result.isConverged());
    assertFalse(result.getFailureReason().isEmpty());
    assertThrows(IllegalStateException.class, result::getTemperatureK);
    assertEquals(100.0, fluid.getTemperature(), 1.0e-10);
  }

  private SystemInterface binaryFeed(double temperature, String solute) {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperature, 1.01325);
    fluid.addComponent("water", 0.712);
    fluid.addComponent(solute, 0.288);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Checks the four gas-bearing boundaries on one 100-bara feed basis.
   *
   * @throws IsNaNException if a freezing or hydrate calculation cannot evaluate its equilibrium
   */
  @Test
  void calculatesGasBearingBoundariesAtOneHundredBara() throws IsNaNException {
    SystemInterface iceFluid = gasBearingMegFeed(60.0);
    iceFluid.setSolidPhaseCheck("water");
    FreezingPointResult ice = new ThermodynamicOperations(iceFluid).freezingPointTemperatureFlashResult();

    SystemInterface megFluid = gasBearingMegFeed(60.0);
    megFluid.setSolidPhaseCheck("MEG");
    FreezingPointResult megCrystal = new ThermodynamicOperations(megFluid).freezingPointTemperatureFlashResult();

    SystemInterface complexFluid = gasBearingMegFeed(60.0);
    SolidComplexTemperatureResult complex = new ThermodynamicOperations(complexFluid)
        .calcSolidComplexTemperatureWithDiagnostics("MEG", "water");

    WaterPhaseBoundaryResult boundaries = new ThermodynamicOperations(gasBearingMegFeed(60.0))
        .cpaWaterPhaseBoundaryTemperatures();
    BoundaryResult hydrate = boundaries.getHydrate();

    assertTrue(ice.isConverged(), ice.getFailureReason());
    assertTrue(megCrystal.isConverged(), megCrystal.getFailureReason());
    assertTrue(complex.isConverged(), complex.getFailureReason());
    assertTrue(hydrate.isConverged(), hydrate.getDiagnostic());
    assertEquals(-50.0936, ice.getTemperature("C"), 0.001);
    assertEquals(-75.2292, megCrystal.getTemperature("C"), 0.001);
    assertEquals(-51.6140, complex.getTemperature("C"), 0.001);
    assertEquals(-9.0590, hydrate.getTemperatureC(), 0.001);
  }

  /**
   * Builds a normalized 100-bara natural-gas feed with a specified aqueous MEG mass fraction.
   *
   * @param megWeightPercent MEG mass fraction of the MEG-water mixture
   * @return configured gas-bearing CPA fluid
   */
  private SystemInterface gasBearingMegFeed(double megWeightPercent) {
    double waterMoles = (100.0 - megWeightPercent) / 0.01801528;
    double megMoles = megWeightPercent / 0.06206784;
    double aqueousMoles = waterMoles + megMoles;
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15, 100.0);
    fluid.addComponent("methane", 0.765);
    fluid.addComponent("ethane", 0.068);
    fluid.addComponent("propane", 0.017);
    fluid.addComponent("water", 0.15 * waterMoles / aqueousMoles);
    fluid.addComponent("MEG", 0.15 * megMoles / aqueousMoles);
    fluid.createDatabase(true);
    fluid.setMixingRule(10);
    return fluid;
  }
}
