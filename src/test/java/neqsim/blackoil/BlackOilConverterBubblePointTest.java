package neqsim.blackoil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Bubble point of a black-oil conversion on a coarse pressure grid.
 *
 * <p>
 * The converter must report the EOS bubble point rather than the highest two-phase grid node, and carry the full
 * solution GOR into the undersaturated rows. On a 100 bar grid the node-based value was up to one grid step low.
 *
 * @author esol
 */
public class BlackOilConverterBubblePointTest {

  /**
   * Live oil of methane to n-decane, SRK.
   *
   * @return the live-oil system at 90 C
   */
  private static SystemInterface liveOil() {
    SystemInterface f = new SystemSrkEos(273.15 + 90.0, 300.0);
    f.addComponent("methane", 45.0);
    f.addComponent("ethane", 6.0);
    f.addComponent("propane", 4.0);
    f.addComponent("n-butane", 3.0);
    f.addComponent("n-hexane", 6.0);
    f.addComponent("n-heptane", 10.0);
    f.addComponent("n-decane", 26.0);
    f.setMixingRule("classic");
    return f;
  }

  /**
   * The refined bubble point matches the EOS saturation pressure and Rs above it equals Rs at the bubble point.
   *
   * @throws Exception if the reference bubble-point flash fails
   */
  @Test
  public void testBubblePointRefinedBetweenGridNodes() throws Exception {
    double tK = 273.15 + 90.0;
    SystemInterface ref = liveOil();
    ref.setTemperature(tK);
    ref.setPressure(100.0);
    new ThermodynamicOperations(ref).bubblePointPressureFlash(false);
    double pbEos = ref.getPressure();

    double[] grid = {1.01325, 50.0, 100.0, 150.0, 200.0, 300.0, 400.0, 500.0};
    BlackOilConverter.Result res = BlackOilConverter.convert(liveOil(), tK, grid, 1.01325, 288.15);

    boolean pbIsGridNode = false;
    for (double p : grid) {
      pbIsGridNode |= Math.abs(p - pbEos) < 1.0;
    }
    assertTrue(!pbIsGridNode, "test needs a bubble point between grid nodes, got " + pbEos);
    assertEquals(pbEos, res.bubblePoint, 0.5, "bubble point");
    assertEquals(res.bubblePoint, res.saturationPressure, 1e-9, "saturation pressure of an oil");
    double rsPb = res.pvt.Rs(res.bubblePoint);
    assertEquals(rsPb, res.pvt.Rs(grid[grid.length - 1]), 1e-6, "Rs above the bubble point is the solution GOR");
    assertTrue(rsPb > res.pvt.Rs(res.bubblePoint - 5.0), "Rs must rise up to the bubble point");
  }
}
