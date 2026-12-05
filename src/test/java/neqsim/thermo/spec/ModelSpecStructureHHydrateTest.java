package neqsim.thermo.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.StructureHHydrate;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.TPHydrateFlash;
import neqsim.thermodynamicoperations.flashops.saturationops.HydrateEquilibriumDiagnostics;

/**
 * Checks the fitted methane/promoter structure-H model against measured four-phase boundaries and guest balances.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ModelSpecStructureHHydrateTest {
  /**
   * Makes a feed with water and excess hydrocarbon liquid for the measured four-phase curve.
   *
   * @param t temperature in kelvin
   * @param p pressure in bara
   * @param promoter NeqSim component name
   * @return prepared PR fluid
   */
  private static SystemInterface feed(double t, double p, String promoter) {
    SystemInterface fluid = new SystemPrEos(t, p);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 8.0);
    fluid.addComponent(promoter, 1.0);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Tests the end-to-end fluid flash, lattice selection and measured pressure, including independent studies.
   *
   * @param promoter NeqSim name of the large guest
   * @param t measured temperature in K
   * @param mpa measured pressure in MPa
   * @param role fit or independent holdout
   * @param doi primary source
   * @throws Exception on calculation failure
   */
  @ParameterizedTest(name = "{0} at {1} K ({3})")
  @CsvFileSource(resources = "/data/chemistry_benchmarks/structure_h_methane_promoters.csv", numLinesToSkip = 1)
  void measuredBoundaries(String promoter, double t, double mpa, String role, String doi) throws Exception {
    double measured = 10.0 * mpa;
    SystemInterface fluid = feed(t, measured * 0.95, promoter);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    HydrateEquilibriumDiagnostics result = ops.hydrateFormationPressureWithDiagnostics();
    assertTrue(result.isConverged(), doi);
    assertTrue(result.wasStructureHEvaluated(), doi);
    assertEquals("sH", result.getHydrateStructureName(), doi);
    assertEquals(3, result.getHydrateStructure());
    assertTrue(fluid.hasPhaseType("gas") && fluid.hasPhaseType("oil") && fluid.hasPhaseType("aqueous"), doi);
    assertEquals(HydrateEquilibriumDiagnostics.WaterReference.AQUEOUS_WATER, result.getWaterReference());
    assertEquals(0.0, result.getHydrateResidual(), 1.e-6);
    assertEquals(0.0, result.getComponentBalanceResidual(), 1.e-7);
    double relativeTolerance = "holdout".equals(role) && "M-cy-C6".equals(promoter) ? 0.16 : 0.025;
    assertEquals(measured, result.getPressure(), measured * relativeTolerance, doi);
    System.out.printf(Locale.ROOT, "sH pressure,%s,%s,%.2f,%.5f,%.5f%n", promoter, role, t, measured,
        result.getPressure());
  }

  /** @throws Exception on calculation failure */
  @Test
  void temperatureRoundTripAndCages() throws Exception {
    SystemInterface fluid = feed(279.0, 21.37, "M-cy-C6");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature();
    HydrateEquilibriumDiagnostics result = ops.getHydrateEquilibriumDiagnostics();
    assertEquals("sH", result.getHydrateStructureName());
    assertEquals(277.65, result.getTemperature(), 0.6);
    PhaseHydrate hydrate = (PhaseHydrate) fluid.getPhases()[4];
    double small = hydrate.getCavityOccupancy("methane", 3, 0);
    double medium = hydrate.getCavityOccupancy("methane", 3, 1);
    double large = hydrate.getCavityOccupancy("M-cy-C6", 3, 2);
    assertTrue(small > 0.0 && small < 1.0);
    assertTrue(medium > 0.0 && medium < 1.0);
    assertTrue(large > 0.0 && large < 1.0);
    assertEquals(0.0, hydrate.getCavityOccupancy("M-cy-C6", 3, 0));
    assertEquals(0.0, hydrate.getCavityOccupancy("methane", 3, 2));
    assertEquals(34.0 / (3.0 * small + 2.0 * medium + large), hydrate.getHydrationNumber(), 1.e-10);
    assertTrue(hydrate.getMolarVolume("m3/mol") > 0.0);
    fluid.setPressure(28.0);
    assertEquals(21.37, ops.hydrateFormationPressureWithDiagnostics().getPressure(), 0.001);
    ops.hydrateFormationTemperature(3);
    assertEquals(result.getTemperature(), fluid.getTemperature(), 0.001);
  }

  /** @throws Exception on calculation failure */
  @Test
  void missingPromoterKeepsCubicLattices() throws Exception {
    ThermodynamicOperations ops = new ThermodynamicOperations(feed(278.0, 30.0, "ethane"));
    assertTrue(ops.hydrateFormationTemperatureWithDiagnostics().getHydrateStructure() < 3);
    assertFalse(ops.getHydrateEquilibriumDiagnostics().wasStructureHEvaluated());
    assertThrows(IllegalArgumentException.class, () -> ops.hydrateFormationTemperature(3));
    assertEquals(0.0, StructureHHydrate.langmuir("ethane", 2, 280.0));
  }

  /** @throws Exception on calculation failure */
  @Test
  void cpaAndLegacyFixedLatticeCalls() throws Exception {
    SystemInterface fluid = new SystemSrkCPAstatoil(277.65, 21.37);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 8.0);
    fluid.addComponent("M-cy-C6", 1.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateFormationTemperature(3);
    double forced = fluid.getTemperature();
    assertEquals("sH", ops.getHydrateEquilibriumDiagnostics().getHydrateStructureName());
    assertEquals(forced, ops.hydrateFormationTemperatureWithDiagnostics().getTemperature(), 0.001);
    assertEquals("sH", ops.getHydrateEquilibriumDiagnostics().getHydrateStructureName());
    for (int cubic = 1; cubic <= 2; cubic++) {
      ops.hydrateFormationTemperature(cubic);
      assertEquals(cubic, ops.getHydrateEquilibriumDiagnostics().getHydrateStructure());
      assertFalse(ops.getHydrateEquilibriumDiagnostics().wasStructureHEvaluated());
      assertTrue(fluid.getTemperature() < forced);
    }
  }

  /** @throws Exception on calculation failure */
  @Test
  void promoterNamesAndIndependentCloneOccupancies() throws Exception {
    SystemInterface fluid = feed(277.65, 21.37, "neohexane");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    assertEquals("sH", ops.hydrateFormationTemperatureWithDiagnostics().getHydrateStructureName());
    ops.hydrateFormationTemperature(1);
    PhaseHydrate initial = (PhaseHydrate) fluid.getPhases()[4];
    double before = initial.getCavityOccupancy("methane", 1, 0);
    assertTrue(before > 0.0);
    PhaseHydrate duplicate = (PhaseHydrate) fluid.clone().getPhases()[4];
    ComponentHydrate methane = (ComponentHydrate) duplicate.getComponent("methane");
    methane.setRefFug(methane.getComponentNumber(), 0.0);
    assertEquals(0.0, duplicate.getCavityOccupancy("methane", 1, 0));
    assertEquals(before, initial.getCavityOccupancy("methane", 1, 0), 0.0);
  }

  /** Verifies the finite three-cage amount solve, including removal of promoter from the residual fluid. */
  @Test
  void finiteHydrateConservesPromoter() {
    SystemInterface fluid = new SystemPrEos(278.0, 26.0);
    fluid.addComponent("methane", 5.0);
    fluid.addComponent("water", 8.0);
    fluid.addComponent("M-cy-C6", 0.1);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.hydrateTPflash();
    TPHydrateFlash flash = (TPHydrateFlash) ops.getOperation();
    assertTrue(flash.isConverged());
    assertTrue(flash.isHydrateFormed());
    assertEquals(3, flash.getStableHydrateStructure());
    assertTrue(flash.getCavityOccupancy("M-cy-C6", 3, 2) > 0.0);
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      double recovered = 0.0;
      for (int p = 0; p < fluid.getNumberOfPhases(); p++) {
        recovered += fluid.getBeta(p) * fluid.getPhase(p).getComponent(i).getx();
      }
      assertEquals(fluid.getComponent(i).getz(), recovered, 1.e-7);
    }
  }
}
