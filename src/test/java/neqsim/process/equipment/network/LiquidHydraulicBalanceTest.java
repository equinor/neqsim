package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.mechanicaldesign.valve.TabulatedValveCharacteristic.Interpolation;
import neqsim.process.equipment.pump.PumpReferenceCurve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Checks liquid network operating points against mechanical energy balances.
 *
 * @author NeqSim
 * @version 1.0
 */
class LiquidHydraulicBalanceTest {
  /**
   * @param water mole fraction of water in n-decane
   * @return initialized fluid at 3 bara and 20 degrees C
   */
  private static SystemInterface oil(double water) {
    SystemInterface fluid = new SystemSrkEos(293.15, 3.0);
    fluid.addComponent("nC10", 1.0 - water);
    if (water > 0.0) {
      fluid.addComponent("water", water);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * @param fluid initialized fluid template
   * @return pressure-driven network
   */
  private static LoopedPipeNetwork network(SystemInterface fluid) {
    LoopedPipeNetwork net = new LoopedPipeNetwork("hydraulics");
    net.setFluidTemplate(fluid);
    net.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    net.setMaxIterations(60);
    return net;
  }

  /** @return pump with a reference-speed head and efficiency polynomial */
  private static Pump pump() {
    Pump pump = new Pump("pump");
    pump.getPumpChart().setHeadUnit("meter");
    pump.getPumpChart().setReferenceCurve(PumpReferenceCurve.polynomial(1500, 0, 2000, new double[] {180, 0, -2e-5},
        new double[] {1.6, 0.112, -4e-5}, null, 0, null));
    pump.setSpeed(1500);
    return pump;
  }

  /** Include static lift independently of valve derating and liquid phase count. */
  @Test
  void wetOilValveUsesMixtureDensityAndElevation() {
    SystemInterface fluid = oil(0.02);
    assertEquals(2, fluid.getNumberOfPhases());
    assertFalse(fluid.hasPhaseType("gas"));
    double density = fluid.getDensity("kg/m3");
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("in", 10, 0, 0);
    net.addFixedPressureSinkNode("out", 8, 10);
    NetworkPipe valve = net.addChoke("in", "out", "valve", 1500, 50);
    valve.setChokeOpeningCurve(new double[] {0, 50, 100}, new double[] {0, 450, 1500});
    valve.setAvailability(0.8);
    net.run();
    assertTrue(net.isConverged());
    double drivingBar = 2 - density * 9.80665 * 10 / 1e5;
    assertEquals(0.8 * 450 * Math.sqrt(drivingBar * 1000 / density), net.getPipeFlowRate("valve") / density, 0.001);
  }

  /** Solve a pipe at a pressure drop inside the former friction-factor discontinuity. */
  @Test
  void transitionalReynoldsNumberHasASolution() {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    double reynolds = 2600;
    double diameter = 0.05;
    double rho = fluid.getDensity("kg/m3");
    double velocity = reynolds * fluid.getViscosity("kg/msec") / (rho * diameter);
    double turbulent = Math.pow(-1.8 * Math.log10(6.9 / 4000 + Math.pow(0.000045 / diameter / 3.7, 1.11)), -2);
    double factor = 64.0 / 2300 + (turbulent - 64.0 / 2300) * (reynolds - 2300) / 1700;
    double dp = factor * 100 / diameter * rho * velocity * velocity / 2;
    net.addSourceNode("in", 3, 0);
    net.addFixedPressureSinkNode("out", 3 - dp / 1e5);
    NetworkPipe pipe = net.addPipe("in", "out", "pipe", 100, diameter, 4.5e-5);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(reynolds, pipe.getReynoldsNumber(), 0.1);
  }

  /** Hold static pressure and move the lift from pipe to pump on the same network. */
  @Test
  void pumpElevationIsIndependentOfEdgePlacement() {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("in", 3, 0, 0);
    net.addJunctionNode("dis", 0);
    net.addFixedPressureSinkNode("out", 9, 30);
    NetworkPipe edge = net.addPumpWithCurve("in", "dis", "pump", pump());
    net.addPipe("dis", "out", "line", 100, 0.4, 4.5e-5);
    net.run();
    assertTrue(net.isConverged());
    double flow = edge.getFlowRate();
    double discharge = net.getNodePressure("dis");
    net.getNode("dis").setElevation(30);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(flow, edge.getFlowRate(), 0.001);
    assertEquals(discharge - fluid.getDensity("kg/m3") * 9.80665 * 30 / 1e5, net.getNodePressure("dis"), 1e-5);
    assertEquals(net.getNodePressure("dis") * 1e5, edge.getPumpDischargePressurePa(), 1);
    assertEquals(net.getNodePressure("dis"), edge.getOutletFluid().getPressure("bara"), 1e-5);
    double work = edge.getPumpPowerKW() * 1000 / edge.getFlowRate();
    assertEquals(work,
        edge.getOutletFluid().getEnthalpy("J/kg") - edge.getInletFluid().getEnthalpy("J/kg") + 9.80665 * 30, 0.1);
  }

  /** Restart a zero-rpm curve pump without modifying its availability. */
  @Test
  void stoppedPumpCanRestart() {
    LoopedPipeNetwork net = network(oil(0));
    net.addSourceNode("in", 3, 0);
    net.addFixedPressureSinkNode("out", 12);
    NetworkPipe edge = net.addPumpWithCurve("in", "out", "pump", pump());
    net.run();
    double running = edge.getFlowRate();
    assertTrue(net.isConverged() && running > 0);
    edge.setPumpSpeed(0);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(0, edge.getFlowRate(), 0);
    assertEquals(0, edge.getPumpHeadM(), 0);
    assertEquals("STOPPED", edge.getPumpOperatingStatus());
    edge.setPumpSpeed(1500);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(running, edge.getFlowRate(), 1e-5);
  }

  /** Distinguish low efficiency on the two sides of the best-efficiency point. */
  @Test
  void lowFlowIsNotStonewall() {
    Pump pump = pump();
    assertEquals("LOW_EFFICIENCY", pump.getPumpChart().getOperatingStatus(200, 1500));
    assertEquals("STONEWALL", pump.getPumpChart().getOperatingStatus(2100, 1500));
  }

  /** Verify installed Kv and linear interpolation survive a network JSON round trip. */
  @Test
  void linearValveTableAtIntermediateOpening() {
    SystemInterface fluid = oil(0);
    double rho = fluid.getDensity("kg/m3");
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("in", 5, 0);
    net.addFixedPressureSinkNode("out", 4);
    net.addChoke("in", "out", "valve", 1500, 40).setChokeOpeningCurve(new double[] {0, 25, 50, 75, 100},
        new double[] {0, 150, 450, 900, 1500}, Interpolation.LINEAR);
    net = LoopedPipeNetwork.fromJson(net.toJson());
    net.setFluidTemplate(fluid);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(330, net.getPipeFlowRate("valve") / rho * Math.sqrt(rho / 1000), 1e-5);
  }

  /** Verify endpoint extrapolation with affinity laws and the network range flag for both policies. */
  @Test
  void tangentHeadAndPumpRangeEvidence() {
    SystemInterface fluid = oil(0);
    double rho = fluid.getDensity("kg/m3");
    Pump pump = pump();
    PumpReferenceCurve curve = PumpReferenceCurve.polynomial(1500, 0, 2000, new double[] {180, 0, -2e-5},
        new double[] {80}, null, 0, null);
    pump.getPumpChart().setReferenceCurve(curve);
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("in", 3, 0);
    net.addJunctionNode("dis");
    net.addFixedPressureSinkNode("out", 9);
    NetworkPipe edge = net.addPumpWithCurve("in", "dis", "pump", pump);
    net.addPipe("dis", "out", "line", 100, 0.5, 4.5e-5);
    net.run();
    assertTrue(net.isConverged());
    assertTrue(edge.isPumpOutsideReferenceCurve());
    assertEquals(100, edge.getPumpHeadM(), 1e-5);
    pump.getPumpChart().setReferenceCurve(curve.withHighFlowTangent());
    assertEquals(0.25 * 84, pump.getPumpChart().getHead(1100, 750), 1e-10);
    net.run();
    assertTrue(net.isConverged());
    assertTrue(edge.isPumpOutsideReferenceCurve());
    double q = net.getPipeFlowRate("pump") / rho;
    assertTrue(q > 2200 && q < 2250);
    assertEquals(100 - 0.08 * (q - 2000), edge.getPumpHeadM(), 1e-5);
    net.getNode("out").setPressure(12e5);
    net.run();
    assertTrue(net.isConverged());
    assertFalse(edge.isPumpOutsideReferenceCurve());
  }

  /** A negative tangent head dissipates pressure without extracting shaft work. */
  @Test
  void beyondRunoutCanActAsAResistance() {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("in", 3, 0);
    double capacity = 3500;
    net.addSinkNode("out", fluid.getDensity("kg/m3") * capacity);
    Pump pump = pump();
    pump.getPumpChart().setReferenceCurve(PumpReferenceCurve.table(1500, new double[] {0, 1000, 2000},
        new double[] {180, 180, 100}, new double[] {80, 80, 80}, null, 0, null).withHighFlowTangent());
    NetworkPipe edge = net.addPumpWithCurve("in", "out", "pump", pump);
    net.run();
    assertTrue(net.isConverged());
    assertTrue(edge.isPumpOutsideReferenceCurve());
    assertEquals(-20, edge.getPumpHeadM(), 1e-5);
    assertEquals(0, edge.getPumpPowerKW(), 0);
  }

  /** Compare interpolated properties with a direct upstream flash for a reverse-flow pipe. */
  @Test
  void pressureTableUsesPhysicalUpstreamAndRebuildsOnRun() {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("low", 10, 0);
    net.addFixedPressureSinkNode("high", 12);
    net.addPipe("low", "high", "line", 100, 0.4, 4.5e-5);
    net.setLiquidPropertyTable(2, 18, 5);
    net = LoopedPipeNetwork.fromJson(net.toJson());
    for (double kelvin : new double[] {293.15, 303.15}) {
      fluid.setTemperature(kelvin);
      net.setFluidTemplate(fluid);
      net.run();
      assertTrue(net.isConverged());
      assertTrue(net.getPipeFlowRate("line") < 0);
      SystemInterface local = fluid.clone();
      local.setPressure(12, "bara");
      LoopedPipeNetwork direct = network(local);
      direct.addSourceNode("low", 10, 0);
      direct.addFixedPressureSinkNode("high", 12);
      direct.addPipe("low", "high", "line", 100, 0.4, 4.5e-5);
      direct.run();
      assertTrue(direct.isConverged());
      assertEquals(direct.getPipeFlowRate("line"), net.getPipeFlowRate("line"),
          Math.abs(direct.getPipeFlowRate("line")) * 2e-4);
    }
    net.setLiquidPropertyTable(2, 8, 2);
    assertThrows(IllegalStateException.class, net::run);
    assertFalse(net.isConverged());
  }

  /** A terminal pressure tapping contributes exactly one kinetic pressure, at its own bore. */
  @Test
  void staticPressureTappingMatchesTotalPressureBalance() {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("in", 3, 0);
    net.addFixedPressureSinkNode("out", 2);
    net.addFixedLoss("in", "out", "K", 0.4, 3);
    net.setStaticPressureBoundaryBore("out", 0.3);
    net = LoopedPipeNetwork.fromJson(net.toJson());
    net.setFluidTemplate(fluid);
    net.run();
    assertTrue(net.isConverged());
    double rho = fluid.getDensity("kg/m3");
    double volume = net.getPipeFlowRate("K") / (3600 * rho);
    double vPipe = volume / (Math.PI * 0.4 * 0.4 / 4);
    double vTap = volume / (Math.PI * 0.3 * 0.3 / 4);
    assertEquals(1e5, 0.5 * rho * (3 * vPipe * vPipe + vTap * vTap), 0.01);
  }

}
