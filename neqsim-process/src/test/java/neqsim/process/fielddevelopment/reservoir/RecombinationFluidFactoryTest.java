package neqsim.process.fielddevelopment.reservoir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests that the surface rate and ratio definitions describe the same well stream. */
class RecombinationFluidFactoryTest {
  private static SystemInterface fluid(String[] names, double[] moles) {
    SystemInterface fluid = new SystemSrkEos(288.15, 1.01325);
    for (int i = 0; i < names.length; i++) {
      fluid.addComponent(names[i], moles[i]);
    }
    fluid.setMixingRule("classic");
    fluid.init(0);
    return fluid;
  }

  private static double massRate(String rateBasis, String gasRatioType, double rate, double gasRatio) {
    SystemInterface template = fluid(new String[] {"methane", "n-heptane", "water"}, new double[] {0.6, 0.3, 0.1});
    SystemInterface gas = fluid(new String[] {"methane"}, new double[] {1.0});
    SystemInterface oil = fluid(new String[] {"n-heptane"}, new double[] {1.0});
    return new RecombinationFluidFactory(template, gas, oil).setRateBasis(rateBasis).setWaterRatioType("WCT")
        .setGasRatioType(gasRatioType).createWellStream(rate, 0.45, gasRatio, 0.0).getFlowRate("kg/sec");
  }

  /** 550 Sm3/d oil, 450 Sm3/d water and 110 000 Sm3/d gas written with every supported oil-well definition. */
  @Test
  void gasOilAndGasLiquidRatiosUseTheirOwnReferenceRate() {
    double reference = massRate("OIL", "GOR", 550.0, 200.0);
    assertEquals(reference, massRate("LIQ", "GOR", 1000.0, 200.0), 1.0e-8 * reference);
    assertEquals(reference, massRate("LIQ", "GLR", 1000.0, 110.0), 1.0e-8 * reference);
    assertEquals(reference, massRate("OIL", "GLR", 550.0, 110.0), 1.0e-8 * reference);
  }
}
