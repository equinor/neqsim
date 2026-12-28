package neqsim.process.processmodel.processmodules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.absorber.SimpleTEGAbsorber;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.StreamSaturatorUtil;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/** Regression checks for a once-through TEG design with a saturated methane feed (Colab 884). */
class GlycolDehydrationlModuleTest {
  private static final String DEW_POINT = "water dew point specification";

  @Test
  void validatesNamesAndConvertsOnlyCompatibleUnits() {
    GlycolDehydrationlModule module = new GlycolDehydrationlModule("TEG");
    module.setProperty(DEW_POINT, -10.0, "C");
    assertEquals(263.15, module.waterDewPontSpecification, 1e-10);
    module.setProperty("designGasFeedTemperature", 25, "C");
    assertEquals(298.15, module.designGasFeedTemperature, 1e-10);
    module.setProperty("flashPressure", 4.0, "bara");
    assertEquals(4.0, module.getFlashPressure());
    assertThrows(IllegalArgumentException.class, () -> module.setSpecification("water content", 50));
    assertThrows(IllegalArgumentException.class, () -> module.setProperty(DEW_POINT, 10, "Pa"));
    assertThrows(IllegalArgumentException.class, () -> module.setProperty("flashPressure", 10, "C"));
    assertThrows(IllegalArgumentException.class, () -> module.setProperty("reboilerTemperature", Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> module.setSpecification(DEW_POINT, -10));
    assertEquals(263.15, module.waterDewPontSpecification, 1e-10);
  }

  @Test
  void bothSettingPathsReportTheActualContactorProduct() {
    GlycolDehydrationlModule direct = runCase(true, -10.0, 205.0);
    GlycolDehydrationlModule property = runCase(false, -10.0, 205.0);
    assertEquals(77.83, ppm(direct), 0.2);
    assertEquals(ppm(direct), ppm(property), 1e-5);
    assertEquals(6651.0, circulation(direct), 2.0);
    assertEquals(circulation(direct), circulation(property), 1e-5);
    GlycolDehydrationlModule colder = runCase(true, -20.0, 205.0);
    assertEquals(45.12, ppm(colder), 0.2);
    assertTrue(circulation(colder) > circulation(direct));
    GlycolDehydrationlModule coolerReboiler = runCase(false, -10.0, 180.0);
    assertTrue(purity(coolerReboiler) < purity(property));
    assertNotNull(coolerReboiler.getRegenerationWarning());
    assertTrue(coolerReboiler.getRegenerationWarning().contains("Regeneration is not recycled"));
  }

  private static GlycolDehydrationlModule runCase(boolean direct, double dewPointC, double reboilerC) {
    StreamSaturatorUtil saturator = new StreamSaturatorUtil("saturator", gas(0.1, 5.0));
    saturator.run();
    GlycolDehydrationlModule module = new GlycolDehydrationlModule("TEG");
    module.addInputStream("gasStreamToAbsorber", saturator.getOutletStream());
    module.addInputStream("strippingGas", gas(0.0, 0.005));
    module.setSpecification("number of theoretical stages", 1.5);
    module.setSpecification("designStandardGasFlowRate", 5.0e6);
    module.setSpecification("designGasFeedTemperature", 303.15);
    module.setSpecification("flashPressure", 5.0);
    module.setSpecification("regenerationPressure", 1.21325);
    if (direct) {
      module.setSpecification(DEW_POINT, 273.15 + dewPointC);
      module.setSpecification("reboilerTemperature", 273.15 + reboilerC);
    } else {
      module.setProperty(DEW_POINT, dewPointC, "C");
      module.setProperty("reboilerTemperature", 273.15 + reboilerC);
    }
    StreamInterface outlet = module.getOutputStream("gasStreamFromAbsorber");
    module.run();
    SimpleTEGAbsorber absorber = module.absorbtionColumn;
    assertSame(outlet, absorber.getGasOutStream());
    assertSame(outlet, module.getOutputStream("gasStreamFromAbsorber"));
    double inletWater = water(saturator.getOutletStream()) + water(absorber.getSolventInStream());
    assertEquals(inletWater, water(outlet) + water(absorber.getSolventOutStream()), 1e-8);
    return module;
  }

  private static double water(StreamInterface stream) {
    return stream.getFluid().getComponent("water").getNumberOfmoles();
  }

  private static double ppm(GlycolDehydrationlModule module) {
    return module.getOutputStream("gasStreamFromAbsorber").getFluid().getPhase(0).getComponent("water").getx() * 1e6;
  }

  private static double circulation(GlycolDehydrationlModule module) {
    return module.absorbtionColumn.getSolventInStream().getFlowRate("kg/hr");
  }

  private static double purity(GlycolDehydrationlModule module) {
    return module.getOutputStream("liquidFromStripper").getFluid().getPhase(0).getWtFrac("TEG");
  }

  private static Stream gas(double water, double rate) {
    SystemSrkCPAstatoil fluid = new SystemSrkCPAstatoil(303.15, 70.0);
    fluid.addComponent("methane", 100.0);
    fluid.addComponent("water", water);
    fluid.addComponent("TEG", 0.0);
    fluid.createDatabase(true);
    fluid.setMultiPhaseCheck(true);
    fluid.setMixingRule(10);
    fluid.setTotalFlowRate(rate, "MSm^3/day");
    Stream stream = new Stream("gas", fluid);
    stream.run();
    return stream;
  }
}
