package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.TransientWellbore.TransientSnapshot;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemGERG2008Eos;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests of the pressure, the starting temperature and the handling of failures in {@link TransientWellbore}. All data
 * are synthetic.
 *
 * @author neqsim
 * @version 1.0
 */
class TransientWellboreTest {
  /** Well depth in meters. */
  private static final double DEPTH = 2000.0;
  /** Formation temperature at the top in Kelvin. */
  private static final double TOP_TEMPERATURE = 278.15;
  /** Formation temperature at the bottom in Kelvin. */
  private static final double BOTTOM_TEMPERATURE = 348.15;

  /** Fluid that stops with an error above 100 bara, to test a failed flash. */
  private static class FailingFluid extends SystemSrkEos {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /** Creates the fluid at 5 °C and 85 bara. */
    FailingFluid() {
      super(278.15, 85.0);
      addComponent("CO2", 1.0);
      setMixingRule(2);
    }

    /** {@inheritDoc} */
    @Override
    public double getDensity(String unit) {
      if (getPressure() > 100.0) {
        throw new IllegalStateException("no density above 100 bara");
      }
      return super.getDensity(unit);
    }
  }

  /**
   * Creates pure CO2 with GERG-2008.
   *
   * @return the fluid at 5.2 °C and 85 bara
   */
  private static SystemInterface pureCo2() {
    SystemInterface fluid = new SystemGERG2008Eos(273.15 + 5.2, 85.0);
    fluid.addComponent("CO2", 1.0);
    return fluid;
  }

  /**
   * Creates CO2 with light gases with SRK.
   *
   * @return the fluid at 5.2 °C and 85 bara
   */
  private static SystemInterface co2WithLightGases() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 5.2, 85.0);
    fluid.addComponent("CO2", 0.97);
    fluid.addComponent("hydrogen", 0.01);
    fluid.addComponent("nitrogen", 0.015);
    fluid.addComponent("methane", 0.005);
    fluid.setMixingRule(2);
    return fluid;
  }

  /**
   * Creates the well of the issue report.
   *
   * @param fluid the injected fluid
   * @return a well of 2000 m with 20 segments and a cooling time constant of 5 hours
   */
  private static TransientWellbore createWell(SystemInterface fluid) {
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(47.5, "kg/sec");
    feed.run();
    TransientWellbore well = new TransientWellbore("well", feed);
    well.setWellDepth(DEPTH);
    well.setFormationTemperature(TOP_TEMPERATURE, BOTTOM_TEMPERATURE);
    well.setShutdownCoolingRate(5.0);
    well.setNumberOfSegments(20);
    return well;
  }

  /**
   * Gets the last value of an array.
   *
   * @param values the values from the top of the well to the bottom
   * @return the value at the bottom
   */
  private static double bottom(double[] values) {
    return values[values.length - 1];
  }

  /**
   * Integrates a static column with many equal steps and the density in the middle of each step. This is a different
   * method than the one in the class.
   *
   * @param fluid the fluid
   * @param snapshot the snapshot with the wellhead pressure and the temperatures
   * @return the pressure at the bottom in bara
   */
  private static double integrateFineColumn(SystemInterface fluid, TransientSnapshot snapshot) {
    int steps = 400;
    double height = DEPTH / steps;
    double pressure = snapshot.pressures[0];
    int segments = snapshot.depths.length - 1;
    for (int i = 0; i < steps; i++) {
      double position = (i + 0.5) / steps * segments;
      int above = (int) position;
      double temperature = snapshot.temperatures[above]
          + (position - above) * (snapshot.temperatures[above + 1] - snapshot.temperatures[above]);
      double middle = pressure + 0.5 * columnWeight(fluid, temperature, pressure, height);
      pressure += columnWeight(fluid, temperature, middle, height);
    }
    return pressure;
  }

  /**
   * Calculates the weight of a short column.
   *
   * @param fluid the fluid
   * @param temperature the temperature in Kelvin
   * @param pressure the pressure in bara
   * @param height the height in meters
   * @return the weight in bar
   */
  private static double columnWeight(SystemInterface fluid, double temperature, double pressure, double height) {
    SystemInterface point = fluid.clone();
    point.setTemperature(temperature);
    point.setPressure(pressure);
    new ThermodynamicOperations(point).TPflash();
    point.initProperties();
    return point.getDensity("kg/m3") * ThermodynamicConstantsInterface.gravity * height / 1.0e5;
  }

  /** The weight of the liquid must disappear when the wellhead is depressurized and the CO2 becomes gas. */
  @Test
  void bottomHolePressureFollowsTheLocalDensityDuringDepressurization() {
    TransientWellbore well = createWell(pureCo2());
    well.setDepressurizationRate(10.0);
    well.runShutdownSimulation(8.0, 1.0);

    List<TransientSnapshot> snapshots = well.getSnapshots();
    assertEquals(9, snapshots.size());
    for (int hour : new int[] {0, 4, 8}) {
      TransientSnapshot snapshot = snapshots.get(hour);
      assertEquals(85.0 - 10.0 * hour, snapshot.pressures[0], 1e-9);
      assertEquals(integrateFineColumn(pureCo2(), snapshot), bottom(snapshot.pressures), 0.15);
    }
    // The inlet density at all depths gave 188.8 bara here.
    TransientSnapshot gasFilled = snapshots.get(8);
    assertEquals(7.07, bottom(gasFilled.pressures), 0.05);
    assertTrue(gasFilled.densities[0] < 20.0, "gas at the top: " + gasFilled.densities[0]);
    assertEquals(1.0, gasFilled.gasFraction[0], 1e-12);
    assertFalse(well.hasFailedFlashes());
  }

  /** The column also gets lighter when it only warms up. */
  @Test
  void warmingReducesTheBottomHolePressureAtConstantWellheadPressure() {
    TransientWellbore well = createWell(pureCo2());
    well.runShutdownSimulation(48.0, 24.0);
    TransientSnapshot last = well.getSnapshots().get(2);
    assertEquals(85.0, last.pressures[0], 1e-9);
    assertEquals(244.4, bottom(last.pressures), 0.3);
  }

  /** A boiling mixture has the largest changes of density. The answer must not depend on the segments. */
  @Test
  void resultDoesNotDependOnTheNumberOfSegments() {
    double[] pressures = new double[3];
    int[] segments = {1, 20, 100};
    for (int i = 0; i < segments.length; i++) {
      TransientWellbore well = createWell(co2WithLightGases());
      well.setNumberOfSegments(segments[i]);
      well.setDepressurizationRate(10.0);
      well.runShutdownSimulation(4.0, 4.0);
      TransientSnapshot last = well.getSnapshots().get(1);
      pressures[i] = bottom(last.pressures);
      if (segments[i] == 20) {
        assertEquals(integrateFineColumn(co2WithLightGases(), last), pressures[i], 0.15);
        double hydrogen = well.getMaxGasPhaseConcentration("hydrogen");
        assertTrue(hydrogen > 0.012, "more hydrogen in the gas than the 0.01 in the feed: " + hydrogen);
      }
    }
    assertEquals(pressures[2], pressures[0], 0.15);
    assertEquals(pressures[2], pressures[1], 0.15);
  }

  /** A temperature profile of the flowing well replaces the default guess, and the well then warms from there. */
  @Test
  void startsFromAGivenTemperatureProfile() {
    TransientWellbore well = createWell(pureCo2());
    well.runShutdownSimulation(0.0, 1.0);
    double pressureWithDefault = bottom(well.getSnapshots().get(0).pressures);
    assertEquals(278.35 + 35.0, bottom(well.getSnapshots().get(0).temperatures), 1e-9);

    well.setInitialTemperatureProfile(new double[] {500.0, 1500.0}, new double[] {280.0, 296.0});
    well.runShutdownSimulation(5.0, 5.0);
    double[] start = well.getSnapshots().get(0).temperatures;
    assertEquals(280.0, start[0], 1e-9);
    assertEquals(288.0, start[10], 1e-9);
    assertEquals(296.0, start[20], 1e-9);
    assertTrue(bottom(well.getSnapshots().get(0).pressures) > pressureWithDefault + 3.0, "cold CO2 is heavier");
    double expected = BOTTOM_TEMPERATURE + (296.0 - BOTTOM_TEMPERATURE) * Math.exp(-1.0);
    assertEquals(expected, bottom(well.getSnapshots().get(1).temperatures), 1e-9);

    well.setInitialTemperatureProfile(null, null);
    well.runShutdownSimulation(0.0, 1.0);
    assertEquals(pressureWithDefault, bottom(well.getSnapshots().get(0).pressures), 1e-9);
  }

  /** A failed flash must not look like safe single-phase liquid. */
  @Test
  void failedFlashIsMarkedAndNotReportedAsLiquid() {
    TransientWellbore well = createWell(new FailingFluid());
    well.setDepressurizationRate(80.0);
    well.runShutdownSimulation(1.0, 1.0);

    TransientSnapshot failed = well.getSnapshots().get(0);
    assertTrue(well.hasFailedFlashes());
    assertTrue(failed.hasFailedFlash());
    assertFalse(failed.flashFailed[0]);
    assertEquals(1, failed.numberOfPhases[0]);
    assertTrue(failed.flashFailed[20]);
    assertEquals(0, failed.numberOfPhases[20]);
    assertTrue(Double.isNaN(failed.gasFraction[20]));
    assertTrue(Double.isNaN(failed.pressures[20]));
    assertTrue(Double.isNaN(failed.densities[20]));

    // The gas-filled well one hour later stays below 100 bara, so it is not affected.
    assertFalse(well.getSnapshots().get(1).hasFailedFlash());
  }

  /** The wellhead pressure stops at 1 bara, and the outlet stream has the last wellhead state. */
  @Test
  void depressurizationStopsAtOneBara() {
    TransientWellbore well = createWell(co2WithLightGases());
    well.setDepressurizationRate(10.0);
    well.run();
    assertEquals(25, well.getSnapshots().size());
    assertEquals(1.0, well.getSnapshots().get(24).pressures[0], 1e-9);
    assertEquals(1.0, well.getOutletStream().getPressure("bara"), 1e-9);
  }

  /** A duration that is a multiple of the time step includes the last step, also when 0.1 is not exact in binary. */
  @Test
  void includesTheLastTimeStep() {
    TransientWellbore well = createWell(pureCo2());
    well.setNumberOfSegments(1);
    well.runShutdownSimulation(0.3, 0.1);
    assertEquals(4, well.getTimePoints().length);
    assertEquals(0.3, well.getTimePoints()[3], 1e-12);
  }

  /** Bad input gives a message. A time step of zero gave an endless loop before. */
  @Test
  void refusesInputThatCannotBeUsed() {
    TransientWellbore well = createWell(pureCo2());
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(1.0, 0.0));
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(Double.NaN, 1.0));
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(-1.0, 1.0));

    double[] two = {0.0, 1000.0};
    assertThrows(IllegalArgumentException.class, () -> well.setInitialTemperatureProfile(two, null));
    assertThrows(IllegalArgumentException.class, () -> well.setInitialTemperatureProfile(two, new double[] {280.0}));
    assertThrows(IllegalArgumentException.class,
        () -> well.setInitialTemperatureProfile(new double[] {0.0, 0.0}, new double[] {280.0, 281.0}));
    assertThrows(IllegalArgumentException.class,
        () -> well.setInitialTemperatureProfile(two, new double[] {280.0, -1.0}));
    assertThrows(IllegalArgumentException.class, () -> well.setInitialTemperatureProfile(new double[0], new double[0]));

    well.setDepressurizationRate(Double.NaN);
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(1.0, 1.0));
    well.setDepressurizationRate(0.0);
    well.setShutdownCoolingRate(0.0);
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(1.0, 1.0));
    well.setShutdownCoolingRate(5.0);
    well.setNumberOfSegments(0);
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(1.0, 1.0));
    well.setNumberOfSegments(5);
    well.setWellDepth(0.0);
    assertThrows(IllegalArgumentException.class, () -> well.runShutdownSimulation(1.0, 1.0));
  }

  /** The example in docs/process/co2_injection_well_analysis.md. */
  @Test
  void documentationExample() {
    Stream feedStream = new Stream("feed", co2WithLightGases());
    feedStream.setFlowRate(150000.0, "kg/hr");
    feedStream.run();

    TransientWellbore well = new TransientWellbore("InjWell", feedStream);
    well.setWellDepth(1300.0);
    well.setFormationTemperature(277.15, 316.15);
    well.setInitialTemperatureProfile(new double[] {0.0, 1300.0}, new double[] {278.35, 288.15});
    well.setShutdownCoolingRate(5.0);
    well.setNumberOfSegments(20);
    well.setDepressurizationRate(5.0);
    well.runShutdownSimulation(24.0, 1.0);

    List<TransientSnapshot> snapshots = well.getSnapshots();
    TransientSnapshot last = snapshots.get(snapshots.size() - 1);
    double bottomHolePressure = last.pressures[last.pressures.length - 1];
    double maxH2 = well.getMaxGasPhaseConcentration("hydrogen");
    boolean incomplete = well.hasFailedFlashes();

    assertEquals(25, snapshots.size());
    assertTrue(bottomHolePressure > 1.0 && bottomHolePressure < 2.0, "gas column: " + bottomHolePressure);
    assertTrue(maxH2 > 0.01, "hydrogen collects in the gas: " + maxH2);
    assertFalse(incomplete);
  }
}
