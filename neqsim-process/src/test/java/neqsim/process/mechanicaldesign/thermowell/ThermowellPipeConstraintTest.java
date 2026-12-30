package neqsim.process.mechanicaldesign.thermowell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.capacity.BottleneckResult;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.pipeline.Pipeline;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for thermowells registered on pipes as production constraints.
 */
public class ThermowellPipeConstraintTest {
  private static final String FREQUENCY = "thermowellFrequency:TW-1";

  /**
   * Creates a dry gas feed stream.
   *
   * @return feed stream at 60 bara
   */
  private static Stream gasFeed() {
    SystemInterface gas = new SystemSrkEos(288.15, 60.0);
    gas.addComponent("methane", 0.92);
    gas.addComponent("ethane", 0.08);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(100000.0, "kg/hr");
    return feed;
  }

  /**
   * Creates a slender tapered thermowell.
   *
   * @return calculator with geometry
   */
  private static ThermowellDesignCalculator thermowell() {
    ThermowellDesignCalculator calc = new ThermowellDesignCalculator();
    calc.setGeometry(0.15, 0.0226, 0.0190, 0.00665, 0.005);
    return calc;
  }

  /**
   * Checks that the constraint is opt-in, follows the flow and is reported as the bottleneck.
   *
   * @param pipe pipe with its inlet stream already set
   * @param feed feed stream of the pipe
   */
  private static void checkPipe(Pipeline pipe, Stream feed) {
    pipe.setDiameter(0.3);
    pipe.setLength(20.0);
    ProcessSystem process = new ProcessSystem();
    process.add(feed);
    process.add(pipe);
    process.run();
    assertFalse(pipe.getCapacityConstraints().containsKey(FREQUENCY));

    pipe.registerThermowell("TW-1", thermowell());
    CapacityConstraint constraint = pipe.getCapacityConstraints().get(FREQUENCY);
    double low = constraint.getUtilization();
    assertTrue(low > 0.0);
    assertTrue(pipe.getCapacityConstraints().size() > 2, "default constraints are kept");

    feed.setFlowRate(200000.0, "kg/hr");
    process.run();
    double high = pipe.getCapacityConstraints().get(FREQUENCY).getUtilization();
    assertEquals(2.0, high / low, 0.15, "wake frequency is proportional to velocity");
    assertTrue(pipe.getMaxUtilization() >= high);

    // Leave only the thermowell to limit the pipe, so the bottleneck result does not depend on the pipe defaults.
    for (CapacityConstraint other : pipe.getCapacityConstraints().values()) {
      other.setEnabled(other.getName().startsWith("thermowell"));
    }
    feed.setFlowRate(600000.0, "kg/hr");
    process.run();
    BottleneckResult bottleneck = process.findBottleneck();
    assertTrue(bottleneck.getConstraint().getName().startsWith("thermowell"));
    assertTrue(pipe.isHardLimitExceeded());

    pipe.clearCapacityConstraints();
    assertTrue(pipe.getCapacityConstraints().containsKey(FREQUENCY), "registration survives a constraint reset");
    Pipeline copy = (Pipeline) pipe.copy();
    assertEquals(pipe.getCapacityConstraints().get(FREQUENCY).getUtilization(),
        copy.getCapacityConstraints().get(FREQUENCY).getUtilization(), 1.0e-6);
    assertTrue(pipe.removeThermowell("TW-1"));
    assertFalse(pipe.getCapacityConstraints().containsKey(FREQUENCY));
  }

  /** A thermowell limits a Beggs and Brills pipe. */
  @Test
  void testBeggsAndBrillsPipe() {
    Stream feed = gasFeed();
    checkPipe(new PipeBeggsAndBrills("pipe", feed), feed);
  }

  /** A thermowell limits an adiabatic pipe. */
  @Test
  void testAdiabaticPipe() {
    Stream feed = gasFeed();
    checkPipe(new AdiabaticPipe("pipe", feed), feed);
  }
}
