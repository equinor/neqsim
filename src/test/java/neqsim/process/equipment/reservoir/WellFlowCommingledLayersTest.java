package neqsim.process.equipment.reservoir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests of the rate, composition, temperature and pressure basis of a commingled {@link WellFlow}.
 *
 * <p>
 * The two layers are invented: an upper lean gas at 250 bara and a lower rich gas at 230 bara. At a bottom-hole
 * pressure of 200 bara and with indices of 2 and 3, the squared-pressure law gives 45,000 and 38,700, so the lean gas
 * is 45/83.7 of the well stream.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class WellFlowCommingledLayersTest {
  /** Index of the upper layer, MSm3/day/bar2. */
  private static final double UPPER_INDEX = 2.0e-5;
  /** Index of the lower layer, MSm3/day/bar2. */
  private static final double LOWER_INDEX = 3.0e-5;
  /** Rate of the upper layer at 200 bara, MSm3/day. */
  private static final double UPPER_RATE = 0.450;
  /** Rate of the lower layer at 200 bara, MSm3/day. */
  private static final double LOWER_RATE = 0.387;

  /**
   * Create a stream from names and mole fractions.
   *
   * @param name stream name
   * @param temperatureC temperature in Celsius
   * @param pressure pressure in bara
   * @param components component names
   * @param fractions mole fractions in the same order
   * @return flashed stream with a rate of 1 MSm3/day
   */
  private static Stream gas(String name, double temperatureC, double pressure, String[] components,
      double... fractions) {
    SystemInterface fluid = new SystemSrkEos(273.15 + temperatureC, pressure);
    for (int i = 0; i < components.length; i++) {
      fluid.addComponent(components[i], fractions[i]);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(1.0, "MSm3/day");
    stream.run();
    return stream;
  }

  /**
   * Create the lean gas of the upper layer.
   *
   * @param temperatureC temperature in Celsius
   * @return stream at 250 bara
   */
  private static Stream leanGas(double temperatureC) {
    return gas("lean", temperatureC, 250.0, new String[] {"methane", "ethane"}, 0.98, 0.02);
  }

  /**
   * Create the rich gas of the lower layer, with two components that the lean gas does not have.
   *
   * @param temperatureC temperature in Celsius
   * @return stream at 230 bara
   */
  private static Stream richGas(double temperatureC) {
    return gas("rich", temperatureC, 230.0, new String[] {"methane", "ethane", "propane", "n-butane"}, 0.70, 0.12, 0.10,
        0.08);
  }

  /**
   * Create the two-layer producer without a bottom-hole pressure.
   *
   * @param upperTemperatureC temperature of the upper layer in Celsius
   * @param lowerTemperatureC temperature of the lower layer in Celsius
   * @return producer that is not run
   */
  private static WellFlow producer(double upperTemperatureC, double lowerTemperatureC) {
    WellFlow well = new WellFlow("producer");
    well.setInletStream(leanGas(upperTemperatureC));
    well.addLayer("upper", leanGas(upperTemperatureC), 250.0, UPPER_INDEX);
    well.addLayer("lower", richGas(lowerTemperatureC), 230.0, LOWER_INDEX);
    return well;
  }

  /**
   * Get the overall mole fraction of a component in the outlet.
   *
   * @param well solved well
   * @param component component name
   * @return overall mole fraction
   */
  private static double outletFraction(WellFlow well, String component) {
    return well.getOutletStream().getFluid().getComponent(component).getz();
  }

  /** The outlet rate is the sum of the layer rates, and every rate unit describes the same flow. */
  @Test
  void layerRatesAddUpToTheOutletInEveryUnit() {
    WellFlow well = producer(90.0, 90.0);
    well.setOutletPressure(200.0, "bara");
    well.run();

    assertArrayEquals(new double[] {UPPER_RATE, LOWER_RATE}, well.getLayerFlowRates("MSm3/day"), 1.0e-12);
    assertArrayEquals(new double[] {UPPER_RATE * 1.0e6, LOWER_RATE * 1.0e6}, well.getLayerFlowRates("Sm3/day"), 1.0e-6);
    for (String unit : new String[] {"MSm3/day", "Sm3/day", "Sm3/hr", "kmol/hr", "mole/sec", "kg/hr", "kg/sec"}) {
      double[] rates = well.getLayerFlowRates(unit);
      double outlet = well.getOutletStream().getFlowRate(unit);
      assertEquals(outlet, rates[0] + rates[1], 1.0e-6 * outlet, unit);
    }
    assertEquals(well.calculateInflowRate(200.0, "bara"), well.getOutletStream().getFlowRate("Sm3/day"), 1.0e-3);
    assertArrayEquals(well.getLayerFlowRates("kg/sec"), well.getLayerFlowRates("kg/s"), 0.0);
  }

  /** The outlet has the components of all flowing layers in proportion to their rates. */
  @Test
  void outletIsTheMixtureOfTheLayers() {
    WellFlow well = producer(90.0, 90.0);
    well.setOutletPressure(200.0, "bara");
    well.run();

    double lean = UPPER_RATE / (UPPER_RATE + LOWER_RATE);
    double rich = 1.0 - lean;
    assertEquals(0.8505, outletFraction(well, "methane"), 1.0e-4);
    assertEquals(0.98 * lean + 0.70 * rich, outletFraction(well, "methane"), 1.0e-9);
    assertEquals(0.02 * lean + 0.12 * rich, outletFraction(well, "ethane"), 1.0e-9);
    assertEquals(0.10 * rich, outletFraction(well, "propane"), 1.0e-9);
    assertEquals(0.08 * rich, outletFraction(well, "n-butane"), 1.0e-9);
    assertEquals(200.0, well.getOutletStream().getPressure("bara"), 1.0e-9);
    // The layers have the same temperature, so only a small heat of mixing remains.
    assertEquals(90.0, well.getOutletStream().getTemperature("C"), 3.0);
  }

  /** The layer order does not change the well stream, and a second run gives the same answer. */
  @Test
  void outletDoesNotDependOnLayerOrderOrEarlierRuns() {
    WellFlow well = producer(70.0, 110.0);
    well.setOutletPressure(200.0, "bara");
    well.run();
    WellFlow reversed = new WellFlow("reversed");
    reversed.setInletStream(leanGas(70.0));
    reversed.addLayer("lower", richGas(110.0), 230.0, LOWER_INDEX);
    reversed.addLayer("upper", leanGas(70.0), 250.0, UPPER_INDEX);
    reversed.setOutletPressure(200.0, "bara");
    reversed.run();
    double temperature = well.getOutletStream().getTemperature("C");
    assertEquals(temperature, reversed.getOutletStream().getTemperature("C"), 1.0e-4);
    assertEquals(outletFraction(well, "propane"), outletFraction(reversed, "propane"), 1.0e-12);
    well.run();
    assertEquals(temperature, well.getOutletStream().getTemperature("C"), 1.0e-6);
    assertEquals(UPPER_RATE + LOWER_RATE, well.getOutletStream().getFlowRate("MSm3/day"), 1.0e-9);
  }

  /** Layers with different temperatures keep their energy when they mix. */
  @Test
  void mixingConservesEnthalpy() {
    WellFlow well = producer(70.0, 110.0);
    well.setOutletPressure(200.0, "bara");
    well.run();

    double layerEnthalpy = 0.0;
    Stream[] layers = {leanGas(70.0), richGas(110.0)};
    double[] rates = {UPPER_RATE, LOWER_RATE};
    for (int i = 0; i < layers.length; i++) {
      layers[i].setPressure(200.0, "bara");
      layers[i].setFlowRate(rates[i], "MSm3/day");
      layers[i].run();
      layers[i].getFluid().init(3);
      layerEnthalpy += layers[i].getFluid().getEnthalpy();
    }
    SystemInterface outlet = well.getOutletStream().getFluid();
    outlet.init(3);
    double oneKelvin = outlet.getCp();
    assertEquals(layerEnthalpy, outlet.getEnthalpy(), 0.01 * oneKelvin);
    double temperature = well.getOutletStream().getTemperature("C");
    assertTrue(temperature > 70.0 && temperature < 110.0, "Mixed temperature " + temperature);
  }

  /** A layer below the bottom-hole pressure gives neither rate nor components, also when it is the first layer. */
  @Test
  void closedLayerDoesNotReachTheWellbore() {
    WellFlow well = new WellFlow("producer");
    well.setInletStream(leanGas(90.0));
    well.addLayer("lower", richGas(90.0), 230.0, LOWER_INDEX);
    well.addLayer("upper", leanGas(90.0), 250.0, UPPER_INDEX);
    well.setOutletPressure(240.0, "bara");
    well.run();
    assertArrayEquals(new double[] {0.0, UPPER_INDEX * (250.0 * 250.0 - 240.0 * 240.0)},
        well.getLayerFlowRates("MSm3/day"), 1.0e-12);
    assertEquals(0.98, outletFraction(well, "methane"), 1.0e-9);
    assertFalse(well.getOutletStream().getFluid().hasComponent("propane"));

    well.setOutletPressure(260.0, "bara");
    well.run();
    assertArrayEquals(new double[] {0.0, 0.0}, well.getLayerFlowRates("MSm3/day"), 0.0);
    assertEquals(0.0, well.getOutletStream().getFlowRate("MSm3/day"), 1.0e-12);
  }

  /** Every way to give the bottom-hole pressure leads to the same rates. */
  @Test
  void pressureOverloadsAndUnitsAgree() {
    for (double pressure : new double[] {200.0, 150.0, 100.0}) {
      WellFlow withUnit = producer(90.0, 90.0);
      withUnit.setOutletPressure(pressure, "bara");
      withUnit.run();
      WellFlow withoutUnit = producer(90.0, 90.0);
      withoutUnit.setOutletPressure(pressure);
      withoutUnit.run();
      WellFlow megapascal = producer(90.0, 90.0);
      megapascal.setOutletPressure(pressure / 10.0, "MPa");
      megapascal.run();
      double[] expected = {UPPER_INDEX * (250.0 * 250.0 - pressure * pressure),
          LOWER_INDEX * (230.0 * 230.0 - pressure * pressure)};
      assertArrayEquals(expected, withUnit.getLayerFlowRates("MSm3/day"), 1.0e-12);
      assertArrayEquals(expected, withoutUnit.getLayerFlowRates("MSm3/day"), 1.0e-12);
      assertArrayEquals(expected, megapascal.getLayerFlowRates("MSm3/day"), 1.0e-9);
      assertEquals(pressure, withoutUnit.getOutletStream().getPressure("bara"), 1.0e-9);
      assertEquals(pressure, megapascal.getOutletStream().getPressure("bara"), 1.0e-9);
    }
  }

  /** The setter without unit also works for a single-layer well, and before the inlet stream is connected. */
  @Test
  void singleLayerWellUsesPressureWithoutUnit() {
    WellFlow well = new WellFlow("single");
    well.setOutletPressure(200.0);
    well.setInletStream(leanGas(90.0));
    well.setWellProductionIndex(UPPER_INDEX);
    well.solveFlowFromOutletPressure(true);
    well.run();
    assertEquals(UPPER_RATE, well.getOutletStream().getFlowRate("MSm3/day"), 1.0e-9);
    assertEquals(200.0, well.getOutletStream().getPressure("bara"), 1.0e-9);
  }

  /** An injector sends the injected fluid to the zones, not the fluid that is already in the first zone. */
  @Test
  void injectorOutletHasTheInjectedFluid() {
    WellFlow well = new WellFlow("injector");
    Stream injected = leanGas(40.0);
    well.setInletStream(injected);
    well.addInjectionZone("target", richGas(90.0), 100.0, UPPER_INDEX, 160.0);
    well.addInjectionZone("thief", richGas(90.0), 110.0, LOWER_INDEX, 140.0);
    well.setTargetZone("target");
    well.setOutletPressure(15.0, "MPa");
    well.run();

    double target = UPPER_INDEX * (150.0 * 150.0 - 100.0 * 100.0);
    double thief = LOWER_INDEX * (150.0 * 150.0 - 110.0 * 110.0);
    assertArrayEquals(new double[] {target, thief}, well.getLayerFlowRates("MSm3/day"), 1.0e-9);
    assertEquals(target + thief, well.getOutletStream().getFlowRate("MSm3/day"), 1.0e-9);
    assertEquals(0.98, outletFraction(well, "methane"), 1.0e-9);
    assertFalse(well.getOutletStream().getFluid().hasComponent("propane"));
    assertEquals(40.0, well.getOutletStream().getTemperature("C"), 1.0e-6);
    assertEquals(thief, well.getOutOfZoneRate("MSm3/day"), 1.0e-9);
    assertEquals(thief * 1.0e6, well.getOutOfZoneRate("Sm3/day"), 1.0e-3);
    double outletMass = well.getOutletStream().getFlowRate("kg/hr");
    assertEquals(outletMass * thief / (target + thief), well.getOutOfZoneRate("kg/hr"), 1.0e-6 * outletMass);
    // The fracture limits are in bara, so 15 MPa is above 140 bara and below 160 bara.
    assertArrayEquals(new boolean[] {false, true}, well.getZoneFractureRisk());
  }

  /** Missing or impossible inputs stop with a message that names the well or the layer. */
  @Test
  void rejectsMissingAndImpossibleInputs() {
    WellFlow withoutInlet = new WellFlow("no inlet");
    withoutInlet.addLayer("upper", leanGas(90.0), 250.0, UPPER_INDEX);
    withoutInlet.setOutletPressure(200.0);
    IllegalStateException missingInlet = assertThrows(IllegalStateException.class, withoutInlet::run);
    assertTrue(missingInlet.getMessage().contains("inlet stream"), missingInlet.getMessage());

    WellFlow well = producer(90.0, 90.0);
    well.setOutletPressure(0.0, "bara");
    assertThrows(IllegalArgumentException.class, well::run);
    well.setOutletPressure(Double.NaN, "bara");
    assertThrows(IllegalArgumentException.class, well::run);
    well.setOutletPressure(200.0, "bara");
    well.getLayer(1).productivityIndex = Double.NaN;
    IllegalArgumentException badIndex = assertThrows(IllegalArgumentException.class, well::run);
    assertTrue(badIndex.getMessage().contains("lower"), badIndex.getMessage());
  }

  /** Units that need a density at flowing conditions are refused instead of answered with a number. */
  @Test
  void rejectsUnitsWithoutDefinedConversion() {
    WellFlow well = producer(90.0, 90.0);
    well.setOutletPressure(200.0, "bara");
    well.run();
    for (String unit : new String[] {"m3/hr", "Am3/hr", "bbl/day", "idSm3/hr", "kg/year", "", null}) {
      assertThrows(IllegalArgumentException.class, () -> well.getLayerFlowRates(unit), unit);
      assertThrows(IllegalArgumentException.class, () -> well.getOutOfZoneRate(unit), unit);
    }
  }

  /** Runs the commingled example of docs/simulation/well_simulation_guide.md. */
  @Test
  void wellSimulationGuideExampleRuns() {
    SystemInterface layer1Fluid = new SystemSrkEos(273.15 + 80.0, 200.0);
    layer1Fluid.addComponent("methane", 0.90);
    layer1Fluid.addComponent("ethane", 0.07);
    layer1Fluid.addComponent("propane", 0.03);
    layer1Fluid.setMixingRule("classic");
    Stream layer1Stream = new Stream("layer1", layer1Fluid);
    layer1Stream.run();

    SystemInterface layer2Fluid = new SystemSrkEos(273.15 + 95.0, 220.0);
    layer2Fluid.addComponent("methane", 0.85);
    layer2Fluid.addComponent("ethane", 0.10);
    layer2Fluid.addComponent("propane", 0.05);
    layer2Fluid.setMixingRule("classic");
    Stream layer2Stream = new Stream("layer2", layer2Fluid);
    layer2Stream.run();

    WellFlow well = new WellFlow("commingled_well");
    well.setInletStream(layer1Stream);
    well.addLayer("Upper Sand", layer1Stream, 200.0, 1.0e-6);
    well.addLayer("Lower Sand", layer2Stream, 220.0, 1.5e-6);
    well.setOutletPressure(150.0, "bara");
    well.run();

    double[] layerRates = well.getLayerFlowRates("MSm3/day");
    assertEquals(0.01750, layerRates[0], 1.0e-9);
    assertEquals(0.03885, layerRates[1], 1.0e-9);
    assertEquals(0.05635, well.getOutletStream().getFlowRate("MSm3/day"), 1.0e-9);
  }

  /** Runs the injection example of docs/process/out_of_zone_injection.md. */
  @Test
  void outOfZoneInjectionGuideExampleRuns() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 80.0, 250.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    Stream injStream = new Stream("inj", fluid);
    injStream.setFlowRate(5000.0, "kg/hr");
    injStream.run();
    WellFlow well = new WellFlow("INJ-1");
    well.setInletStream(injStream);
    well.setFlowMode(WellFlow.FlowMode.INJECTION);
    well.addInjectionZone("Target Sand", injStream, 250.0, 1e-3, 350.0);
    well.addInjectionZone("Thief Zone", injStream, 230.0, 2e-3, 300.0);
    well.setTargetZone("Target Sand");
    well.setOutletPressure(280.0, "bara");
    well.run();

    double target = 1.0e-3 * (280.0 * 280.0 - 250.0 * 250.0);
    double thief = 2.0e-3 * (280.0 * 280.0 - 230.0 * 230.0);
    assertEquals(target / (target + thief), well.getInjectionEfficiency(), 1.0e-12);
    double outletMass = well.getOutletStream().getFlowRate("kg/hr");
    assertEquals(outletMass * (1.0 - well.getInjectionEfficiency()), well.getOutOfZoneRate("kg/hr"),
        1.0e-6 * outletMass);
  }

  /** An injector solves its rate from the pressure, so a supply stream without flow is no obstacle. */
  @Test
  void injectorAcceptsAnInletWithoutFlow() {
    Stream injected = leanGas(40.0);
    injected.setFlowRate(0.0, "MSm3/day");
    WellFlow well = new WellFlow("injector");
    well.setInletStream(injected);
    well.addInjectionZone("target", leanGas(90.0), 100.0, UPPER_INDEX, 160.0);
    well.setOutletPressure(150.0, "bara");
    well.run();
    assertEquals(UPPER_INDEX * (150.0 * 150.0 - 100.0 * 100.0), well.getOutletStream().getFlowRate("MSm3/day"), 1.0e-9);
    assertEquals(0.98, outletFraction(well, "methane"), 1.0e-9);
  }
}
