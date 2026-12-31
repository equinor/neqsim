package neqsim.physicalproperties.methods.commonphasephysicalproperties.diffusivity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.system.SystemSrkEos;

/** Analytical limits and phase-accessor checks for Maxwell-Stefan transport. */
class MaxwellStefanDiffusivityTest {
  /**
   * Create an initialized transport fixture without a stability calculation.
   *
   * @param pressure absolute bar
   * @param third third component amount in moles
   * @return first phase properties
   */
  private PhysicalProperties fixture(double pressure, double third) {
    SystemSrkEos fluid = new SystemSrkEos(300, pressure);
    fluid.addComponent("nitrogen", 2);
    fluid.addComponent("oxygen", 3);
    if (third > 0) {
      fluid.addComponent("methane", third);
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1);
    return fluid.getPhase(0).getPhysicalProperties();
  }

  /** Binary Darken uses the opposite component's weight. */
  @Test
  void binaryLimit() {
    PhysicalProperties props = fixture(1, 0);
    props.diffusivityCalc = MaxwellStefanDiffusivity.darken(props, 1e-9, 3e-9);
    assertEquals(1.8e-9, props.getDiffusionCoefficient(0, 1), 1e-20);
    assertEquals(1.8e-9, props.getEffectiveDiffusionCoefficient(0), 1e-20);
    assertThrows(IllegalArgumentException.class, () -> MaxwellStefanDiffusivity.darken(props, 0, 1));
  }

  /** Third species contributes to the inverse mobility sum. */
  @Test
  void ternaryDarken() {
    PhysicalProperties props = fixture(1, 5);
    props.diffusivityCalc = MaxwellStefanDiffusivity.darken(props, 1e-9, 2e-9, 4e-9);
    assertEquals(0.95e-9, props.getDiffusionCoefficient(0, 1), 1e-20);
    assertEquals(3.8e-9, props.getDiffusionCoefficient(2, 1), 1e-20);
    assertEquals(props.getDiffusionCoefficient(0, 2), props.getDiffusionCoefficient(2, 0));
    assertThrows(UnsupportedOperationException.class, () -> props.getFickDiffusionCoefficient(0, 1));
  }

  /** Synthetic solid pair with a factor of two change from 300 to 600 K. */
  @Test
  void activatedExchange() {
    PhysicalProperties props = fixture(1, 0);
    double energy = 600 * 8.31446261815324 * Math.log(2);
    double[][] q = {{0, energy}, {energy, 0}};
    double[][] d = {{0, 4e-12}, {4e-12, 0}};
    props.diffusivityCalc = MaxwellStefanDiffusivity.solid(props, d, q);
    assertEquals(1e-12, props.getDiffusionCoefficient(0, 1), 1e-24);
    props.getPhase().setTemperature(600);
    d[0][1] = 0;
    props.diffusivityCalc.calcDiffusionCoefficients(0, 0);
    assertEquals(2e-12, props.getDiffusionCoefficient(1, 0), 1e-24);
    assertThrows(IllegalArgumentException.class, () -> MaxwellStefanDiffusivity.solid(props, d, q));
  }

  /** Recover dilute Chapman-Enskog and check contact suppression at finite density. */
  @Test
  void gasLimits() {
    for (double pressure : new double[] {0.01, 80}) {
      PhysicalProperties props = fixture(pressure, 0);
      props.setDiffusionCoefficientModel("Chapman-Enskog");
      props.diffusivityCalc.calcDiffusionCoefficients(0, 0);
      double dilute = props.getDiffusionCoefficient(0, 1);
      props.diffusivityCalc = MaxwellStefanDiffusivity.denseGas(props);
      double pair = props.getDiffusionCoefficient(0, 1);
      assertEquals(pair, props.getDiffusionCoefficient(1, 0));
      if (pressure < 1) {
        assertEquals(2.1e-5, pair * pressure, 1.5e-6);
        assertEquals(dilute, pair, dilute * 1e-4);
      } else {
        assertTrue(pair > 0 && pair < dilute * props.getPhase().getZ());
      }
    }
  }
}
