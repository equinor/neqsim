package neqsim.thermo.mixingrule;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.atomelement.UNIFACgroup;
import neqsim.thermo.component.ComponentGEUnifac;
import neqsim.thermo.component.ComponentGEUnifacUMRPRU;
import neqsim.thermo.phase.PhaseGEUnifac;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPsrkEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemUMRCPAEoS;
import neqsim.thermo.system.SystemUMRPRUEos;
import neqsim.thermo.system.SystemUMRPRUMCEos;
import neqsim.thermo.system.SystemUNIFAC;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks that copies of a fluid with a UNIFAC based mixing rule do not change each other's results.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class UnifacCloneIsolationTest extends neqsim.NeqSimTest {
  /** Temperatures in kelvin of the fluids that are calculated at the same time. */
  private static final double[] TEMPERATURES = {240.0, 280.0, 320.0, 360.0};

  /**
   * A calculation in a copy leaves the attraction derivatives and the activity coefficients of the original unchanged.
   * The copy also starts with the results of the original.
   *
   * @param model fluid model
   */
  @ParameterizedTest
  @ValueSource(strings = {"UMR-PRU-MC", "UMR-PRU", "UMR-CPA", "PSRK", "SRK-UNIFAC"})
  void calculationInCopyLeavesOriginalUnchanged(String model) {
    SystemInterface original = createFluid(model);
    original.init(0);
    original.init(3);
    double[] expected = readMixingRuleState(original);
    SystemInterface copy = original.clone();
    assertArrayEquals(expected, readMixingRuleState(copy), 0.0, "A copy keeps the results without a new calculation");

    copy.setTemperature(380.0);
    copy.setMolarComposition(new double[] {0.2, 0.3, 0.5});
    copy.init(0);
    copy.init(3);

    assertArrayEquals(expected, readMixingRuleState(original), 0.0, "The copy must not write in the original");
    assertTrue(Math.abs(readMixingRuleState(copy)[0] / expected[0] - 1.0) > 1.0e-3, "The copy must be recalculated");
  }

  /**
   * Every object that is written in a calculation belongs to one fluid only.
   *
   * @param model fluid model
   */
  @ParameterizedTest
  @ValueSource(strings = {"UMR-PRU-MC", "UMR-PRU", "UMR-CPA", "PSRK", "SRK-UNIFAC"})
  void copyOwnsRulePhaseComponentsAndGroups(String model) {
    SystemInterface original = createFluid(model);
    original.init(0);
    original.init(3);
    SystemInterface copy = original.clone();
    assertNotSame(original.getPhase(0).getMixingRule(), copy.getPhase(0).getMixingRule());
    assertOwnGroups(getUnifacPhase(original), getUnifacPhase(copy));
  }

  /**
   * Flashes of copies in parallel threads give the same results as one flash at a time.
   *
   * @param model fluid model
   * @throws Exception if a flash fails or does not finish
   */
  @ParameterizedTest
  @ValueSource(strings = {"UMR-PRU-MC", "UMR-PRU", "UMR-CPA", "PSRK"})
  void parallelFlashesOfCopiesMatchSerialFlashes(String model) throws Exception {
    SystemInterface source = createFluid(model);
    double[][] expected = new double[TEMPERATURES.length][];
    for (int i = 0; i < TEMPERATURES.length; i++) {
      expected[i] = flash(source.clone(), TEMPERATURES[i]);
    }
    ExecutorService workers = Executors.newFixedThreadPool(TEMPERATURES.length);
    try {
      for (int repetition = 0; repetition < 100; repetition++) {
        List<Future<double[]>> results = new ArrayList<>();
        for (double temperature : TEMPERATURES) {
          SystemInterface copy = source.clone();
          results.add(workers.submit(() -> flash(copy, temperature)));
        }
        for (int i = 0; i < TEMPERATURES.length; i++) {
          assertArrayEquals(expected[i], results.get(i).get(60, TimeUnit.SECONDS), 0.0,
              model + " at " + TEMPERATURES[i] + " K, repetition " + repetition);
        }
      }
    } finally {
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(60, TimeUnit.SECONDS));
    }
  }

  /** A changed interaction parameter in a copy does not change the original. */
  @Test
  void interactionTablesAreNotShared() {
    SystemInterface original = createFluid("UMR-PRU-MC");
    PhaseGEUnifac source = getUnifacPhase(original);
    double expected = source.getAij(0, 1);
    PhaseGEUnifac copy = source.clone();
    copy.setAij(0, 1, expected + 100.0);
    copy.setBij(0, 1, 7.0);
    copy.setCij(0, 1, 7.0);
    assertEquals(expected, source.getAij(0, 1), 0.0);
    assertTrue(source.getBij(0, 1) != 7.0);
    assertTrue(source.getCij(0, 1) != 7.0);
  }

  /** A component can be copied before its first calculation, and the copy then gives the normal result. */
  @Test
  void componentCanBeCopiedBeforeFirstCalculation() {
    ComponentGEUnifacUMRPRU component = new ComponentGEUnifacUMRPRU("ethane", 1.0, 1.0, 0);
    ComponentGEUnifacUMRPRU copy = component.clone();
    assertEquals(component.getR(), copy.getR(), 0.0);
    assertEquals(component.getQ(), copy.getQ(), 0.0);
    int expected = component.getUnifacGroup(0).getN();
    copy.getUnifacGroup(0).setN(expected + 7);
    assertEquals(expected, component.getUnifacGroup(0).getN());
    assertSame(copy.getUnifacGroups2().get(0), copy.getUnifacGroup(0), "List and array must hold the same groups");
  }

  /** The derivatives of a group are zero until they are set, for any component number, and belong to one group. */
  @Test
  void groupDerivativesGrowAndAreCopied() {
    UNIFACgroup group = new UNIFACgroup();
    assertEquals(0.0, group.getLnGammaMixdn(199), 0.0);
    group.setLnGammaMixdn(1.5, 0);
    group.setLnGammaMixdn(2.5, 7);
    UNIFACgroup copy = group.clone();
    copy.setLnGammaMixdn(-1.0, 0);
    copy.setLnGammaMixdn(-2.0, 199);
    assertEquals(1.5, group.getLnGammaMixdn(0), 0.0);
    assertEquals(0.0, group.getLnGammaMixdn(3), 0.0);
    assertEquals(2.5, group.getLnGammaMixdn(7), 0.0);
    assertEquals(0.0, group.getLnGammaMixdn(199), 0.0);
    assertEquals(2.5, copy.getLnGammaMixdn(7), 0.0);
    assertEquals(-2.0, copy.getLnGammaMixdn(199), 0.0);
  }

  /** Copies of a fluid that uses UNIFAC directly for the liquid also own their groups. */
  @Test
  void directUnifacLiquidIsNotShared() {
    SystemInterface original = new SystemUNIFAC(330.0, 1.0);
    original.addComponent("methanol", 0.4);
    original.addComponent("water", 0.6);
    original.setMixingRule("classic");
    original.init(0);
    original.init(1);
    SystemInterface copy = original.clone();
    assertOwnGroups((PhaseGEUnifac) original.getPhase(1), (PhaseGEUnifac) copy.getPhase(1));
  }

  /**
   * Checks that two UNIFAC phases share no component or group.
   *
   * @param original phase of the original fluid
   * @param copy phase of the copied fluid
   */
  private static void assertOwnGroups(PhaseGEUnifac original, PhaseGEUnifac copy) {
    assertNotSame(original, copy);
    for (int i = 0; i < original.getNumberOfComponents(); i++) {
      ComponentGEUnifac first = (ComponentGEUnifac) original.getComponent(i);
      ComponentGEUnifac second = (ComponentGEUnifac) copy.getComponent(i);
      assertNotSame(first, second);
      assertEquals(first.getNumberOfUNIFACgroups(), second.getNumberOfUNIFACgroups());
      for (int j = 0; j < first.getNumberOfUNIFACgroups(); j++) {
        assertNotSame(first.getUnifacGroup(j), second.getUnifacGroup(j));
        assertSame(second.getUnifacGroups2().get(j), second.getUnifacGroup(j));
      }
    }
  }

  /**
   * Creates a gas mixture of three components.
   *
   * @param model fluid model
   * @return fluid with a UNIFAC based Huron-Vidal rule
   */
  private static SystemInterface createFluid(String model) {
    SystemInterface fluid;
    String activityModel = "UNIFAC_UMRPRU";
    switch (model) {
    case "UMR-PRU-MC":
      fluid = new SystemUMRPRUMCEos(300.0, 40.0);
      break;
    case "UMR-PRU":
      fluid = new SystemUMRPRUEos(300.0, 40.0);
      break;
    case "UMR-CPA":
      fluid = new SystemUMRCPAEoS(300.0, 40.0);
      break;
    case "PSRK":
      fluid = new SystemPsrkEos(300.0, 40.0);
      activityModel = "UNIFAC_PSRK";
      break;
    case "SRK-UNIFAC":
      fluid = new SystemSrkEos(300.0, 40.0);
      activityModel = "UNIFAC";
      break;
    default:
      throw new IllegalArgumentException("Unknown model " + model);
    }
    fluid.addComponent("ethane", 0.6);
    fluid.addComponent("propane", 0.3);
    fluid.addComponent("n-hexane", 0.1);
    fluid.setMixingRule("HV", activityModel);
    return fluid;
  }

  /**
   * Flashes a fluid and reads its main properties.
   *
   * @param fluid fluid that belongs to the caller
   * @param temperature temperature in kelvin
   * @return number of phases, vapour fraction, enthalpy, entropy and heat capacity
   */
  private static double[] flash(SystemInterface fluid, double temperature) {
    fluid.setTemperature(temperature);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    return new double[] {fluid.getNumberOfPhases(), fluid.getBeta(), fluid.getEnthalpy(), fluid.getEntropy(),
        fluid.getCp()};
  }

  /**
   * Reads what the mixing rule of the first phase holds, without a new calculation of the activity coefficients.
   *
   * @param fluid initialized fluid
   * @return temperature derivatives of the attraction and the activity coefficients
   */
  private static double[] readMixingRuleState(SystemInterface fluid) {
    PhaseInterface phase = fluid.getPhase(0);
    EosMixingRulesInterface rule = (EosMixingRulesInterface) phase.getMixingRule();
    PhaseGEUnifac activityPhase = getUnifacPhase(fluid);
    int count = phase.getNumberOfComponents();
    double[] state = new double[2 + count];
    state[0] = rule.calcAT(phase, phase.getTemperature(), phase.getPressure(), count);
    state[1] = rule.calcATT(phase, phase.getTemperature(), phase.getPressure(), count);
    for (int i = 0; i < count; i++) {
      state[2 + i] = ((ComponentGEUnifac) activityPhase.getComponent(i)).getGamma();
    }
    return state;
  }

  /**
   * Gets the UNIFAC phase of the mixing rule of the first phase.
   *
   * @param fluid fluid with a UNIFAC based Huron-Vidal rule
   * @return UNIFAC phase
   */
  private static PhaseGEUnifac getUnifacPhase(SystemInterface fluid) {
    return (PhaseGEUnifac) ((EosMixingRulesInterface) fluid.getPhase(0).getMixingRule()).getGEPhase();
  }
}
