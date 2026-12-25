package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSeawater;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Tests the zone method that {@link HeatExchanger} uses when a stream changes phase. */
class HeatExchangerZoneMethodTest {

  /**
   * Creates a calculated SRK stream.
   *
   * @param name stream name
   * @param massFlow mass flow [kg/hr]
   * @param temperature temperature [C]
   * @param pressure pressure [bara]
   * @param composition component names and mole fractions, alternating
   * @return stream after a run
   */
  private static Stream stream(String name, double massFlow, double temperature, double pressure,
      Object... composition) {
    return stream(name, new SystemSrkEos(300.0, 10.0), massFlow, temperature, pressure, composition);
  }

  /**
   * Creates a calculated stream from an empty fluid.
   *
   * @param name stream name
   * @param fluid fluid without components
   * @param massFlow mass flow [kg/hr]
   * @param temperature temperature [C]
   * @param pressure pressure [bara]
   * @param composition component names and mole fractions, alternating
   * @return stream after a run
   */
  private static Stream stream(String name, SystemInterface fluid, double massFlow, double temperature, double pressure,
      Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], ((Number) composition[i + 1]).doubleValue());
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(massFlow, "kg/hr");
    stream.setTemperature(temperature, "C");
    stream.setPressure(pressure, "bara");
    stream.run();
    return stream;
  }

  /**
   * Creates and runs an exchanger.
   *
   * @param first stream on side 0
   * @param second stream on side 1
   * @param conductance UA [W/K]
   * @return exchanger after a run
   */
  private static HeatExchanger exchanger(Stream first, Stream second, double conductance) {
    HeatExchanger exchanger = new HeatExchanger("E-100", first, second);
    exchanger.setUAvalue(conductance);
    exchanger.run();
    return exchanger;
  }

  /**
   * Creates the superheated propane feed of the condenser.
   *
   * @return propane at 120 C and 20 bara
   */
  private static Stream hotPropane() {
    return stream("propane", 30000.0, 120.0, 20.0, "propane", 1.0);
  }

  /**
   * Creates the cooling water of the condenser.
   *
   * @return water at 20 C and 5 bara
   */
  private static Stream coolingWater() {
    return stream("water", 45000.0, 20.0, 5.0, "water", 1.0);
  }

  /**
   * Calculates the UA of a counter-current exchanger without the production zone code: equal heat steps with a PH flash
   * of both streams at every boundary.
   *
   * @param hot hot inlet stream
   * @param cold cold inlet stream
   * @param duty transferred heat [W]
   * @return UA [W/K], infinite when the streams cross
   */
  private static double referenceConductance(Stream hot, Stream cold, double duty) {
    int zones = 400;
    double coldOutlet = cold.getFluid().getEnthalpy() + duty;
    double sum = 0.0;
    double previous = Double.NaN;
    for (int i = 0; i <= zones; i++) {
      double heat = duty * i / zones;
      double difference = temperature(hot, hot.getFluid().getEnthalpy() - heat) - temperature(cold, coldOutlet - heat);
      if (difference <= 0.0) {
        return Double.POSITIVE_INFINITY;
      }
      if (i > 0) {
        double mean = Math.abs(difference - previous) < 1e-6 ? difference
            : (difference - previous) / Math.log(difference / previous);
        sum += duty / zones / mean;
      }
      previous = difference;
    }
    return sum;
  }

  /**
   * Flashes a stream at a given enthalpy.
   *
   * @param stream stream that gives fluid and pressure
   * @param enthalpy enthalpy [J/s]
   * @return temperature [K]
   */
  private static double temperature(Stream stream, double enthalpy) {
    SystemInterface fluid = stream.getFluid().clone();
    new ThermodynamicOperations(fluid).PHflash(enthalpy, 0);
    return fluid.getTemperature();
  }

  /**
   * Checks that both outlets carry the duty.
   *
   * @param exchanger exchanger after a run
   */
  private static void assertEnergyBalance(HeatExchanger exchanger) {
    double duty = Math.abs(exchanger.getDuty());
    for (int side = 0; side < 2; side++) {
      double change = exchanger.getOutStream(side).getFluid().getEnthalpy()
          - exchanger.getInStream(side).getFluid().getEnthalpy();
      assertEquals(duty, Math.abs(change), 1e-4 * duty, "side " + side);
    }
  }

  /**
   * Compares a propane condenser with a separate calculation in 50 zones from EvenSol/NeqSim-Colab#711.
   *
   * @param conductance UA [kW/K]
   * @param expected duty of the separate calculation [kW]
   */
  @ParameterizedTest
  @CsvSource({"50, 1883", "100, 2592", "200, 3158", "300, 3326", "1000, 3423"})
  void propaneCondenserAgreesWithSeparateZoneCalculation(double conductance, double expected) {
    HeatExchanger exchanger = exchanger(hotPropane(), coolingWater(), conductance * 1000.0);
    assertEquals(expected, Math.abs(exchanger.getDuty()) / 1000.0, 0.01 * expected);
    assertTrue(exchanger.isZoneMethodUsed());
    assertTrue(exchanger.solved());
    assertEnergyBalance(exchanger);
  }

  /**
   * Checks that a condenser of any size keeps the propane warmer than the water.
   *
   * @param conductance UA [kW/K]
   */
  @ParameterizedTest
  @ValueSource(doubles = {50.0, 200.0, 1000.0, 10000.0})
  void streamsDoNotCrossInsideTheCondenser(double conductance) {
    Stream hot = hotPropane();
    Stream cold = coolingWater();
    HeatExchanger exchanger = exchanger(hot, cold, conductance * 1000.0);
    double duty = Math.abs(exchanger.getDuty());
    for (int i = 0; i <= 50; i++) {
      double heat = duty * i / 50.0;
      double hotTemperature = temperature(hot, hot.getFluid().getEnthalpy() - heat);
      double coldTemperature = temperature(cold, cold.getFluid().getEnthalpy() + duty - heat);
      assertTrue(hotTemperature > coldTemperature - 0.03, "crossing at " + heat + " W");
    }
    assertTrue(exchanger.getMinimumInternalTemperatureDifference() > 0.0);
  }

  @Test
  void profileShowsThePinchAtTheDewPoint() {
    HeatExchanger exchanger = exchanger(hotPropane(), coolingWater(), 300.0e3);
    HeatExchangerTemperatureProfile profile = exchanger.getTemperatureProfile();
    assertEquals(300.0e3, profile.getUA(), 300.0);
    assertEquals(Math.abs(exchanger.getDuty()), profile.getDuty(), 1.0);
    assertEquals(56.57, profile.getHotTemperature()[profile.getHotTemperature().length - 1] - 273.15, 0.05);
    assertEquals(exchanger.getOutTemperature(1), profile.getColdTemperature()[0], 0.05);
    // The closest point lies inside, where condensation starts, not at an end.
    assertEquals(1.32, profile.getMinimumTemperatureDifference(), 0.05);
    assertTrue(profile.getMinimumTemperatureDifferencePosition() > 0.2);
    assertTrue(profile.getMinimumTemperatureDifferencePosition() < 0.5);
    assertEquals(profile.getHeat().length, profile.getColdTemperature().length);

    JsonObject json = JsonParser.parseString(exchanger.toJson()).getAsJsonObject();
    assertEquals(1.32, json.get("minimumInternalTemperatureDifference").getAsDouble(), 0.05);
  }

  @Test
  void otherPhaseChangesGiveTheRequestedConductance() {
    Stream[][] cases = {
        {stream("rich gas", 100000.0, 60.0, 50.0, "methane", 0.6, "ethane", 0.1, "propane", 0.18, "n-butane", 0.12),
            stream("cold gas", 100000.0, -20.0, 60.0, "methane", 1.0)},
        {stream("warm water", 30000.0, 70.0, 5.0, "water", 1.0),
            stream("wet gas", 100000.0, 10.0, 50.0, "methane", 0.6, "ethane", 0.1, "propane", 0.18, "n-butane", 0.12)},
        {stream("steam", 8000.0, 160.0, 3.0, "water", 1.0), stream("water", 100000.0, 20.0, 5.0, "water", 1.0)},
        {stream("warm water", 200000.0, 30.0, 5.0, "water", 1.0),
            stream("propane", 20000.0, -10.0, 4.0, "propane", 1.0)}};
    for (Stream[] inlets : cases) {
      HeatExchanger exchanger = exchanger(inlets[0], inlets[1], 60.0e3);
      double reference = referenceConductance(inlets[0], inlets[1], Math.abs(exchanger.getDuty()));
      assertEquals(60.0e3, reference, 600.0, inlets[0].getName());
      assertTrue(exchanger.isZoneMethodUsed(), inlets[0].getName());
      assertEnergyBalance(exchanger);
    }
  }

  @Test
  void inletOrderDoesNotChangeTheDuty() {
    HeatExchanger hotFirst = exchanger(hotPropane(), coolingWater(), 200.0e3);
    HeatExchanger coldFirst = exchanger(coolingWater(), hotPropane(), 200.0e3);
    assertEquals(Math.abs(hotFirst.getDuty()), Math.abs(coldFirst.getDuty()), 100.0);
    assertEquals(hotFirst.getOutTemperature(0), coldFirst.getOutTemperature(1), 0.01);
  }

  @Test
  void parallelFlowKeepsTheColdOutletBelowTheHotOutlet() {
    HeatExchanger exchanger = new HeatExchanger("E-100", hotPropane(), coolingWater());
    exchanger.setFlowArrangement("concentric tube paralellflow");
    exchanger.setUAvalue(1.0e6);
    exchanger.run();
    assertTrue(exchanger.isZoneMethodUsed());
    // UA is so large that both streams leave at almost the same temperature.
    assertTrue(exchanger.getOutTemperature(0) > exchanger.getOutTemperature(1) - 0.01);
    assertEnergyBalance(exchanger);
    HeatExchanger counterCurrent = exchanger(hotPropane(), coolingWater(), 1.0e6);
    assertTrue(Math.abs(exchanger.getDuty()) < Math.abs(counterCurrent.getDuty()));
  }

  @Test
  void singlePhaseExchangerKeepsTheTextbookFormula() {
    Stream hot = stream("hot", 50000.0, 80.0, 5.0, "water", 1.0);
    Stream cold = stream("cold", 100000.0, 20.0, 5.0, "water", 1.0);
    HeatExchanger exchanger = exchanger(hot, cold, 100.0e3);
    assertFalse(exchanger.isZoneMethodUsed());
    double hotRate = hot.getFluid().getCp();
    double coldRate = cold.getFluid().getCp();
    double ratio = hotRate / coldRate;
    double decay = Math.exp(-100.0e3 / hotRate * (1.0 - ratio));
    double expected = (1.0 - decay) / (1.0 - ratio * decay) * hotRate * 60.0;
    assertEquals(expected, Math.abs(exchanger.getDuty()), 0.01 * expected);
    // The duty before the zone method was added.
    assertEquals(2766.6e3, Math.abs(exchanger.getDuty()), 100.0);
    // The profile is still available on request and agrees with the UA.
    assertEquals(100.0e3, exchanger.getTemperatureProfile().getUA(), 500.0);
    JsonObject json = JsonParser.parseString(exchanger.toJson()).getAsJsonObject();
    assertFalse(json.has("minimumInternalTemperatureDifference"));
  }

  @Test
  void aNewRunReplacesTheProfile() {
    Stream hot = hotPropane();
    HeatExchanger exchanger = exchanger(hot, coolingWater(), 100.0e3);
    assertTrue(exchanger.isZoneMethodUsed());
    hot.setTemperature(15.0, "C");
    hot.run();
    exchanger.run();
    assertFalse(exchanger.isZoneMethodUsed());
    assertEnergyBalance(exchanger);
  }

  @Test
  void specifiedOutletShowsATemperatureCross() {
    HeatExchanger exchanger = new HeatExchanger("E-100", hotPropane(), coolingWater());
    exchanger.setOutTemperature(28.7, "C");
    exchanger.run();
    assertFalse(exchanger.isZoneMethodUsed());
    assertEquals(-12.6, exchanger.getMinimumInternalTemperatureDifference(), 1.0);
    assertEquals(Double.POSITIVE_INFINITY, exchanger.getTemperatureProfile().getUA());
  }

  @Test
  void edgeCasesGiveNoProfile() {
    HeatExchanger notRun = new HeatExchanger("E-100", hotPropane(), coolingWater());
    assertNull(notRun.getTemperatureProfile());
    assertTrue(Double.isNaN(notRun.getMinimumInternalTemperatureDifference()));

    HeatExchanger withoutArea = exchanger(hotPropane(), coolingWater(), 0.0);
    assertEquals(0.0, withoutArea.getDuty(), 1e-6);
    assertNull(withoutArea.getTemperatureProfile());
  }

  @Test
  void seawaterCooledCondenserIsSupported() {
    Stream seawater = new Stream("seawater", new SystemSeawater(283.15, 5.0, 35.0));
    seawater.setFlowRate(200000.0, "kg/hr");
    seawater.run();
    HeatExchanger exchanger = exchanger(hotPropane(), seawater, 100.0e3);
    assertTrue(exchanger.isZoneMethodUsed());
    assertTrue(exchanger.solved());
    assertTrue(exchanger.getMinimumInternalTemperatureDifference() > 0.0);
    assertEnergyBalance(exchanger);
    assertNotNull(exchanger.copy().getTemperatureProfile());
  }

  @Test
  void failedHeatCurveIsReportedAsUnsolved() {
    Stream hot = stream("propane", new FluidWithFailingCurve(), 30000.0, 120.0, 20.0, "propane", 1.0);
    HeatExchanger exchanger = exchanger(hot, coolingWater(), 100.0e3);
    assertFalse(exchanger.solved());
    assertFalse(exchanger.isZoneMethodUsed());
    // The former estimate is kept, and the energy balance still closes.
    assertEquals(3331.9e3, Math.abs(exchanger.getDuty()), 5.0e3);
    assertEnergyBalance(exchanger);
  }

  /** Fluid that fails only when the heat curve sets a temperature. */
  private static final class FluidWithFailingCurve extends SystemSrkEos {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /** Creates an empty fluid at 300 K and 10 bara. */
    FluidWithFailingCurve() {
      super(300.0, 10.0);
    }

    /** {@inheritDoc} */
    @Override
    public void setTemperature(double newTemperature) {
      boolean fromCurve = StackWalker.getInstance()
          .walk(frames -> frames.anyMatch(frame -> frame.getClassName().contains("StreamHeatCurve")));
      if (fromCurve) {
        throw new IllegalArgumentException("Test failure");
      }
      super.setTemperature(newTemperature);
    }
  }
}
