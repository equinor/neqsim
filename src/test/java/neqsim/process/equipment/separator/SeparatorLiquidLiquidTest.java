package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos1978;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Checks liquid inventories when two distinct phases have the same type.
 *
 * @author NeqSim
 * @version 1.0
 */
class SeparatorLiquidLiquidTest {
  /** Reproduces the two-liquid PR78 feed in issue #6014 without enabling a third phase. */
  @Test
  void routesBothLiquidsWithoutGas() {
    checkLiquidBalance(11.393, false);
  }

  /** A lower pressure gives the same two liquids in equilibrium with gas. */
  @Test
  void routesBothLiquidsWithGas() {
    checkLiquidBalance(1.0, true);
  }

  /**
   * Builds the dry PR78 feed shared by the two- and three-outlet reproductions in #6014 and #6037.
   *
   * @param pressure feed pressure in bara
   * @param expectGas enable the three-phase calculation at low pressure
   * @return flashed feed at 166.54 K
   */
  private static Stream dryFeed(double pressure, boolean expectGas) {
    SystemInterface fluid = new SystemPrEos1978(166.54, pressure);
    fluid.addComponent("methane", 0.046607104);
    fluid.addComponent("n-pentane", 0.19628609);
    fluid.addComponent("CO2", 0.51280337);
    fluid.addComponent("i-butane", 0.24430344);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(expectGas);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(5000.0, "kg/hr");
    feed.run();
    return feed;
  }

  /**
   * Checks both oil phases individually, including the non-identity phase mapping after gas removal.
   *
   * @param pressure feed pressure in bara
   * @param expectGas whether the feed also contains gas
   */
  @ParameterizedTest
  @CsvSource({"11.393, false", "1.0, true"})
  void threeOutletsRetainBothOilPhases(double pressure, boolean expectGas) {
    Stream feed = dryFeed(pressure, expectGas);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("three", feed);
    separator.run();
    SystemInterface vessel = separator.getFluid();
    SystemInterface oil = separator.getOilOutStream().getFluid();
    SystemInterface gas = separator.getGasOutStream().getFluid();
    SystemInterface water = separator.getWaterOutStream().getFluid();

    int firstOil = expectGas ? 1 : 0;
    assertEquals(firstOil + 2, vessel.getNumberOfPhases());
    assertEquals(0.0, water.getFlowRate("kg/hr"), 1e-15);
    assertEquals(expectGas ? vessel.getPhase("gas").getFlowRate("kg/hr") : 0.0, gas.getFlowRate("kg/hr"), 1e-9);
    assertBalances(feed.getFluid(), gas, oil, water);
    assertNotSame(vessel, oil);
    assertEquals(2, oil.getNumberOfPhases());
    assertEquals(feed.getFluid().getEnthalpy(), oil.getEnthalpy() + (expectGas ? gas.getEnthalpy() : 0.0), 1e-3);
    for (int j = 0; j < 2; j++) {
      assertEquals(PhaseType.OIL, vessel.getPhase(firstOil + j).getType());
      assertEquals(PhaseType.OIL, oil.getPhase(j).getType());
      assertTrue(oil.getPhase(j).getPhysicalProperties().getDensity() > 0.0);
      for (int i = 0; i < vessel.getNumberOfComponents(); i++) {
        assertEquals(vessel.getPhase(firstOil + j).getComponent(i).getNumberOfMolesInPhase(),
            oil.getPhase(j).getComponent(i).getNumberOfMolesInPhase(), 1e-8, vessel.getComponent(i).getName());
      }
    }
  }

  /** Gas carried under into the oil product requires a reflash with both liquids present. */
  @Test
  void gasEntrainmentRetainsBothLiquidInventories() {
    Stream feed = dryFeed(1.0, true);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("three", feed);
    separator.run();
    StreamInterface oil = separator.getOilOutStream();
    // A change in the transfer specification must invalidate the cached split even at constant feed.
    separator.setEntrainment(0.01, "mole", "feed", "gas", "oil");
    separator.run();
    assertSame(oil, separator.getOilOutStream());
    assertEquals(0.99 * feed.getFluid().getPhase("gas").getFlowRate("kg/hr"),
        separator.getGasOutStream().getFlowRate("kg/hr"), 1e-6);
    assertBalances(feed.getFluid(), separator.getGasOutStream().getFluid(), separator.getOilOutStream().getFluid(),
        separator.getWaterOutStream().getFluid());
  }

  /** Subsea stations can repeat the same settings on every run. The cached split is still valid. */
  @Test
  void identicalEntrainmentReusesTheOilInventory() {
    ThreePhaseSeparator separator = new ThreePhaseSeparator("three", dryFeed(1.0, true));
    separator.setEntrainment(0.01, "mole", "feed", "gas", "oil");
    separator.run();
    SystemInterface oil = separator.getOilOutStream().getFluid();
    separator.setEntrainment(0.01, "mole", "feed", "gas", "oil");
    separator.run();
    assertSame(oil, separator.getOilOutStream().getFluid());
  }

  /** Restoring the first feed's multiphase flag must not override the next feed's enabled setting. */
  @Test
  void reusedSeparatorRestoresEachFeedSetting() {
    Stream feed = dryFeed(11.393, false);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("three", feed);
    separator.run();
    feed.setFluid(dryFeed(1.0, true).getFluid());
    feed.run();
    separator.run();
    assertTrue(separator.getFluid().doMultiPhaseCheck());
    assertEquals(2, separator.getOilOutStream().getFluid().getNumberOfPhases());
    assertBalances(feed.getFluid(), separator.getGasOutStream().getFluid(), separator.getOilOutStream().getFluid(),
        separator.getWaterOutStream().getFluid());
  }

  /** The ordinary three-phase split must keep the aqueous inventory out of the oil product. */
  @Test
  void separateAqueousProduct() {
    SystemInterface fluid = new SystemSrkCPAstatoil(345.15, 10.7);
    fluid.addComponent("methane", 72.0);
    fluid.addComponent("n-heptane", 14.0);
    fluid.addComponent("water", 40.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("wet feed", fluid);
    feed.setFlowRate(720.0, "kg/hr");
    feed.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("three", feed);
    separator.run();
    SystemInterface oil = separator.getOilOutStream().getFluid();
    SystemInterface water = separator.getWaterOutStream().getFluid();
    assertEquals(1, oil.getNumberOfPhases());
    assertEquals(PhaseType.OIL, oil.getPhase(0).getType());
    assertEquals(PhaseType.AQUEOUS, water.getPhase(0).getType());
    assertEquals(feed.getFluid().getPhase("aqueous").getFlowRate("kg/hr"), water.getFlowRate("kg/hr"), 1e-6);
    assertBalances(feed.getFluid(), separator.getGasOutStream().getFluid(), oil, water);
  }

  /**
   * Verifies total mass (kg/h) and each component (mol/s) before and after a downstream restart. The reset may
   * reactivate storage slots that belonged to gas or to an absent product.
   *
   * @param inlet feed inventory
   * @param outlets separated products
   */
  private static void assertBalances(SystemInterface inlet, SystemInterface... outlets) {
    double mass = 0.0;
    double[] moles = new double[inlet.getNumberOfComponents()];
    for (SystemInterface outlet : outlets) {
      Stream downstream = new Stream("downstream", outlet.clone());
      downstream.getFluid().init(0);
      downstream.run();
      mass += outlet.getFlowRate("kg/hr");
      assertEquals(outlet.getFlowRate("kg/hr"), downstream.getFlowRate("kg/hr"), 1e-6);
      for (int i = 0; i < moles.length; i++) {
        double amount = outlet.getComponent(i).getNumberOfmoles();
        moles[i] += amount;
        assertEquals(amount, downstream.getFluid().getComponent(i).getNumberOfmoles(), 1e-8,
            inlet.getComponent(i).getName());
      }
    }
    assertEquals(inlet.getFlowRate("kg/hr"), mass, 1e-6);
    for (int i = 0; i < moles.length; i++) {
      assertEquals(inlet.getComponent(i).getNumberOfmoles(), moles[i], 1e-8, inlet.getComponent(i).getName());
    }
  }

  /**
   * Verifies the equilibrium split and each component balance for the composition reported in #6014.
   *
   * @param pressure feed pressure in bara
   * @param expectGas enable the three-phase calculation and require a gas phase
   */
  private static void checkLiquidBalance(double pressure, boolean expectGas) {
    Stream feed = dryFeed(pressure, expectGas);
    SystemInterface inlet = feed.getFluid();
    int firstLiquid = expectGas ? 1 : 0;
    assertEquals(firstLiquid + 2, inlet.getNumberOfPhases());
    assertEquals(PhaseType.OIL, inlet.getPhase(firstLiquid).getType());
    assertEquals(PhaseType.OIL, inlet.getPhase(firstLiquid + 1).getType());

    Separator separator = new Separator("separator", feed);
    separator.run();
    SystemInterface gas = separator.getGasOutStream().getFluid();
    SystemInterface liquid = separator.getLiquidOutStream().getFluid();
    assertEquals(expectGas ? inlet.getPhase("gas").getFlowRate("kg/hr") : 0.0, gas.getFlowRate("kg/hr"), 1e-6);
    assertEquals(5000.0, liquid.getFlowRate("kg/hr") + gas.getFlowRate("kg/hr"), 1e-6);
    assertEquals(2, liquid.getNumberOfPhases());
    assertNotSame(separator.getFluid(), liquid);
    assertEquals(inlet.getEnthalpy(), liquid.getEnthalpy() + (expectGas ? gas.getEnthalpy() : 0.0), 1e-3);

    // Reinitializing a downstream unit may reactivate the original gas storage slot.
    Stream downstream = new Stream("liquid product", liquid.clone());
    downstream.getFluid().init(0);
    downstream.run();
    assertEquals(liquid.getFlowRate("kg/hr"), downstream.getFlowRate("kg/hr"), 1e-6);
    for (int i = 0; i < inlet.getNumberOfComponents(); i++) {
      double expected = inlet.getPhase(firstLiquid).getComponent(i).getNumberOfMolesInPhase()
          + inlet.getPhase(firstLiquid + 1).getComponent(i).getNumberOfMolesInPhase();
      assertEquals(expected, liquid.getComponent(i).getNumberOfmoles(), 1e-8, inlet.getComponent(i).getName());
      assertEquals(expected, downstream.getFluid().getComponent(i).getNumberOfmoles(), 1e-8,
          inlet.getComponent(i).getName());
    }
  }
}
