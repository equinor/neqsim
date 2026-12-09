package neqsim.process.equipment.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.network.LoopedPipeNetwork.NetworkPipe;
import neqsim.process.equipment.pump.Pump;
import neqsim.process.equipment.pump.PumpReferenceCurve;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Independent operating-point checks for parallel pumps feeding a common oil header.
 *
 * @author NeqSim
 * @version 1.0
 */
class ParallelLiquidPumpNetworkTest {
  /** Verify both delivering and shut-out branches at different speeds. */
  @Test
  void parallelPumpsBalanceAgainstCommonHeader() {
    SystemInterface oil = oil();
    checkLineup(oil, new double[] {1500.0, 1500.0});
    checkLineup(oil, new double[] {1500.0, 1200.0});
    checkLineup(oil, new double[] {1500.0, 900.0});
    double[] speeds = new double[14];
    Random random = new Random(5534);
    for (int lineup = 0; lineup < 4; lineup++) {
      for (int index = 0; index < speeds.length; index++) {
        speeds[index] = 900.0 + 150.0 * random.nextInt(5);
      }
      checkLineup(oil, speeds);
    }
  }

  /** Check fast curve evaluation and closure with free water and no gas. */
  @Test
  void parallelWetOilPumps() {
    SystemInterface oil = new SystemSrkEos(293.15, 3.0);
    oil.addComponent("nC10", 0.98);
    oil.addComponent("water", 0.02);
    oil.setMixingRule("classic");
    oil.setMultiPhaseCheck(true);
    new ThermodynamicOperations(oil).TPflash();
    oil.initProperties();
    assertEquals(2, oil.getNumberOfPhases());
    assertFalse(oil.hasPhaseType("gas"));
    checkLineup(oil, new double[] {1500, 1500});
    checkLineup(oil, new double[] {1500, 900});
  }

  /** Reproduce a fourteen-pump lineup with twelve library species and eight TBP fractions. */
  @Test
  void parallelPumpsWithCharacterizedOil() {
    SystemInterface fluid = new SystemSrkEos(293.15, 3.0);
    String[] species = {"n-pentane", "n-hexane", "n-heptane", "n-octane", "n-nonane", "nC10", "nC11", "nC12", "nC13",
        "nC14", "nC15", "nC16"};
    for (String component : species) {
      fluid.addComponent(component, 0.05);
    }
    for (int i = 0; i < 8; i++) {
      fluid.addTBPfraction("C" + (20 + i), 0.05, 0.28 + i * 0.015, 0.855 + i * 0.005);
    }
    fluid.createDatabase(true);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    checkLineup(fluid, new double[] {1350, 900, 1200, 1050, 1200, 1350, 1350, 1500, 1050, 1050, 1350, 900, 1500, 1500});
  }

  /**
   * Check the common header pressure, individual branch flows and held pressure against the scalar branch balances. The
   * 100 m3/h first point intentionally omits shutoff.
   *
   * @param oil initialized oil at suction
   * @param speeds impeller speeds in rpm
   */
  private static void checkLineup(SystemInterface oil, double[] speeds) {
    double density = oil.getDensity("kg/m3");
    double viscosity = oil.getViscosity("kg/msec");
    LoopedPipeNetwork network = new LoopedPipeNetwork("parallel pumps");
    network.setFluidTemplate(oil);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.setMaxIterations(45);
    network.addJunctionNode("header", 30.0);
    network.addFixedPressureSinkNode("export", 9.0, 30.0);
    double exportBore = speeds.length > 2 ? 1.2 : 0.6;
    network.addPipe("header", "export", "export line", 300.0, exportBore, 4.5e-5);
    for (int i = 0; i < speeds.length; i++) {
      Pump pump = pump(speeds[i]);
      network.addSourceNode("tank" + i, 3.0, 0.0, 2.6);
      network.addJunctionNode("bottom" + i, 2.6);
      network.addJunctionNode("top" + i, 30.0);
      NetworkPipe edge = network.addPumpWithCurve("tank" + i, "bottom" + i, "P" + i, pump);
      edge.setPumpMinimumFlowKgS(2.0);
      if (speeds.length > 2 && i == 0) {
        edge.setAvailability(0.85);
      }
      network.addPipe("bottom" + i, "top" + i, "riser" + i, 30.0, 0.4, 4.5e-5);
      network.addChoke("top" + i, "header", "valve" + i, 1500.0, 100.0);
    }
    network.run();
    assertTrue(network.isConverged(),
        () -> "iterations " + network.getIterationCount() + ", residual " + network.getMaxResidual());
    assertTrue(network.getIterationCount() <= 30, "Newton iterations " + network.getIterationCount());
    double header = network.getNodePressure("header") * 1.0e5;
    double total = 0.0;
    for (int i = 0; i < speeds.length; i++) {
      NetworkPipe pump = network.getPipe("P" + i);
      double availability = pump.getAvailability();
      double shutoff = availability * 180.0 * Math.pow(speeds[i] / 1500.0, 2);
      double staticLoad = header - 3.0e5 + density * 9.80665 * 27.4;
      if (staticLoad > shutoff * density * 9.80665) {
        assertEquals(0.0, pump.getFlowRate(), 1.0e-10);
        assertEquals("CHECK_VALVE_CLOSED", pump.getPumpOperatingStatus());
        assertEquals(shutoff, pump.getPumpHeadM(), 1.0e-8);
        assertEquals(3.0e5 + shutoff * density * 9.80665, pump.getPumpDischargePressurePa(), 1.0e-4);
        assertEquals(staticLoad - shutoff * density * 9.80665, pump.getCheckValveDifferentialPa(), 0.01);
        assertEquals(header + density * 9.80665 * 27.4, network.getNodePressure("bottom" + i) * 1.0e5, 0.01);
        assertEquals(3.0e5 - network.getNodePressure("bottom" + i) * 1.0e5, pump.getHeadLoss(), 1.0e-5);
        assertEquals(2.0, pump.getPumpMinimumFlowResidualKgS(), 0.0);
        assertEquals(0.0, pump.getPumpPowerKW(), 0.0);
      } else {
        assertEquals(network.getNodePressure("bottom" + i) * 1.0e5, pump.getPumpDischargePressurePa(), 0.01);
        double low = 0.0;
        double high = 2100.0;
        for (int j = 0; j < 60; j++) {
          double q = (low + high) / 2.0;
          double loss = friction(q, 0.4, 30.0, density, viscosity) + 100.0 * density * Math.pow(q / 1500.0, 2);
          double rise = density * 9.80665 * (shutoff - availability * 2.0e-5 * q * q);
          if (rise > staticLoad + loss) {
            low = q;
          } else {
            high = q;
          }
        }
        assertEquals(low, network.getPipeFlowRate("P" + i) / density, 0.01);
        total += low;
      }
    }
    assertEquals(9.0e5 + friction(total, exportBore, 300.0, density, viscosity), header, 1.0);
  }

  /**
   * Build the fan-law pump used in the reported network.
   *
   * @param speed impeller rpm
   * @return pump configured with a positive-flow data range
   */
  private static Pump pump(double speed) {
    Pump pump = new Pump("curve pump");
    double[] flows = {100.0, 600.0, 1100.0, 1600.0, 2100.0};
    double[] heads = new double[flows.length];
    for (int j = 0; j < heads.length; j++) {
      heads[j] = 180.0 - 2.0e-5 * flows[j] * flows[j];
    }
    pump.getPumpChart().setCurves(new double[4], new double[] {1500.0}, new double[][] {flows}, new double[][] {heads},
        new double[][] {{65.0, 70.0, 80.0, 81.0, 72.0}});
    pump.getPumpChart().setHeadUnit("meter");
    pump.setSpeed(speed);
    return pump;
  }

  /** Resolve flow near shutoff, and reject a closed vendor curve without a valid zero-flow point. */
  @Test
  void nearShutoffAndMissingShutoffData() {
    SystemInterface oil = oil();
    double density = oil.getDensity("kg/m3");
    double barPerMeter = density * 9.80665 / 1.0e5;
    Pump pump = pump(1500.0);
    LoopedPipeNetwork network = new LoopedPipeNetwork("low flow");
    network.setFluidTemplate(oil);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.addSourceNode("tank", 3.0, 0.0);
    network.addFixedPressureSinkNode("header", 3.0 + 181.0 * barPerMeter);
    NetworkPipe edge = network.addPumpWithCurve("tank", "header", "pump", pump);
    network.run();
    assertTrue(network.isConverged());
    assertEquals("CHECK_VALVE_CLOSED", edge.getPumpOperatingStatus());
    network.setNodePressure("header", 3.0 + 179.9 * barPerMeter);
    network.run();
    assertTrue(network.isConverged());
    assertEquals(Math.sqrt(0.1 / 2.0e-5), network.getPipeFlowRate("pump") / density, 0.01);
    assertEquals(179.9, edge.getPumpHeadM(), 1.0e-6);

    pump.getPumpChart().setReferenceCurve(PumpReferenceCurve.table(1500.0, new double[] {100.0, 1000.0},
        new double[] {179.8, 160.0}, new double[] {70.0, 80.0}, null, 0.0, null));
    network.setNodePressure("header", 3.0 + 181.0 * barPerMeter);
    network.run();
    assertFalse(network.isConverged());
    assertEquals("SHUTOFF_HEAD_UNAVAILABLE", edge.getPumpOperatingStatus());
    assertTrue(Double.isNaN(edge.getPumpDischargePressurePa()));
  }

  /** Check minor losses and a measured Kv characteristic at a specified flow. */
  @Test
  void fittingAndLiquidValveLosses() {
    SystemInterface oil = oil();
    double density = oil.getDensity("kg/m3");
    double q = 400.0;
    LoopedPipeNetwork network = new LoopedPipeNetwork("losses");
    network.setFluidTemplate(oil);
    network.setSolverType(LoopedPipeNetwork.SolverType.NEWTON_RAPHSON);
    network.addSourceNode("in", 30.0, 0.0);
    network.addJunctionNode("v");
    network.addJunctionNode("k");
    network.addSinkNode("out", q * density);
    NetworkPipe pipe = network.addPipe("in", "v", "pipe", 100.0, 0.4, 4.5e-5);
    pipe.addFitting("bend", 30.0);
    assertTrue(pipe.addStandardFitting("valve_gate_open"));
    neqsim.process.equipment.pipeline.Fittings snapshot = pipe.getFittings();
    snapshot.getFittingsList().get(0).setLtoD(300.0);
    snapshot.clear();
    assertEquals(38.0, pipe.getFittings().getTotalLdRatio(), 0.0);
    NetworkPipe fixed = network.addFixedLoss("v", "k", "K", 0.4, 3.0);
    NetworkPipe valve = network.addChoke("k", "out", "valve", 1200.0, 50.0);
    valve.setChokeOpeningCurve(new double[] {0.0, 50.0, 100.0}, new double[] {0.0, 300.0, 1200.0});
    network.run();
    assertTrue(network.isConverged());
    double velocity = q / 3600.0 / (Math.PI * 0.4 * 0.4 / 4.0);
    assertEquals(3.0 * density * velocity * velocity / 2.0, fixed.getHeadLoss(), 1.0e-6);
    assertEquals(friction(q, 0.4, 115.2, density, oil.getViscosity("kg/msec")), pipe.getHeadLoss(), 1.0e-6);
    assertEquals(100.0 * density * Math.pow(q / 300.0, 2), valve.getHeadLoss(), 1.0e-5);
    LoopedPipeNetwork restored = LoopedPipeNetwork.fromJson(network.toJson());
    restored.setFluidTemplate(oil);
    restored.run();
    assertTrue(restored.isConverged());
    assertEquals(network.getNodePressure("out"), restored.getNodePressure("out"), 1.0e-8);
  }

  /**
   * Darcy-Weisbach pressure loss using the Haaland friction factor with linear transition.
   *
   * @param q actual volumetric flow in cubic metres per hour
   * @param diameter pipe bore in metres
   * @param length pipe length in metres
   * @param density liquid density in kg per cubic metre
   * @param viscosity liquid viscosity in Pa s
   * @return friction pressure drop in Pa
   */
  private static double friction(double q, double diameter, double length, double density, double viscosity) {
    double velocity = q / 3600.0 / (Math.PI * diameter * diameter / 4.0);
    double reynolds = density * velocity * diameter / viscosity;
    double factor = 64.0 / reynolds;
    if (reynolds >= 2300.0) {
      double turbulent = Math
          .pow(-1.8 * Math.log10(Math.pow(4.5e-5 / diameter / 3.7, 1.11) + 6.9 / Math.max(reynolds, 4000.0)), -2.0);
      factor = reynolds >= 4000.0 ? turbulent
          : 64.0 / 2300.0 + (turbulent - 64.0 / 2300.0) * (reynolds - 2300.0) / 1700.0;
    }
    return factor * length / diameter * density * velocity * velocity / 2.0;
  }

  /** @return liquid n-decane at the pump suction pressure and temperature */
  private static SystemInterface oil() {
    SystemInterface fluid = new SystemSrkEos(293.15, 3.0);
    fluid.addComponent("nC10", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }
}
