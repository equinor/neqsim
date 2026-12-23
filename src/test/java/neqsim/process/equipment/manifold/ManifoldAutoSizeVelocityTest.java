package neqsim.process.equipment.manifold;

import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests that an auto-sized manifold respects its own velocity limits at the sizing flow.
 *
 * @author neqsim
 * @version 1.0
 */
class ManifoldAutoSizeVelocityTest {

  /** Header and branch velocity must not exceed the design limit for dense and lean gas at several rates. */
  @Test
  void autoSizedManifoldIsWithinVelocityLimits() {
    for (double pressure : new double[] {10.0, 70.0, 150.0}) {
      for (double flow : new double[] {50000.0, 200000.0, 400000.0}) {
        SystemSrkEos gas = new SystemSrkEos(298.15, pressure);
        gas.addComponent("methane", 0.9);
        gas.addComponent("ethane", 0.1);
        gas.setMixingRule("classic");
        Stream feed = new Stream("feed", gas);
        feed.setFlowRate(flow, "kg/hr");
        feed.run();
        Manifold manifold = new Manifold("manifold");
        manifold.addStream(feed);
        manifold.setSplitFactors(new double[] {0.5, 0.5});
        manifold.autoSize(1.2);
        for (String name : new String[] {"headerVelocity", "branchVelocity"}) {
          CapacityConstraint constraint = manifold.getCapacityConstraints().get(name);
          assertTrue(constraint.getUtilization() <= 1.0 + 1e-9,
              name + " at " + pressure + " bara, " + flow + " kg/hr: " + constraint.getUtilization());
        }
      }
    }
  }
}
