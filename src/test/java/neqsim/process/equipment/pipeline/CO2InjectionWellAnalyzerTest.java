package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the phase limits and the heat transfer in {@link CO2InjectionWellAnalyzer}.
 *
 * @author NeqSim development team
 * @version 1.0
 */
class CO2InjectionWellAnalyzerTest extends neqsim.NeqSimTest {

  /**
   * Creates a 1300 m well with SRK.
   *
   * @param hydrogen mole fraction of hydrogen; nitrogen is half of it and the rest is CO2
   * @param topTemperature rock temperature at the top in Celsius
   * @return well that has not been run
   */
  private static CO2InjectionWellAnalyzer well(double hydrogen, double topTemperature) {
    SystemInterface fluid = new SystemSrkEos(298.15, 90.0);
    fluid.addComponent("CO2", 1.0 - 1.5 * hydrogen);
    if (hydrogen > 0.0) {
      fluid.addComponent("hydrogen", hydrogen);
      fluid.addComponent("nitrogen", 0.5 * hydrogen);
    }
    fluid.setMixingRule("classic");
    CO2InjectionWellAnalyzer well = new CO2InjectionWellAnalyzer("well");
    well.setFluid(fluid);
    well.setWellGeometry(1300.0, 0.1571, 4.5e-5);
    well.setOperatingConditions(90.0, 25.0, 150000.0);
    well.setFormationTemperature(topTemperature, 43.0);
    return well;
  }

  /**
   * Runs a well and reads one group of results.
   *
   * @param well well
   * @param keys names of the group and any group inside it
   * @return results
   */
  @SuppressWarnings("unchecked")
  private static Map<String, Object> run(CO2InjectionWellAnalyzer well, String... keys) {
    if (!well.isAnalysisComplete()) {
      well.runFullAnalysis();
    }
    Map<String, Object> group = well.getResults();
    for (String key : keys) {
      group = (Map<String, Object>) group.get(key);
    }
    return group;
  }

  @ParameterizedTest
  @CsvSource({"4, 38.7", "12, 47.3", "20, 57.3"})
  void pureCo2HasItsBoilingPressureAsLimit(double temperature, double boilingPressure) {
    CO2InjectionWellAnalyzer well = well(0.0, temperature);
    Map<String, Object> envelope = run(well, "safe_operating_envelope");
    // SRK is within 1 bar of the reference equation of state (CoolProp).
    assertEquals(boilingPressure, (Double) envelope.get("min_safe_WHP_cold_bara"), 1.0);
    assertEquals(Boolean.TRUE, envelope.get("co2_dominated"));
    for (int pressure : new int[] {90, 80, 70, 60, 55, 50, 45}) {
      assertEquals(pressure > boilingPressure,
          run(well, "shutdown_assessment", "WHP_" + pressure + "_bara").get("safe"), pressure + " bara");
    }
  }

  @ParameterizedTest
  @CsvSource({"0, false", "0.04, false", "0.30, true"})
  void shutInWellWithGasUsesTheRegisteredLimit(double limit, boolean safe) {
    CO2InjectionWellAnalyzer well = well(0.02, 4.0);
    if (limit > 0.0) {
      well.addTrackedComponent("hydrogen", limit);
    }
    Map<String, Object> shutIn = run(well, "shutdown_assessment", "WHP_50_bara");
    assertEquals(Boolean.TRUE, shutIn.get("has_two_phase"));
    assertEquals(safe, shutIn.get("safe"), String.valueOf(shutIn.get("reason")));
    assertEquals(Boolean.TRUE, run(well, "shutdown_assessment", "WHP_90_bara").get("safe"));
  }

  @Test
  void gasAtTheWellheadIsNotSafe() {
    CO2InjectionWellAnalyzer well = well(0.02, 4.0);
    well.setOperatingConditions(62.0, 5.0, 150000.0);
    well.addTrackedComponent("hydrogen", 0.04);
    Map<String, Object> design = run(well, "design_case");
    assertEquals(1, design.get("n_phases"));
    assertEquals(Boolean.TRUE, design.get("gas_at_wellhead"));
    assertEquals(0.18, (Double) run(well, "design_case", "alarm_results", "hydrogen").get("gas_mol_frac"), 0.02);
    assertFalse(well.isSafeToOperate());
  }

  /** A dense CO2 liquid and a separate water phase are a split even without vapor. */
  @Test
  void liquidLiquidSplitIsNotSinglePhase() {
    SystemInterface point = new SystemSrkEos(285.15, 90.0);
    point.addComponent("CO2", 0.99);
    point.addComponent("water", 0.01);
    point.setMixingRule("classic");
    point.init(0);
    point.setNumberOfPhases(2);
    point.getPhase(0).setType(PhaseType.OIL);
    point.getPhase(1).setType(PhaseType.AQUEOUS);
    assertFalse(point.hasPhaseType("gas"));
    CO2InjectionWellAnalyzer.WellCheck check = new CO2InjectionWellAnalyzer.WellCheck();
    check.add(0.0, point);
    assertFalse(check.isSinglePhase());
  }

  @Test
  void missingLimitIsNotZero() {
    CO2InjectionWellAnalyzer well = well(0.0, 4.0);
    SystemInterface nitrogen = new SystemSrkEos(298.15, 90.0);
    nitrogen.addComponent("nitrogen", 1.0);
    nitrogen.setMixingRule("classic");
    well.setFluid(nitrogen);
    Map<String, Object> envelope = run(well, "safe_operating_envelope");
    assertTrue(envelope.containsKey("min_safe_WHP_cold_bara"));
    assertNull(envelope.get("min_safe_WHP_cold_bara"));
    assertNotNull(envelope.get("min_safe_WHP_reason"));
  }

  /**
   * Compares with a separate step by step solution with CoolProp (friction, weight and heat from the rock).
   * Peng-Robinson gives a density that is about 3 % lower, which is 6 bar here.
   *
   * @param flow flow in kg/h
   * @param pressure wellhead pressure in bara
   * @param temperature wellhead temperature in Celsius
   * @param bottomPressure bottom-hole pressure in bara
   * @param bottomTemperature bottom-hole temperature in Celsius
   */
  @ParameterizedTest
  @CsvSource({"450000, 132, 8, 280.2, 21.0", "150000, 90, 5, 273.2, 21.8", "20000, 90, 5, 272.2, 40.9"})
  void coldCo2StaysColdInTheWell(double flow, double pressure, double temperature, double bottomPressure,
      double bottomTemperature) {
    SystemInterface fluid = new SystemPrEos(278.15, 90.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    CO2InjectionWellAnalyzer well = new CO2InjectionWellAnalyzer("cold");
    well.setFluid(fluid);
    well.setWellGeometry(2000.0, 0.1571, 4.5e-5);
    well.setOperatingConditions(pressure, temperature, flow);
    well.setFormationTemperature(4.0, 70.0);
    well.setOverallHeatTransferCoefficient(15.0);
    Map<String, Object> design = run(well, "design_case");
    assertEquals(bottomPressure, (Double) design.get("BHP_bara"), 8.0);
    assertEquals(bottomTemperature, (Double) design.get("BHT_C"), 3.0);
    assertTrue((Double) design.get("BHP_no_heat_transfer_bara") > (Double) design.get("BHP_bara"));
    assertTrue((Double) design.get("BHP_wall_at_formation_temperature_bara") < (Double) design.get("BHP_bara"));
    assertEquals(15.0, design.get("overall_heat_transfer_coefficient_W_m2K"));
    // The expected pressures are for the reference equation, so GERG-2008 is much closer than Peng-Robinson.
    assertEquals(bottomPressure, (Double) design.get("BHP_with_GERG2008_bara"), 2.0);

    well.setOverallHeatTransferCoefficient(0.0);
    assertFalse(well.isAnalysisComplete());
    assertThrows(IllegalArgumentException.class, () -> well.setOverallHeatTransferCoefficient(-1.0));
  }

  /** The error in the density is reported with the pressure that GERG-2008 gives, which is a run with that model. */
  @Test
  void poorDensityIsReportedWithThePressureFromGerg() {
    CO2InjectionWellAnalyzer well = well(0.0, 4.0);
    Map<String, Object> design = run(well, "design_case");
    assertTrue(((String) design.get("density_note")).contains("lower than GERG-2008"));
    assertEquals(-10.8, (Double) design.get("max_density_deviation_percent"), 0.2);

    SystemInterface gerg = new SystemGERG2008Eos(298.15, 90.0);
    gerg.addComponent("CO2", 1.0);
    gerg.setMixingRule("classic");
    well.setFluid(gerg);
    Map<String, Object> reference = run(well, "design_case");
    assertEquals((Double) reference.get("BHP_bara"), (Double) design.get("BHP_with_GERG2008_bara"), 1.0e-6);
    assertTrue((Double) design.get("BHP_with_GERG2008_bara") > (Double) design.get("BHP_bara") + 5.0);
    assertFalse(reference.containsKey("density_note"));
    assertFalse(reference.containsKey("BHP_with_GERG2008_bara"));
  }
}
