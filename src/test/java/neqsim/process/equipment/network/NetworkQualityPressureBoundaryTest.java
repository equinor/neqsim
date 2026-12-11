package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Regression tests for exact operating-pressure specification limits in reporting units.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class NetworkQualityPressureBoundaryTest {
  /**
   * An operating pressure exactly at a kPa specification boundary must pass.
   */
  @Test
  void preservesKilopascalBoundary() {
    double boundary = 257.0;
    SystemInterface fluid = new SystemSrkEos(300.0, 2.57);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule(2);
    NetworkQualityProfile equal = new NetworkQualityProfile("equal")
        .addRange(GasQualityMetric.OPERATING_PRESSURE, boundary, boundary, "kPa", null);
    NetworkQualityComplianceReport report = NetworkQualityEvaluator.evaluate("test", equal, fluid, null);
    assertTrue(report.isCompliant());
    assertEquals(boundary, report.getResults().get(0).getValue().doubleValue(), 0.0);
    NetworkQualityProfile higher = new NetworkQualityProfile("higher")
        .addLowerLimit(GasQualityMetric.OPERATING_PRESSURE, Math.nextUp(boundary), "kPa");
    NetworkQualityProfile lower = new NetworkQualityProfile("lower")
        .addUpperLimit(GasQualityMetric.OPERATING_PRESSURE, Math.nextDown(boundary), "kPa");
    assertFalse(NetworkQualityEvaluator.evaluate("test", higher, fluid, null).isCompliant());
    assertFalse(NetworkQualityEvaluator.evaluate("test", lower, fluid, null).isCompliant());
  }
}
