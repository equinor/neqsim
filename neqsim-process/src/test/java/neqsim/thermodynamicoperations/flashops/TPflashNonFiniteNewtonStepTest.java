package neqsim.thermodynamicoperations.flashops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Flashes of brines with divalent ions, whose liquid fugacity coefficients underflow to zero.
 *
 * <p>
 * The logarithm of zero makes the two-phase Newton step NaN. Such a step must never enter the phase amounts that the
 * solver keeps, because a PH flash runs the same TP operation at many temperatures. All compositions are synthetic.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class TPflashNonFiniteNewtonStepTest {
  /** Feed temperature in K. */
  private static final double FEED_TEMPERATURE = 338.15;

  /**
   * Creates separator oil with entrained brine, taken from issue EvenSol/NeqSim-Colab#886.
   *
   * @param pressure pressure in bara
   * @return fluid with gas, oil, water and nine ions
   */
  private static SystemInterface oilWithBrine(double pressure) {
    SystemInterface fluid = new SystemElectrolyteCPAMM(FEED_TEMPERATURE, pressure);
    String[] names = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane", "n-heptane", "nC10", "nC16",
        "CO2", "water"};
    double[] moles = {55.0, 6.0, 5.0, 3.0, 2.5, 3.0, 10.0, 20.0, 12.0, 2.5, 300.0};
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    String[] ions = {"Na+", "K+", "Ca++", "Mg++", "Ba++", "Sr++", "SO4--", "HCO3-"};
    double[] molality = {0.87, 0.00997, 0.0399, 0.01193, 0.001456, 0.003424, 0.000208, 0.0100};
    int[] charge = {1, 1, 2, 2, 2, 2, -2, -1};
    double waterMass = 300.0 * 0.01801528;
    double chloride = 0.0;
    for (int i = 0; i < ions.length; i++) {
      fluid.addComponent(ions[i], molality[i] * waterMass);
      chloride += charge[i] * molality[i];
    }
    fluid.addComponent("Cl-", chloride * waterMass);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Requires gas, oil and brine, with all sodium in the phases.
   *
   * @param fluid flashed fluid
   */
  private static void assertGasOilAndBrine(SystemInterface fluid) {
    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType(PhaseType.GAS));
    assertTrue(fluid.hasPhaseType(PhaseType.OIL));
    assertTrue(fluid.hasPhaseType(PhaseType.AQUEOUS));
    double sodium = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      sodium += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent("Na+").getx();
    }
    double feed = fluid.getPhase(0).getComponent("Na+").getz();
    assertEquals(1.0, sodium / feed, 1.0e-8);
  }

  /** The valve of the issue must reach 12 bara with the enthalpy of its inlet. */
  @Test
  void valveLetsDownOilWithEntrainedBrine() {
    Stream feed = new Stream("feed", oilWithBrine(40.0));
    feed.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("HP", feed);
    separator.setEntrainment(0.10, "volume", "product", "aqueous", "oil");
    separator.run();
    SystemInterface inlet = separator.getOilOutStream().getThermoSystem().clone();
    inlet.init(3);
    ThrottlingValve valve = new ThrottlingValve("LCV", separator.getOilOutStream());
    valve.setOutletPressure(12.0);
    valve.run();

    SystemInterface outlet = valve.getOutletStream().getThermoSystem();
    outlet.init(3);
    assertGasOilAndBrine(outlet);
    assertEquals(12.0, outlet.getPressure(), 1.0e-10);
    assertEquals(1.0, outlet.getEnthalpy() / inlet.getEnthalpy(), 1.0e-8);
    assertEquals(336.316, outlet.getTemperature(), 0.05);
  }

  /** A reused flash operation must give the result of a new one at every temperature. */
  @Test
  void reusedOperationGivesTheResultOfANewOne() {
    SystemInterface reused = oilWithBrine(12.0);
    TPflash operation = new TPflash(reused);
    for (double temperature : new double[] {338.15, 338.15, 337.15, 343.15, 328.15}) {
      reused.setTemperature(temperature);
      operation.run();
      reused.init(3);
      SystemInterface fresh = oilWithBrine(12.0);
      fresh.setTemperature(temperature);
      new TPflash(fresh).run();
      fresh.init(3);
      assertGasOilAndBrine(reused);
      assertEquals(1.0, reused.getEnthalpy() / fresh.getEnthalpy(), 1.0e-8);
      assertEquals(fresh.getBeta(0), reused.getBeta(0), 1.0e-7);
    }
  }

  /** The entropy flash must reach its specification for the same fluid. */
  @Test
  void entropyFlashReachesItsSpecification() {
    SystemInterface fluid = oilWithBrine(40.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.init(3);
    double entropy = fluid.getEntropy();
    fluid.setPressure(12.0);
    new ThermodynamicOperations(fluid).PSflash(entropy);
    fluid.init(3);
    assertGasOilAndBrine(fluid);
    assertEquals(1.0, fluid.getEntropy() / entropy, 1.0e-8);
    assertTrue(fluid.getTemperature() < FEED_TEMPERATURE);
  }

  /** The solver must report the NaN step and leave a finite split behind, also when it is called again. */
  @Test
  void solverDiscardsNonFiniteStep() {
    SystemInterface fluid = oilWithBrine(12.0);
    fluid.init(0);
    fluid.init(1);
    fluid.setBeta(0.07);
    fluid.calc_x_y();
    fluid.init(1);
    assertEquals(0.0, fluid.getPhase(1).getComponent("Ca++").getFugacityCoefficient(), 0.0);

    SysNewtonRhapsonTPflash solver = new SysNewtonRhapsonTPflash(fluid, 2, fluid.getNumberOfComponents());
    for (int call = 0; call < 2; call++) {
      assertEquals(1.0, solver.solve(), 0.0);
      assertTrue(solver.wasLastStepNonFinite());
      assertTrue(solver.wasLastStepDiscarded());
      assertEquals(0.07, fluid.getBeta(), 1.0e-12);
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        assertTrue(Double.isFinite(fluid.getPhase(0).getComponent(i).getx()));
        assertTrue(Double.isFinite(fluid.getPhase(1).getComponent(i).getx()));
      }
    }
  }

  /** An ordinary step must not be reported as non-finite. */
  @Test
  void ordinaryStepIsNotReportedAsNonFinite() {
    SystemInterface fluid = new SystemSrkEos(200.56, 30.0);
    fluid.addComponent("methane", 0.695);
    fluid.addComponent("CO2", 0.305);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    double reference = fluid.getBeta();
    fluid.setBeta(reference * 0.9999);
    SysNewtonRhapsonTPflash solver = new SysNewtonRhapsonTPflash(fluid, 2, fluid.getNumberOfComponents());
    for (int step = 0; step < 3; step++) {
      assertTrue(Double.isFinite(solver.solve()));
      assertFalse(solver.wasLastStepNonFinite());
      assertFalse(solver.wasLastStepDiscarded());
    }
    solver.init();
    assertEquals(reference, fluid.getBeta(), 1.0e-8);
  }
}
