package neqsim.process.equipment.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Static-enthalpy and gravitational-potential balance in adiabatic risers and downcomers.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PipeBeggsAndBrillsGravityEnergyTest {
  /** Gravity changes sign on descent and vanishes horizontally, independently of segmentation and electrical heat. */
  @Test
  void adiabaticWaterRetainsGravityAndElectricalEnergyBalance() {
    for (double elevation : new double[] {-2000.0, 0.0, 2000.0}) {
      for (int increments : new int[] {1, 20}) {
        for (double heating : new double[] {0.0, 100.0}) {
          SystemPrEos fluid = new SystemPrEos(353.15, 300.0);
          fluid.addComponent("water", 1.0);
          fluid.setMixingRule("classic");
          fluid.setTotalFlowRate(10.0, "kg/sec");
          Stream feed = new Stream("water", fluid);
          feed.run();
          PipeBeggsAndBrills pipe = pipe(feed, elevation, increments);
          pipe.setDirectElectricalHeatingPowerPerMeter(heating);
          pipe.run();
          double change = pipe.getOutletStream().getFluid().getEnthalpy("J/kg") - feed.getFluid().getEnthalpy("J/kg");
          assertEquals(heating * 2000.0 / 10.0 - 9.80665 * elevation, change, 0.02);
        }
      }
    }
  }

  /** A valid coarse-cell two-phase PH endpoint must not be replaced by the constant-Cp fallback. */
  @Test
  void flashingWellClosesEnergyOnCoarseAndRefinedMeshes() {
    SystemPrEos fluid = new SystemPrEos(353.15, 200.0);
    String[] names = {"nitrogen", "CO2", "methane", "ethane", "propane", "i-butane", "n-butane", "i-pentane",
        "n-pentane", "n-hexane", "n-heptane", "n-octane", "n-nonane", "nC10"};
    double[] amounts = {0.5, 1, 45, 5, 5, 2, 3, 2, 2, 5, 8, 10, 6, 5.5};
    for (int index = 0; index < names.length; index++) {
      fluid.addComponent(names[index], amounts[index]);
    }
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    fluid.setTotalFlowRate(20000.0, "kg/hr");
    Stream feed = new Stream("well feed", fluid);
    feed.run();
    for (int increments : new int[] {1, 20, 40}) {
      PipeBeggsAndBrills pipe = pipe(feed, 2000.0, increments);
      pipe.run();
      double change = pipe.getOutletStream().getFluid().getEnthalpy("J/kg") - feed.getFluid().getEnthalpy("J/kg");
      assertEquals(-9.80665 * 2000.0, change, 0.02);
    }
  }

  /**
   * Create an adiabatic line with prescribed elevation and mesh.
   *
   * @param feed inlet stream
   * @param elevation net elevation change in m
   * @param increments uniform segment count
   * @return unexecuted pipe
   */
  private static PipeBeggsAndBrills pipe(Stream feed, double elevation, int increments) {
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("gravity", feed);
    pipe.setLength(2000.0);
    pipe.setElevation(elevation);
    pipe.setDiameter(0.1);
    pipe.setNumberOfIncrements(increments);
    pipe.setHeatTransferMode(PipeBeggsAndBrills.HeatTransferMode.ADIABATIC);
    return pipe;
  }

  @Test
  void horizontalExpansionConservesEnthalpyWithEitherLegacyJtSetting() {
    for (boolean flag : new boolean[] {false, true}) {
      PipeBeggsAndBrills line = horizontalGasLine(8.0, flag);
      line.setRunIsothermal(false);
      line.run();
      assertEquals(flag, line.isIncludeJouleThomsonEffect());
      assertEquals(27.19, line.getOutletStream().getTemperature("C"), 0.05);
      assertEquals(line.getInletStream().getFluid().getEnthalpy("J/kg"),
          line.getOutletStream().getFluid().getEnthalpy("J/kg"), 0.02);
    }
  }

  @Test
  void heatLossMatchesIntegratedWallFluxWithEitherLegacyJtSetting() {
    for (boolean flag : new boolean[] {false, true}) {
      PipeBeggsAndBrills line = horizontalGasLine(5.0, flag);
      line.setConstantSurfaceTemperature(5.0, "C");
      line.setHeatTransferCoefficient(8.0);
      line.run();
      double[] temperatures = line.getTemperatureProfile();
      assertEquals(41, temperatures.length);
      // Independent trapezoidal integration of U pi D (T - T_wall) dx in W.
      double loss = 0.0;
      for (int i = 1; i < temperatures.length; i++) {
        loss += 8.0 * Math.PI * 0.5 * 1250.0 * ((temperatures[i - 1] + temperatures[i]) / 2.0 - 278.15);
      }
      assertEquals(loss,
          line.getInletStream().getFluid().getEnthalpy() - line.getOutletStream().getFluid().getEnthalpy(),
          0.002 * loss);
    }
  }

  private PipeBeggsAndBrills horizontalGasLine(double rate, boolean flag) {
    SystemSrkEos gas = new SystemSrkEos(303.15, 100.0);
    gas.addComponent("nitrogen", 0.01);
    gas.addComponent("CO2", 0.01);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.05);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");
    gas.setTotalFlowRate(rate, "MSm3/day");
    Stream feed = new Stream("feed", gas);
    feed.run();
    PipeBeggsAndBrills line = new PipeBeggsAndBrills("export", feed);
    line.setLength(50000.0);
    line.setDiameter(0.5);
    line.setElevation(0.0);
    line.setPipeWallRoughness(15.0e-6);
    line.setNumberOfIncrements(40);
    line.setIncludeJouleThomsonEffect(flag);
    return line;
  }
}
