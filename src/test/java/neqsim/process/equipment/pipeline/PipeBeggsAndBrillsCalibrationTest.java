package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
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

  /**
   * Round-trip the pipe through Java serialization.
   *
   * @param pipe pipe to serialize
   * @return restored pipe
   * @throws Exception if serialization fails
   */
  private static PipeBeggsAndBrills roundTrip(PipeBeggsAndBrills pipe) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(pipe);
    }
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      return (PipeBeggsAndBrills) in.readObject();
    }
  }

  /**
   * Simulate the field defaults supplied by Java when an older serialized pipe lacks calibration fields.
   *
   * @throws Exception if reflection or serialization fails
   */
  @Test
  void legacyCalibrationDefaults() throws Exception {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("legacy pipe", new Stream("inlet", fluid()));
    Field correction = PipeBeggsAndBrills.class.getDeclaredField("holdupCorrection");
    correction.setAccessible(true);
    correction.set(pipe, null);
    for (String name : new String[] {"holdupMultiplier", "frictionMultiplier"}) {
      Field field = PipeBeggsAndBrills.class.getDeclaredField(name);
      field.setAccessible(true);
      field.setDouble(pipe, 0.0);
    }
    PipeBeggsAndBrills restored = roundTrip(pipe);
    assertEquals(PipeBeggsAndBrills.HoldupCorrection.NONE, restored.getHoldupCorrection());
    assertEquals(1.0, restored.getHoldupMultiplier(), 0.0);
    assertEquals(1.0, restored.getFrictionMultiplier(), 0.0);
  }

  /**
   * Verify that non-default calibration values survive serialization.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void configuredCalibrationSurvivesSerialization() throws Exception {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("calibrated pipe", new Stream("inlet", fluid()));
    pipe.setHoldupCorrection(PipeBeggsAndBrills.HoldupCorrection.PAYNE);
    pipe.setHoldupMultiplier(0.8);
    pipe.setFrictionMultiplier(1.5);
    PipeBeggsAndBrills restored = roundTrip(pipe);
    assertEquals(PipeBeggsAndBrills.HoldupCorrection.PAYNE, restored.getHoldupCorrection());
    assertEquals(0.8, restored.getHoldupMultiplier(), 0.0);
    assertEquals(1.5, restored.getFrictionMultiplier(), 0.0);
  }

  @Test
  void calibrateFrictionMultiplierMatchesMeasuredOutletPressure() {
    PipeBeggsAndBrills reference = run(0.0, PipeBeggsAndBrills.HoldupCorrection.NONE, 1.0, 1.6);
    double measured = reference.getOutletStream().getPressure("bara");
    Stream inlet = new Stream("inlet", fluid());
    inlet.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("pipe", inlet);
    pipe.setLength(2000.0);
    pipe.setElevation(0.0);
    pipe.setDiameter(0.2195);
    pipe.setPipeWallRoughness(4.5e-5);
    pipe.setNumberOfIncrements(10);
    pipe.setRunIsothermal(true);
    double multiplier = pipe.calibrateFrictionMultiplier(measured, 0.2, 5.0, 0.01);
    assertEquals(1.6, multiplier, 0.05);
    assertEquals(measured, pipe.getOutletStream().getPressure("bara"), 0.02);
    assertEquals(multiplier, pipe.getFrictionMultiplier(), 0.0);
    assertThrows(IllegalArgumentException.class,
        () -> pipe.calibrateFrictionMultiplier(measured + 50.0, 0.2, 5.0, 0.01));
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
