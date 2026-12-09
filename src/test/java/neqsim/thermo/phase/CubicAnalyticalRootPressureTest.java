package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.component.ComponentEos;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.exception.IsNaNException;

/**
 * Physical pressure/root closure for the cubic fallback, including cancellation-prone dilute pressures.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class CubicAnalyticalRootPressureTest {
  /**
   * Checks requested cubic roots at three inventory scales without relying on a flash phase-count label.
   *
   * @param pr whether to use PR
   * @param component pure component
   * @param temperature temperature in kelvin
   * @throws Exception if the cubic fallback fails
   */
  @ParameterizedTest
  @CsvSource({"false,water,373.15", "false,CO2,280", "false,methane,150", "false,nC16,350", "true,water,373.15",
      "true,CO2,280", "true,methane,150", "true,nC16,350"})
  void selectedRootsSatisfyPressureAndExcludedVolume(boolean pr, String component, double temperature)
      throws Exception {
    for (double amount : new double[] {1.0e-6, 1.0, 1000.0}) {
      for (double pressure : new double[] {1.0e-10, 1.0e-8, 1.0e-6, 1.0e-4, 0.01, 1.0, 50.0, 200.0}) {
        SystemInterface fluid = pr ? new SystemPrEos(temperature, pressure) : new SystemSrkEos(temperature, pressure);
        fluid.addComponent(component, amount);
        fluid.setMixingRule(2);
        fluid.init(3);
        PhaseEos phase = (PhaseEos) fluid.getPhase(0);
        double gasVolume = phase.molarVolumeAnalytical(pressure, temperature, PhaseType.GAS);
        assertPhysicalRoot(phase, pressure);
        double liquidVolume = phase.molarVolumeAnalytical(pressure, temperature, PhaseType.LIQUID);
        assertPhysicalRoot(phase, pressure);
        assertTrue(liquidVolume <= gasVolume, "requested roots must retain their volume order");
        for (PhaseType requested : new PhaseType[] {PhaseType.GAS, PhaseType.LIQUID}) {
          fluid.setForceSinglePhase(requested);
          fluid.init(3);
          assertPhysicalRoot((PhaseEos) fluid.getPhase(0), pressure);
        }
        if (!"CO2".equals(component) && pressure <= 0.01) {
          assertTrue(gasVolume > 1000.0 * liquidVolume,
              "the low-pressure metastable liquid root must not disappear through cancellation");
        }
      }
    }
  }

  /**
   * Checks pressure closure at a state that exposes cancellation in Cardano's one-real-root branch.
   *
   * @throws IsNaNException if the analytical volume solver cannot find a root
   */
  @Test
  void analyticalVolumeReproducesPressureForWater() throws IsNaNException {
    double temperature = 300.0;
    // For pure water at 300 K, the Soave-Redlich-Kwong equation of state gives
    // A (dimensionless attraction) = 0.0156846284490008 * P and
    // B (dimensionless excluded volume) = 0.000846308095014368 * P, with P in bara.
    // Setting the linear coefficient of Cardano's shifted cubic,
    // p = A - B - B^2 - 1/3, to 5e-7 gives 22.4888032988 bara (the lower solution).
    // We chose p = 5e-7 so that a nonzero cube-root argument rounds to zero
    // in double precision and the lost term causes a clear pressure error.
    double pressure = 22.488803;
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(2);
    fluid.init(1);

    PhaseEos phase = (PhaseEos) fluid.getPhase(0);
    phase.molarVolumeAnalytical(pressure, temperature, PhaseType.LIQUID);

    assertPhysicalRoot(phase, pressure);
  }

  /**
   * Maintainer's SRK gas-spinodal regression: the cubic is within round-off of {@code (Z - 3/8)^2 * (Z - 1/4)}.
   * Pressure closure alone also accepts the liquid root.
   *
   * @throws IsNaNException if the analytical volume solver cannot find a root
   */
  @Test
  void analyticalVolumeRetainsGasSpinodalRoot() throws IsNaNException {
    PhaseEos phase = phaseWithReducedParameters(new PhaseSrkEos(), 0.4190568982984842, 0.08389373887590565);

    // The rounded coefficients can split the gas/middle pair by O(sqrt(machine precision)).
    assertAnalyticalRoot(phase, PhaseType.GAS, 0.375, 2.0e-8);
    assertAnalyticalRoot(phase, PhaseType.LIQUID, 0.250, 1.0e-13);
  }

  /**
   * Maintainer's liquid-spinodal regression: the SRK cubic is exactly {@code (Z - 69/256)^2 * (Z - 118/256)} in
   * binary64. The SRK parameters follow from {@code B^3 + B^2 + c1*B + c0 = 0} and {@code A = -c0/B}.
   *
   * @throws IsNaNException if the analytical volume solver cannot find a root
   */
  @Test
  void analyticalVolumeRetainsLiquidSpinodalRoot() throws IsNaNException {
    PhaseEos phase = phaseWithReducedParameters(new PhaseSrkEos(), 0.40956513222455726, 0.08175932859236966);

    assertAnalyticalRoot(phase, PhaseType.GAS, 0.4609375, 1.0e-13);
    assertAnalyticalRoot(phase, PhaseType.LIQUID, 0.26953125, 1.0e-13);
  }

  /**
   * Verifies that a single liquid root is selected for both requests with an actual heavy-component EOS input.
   *
   * @throws IsNaNException if the analytical fallback cannot find the liquid root
   */
  @Test
  void analyticalVolumeSelectsTheSameRootForSubcooledTriacontane() throws IsNaNException {
    // COMP.csv gives nC30 Tc = 844 K, Pc = 7.9996 bara, and omega = 1.2986. For SRK at 353 K and 1 bara,
    // these give A = 0.9753199067043998 and B = 0.025895223716718527. A Decimal solve of the SRK
    // polynomial starting at B gives Z = 0.027389347946312627; its discriminant gives one real root.
    SystemInterface fluid = new SystemSrkEos(353.0, 1.0);
    fluid.addComponent("nC30", 1.0);
    fluid.setMixingRule(EosMixingRuleType.CLASSIC);
    fluid.init(1);

    PhaseEos phase = (PhaseEos) fluid.getPhase(0);
    assertAnalyticalRoot(phase, PhaseType.GAS, 0.027389347946312627, 1.0e-13);
    assertAnalyticalRoot(phase, PhaseType.LIQUID, 0.027389347946312627, 1.0e-13);
  }

  /**
   * Checks that a PR root below the covolume is excluded even when it is positive. The independent roots for A = 1, B =
   * 2 are recorded in {@code CubicEosSolverTest}.
   *
   * @throws IsNaNException if the analytical fallback cannot find the physical root
   */
  @Test
  void analyticalVolumeFiltersHighPressurePengRobinsonRoots() throws IsNaNException {
    PhaseEos phase = phaseWithReducedParameters(new PhasePrEos(), 1.0, 2.0);

    assertAnalyticalRoot(phase, PhaseType.GAS, 2.9426261840538497, 1.0e-13);
    assertAnalyticalRoot(phase, PhaseType.LIQUID, 2.9426261840538497, 1.0e-13);
  }

  /**
   * Sets a one-mole cubic phase with fixed, dimensionless EOS coefficients. Using {@code RT = P = 1} in the fixture
   * separates the root calculation from component data and temperature-dependent attraction correlations.
   *
   * @param phase cubic phase to configure
   * @param attraction dimensionless attraction parameter A
   * @param covolume dimensionless excluded-volume parameter B
   * @return configured phase
   */
  private static PhaseEos phaseWithReducedParameters(PhaseEos phase, double attraction, double covolume) {
    phase.setTemperature(1.0 / PhaseEos.R);
    phase.setPressure(1.0);
    phase.addComponent("methane", 1.0, 1.0, 0);
    phase.setMixingRule(EosMixingRuleType.NO);
    ComponentEos component = (ComponentEos) phase.getComponent(0);
    component.aT = attraction;
    component.sqrtAT = Math.sqrt(attraction);
    component.setb(covolume);
    phase.calcA(phase, phase.getTemperature(), phase.getPressure(), 1);
    phase.calcB(phase, phase.getTemperature(), phase.getPressure(), 1);
    return phase;
  }

  /**
   * Checks the selected root and EOS pressure closure, including spinodal roots where the slope can be zero.
   *
   * @param phase configured cubic phase
   * @param type requested gas or liquid root
   * @param expectedZ reference compressibility factor
   * @param tolerance absolute tolerance on the compressibility factor
   * @throws IsNaNException if the analytical volume solver cannot find a root
   */
  private static void assertAnalyticalRoot(PhaseEos phase, PhaseType type, double expectedZ, double tolerance)
      throws IsNaNException {
    double pressure = phase.getPressure();
    double volume = phase.molarVolumeAnalytical(pressure, phase.getTemperature(), type);
    assertTrue(Double.isFinite(volume) && volume > phase.getb());
    assertEquals(expectedZ, phase.getZ(), tolerance, type + " compressibility factor");
    assertEquals(pressure, phase.calcPressure(), 1.0e-8 * Math.max(1.0, pressure));
  }

  /**
   * Checks pressure and mechanical stability independently of the cubic polynomial.
   *
   * @param phase phase whose volume was just set by the fallback
   * @param pressure requested pressure in bara
   */
  private static void assertPhysicalRoot(PhaseEos phase, double pressure) {
    assertTrue(Double.isFinite(phase.getMolarVolume()) && phase.getMolarVolume() > phase.getb());
    assertEquals(pressure, phase.calcPressure(), 1.0e-8 * Math.max(1.0, pressure));
    assertTrue(phase.calcPressuredV() < 0.0, "the selected endpoint root must be mechanically stable");
  }
}
