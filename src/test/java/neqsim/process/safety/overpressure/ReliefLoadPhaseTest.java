package neqsim.process.safety.overpressure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks that relief loads use the phase of the fluid: liquid, gas and liquid, dense gas or gas. The expected values
 * for pure fluids are independent calculations with properties from CoolProp, given in EvenSol/NeqSim-Colab#819.
 *
 * @author ESOL
 * @version 1.0
 */
public class ReliefLoadPhaseTest {
  /** Heat from the fire in W for 50 m2 wetted area with drainage and firefighting (API 521 by hand). */
  private static final double FIRE_HEAT_W = 1.068e6;

  /**
   * Creates an SRK fluid.
   *
   * @param temperatureC temperature in degrees Celsius
   * @param pressureBara pressure in bara
   * @param namesAndMoles component names, each followed by its number of moles
   * @return fluid with classic mixing rule
   */
  private static SystemInterface fluid(double temperatureC, double pressureBara, Object... namesAndMoles) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressureBara);
    for (int i = 0; i < namesAndMoles.length; i += 2) {
      fluid.addComponent((String) namesAndMoles[i], ((Number) namesAndMoles[i + 1]).doubleValue());
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(namesAndMoles.length > 2);
    return fluid;
  }

  /**
   * Calculates a tube rupture with two open ends of 15.7 mm.
   *
   * @param fluid high-pressure fluid
   * @param temperatureC high-pressure temperature in degrees Celsius
   * @param pressureBara high pressure in bara
   * @param lowPressureBara low pressure in bara
   * @return relief scenario
   */
  private static ReliefScenario rupture(SystemInterface fluid, double temperatureC, double pressureBara,
      double lowPressureBara) {
    return new TubeRuptureRelief().setTubeInnerDiameterMm(15.7).setHighPressureBara(pressureBara)
        .setHighTemperatureC(temperatureC).setLowPressureBara(lowPressureBara).setHighPressureFluid(fluid).calculate();
  }

  /**
   * Creates a failed control valve with the inlet at 30 degrees Celsius.
   *
   * @param fluid upstream fluid
   * @param pressureBara upstream pressure in bara
   * @param downstreamPressureBara downstream pressure in bara
   * @return calculator without area or Cv
   */
  private static ControlValveFailureRelief controlValve(SystemInterface fluid, double pressureBara,
      double downstreamPressureBara) {
    return new ControlValveFailureRelief().setFluid(fluid).setUpstreamPressureBara(pressureBara)
        .setUpstreamTemperatureC(30.0).setDownstreamPressureBara(downstreamPressureBara);
  }

  /**
   * Creates a fire case with 50 m2 wetted area.
   *
   * @param fluid vessel content
   * @param pressureBara relieving pressure in bara
   * @return calculator without latent heat
   */
  private static FireCaseRelief fire(SystemInterface fluid, double pressureBara) {
    return new FireCaseRelief().setWettedAreaM2(50.0).setHasDrainage(true).setHasFireFighting(true).setFluid(fluid)
        .setReliefPressureBara(pressureBara);
  }

  /**
   * Checks if a scenario has a warning.
   *
   * @param scenario relief scenario
   * @return true when one of the assumptions is a warning
   */
  private static boolean hasWarning(ReliefScenario scenario) {
    return scenario.getAssumptions().stream().anyMatch(text -> text.startsWith("WARNING"));
  }

  /**
   * Sizes a relief valve with 6 bara set pressure for one scenario.
   *
   * @param scenario relief scenario
   * @return study result
   */
  private static OverpressureStudyResult size(ReliefScenario scenario) {
    return new OverpressureProtectionStudy(new ProtectedItem("E-100", 6.0)).addScenario(scenario).evaluate();
  }

  /** Gas with nearly ideal behaviour keeps the nozzle formula and its result. */
  @Test
  public void gasTubeRuptureIsUnchanged() {
    ReliefScenario scenario = rupture(fluid(60.0, 60.0, "methane", 1.0), 60.0, 60.0, 11.0);
    assertEquals(3.225, scenario.getReliefRateKgPerS(), 0.005);
    assertEquals(ReliefPhase.VAPOUR, scenario.getPhase());
    assertEquals(1.36, scenario.getSpecificHeatRatio(), 0.01);
    assertEquals(333.15, scenario.getReliefTemperatureK(), 1.0e-9);
  }

  /** Liquid propane boils in the opening. The load was 6.9 kg/s with the gas formula. */
  @Test
  public void liquidPropaneTubeRuptureBoils() {
    ReliefScenario scenario = rupture(fluid(30.0, 40.0, "propane", 1.0), 30.0, 40.0, 6.0);
    assertEquals(17.69, scenario.getReliefRateKgPerS(), 0.05 * 17.69);
    assertEquals(ReliefPhase.TWO_PHASE, scenario.getPhase());
    assertTrue(Double.isNaN(scenario.getSpecificHeatRatio()));
    // Propane boils at 7.7 C at 6 bara, and about 17 % of the mass becomes gas.
    assertEquals(273.15 + 7.7, scenario.getReliefTemperatureK(), 1.0);
    assertEquals(0.17, scenario.getGasMassFraction(), 0.02);
    assertEquals(370.0e3, scenario.getLatentHeatJPerKg(), 15.0e3);
    assertFalse(hasWarning(scenario));
    assertTrue(size(scenario).getRequiredAreaIn2() > 0.0);
  }

  /** The example in docs/safety/relief_valve_sizing_api.md gives the numbers in its comments. */
  @Test
  public void documentationExample() {
    SystemInterface propane = new SystemSrkEos(273.15 + 30.0, 40.0);
    propane.addComponent("propane", 1.0);
    propane.setMixingRule("classic");

    ReliefScenario rupture = new TubeRuptureRelief().setTubeInnerDiameterMm(15.7).setHighPressureBara(40.0)
        .setHighTemperatureC(30.0).setLowPressureBara(6.0).setHighPressureFluid(propane).calculate();
    assertEquals(17.7, rupture.getReliefRateKgPerS(), 0.1);
    assertEquals(ReliefPhase.TWO_PHASE, rupture.getPhase());

    ReliefScenario fire = new FireCaseRelief().setWettedAreaM2(50.0).setHasDrainage(true).setHasFireFighting(true)
        .setFluid(propane).setReliefPressureBara(20.0).calculate();
    assertEquals(266.5e3, fire.getLatentHeatJPerKg(), 0.5e3);
    assertEquals(4.01, fire.getReliefRateKgPerS(), 0.01);
  }

  /** Heptane does not boil at 6 or 20 bara, so the load is the ordinary liquid flow. */
  @Test
  public void coldLiquidHasOrificeFlow() {
    ReliefScenario tube = rupture(fluid(30.0, 60.0, "n-heptane", 1.0), 30.0, 60.0, 6.0);
    assertEquals(28.10, tube.getReliefRateKgPerS(), 0.03 * 28.10);
    assertEquals(ReliefPhase.LIQUID, tube.getPhase());
    assertTrue(size(tube).getRequiredAreaIn2() > 0.0);

    ReliefScenario leak = new CheckValveLeakRelief().setNominalDiameterInch(12.0).setUpstreamPressureBara(100.0)
        .setUpstreamTemperatureC(20.0).setDownstreamPressureBara(20.0)
        .setFluid(fluid(20.0, 100.0, "n-heptane", 1.0)).calculate();
    assertEquals(ReliefPhase.LIQUID, leak.getPhase());
    double leakArea = 0.01 * Math.PI / 4.0 * Math.pow(12.0 * 0.0254, 2);
    // Density of heptane at 20 C and 100 bara is about 693 kg/m3.
    assertEquals(0.85 * leakArea * Math.sqrt(2.0 * 693.0 * 80.0e5), leak.getReliefRateKgPerS(), 1.5);
  }

  /** Gas and liquid together, also with water, give a flow between the gas and the liquid formula. */
  @Test
  public void twoPhaseInletUsesTwoPhaseFlow() {
    ReliefScenario dry = rupture(fluid(30.0, 60.0, "methane", 0.5, "propane", 0.1, "n-heptane", 0.4), 30.0, 60.0, 6.0);
    ReliefScenario wet = rupture(fluid(30.0, 60.0, "methane", 0.5, "n-heptane", 0.3, "water", 0.2), 30.0, 60.0, 6.0);
    for (ReliefScenario scenario : new ReliefScenario[] {dry, wet}) {
      assertEquals(ReliefPhase.TWO_PHASE, scenario.getPhase());
      assertTrue(scenario.getReliefRateKgPerS() > 5.0 && scenario.getReliefRateKgPerS() < 10.0);
      assertFalse(hasWarning(scenario));
      assertTrue(size(scenario).getRequiredAreaIn2() > 0.0);
    }
  }

  /** Dry ice at the outlet does not change a flow that is decided inside the opening. */
  @Test
  public void chokedCarbonDioxideDoesNotDependOnOutletPressure() {
    SystemInterface liquid = fluid(10.0, 80.0, "CO2", 1.0);
    ReliefScenario withDryIce = rupture(liquid, 10.0, 80.0, 2.0);
    ReliefScenario withoutDryIce = rupture(liquid, 10.0, 80.0, 10.0);
    assertEquals(withoutDryIce.getReliefRateKgPerS(), withDryIce.getReliefRateKgPerS(),
        1.0e-3 * withoutDryIce.getReliefRateKgPerS());
    assertFalse(hasWarning(withDryIce));
  }

  /** Dense gas is far from ideal. The gas formula gave 11.4 kg/s for ethane at 40 C and 100 bara. */
  @Test
  public void denseGasUsesRealFluid() {
    ReliefScenario scenario = rupture(fluid(40.0, 100.0, "ethane", 1.0), 40.0, 100.0, 10.0);
    assertEquals(18.1, scenario.getReliefRateKgPerS(), 0.5);
  }

  /** Bad or missing pressures never give a gas load for a liquid. */
  @Test
  public void failedModelGivesHighestFlowAndWarning() {
    SystemInterface liquid = fluid(30.0, 40.0, "n-heptane", 1.0);
    ReliefScenario vacuum = rupture(liquid, 30.0, 40.0, 0.0);
    double area = 2.0 * Math.PI / 4.0 * 0.0157 * 0.0157;
    assertEquals(0.85 * area * Math.sqrt(2.0 * 685.0 * 40.0e5), vacuum.getReliefRateKgPerS(), 0.8);
    assertTrue(hasWarning(vacuum));
    assertTrue(Double.isNaN(size(vacuum).getRequiredAreaM2()));

    ReliefScenario reverse = rupture(liquid, 30.0, 40.0, 45.0);
    assertEquals(0.0, reverse.getReliefRateKgPerS(), 0.0);
    assertEquals(ReliefPhase.LIQUID, reverse.getPhase());
  }

  /** Gas through a control valve follows IEC 60534-2-1, here written out by hand. */
  @Test
  public void controlValveGasFollowsStandard() {
    ReliefScenario scenario = controlValve(fluid(30.0, 60.0, "methane", 1.0), 60.0, 10.0).setCv(100.0)
        .setPressureDropRatioFactor(0.70).calculate();
    // W = 27.3 Cv Y sqrt(x p1 rho1), Y = 2/3 at choked flow, x = 1.30 / 1.40 * 0.70, rho1 = 41.7 kg/m3.
    double expected = 27.3 * 100.0 * 2.0 / 3.0 * Math.sqrt(1.30 / 1.40 * 0.70 * 60.0 * 41.7) / 3600.0;
    assertEquals(expected, scenario.getReliefRateKgPerS(), 0.02 * expected);
    assertEquals(ReliefPhase.VAPOUR, scenario.getPhase());

    ReliefScenario withoutFluid = new ControlValveFailureRelief().setCv(100.0).setUpstreamPressureBara(60.0)
        .setUpstreamTemperatureC(30.0).setDownstreamPressureBara(10.0).setSpecificHeatRatio(1.30)
        .setMolarMassKgPerMol(0.01604).setPressureDropRatioFactor(0.70).calculate();
    // Without a fluid the gas is ideal, so the density is lower by the factor Z = 0.915.
    assertEquals(Math.sqrt(0.915), withoutFluid.getReliefRateKgPerS() / scenario.getReliefRateKgPerS(), 0.02);
  }

  /** Liquid through a control valve follows the pressure drop until it boils in the valve. */
  @Test
  public void controlValveLiquidFollowsStandard() {
    SystemInterface heptane = fluid(30.0, 60.0, "n-heptane", 1.0);
    ReliefScenario open = controlValve(heptane, 60.0, 30.0).setCv(50.0).calculate();
    // Q = 0.865 Cv sqrt(dp / G) in m3/h with G = 0.684.
    double expected = 0.865 * 50.0 * Math.sqrt(30.0 / 0.684) * 684.0 / 3600.0;
    assertEquals(expected, open.getReliefRateKgPerS(), 0.02 * expected);
    assertEquals(ReliefPhase.LIQUID, open.getPhase());

    ReliefScenario choked = controlValve(heptane, 60.0, 10.0).setCv(50.0).calculate();
    // The drop stops at FL^2 (p1 - FF pv) = 0.81 * 60 bar, because the vapour pressure is below 0.1 bar.
    assertEquals(Math.sqrt(0.81 * 60.0 / 30.0), choked.getReliefRateKgPerS() / open.getReliefRateKgPerS(), 0.005);
    ReliefScenario lowRecovery = controlValve(heptane, 60.0, 10.0).setCv(50.0).setLiquidPressureRecoveryFactor(0.6)
        .calculate();
    assertEquals(0.6 / 0.9, lowRecovery.getReliefRateKgPerS() / choked.getReliefRateKgPerS(), 0.005);
  }

  /** An area or a two-phase inlet uses the flow through an opening, and the Cv margin still counts. */
  @Test
  public void controlValveWithAreaAndTwoPhaseInlet() {
    ReliefScenario liquid = controlValve(fluid(30.0, 60.0, "n-heptane", 1.0), 60.0, 6.0)
        .setEffectiveAreaM2(2.0 * Math.PI / 4.0 * 0.0157 * 0.0157).calculate();
    assertEquals(28.10, liquid.getReliefRateKgPerS(), 0.03 * 28.10);

    SystemInterface mixture = fluid(30.0, 60.0, "methane", 0.5, "n-heptane", 0.5);
    ReliefScenario nominal = controlValve(mixture, 60.0, 6.0).setCv(10.0).calculate();
    ReliefScenario eroded = controlValve(mixture, 60.0, 6.0).setCv(10.0).setCvErosionMargin(1.2).calculate();
    assertEquals(ReliefPhase.TWO_PHASE, nominal.getPhase());
    assertEquals(1.2, eroded.getReliefRateKgPerS() / nominal.getReliefRateKgPerS(), 1.0e-6);
    assertThrows(IllegalArgumentException.class, () -> new ControlValveFailureRelief().setPressureDropRatioFactor(0.0));
    assertThrows(IllegalArgumentException.class,
        () -> new ControlValveFailureRelief().setLiquidPressureRecoveryFactor(Double.NaN));
  }

  /** The latent heat comes from the fluid. The default of 350 kJ/kg gave 3.05 kg/s for both fluids. */
  @Test
  public void fireUsesLatentHeatOfTheFluid() {
    ReliefScenario propane = fire(fluid(57.0, 20.0, "propane", 1.0), 20.0).calculate();
    assertEquals(4.01, propane.getReliefRateKgPerS(), 0.1);
    assertEquals(267.0e3, propane.getLatentHeatJPerKg(), 5.0e3);
    ReliefScenario heptane = fire(fluid(165.0, 5.0, "n-heptane", 1.0), 5.0).calculate();
    assertEquals(4.08, heptane.getReliefRateKgPerS(), 0.15);
  }

  /** A cold liquid is heated to its boiling point, so that the valve is sized for vapour and not for liquid. */
  @Test
  public void fireHeatsColdLiquidToBoiling() {
    ReliefScenario cold = fire(fluid(20.0, 20.0, "propane", 1.0), 20.0).calculate();
    assertEquals(273.15 + 57.3, cold.getReliefTemperatureK(), 1.0);
    assertEquals(0.70, cold.getCompressibility(), 0.03);
    assertEquals(4.01, cold.getReliefRateKgPerS(), 0.1);
    assertEquals(ReliefPhase.VAPOUR, cold.getPhase());
  }

  /** In a mixture the first vapour is lighter than the liquid, and water takes its own heat of vaporisation. */
  @Test
  public void fireWithMixtures() {
    ReliefScenario oil = fire(fluid(20.0, 20.0, "propane", 0.4, "n-heptane", 0.6), 20.0).calculate();
    assertTrue(oil.getLatentHeatJPerKg() > 180.0e3 && oil.getLatentHeatJPerKg() < 270.0e3);
    assertTrue(oil.getMolarMassKgPerMol() < 0.065);

    // First vapour of heptane and water at 20 bara: about 54 mol% water. By hand, with 1990 kJ/kg for water and
    // 220 kJ/kg for heptane at 186 C: (0.54 * 18 * 1990 + 0.46 * 100 * 220) / (0.54 * 18 + 0.46 * 100) = 529 kJ/kg.
    ReliefScenario wet = fire(fluid(20.0, 20.0, "n-heptane", 0.6, "water", 0.4), 20.0).calculate();
    assertEquals(529.0e3, wet.getLatentHeatJPerKg(), 0.1 * 529.0e3);
  }

  /** A given latent heat is used as it is, with and without a fluid. */
  @Test
  public void givenLatentHeatIsKept() {
    ReliefScenario given = fire(fluid(57.0, 20.0, "propane", 1.0), 20.0).setLatentHeatJPerKg(300.0e3).calculate();
    assertEquals(FIRE_HEAT_W / 300.0e3, given.getReliefRateKgPerS(), 0.01);
    assertEquals(300.0e3, given.getLatentHeatJPerKg(), 0.0);
    ReliefScenario noFluid = fire(null, 20.0).calculate();
    assertEquals(350.0e3, noFluid.getLatentHeatJPerKg(), 0.0);
  }

  /** Above the critical pressure nothing boils. The load is then high, and no valve is selected. */
  @Test
  public void fireAboveCriticalPressureWarns() {
    ReliefScenario scenario = fire(fluid(20.0, 60.0, "propane", 1.0), 60.0).calculate();
    assertEquals(FIRE_HEAT_W / 115.0e3, scenario.getReliefRateKgPerS(), 0.05);
    assertTrue(hasWarning(scenario));
    assertTrue(Double.isNaN(size(scenario).getRequiredAreaM2()));
  }
}
