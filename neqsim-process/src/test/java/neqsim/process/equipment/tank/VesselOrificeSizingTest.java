package neqsim.process.equipment.tank;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Checks discharge sizing against independent forward transients for the Colab #463 gas mixture.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class VesselOrificeSizingTest {
  /**
   * Builds the uninitialized model so the trials must also scale the stream to the vessel inventory.
   *
   * @return horizontal vessel at 85 bara
   */
  private VesselDepressurization vessel() {
    SystemInterface gas = new SystemSrkEos(333.15, 85.0);
    gas.addComponent("methane", 0.80);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.05);
    gas.addComponent("n-butane", 0.02);
    gas.addComponent("CO2", 0.03);
    gas.addComponent("nitrogen", 0.03);
    gas.setMixingRule("classic");
    Stream feed = new Stream("feed", gas);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    VesselDepressurization v = new VesselDepressurization("V", feed);
    v.setVesselGeometry(9.452, 2.4, VesselDepressurization.VesselOrientation.HORIZONTAL);
    v.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    v.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    v.setOrificeDiameter(0.05);
    v.setBackPressure(1.5);
    v.setDischargeCoefficient(0.84);
    v.setTargetPressure(7.913);
    return v;
  }

  /**
   * Runs a fresh vessel until it reaches the requested pressure.
   *
   * @param diameter trial diameter [m]
   * @param target final absolute pressure [bara]
   * @return first crossing time [s]
   */
  private double forward(double diameter, double target) {
    VesselDepressurization v = vessel();
    v.setOrificeDiameter(diameter);
    v.setTargetPressure(target);
    v.run();
    v.runSimulation(1800.0, 1.0);
    double time = v.getTimeToReachPressure(target);
    assertTrue(time > 0);
    return time;
  }

  /** Check the bar conversion, independent initialization, repeated diameters and preservation of history. */
  @Test
  void sensitivityMatchesForwardTrials() {
    VesselDepressurization v = vessel();
    double t1 = forward(0.05, 80.0);
    double t2 = forward(0.1, 80.0);
    assertTrue(t1 > t2);
    assertArrayEquals(new double[] {t1, t2, t1}, v.runOrificeSensitivity(new double[] {0.05, 0.1, 0.05}, 80.0));
    assertTrue(v.getTimeHistory().isEmpty());
    v.run();
    v.runSimulation(2.0, 1.0);
    double mass = v.getMass();
    double wall = v.getWallTemperature();
    Double[] times = v.getTimeHistory().toArray(new Double[0]);
    v.runOrificeSensitivity(new double[] {0.1}, 80.0);
    assertArrayEquals(times, v.getTimeHistory().toArray(new Double[0]));
    assertEquals(mass, v.getMass());
    assertEquals(wall, v.getWallTemperature());
    assertFalse(v.isTargetPressureReached());
  }

  /** An already cooling wall must retain its profile in each trial and in the ongoing forward simulation. */
  @Test
  void sensitivityPreservesTransientWallState() {
    VesselDepressurization v = vessel();
    v.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    v.setInitialWallTemperature(270.0);
    v.setValveOpeningTime(10.0);
    v.setFixedInternalHTC(750.0);
    v.run();
    v.runSimulation(3.0, 1.0);
    double wall = v.getWallTemperature();
    double pressure = v.getPressure("bara");
    double[] times = v.runOrificeSensitivity(new double[] {0.05, 0.1, 0.05}, 65.0);
    assertEquals(wall, v.getWallTemperature());
    assertEquals(pressure, v.getPressure("bara"));
    assertEquals(times[0], times[2]);
    assertTrue(times[1] > 0.0 && times[1] < times[0]);
    v.setTargetPressure(65.0);
    v.runSimulation(600.0, 1.0);
    assertEquals(v.getTimeToReachPressure(65.0) - 3.0, times[0]);
  }

  /** A reduction removes a fraction of the starting pressure, including for an asymmetric target. */
  @Test
  void reductionAndAbsolutePressureAgree() {
    VesselDepressurization v = vessel();
    v.run();
    double diameter = v.calculateRequiredOrificeDiameterForPressure(5.0, 80.0);
    assertEquals(diameter, v.calculateRequiredOrificeDiameter(5.0, 1.0 - 80.0 / 85.0));
    assertTrue(forward(diameter, 80.0) <= 5.0);
    assertTrue(forward(diameter - 0.0001, 80.0) > 5.0);
    assertEquals(85.0, v.getPressure("bara"), 1e-9);
    assertEquals(1, v.getTimeHistory().size());
  }

  /** Invalid units and unreachable targets cannot silently return an endpoint of the search. */
  @Test
  void rejectsInvalidAndUnreachableTargets() {
    VesselDepressurization v = vessel();
    assertThrows(IllegalArgumentException.class, () -> v.calculateRequiredOrificeDiameter(900.0, 7.913));
    assertThrows(IllegalArgumentException.class, () -> v.calculateRequiredOrificeDiameter(7.913, 900.0));
    assertThrows(IllegalArgumentException.class, () -> v.calculateRequiredOrificeDiameter(Double.NaN, 0.5));
    assertThrows(IllegalArgumentException.class, () -> v.calculateRequiredOrificeDiameterForPressure(0.0, 7.913));
    assertThrows(IllegalArgumentException.class, () -> v.calculateRequiredOrificeDiameterForPressure(900.0, 1.5));
    assertThrows(IllegalArgumentException.class, () -> v.runOrificeSensitivity(new double[] {0.05}, 85.0));
    assertThrows(IllegalArgumentException.class, () -> v.runOrificeSensitivity(new double[] {Double.NaN}, 7.913));
    assertThrows(IllegalStateException.class, () -> v.calculateRequiredOrificeDiameterForPressure(0.5, 7.913));
    v.setFlowDirection(VesselDepressurization.FlowDirection.FILLING);
    assertThrows(IllegalStateException.class, () -> v.calculateRequiredOrificeDiameterForPressure(900.0, 7.913));
  }

  /** An imposed mass rate bypasses the orifice, so diameter cannot be inferred from the resulting time. */
  @Test
  void rejectsFixedFlowOverride() {
    VesselDepressurization v = vessel();
    v.setFixedMassFlowRate(1.0);
    assertThrows(IllegalStateException.class, () -> v.calculateRequiredOrificeDiameter(900.0, 0.5));
    assertThrows(IllegalStateException.class, () -> v.runOrificeSensitivity(new double[] {0.05}, 80.0));
    v.clearFixedFlowRate();
    assertTrue(v.runOrificeSensitivity(new double[] {0.05}, 80.0)[0] > 0.0);
  }

  /** Reproduce the full depressurization case with both deadlines and replay the bisection bounds. */
  @Test
  @Tag("slow")
  void reproducesBothColabDeadlines() {
    VesselDepressurization v = vessel();
    v.run();
    double reference = forward(0.05, 7.913);
    assertEquals(272.0, reference, 2.0);
    for (double deadline : new double[] {reference, 900.0}) {
      double diameter = v.calculateRequiredOrificeDiameterForPressure(deadline, 7.913);
      assertTrue(forward(diameter, 7.913) <= deadline);
      assertTrue(forward(diameter - 0.0001, 7.913) > deadline);
    }
  }
}
