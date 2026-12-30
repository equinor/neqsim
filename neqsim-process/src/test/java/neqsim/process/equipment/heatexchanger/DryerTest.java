package neqsim.process.equipment.heatexchanger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.database.NeqSimDataBase;

/**
 * Tests the mass balance, moisture target and energy use of the dryer.
 *
 * @author NeqSim team
 * @version 1.0
 */
@Isolated("One test switches the shared COMP table")
class DryerTest {
  /** With a given temperature the outlets differ, add up to the feed, and the moisture is reported. */
  @Test
  void givenTemperatureSplitsTheFeedInTwoDifferentOutlets() {
    Stream feed = glycolFeed(0.5);
    Dryer dryer = new Dryer("dryer", feed);
    dryer.setOutletTemperature(125.0, "C");
    dryer.setTargetMoistureContent(0.05);
    dryer.setThermalEfficiency(1.0);
    dryer.run();

    SystemInterface product = dryer.getDriedProductStream().getThermoSystem();
    SystemInterface vapor = dryer.getVaporStream().getThermoSystem();
    assertComponentBalance(feed.getThermoSystem(), product, vapor);
    assertTrue(product.getComponent("MEG").getz() > 2.0 * vapor.getComponent("MEG").getz());
    assertEquals(moisture(product), dryer.getProductMoistureContent(), 1.0e-12);
    assertTrue(dryer.getProductMoistureContent() > 0.05, "this temperature is too low for the target");

    double enthalpyIncrease = product.getEnthalpy() + vapor.getEnthalpy() - feed.getThermoSystem().getEnthalpy();
    assertEquals(dryer.getHeatDuty(), enthalpyIncrease, 1.0e-6 * dryer.getHeatDuty());
    double evaporatedWater = vapor.getComponent("water").getNumberOfmoles() * vapor.getComponent("water").getMolarMass()
        * 3600.0;
    assertEquals(dryer.getHeatDuty("kW") / evaporatedWater, dryer.getSpecificEnergy(), 1.0e-9);
  }

  /** Without a temperature the dryer finds the one that gives the target. A drier product needs a higher one. */
  @Test
  void findsTheTemperatureForTheTargetMoisture() {
    Stream feed = glycolFeed(0.5);
    double lastTemperature = 0.0;
    for (double target : new double[] {0.20, 0.10, 0.05}) {
      Dryer dryer = new Dryer("dryer", feed);
      dryer.setTargetMoistureContent(target);
      dryer.run();
      SystemInterface product = dryer.getDriedProductStream().getThermoSystem();
      assertEquals(target, moisture(product), 1.0e-6);
      assertComponentBalance(feed.getThermoSystem(), product, dryer.getVaporStream().getThermoSystem());
      assertTrue(product.getTemperature() > lastTemperature);
      assertTrue(Double.isNaN(dryer.getOutletTemperature()), "the result must not become a specification");
      lastTemperature = product.getTemperature();
    }
  }

  /** A feed that is dry enough is not heated, and the vapor outlet has no flow. */
  @Test
  void dryFeedIsNotHeated() {
    Stream feed = glycolFeed(0.5);
    Dryer dryer = new Dryer("dryer", feed);
    dryer.setTargetMoistureContent(0.9);
    dryer.run();
    assertEquals(0.0, dryer.getHeatDuty("kW"), 1.0e-6);
    assertEquals(1000.0, dryer.getDriedProductStream().getFlowRate("kg/hr"), 1.0e-6);
    assertEquals(0.0, dryer.getVaporStream().getFlowRate("kg/hr"), 1.0e-6);
    assertTrue(Double.isNaN(dryer.getSpecificEnergy()));
  }

  /** Pure water above its boiling point leaves as vapor only. A moisture target for it is not possible. */
  @Test
  void pureWaterGivesNoProduct() {
    Dryer dryer = new Dryer("dryer", glycolFeed(1.0));
    dryer.setOutletTemperature(120.0, "C");
    dryer.run();
    assertEquals(0.0, dryer.getDriedProductStream().getFlowRate("kg/hr"), 1.0e-6);
    assertEquals(1000.0, dryer.getVaporStream().getFlowRate("kg/hr"), 1.0e-6);
    assertTrue(Double.isNaN(dryer.getProductMoistureContent()));

    dryer.setOutletTemperature(Double.NaN);
    dryer.setTargetMoistureContent(0.05);
    assertTrue(assertThrows(IllegalStateException.class, dryer::run).getMessage().contains("cannot reach"));
  }

  /** The example in the guide: wet d-sorbitol to 5 % moisture. */
  @Test
  void driesSorbitolToTheTarget() {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      SystemInterface wetProduct = new SystemSrkEos(273.15 + 60.0, 1.01325);
      wetProduct.addComponent("water", 0.70);
      wetProduct.addComponent("d-sorbitol", 0.30);
      wetProduct.setMixingRule("classic");
      Stream feed = new Stream("Wet Feed", wetProduct);
      feed.setFlowRate(800.0, "kg/hr");
      feed.run();

      Dryer dryer = new Dryer("Drum Dryer", feed);
      dryer.setDryerType("drum");
      dryer.setTargetMoistureContent(0.05);
      dryer.setThermalEfficiency(0.85);
      dryer.run();
      assertEquals(0.05, dryer.getProductMoistureContent(), 1.0e-6);
      assertEquals(684.0, dryer.getDriedProductStream().getFlowRate("kg/hr"), 1.0);
      assertEquals(131.0, dryer.getDriedProductStream().getTemperature("C"), 1.0);
      assertComponentBalance(feed.getThermoSystem(), dryer.getDriedProductStream().getThermoSystem(),
          dryer.getVaporStream().getThermoSystem());
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }

  /** Wrong input stops with an error. */
  @Test
  void rejectsWrongInput() {
    Dryer dryer = new Dryer("dryer", glycolFeed(0.5));
    assertThrows(IllegalArgumentException.class, () -> dryer.setTargetMoistureContent(5.0));
    assertThrows(IllegalArgumentException.class, () -> dryer.setThermalEfficiency(0.0));
    dryer.setPressureDrop(2.0);
    assertThrows(IllegalStateException.class, dryer::run);
  }

  /**
   * Mass fraction of water.
   *
   * @param fluid fluid
   * @return mass fraction
   */
  private static double moisture(SystemInterface fluid) {
    return fluid.getComponent("water").getz() * fluid.getComponent("water").getMolarMass() / fluid.getMolarMass();
  }

  /**
   * Checks that both outlets together have the feed, component by component.
   *
   * @param feed feed fluid
   * @param first first outlet
   * @param second second outlet
   */
  private static void assertComponentBalance(SystemInterface feed, SystemInterface first, SystemInterface second) {
    for (int i = 0; i < feed.getNumberOfComponents(); i++) {
      double in = feed.getComponent(i).getNumberOfmoles();
      double out = first.getComponent(i).getNumberOfmoles() + second.getComponent(i).getNumberOfmoles();
      assertEquals(in, out, 1.0e-6 * in, feed.getComponent(i).getComponentName());
    }
  }

  /**
   * Makes 1,000 kg/hr of water and MEG at 60 degrees Celsius and 1 atm.
   *
   * @param waterFraction mole fraction of water; the rest is MEG
   * @return stream that has been run
   */
  private static Stream glycolFeed(double waterFraction) {
    SystemInterface fluid = new SystemSrkCPAstatoil(273.15 + 60.0, 1.01325);
    fluid.addComponent("water", waterFraction);
    if (waterFraction < 1.0) {
      fluid.addComponent("MEG", 1.0 - waterFraction);
    }
    fluid.setMixingRule(10);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(1000.0, "kg/hr");
    feed.run();
    return feed;
  }
}
