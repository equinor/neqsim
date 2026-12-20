package neqsim.process.safety.esd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.safety.esd.EsdResponseTimeSimulator.EsdResponseTimeResult;

/**
 * Unit tests for {@link EsdResponseTimeSimulator}.
 *
 * @author ESOL
 * @version 1.0
 */
public class EsdResponseTimeSimulatorTest {

  /**
   * A slow valve should push the total beyond the budget and fail the acceptance check.
   */
  @Test
  public void testResponseTimeExceedsBudget() {
    EsdResponseTimeResult res = new EsdResponseTimeSimulator().setSifTag("ESD-9999")
        .addDetection("LT-3001 high-level", 2.0).addLogic("Logic solver", 0.5)
        .addValve("ESDV-3002 (large bore)", 1.0, 20.0).setAllowableResponseTimeS(15.0).evaluate();

    assertEquals(23.5, res.getTotalResponseTimeS(), 1.0e-9);
    assertFalse(res.isWithinBudget());
    assertTrue(res.getMarginS() < 0.0);
  }
}
