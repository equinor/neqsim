package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Numerical qualification for the frozen dilute-water recovery benchmark families.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class DiluteWaterRecoveryBenchmarkTest extends neqsim.NeqSimTest {
  /**
   * Requires cold, repeated and nearby changed-state flashes to preserve closure and phase selection.
   */
  @Test
  void frozenFamiliesCloseAcrossColdRepeatedAndChangedFlashes() {
    for (String family : DiluteWaterRecoveryBenchmark.families()) {
      SystemInterface system = DiluteWaterRecoveryBenchmark.create(family);
      double originalMoles = system.getTotalNumberOfMoles();
      double originalMass = StabilityOptimizationBenchmark.inventoryMass(system);
      double temperature = system.getTemperature();
      double pressure = system.getPressure();

      flashAndAssert(system, originalMoles, originalMass, family + " cold");
      assertAqueousSelection(system, family);
      SystemInterface cold = system.clone();

      flashAndAssert(system, originalMoles, originalMass, family + " repeat");
      assertEquivalent(cold, system, family + " repeat");

      system.setTemperature(temperature + 0.25);
      system.setPressure(pressure * 0.995);
      flashAndAssert(system, originalMoles, originalMass, family + " changed");
      assertAqueousSelection(system, family);

      SystemInterface fresh = DiluteWaterRecoveryBenchmark.create(family);
      fresh.setTemperature(temperature + 0.25);
      fresh.setPressure(pressure * 0.995);
      flashAndAssert(fresh, originalMoles, originalMass, family + " fresh changed");
      assertEquivalent(fresh, system, family + " changed");
    }
  }

  /**
   * Verifies the original undersaturated issue feed reaches the exact negative fugacity screen.
   */
  @Test
  void frozenUndersaturatedFeedUsesExactNegativeScreen() {
    SystemInterface seedFloor = DiluteWaterRecoveryBenchmark.create("seed-floor");
    assertFalse(TPmultiflash.hasMaterialWaterInventoryForAqueousRecovery(seedFloor));

    CountingSystem actual = new CountingSystem();
    DiluteWaterRecoveryBenchmark.populate("undersaturated", actual);
    actual.setMultiPhaseCheck(false);
    new ThermodynamicOperations(actual).TPflash();
    actual.setMultiPhaseCheck(true);
    assertTrue(actual.hasPhaseType(PhaseType.GAS));
    assertTrue(actual.hasPhaseType(PhaseType.OIL));
    assertTrue(TPmultiflash.hasMaterialWaterInventoryForAqueousRecovery(actual));
    actual.systemClones = 0;
    actual.gibbsEvaluations = 0;

    new TPmultiflash(actual, false).rescueMetastableOilMissingAqueous();

    assertEquals(0, actual.systemClones);
    assertEquals(0, actual.gibbsEvaluations);
    assertEquals(2, actual.getNumberOfPhases());
    assertFalse(actual.hasPhaseType(PhaseType.AQUEOUS));
  }

  /**
   * Runs one public TP flash and applies the repository numerical snapshot gates.
   *
   * @param system system to flash
   * @param moles original total moles
   * @param mass original total mass in kg
   * @param label assertion label
   */
  private void flashAndAssert(SystemInterface system, double moles, double mass, String label) {
    new ThermodynamicOperations(system).TPflash();
    JsonObject state = StabilityOptimizationBenchmark.snapshot(system, moles, mass);
    assertTrue(state.get("validationPassed").getAsBoolean(), label + ": " + state);
  }

  /**
   * Checks the frozen negative and positive aqueous-recovery families retain their expected selection.
   *
   * @param system flashed system
   * @param family workload family
   */
  private void assertAqueousSelection(SystemInterface system, String family) {
    boolean expected = "dilute".equals(family) || "three-phase".equals(family);
    if (expected) {
      assertTrue(system.hasPhaseType(PhaseType.AQUEOUS), family + " aqueous phase");
    } else {
      assertFalse(system.hasPhaseType(PhaseType.AQUEOUS), family + " no aqueous phase");
    }
  }

  /**
   * Checks phase types, fractions, compositions and extensive properties across equivalent histories.
   *
   * @param expected reference state
   * @param actual state under comparison
   * @param label assertion label
   */
  private void assertEquivalent(SystemInterface expected, SystemInterface actual, String label) {
    assertEquals(expected.getNumberOfPhases(), actual.getNumberOfPhases(), label);
    for (int phase = 0; phase < expected.getNumberOfPhases(); phase++) {
      PhaseType type = expected.getPhase(phase).getType();
      assertTrue(actual.hasPhaseType(type), label + " missing phase " + type);
      int actualPhase = actual.getPhaseNumberOfPhase(type);
      assertEquals(expected.getBeta(phase), actual.getBeta(actualPhase), 1.0e-7, label);
      for (int component = 0; component < expected.getNumberOfComponents(); component++) {
        assertEquals(expected.getPhase(phase).getComponent(component).getx(),
            actual.getPhase(actualPhase).getComponent(component).getx(), 1.0e-7, label);
      }
    }
    assertEquals(expected.getEnthalpy(), actual.getEnthalpy(), 1.0e-7 * Math.max(1.0, Math.abs(expected.getEnthalpy())),
        label);
    assertEquals(expected.getGibbsEnergy(), actual.getGibbsEnergy(),
        1.0e-7 * Math.max(1.0, Math.abs(expected.getGibbsEnergy())), label);
  }

  /**
   * Counts expensive system-wide operations without adding production telemetry.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class CountingSystem extends SystemSrkEos {
    private static final long serialVersionUID = 1L;
    private int systemClones;
    private int gibbsEvaluations;

    /** Constructs the instrumented frozen issue workload. */
    private CountingSystem() {
      super(308.2, 4.7);
    }

    /** {@inheritDoc} */
    @Override
    public CountingSystem clone() {
      systemClones++;
      return (CountingSystem) super.clone();
    }

    /** {@inheritDoc} */
    @Override
    public double getGibbsEnergy() {
      gibbsEvaluations++;
      return super.getGibbsEnergy();
    }
  }

}
