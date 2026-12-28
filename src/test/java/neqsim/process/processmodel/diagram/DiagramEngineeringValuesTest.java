package neqsim.process.processmodel.diagram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import neqsim.process.equipment.heatexchanger.Cooler;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemSrkEos;
import org.junit.jupiter.api.Test;

/** Tests the values that the revision comparison reads. */
class DiagramEngineeringValuesTest {
  /** A temperature given in Celsius is compared in the unit of its name. */
  @Test
  void convertsOutletTemperatureToKelvin() {
    SystemSrkEos fluid = new SystemSrkEos(330.0, 40.0);
    fluid.addComponent("methane", 1.0);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("FEED", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    Cooler cooler = new Cooler("E-1", feed);
    assertFalse(DiagramEngineeringValues.read(cooler).containsKey("design.outletTemperature_K"));
    cooler.setOutletTemperature(35.0, "C");
    cooler.run();
    assertEquals(308.15, DiagramEngineeringValues.read(cooler).get("design.outletTemperature_K"), 1.0e-9);
  }
}
