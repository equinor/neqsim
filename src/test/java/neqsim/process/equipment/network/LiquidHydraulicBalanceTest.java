package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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

  /**
   * @param speed pump speed in rpm
   * @param rating constant efficiency, efficiency curve, or shaft power curve
   * @return pump with the same head curve for all three ratings
   */
  private static Pump ratedPump(double speed, String rating) {
    double[] efficiency = "constant".equals(rating) ? new double[] {80} : new double[] {1.6, 0.112, -4e-5};
    double[] power = "power".equals(rating) ? new double[] {2e5, 300} : null;
    Pump pump = new Pump("curve pump");
    pump.getPumpChart().setHeadUnit("meter");
    pump.getPumpChart().setReferenceCurve(PumpReferenceCurve.polynomial(1500, 0, 2500, new double[] {180, 0, -2e-5},
        power == null ? efficiency : null, power, 750, null));
    pump.setSpeed(speed);
    return pump;
  }

  /**
   * @param fluid suction fluid
   * @param speeds branch pump speeds in rpm, with zero for a stopped pump
   * @param rating pump rating representation
   * @param pieces number of riser sections
   * @param valves whether each branch has a Kv valve before the tee
   * @return network with a common 30 m lift and 9 bara sink
   */
  private static LoopedPipeNetwork parallelBranches(SystemInterface fluid, double[] speeds, String rating, int pieces,
      boolean valves) {
    LoopedPipeNetwork net = network(fluid);
    net.addJunctionNode("tee", 30);
    net.addFixedPressureSinkNode("out", 9, 30);
    net.addPipe("tee", "out", "common", 300, 0.6, 4.5e-5);
    for (int i = 0; i < speeds.length; i++) {
      String tank = "tank" + i;
      String from = "dis" + i;
      net.addSourceNode(tank, 3, 0, 0);
      net.addJunctionNode(from, 0);
      NetworkPipe edge = net.addPumpWithCurve(tank, from, "pump" + i, ratedPump(1500, rating));
      edge.setPumpSpeed(speeds[i]);
      for (int j = 1; j <= pieces; j++) {
        String to = "tee";
        if (valves || j < pieces) {
          to = "section" + i + "_" + j;
          net.addJunctionNode(to, 30.0 * j / pieces);
        }
        net.addPipe(from, to, "riser" + i + "_" + j, 30.0 / pieces, 0.4, 4.5e-5);
        from = to;
      }
      if (valves) {
        net.addChoke(from, "tee", "valve" + i, 1500, 100);
      }
    }
    return net;
  }

  /**
   * A stopped or shut-out branch retains hydrostatic head along the segmented riser.
   *
   * @param branches number of parallel branches
   * @param trailingSpeed speed of the third and subsequent pumps in rpm
   * @param pieces number of equal sections per riser
   */
  @ParameterizedTest
  @CsvSource({"3, 1500, 5", "3, 0, 5", "3, 900, 5", "5, 0, 5", "3, 0, 20"})
  void pressureTableWithSegmentedRisers(int branches, double trailingSpeed, int pieces) {
    SystemInterface fluid = oil(0);
    double[] speeds = new double[branches];
    Arrays.fill(speeds, trailingSpeed);
    speeds[0] = 1500;
    speeds[1] = 1500;
    LoopedPipeNetwork net = parallelBranches(fluid, speeds, "power", pieces, true);
    net.setLiquidPropertyTable(1, 30, 30);
    net.run();
    assertTrue(net.isConverged(), () -> "Residual (Pa) " + net.getMaxResidual());
    assertTrue(net.getIterationCount() < 25, () -> "Iterations " + net.getIterationCount());
    assertEquals(net.getPipeFlowRate("pump0"), net.getPipeFlowRate("pump1"), 1e-5);
    if (trailingSpeed < 1500) {
      assertEquals(1621.4, net.getPipeFlowRate("pump0") / fluid.getDensity("kg/m3"), 0.1);
      assertEquals(2 * net.getPipeFlowRate("pump0"), net.getPipeFlowRate("common"), 1e-5);
      for (int i = 2; i < branches; i++) {
        assertEquals(0, net.getPipeFlowRate("pump" + i), 0);
        assertEquals(trailingSpeed == 0 ? "STOPPED" : "CHECK_VALVE_CLOSED",
            net.getPipe("pump" + i).getPumpOperatingStatus());
        assertTrue(net.getNodePressure("dis" + i) > net.getNodePressure("tee") + 2);
      }
    }
  }

  /**
   * A Kv valve may sit on either side of the final climb to a parallel pump header.
   *
   * @param valveFirst whether the valve precedes the 2 m climb
   * @param thirdSpeed third pump speed in rpm
   */
  @ParameterizedTest
  @CsvSource({"true, 0", "false, 0", "true, 900", "false, 900", "true, 1500", "false, 1500"})
  void pressureTableWithValveBesideClimb(boolean valveFirst, double thirdSpeed) {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    net.addJunctionNode("tee", 30);
    net.addFixedPressureSinkNode("out", 9, 30);
    net.addPipe("tee", "out", "common", 300, 0.6, 4.5e-5);
    for (int i = 1; i <= 3; i++) {
      String tank = "tank" + i;
      String discharge = "dis" + i;
      String a = "a" + i;
      String b = "b" + i;
      net.addSourceNode(tank, 3, 0, 0);
      net.addJunctionNode(discharge, 0);
      net.addJunctionNode(a, 28);
      NetworkPipe pump = net.addPumpWithCurve(tank, discharge, "pump" + i, ratedPump(1500, "power"));
      pump.setPumpSpeed(i == 3 ? thirdSpeed : 1500);
      net.addPipe(discharge, a, "riser" + i, 28, 0.4, 4.5e-5);
      net.addJunctionNode(b, valveFirst ? 28 : 30);
      if (valveFirst) {
        net.addChoke(a, b, "valve" + i, 3000, 100);
        net.addPipe(b, "tee", "climb" + i, 2, 0.4, 4.5e-5);
      } else {
        net.addPipe(a, b, "climb" + i, 2, 0.4, 4.5e-5);
        net.addChoke(b, "tee", "valve" + i, 3000, 100);
      }
    }
    net.setLiquidPropertyTable(1, 30, 8);
    net.run();
    assertTrue(net.isConverged(), () -> "Residual (Pa) " + net.getMaxResidual());
    assertTrue(net.getIterationCount() < 25, () -> "Iterations " + net.getIterationCount());
    double runningFlow = net.getPipe("pump1").getFlowRate();
    assertTrue(runningFlow > 0);
    assertEquals(runningFlow, net.getPipe("pump2").getFlowRate(), 1e-8);
    double thirdFlow = net.getPipe("pump3").getFlowRate();
    assertEquals(2 * runningFlow + thirdFlow, net.getPipe("common").getFlowRate(), 1e-8);
    if (thirdSpeed == 1500) {
      assertEquals(runningFlow, thirdFlow, 1e-8);
    } else {
      assertEquals(0, thirdFlow, 0);
      assertEquals(0, net.getPipe("climb3").getFlowRate(), 1e-8);
      assertEquals(thirdSpeed == 0 ? "STOPPED" : "CHECK_VALVE_CLOSED", net.getPipe("pump3").getPumpOperatingStatus());
      assertEquals(1739.03, runningFlow * 3600 / fluid.getDensity("kg/m3"), 0.1);
    }
  }

  /**
   * Check hydrostatic head against a midpoint flash on both sides of zero flow.
   *
   * @param flow signed valve mass flow in kg/s
   */
  @ParameterizedTest
  @ValueSource(doubles = {-1e-7, 0, 1e-7})
  void elevatedValveUsesColumnDensity(double flow) {
    SystemInterface fluid = oil(0);
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("bottom", 15, 0, 0);
    net.addSinkNode("top", flow * 3600, 100);
    net.addChoke("bottom", "top", "valve", 3000, 100);
    net.setLiquidPropertyTable(5, 15, 11);
    net.run();
    assertTrue(net.isConverged());
    assertEquals(flow, net.getPipe("valve").getFlowRate(), 1e-11);
    double topBara = net.getNodePressure("top");
    SystemInterface midpoint = fluid.clone();
    midpoint.setPressure((15 + topBara) / 2, "bara");
    new ThermodynamicOperations(midpoint).TPflash();
    midpoint.initProperties();
    assertEquals(midpoint.getDensity("kg/m3") * 9.80665 * 100, (15 - topBara) * 1e5, 0.1);
  }

  /** A flowing uphill pipe can have its upstream pressure inside the grid and its midpoint outside. */
  @Test
  void pressureTableRejectsOutOfRangeHydrostaticLookup() {
    LoopedPipeNetwork net = network(oil(0));
    net.addSourceNode("bottom", 15, 0, 0);
    net.addSinkNode("top", 3600, 100);
    net.addPipe("bottom", "top", "riser", 100, 0.4, 4.5e-5);
    net.setLiquidPropertyTable(14, 16, 3);
    IllegalStateException error = assertThrows(IllegalStateException.class, net::run);
    assertTrue(error.getMessage().contains("riser"));
    assertFalse(net.isConverged());
  }

  /**
   * Check the one-way constraint on both sides of opening.
   *
   * @param rating pump rating representation
   */
  @ParameterizedTest
  @ValueSource(strings = {"constant", "efficiency", "power"})
  void parallelPumpOpeningSpeed(String rating) {
    SystemInterface fluid = oil(0);
    double density = fluid.getDensity("kg/m3");
    for (double speed : new double[] {600, 900, 1000, 1050, 1100, 1150, 1170, 1180, 1183, 1185, 1186, 1186.3, 1186.3844,
        1186.386, 1187}) {
      LoopedPipeNetwork net = parallelBranches(fluid, new double[] {1500, speed}, rating, 1, false);
      net.run();
      assertTrue(net.isConverged(), () -> rating + " at " + speed + " rpm, residual (Pa) " + net.getMaxResidual());
      NetworkPipe edge = net.getPipe("pump1");
      if (speed < 1186.385) {
        assertEquals(0, edge.getFlowRate(), 0, "rpm " + speed);
        assertEquals("CHECK_VALVE_CLOSED", edge.getPumpOperatingStatus());
        assertEquals(0, edge.getPumpPowerKW(), 0);
        assertTrue(edge.getCheckValveDifferentialPa() >= 0);
        assertEquals(1824.258, net.getPipeFlowRate("common") / density, 0.01);
      } else {
        assertTrue(edge.getFlowRate() > 0);
        assertTrue(edge.getPumpPowerKW() > 0);
      }
      assertEquals(net.getPipeFlowRate("common"), net.getPipeFlowRate("pump0") + net.getPipeFlowRate("pump1"), 1e-5);
    }
  }

  /**
   * Compare direct and stub tappings with a separate loss of one velocity head on the same bore.
   *
   * @param water water mole fraction
   * @param valve true for a terminal Kv valve, false for a Darcy pipe
   */
  @ParameterizedTest
  @CsvSource({"0, false", "0, true", "0.02, false", "0.02, true"})
  void terminalBoreMatchesOneVelocityHead(double water, boolean valve) {
    SystemInterface fluid = oil(water);
    double[] flows = new double[3];
    double[] pressures = new double[3];
    for (int i = 0; i < flows.length; i++) {
      LoopedPipeNetwork net = network(fluid);
      net.addSourceNode("tank", 3, 0);
      net.addJunctionNode("a");
      net.addJunctionNode("b");
      net.addFixedPressureSinkNode("out", 9);
      net.addPumpWithCurve("tank", "a", "pump", ratedPump(1500, "power"));
      net.addPipe("a", "b", "line", 200, 0.4, 4.5e-5);
      String end = i == 0 ? "out" : "c";
      if (i > 0) {
        net.addJunctionNode(end);
      }
      if (valve) {
        net.addChoke("b", end, "last", 3000, 100);
      } else {
        net.addPipe("b", end, "last", 5, 0.4, 4.5e-5);
      }
      if (i == 2) {
        net.addFixedLoss(end, "out", "velocity head", 0.3, 1);
      } else {
        if (i == 1) {
          net.addPipe(end, "out", "stub", 0, 0.3, 4.5e-5);
        }
        net.setStaticPressureBoundaryBore("out", 0.3);
      }
      net.run();
      assertTrue(net.isConverged());
      flows[i] = net.getPipeFlowRate("pump") / fluid.getDensity("kg/m3");
      pressures[i] = net.getNodePressure("b");
    }
    for (int i = 0; i < 2; i++) {
      assertEquals(flows[2], flows[i], 1e-5);
      assertEquals(pressures[2], pressures[i], 1e-8);
    }
  }

  /** Equal bores cancel the kinetic correction but still require a liquid-only fluid. */
  @Test
  void staticBoreRejectsGasEvenWithEqualTerminalBores() {
    SystemInterface gas = new SystemSrkEos(293.15, 3);
    gas.addComponent("methane", 1);
    gas.setMixingRule("classic");
    LoopedPipeNetwork net = network(gas);
    net.addSourceNode("in", 3, 0);
    net.addFixedPressureSinkNode("out", 2);
    net.addChoke("in", "out", "valve", 1500, 100);
    net.setStaticPressureBoundaryBore("in", 0.3);
    net.setStaticPressureBoundaryBore("out", 0.3);
    assertThrows(IllegalStateException.class, net::run);
    assertFalse(net.isConverged());
  }

  /** A source-side tapping adds velocity head to the driving pressure at either valve orientation. */
  @Test
  void sourceBoreWorksWithReversedValveOrientation() {
    SystemInterface fluid = oil(0.02);
    double rho = fluid.getDensity("kg/m3");
    LoopedPipeNetwork net = network(fluid);
    net.addSourceNode("source", 5, 0);
    net.addFixedPressureSinkNode("sink", 4);
    net.addChoke("sink", "source", "valve", 1500, 100);
    net.setStaticPressureBoundaryBore("source", 0.4);
    net.run();
    assertTrue(net.isConverged());
    double q = -net.getPipeFlowRate("valve") / rho;
    double velocity = q / (3600 * Math.PI * 0.4 * 0.4 / 4);
    assertTrue(q > 0);
    assertEquals(1e5 + 0.5 * rho * velocity * velocity, 100 * rho * Math.pow(q / 1500, 2), 0.01);
  }
}
