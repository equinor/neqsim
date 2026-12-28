package neqsim.process.equipment.separator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;

/**
 * Tests the mass balance and the counter-current stages of the liquid-liquid extractor. The case is a water wash that
 * takes methanol out of butane.
 *
 * @author NeqSim team
 * @version 1.0
 */
class LiquidLiquidExtractorTest {
  /** The extract is the water phase, the raffinate is butane, and every component is conserved. */
  @Test
  void waterWashGivesTwoDifferentOutletsAndClosedBalance() {
    Stream feed = butane();
    Stream water = washWater(2000.0);
    LiquidLiquidExtractor extractor = run(feed, water, 1, 1.0);

    SystemInterface extract = extractor.getExtractStream().getThermoSystem();
    SystemInterface raffinate = extractor.getRaffinateStream().getThermoSystem();
    assertTrue(extract.getComponent("water").getz() > 0.9, "extract must be the solvent phase");
    assertTrue(raffinate.getComponent("n-butane").getz() > 0.99, "raffinate must be the feed phase");
    assertComponentBalance(feed, water, extractor);
  }

  /** One ideal stage is the same as a mixer and a three-phase separator at the feed temperature. */
  @Test
  void oneStageAgreesWithMixerAndThreePhaseSeparator() {
    Stream feed = butane();
    Stream water = washWater(300.0);
    LiquidLiquidExtractor extractor = run(feed, water, 1, 1.0);

    Mixer mixer = new Mixer("mixer");
    mixer.addStream(feed);
    mixer.addStream(water);
    mixer.run();
    mixer.getOutletStream().setTemperature(25.0, "C");
    mixer.getOutletStream().run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", mixer.getOutletStream());
    separator.run();
    assertEquals(separator.getWaterOutStream().getFlowRate("kg/hr"), extractor.getExtractStream().getFlowRate("kg/hr"),
        0.01);
    assertEquals(separator.getOilOutStream().getFlowRate("kg/hr"), extractor.getRaffinateStream().getFlowRate("kg/hr"),
        0.01);
  }

  /** Two stages against two hand-connected flashes, iterated until the extract between them is constant. */
  @Test
  void twoStagesAgreeWithConnectedSingleStages() {
    Stream feed = butane();
    Stream water = washWater(300.0);
    LiquidLiquidExtractor train = run(feed, water, 2, 1.0);

    Stream extractFromSecond = water;
    LiquidLiquidExtractor first = null;
    LiquidLiquidExtractor second = null;
    for (int i = 0; i < 15; i++) {
      first = run(feed, extractFromSecond, 1, 1.0);
      second = run((Stream) first.getRaffinateStream(), water, 1, 1.0);
      extractFromSecond = (Stream) second.getExtractStream();
    }
    assertEquals(methanolLeft(feed, second), methanolLeft(feed, train), 1.0e-4 * methanolLeft(feed, second));
    assertEquals(first.getExtractStream().getFlowRate("kg/hr"), train.getExtractStream().getFlowRate("kg/hr"), 0.001);
  }

  /** More stages remove more methanol, and a lower stage efficiency removes less. */
  @Test
  void stagesAndEfficiencyHaveAnEffect() {
    Stream feed = butane();
    Stream water = washWater(300.0);
    LiquidLiquidExtractor five = run(feed, water, 5, 1.0);
    assertComponentBalance(feed, water, five);
    double one = methanolLeft(feed, run(feed, water, 1, 1.0));
    double two = methanolLeft(feed, run(feed, water, 2, 1.0));
    double three = methanolLeft(feed, run(feed, water, 3, 1.0));
    assertEquals(0.086, one, 0.005);
    assertTrue(two < 0.2 * one);
    assertTrue(three < 0.2 * two);
    assertTrue(methanolLeft(feed, five) < 0.2 * three);

    // The part of the feed that passes a single stage without contact keeps its methanol.
    LiquidLiquidExtractor partial = run(feed, water, 1, 0.8);
    assertEquals(0.8 * one + 0.2, methanolLeft(feed, partial), 1.0e-6);
    assertComponentBalance(feed, water, partial);
    double twoPartial = methanolLeft(feed, run(feed, water, 2, 0.8));
    assertTrue(twoPartial > two && twoPartial < 0.8 * one + 0.2);
  }

  /** Without contact the two inlets leave unchanged. */
  @Test
  void zeroEfficiencyExtractsNothing() {
    Stream feed = butane();
    LiquidLiquidExtractor extractor = run(feed, washWater(300.0), 3, 0.0);
    assertEquals(1.0, methanolLeft(feed, extractor), 1.0e-9);
    assertEquals(300.0, extractor.getExtractStream().getFlowRate("kg/hr"), 1.0e-6);
  }

  /** A little water dissolves in butane. There is no extract, and no flow is lost or made. */
  @Test
  void dissolvedSolventGivesNoExtract() {
    Stream feed = butane();
    Stream water = washWater(0.1);
    LiquidLiquidExtractor extractor = run(feed, water, 3, 1.0);
    assertEquals(0.0, extractor.getExtractStream().getFlowRate("kg/hr"), 1.0e-6);
    assertEquals(10000.1, extractor.getRaffinateStream().getFlowRate("kg/hr"), 1.0e-6);
    assertComponentBalance(feed, water, extractor);
  }

  /** Feed and solvent do not have to declare the same components. This is the example in the bioprocessing guide. */
  @Test
  void inletsCanHaveDifferentComponents() {
    Stream feed = stream(new String[] {"n-butane", "methanol"}, 10000.0, 0.97, 0.03);
    Stream water = stream(new String[] {"water"}, 300.0, 1.0);
    LiquidLiquidExtractor extractor = run(feed, water, 2, 1.0);
    assertEquals(10300.0,
        extractor.getExtractStream().getFlowRate("kg/hr") + extractor.getRaffinateStream().getFlowRate("kg/hr"),
        1.0e-4);
    assertEquals(466.0, extractor.getExtractStream().getFlowRate("kg/hr"), 1.0);
    assertEquals(0.006, methanolLeft(feed, extractor), 0.001);
  }

  /** Wrong input stops with an error. */
  @Test
  void rejectsWrongInput() {
    LiquidLiquidExtractor extractor = new LiquidLiquidExtractor("extractor");
    assertThrows(IllegalStateException.class, extractor::run);
    assertThrows(IllegalArgumentException.class, () -> extractor.setStageEfficiency(1.5));
    assertThrows(IllegalArgumentException.class, () -> extractor.setStageEfficiency(Double.NaN));
    extractor.setFeedStream(butane());
    extractor.setSolventStream(washWater(300.0));
    extractor.setPressureDrop(20.0);
    assertThrows(IllegalStateException.class, extractor::run);
  }

  /**
   * Runs an extractor.
   *
   * @param feed feed stream
   * @param solvent solvent stream
   * @param stages number of stages
   * @param efficiency stage efficiency
   * @return extractor that has been run
   */
  private static LiquidLiquidExtractor run(Stream feed, Stream solvent, int stages, double efficiency) {
    LiquidLiquidExtractor extractor = new LiquidLiquidExtractor("extractor", feed, solvent);
    extractor.setNumberOfStages(stages);
    extractor.setStageEfficiency(efficiency);
    extractor.run();
    return extractor;
  }

  /**
   * Part of the methanol that is still in the raffinate.
   *
   * @param feed feed stream
   * @param extractor extractor that has been run
   * @return fraction of the methanol in the feed
   */
  private static double methanolLeft(Stream feed, LiquidLiquidExtractor extractor) {
    return moles(extractor.getRaffinateStream().getThermoSystem(), "methanol")
        / moles(feed.getThermoSystem(), "methanol");
  }

  /**
   * Checks that the outlets together have the same moles of every component as the inlets.
   *
   * @param feed feed stream
   * @param solvent solvent stream
   * @param extractor extractor that has been run
   */
  private static void assertComponentBalance(Stream feed, Stream solvent, LiquidLiquidExtractor extractor) {
    for (String component : new String[] {"n-butane", "methanol", "water"}) {
      double in = moles(feed.getThermoSystem(), component) + moles(solvent.getThermoSystem(), component);
      double out = moles(extractor.getExtractStream().getThermoSystem(), component)
          + moles(extractor.getRaffinateStream().getThermoSystem(), component);
      assertEquals(in, out, 1.0e-6 * in, component);
    }
  }

  /**
   * Moles of a component.
   *
   * @param fluid fluid
   * @param component component name
   * @return moles
   */
  private static double moles(SystemInterface fluid, String component) {
    return fluid.getComponent(component).getNumberOfmoles();
  }

  /**
   * Makes 10,000 kg/hr of butane with methanol.
   *
   * @return stream that has been run
   */
  private static Stream butane() {
    return stream(new String[] {"n-butane", "methanol", "water"}, 10000.0, 0.97, 0.03, 1.0e-6);
  }

  /**
   * Makes wash water.
   *
   * @param flow flow in kg/hr
   * @return stream that has been run
   */
  private static Stream washWater(double flow) {
    return stream(new String[] {"n-butane", "methanol", "water"}, flow, 1.0e-6, 1.0e-6, 1.0);
  }

  /**
   * Makes a stream at 25 degrees Celsius and 10 bara.
   *
   * @param components component names
   * @param flow flow in kg/hr
   * @param moleFractions mole fractions
   * @return stream that has been run
   */
  private static Stream stream(String[] components, double flow, double... moleFractions) {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 10.0);
    for (int i = 0; i < components.length; i++) {
      fluid.addComponent(components[i], moleFractions[i]);
    }
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream stream = new Stream("stream", fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }
}
