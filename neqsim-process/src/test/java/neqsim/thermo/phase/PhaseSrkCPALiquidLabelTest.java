package neqsim.thermo.phase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPA;
import neqsim.thermo.system.SystemSrkCPAs;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkCPAstatoilAndersonMixing;
import neqsim.thermo.system.SystemSrkCPAstatoilBroydenImplicit;
import neqsim.thermo.system.SystemSrkCPAstatoilFullyImplicit;
import neqsim.thermo.system.SystemSrkCPAstatoilReduced;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests the gas and liquid labels of SRK-CPA phases whose volume exceeds the generic cutoff V/b = 1.75.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PhaseSrkCPALiquidLabelTest {

  /**
   * Adds components, selects the CPA mixing rule and flashes the fluid.
   *
   * @param fluid empty fluid at the flash temperature and pressure
   * @param composition pairs of component name and moles
   * @return flashed fluid
   */
  private static SystemInterface flash(SystemInterface fluid, Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], ((Number) composition[i + 1]).doubleValue());
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Creates and flashes a fluid with the standard CPA system.
   *
   * @param celsius temperature in degrees Celsius
   * @param pressure pressure in bara
   * @param composition pairs of component name and moles
   * @return flashed fluid
   */
  private static SystemInterface flashAt(double celsius, double pressure, Object... composition) {
    return flash(new SystemSrkCPAstatoil(celsius + 273.15, pressure), composition);
  }

  /** Pure CO2 at 5 °C changes from gas to liquid at the saturation pressure, with all SRK-CPA solvers. */
  @Test
  void carbonDioxideIsLiquidAboveTheSaturationPressure() {
    List<BiFunction<Double, Double, SystemInterface>> models = List.of(SystemSrkCPA::new, SystemSrkCPAs::new,
        SystemSrkCPAstatoil::new, SystemSrkCPAstatoilFullyImplicit::new, SystemSrkCPAstatoilReduced::new,
        SystemSrkCPAstatoilAndersonMixing::new, SystemSrkCPAstatoilBroydenImplicit::new);
    for (BiFunction<Double, Double, SystemInterface> model : models) {
      for (double pressure : new double[] {30.0, 39.0, 42.0, 60.0, 100.0}) {
        SystemInterface fluid = flash(model.apply(278.15, pressure), "CO2", 1.0);
        String state = fluid.getClass().getSimpleName() + " at " + pressure + " bara";
        double density = fluid.getPhase(0).getDensity("kg/m3");
        boolean liquid = pressure > 40.0;
        assertEquals(1, fluid.getNumberOfPhases(), state);
        assertEquals(liquid, density > 700.0, state + ", density " + density);
        assertEquals(liquid ? PhaseType.OIL : PhaseType.GAS, fluid.getPhase(0).getType(), state);
        assertEquals(!liquid, fluid.hasPhaseType("gas"), state);
        assertEquals(liquid, fluid.hasPhaseType("oil"), state);
      }
    }
  }

  /**
   * Single-phase states on both sides of the phase boundary and above the critical temperature.
   *
   * @param component component name
   * @param celsius temperature in degrees Celsius
   * @param pressure pressure in bara
   * @param expected expected label
   */
  @ParameterizedTest
  @CsvSource({"CO2, 30.0, 75.0, OIL", "CO2, 30.0, 60.0, GAS", "CO2, 40.0, 120.0, GAS", "propane, 60.0, 26.0, OIL",
      "propane, 60.0, 15.0, GAS", "propane, 90.0, 45.0, OIL", "H2S, 90.0, 90.0, OIL", "H2S, 90.0, 40.0, GAS",
      "methane, 20.0, 100.0, GAS", "water, 250.0, 100.0, AQUEOUS", "water, 330.0, 50.0, GAS",
      "methanol, 60.0, 5.0, AQUEOUS"})
  void flashedStateHasThePhysicalLabel(String component, double celsius, double pressure, PhaseType expected) {
    SystemInterface fluid = flashAt(celsius, pressure, component, 1.0);
    assertEquals(1, fluid.getNumberOfPhases());
    assertEquals(expected, fluid.getPhase(0).getType(),
        "V/b=" + fluid.getPhase(0).getVolume() / fluid.getPhase(0).getB());
  }

  /** The liquid and vapour roots at equal fugacity keep different labels up to 99 % of the critical temperature. */
  @Test
  void saturatedRootsKeepTheirLabelsUpToTheCriticalPoint() {
    for (String component : new String[] {"CO2", "propane"}) {
      for (double reduced : new double[] {0.7, 0.86, 0.94, 0.98}) {
        SystemInterface fluid = new SystemSrkCPAstatoil(300.0, 1.0);
        fluid.addComponent(component, 1.0);
        fluid.setMixingRule(10);
        fluid.setTemperature(reduced * fluid.getPhase(0).getComponent(0).getTC());
        fluid.init(0);
        double low = 0.01;
        double high = 100.0;
        PhaseType[] label = new PhaseType[2];
        double[] volume = new double[2];
        for (int iteration = 0; iteration < 50; iteration++) {
          fluid.setPressure(0.5 * (low + high));
          double[] logFugacity = new double[2];
          for (int root = 0; root < 2; root++) {
            fluid.setPhaseType(0, root == 0 ? PhaseType.LIQUID : PhaseType.GAS);
            fluid.init(1, 0);
            PhaseInterface phase = fluid.getPhase(0);
            volume[root] = phase.getVolume() / phase.getB();
            logFugacity[root] = phase.getComponent(0).getLogFugacityCoefficient();
            label[root] = phase.getType();
          }
          boolean oneRoot = Math.abs(volume[0] - volume[1]) < 1.0e-3;
          if (oneRoot ? volume[0] > 3.85 : logFugacity[0] > logFugacity[1]) {
            low = fluid.getPressure();
          } else {
            high = fluid.getPressure();
          }
        }
        String state = component + " at " + reduced + " Tc";
        assertTrue(volume[1] > volume[0] + 0.1, state + " must have two roots");
        assertEquals(PhaseType.OIL, label[0], state + " liquid, V/b=" + volume[0]);
        assertEquals(PhaseType.GAS, label[1], state + " vapour, V/b=" + volume[1]);
      }
    }
  }

  /**
   * CO2 with light gases, H2S, methanol or water in small amounts is liquid at 5 °C and 100 bara and gas at 30 bara.
   *
   * @param impurity component name
   */
  @ParameterizedTest
  @ValueSource(strings = {"nitrogen", "H2S", "methanol", "water"})
  void carbonDioxideWithAnImpurityIsLiquid(String impurity) {
    double amount = "nitrogen".equals(impurity) ? 0.04 : 1.0e-4;
    SystemInterface liquid = flashAt(5.0, 100.0, "CO2", 1.0 - amount, impurity, amount);
    assertEquals(1, liquid.getNumberOfPhases());
    assertEquals(PhaseType.OIL, liquid.getPhase(0).getType());
    SystemInterface gas = flashAt(5.0, 30.0, "CO2", 1.0 - amount, impurity, amount);
    assertEquals(1, gas.getNumberOfPhases());
    assertEquals(PhaseType.GAS, gas.getPhase(0).getType());
  }

  /** Liquid CO2 beside free water is oil and the water is aqueous. Above the critical temperature the CO2 is gas. */
  @Test
  void liquidCarbonDioxideBesideWaterHasItsOwnName() {
    SystemInterface subcritical = flashAt(25.0, 75.0, "CO2", 0.9, "water", 0.1);
    assertEquals(2, subcritical.getNumberOfPhases());
    assertTrue(subcritical.hasPhaseType("oil"));
    assertTrue(subcritical.hasPhaseType("aqueous"));
    assertFalse(subcritical.hasPhaseType("gas"));
    SystemInterface supercritical = flashAt(45.0, 100.0, "CO2", 0.9, "water", 0.1);
    assertTrue(supercritical.hasPhaseType("gas"));
    assertTrue(supercritical.hasPhaseType("aqueous"));
    assertFalse(supercritical.hasPhaseType("oil"));
  }

  /** Natural gas with water stays gas at pipeline and at very high pressure. */
  @Test
  void naturalGasStaysGas() {
    for (double pressure : new double[] {50.0, 150.0, 400.0}) {
      SystemInterface fluid = flashAt(10.0, pressure, "methane", 0.9, "ethane", 0.07, "propane", 0.02, "water", 0.01);
      assertTrue(fluid.hasPhaseType("gas"), pressure + " bara");
      assertFalse(fluid.hasPhaseType("oil"), pressure + " bara");
    }
  }
}
