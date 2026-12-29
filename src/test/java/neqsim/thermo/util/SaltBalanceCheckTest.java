package neqsim.thermo.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.NeqSimTest;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the check that the phases of a fluid with salt hold the whole feed.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class SaltBalanceCheckTest extends NeqSimTest {
  /** Molar mass of NaCl in kg/mol. */
  private static final double NACL_MOLAR_MASS = 0.05844;

  /**
   * Creates gas and condensate with water and NaCl at 107 °C and 1.8 bara, without a flash.
   *
   * @param fluid empty fluid
   * @param waterMoles water in the feed; 4.5 mol evaporates and 100 mol does not
   * @param saltMoles NaCl in the feed, mol
   * @return fluid with mixing rule and multiphase check
   */
  private static SystemInterface gasWithWater(SystemInterface fluid, double waterMoles, double saltMoles) {
    fluid.addComponent("methane", 37.7);
    fluid.addComponent("CO2", 1.1);
    fluid.addComponent("nC10", 2.6);
    fluid.addComponent("water", waterMoles);
    if (saltMoles > 0.0) {
      fluid.addComponent("Na+", saltMoles);
      fluid.addComponent("Cl-", saltMoles);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Flashes the gas with water and salt.
   *
   * @param waterMoles water in the feed, mol
   * @param saltMoles NaCl in the feed, mol
   * @return flashed fluid
   */
  private static SystemInterface flashedGas(double waterMoles, double saltMoles) {
    SystemInterface fluid = gasWithWater(new SystemElectrolyteCPAMM(380.45, 1.79), waterMoles, saltMoles);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid;
  }

  /**
   * All water evaporates, so the salt is in no phase, and the message gives its amount.
   *
   * @param model "MM" or "Statoil"
   */
  @ParameterizedTest
  @ValueSource(strings = {"MM", "Statoil"})
  void saltWithoutBrineIsReported(String model) {
    SystemInterface fluid = gasWithWater(
        "MM".equals(model) ? new SystemElectrolyteCPAMM(380.45, 1.79) : new SystemElectrolyteCPAstatoil(380.45, 1.79),
        4.5, 0.06);
    new ThermodynamicOperations(fluid).TPflash();

    SaltBalanceCheck.Imbalance found = SaltBalanceCheck.find(fluid).orElseThrow();

    assertEquals(Arrays.asList("Na+", "Cl-"), found.getMissingIons());
    assertEquals(0.06 * NACL_MOLAR_MASS, found.getMissingSaltMass(), 1.0e-5);
    assertFalse(found.isPhaseSplitUnbalanced());
    assertTrue(found.describe().startsWith("The salt (Na+, Cl-, 0.317 mass% of the fluid) is in no phase"),
        found::describe);
    assertFalse(found.describe().contains("did not converge"), found::describe);
  }

  /** Nothing is reported for a brine, a fluid without salt or no fluid. */
  @Test
  void balancedFluidsGiveNoMessage() {
    assertFalse(SaltBalanceCheck.find(flashedGas(100.0, 0.5)).isPresent());
    assertFalse(SaltBalanceCheck.find(flashedGas(4.5, 0.0)).isPresent());
    assertFalse(SaltBalanceCheck.find(null).isPresent());
  }

  /** A phase split with a wrong amount of a component, or with NaN, is reported although all salt is in the brine. */
  @Test
  void unbalancedPhaseSplitIsReported() {
    SystemInterface fluid = flashedGas(100.0, 0.5);
    double methane = fluid.getPhase(0).getComponent("methane").getx();
    fluid.getPhase(0).getComponent("methane").setx(1.1 * methane);

    SaltBalanceCheck.Imbalance found = SaltBalanceCheck.find(fluid).orElseThrow();
    assertEquals(Collections.emptyList(), found.getMissingIons());
    assertEquals(0.0, found.getMissingSaltMass(), 0.0);
    assertEquals(0.1 * methane * fluid.getBeta(0), found.getLargestMolecularError(), 1.0e-6);
    assertTrue(found.describe().contains("more methane than the feed"), found::describe);

    fluid.getPhase(0).getComponent("methane").setx(Double.NaN);
    assertTrue(SaltBalanceCheck.find(fluid).orElseThrow().isPhaseSplitUnbalanced());
  }

  /**
   * Runs a stream and a three-phase separator.
   *
   * @param waterMoles water in the feed, mol
   * @return solved process
   */
  private static ProcessSystem separatorProcess(double waterMoles) {
    Stream feed = new Stream("wet gas", gasWithWater(new SystemElectrolyteCPAMM(380.45, 1.79), waterMoles, 0.06));
    feed.setFlowRate(1000.0, "kg/hr");
    ThreePhaseSeparator separator = new ThreePhaseSeparator("V-100", feed);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(separator);
    process.run();
    return process;
  }

  /** The process check names the stream that lost its salt. Outlets without salt from a separated brine are fine. */
  @Test
  void processValidatorNamesTheStream() {
    List<ProcessValidator.ValidationIssue> dry = ProcessValidator.saltBalanceIssues(separatorProcess(4.5));
    assertFalse(dry.isEmpty());
    assertEquals(ProcessValidator.SALT_NOT_IN_PHASES, dry.get(0).code);
    assertTrue(dry.get(0).message.startsWith("wet gas: The salt (Na+, Cl-"), dry.get(0).message);

    assertEquals(0, ProcessValidator.saltBalanceIssues(separatorProcess(100.0)).size());
  }
}
