package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.tracer.AqueousTracerBalance;

/** Independent phase/outlet material balances for passive native tracer transport. */
class AqueousTracerTransportTest extends neqsim.NeqSimTest {
  /**
   * Composes an independent molecular EOS feed.
   *
   * @param water kg/hr of water, with zero representing dry crude
   * @return initialized multiphase molecular stream
   */
  private Stream feed(double water) {
    SystemInterface fluid = new SystemSrkCPAstatoil(333.15, 5.0);
    fluid.addComponent("methane", 100.0, "kg/hr");
    fluid.addComponent("n-heptane", 3000.0, "kg/hr");
    fluid.addComponent("nC10", 7000.0, "kg/hr");
    fluid.addComponent("water", water, "kg/hr");
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream result = new Stream("feed", fluid);
    result.run();
    return result;
  }

  /**
   * Reads each outlet's actual total water component independently.
   *
   * @param stream material stream
   * @return kg/hr water including vapor and dissolved amounts
   */
  private double water(StreamInterface stream) {
    return stream.getFluid().getComponent("water").getNumberOfmoles()
        * stream.getFluid().getComponent("water").getMolarMass() * 3600.0;
  }

  /**
   * Asserts each actual product amount before independently closing the whole material boundary.
   *
   * @param source original feed
   * @param separator solved separator
   * @param expectedGas independently calculated tracer flow in gas product
   * @param expectedOil independently calculated tracer flow in oil product
   * @param expectedWater independently calculated tracer flow in water product
   */
  private void assertProducts(Stream source, ThreePhaseSeparator separator, double expectedGas, double expectedOil,
      double expectedWater) {
    StreamInterface gas = separator.getGasOutStream();
    StreamInterface oil = separator.getOilOutStream();
    StreamInterface aqueous = separator.getWaterOutStream();
    double supplied = source.getAqueousTracer("salt", "kg/hr");
    double tolerance = Math.max(1e-28, supplied * 1e-9);
    assertEquals(expectedGas, gas.getAqueousTracer("salt", "kg/hr"), tolerance);
    assertEquals(expectedOil, oil.getAqueousTracer("salt", "kg/hr"), tolerance);
    assertEquals(expectedWater, aqueous.getAqueousTracer("salt", "kg/hr"), tolerance);
    assertEquals(supplied, gas.getAqueousTracer("salt", "kg/hr") + oil.getAqueousTracer("salt", "kg/hr")
        + aqueous.getAqueousTracer("salt", "kg/hr"), tolerance);
    assertEquals(water(source), water(gas) + water(oil) + water(aqueous), Math.max(1e-8, water(source) * 1e-10));
    assertEquals(source.getFlowRate("kg/hr"),
        gas.getFlowRate("kg/hr") + oil.getFlowRate("kg/hr") + aqueous.getFlowRate("kg/hr"),
        source.getFlowRate("kg/hr") * 1e-10);
    AqueousTracerBalance balance = separator.getAqueousTracerBalance();
    assertNotNull(balance);
    assertEquals(0.0, balance.getTracerResidualKg("salt"), tolerance / 3600.0);
    assertEquals(0.0, balance.getCarrierResidualKg(), 1e-12);
    assertEquals(0.0, balance.getWaterResidualKg(), 1e-10);
    assertEquals(water(gas) / 3600.0, balance.getOutletWaterKg().get("gas"), 1e-14);
    assertEquals(water(oil) / 3600.0, balance.getOutletWaterKg().get("oil"), 1e-14);
    assertEquals(water(aqueous) / 3600.0, balance.getOutletWaterKg().get("water"), 1e-14);
  }

  @ParameterizedTest
  @CsvSource({"mole,feed,0.02", "mass,product,0.001", "volume,product,0.001", "mole,product,0.001", "mass,product,1.0"})
  void nativeAqueousCarryoverUsesActualFreeCarrierAndIndependentProducts(String basis, String reference,
      double fraction) {
    Stream source = feed(500.0);
    source.setAqueousTracer("salt", 8.0);
    source.setAqueousTracer("trace", 1e-18, "kg/hr", "trace reference");
    source.setAqueousTracer("zero", 0.0, "kg/hr", "zero reference");
    PhaseInterface oil = source.getFluid().getPhase("oil");
    PhaseInterface aqueous = source.getFluid().getPhase("aqueous");
    double transferred = fraction;
    if ("product".equals(reference) && fraction < 1.0) {
      double ratio = fraction / (1.0 - fraction);
      if ("mole".equals(basis)) {
        transferred = ratio * oil.getNumberOfMolesInPhase() / aqueous.getNumberOfMolesInPhase();
      } else if ("mass".equals(basis)) {
        transferred = ratio * oil.getMass() / aqueous.getMass();
      } else {
        transferred = ratio * (oil.getMass() / oil.getDensity("kg/m3"))
            / (aqueous.getMass() / aqueous.getDensity("kg/m3"));
      }
      transferred = Math.min(1.0, transferred);
    }
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", source);
    separator.setEntrainment(fraction, basis, reference, "aqueous", "oil");
    separator.run();
    assertProducts(source, separator, 0.0, 8.0 * transferred, 8.0 * (1.0 - transferred));
    assertEquals(1e-18 * transferred, separator.getOilOutStream().getAqueousTracer("trace", "kg/hr"), 1e-27);
    assertEquals(1e-18 * (1.0 - transferred), separator.getWaterOutStream().getAqueousTracer("trace", "kg/hr"), 1e-27);
    assertTrue(separator.getGasOutStream().getFluid().getAqueousTracerState().getTracers().containsKey("zero"));
    assertEquals(0.0, separator.getGasOutStream().getAqueousTracer("zero", "kg/hr"));
  }

  @Test
  void allSixTransfersFollowTheirSequentialNativeDonorInventories() {
    Stream source = feed(500.0);
    source.setAqueousTracer("salt", 10.0);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", source);
    separator.setEntrainment(0.03, "mass", "feed", "gas", "aqueous");
    separator.setEntrainment(0.04, "mass", "feed", "gas", "oil");
    separator.setEntrainment(0.05, "mass", "feed", "oil", "aqueous");
    separator.setEntrainment(0.06, "mass", "feed", "oil", "gas");
    separator.setEntrainment(0.07, "mass", "feed", "aqueous", "gas");
    separator.setEntrainment(0.08, "mass", "feed", "aqueous", "oil");
    separator.run();
    assertProducts(source, separator, 10.0 * 0.07, 10.0 * 0.93 * 0.08, 10.0 * 0.93 * 0.92);
    // The original carrier transported with salt is measured before any product reflash.
    double freeCarrier = source.getFluid().getPhase("aqueous").getMass();
    assertEquals(freeCarrier * 0.07, separator.getAqueousTracerBalance().getOutletCarrierKg().get("gas"), 1e-12);
    assertEquals(freeCarrier * 0.93 * 0.08, separator.getAqueousTracerBalance().getOutletCarrierKg().get("oil"), 1e-12);
    assertEquals(freeCarrier * 0.93 * 0.92, separator.getAqueousTracerBalance().getOutletCarrierKg().get("water"),
        1e-12);
  }

  @Test
  void twoPhaseSeparatorMovesEntrainedAqueousMaterialThenReturnsGasToLiquid() {
    Stream source = feed(500.0);
    source.setAqueousTracer("salt", 10.0);
    double oilMoles = source.getFluid().getPhase("oil").getNumberOfMolesInPhase();
    double waterMoles = source.getFluid().getPhase("aqueous").getNumberOfMolesInPhase() * 0.8;
    double oilShare = oilMoles / (oilMoles + waterMoles);
    double waterShare = waterMoles / (oilMoles + waterMoles);
    Separator separator = new Separator("two phase", source);
    separator.setEntrainment(0.2, "mass", "feed", "aqueous", "gas");
    separator.setEntrainment(0.1, "mass", "feed", "gas", "liquid");
    separator.run();
    double expectedGas = 10.0 * 0.2 * (1.0 - 0.1 * oilShare) * (1.0 - 0.1 * waterShare);
    assertEquals(expectedGas, separator.getGasOutStream().getAqueousTracer("salt", "kg/hr"), 1e-9);
    assertEquals(8.0 + 2.0 * 0.1 * oilShare + 2.0 * (1.0 - 0.1 * oilShare) * 0.1 * waterShare,
        separator.getLiquidOutStream().getAqueousTracer("salt", "kg/hr"), 1e-9);
    assertEquals(0.0, separator.getAqueousTracerBalance().getWaterResidualKg(), 1e-10);
  }

  @Test
  void dryResidueSurvivesAndRewetMixingReturnsItToAqueousCarrier() {
    Stream dry = feed(0.0);
    dry.setAqueousTracer("salt", 3.0, "kg/hr", "dry residue inventory");
    ThreePhaseSeparator drying = new ThreePhaseSeparator("dry crude", dry);
    drying.run();
    assertProducts(dry, drying, 0.0, 3.0, 0.0);
    assertEquals("DRY_LIQUID_RESIDUE", drying.getOilOutStream().getAqueousTracerReport().getDisposition());
    assertNull(drying.getOilOutStream().getAqueousTracerReport().getMgPerKgAqueousCarrier("salt"));
    Stream wash = feed(500.0);
    wash.setAqueousTracer("salt", 1.0, "kg/hr", "wash sample");
    Mixer mixer = new Mixer("wash mixing");
    mixer.setOutTemperature(333.15);
    mixer.addStream(drying.getOilOutStream());
    mixer.addStream(wash);
    mixer.run();
    ThreePhaseSeparator rewet = new ThreePhaseSeparator("rewet", mixer.getOutletStream());
    rewet.run();
    assertEquals(0.0, rewet.getGasOutStream().getAqueousTracer("salt", "kg/hr"));
    assertEquals(0.0, rewet.getOilOutStream().getAqueousTracer("salt", "kg/hr"));
    assertEquals(4.0, rewet.getWaterOutStream().getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertEquals(2,
        rewet.getWaterOutStream().getFluid().getAqueousTracerState().getTracers().get("salt").getSources().size());
    double water = water(drying.getOilOutStream()) + water(wash);
    assertEquals(water,
        water(rewet.getGasOutStream()) + water(rewet.getOilOutStream()) + water(rewet.getWaterOutStream()), 1e-7);
  }

  @Test
  void mixerAndSeparatorRerunForTracerOnlyChangesAndClearStaleProducts() {
    Stream first = feed(500.0);
    first.setAqueousTracer("salt", 3.0);
    Stream second = feed(300.0);
    second.setAqueousTracer("salt", 1.0);
    Mixer mixer = new Mixer("mix");
    mixer.setOutTemperature(333.15);
    mixer.addStream(first);
    mixer.addStream(second);
    mixer.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("split", mixer.getOutletStream());
    separator.run();
    assertEquals(4.0, separator.getWaterOutStream().getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertFalse(mixer.needRecalculation());
    first.setAqueousTracer("salt", 7.0);
    assertTrue(mixer.needRecalculation());
    mixer.run();
    separator.run();
    assertEquals(8.0, separator.getWaterOutStream().getAqueousTracer("salt", "kg/hr"), 1e-12);
    first.clearAqueousTracers();
    second.clearAqueousTracers();
    mixer.run();
    separator.run();
    assertTrue(separator.getWaterOutStream().getFluid().getAqueousTracerState().isEmpty());
    assertNull(separator.getAqueousTracerBalance());
  }

  @Test
  void splitterScalesActualBranchMaterialIncludingZeroAndMetadataChanges() {
    Stream source = feed(500.0);
    source.setAqueousTracer("salt", 6.0);
    Splitter splitter = new Splitter("split", source);
    splitter.setSplitFactors(new double[] {0.0, 0.25, 0.75});
    splitter.run();
    assertEquals(0.0, splitter.getSplitStream(0).getAqueousTracer("salt", "kg/hr"));
    assertEquals(1.5, splitter.getSplitStream(1).getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertEquals(4.5, splitter.getSplitStream(2).getAqueousTracer("salt", "kg/hr"), 1e-12);
    source.setAqueousTracer("salt", 12.0);
    source.run();
    assertTrue(splitter.needRecalculation());
    splitter.run();
    assertEquals(3.0, splitter.getSplitStream(1).getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertEquals(9.0, splitter.getSplitStream(2).getAqueousTracer("salt", "kg/hr"), 1e-12);
  }

  @Test
  void unsupportedDynamicVesselUseFailsBeforeChangingTimeOrMaterial() {
    Stream source = feed(500.0);
    source.setAqueousTracer("salt", 4.0);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", source);
    separator.run();
    double waterBefore = separator.getWaterOutStream().getAqueousTracer("salt", "kg/hr");
    separator.setCalculateSteadyState(false);
    assertThrows(UnsupportedOperationException.class, () -> separator.runTransient(1.0, UUID.randomUUID()));
    assertThrows(UnsupportedOperationException.class, separator::initializeTransientCalculation);
    assertEquals(0.0, separator.getTime());
    assertEquals(waterBefore, separator.getWaterOutStream().getAqueousTracer("salt", "kg/hr"));
  }
}
