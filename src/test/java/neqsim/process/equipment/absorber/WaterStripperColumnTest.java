package neqsim.process.equipment.absorber;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Tests the water removal in {@link WaterStripperColumn} (NeqSim-Colab issue 798).
 *
 * @author ESOL
 * @version 1.0
 */
class WaterStripperColumnTest {

  /**
   * Makes a stream at 200 C and 1.2 bara.
   *
   * @param name stream name
   * @param methane moles of methane
   * @param water moles of water
   * @param teg moles of TEG
   * @param flow flow
   * @param unit unit of the flow
   * @return solved stream
   */
  private static Stream feed(String name, double methane, double water, double teg, double flow, String unit) {
    SystemInterface fluid = new SystemSrkCPAstatoil(473.15, 1.2);
    fluid.addComponent("methane", methane);
    fluid.addComponent("water", water);
    fluid.addComponent("TEG", teg);
    fluid.setMixingRule(10);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, unit);
    stream.run();
    return stream;
  }

  /**
   * Strips 6,000 kg/h glycol with 98.5 wt% TEG in three ideal stages.
   *
   * @param gasRate methane in Sm3/h
   * @return the column
   */
  private static WaterStripperColumn strip(double gasRate) {
    WaterStripperColumn column = new WaterStripperColumn("stripper");
    column.addSolventInStream(feed("rich", 1.0e-10, 1.5 / 18.015, 98.5 / 150.17, 6000.0, "kg/hr"));
    column.addGasInStream(feed("gas", 1.0, 1.0e-10, 1.0e-10, gasRate, "Sm3/hr"));
    column.setNumberOfStages(3);
    column.setStageEfficiency(1.0);
    column.run();
    return column;
  }

  /**
   * Gets the TEG content.
   *
   * @param stream glycol stream
   * @return TEG in wt%
   */
  private static double teg(StreamInterface stream) {
    SystemInterface fluid = stream.getFluid();
    double mass = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      mass += fluid.getComponent(i).getNumberOfmoles() * fluid.getComponent(i).getMolarMass();
    }
    return 100.0 * fluid.getComponent("TEG").getNumberOfmoles() * fluid.getComponent("TEG").getMolarMass() / mass;
  }

  /**
   * Compares with the separate stage model in the issue, at constant 200 C.
   *
   * @param gasRate methane in Sm3/h
   * @param expected TEG in the lean glycol in wt%
   */
  @ParameterizedTest
  @CsvSource({"1, 98.853", "20, 99.394", "60, 99.703", "150, 99.901", "400, 99.981"})
  void leanGlycolFollowsTheStrippingGas(double gasRate, double expected) {
    double lean = teg(strip(gasRate).getLiquidOutStream());
    assertEquals(expected, lean, 0.1);
    // The shortcut uses one gas and liquid flow for the whole column: within 16 % of the water that is left.
    assertEquals(100.0 - expected, 100.0 - lean, 0.16 * (100.0 - expected) + 0.002);
  }

  /** The limit at unit stripping factor is finite and varies smoothly with stage count. */
  @Test
  void strippingFactorLimits() {
    for (int stages : new int[] {1, 3, 6}) {
      assertEquals(stages / (stages + 1.0), SimpleTEGAbsorber.kremserEfficiency(1.0, stages), 1.0e-12);
      assertEquals(0.0, SimpleTEGAbsorber.kremserEfficiency(1.0e-12, stages), 2.0e-12);
    }
  }

  @Test
  void balanceClosesAndNoGasGivesNoStripping() {
    WaterStripperColumn column = strip(60.0);
    double in = column.getSolventInStream().getFluid().getComponent("water").getNumberOfmoles();
    double out = column.getLiquidOutStream().getFluid().getComponent("water").getNumberOfmoles()
        + column.getGasOutStream().getFluid().getComponent("water").getNumberOfmoles();
    assertEquals(in, out, 1.0e-6 * in);
    assertTrue(column.calcStrippingFactor() > 1.0);
    // Before, at least 75 % of the water was removed in three stages, also without gas.
    assertTrue(teg(strip(0.01).getLiquidOutStream()) < 98.9);
  }
}
