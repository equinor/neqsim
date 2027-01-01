package neqsim.fluidmechanics.rheology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Reference solutions for concentric circulation.
 *
 * @author NeqSim
 * @version 1.0
 */
class ConcentricAnnulusTest {
  /** Verifies the logarithmic annular Poiseuille solution and reversal. */
  @Test
  void newtonianFlow() {
    HerschelBulkley oil = new HerschelBulkley(0, 0.15, 1);
    for (double ratio : new double[] {0.1, 0.5, 0.95}) {
      ConcentricAnnulus gap = new ConcentricAnnulus(0.1 * ratio, 0.1);
      double expected = Math.PI * 1000 * 1e-4 / (8 * 0.15)
          * (1 - Math.pow(ratio, 4) + Math.pow(1 - ratio * ratio, 2) / Math.log(ratio));
      assertEquals(expected, gap.laminarFlow(oil, 1000), expected * 1e-5);
      assertEquals(-expected, gap.laminarFlow(oil, -1000), expected * 1e-5);
    }
  }

  /** Compares with adaptive integration of signed shear rate and its second moment using a Brent root. */
  @Test
  void yieldStressFlow() {
    ConcentricAnnulus gap = new ConcentricAnnulus(0.05, 0.1);
    double[] indices = {0.65, 1, 1.5};
    double[] reference = {0.27079014317307565, 0.023261853537580462, 0.005199370049430978};
    for (int i = 0; i < indices.length; i++) {
      HerschelBulkley mud = new HerschelBulkley(5, 0.15, indices[i]);
      assertEquals(0, gap.laminarFlow(mud, 200));
      assertEquals(0, gap.laminarFlow(mud, -199));
      assertTrue(gap.laminarFlow(mud, 201) > 0);
      assertEquals(-1000, gap.pressureGradient(mud, -reference[i]), 0.001);
      assertEquals(reference[i], gap.laminarFlow(mud, 1000), reference[i] * 1e-6);
    }
  }

  /** Uses measured length for friction and true vertical depth for hydrostatic head. */
  @Test
  void deviatedWell() {
    double head = 1200 * 9.80665 * 2000;
    assertEquals(1200, ConcentricAnnulus.equivalentCirculatingDensity(head, 0, 2000), 1e-9);
    assertEquals(1350, ConcentricAnnulus.equivalentCirculatingDensity(head, 980.665 * 3000, 2000), 1e-9);
    assertThrows(IllegalArgumentException.class, () -> ConcentricAnnulus.equivalentCirculatingDensity(head, 1, 0));
    assertThrows(IllegalArgumentException.class, () -> new ConcentricAnnulus(0.1, 0.1));
  }

  /** Couples a prescribed pump rate to annular pressure and density. */
  @Test
  void circulation() {
    ConcentricAnnulus gap = new ConcentricAnnulus(0.05, 0.1);
    HerschelBulkley mud = new HerschelBulkley(5, 0.15, 1);
    assertEquals(0, gap.pressureGradient(mud, 0));
    double friction = gap.pressureGradient(mud, 0.023261853537580462) * 3000;
    assertEquals(1200 + 1500 / 9.80665,
        ConcentricAnnulus.equivalentCirculatingDensity(1200 * 9.80665 * 2000, friction, 2000), 0.001);
  }
}
