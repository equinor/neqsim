package neqsim.process.equipment.distillation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import neqsim.thermo.system.SystemPrEos;

import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Regression for the reported shortcut-column volatility discontinuity (Colab issue 1021).
 *
 * @author NeqSim
 * @version 1.0
 */
class ShortcutFeedVolatilityTest {
  /** Test a subcooled liquid against EOS equilibrium and cross the bubble boundary. */
  @Test
  void crossesBubbleContinuously() throws Exception {
    SystemInterface saturation = makeFluid(343.15);
    new ThermodynamicOperations(saturation).bubblePointTemperatureFlash();
    double bubble = saturation.getTemperature();
    assertEquals(73.1218, bubble - 273.15, 0.01);
    double alpha = equilibriumAlpha(saturation);
    ShortcutDistillationColumn cold = run(343.15, 1);
    ShortcutDistillationColumn below = run(bubble - 0.05, 1);
    ShortcutDistillationColumn above = run(bubble + 0.05, 2);
    assertEquals(alpha, cold.getRelativeVolatility(), 1.0e-6);
    assertEquals("FEED_BUBBLE_POINT", cold.getVolatilityBasis());
    assertEquals("FEED_BUBBLE_POINT", below.getVolatilityBasis());
    assertEquals("FEED_VLE", above.getVolatilityBasis());
    assertTrue(cold.getFeedQuality() > below.getFeedQuality());
    assertTrue(below.getFeedQuality() > 1.0);
    assertTrue(above.getFeedQuality() < 1.0);
    assertEquals(cold.getFeedQuality(),
        JsonParser.parseString(cold.getResultsJson()).getAsJsonObject().get("feedQuality_Underwood").getAsDouble(),
        0.0);
    assertEquals("FEED_BUBBLE_POINT",
        JsonParser.parseString(cold.getResultsJson()).getAsJsonObject().get("volatilityBasis").getAsString());
    assertEquals(alpha, below.getRelativeVolatility(), 1.0e-6);
    assertEquals(above.getActualRefluxRatio(), below.getActualRefluxRatio(), 0.02 * above.getActualRefluxRatio());
    assertEquals(above.getActualNumberOfStages(), below.getActualNumberOfStages(),
        0.02 * above.getActualNumberOfStages());
    assertTrue(cold.getActualRefluxRatio() < below.getActualRefluxRatio(),
        "Subcooled liquid supplies less reflux load than saturated liquid");
  }

  /** Test a superheated vapor on the dew-equilibrium basis and cross the dew boundary. */
  @Test
  void crossesDewContinuously() throws Exception {
    SystemInterface saturation = makeFluid(383.15);
    new ThermodynamicOperations(saturation).dewPointTemperatureFlash();
    double dew = saturation.getTemperature();
    double alpha = equilibriumAlpha(saturation);
    ShortcutDistillationColumn below = run(dew - 0.05, 2);
    ShortcutDistillationColumn above = run(dew + 0.05, 1);
    ShortcutDistillationColumn hot = run(dew + 3.0, 1);
    assertEquals(alpha, above.getRelativeVolatility(), 1.0e-6);
    assertEquals(alpha, hot.getRelativeVolatility(), 1.0e-6);
    assertEquals("FEED_VLE", below.getVolatilityBasis());
    assertEquals("FEED_DEW_POINT", above.getVolatilityBasis());
    assertTrue(below.getFeedQuality() > 0.0);
    assertTrue(above.getFeedQuality() < 0.0);
    assertTrue(hot.getFeedQuality() < above.getFeedQuality());
    assertEquals(below.getActualRefluxRatio(), above.getActualRefluxRatio(), 0.02 * below.getActualRefluxRatio());
    assertEquals(below.getActualNumberOfStages(), above.getActualNumberOfStages(),
        0.02 * below.getActualNumberOfStages());
    assertTrue(hot.getActualRefluxRatio() > above.getActualRefluxRatio(),
        "Superheated vapor increases the rectifying reflux requirement");
  }

  /** Protect the existing two-phase FUG result from an unnecessary algorithm change. */
  @Test
  void retainsTwoPhaseDesign() {
    ShortcutDistillationColumn column = run(348.15, 2);
    assertEquals(9.9849, column.getMinimumNumberOfStages(), 0.0002);
    assertEquals(1.6451, column.getMinimumRefluxRatio(), 0.0002);
    assertEquals(2.1386, column.getActualRefluxRatio(), 0.0002);
  }

  /** A PR feed uses its own saturation rather than an SRK-specific or Wilson fallback. */
  @Test
  void usesPengRobinsonEquilibriumAtBubblePoint() throws Exception {
    SystemInterface saturation = mix(new SystemPrEos(343.15, 17.0));
    new ThermodynamicOperations(saturation).bubblePointTemperatureFlash();
    double temperature = saturation.getTemperature();
    ShortcutDistillationColumn below = run(mix(new SystemPrEos(temperature - 0.05, 17.0)), 1);
    ShortcutDistillationColumn above = run(mix(new SystemPrEos(temperature + 0.05, 17.0)), 2);
    assertEquals(equilibriumAlpha(saturation), below.getRelativeVolatility(), 1.0e-6);
    assertEquals(above.getActualRefluxRatio(), below.getActualRefluxRatio(), 0.02 * above.getActualRefluxRatio());
  }

  /** A failed single-phase saturation reference must not publish a Wilson-derived design. */
  @Test
  void rejectsFeedWithoutEquilibriumReference() {
    ShortcutDistillationColumn column = run(343.15, 1);
    SystemInterface invalid = makeFluid(473.15);
    invalid.setPressure(250.0);
    Stream feed = new Stream("dense supercritical feed", invalid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    column.setFeedStream(feed);
    assertThrows(IllegalStateException.class, column::run);
    Assertions.assertFalse(column.isSolved());
    assertEquals("UNAVAILABLE", column.getVolatilityBasis());
    assertTrue(Double.isNaN(column.getFeedQuality()));
    Assertions.assertNull(column.getDistillateStream());
    Assertions.assertNull(column.getBottomsStream());
    assertEquals(0.0, column.getActualNumberOfStages(), 0.0);
  }

  /**
   * Construct the reported SRK depropanizer feed at 17 bara.
   *
   * @param temperature temperature in kelvin
   * @return fluid with the reported overall composition
   */
  private SystemInterface makeFluid(double temperature) {
    return mix(new SystemSrkEos(temperature, 17.0));
  }

  /**
   * Set the reported overall composition independently of the selected cubic EOS.
   *
   * @param fluid fluid with the desired temperature and pressure
   * @return configured fluid
   */
  private SystemInterface mix(SystemInterface fluid) {
    fluid.addComponent("ethane", 0.03);
    fluid.addComponent("propane", 0.42);
    fluid.addComponent("i-butane", 0.13);
    fluid.addComponent("n-butane", 0.27);
    fluid.addComponent("i-pentane", 0.07);
    fluid.addComponent("n-pentane", 0.08);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    return fluid;
  }

  /**
   * Compute light/heavy equilibrium relative volatility directly from phase mole fractions.
   *
   * @param fluid saturated equilibrium state
   * @return propane/n-butane relative volatility
   */
  private double equilibriumAlpha(SystemInterface fluid) {
    return fluid.getPhase(0).getComponent("propane").getx() / fluid.getPhase(1).getComponent("propane").getx()
        / (fluid.getPhase(0).getComponent("n-butane").getx() / fluid.getPhase(1).getComponent("n-butane").getx());
  }

  /**
   * Run the public reproducer, checking its recovery, material and energy balances.
   *
   * @param temperature feed temperature in kelvin
   * @param phases expected feed phase count
   * @return solved shortcut result
   */
  private ShortcutDistillationColumn run(double temperature, int phases) {
    return run(makeFluid(temperature), phases);
  }

  /**
   * Run the shortcut for an independently configured EOS.
   *
   * @param fluid fluid with the chosen temperature and pressure
   * @param phases expected feed phase count
   * @return solved shortcut result
   */
  private ShortcutDistillationColumn run(SystemInterface fluid, int phases) {
    double temperature = fluid.getTemperature();
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    feed.run();
    assertEquals(phases, feed.getFluid().getNumberOfPhases());
    ShortcutDistillationColumn column = new ShortcutDistillationColumn("depropanizer", feed);
    column.setLightKey("propane");
    column.setHeavyKey("n-butane");
    column.setLightKeyRecoveryDistillate(0.98);
    column.setHeavyKeyRecoveryBottoms(0.98);
    column.setCondenserPressure(17.0);
    column.setReboilerPressure(17.0);
    column.setRefluxRatioMultiplier(1.3);
    column.run();
    assertTrue(column.isSolved());
    assertEquals(temperature, feed.getTemperature(), 1.0e-9);
    Stream distillate = (Stream) column.getDistillateStream();
    Stream bottoms = (Stream) column.getBottomsStream();
    assertEquals(50000.0, distillate.getFlowRate("kg/hr") + bottoms.getFlowRate("kg/hr"), 1.0e-6);
    assertEquals(0.98, distillate.getFluid().getComponent("propane").getTotalFlowRate("mole/hr")
        / feed.getFluid().getComponent("propane").getTotalFlowRate("mole/hr"), 1.0e-9);
    assertEquals(0.98, bottoms.getFluid().getComponent("n-butane").getTotalFlowRate("mole/hr")
        / feed.getFluid().getComponent("n-butane").getTotalFlowRate("mole/hr"), 1.0e-9);
    assertEquals(distillate.getFluid().getEnthalpy() + bottoms.getFluid().getEnthalpy() - feed.getFluid().getEnthalpy(),
        column.getCondenserDuty() + column.getReboilerDuty(), 0.1);
    return column;
  }
}
