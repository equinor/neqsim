package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.manifold.Manifold;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.FlowInducedVibrationAnalyser;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the flow-induced vibration screens and limits of pipelines.
 *
 * @author neqsim
 * @version 1.0
 */
class PipeVibrationLimitTest {

  /**
   * Builds a run methane feed stream, with or without oil.
   *
   * @param oilFraction mole fraction of n-decane
   * @param flow mass flow in kg/hr
   * @return the feed stream
   */
  private static Stream feed(double oilFraction, double flow) {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 20.0);
    fluid.addComponent("methane", 1.0 - oilFraction);
    if (oilFraction > 0.0) {
      fluid.addComponent("nC10", oilFraction);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Compares LOF and FRMS of a short horizontal pipe with {@link FlowInducedVibrationAnalyser}, which implements the
   * same screens on the pipe's segment results.
   *
   * @param oilFraction mole fraction of n-decane in the feed
   * @param bore inner diameter in meters
   * @param wall wall thickness in meters
   * @param flow mass flow in kg/hr
   */
  private static void compareWithAnalyser(double oilFraction, double bore, double wall, double flow) {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", feed(oilFraction, flow));
    pipe.setDiameter(bore);
    pipe.setThickness(wall);
    pipe.setLength(1.0);
    pipe.setElevation(0.0);
    pipe.setSupportArrangement("Stiff");
    pipe.run();

    FlowInducedVibrationAnalyser analyser = new FlowInducedVibrationAnalyser("analyser", pipe);
    analyser.setSupportArrangement("Stiff");
    analyser.setMethod("LOF");
    double lof = analyser.getMeasuredValue("");
    assertEquals(lof, pipe.calculateLOF(), lof * 0.02);
    analyser.setMethod("FRMS");
    double frms = analyser.getMeasuredValue("");
    assertEquals(frms, pipe.calculateFRMS(), frms * 0.02 + 1e-9);
  }

  /** Twelve inch gas-oil line. */
  @Test
  void beggsAndBrillsScreensUseMetres() {
    compareWithAnalyser(0.2, 0.30, 0.0107, 200000.0);
  }

  /** Three inch gas-oil line, where the outer diameter is below 100 mm. */
  @Test
  void beggsAndBrillsScreensSmallBore() {
    compareWithAnalyser(0.2, 0.0779, 0.0055, 15000.0);
  }

  /** Dry gas, where the viscosity factor applies. */
  @Test
  void beggsAndBrillsDryGasViscosityFactor() {
    compareWithAnalyser(0.0, 0.30, 0.0107, 100000.0);
  }

  /** The manifold header uses the same dry gas viscosity factor, sqrt(viscosity / 1 cP). */
  @Test
  void manifoldDryGasViscosityFactor() {
    Stream gas = feed(0.0, 100000.0);
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", gas);
    pipe.setDiameter(0.30);
    pipe.setThickness(0.0107);
    pipe.setLength(1.0);
    pipe.setElevation(0.0);
    pipe.setSupportArrangement("Stiff");
    pipe.run();

    Manifold header = new Manifold("header");
    header.addStream(gas);
    header.setHeaderInnerDiameter(0.30);
    header.setHeaderWallThickness(0.0107);
    header.run();
    FlowInducedVibrationAnalyser analyser = new FlowInducedVibrationAnalyser("analyser", pipe);
    analyser.setSupportArrangement("Stiff");
    double lof = analyser.getMeasuredValue("");
    assertEquals(lof, header.calculateHeaderLOF(), lof * 0.02);
  }

  /** A vibration limit set after the constraints exist must take effect. */
  @Test
  void adiabaticPipeLimitsFollowSetters() {
    AdiabaticPipe pipe = new AdiabaticPipe("pipe", feed(0.2, 10000.0));
    pipe.getCapacityConstraints();
    pipe.setMaxDesignVelocity(7.0);
    pipe.setMaxDesignLOF(0.5);
    pipe.setMaxDesignFRMS(250.0);
    assertEquals(7.0, pipe.getCapacityConstraints().get("velocity").getDesignValue(), 1e-12);
    assertEquals(0.5, pipe.getCapacityConstraints().get("LOF").getDesignValue(), 1e-12);
    assertEquals(250.0, pipe.getCapacityConstraints().get("FRMS").getDesignValue(), 1e-12);
  }
}
