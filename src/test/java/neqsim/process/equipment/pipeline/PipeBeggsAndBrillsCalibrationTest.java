package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Tests for the Beggs and Brill calibration controls: Payne holdup correction, holdup multiplier and friction
 * multiplier.
 */
class PipeBeggsAndBrillsCalibrationTest {
  /**
   * Two-phase volatile-oil-like fluid at riser conditions.
   *
   * @return fluid
   */
  private static SystemInterface fluid() {
    SystemInterface f = new SystemPrEos(273.15 + 70.0, 200.0);
    f.addComponent("nitrogen", 0.5);
    f.addComponent("CO2", 1.0);
    f.addComponent("methane", 55.0);
    f.addComponent("ethane", 7.0);
    f.addComponent("propane", 5.0);
    f.addComponent("n-butane", 3.0);
    f.addComponent("n-pentane", 2.0);
    f.addComponent("n-hexane", 2.5);
    f.addComponent("n-heptane", 6.0);
    f.addComponent("n-octane", 6.0);
    f.addComponent("nC10", 12.0);
    f.setMixingRule("classic");
    f.setTotalFlowRate(250000.0, "kg/hr");
    return f;
  }

  /**
   * Run a pipe with the given calibration settings.
   *
   * @param elevation elevation change in m
   * @param correction holdup correction
   * @param holdupMult holdup multiplier
   * @param frictionMult friction multiplier
   * @return solved pipe
   */
  private static PipeBeggsAndBrills run(double elevation, PipeBeggsAndBrills.HoldupCorrection correction,
      double holdupMult, double frictionMult) {
    Stream inlet = new Stream("inlet", fluid());
    inlet.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", inlet);
    pipe.setLength(Math.max(2000.0, Math.abs(elevation)));
    pipe.setElevation(elevation);
    pipe.setDiameter(0.2195);
    pipe.setPipeWallRoughness(4.5e-5);
    pipe.setNumberOfIncrements(10);
    pipe.setRunIsothermal(true);
    pipe.setHoldupCorrection(correction);
    pipe.setHoldupMultiplier(holdupMult);
    pipe.setFrictionMultiplier(frictionMult);
    pipe.run();
    return pipe;
  }

  private static double meanHoldup(PipeBeggsAndBrills pipe) {
    double sum = 0.0;
    double[] h = pipe.getLiquidHoldupProfile();
    for (double x : h) {
      sum += x;
    }
    return sum / h.length;
  }

  @Test
  void defaultsLeaveTheCorrelationUnchanged() {
    PipeBeggsAndBrills base = run(2000.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.0);
    assertEquals(PipeBeggsAndBrills.HoldupCorrection.NONE, base.getHoldupCorrection());
    assertEquals(1.0, base.getHoldupMultiplier(), 0.0);
    assertEquals(1.0, base.getFrictionMultiplier(), 0.0);
    Stream inlet = new Stream("inlet", fluid());
    inlet.run();
    PipeBeggsAndBrills plain = new PipeBeggsAndBrills("plain", inlet);
    plain.setLength(2000.0);
    plain.setElevation(2000.0);
    plain.setDiameter(0.2195);
    plain.setPipeWallRoughness(4.5e-5);
    plain.setNumberOfIncrements(10);
    plain.setRunIsothermal(true);
    plain.run();
    assertEquals(plain.getPressureDrop(), base.getPressureDrop(), 1.0e-9);
  }

  @Test
  void payneReducesUphillHoldupAndPressureDrop() {
    PipeBeggsAndBrills base = run(1500.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.0);
    PipeBeggsAndBrills payne = run(1500.0, PipeBeggsAndBrills.HoldupCorrection.PAYNE, 1.0, 1.0);
    assertTrue(meanHoldup(payne) < meanHoldup(base), "Payne uphill holdup must be lower");
    assertTrue(payne.getPressureDrop() < base.getPressureDrop(), "lower holdup must give a lower riser dP");
    double ratio = meanHoldup(payne) / meanHoldup(base);
    assertTrue(ratio > 0.85 && ratio < 1.0, "uphill holdup ratio near 0.924 (pressure feedback allowed): " + ratio);
  }

  @Test
  void payneDoesNotChangeHorizontalFlow() {
    PipeBeggsAndBrills base = run(0.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.0);
    PipeBeggsAndBrills payne = run(0.0, PipeBeggsAndBrills.HoldupCorrection.PAYNE, 1.0, 1.0);
    assertEquals(base.getPressureDrop(), payne.getPressureDrop(), 1.0e-9);
  }

  @Test
  void holdupMultiplierScalesTheGravityTerm() {
    PipeBeggsAndBrills base = run(1500.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.0);
    PipeBeggsAndBrills low = run(1500.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 0.8, 1.0);
    assertTrue(meanHoldup(low) < meanHoldup(base));
    assertTrue(low.getPressureDrop() < base.getPressureDrop());
    for (double h : low.getLiquidHoldupProfile()) {
      assertTrue(h > 0.0 && h <= 1.0, "holdup stays physical");
    }
  }

  @Test
  void frictionMultiplierScalesHorizontalPressureDrop() {
    PipeBeggsAndBrills base = run(0.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.0);
    PipeBeggsAndBrills high = run(0.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.5);
    double ratio = high.getPressureDrop() / base.getPressureDrop();
    assertTrue(ratio > 1.3 && ratio < 1.7, "horizontal dP is friction dominated, ratio ~1.5: " + ratio);
  }

  @Test
  void invalidMultipliersAreRejected() {
    Stream inlet = new Stream("inlet", fluid());
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", inlet);
    assertThrows(IllegalArgumentException.class, () -> pipe.setHoldupMultiplier(0.0));
    assertThrows(IllegalArgumentException.class, () -> pipe.setFrictionMultiplier(-1.0));
    assertThrows(IllegalArgumentException.class, () -> pipe.setFrictionMultiplier(Double.NaN));
    pipe.setHoldupCorrection(null);
    assertEquals(PipeBeggsAndBrills.HoldupCorrection.NONE, pipe.getHoldupCorrection());
  }
}
