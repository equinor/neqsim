package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.mechanicaldesign.heatexchanger.HeatExchangerMechanicalDesign;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ProcessValidator;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSeawater;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemWaterIF97;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests the approach temperature and outlet temperature specifications of {@link HeatExchanger}: possible temperatures,
 * the UA that belongs to them, and the check for streams that cross. All cases are invented.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HeatExchangerApproachTest {
  /**
   * Creates and runs a stream of one pure component with SRK.
   *
   * @param component component name
   * @param temperature temperature [C]
   * @param pressure pressure [bara]
   * @param flow mass flow [kg/hr]
   * @return calculated stream
   */
  private static Stream stream(String component, double temperature, double pressure, double flow) {
    return stream(new SystemSrkEos(273.15 + temperature, pressure), component, flow);
  }

  /**
   * Creates and runs a stream of one pure component.
   *
   * @param fluid fluid without components, at the stream temperature and pressure
   * @param component component name
   * @param flow mass flow [kg/hr]
   * @return calculated stream
   */
  private static Stream stream(SystemInterface fluid, String component, double flow) {
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule("classic");
    Stream stream = new Stream(component, fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Creates and runs an exchanger with a specified approach.
   *
   * @param first stream 0
   * @param second stream 1
   * @param approach approach temperature [K]
   * @return calculated exchanger
   */
  private static HeatExchanger withApproach(Stream first, Stream second, double approach) {
    HeatExchanger exchanger = new HeatExchanger("E-100", first, second);
    exchanger.setDeltaT(approach);
    exchanger.run();
    return exchanger;
  }

  /**
   * Calculates UA with PH flashes at equal heat steps, independent of the heat curves in the exchanger.
   *
   * @param exchanger calculated counter-current exchanger with stream 0 as the hot stream
   * @return UA [W/K]
   */
  private static double referenceUA(HeatExchanger exchanger) {
    int zones = 200;
    double step = exchanger.getDuty() / zones;
    double before = 0.0;
    double sum = 0.0;
    for (int i = 0; i <= zones; i++) {
      double hot = temperatureAfter(exchanger.getInStream(0).getFluid(), -i * step);
      double cold = temperatureAfter(exchanger.getInStream(1).getFluid(), (zones - i) * step);
      double difference = hot - cold;
      if (i > 0) {
        double mean = Math.abs(difference - before) < 1e-6 ? difference
            : (difference - before) / Math.log(difference / before);
        sum += step / mean;
      }
      before = difference;
    }
    return sum;
  }

  /**
   * Calculates the temperature after a stream has taken up heat at constant pressure.
   *
   * @param inlet inlet fluid
   * @param heat heat taken up [W]
   * @return temperature [K]
   */
  private static double temperatureAfter(SystemInterface inlet, double heat) {
    if (heat == 0.0) {
      return inlet.getTemperature();
    }
    SystemInterface fluid = inlet.clone();
    new ThermodynamicOperations(fluid).PHflash(inlet.getEnthalpy() + heat, 0);
    return fluid.getTemperature();
  }

  /**
   * Checks that the heat given off by one stream is taken up by the other, and that the duty is the heat of stream 1.
   *
   * @param exchanger calculated exchanger
   */
  private static void assertEnergyBalance(HeatExchanger exchanger) {
    double change0 = exchanger.getOutStream(0).getFluid().getEnthalpy()
        - exchanger.getInStream(0).getFluid().getEnthalpy();
    double change1 = exchanger.getOutStream(1).getFluid().getEnthalpy()
        - exchanger.getInStream(1).getFluid().getEnthalpy();
    double allowed = 1e-5 * Math.abs(change1) + 1e-3;
    assertEquals(0.0, change0 + change1, allowed);
    assertEquals(change1, exchanger.getDuty(), allowed);
  }

  /**
   * The expected values are hand calculations with CoolProp enthalpies, where the smaller heat flow decides.
   *
   * @param hotName hot component
   * @param hotIn hot inlet [C]
   * @param hotFlow hot flow [t/h]
   * @param coldName cold component
   * @param coldIn cold inlet [C]
   * @param coldFlow cold flow [t/h]
   * @param hotOut expected hot outlet [C]
   * @param coldOut expected cold outlet [C]
   * @param duty expected heat [kW]
   */
  @ParameterizedTest
  @CsvSource({"nC10, 140, 40, n-heptane, 30, 50, 40.0, 110.7, 2723",
      "nC10, 140, 40, n-heptane, 30, 20, 91.6, 130.0, 1374", "methane, 80, 50, nC10, 10, 60, 20.0, 62.4, 1950"})
  void approachAgreesWithHandCalculationInBothInletOrders(String hotName, double hotIn, double hotFlow, String coldName,
      double coldIn, double coldFlow, double hotOut, double coldOut, double duty) {
    for (boolean swapped : new boolean[] {false, true}) {
      Stream hot = stream(hotName, hotIn, 10.0, 1000.0 * hotFlow);
      Stream cold = stream(coldName, coldIn, 10.0, 1000.0 * coldFlow);
      HeatExchanger exchanger = swapped ? withApproach(cold, hot, 10.0) : withApproach(hot, cold, 10.0);
      assertEquals(hotOut, exchanger.getOutStream(swapped ? 1 : 0).getTemperature("C"), 2.0);
      assertEquals(coldOut, exchanger.getOutStream(swapped ? 0 : 1).getTemperature("C"), 2.0);
      assertEquals(1000.0 * duty, Math.abs(exchanger.getDuty()), 0.03 * 1000.0 * duty);
      assertEquals(10.0, exchanger.getMinimumInternalTemperatureDifference(), 0.05);
      assertEquals("", exchanger.getInfeasibilityReason());
      assertTrue(exchanger.solved());
      assertFalse(exchanger.isZoneMethodUsed());
      assertEnergyBalance(exchanger);
    }
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.1, 0.3, 0.8, 1.0, 1.3, 3.0, 10.0})
  void outletsStayBetweenTheInletsForAllFlowRatios(double ratio) {
    HeatExchanger exchanger = withApproach(stream("nC10", 140.0, 10.0, 40000.0),
        stream("n-heptane", 30.0, 10.0, 40000.0 * ratio), 5.0);
    double hotOut = exchanger.getOutStream(0).getTemperature("C");
    double coldOut = exchanger.getOutStream(1).getTemperature("C");
    assertTrue(hotOut >= 35.0 - 0.05 && hotOut < 140.0, "hot outlet " + hotOut);
    assertTrue(coldOut <= 135.0 + 0.05 && coldOut > 30.0, "cold outlet " + coldOut);
    assertEquals(5.0, exchanger.getMinimumInternalTemperatureDifference(), 0.06);
    assertEquals(referenceUA(exchanger), exchanger.getUAvalue(), 0.005 * exchanger.getUAvalue());
    assertEnergyBalance(exchanger);
  }

  /** Propane condenses at 57 C, so the smallest difference is inside, where the condensation starts. */
  @Test
  void approachHoldsInsideACondenser() {
    HeatExchanger exchanger = withApproach(stream("propane", 120.0, 20.0, 30000.0), stream("water", 20.0, 5.0, 45000.0),
        5.0);
    assertEquals(5.0, exchanger.getMinimumInternalTemperatureDifference(), 1e-6);
    double position = exchanger.getTemperatureProfile().getMinimumTemperatureDifferencePosition();
    assertTrue(position > 0.05 && position < 0.95, "position " + position);
    assertEquals(referenceUA(exchanger), exchanger.getUAvalue(), 0.01 * exchanger.getUAvalue());
    assertEnergyBalance(exchanger);

    // The calculated UA gives the same exchanger back in UA mode.
    HeatExchanger rated = new HeatExchanger("E-101", exchanger.getInStream(0), exchanger.getInStream(1));
    rated.setUAvalue(exchanger.getUAvalue());
    rated.run();
    assertEquals(exchanger.getDuty(), Math.abs(rated.getDuty()), 1e-3 * exchanger.getDuty());
  }

  @Test
  void approachHoldsAtTheCommonOutletInParallelFlow() {
    HeatExchanger exchanger = new HeatExchanger("E-100", stream("nC10", 140.0, 10.0, 40000.0),
        stream("n-heptane", 30.0, 10.0, 50000.0));
    exchanger.setFlowArrangement("concentric tube paralellflow");
    exchanger.setDeltaT(10.0);
    exchanger.run();
    assertEquals(10.0, exchanger.getOutStream(0).getTemperature() - exchanger.getOutStream(1).getTemperature(), 0.05);
    assertEnergyBalance(exchanger);
  }

  @Test
  void approachWorksWithSeawater() {
    Stream seawater = new Stream("seawater", new SystemSeawater(283.15, 5.0, 35.0));
    seawater.setFlowRate(100000.0, "kg/hr");
    seawater.run();
    HeatExchanger exchanger = withApproach(stream("nC10", 140.0, 10.0, 40000.0), seawater, 10.0);
    assertEquals(20.0, exchanger.getOutStream(0).getTemperature("C"), 0.05);
    assertTrue(exchanger.getUAvalue() > 0.0);
    assertEnergyBalance(exchanger);
  }

  @ParameterizedTest
  @ValueSource(doubles = {-10.0, Double.NaN})
  void invalidApproachIsRefused(double approach) {
    Stream hot = stream("nC10", 140.0, 10.0, 40000.0);
    Stream cold = stream("n-heptane", 30.0, 10.0, 50000.0);
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> withApproach(hot, cold, approach));
    assertTrue(error.getMessage().contains("E-100"), error.getMessage());
  }

  @Test
  void approachAboveTheInletDifferenceGivesNoHeatAndIsReported() {
    HeatExchanger exchanger = withApproach(stream("nC10", 140.0, 10.0, 40000.0),
        stream("n-heptane", 30.0, 10.0, 50000.0), 111.0);
    assertFalse(exchanger.solved());
    assertEquals(0.0, exchanger.getDuty());
    assertEquals(140.0, exchanger.getOutStream(0).getTemperature("C"), 1e-9);
    assertEquals(30.0, exchanger.getOutStream(1).getTemperature("C"), 1e-9);
    assertTrue(exchanger.getInfeasibilityReason().contains("111.0 K"), exchanger.getInfeasibilityReason());
    exchanger.setDeltaT(10.0);
    exchanger.run();
    assertTrue(exchanger.solved());
    assertEquals("", exchanger.getInfeasibilityReason());
  }

  @Test
  void limitingApproachesGiveNoHeatOrNoFiniteUA() {
    Stream hot = stream("nC10", 140.0, 10.0, 40000.0);
    Stream cold = stream("n-heptane", 30.0, 10.0, 50000.0);
    HeatExchanger none = withApproach(hot, cold, hot.getTemperature() - cold.getTemperature());
    assertEquals(0.0, none.getDuty());
    assertEquals(0.0, none.getUAvalue());
    assertEquals(140.0, none.getOutStream(0).getTemperature("C"), 1e-9);

    HeatExchanger infinite = withApproach(hot, cold, 0.0);
    assertEquals(30.0, infinite.getOutStream(0).getTemperature("C"), 0.1);
    assertTrue(Double.isNaN(infinite.getUAvalue()));
    JsonObject json = JsonParser.parseString(infinite.toJson()).getAsJsonObject();
    assertFalse(json.has("UAvalue"));
  }

  @Test
  void streamWithoutFlowGivesNoHeat() {
    Stream hot = stream("nC10", 140.0, 10.0, 40000.0);
    Stream cold = stream("n-heptane", 30.0, 10.0, 50000.0);
    cold.setFlowRate(0.0, "kg/hr");
    cold.run();
    HeatExchanger exchanger = withApproach(hot, cold, 10.0);
    assertEquals(0.0, exchanger.getDuty());
    assertEquals(140.0, exchanger.getOutStream(0).getTemperature("C"), 1e-9);
  }

  /** The approach is unchanged when the exchanger is run again and when it was run with a given UA before. */
  @Test
  void resultDoesNotDependOnEarlierRuns() {
    Stream hot = stream("nC10", 140.0, 10.0, 40000.0);
    Stream cold = stream("n-heptane", 30.0, 10.0, 50000.0);
    HeatExchanger fresh = withApproach(hot, cold, 10.0);
    HeatExchanger reused = new HeatExchanger("E-100", hot, cold);
    reused.setUAvalue(20000.0);
    reused.run();
    reused.setDeltaT(10.0);
    reused.run();
    reused.run();
    assertEquals(fresh.getDuty(), reused.getDuty(), 1e-6 * fresh.getDuty());
    assertEquals(fresh.getUAvalue(), reused.getUAvalue(), 1e-6 * fresh.getUAvalue());
    assertEquals(area(fresh), area(reused), 1e-6 * area(fresh));
  }

  /**
   * Gets the area that the mechanical design calculates.
   *
   * @param exchanger calculated exchanger
   * @return area [m2]
   */
  private static double area(HeatExchanger exchanger) {
    exchanger.initMechanicalDesign();
    HeatExchangerMechanicalDesign design = exchanger.getMechanicalDesign();
    design.calcDesign();
    return design.getHeatTransferArea();
  }

  @Test
  void specifiedOutletTemperatureGivesUAAndArea() {
    HeatExchanger exchanger = new HeatExchanger("E-100", stream("nC10", 140.0, 10.0, 40000.0),
        stream("n-heptane", 30.0, 10.0, 50000.0));
    exchanger.setOutTemperature(40.0, "C");
    exchanger.run();
    double conductance = exchanger.getUAvalue();
    assertEquals(referenceUA(exchanger), conductance, 0.005 * conductance);
    // Both streams are liquid, so UA is close to heat divided by the LMTD of the ends.
    assertEquals(exchanger.getEndPointUA(), conductance, 0.05 * conductance);
    assertEquals(
        withApproach(stream("nC10", 140.0, 10.0, 40000.0), stream("n-heptane", 30.0, 10.0, 50000.0), 10.0).getUAvalue(),
        conductance, 0.001 * conductance);
    double area = area(exchanger);
    assertTrue(area > 50.0, "area " + area);
    exchanger.setOutTemperature(90.0, "C");
    exchanger.run();
    assertEquals(exchanger.getUAvalue() / conductance, area(exchanger) / area, 1e-6);
  }

  @Test
  void impossibleOutletTemperatureIsReported() {
    Stream hot = stream("nC10", 140.0, 10.0, 40000.0);
    Stream cold = stream("n-heptane", 30.0, 10.0, 50000.0);
    HeatExchanger exchanger = new HeatExchanger("E-100", hot, cold);
    ProcessSystem process = new ProcessSystem();
    process.add(hot);
    process.add(cold);
    process.add(exchanger);

    assertCrossReason(process, exchanger, 20.0, "below the cold inlet");
    assertCrossReason(process, exchanger, 150.0, "from the cold stream");
    exchanger.setOutTemperature(40.0, "C");
    process.run();
    assertTrue(ProcessValidator.temperatureCrossIssues(process).isEmpty());
    assertTrue(exchanger.getUAvalue() > 0.0);

    cold.setFlowRate(5000.0, "kg/hr");
    assertCrossReason(process, exchanger, 60.0, "above the hot inlet");
  }

  /**
   * Runs an impossible outlet temperature and checks the message, UA and the validator.
   *
   * @param process flowsheet
   * @param exchanger exchanger in the flowsheet
   * @param outletTemperature specified outlet of stream 0 [C]
   * @param expected part of the message
   */
  private static void assertCrossReason(ProcessSystem process, HeatExchanger exchanger, double outletTemperature,
      String expected) {
    exchanger.setOutTemperature(outletTemperature, "C");
    process.run();
    List<ProcessValidator.ValidationIssue> issues = ProcessValidator.temperatureCrossIssues(process);
    assertEquals(1, issues.size());
    assertEquals(ProcessValidator.Severity.ERROR, issues.get(0).severity);
    assertTrue(issues.get(0).message.contains(expected), issues.get(0).message);
    assertTrue(Double.isNaN(exchanger.getUAvalue()));
  }

  /** The ends look possible here, but the water would be about 12 K warmer than the propane inside. */
  @Test
  void crossInsideACondenserIsReported() {
    HeatExchanger exchanger = new HeatExchanger("E-100", stream("propane", 120.0, 20.0, 30000.0),
        stream("water", 20.0, 5.0, 45000.0));
    exchanger.setOutTemperature(28.7, "C");
    exchanger.run();
    assertTrue(exchanger.getInfeasibilityReason().contains("cross"), exchanger.getInfeasibilityReason());
    assertTrue(Double.isNaN(exchanger.getUAvalue()));
  }

  /**
   * A loop can start with equal inlet temperatures, where no approach is possible. Later passes must still find the
   * solution.
   *
   * @param startTemperature first estimate for the returned stream [C]
   */
  @ParameterizedTest
  @ValueSource(doubles = {60.0, 135.0, 140.0})
  void recycleLoopWithAnApproachConverges(double startTemperature) {
    Stream feed = stream("nC10", 140.0, 10.0, 40000.0);
    Stream returned = stream("nC10", startTemperature, 10.0, 40000.0);
    returned.setName("returned");
    HeatExchanger economiser = new HeatExchanger("economiser", feed, returned);
    economiser.setDeltaT(10.0);
    Cooler cooler = new Cooler("cooler", economiser.getOutStream(0));
    cooler.setOutTemperature(303.15);
    Recycle recycle = new Recycle("recycle");
    recycle.addStream(cooler.getOutletStream());
    recycle.setOutletStream(returned);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(returned);
    process.add(economiser);
    process.add(cooler);
    process.add(recycle);
    process.run();
    assertTrue(process.solved());
    assertTrue(ProcessValidator.temperatureCrossIssues(process).isEmpty());
    assertEquals(30.0, returned.getTemperature("C"), 0.1);
    assertEquals(10.0, economiser.getMinimumInternalTemperatureDifference(), 0.05);
  }

  @Test
  void pureWaterKeepsItsOutletsAndGetsUA() {
    Stream hot = new Stream("hot", new SystemWaterIF97(413.15, 10.0));
    Stream cold = new Stream("cold", new SystemWaterIF97(303.15, 10.0));
    hot.setFlowRate(40000.0, "kg/hr");
    cold.setFlowRate(50000.0, "kg/hr");
    hot.run();
    cold.run();
    HeatExchanger exchanger = withApproach(hot, cold, 10.0);
    assertEquals(40.0, exchanger.getOutStream(0).getTemperature("C"), 1e-6);
    assertEquals(110.4, exchanger.getOutStream(1).getTemperature("C"), 0.1);
    assertEquals(exchanger.getEndPointUA(), exchanger.getUAvalue(), 0.05 * exchanger.getUAvalue());
  }
}
