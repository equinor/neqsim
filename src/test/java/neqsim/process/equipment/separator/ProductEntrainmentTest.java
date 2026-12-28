package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Checks carry-over against the free aqueous inventory in a predominantly oil feed. */
class ProductEntrainmentTest {
  /**
   * A product specification requires a fraction of the final product, limited by available water.
   *
   * @param waterRate added water in kg/h, including any water that dissolves in oil
   * @param basis quantity used to specify carry-over
   * @param reference feed or product
   * @param fraction requested fraction
   */
  @ParameterizedTest
  @CsvSource({"2000,volume,product,0.01", "2000,mass,product,0.01", "500,mole,product,0.01", "500,volume,product,0.01",
      "500,mass,product,0.01", "500,mole,product,1.0", "2000,volume,feed,0.01"})
  void limitsTransferToAvailablePhase(double waterRate, String basis, String reference, double fraction) {
    SystemInterface fluid = new SystemSrkCPAstatoil(333.15, 5.0);
    fluid.addComponent("n-heptane", 30000.0, "kg/hr");
    fluid.addComponent("nC10", 70000.0, "kg/hr");
    fluid.addComponent("water", waterRate, "kg/hr");
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("feed", fluid);
    feed.run();
    fluid = feed.getFluid();
    fluid.initPhysicalProperties("density");
    PhaseInterface oil = fluid.getPhase("oil");
    PhaseInterface water = fluid.getPhase("aqueous");
    double available = water.getFlowRate("kg/hr");
    double expected = fraction * available;
    if ("product".equals(reference) && fraction < 1.0) {
      double required = oil.getFlowRate("kg/hr") * fraction / (1.0 - fraction);
      if ("volume".equals(basis)) {
        required *= water.getDensity("kg/m3") / oil.getDensity("kg/m3");
      } else if ("mole".equals(basis)) {
        required *= water.getMolarMass() / oil.getMolarMass();
      }
      expected = Math.min(required, available);
    }

    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", feed);
    separator.setEntrainment(fraction, basis, reference, "aqueous", "oil");
    separator.run();
    double oilRate = separator.getOilOutStream().getFlowRate("kg/hr");
    double waterOut = separator.getWaterOutStream().getFlowRate("kg/hr");
    assertEquals(available - expected, waterOut, 1.0e-4);
    assertEquals(100000.0 + waterRate, oilRate + waterOut, 1.0e-4);
    assertTrue(Double.isFinite(separator.getFluid().getPhase("aqueous").getComponent("water").getx()));
  }
}
