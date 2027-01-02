package neqsim.process.mechanicaldesign.valve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Unit tests for {@link ControlValveGasSizing_IEC_60534_2_1}.
 */
public class ControlValveGasSizing_IEC_60534_2_1Test {
  /**
   * Hand calculations with the constants of IEC 60534-2-1: 31.6 for Kv and 27.3 for Cv. First row: x = 0.2, Y = 0.8974,
   * Kv = 10000 / (31.6 * 0.8974 * sqrt(0.2 * 50 * 40)) = 17.63.
   *
   * @param flow mass flow in kg/h
   * @param p1 inlet pressure in bara
   * @param p2 outlet pressure in bara
   * @param density inlet density in kg/m3
   * @param gamma ratio of specific heats
   * @param kv expected Kv
   * @param cv expected Cv
   */
  @ParameterizedTest
  @CsvSource({"10000, 50, 40, 40, 1.30, 17.63, 20.41", "54063, 61.35, 30, 32.47, 1.31, 72.47, 83.88",
      "5000, 10, 2, 7, 1.40, 33.91, 39.25"})
  void matchesHandCalculation(double flow, double p1, double p2, double density, double gamma, double kv, double cv) {
    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.setFlowConditions(flow, p1, p2, density);
    calc.setValveCoefficients(gamma, 0.70, 1.0);
    calc.calcSizing();
    assertEquals(kv, calc.getRequiredKv(), 0.001 * kv);
    assertEquals(cv, calc.getRequiredCv(), 0.002 * cv);
    assertEquals(flow,
        ControlValveGasSizing_IEC_60534_2_1.massFlowForKv(calc.getRequiredKv(), p1, p2, density, gamma, 0.70, 1.0),
        1e-9 * flow);
  }

  /**
   * The mass flow and volume flow constants describe the same equation: N6 = N9 * 10 * sqrt(R / 1000 * 100) / 22.414
   * with the units in {@link IecControlValveConstants}.
   */
  @Test
  void massAndVolumeFlowConstantsAgree() {
    double n6FromN9 = IecControlValveConstants.N9 / 22.414 * Math.sqrt(100.0 * 8.314462);
    assertEquals(n6FromN9, IecControlValveConstants.N6, 0.002 * n6FromN9);
  }

  /**
   * The calculator and the valve in the flowsheet must give the same Kv for the same gas, pressures and xT, also for a
   * dense gas, where the real gas Cp/Cv (1.97 at 150 bara) is far from the ideal gas ratio.
   *
   * @param flow mass flow in kg/h
   * @param p1 inlet pressure in bara
   * @param p2 outlet pressure in bara
   * @param temperature inlet temperature in C
   */
  @ParameterizedTest
  @CsvSource({"54063, 61.35, 30, 103.8", "54063, 61.35, 55, 103.8", "20000, 150, 100, 20", "20000, 150, 20, 20",
      "1000, 10, 5, 25"})
  void agreesWithTheFlowsheetValve(double flow, double p1, double p2, double temperature) {
    SystemInterface gas = new SystemSrkEos(273.15 + temperature, p1);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(flow, "kg/hr");
    feed.run();
    ThrottlingValve valve = new ThrottlingValve("valve", feed);
    valve.setOutletPressure(p2, "bara");
    valve.getMechanicalDesign().setValveSizingStandard("IEC 60534"); // the default method does not limit choked flow
    valve.getMechanicalDesign().setxT(0.70);
    valve.run();

    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.fromValve(valve);
    calc.calcSizing();
    assertEquals(valve.getKv(), calc.getRequiredKv(), 0.01 * valve.getKv());
  }

  /**
   * An impossible input stops with a message that names it, and does not give a coefficient of zero or NaN.
   *
   * @param flow mass flow in kg/h
   * @param p1 inlet pressure in bara
   * @param p2 outlet pressure in bara
   * @param density inlet density in kg/m3
   * @param gamma ratio of specific heats
   * @param xt terminal pressure-drop ratio factor
   * @param fp piping geometry factor
   * @param message expected part of the message
   */
  @ParameterizedTest
  @CsvSource({"-1, 10, 5, 8, 1.3, 0.7, 1, mass flow", "NaN, 10, 5, 8, 1.3, 0.7, 1, mass flow",
      "1000, 0, 5, 8, 1.3, 0.7, 1, inlet pressure", "1000, 10, -1, 8, 1.3, 0.7, 1, outlet pressure",
      "1000, 10, 10, 8, 1.3, 0.7, 1, below the inlet", "1000, 10, 12, 8, 1.3, 0.7, 1, below the inlet",
      "1000, 10, 5, 0, 1.3, 0.7, 1, density", "1000, 10, 5, 8, NaN, 0.7, 1, specific heats",
      "1000, 10, 5, 8, 1.3, 0, 1, xT", "1000, 10, 5, 8, 1.3, 0.7, 0, Fp"})
  void refusesImpossibleInput(double flow, double p1, double p2, double density, double gamma, double xt, double fp,
      String message) {
    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.setFlowConditions(flow, p1, p2, density);
    calc.setValveCoefficients(gamma, xt, fp);
    String actual = assertThrows(IllegalArgumentException.class, calc::calcSizing).getMessage();
    assertTrue(actual.contains(message), actual);
  }

  /**
   * No flow needs no capacity, and a negative Kv has no meaning.
   */
  @Test
  void zeroFlowGivesZeroKv() {
    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.setFlowConditions(0.0, 10.0, 5.0, 8.0);
    calc.calcSizing();
    assertEquals(0.0, calc.getRequiredKv(), 0.0);
    assertThrows(IllegalArgumentException.class,
        () -> ControlValveGasSizing_IEC_60534_2_1.massFlowForKv(-1.0, 10.0, 5.0, 8.0, 1.3, 0.7, 1.0));
  }

  /**
   * A moderate pressure drop should give non-choked subcritical flow with Y near unity.
   */
  @Test
  void testSubcriticalSizing() {
    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.setFlowConditions(1000.0, 10.0, 9.0, 8.0);
    calc.setValveCoefficients(1.30, 0.70, 1.0);
    calc.calcSizing();

    assertEquals(0.1, calc.getPressureDropRatio(), 1e-9, "x = (10-9)/10 = 0.1");
    assertFalse(calc.isChoked(), "Small pressure drop should not be choked");
    assertTrue(calc.getExpansionFactor() > 0.9, "Y should be near unity for low x");
    assertTrue(calc.getRequiredKv() > 0.0, "Kv should be positive");
    assertNotNull(calc.toJson());
  }

  /**
   * A large pressure drop should be choked and clamp the expansion factor to 2/3.
   */
  @Test
  void testChokedFlowClampsExpansionFactor() {
    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.setFlowConditions(1000.0, 10.0, 2.0, 8.0);
    calc.setValveCoefficients(1.30, 0.70, 1.0);
    calc.calcSizing();

    assertTrue(calc.isChoked(), "Large pressure drop should be choked");
    assertEquals(2.0 / 3.0, calc.getExpansionFactor(), 1e-9, "Y should clamp to 2/3 when choked");
  }

  /**
   * The required Cv should equal Kv / 0.865 and exceed Kv.
   */
  @Test
  void testCvFromKvConversion() {
    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.setFlowConditions(2000.0, 20.0, 15.0, 15.0);
    calc.setValveCoefficients(1.27, 0.72, 0.95);
    calc.calcSizing();

    assertEquals(calc.getRequiredKv() / 0.865, calc.getRequiredCv(), 1e-9, "Cv = Kv / 0.865");
    assertTrue(calc.getRequiredCv() > calc.getRequiredKv(), "Cv should exceed Kv");
  }

  /**
   * Higher mass flow should require a larger flow coefficient.
   */
  @Test
  void testKvScalesWithFlow() {
    ControlValveGasSizing_IEC_60534_2_1 low = new ControlValveGasSizing_IEC_60534_2_1();
    low.setFlowConditions(1000.0, 10.0, 8.0, 8.0);
    low.setValveCoefficients(1.30, 0.70, 1.0);
    low.calcSizing();

    ControlValveGasSizing_IEC_60534_2_1 high = new ControlValveGasSizing_IEC_60534_2_1();
    high.setFlowConditions(3000.0, 10.0, 8.0, 8.0);
    high.setValveCoefficients(1.30, 0.70, 1.0);
    high.calcSizing();

    assertTrue(high.getRequiredKv() > low.getRequiredKv(), "Higher flow needs larger Kv");
  }

  /**
   * The {@code fromValve} bridge should populate flow, pressures and density from a run throttling valve.
   */
  @Test
  void testFromProcessValve() {
    neqsim.thermo.system.SystemSrkEos fluid = new neqsim.thermo.system.SystemSrkEos(298.15, 10.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    neqsim.process.equipment.stream.Stream feed = new neqsim.process.equipment.stream.Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.setTemperature(25.0, "C");
    feed.setPressure(10.0, "bara");
    neqsim.process.equipment.valve.ThrottlingValve valve = new neqsim.process.equipment.valve.ThrottlingValve("valve",
        feed);
    valve.setOutletPressure(5.0, "bara");
    neqsim.process.processmodel.ProcessSystem process = new neqsim.process.processmodel.ProcessSystem();
    process.add(feed);
    process.add(valve);
    process.run();
    feed.getFluid().initProperties();

    ControlValveGasSizing_IEC_60534_2_1 calc = new ControlValveGasSizing_IEC_60534_2_1();
    calc.fromValve(valve);
    calc.setValveCoefficients(1.30, 0.70, 1.0);
    calc.calcSizing();

    assertTrue(calc.getRequiredKv() > 0.0, "Kv should be positive");
    assertTrue(calc.getRequiredCv() > 0.0, "Cv should be positive");
    assertTrue(calc.getPressureDropRatio() > 0.0, "Pressure drop ratio should be derived from the valve");
    assertNotNull(calc.toJson());
  }

  /** Reports the applied gas sizing basis for both the default and a supplied trim factor. */
  @Test
  void reportsDefaultAndSpecifiedXtForTheColabGasValve() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 80.0);
    gas.addComponent("nitrogen", 0.012);
    gas.addComponent("CO2", 0.018);
    gas.addComponent("methane", 0.880);
    gas.addComponent("ethane", 0.060);
    gas.addComponent("propane", 0.030);
    gas.setMixingRule(2);
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(120000.0, "kg/hr");
    feed.run();
    ThrottlingValve valve = new ThrottlingValve("valve", feed);
    valve.setOutletPressure(40.0, "bara");
    valve.setPercentValveOpening(100.0);
    ValveMechanicalDesign design = valve.getMechanicalDesign();
    design.setValveSizingStandard("IEC 60534");
    valve.run();

    Map<String, Object> legacy = design.calcValveSize();
    assertEquals(255.858, (Double) legacy.get("Cv"), 0.02);
    assertEquals(0.137, legacy.get("xT"));
    assertEquals(true, legacy.get("xTFromDefault"));
    assertEquals(true, legacy.get("choked"));
    assertEquals(0.137 * (Double) legacy.get("Fgamma"), (Double) legacy.get("chokePressureDropRatio"), 1e-12);
    assertTrue(((String) legacy.get("xTWarning")).contains("vendor"));

    design.setxT(0.75);
    valve.run();
    Map<String, Object> specified = design.calcValveSize();
    assertEquals(111.501, (Double) specified.get("Cv"), 0.02);
    assertEquals(0.75, specified.get("xT"));
    assertEquals(false, specified.get("xTFromDefault"));
    assertEquals(false, specified.get("choked"));
    assertEquals(0.75 * (Double) specified.get("Fgamma"), (Double) specified.get("chokePressureDropRatio"), 1e-12);
    assertFalse(specified.containsKey("xTWarning"));

    // A vendor may legitimately supply the same number as the legacy default.
    design.getValveSizingMethod().setxT(0.137);
    assertEquals(false, design.calcValveSize().get("xTFromDefault"));
  }

  /** Same gas state, actual flow and opening: the inherited factor overestimates required capacity. */
  @Test
  void inheritedXtQuantifiesCapacitySensitivityAtReportedBasis() {
    SystemSrkEos gas = new SystemSrkEos(298.15, 60.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.06);
    gas.addComponent("propane", 0.03);
    gas.addComponent("n-butane", 0.01);
    gas.setMixingRule(2);
    Stream feed = new Stream("gas", gas);
    feed.setFlowRate(100000.0, "kg/hr");
    feed.run();
    ThrottlingValve valve = new ThrottlingValve("CV", feed);
    valve.setOutletPressure(40.0, "bara");
    valve.setPercentValveOpening(100.0);
    ValveMechanicalDesign design = valve.getMechanicalDesign();
    design.setValveSizingStandard("IEC 60534");
    valve.run();
    Map<String, Object> inherited = design.calcValveSize();
    assertEquals("LEGACY_DEFAULT", inherited.get("xTAssumption"));
    assertEquals(0.137, inherited.get("xT"));
    assertEquals(249.9950, (Double) inherited.get("Kv"), 0.03);
    assertEquals(true, inherited.get("choked"));
    assertEquals(2.0 / 3.0, (Double) inherited.get("Y"), 1e-12);
    assertTrue(((String) inherited.get("xTWarning")).contains("about twice the Kv"));
    assertEquals(0.70, inherited.get("xTIllustrativeReference"));
    assertEquals(0.70 * (Double) inherited.get("Fgamma"),
        (Double) inherited.get("xTIllustrativeChokePressureDropRatio"), 1e-12);
    design.setxT(0.70);
    valve.run();
    Map<String, Object> specified = design.calcValveSize();
    assertEquals("SPECIFIED_FACTOR", specified.get("xTAssumption"));
    assertEquals(121.6040, (Double) specified.get("Kv"), 0.03);
    assertEquals(false, specified.get("choked"));
    assertFalse(specified.containsKey("KvRatioToIllustrativeXt"));
    double ratio = (Double) inherited.get("Kv") / (Double) specified.get("Kv");
    assertEquals(2.0558, ratio, 0.001);
    assertEquals(ratio, (Double) inherited.get("KvRatioToIllustrativeXt"), 1e-12);
    design.setxT(0.137);
    Map<String, Object> explicitLegacy = design.calcValveSize();
    assertEquals("SPECIFIED_FACTOR", explicitLegacy.get("xTAssumption"));
    assertEquals(inherited.get("Kv"), explicitLegacy.get("Kv"));
    assertFalse(explicitLegacy.containsKey("xTWarning"));
    assertFalse(explicitLegacy.containsKey("KvRatioToIllustrativeXt"));
  }

  /** The comparison is state dependent, and disabled choking is not a qualified sensitivity. */
  @Test
  void inheritedXtComparisonUsesActualPressureDropAndRespectsChokingMode() {
    ControlValveSizing_IEC_60534 calc = new ControlValveSizing_IEC_60534(null);
    calc.setAllowChoked(true);
    Map<String, Object> smallDrop = calc.sizeControlValveGas(298.15, 18.0, 1.2, 0.9, 60e5, 59e5, 2.0, 100.0);
    assertEquals(false, smallDrop.get("choked"));
    double ratio = (Double) smallDrop.get("KvRatioToIllustrativeXt");
    assertTrue(ratio > 1.0 && ratio < 1.1, "ratio: " + ratio);
    Map<String, Object> bothChoked = calc.sizeControlValveGas(298.15, 18.0, 1.2, 0.9, 60e5, 1e5, 2.0, 100.0);
    assertEquals(true, bothChoked.get("choked"));
    assertEquals(Math.sqrt(0.70 / 0.137), (Double) bothChoked.get("KvRatioToIllustrativeXt"), 1e-12);
    Map<String, Object> noFlow = calc.sizeControlValveGas(298.15, 18.0, 1.2, 0.9, 60e5, 40e5, 0.0, 100.0);
    assertFalse(noFlow.containsKey("KvRatioToIllustrativeXt"));
    calc.setAllowChoked(false);
    Map<String, Object> unqualified = calc.sizeControlValveGas(298.15, 18.0, 1.2, 0.9, 60e5, 40e5, 2.0, 100.0);
    assertFalse(unqualified.containsKey("KvRatioToIllustrativeXt"));
    assertTrue(unqualified.containsKey("xTWarning"));
  }
}
