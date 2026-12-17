package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.Fluid;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Checks fixed lattice selection near the 274 K starting point on water-lean gas. */
class HydrateFixedStructureStartTest {
  /**
   * Use the equilibrium gas above lean TEG, including its trace carryover. Compare sI with the automatic onset and
   * check that an explicit sII request does not silently switch to sI.
   *
   * @param tegPercent TEG mass percentage in the liquid feed before adding methane
   * @param structure requested hydrate lattice
   * @param expectedC numerical regression temperature in degrees Celsius
   * @throws Exception if no equilibrium is returned
   */
  @Tag("slow")
  @ParameterizedTest
  @CsvSource({"97.9,1,1.4255", "98.0,1,0.8476", "98.1,1,0.2407", "98.0,2,-4.6035", "98.7,2,-6.6761"})
  void fixedLatticeInMethaneOverTeg(double tegPercent, int structure, double expectedC) throws Exception {
    SystemInterface mixture = new Fluid()
        .create2(new String[] {"methane", "water", "TEG"}, new double[] {1.0, 100.0 - tegPercent, tegPercent}, "kg/sec")
        .autoSelectModel();
    mixture.setPressure(70.0, "bara");
    mixture.setTemperature(40.0, "C");
    new ThermodynamicOperations(mixture).TPflash();
    SystemInterface gas = mixture.phaseToSystem("gas");
    gas.setHydrateCheck(true);
    SystemInterface reference = gas.clone();
    ThermodynamicOperations operations = new ThermodynamicOperations(gas);
    operations.hydrateFormationTemperature(structure);
    HydrateEquilibriumDiagnostics diagnostics = operations.getHydrateEquilibriumDiagnostics();
    assertTrue(diagnostics.isConverged());
    assertEquals(structure, diagnostics.getHydrateStructure());
    assertEquals(expectedC, gas.getTemperature("C"), 0.01);
    assertEquals(70.0, gas.getPressure("bara"), 1e-8);
    for (int i = 0; i < reference.getNumberOfComponents(); i++) {
      double before = reference.getPhase(0).getComponent(i).getNumberOfmoles();
      assertEquals(before, gas.getPhase(0).getComponent(i).getNumberOfmoles(), before * 1e-8);
    }
    if (structure == 1) {
      HydrateEquilibriumDiagnostics automatic = new ThermodynamicOperations(reference)
          .hydrateFormationTemperatureWithDiagnostics();
      assertTrue(automatic.isConverged());
      assertEquals(1, automatic.getHydrateStructure());
      assertEquals(reference.getTemperature(), gas.getTemperature(), 1e-4);
    }
  }
}
