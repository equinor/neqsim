package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.pipeline.AdiabaticPipe;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.tank.Tank;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Hot water transfer with illustrative performance data.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PumpCavitationTest {
  private static final double[][] CURVE = {{0.4, 0.5, 0.6}, {0.8, 0.85, 0.9}, {1.0, 0.97, 0.98}, {1.2, 1.0, 1.0}};

  /**
   * Creates a vented tank with one square metre of cross section and 80 C water.
   *
   * @param height initial liquid height in metres
   * @return initialized tank
   */
  private Tank tank(double height) {
    SystemSrkCPAstatoil water = new SystemSrkCPAstatoil(353.15, 1.01325);
    water.addComponent("water", 1.0);
    water.setMixingRule(10);
    Stream feed = new Stream("makeup", water);
    feed.setFlowRate(10000.0, "kg/hr");
    feed.run();
    Tank tank = new Tank("supply", feed);
    tank.setTotalVolume(6.0, Math.sqrt(4.0 / Math.PI));
    tank.setVentPressure(1.01325);
    tank.setInitialLiquidLevel(height / 6.0);
    tank.run();
    tank.getLiquidOutStream().setFlowRate(100.0, "m3/hr");
    tank.getLiquidOutStream().run();
    return tank;
  }

  /**
   * Connects a horizontal or descending line.
   *
   * @param inlet source
   * @param length pipe length in metres
   * @param elevation inlet elevation in metres
   * @return solved line
   */
  private AdiabaticPipe pipe(StreamInterface inlet, double length, double elevation) {
    AdiabaticPipe line = new AdiabaticPipe("line " + length, inlet);
    line.setDiameter(0.1);
    line.setLength(length);
    line.setPipeWallRoughness(0.000045);
    line.setInletElevation(elevation);
    line.run();
    return line;
  }

  /**
   * Defines the pump curve at the reference speed.
   *
   * @param inlet suction line outlet
   * @return nominal pump
   */
  private Pump pump(StreamInterface inlet) {
    Pump pump = new Pump("transfer", inlet);
    pump.setSpeed(3000.0);
    pump.getPumpChart().setCurves(new double[0], new double[] {3000.0}, new double[][] {{50, 75, 100, 125, 150}},
        new double[][] {{65, 58.75, 50, 38.75, 25}}, new double[][] {{55, 73.75, 80, 73.75, 55}});
    pump.getPumpChart().setHeadUnit("meter");
    pump.getPumpChart().setNPSHCurve(new double[][] {{2.5, 3.125, 4, 5.125, 6.5}});
    return pump;
  }

  /** Checks NPSH3, power, input validation and recovery without modifying the original map. */
  @Test
  void referencePoint() {
    Pump p = pump(tank(2.0).getLiquidOutStream());
    p.run();
    double power = p.getPower();
    double rise = p.getOutletStream().getPressure() - p.getInletStream().getPressure();
    p.setSuctionLiquidHeight(p.getNPSHRequired() - p.getNPSHAvailable());
    p.setCavitationCurve(CURVE);
    assertTrue(p.needRecalculation());
    p.run();
    assertEquals(0.97 * rise, p.getOutletStream().getPressure() - p.getInletStream().getPressure(), 1e-6);
    assertEquals(78.4, p.getIsentropicEfficiency(), 0.01);
    assertEquals(power * 0.97 / 0.98, p.getPower(), 0.01);
    assertThrows(IllegalArgumentException.class, () -> p.setCavitationCurve(new double[][] {{1, 0, 1}, {2, 1, 1}}));
    p.setCavitationCurve(null);
    p.run();
    assertEquals(power, p.getPower(), 0.01);
  }

  /**
   * Solves for flow against a receiver at 5 bara. At low level, cavitation limits the gain from added speed.
   */
  @Test
  void deliveryAgainstBackpressure() {
    double[][] expected = {{68.05, 91.29, 100.06}, {71.29, 95.29, 109.96}, {75.39, 98.40, 118.17}};
    double[] heights = {0.5, 2.0, 4.0};
    for (int i = 0; i < heights.length; i++) {
      Tank tank = tank(heights[i]);
      StreamInterface outlet = tank.getLiquidOutStream();
      for (int j = 0; j < 3; j++) {
        double low = 60.0;
        double high = 125.0;
        double flow = 0.0;
        double pressure = 0.0;
        for (int step = 0; step < 13; step++) {
          flow = (low + high) / 2;
          outlet.setFlowRate(flow, "m3/hr");
          outlet.run();
          AdiabaticPipe suction = pipe(outlet, 25, tank.getLiquidHeight());
          Pump p = pump(suction.getOutletStream());
          p.setSpeed(2700 + 300 * j);
          p.setCavitationCurve(CURVE);
          p.run();
          pressure = pipe(p.getOutletStream(), 100, 0).getOutletStream().getPressure();
          if (pressure > 5.0) {
            low = flow;
          } else {
            high = flow;
          }
        }
        assertEquals(5.0, pressure, 0.003);
        assertEquals(expected[i][j], flow, 0.5);
      }
    }
  }

  /** Checks a drawdown and speed ramp with flow held by a downstream controller. */
  @Test
  void drawdown() {
    Tank tank = tank(3.5);
    tank.setCalculateSteadyState(false);
    AdiabaticPipe suction = pipe(tank.getLiquidOutStream(), 25, tank.getLiquidHeight());
    Pump p = pump(suction.getOutletStream());
    p.setCavitationCurve(CURVE);
    p.setCalculateSteadyState(false);
    p.setDynamicSpeed(2700);
    p.setSpeedRampRate(10);
    p.setSpeed(3300);
    double previousHeight = tank.getLiquidHeight();
    for (int i = 0; i < 7; i++) {
      if (i == 5) {
        tank.getLiquidOutStream().setFlowRate(70.0, "m3/hr");
        p.setSpeed(2700);
      }
      UUID id = UUID.randomUUID();
      tank.runTransient(20, id);
      tank.getLiquidOutStream().run(id);
      suction.setInletElevation(tank.getLiquidHeight());
      suction.run(id);
      p.runTransient(20, id);
      assertTrue(tank.getLiquidHeight() < previousHeight);
      previousHeight = tank.getLiquidHeight();
      AdiabaticPipe discharge = pipe(p.getOutletStream(), 100, 0);
      double q = suction.getOutletStream().getFlowRate("m3/hr");
      double rpm = p.getDynamicSpeed();
      assertEquals(i < 5 ? 100.0 : 70.0, q, 0.1);
      assertEquals(p.getPower(), p.getDynamicPower(), 0.01);
      double ratio = p.getNPSHAvailable() / p.getNPSHRequired();
      double nominal = p.getPumpChart().getEfficiency(q, rpm);
      assertEquals(p.getPumpChart().getNPSHRequired(q, rpm), p.getNPSHRequired(), 1e-8);
      assertEquals(p.getOutletStream().getPressure(), p.getDynamicOutletPressure(), 1e-8);
      assertTrue(discharge.getOutletStream().getPressure() < p.getOutletStream().getPressure());
      assertEquals(tank.getLiquidOutStream().getFlowRate("kg/hr"), discharge.getOutletStream().getFlowRate("kg/hr"),
          0.01);
      if (i == 4) {
        assertTrue(ratio < 1);
        assertTrue(p.getIsentropicEfficiency() < nominal);
      }
      if (i == 0 || i == 6) {
        assertTrue(ratio >= 1.2);
        assertEquals(nominal, p.getIsentropicEfficiency(), 1e-6);
      }
    }
  }
}
