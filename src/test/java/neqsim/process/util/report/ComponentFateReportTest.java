package neqsim.process.util.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.equipment.splitter.Splitter;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.equipment.util.Adjuster;
import neqsim.process.equipment.util.Recycle;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.report.ComponentFateReport.PhaseResult;
import neqsim.process.util.report.ComponentFateReport.StreamResult;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Independent boundary and phase accounting regressions for NeqSim-Colab issue 582.
 *
 * @author NeqSim
 * @version 1.0
 */
class ComponentFateReportTest extends neqsim.NeqSimTest {
  /**
   * Creates a molecular gas with a prescribed trace methanol molar rate.
   *
   * @param name stream label
   * @param methane methane rate in mol/s
   * @param methanol methanol rate in mol/s
   * @return a flashed gas stream
   */
  private static Stream gas(String name, double methane, double methanol) {
    SystemInterface fluid = new SystemSrkEos(350.0, 5.0);
    fluid.addComponent("methane", methane);
    fluid.addComponent("methanol", methanol);
    fluid.setMixingRule(2);
    Stream stream = new Stream(name, fluid);
    stream.run();
    return stream;
  }

  /**
   * Reads the component through an independent composition and total-rate expression.
   *
   * @param stream stream to sample
   * @param component component name
   * @return component rate in kg/h
   */
  private static double independentRate(StreamInterface stream, String component) {
    SystemInterface fluid = stream.getFluid();
    if (!fluid.hasComponent(component)) {
      return 0.0;
    }
    return fluid.getTotalNumberOfMoles() * fluid.getComponent(component).getz()
        * fluid.getComponent(component).getMolarMass() * 3600.0;
  }

  /** Trace-bearing recycles are internal even when the tear and terminal wrapper are registered. */
  @Test
  void traceRecycleCountsOnlyFreshFeedsAndTerminalProduct() {
    Stream feed = gas("fresh feed", 1.0, 1.0e-8);
    Stream emptyFeed = gas("zero feed", 1.0, 1.0e-8);
    emptyFeed.setFlowRate(0.0, "kg/hr");
    Stream tear = feed.clone("tear");
    tear.setFlowRate(0.01 * feed.getFlowRate("kg/hr"), "kg/hr");
    Mixer mixer = new Mixer("recycle mixer");
    mixer.addStream(feed);
    mixer.addStream(emptyFeed);
    mixer.addStream(tear);
    Splitter splitter = new Splitter("splitter", mixer.getOutletStream(), 2);
    splitter.setSplitFactors(new double[] {0.8, 0.2});
    Recycle recycle = new Recycle("return");
    recycle.addStream(splitter.getSplitStream(1));
    recycle.setOutletStream(tear);
    recycle.setTolerance(1.0e-9);
    recycle.setComponentTolerance("methanol", 1.0e-9);
    Stream product = new Stream("export", splitter.getSplitStream(0));
    ProcessSystem process = new ProcessSystem();
    process.add(tear);
    process.add(mixer);
    process.add(splitter);
    process.add(recycle);
    process.add(product);
    process.run();
    assertTrue(recycle.solved());

    ComponentFateReport report = ComponentFateReport.forProcess(process, "methanol");
    assertEquals(2, report.getFeeds().size());
    assertEquals(1, report.getProducts().size());
    assertEquals("export", report.getProducts().get(0).getStreamName());
    double freshMethanol = 1.0e-8 * feed.getFluid().getComponent("methanol").getMolarMass() * 3600.0;
    assertEquals(freshMethanol, report.getTotalInletKgPerHour(), 1.0e-15);
    assertEquals(independentRate(product, "methanol"), report.getTotalOutletKgPerHour(), 1.0e-15);
    assertEquals(freshMethanol, report.getTotalOutletKgPerHour(), freshMethanol * 1.0e-7);
    assertTrue(report.isWithinTolerance(1.0e-14, 1.0e-7));
    assertEquals(100.0, report.getProducts().get(0).getPercentOfInlet().doubleValue(), 1.0e-5);
    assertEquals(0.0, report.getFeeds().get(1).getMassFlowKgPerHour());
  }

  /**
   * Every outlet and every active phase is read independently at two nearby operating states.
   *
   * @param temperature feed temperature in K
   */
  @ParameterizedTest
  @ValueSource(doubles = {298.15, 308.15})
  void entrainedMultiphaseProductsRetainIndependentPhaseAmounts(double temperature) {
    SystemInterface fluid = new SystemSrkEos(temperature, 20.0);
    fluid.addComponent("methane", 10.0);
    fluid.addComponent("nC10", 5.0);
    fluid.addComponent("water", 20.0);
    fluid.addComponent("methanol", 0.001);
    fluid.setMixingRule(2);
    fluid.setMultiPhaseCheck(true);
    Stream feed = new Stream("wet feed", fluid);
    feed.run();
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", feed);
    separator.setEntrainment(0.02, "mass", "product", "aqueous", "oil");
    ProcessSystem process = new ProcessSystem();
    process.add(separator);
    process.run();
    assertTrue(separator.getOilOutStream().getFluid().hasPhaseType("aqueous"));
    assertTrue(separator.getOilOutStream().getFluid().hasPhaseType("oil"));
    List<StreamInterface> actualProducts = separator.getOutletStreams();

    for (String component : new String[] {"water", "methanol", "methane", "nC10"}) {
      ComponentFateReport report = ComponentFateReport.forProcess(process, component);
      assertEquals(1, report.getFeeds().size());
      assertEquals(3, report.getProducts().size());
      double independentlySummedProducts = 0.0;
      for (int outlet = 0; outlet < actualProducts.size(); outlet++) {
        StreamInterface actual = actualProducts.get(outlet);
        StreamResult row = report.getProducts().get(outlet);
        double expected = independentRate(actual, component);
        independentlySummedProducts += expected;
        assertEquals(expected, row.getMassFlowKgPerHour(), Math.max(1.0e-12, Math.abs(expected) * 1.0e-10));
        double phaseSum = 0.0;
        for (PhaseResult phase : row.getPhases()) {
          double expectedPhase = actual.getFluid().getPhase(phase.getPhaseIndex()).getNumberOfMolesInPhase()
              * actual.getFluid().getPhase(phase.getPhaseIndex()).getComponent(component).getx()
              * actual.getFluid().getPhase(phase.getPhaseIndex()).getComponent(component).getMolarMass() * 3600.0;
          assertEquals(expectedPhase, phase.getMassFlowKgPerHour(), Math.max(1.0e-12, expected * 1.0e-9));
          phaseSum += phase.getMassFlowKgPerHour();
        }
        assertEquals(row.getMassFlowKgPerHour(), phaseSum, Math.max(1.0e-9, expected * 1.0e-8));
      }
      assertEquals(independentlySummedProducts, report.getTotalOutletKgPerHour(), 1.0e-9);
      assertEquals(independentRate(feed, component), report.getTotalInletKgPerHour(), 1.0e-9);
      assertTrue(report.isWithinTolerance(1.0e-8, 1.0e-7), component);
    }
  }

  /** Identity, not stream names or state-based equality, defines distinct feeds. */
  @Test
  void sameNamedEqualStateFeedsRemainDistinct() {
    Stream first = gas("duplicate label", 1.0, 1.0e-7);
    Stream second = first.clone();
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(first);
    mixer.addStream(second);
    ProcessSystem process = new ProcessSystem();
    process.add(mixer);
    process.run();
    ComponentFateReport report = ComponentFateReport.forProcess(process, "methanol");
    assertEquals(2, report.getFeeds().size());
    assertEquals(report.getFeeds().get(0).getStreamName(), report.getFeeds().get(1).getStreamName());
    assertNotEquals(report.getFeeds().get(0).getBoundaryId(), report.getFeeds().get(1).getBoundaryId());
    assertEquals(2.0 * independentRate(first, "methanol"), report.getTotalInletKgPerHour(), 1.0e-14);
    assertTrue(report.isWithinTolerance(1.0e-12, 1.0e-10));
  }

  /** A wrapper used as an inlet is the same material connection even without explicit registration. */
  @Test
  void nestedUnregisteredWrapperIsNotAnExtraFeedOrProduct() {
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Heater first = new Heater("first", feed);
    Stream wrapper = new Stream("intermediate view", new Stream("inner view", first.getOutletStream()));
    Heater second = new Heater("second", wrapper);
    ProcessSystem process = new ProcessSystem();
    process.add(first);
    process.add(second);
    process.run();
    ComponentFateReport report = ComponentFateReport.forProcess(process, "methanol");
    assertEquals(1, report.getFeeds().size());
    assertEquals(1, report.getProducts().size());
    assertEquals(second.getOutletStream().getName(), report.getProducts().get(0).getStreamName());
  }

  /** Missing components are explicit zeros with an undefined inlet share when nothing enters. */
  @Test
  void absentAndZeroComponentsDoNotManufacturePercentages() {
    Stream feed = gas("feed", 1.0, 0.0);
    Stream product = feed.clone("product");
    ComponentFateReport absent = ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.singletonList(product), "MEG");
    assertFalse(absent.isComponentPresent());
    assertEquals(0.0, absent.getTotalInletKgPerHour());
    assertEquals(0.0, absent.getTotalOutletKgPerHour());
    assertEquals(0.0, absent.getRelativeClosureError());
    assertNull(absent.getProducts().get(0).getPercentOfInlet());
    assertNull(absent.getClosureErrorPercent());
    assertFalse(absent.getFeeds().get(0).isComponentPresent());
    ComponentFateReport zero = ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.singletonList(product), "methanol");
    assertTrue(zero.isComponentPresent());
    assertEquals(0.0, zero.getTotalInletKgPerHour());
    assertTrue(zero.isWithinTolerance(0.0, 0.0));
  }

  /** An intentionally incomplete boundary reports the measured loss instead of assigning a balancing outlet. */
  @Test
  void explicitBoundaryReportsIndependentLossAndProduction() {
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Stream product = feed.clone("product");
    product.setFlowRate(0.4 * feed.getFlowRate("kg/hr"), "kg/hr");
    double original = independentRate(feed, "methanol");
    ComponentFateReport report = ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.singletonList(product), "methanol");
    assertEquals(0.4 * original, report.getTotalOutletKgPerHour(), 1.0e-15);
    assertEquals(0.6 * original, report.getClosureErrorKgPerHour(), 1.0e-15);
    assertEquals(60.0, report.getClosureErrorPercent().doubleValue(), 1.0e-10);
    assertEquals(40.0, report.getProducts().get(0).getPercentOfInlet().doubleValue(), 1.0e-10);
    assertFalse(report.isWithinTolerance(1.0e-15, 1.0e-9));

    ComponentFateReport produced = ComponentFateReport.forBoundary(Collections.<StreamInterface>emptyList(),
        Collections.singletonList(product), "methanol");
    assertEquals(-independentRate(product, "methanol"), produced.getClosureErrorKgPerHour());
    assertEquals(-1.0, produced.getRelativeClosureError());
    assertNull(produced.getProducts().get(0).getPercentOfInlet());
    assertTrue(produced.toJson().contains("null"));
  }

  /** Phase inventory inconsistency remains measurable rather than forcing the phases to the total. */
  @Test
  void phaseClosureIsIndependentOfOverallComponentInventory() {
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Stream product = feed.clone("product");
    // This legacy setter accepts the total phase amount and multiplies it by the component x.
    double totalPhaseMoles = product.getFluid().getPhase(0).getNumberOfMolesInPhase();
    product.getFluid().getPhase(0).getComponent("methanol").setNumberOfMolesInPhase(0.5 * totalPhaseMoles);
    ComponentFateReport report = ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.singletonList(product), "methanol");
    assertEquals(0.5 * independentRate(product, "methanol"),
        report.getProducts().get(0).getPhaseClosureErrorKgPerHour(), 1.0e-15);
    assertEquals(0.0, report.getClosureErrorKgPerHour(), 1.0e-15);
  }

  /**
   * Snapshots never mutate streams and remain independent of subsequent simulation changes.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void snapshotPreservesStateAndSurvivesSerialization() throws Exception {
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Stream product = feed.clone("product");
    SystemInterface before = product.getFluid();
    UUID calculationId = product.getCalculationIdentifier();
    ComponentFateReport report = ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.singletonList(product), "methanol");
    assertSame(before, product.getFluid());
    assertEquals(calculationId, product.getCalculationIdentifier());
    String originalJson = report.toJson();
    product.setFlowRate(2.0 * product.getFlowRate("kg/hr"), "kg/hr");
    product.setName("changed name");
    assertEquals(originalJson, report.toJson());
    assertThrows(UnsupportedOperationException.class, () -> report.getProducts().clear());
    assertThrows(UnsupportedOperationException.class, () -> report.getProducts().get(0).getPhases().clear());
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(report);
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      ComponentFateReport restored = (ComponentFateReport) input.readObject();
      assertEquals(originalJson, restored.toJson());
    }
  }

  /** Rejects invalid data and duplicate physical streams before reporting an apparent balance. */
  @Test
  void invalidInputsAndRepeatedAliasesAreRejected() {
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Stream wrapper = new Stream("alias", feed);
    assertThrows(IllegalArgumentException.class,
        () -> ComponentFateReport.forBoundary(Arrays.asList(feed, wrapper), Collections.emptyList(), "methanol"));
    assertThrows(IllegalArgumentException.class, () -> ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.singletonList(wrapper), "methanol"));
    assertThrows(IllegalArgumentException.class, () -> ComponentFateReport.forProcess(null, "methanol"));
    assertThrows(IllegalArgumentException.class,
        () -> ComponentFateReport.forBoundary(Collections.emptyList(), Collections.emptyList(), " "));
    assertThrows(IllegalArgumentException.class, () -> ComponentFateReport
        .forBoundary(Collections.singletonList(new Stream("unconfigured")), Collections.emptyList(), "methanol"));
    ComponentFateReport report = ComponentFateReport.forBoundary(Collections.singletonList(feed),
        Collections.emptyList(), "methanol");
    assertThrows(IllegalArgumentException.class, () -> report.isWithinTolerance(Double.NaN, 0.0));
    assertThrows(IllegalArgumentException.class, () -> report.isWithinTolerance(0.0, -1.0));
  }

  /** Wrapper cycles and multiple material producers cannot form an unambiguous process boundary. */
  @Test
  void ambiguousTopologyFailsWithActionableMessages() {
    Stream first = new Stream("first");
    Stream second = new Stream("second", first);
    first.setStream(second);
    ProcessSystem cycle = new ProcessSystem();
    cycle.add(first);
    assertTrue(assertThrows(IllegalArgumentException.class, () -> ComponentFateReport.forProcess(cycle, "methanol"))
        .getMessage().contains("cycle"));
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Heater heater1 = new Heater("heater1", feed);
    Heater heater2 = new Heater("heater2", feed.clone("other feed"));
    heater2.setOutletStream(heater1.getOutletStream());
    ProcessSystem duplicate = new ProcessSystem();
    duplicate.add(heater1);
    duplicate.add(heater2);
    assertTrue(assertThrows(IllegalArgumentException.class, () -> ComponentFateReport.forProcess(duplicate, "methanol"))
        .getMessage().contains("producer"));
  }

  /** Units without a material-port contract and disconnected streams are visible to the caller. */
  @Test
  void coverageLimitationsAreExposed() {
    Stream feed = gas("feed", 1.0, 1.0e-7);
    Heater heater = new Heater("heater", feed);
    ProcessSystem process = new ProcessSystem();
    process.add(heater);
    process.add(new Adjuster("signal adjuster"));
    process.add(feed.clone("disconnected"));
    ComponentFateReport report = ComponentFateReport.forProcess(process, "methanol");
    assertEquals(Collections.singletonList("signal adjuster"), report.getUnitsWithoutDeclaredStreams());
    assertEquals(Collections.singletonList("disconnected"), report.getUnconnectedStreams());
    assertEquals(1, report.getFeeds().size());
    assertEquals(1, report.getProducts().size());
  }
}
