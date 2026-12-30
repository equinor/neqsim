package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.exception.InvalidInputException;

/**
 * Tests boundary checks for PipeBeggsAndBrills profile accessors.
 */
public class PipeBeggsAndBrillsBoundaryTest {
  @Test
  public void testOutOfBoundsProfileIndex() {
    neqsim.thermo.system.SystemInterface system = new neqsim.thermo.system.SystemSrkEos((273.15 + 25.0), 50.0);
    system.addComponent("methane", 1.0);
    system.setMixingRule(2);
    system.init(0);
    system.setTotalFlowRate(1.0, "kg/sec");
    system.initPhysicalProperties();

    Stream stream = new Stream("stream", system);
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", stream);
    pipe.setLength(100.0);
    pipe.setElevation(0.1);
    pipe.setDiameter(0.1);
    pipe.setNumberOfIncrements(1);

    neqsim.process.processmodel.ProcessSystem proc = new neqsim.process.processmodel.ProcessSystem();
    proc.add(stream);
    proc.add(pipe);
    proc.run();

    assertThrows(IndexOutOfBoundsException.class, () -> pipe.getSegmentLength(pipe.getNumberOfIncrements() + 1));
  }

  /** Invalid setter values are refused before replacing valid geometry or increment count. */
  @Test
  void rejectsInvalidExplicitGeometryWithoutChangingTheOilLine() {
    PipeBeggsAndBrills pipe = oilLine();
    pipe.setLength(2000.0);
    pipe.setElevation(120.0);
    for (double length : new double[] {-500.0, 0.0, Double.NaN, Double.POSITIVE_INFINITY}) {
      RuntimeException error = assertThrows(RuntimeException.class, () -> pipe.setLength(length));
      assertInstanceOf(InvalidInputException.class, error.getCause());
      assertTrue(error.getMessage().contains("length"));
    }
    for (int increments : new int[] {0, -1}) {
      RuntimeException error = assertThrows(RuntimeException.class, () -> pipe.setNumberOfIncrements(increments));
      assertInstanceOf(InvalidInputException.class, error.getCause());
      assertTrue(error.getMessage().contains("numberOfIncrements"));
    }
    assertEquals(40, pipe.getNumberOfIncrements());
    pipe.run();
    assertEquals(30.3505, pipe.getOutletStream().getPressure("bara"), 0.02);
  }

  /** An inconsistent ascent and inclination must not infer a negative length. */
  @Test
  void rejectsNegativeInferredLengthAndAllowsCorrectedInclination() {
    PipeBeggsAndBrills pipe = oilLine();
    pipe.setElevation(120.0);
    pipe.setAngle(-Math.toDegrees(Math.asin(120.0 / 2000.0)));
    RuntimeException error = assertThrows(RuntimeException.class, pipe::calculateMissingValue);
    assertInstanceOf(InvalidInputException.class, error.getCause());
    assertTrue(error.getMessage().contains("length"));

    pipe.setAngle(Math.toDegrees(Math.asin(120.0 / 2000.0)));
    pipe.run();
    assertEquals(30.3505, pipe.getOutletStream().getPressure("bara"), 0.02);
  }

  /** A legitimate downhill line can gain static pressure with a positive length. */
  @Test
  void preservesDownhillPressureRecovery() {
    PipeBeggsAndBrills pipe = oilLine();
    pipe.setLength(2000.0);
    pipe.setElevation(-120.0);
    pipe.run();
    assertEquals(47.7630, pipe.getOutletStream().getPressure("bara"), 0.02);
  }

  /**
   * Builds the synthetic liquid-full oil line reported in Colab issue 967.
   *
   * @return configured pipe with length and elevation left for the test
   */
  private static PipeBeggsAndBrills oilLine() {
    SystemSrkEos fluid = new SystemSrkEos(323.15, 40.0);
    fluid.addComponent("n-heptane", 0.30);
    fluid.addComponent("n-decane", 0.45);
    fluid.addComponent("nC16", 0.25);
    fluid.setMixingRule(2);
    Stream feed = new Stream("oil", fluid);
    feed.setFlowRate(300000.0, "kg/hr");
    feed.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("line", feed);
    pipe.setDiameter(0.30);
    pipe.setPipeWallRoughness(4.5e-5);
    pipe.setNumberOfIncrements(40);
    pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ISOTHERMAL);
    return pipe;
  }
}
