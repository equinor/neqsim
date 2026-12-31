package neqsim.process.equipment.capacity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.valve.ThrottlingValve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Utilization of auto-sized valves and pumps must be reported and must follow the load.
 *
 * @author neqsim
 * @version 1.0
 */
class ValvePumpUtilizationTest {
  /**
   * Creates a flashed feed stream.
   *
   * @param liquid true for a water feed, false for a gas feed
   * @param flow mass flow in kg/hr
   * @return the stream, already run
   */
  private static Stream feed(boolean liquid, double flow) {
    SystemInterface fluid = new SystemSrkEos(303.15, 50.0);
    if (liquid) {
      fluid.addComponent("water", 1.0);
    } else {
      fluid.addComponent("methane", 0.9);
      fluid.addComponent("ethane", 0.1);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }

  /**
   * Runs an auto-sized gas and liquid valve at 1.0 and 1.5 times the sizing flow.
   */
  @Test
  void valveUtilizationFollowsTheFlow() {
    for (boolean liquid : new boolean[] {false, true}) {
      StreamInterface inlet = feed(liquid, 50000.0);
      ThrottlingValve valve = new ThrottlingValve("valve", inlet);
      valve.setOutletPressure(30.0, "bara");
      valve.run();
      valve.autoSize(1.2);
      valve.run();
      // Sized for 50 % opening with 20 % margin: required Cv is 0.5 / 1.2 of installed.
      assertEquals(0.5 / 1.2, valve.getRequiredCv() / valve.getCv(), 0.01);
      assertEquals(50.0 / 1.2, valve.getRequiredOpening(), 1.0);
      double atDesign = valve.getMaxUtilization();
      assertEquals(0.5 / 1.2, atDesign, 0.01);

      inlet.setFlowRate(75000.0, "kg/hr");
      inlet.run();
      valve.run();
      assertEquals(1.5 * atDesign, valve.getMaxUtilization(), 0.01);
    }
  }

  /**
   * An overloaded valve reports more than 100 % Cv utilization.
   */
  @Test
  void overloadedValveIsReported() {
    Stream inlet = feed(false, 50000.0);
    ThrottlingValve valve = new ThrottlingValve("valve", inlet);
    valve.setOutletPressure(30.0, "bara");
    valve.run();
    valve.autoSize(1.2);
    inlet.setFlowRate(150000.0, "kg/hr");
    inlet.run();
    valve.run();
    assertTrue(valve.getMaxUtilization() > 1.0);
    assertEquals(100.0, valve.getRequiredOpening(), 1e-6);
    assertTrue(valve.isCapacityExceeded());
  }

  /**
   * Runs an auto-sized pump above its sizing flow.
   */
  @Test
  void pumpUtilizationIsReportedAfterAutoSize() {
    Stream inlet = feed(true, 50000.0);
    Pump pump = new Pump("pump", inlet);
    pump.setOutletPressure(80.0);
    pump.run();
    pump.autoSize(1.2);
    pump.run();
    assertEquals(1.0 / 1.2, pump.getMaxUtilization(), 0.01);

    inlet.setFlowRate(75000.0, "kg/hr");
    inlet.run();
    pump.run();
    assertEquals(1.5 / 1.2, pump.getMaxUtilization(), 0.01);
    assertTrue(pump.isCapacityExceeded());
  }
}
