package neqsim.process.equipment.pump;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.capacity.PumpCapacityStrategy;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Reference checks for pump pressure rise, ESP gas handling and power units.
 *
 * @author neqsim
 */
class PumpPhysicsRegressionTest {
  /**
   * Creates a run feed stream of one liquid, optionally with methane as free gas.
   *
   * @param liquid component name
   * @param gasMoleFraction mole fraction of methane
   * @return the feed stream
   */
  private static Stream feed(String liquid, double gasMoleFraction) {
    SystemInterface fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent(liquid, 1.0 - gasMoleFraction);
    if (gasMoleFraction > 0.0) {
      fluid.addComponent("methane", gasMoleFraction);
    }
    fluid.setMixingRule("classic");
    Stream stream = new Stream("feed", fluid);
    stream.setFlowRate(20000.0, "kg/hr");
    stream.run();
    return stream;
  }

  /** With the same chart head the pressure rise is proportional to the inlet density. */
  @Test
  void pressureRiseFollowsDensity() {
    double[] riseOverDensity = new double[2];
    String[] liquids = {"water", "n-hexane"};
    for (int i = 0; i < 2; i++) {
      Stream inlet = feed(liquids[i], 0.0);
      Pump pump = new Pump("pump", inlet);
      pump.getPumpChart().setCurves(new double[] {18.0, 298.15, 1.0, 1.0, 998.0}, new double[] {1000.0},
          new double[][] {{5.0, 20.0, 40.0, 60.0}}, new double[][] {{100.0, 100.0, 100.0, 100.0}},
          new double[][] {{70.0, 70.0, 70.0, 70.0}});
      pump.getPumpChart().setHeadUnit("meter");
      pump.setSpeed(1000.0);
      pump.run();
      double rise = pump.getOutletStream().getPressure("bara") - inlet.getPressure("bara");
      riseOverDensity[i] = rise / inlet.getFluid().getDensity("kg/m3");
    }
    assertEquals(riseOverDensity[0], riseOverDensity[1], 0.02 * riseOverDensity[0]);
  }

  /** Free gas is detected, and the power with the default efficiency is near the hydraulic power. */
  @Test
  void espSeesGasAndHasSanePower() {
    Stream inlet = feed("n-heptane", 0.065);
    ESPPump esp = new ESPPump("esp", inlet);
    esp.run();
    assertTrue(esp.getGasVoidFraction() > 0.0 && esp.getGasVoidFraction() < 0.3);
    double rise = esp.getOutletStream().getPressure("Pa") - inlet.getPressure("Pa");
    double hydraulic = inlet.getFlowRate("m3/hr") / 3600.0 * rise;
    assertTrue(esp.getPower() >= hydraulic && esp.getPower() < 2.0 * hydraulic);
  }

  /** Too much free gas locks the pump: no pressure rise and no stale power. */
  @Test
  void espGasLocks() {
    Stream inlet = feed("n-heptane", 0.3);
    ESPPump esp = new ESPPump("esp", inlet);
    esp.run();
    assertTrue(esp.isGasLocked());
    assertEquals(0.0, esp.getPower(), 1e-9);
  }

  /** Power utilization of the strategy compares kW with kW. */
  @Test
  void strategyPowerLimitIsInKilowatt() {
    Stream inlet = feed("water", 0.0);
    Pump pump = new Pump("pump", inlet);
    pump.setOutletPressure(60.0);
    pump.run();
    pump.autoSize(1.2);
    double design = new PumpCapacityStrategy().getConstraints(pump).get("power").getDesignValue();
    assertEquals(1.44 * pump.getPower("kW"), design, 0.01 * design);
  }

  /** NPSH utilization passes 100 % when the available NPSH drops below the required one with margin. */
  @Test
  void npshUtilizationRisesWhenMarginShrinks() {
    double[] utilization = new double[2];
    double[] pressures = {10.0, 1.1};
    for (int i = 0; i < 2; i++) {
      Stream inlet = feed("n-hexane", 0.0);
      inlet.setPressure(pressures[i], "bara");
      inlet.run();
      Pump pump = new Pump("pump", inlet);
      pump.setCheckNPSH(true);
      pump.setOutletPressure(20.0);
      pump.run();
      pump.autoSize(1.2);
      utilization[i] = pump.getCapacityConstraints().get("npshMargin").getUtilization();
      assertEquals(pump.getNPSHMargin() * pump.getNPSHRequired() / pump.getNPSHAvailable(), utilization[i], 1e-6);
    }
    assertTrue(utilization[1] > utilization[0]);
  }

  /** Correction factors against published check points: efficiency down 12 % at B = 3 and over 30 % at B = 7. */
  @Test
  void viscosityFactorsMatchPublishedCheckPoints() {
    double[][] expected = {{3.0, 0.984, 0.880}, {7.0, 0.908, 0.665}, {10.0, 0.848, 0.540}};
    double flow = 200.0;
    double head = 60.0;
    double speed = 2950.0;
    for (double[] row : expected) {
      // B = 26.6 nu^0.5 H^0.0625 / (Q^0.375 N^0.25) with H in ft and Q in gpm, solved for nu.
      double root = row[0] * Math.pow(flow * 4.40287, 0.375) * Math.pow(speed, 0.25)
          / (26.6 * Math.pow(head * 3.28084, 0.0625));
      PumpChart chart = new PumpChart();
      chart.calculateViscosityCorrection(root * root, flow, head, speed);
      assertEquals(row[1], chart.getFlowCorrectionFactor(), 0.002);
      assertEquals(row[1], chart.getHeadCorrectionFactor(), 0.002);
      assertEquals(row[2], chart.getEfficiencyCorrectionFactor(), 0.002);
    }
  }
}
