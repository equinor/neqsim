package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills.HeatTransferMode;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that a {@link Riser} uses the length, elevation, angle and surface temperature that the user gives
 * (EvenSol/NeqSim-Colab#1151). The pressures are compared with a {@link PipeBeggsAndBrills} of the same geometry.
 *
 * @author NeqSim
 * @version 1.0
 */
class RiserGeometryTest {

  /**
   * Two-phase feed of the issue: 80 000 kg/h at 40 °C and 90 bara.
   *
   * @return feed stream that has run
   */
  private static Stream feed() {
    SystemInterface fluid = new SystemSrkEos(313.15, 90.0);
    fluid.addComponent("methane", 0.60);
    fluid.addComponent("n-heptane", 0.15);
    fluid.addComponent("nC10", 0.25);
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(80000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Set the bore and mesh of the issue.
   *
   * @param pipe pipe to change
   * @param <T> pipe class
   * @return the same pipe
   */
  private static <T extends PipeBeggsAndBrills> T withBore(T pipe) {
    pipe.setDiameter(0.2);
    pipe.setNumberOfIncrements(20);
    return pipe;
  }

  /**
   * Create a riser with the feed and bore of the issue.
   *
   * @return riser without a given geometry
   */
  private static Riser riser() {
    return withBore(new Riser("riser", feed()));
  }

  /**
   * Outlet pressure of an ordinary pipe with the same seawater cooling as a riser.
   *
   * @param length length in meters
   * @param elevation height in meters
   * @return outlet pressure in bara
   */
  private static double pipePressure(double length, double elevation) {
    PipeBeggsAndBrills pipe = withBore(new PipeBeggsAndBrills("pipe", feed()));
    pipe.setLength(length);
    pipe.setElevation(elevation);
    pipe.setConstantSurfaceTemperature(4.0, "C");
    pipe.run();
    return pipe.getOutletStream().getPressure("bara");
  }

  /**
   * Run a riser and check its geometry, and its pressure against an ordinary pipe.
   *
   * @param riser riser to run
   * @param length expected length in meters
   * @param elevation expected elevation in meters
   */
  private static void assertRunsAs(Riser riser, double length, double elevation) {
    riser.run();
    assertEquals(length, riser.getLength(), 1.0e-6);
    assertEquals(elevation, riser.getElevation(), 1.0e-6);
    assertEquals(Math.toDegrees(Math.asin(elevation / length)), riser.getAngle(), 1.0e-6);
    assertEquals(Math.abs(elevation), riser.getWaterDepth(), 1.0e-6);
    assertEquals(pipePressure(length, elevation), riser.getOutletStream().getPressure("bara"), 1.0e-6);
  }

  /**
   * Check that a riser is refused when it runs, with a message that names the problem.
   *
   * @param setup geometry to give
   * @param expected part of the message
   */
  private static void assertRefused(Consumer<Riser> setup, String expected) {
    Riser riser = riser();
    RuntimeException error = assertThrows(RuntimeException.class, () -> {
      setup.accept(riser);
      riser.run();
    });
    assertTrue(error.getMessage().contains(expected), error.getMessage());
  }

  @ParameterizedTest
  @ValueSource(doubles = {100.0, 300.0, 500.0})
  void verticalGeometryOfTheIssueIsUsed(double height) {
    Riser riser = riser();
    riser.setLength(height);
    riser.setElevation(height);
    riser.setAngle(90.0);
    assertRunsAs(riser, height, height);
  }

  @Test
  void flowsheetAndSingleRunGiveTheSameResult() {
    Riser alone = riser();
    alone.setLength(130.0);
    alone.setElevation(100.0);
    alone.run();

    Riser inFlowsheet = riser();
    inFlowsheet.setLength(130.0);
    inFlowsheet.setElevation(100.0);
    ProcessSystem process = new ProcessSystem();
    process.add(inFlowsheet.getInletStream());
    process.add(inFlowsheet);
    process.run();

    assertEquals(alone.getOutletStream().getPressure("bara"), inFlowsheet.getOutletStream().getPressure("bara"),
        1.0e-9);
    assertEquals(130.0, inFlowsheet.getLength(), 1.0e-9);
  }

  @ParameterizedTest
  @EnumSource(Riser.RiserType.class)
  void elevationIsTheWaterDepthForEveryType(Riser.RiserType type) {
    Riser fromElevation = withBore(new Riser(type, "riser", feed()));
    fromElevation.setElevation(200.0);
    Riser fromDepth = withBore(new Riser(type, "riser", feed()));
    fromDepth.setWaterDepth(200.0);
    fromElevation.run();
    fromDepth.run();
    assertEquals(200.0, fromElevation.getWaterDepth(), 1.0e-12);
    assertEquals(fromDepth.getLength(), fromElevation.getLength(), 1.0e-12);
    assertEquals(fromDepth.getOutletStream().getPressure("bara"), fromElevation.getOutletStream().getPressure("bara"),
        1.0e-12);
  }

  @Test
  void waterDepthRouteKeepsItsResults() {
    double[][] depthAndPressure = {{100.0, 85.8263}, {300.0, 77.6067}, {500.0, 69.7679}};
    for (double[] expected : depthAndPressure) {
      Riser riser = riser();
      riser.setWaterDepth(expected[0]);
      riser.run();
      assertTrue(riser.isLengthFromType());
      assertEquals(expected[1], riser.getOutletStream().getPressure("bara"), 1.0e-3);
    }
  }

  @Test
  void givenLengthIsIndependentOfTheOrderOfTheCalls() {
    Riser lengthFirst = riser();
    lengthFirst.setLength(130.0);
    lengthFirst.setWaterDepth(100.0);
    lengthFirst.setRiserType(Riser.RiserType.LAZY_WAVE);
    lengthFirst.setTopAngle(12.0);
    assertFalse(lengthFirst.isLengthFromType());
    assertRunsAs(lengthFirst, 130.0, 100.0);

    Riser depthFirst = riser();
    depthFirst.setWaterDepth(100.0);
    depthFirst.setLength(130.0);
    assertRunsAs(depthFirst, 130.0, 100.0);

    lengthFirst.useLengthFromType();
    assertRunsAs(lengthFirst, 180.0, 100.0);
  }

  @Test
  void angleGivesTheMissingValue() {
    Riser withDepth = riser();
    withDepth.setAngle(30.0);
    withDepth.setWaterDepth(100.0);
    assertRunsAs(withDepth, 200.0, 100.0);

    Riser withLength = riser();
    withLength.setLength(200.0);
    withLength.setAngle(30.0);
    assertRunsAs(withLength, 200.0, 100.0);
  }

  @Test
  void negativeHeightFlowsDownToTheSeabed() {
    Riser fromElevation = riser();
    fromElevation.setElevation(-100.0);
    fromElevation.setLength(130.0);
    assertTrue(fromElevation.isFlowingDownwards());
    assertRunsAs(fromElevation, 130.0, -100.0);
    assertTrue(fromElevation.getOutletStream().getPressure("bara") > 90.0);

    Riser fromAngle = riser();
    fromAngle.setWaterDepth(100.0);
    fromAngle.setAngle(-90.0);
    assertRunsAs(fromAngle, 100.0, -100.0);
    fromAngle.useLengthFromType();
    assertTrue(fromAngle.isFlowingDownwards());
  }

  @Test
  void contradictingGeometryIsRefused() {
    assertRefused(riser -> riser.setLength(100.0), "which is the default value");
    assertRefused(riser -> {
      riser.setWaterDepth(200.0);
      riser.setLength(100.0);
    }, "shorter than the water depth 200");
    assertRefused(riser -> {
      riser.setWaterDepth(100.0);
      riser.setLength(200.0);
      riser.setAngle(90.0);
    }, "Give only two of them");
    assertRefused(riser -> {
      riser.setElevation(100.0);
      riser.setAngle(-90.0);
    }, "different flow directions");
  }

  @ParameterizedTest
  @ValueSource(doubles = {0.0, Double.NaN, Double.POSITIVE_INFINITY})
  void invalidValuesAreRefusedAndChangeNothing(double value) {
    Riser riser = riser();
    riser.setWaterDepth(100.0);
    double length = riser.getLength();
    assertThrows(RuntimeException.class, () -> riser.setWaterDepth(value));
    assertThrows(RuntimeException.class, () -> riser.setElevation(value));
    assertThrows(RuntimeException.class, () -> riser.setLength(value));
    assertThrows(RuntimeException.class, () -> riser.setAngle(value));
    assertThrows(RuntimeException.class, () -> riser.setWaterDepth(-10.0));
    assertThrows(RuntimeException.class, () -> riser.setAngle(91.0));
    assertRunsAs(riser, length, 100.0);
  }

  @Test
  void givenSurfaceTemperatureAndHeatTransferModeAreKept() {
    Riser warmSea = riser();
    warmSea.setWaterDepth(500.0);
    warmSea.setConstantSurfaceTemperature(30.0, "C");
    warmSea.run();
    assertEquals(30.0, warmSea.getSeawaterTemperature(), 1.0e-9);
    assertEquals(29.8, warmSea.getOutletStream().getTemperature("C"), 0.1);

    Riser isothermal = riser();
    isothermal.setWaterDepth(500.0);
    isothermal.setHeatTransferMode(HeatTransferMode.ISOTHERMAL);
    isothermal.setTopAngle(12.0);
    isothermal.run();
    assertEquals(40.0, isothermal.getOutletStream().getTemperature("C"), 1.0e-6);

    Riser standard = riser();
    assertEquals(4.0, standard.getSeawaterTemperature(), 0.0);
    standard.setSeawaterTemperature(7.3);
    assertEquals(7.3, standard.getSeawaterTemperature(), 0.0);
  }

  @Test
  void riserWithoutStreamInTheConstructorHasAGeometry() {
    Riser riser = withBore(new Riser("riser"));
    riser.setInletStream(feed());
    riser.setElevation(100.0);
    ProcessSystem process = new ProcessSystem();
    process.add(riser.getInletStream());
    process.add(riser);
    process.run();
    assertEquals(85.8263, riser.getOutletStream().getPressure("bara"), 1.0e-3);
    assertEquals(500.0, new Riser().getElevation(), 1.0e-12);
  }

  @Test
  void savedRiserKeepsTheGivenGeometry() throws IOException, ClassNotFoundException {
    Riser riser = riser();
    riser.setLength(130.0);
    riser.setElevation(-100.0);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(riser);
    }
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      assertRunsAs((Riser) in.readObject(), 130.0, -100.0);
    }
  }
}
