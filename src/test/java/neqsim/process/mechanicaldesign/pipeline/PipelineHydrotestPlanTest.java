package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.mechanicaldesign.pipeline.PipelineHydrotestPlan.Endpoint;
import neqsim.process.mechanicaldesign.pipeline.PipelineHydrotestPlan.Section;
import neqsim.process.mechanicaldesign.pipeline.PipelineHydrotestPlan.Span;
import neqsim.process.mechanicaldesign.pipeline.PipelineHydrotestPlan.ThermalBasis;
import neqsim.process.mechanicaldesign.pipeline.PipelineHydrotestPlan.ThermalResponse;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Grid-optimal hydrotest, transition constraints, per-grade stress and sealed-hold regressions.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PipelineHydrotestPlanTest extends NeqSimTest {
  /** Checks unit conversion and ownership against independent EOS analytical derivatives. */
  @Test
  void derivesLiquidPropertiesOnOneConsistentVolumeBasisWithoutMutatingTheSource() {
    SystemInterface liquid = new SystemSrkEos(300.0, 100.0);
    liquid.addComponent("n-heptane", 1.0);
    liquid.setMixingRule(2);
    liquid.useVolumeCorrection(false);
    new ThermodynamicOperations(liquid).TPflash();
    liquid.init(3);
    double expectedBeta = liquid.getPhase(0).getIsobaricThermalExpansivity();
    double expectedKappa = liquid.getPhase(0).getIsothermalCompressibility() / 1.0e5;
    double originalMoles = liquid.getTotalNumberOfMoles();
    ThermalBasis basis = ThermalBasis.fromLiquid(liquid, 200e9, 0.3, 12e-6, true,
        "Synthetic unshifted SRK n-heptane derivative comparison");
    assertEquals(expectedBeta, basis.getLiquidExpansionPerK(), Math.abs(expectedBeta) * 1e-4);
    assertEquals(expectedKappa, basis.getLiquidCompressibilityPerPa(), Math.abs(expectedKappa) * 1e-4);
    assertEquals(300.0, liquid.getTemperature(), 0.0);
    assertEquals(100.0, liquid.getPressure(), 0.0);
    assertEquals(originalMoles, liquid.getTotalNumberOfMoles(), 0.0);
    SystemInterface gas = new SystemSrkEos(300.0, 1.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    assertThrows(IllegalArgumentException.class,
        () -> ThermalBasis.fromLiquid(gas, 200e9, 0.3, 12e-6, true, "Gas is outside the sealed-liquid basis"));
    liquid.setForcePhaseTypes(true);
    assertThrows(IllegalArgumentException.class,
        () -> ThermalBasis.fromLiquid(liquid, 200e9, 0.3, 12e-6, true, "Forced phase is not an equilibrium check"));
  }

  /** Finite inputs must not create infinite volume or a serializable success with nonfinite totals. */
  @Test
  void rejectsOverflowedSpanSectionAndRouteVolumes() {
    assertThrows(IllegalArgumentException.class, () -> new Span("span-overflow", "synthetic", 0, 1, 0, 0, 1e200, 1e198,
        1e198, 448, 1, 0.95, "Numerical range regression"));
    List<Span> separate = new ArrayList<Span>();
    List<Span> together = new ArrayList<Span>();
    for (int i = 0; i < 4; i++) {
      separate.add(new Span("separate-" + i, "synthetic", i, i + 1, 0, 0, 1e154, 1e153, 1e153, i % 2 == 0 ? 448 : 896,
          i % 2 == 0 ? 10 : 90, .95, "Numerical range regression"));
      together.add(new Span("together-" + i, "synthetic", i, i + 1, 0, 0, 1e154, 1e153, 1e153, 448, 10, .95,
          "Numerical range regression"));
    }
    assertThrows(IllegalArgumentException.class, () -> PipelineHydrotestPlan.calculate(separate, 1000));
    assertThrows(IllegalArgumentException.class, () -> PipelineHydrotestPlan.calculate(together, 1000));
  }

  /** The wall sensitivity comparison preserves the nominal annular steel volume exactly. */
  @Test
  void reportsSteelQuantityAlongsideTheFourWallAlternatives() {
    double previousMass = 0.0;
    for (double wall : new double[] {0.00953, 0.01031, 0.01113, 0.01191}) {
      PipelineHydrotestPlan plan = PipelineHydrotestPlan.calculate(workedRoute(wall), 1000.0);
      double expected = 0.0;
      for (Span span : plan.getSpans()) {
        double bore = span.getOutsideDiameterM() - 2 * span.getNominalWallM();
        expected += Math.PI / 4.0 * (span.getOutsideDiameterM() * span.getOutsideDiameterM() - bore * bore)
            * (span.getToM() - span.getFromM()) * 7850.0;
      }
      assertEquals(expected, plan.getSteelMassKg(7850.0), expected * 1.0e-13);
      assertTrue(plan.getSteelMassKg(7850.0) > previousMass);
      previousMass = plan.getSteelMassKg(7850.0);
    }
  }

  /** Checks preserves corrected sixty kilometre counts and independent minimum. */
  @Test
  void preservesCorrectedSixtyKilometreCountsAndIndependentMinimum() {
    double[] walls = {0.00953, 0.01031, 0.01113, 0.01191};
    int[] expected = {17, 7, 5, 3};
    for (int i = 0; i < walls.length; i++) {
      List<Span> spans = workedRoute(walls[i]);
      PipelineHydrotestPlan plan = PipelineHydrotestPlan.calculate(spans, 1000.0);
      assertEquals(expected[i], plan.getMinimumSectionCount(),
          "Incoming and outgoing joint constraints must both remain");
      assertEquals(independentShortestPartition(spans), plan.getMinimumSectionCount());
      int cursor = 0;
      double fill = 0.0;
      for (Section section : plan.getSections()) {
        assertEquals(cursor, section.getFirstSpan());
        assertTrue(section.getEndSpanExclusive() > cursor);
        assertTrue(section.getPressureMarginMPa() >= 0.0);
        assertEquals(2 * (section.getEndSpanExclusive() - section.getFirstSpan()), section.getEndpoints().size());
        double peak = 0.0;
        for (Endpoint endpoint : section.getEndpoints()) {
          assertTrue(endpoint.getPressureMPa() >= endpoint.getMinimumPressureMPa() - 2.0e-12);
          assertTrue(endpoint.getPressureMPa() <= endpoint.getMaximumPressureMPa() + 2.0e-12);
          assertTrue(endpoint.getHoopFractionSmys() <= 0.95 + 2.0e-13);
          peak = Math.max(peak, endpoint.getHoopFractionSmys());
        }
        assertEquals(peak, section.getPeakHoopFractionSmys(), 0.0);
        cursor = section.getEndSpanExclusive();
        fill += section.getFillVolumeM3();
      }
      assertEquals(600, cursor);
      assertEquals(fill, plan.getFillVolumeM3(), 0.0);
      double independentFill = 0.0;
      for (Span span : spans) {
        double radius = span.getOutsideDiameterM() / 2.0 - span.getNominalWallM();
        independentFill += Math.PI * radius * radius * (span.getToM() - span.getFromM());
      }
      assertEquals(independentFill, plan.getFillVolumeM3(), 1.0e-8);
    }
  }

  /** Checks retains different strengths at the same joint. */
  @Test
  void retainsDifferentStrengthsAtTheSameJoint() {
    Span weak = new Span("weak", "synthetic 250", 0, 100, 0, 0, 0.5, 0.01, 0.01, 250, 8, 0.95, "Project A");
    Span strong = new Span("strong", "synthetic 500", 100, 200, 0, 0, 0.5, 0.01, 0.01, 500, 15, 0.95, "Project B");
    PipelineHydrotestPlan plan = PipelineHydrotestPlan.calculate(Arrays.asList(weak, strong), 1000.0);
    assertEquals(2, plan.getMinimumSectionCount());
    assertEquals(8.0, plan.getSections().get(0).getMinimumPumpPressureMPa(), 0.0);
    assertEquals(15.0, plan.getSections().get(1).getMinimumPumpPressureMPa(), 0.0);
    Endpoint incoming = plan.getSections().get(0).getEndpoints().get(1);
    Endpoint outgoing = plan.getSections().get(1).getEndpoints().get(0);
    assertEquals(incoming.getChainageM(), outgoing.getChainageM(), 0.0);
    assertEquals(0.8, incoming.getHoopFractionSmys(), 1.0e-15);
    assertEquals(0.75, outgoing.getHoopFractionSmys(), 1.0e-15);
  }

  /** Checks uses both endpoint elevations and rejects an infeasible single span. */
  @Test
  void usesBothEndpointElevationsAndRejectsAnInfeasibleSingleSpan() {
    Span rising = new Span("up", "X65", 0, 1000, 0, 100, 0.6096, 0.01031, 0.01031, 448, 12.5, 0.95, "Synthetic basis");
    Section section = PipelineHydrotestPlan.calculate(Collections.singletonList(rising), 1000).getSections().get(0);
    assertEquals(13.480665, section.getMinimumPumpPressureMPa(), 1.0e-12);
    assertEquals(12.5, section.getEndpoints().get(1).getPressureMPa(), 1.0e-12);
    Span insufficient = new Span("up-thin", "X65", 0, 1000, 0, 100, 0.6096, 0.00953, 0.00953, 448, 12.5, 0.95,
        "Synthetic basis");
    assertThrows(IllegalArgumentException.class,
        () -> PipelineHydrotestPlan.calculate(Collections.singletonList(insufficient), 1000));
  }

  /** Checks calculates signed thermal pressure from liquid and pipe compliance. */
  @Test
  void calculatesSignedThermalPressureFromLiquidAndPipeCompliance() {
    Span span = new Span("hold", "X65", 0, 1000, 0, 0, 0.6, 0.012, 0.012, 448, 8, 0.95, "Synthetic hold");
    PipelineHydrotestPlan plan = PipelineHydrotestPlan.calculate(Collections.singletonList(span), 1000);
    ThermalBasis restrained = new ThermalBasis(210e-6, 4.5e-10, 200e9, 0.3, 12e-6, true,
        "Synthetic liquid/material derivatives");
    ThermalResponse warm = plan.assessShutIn(0, 12.0, 5.0, Collections.singletonList(restrained));
    assertEquals(0.26391143911439114, warm.getPressureRiseMPaPerK(), 1.0e-14);
    assertEquals(13.319557195571956, warm.getFinalPumpPressureMPa(), 1.0e-12);
    assertTrue(warm.isWithinTestWindow());
    ThermalResponse cool = plan.assessShutIn(0, 8.0, -1.0, Collections.singletonList(restrained));
    assertFalse(cool.isWithinTestWindow(), "Cooling below the minimum hold pressure is a failed hold window");
    ThermalBasis free = new ThermalBasis(210e-6, 4.5e-10, 200e9, 0.3, 12e-6, false, "Synthetic free closed ends");
    assertEquals(0.2530909090909091,
        plan.assessShutIn(0, 12.0, 1.0, Collections.singletonList(free)).getPressureRiseMPaPerK(), 1.0e-14);
    assertFalse(plan.assessShutIn(0, 17.0, 1.0, Collections.singletonList(restrained)).isWithinTestWindow());
  }

  /** Checks rejects gaps bad properties and invalid hold pressure without mutating inputs. */
  @Test
  void rejectsGapsBadPropertiesAndInvalidHoldPressureWithoutMutatingInputs() {
    List<Span> spans = workedRoute(0.01031);
    PipelineHydrotestPlan plan = PipelineHydrotestPlan.calculate(spans, 1000);
    spans.clear();
    assertEquals(600, plan.getSpans().size());
    assertThrows(UnsupportedOperationException.class, () -> plan.getSections().clear());
    assertThrows(UnsupportedOperationException.class, () -> plan.getSections().get(0).getEndpoints().clear());
    assertThrows(IllegalArgumentException.class,
        () -> PipelineHydrotestPlan.calculate(Collections.<Span>emptyList(), 1000));
    assertThrows(IllegalArgumentException.class, () -> PipelineHydrotestPlan.calculate(plan.getSpans(), Double.NaN));
    assertThrows(IllegalArgumentException.class,
        () -> PipelineHydrotestPlan.calculate(Arrays.asList(plan.getSpans().get(0), plan.getSpans().get(2)), 1000));
    assertThrows(IllegalArgumentException.class,
        () -> plan.assessShutIn(0, -1.0, 1.0, Collections.<ThermalBasis>emptyList()));
    assertThrows(IllegalArgumentException.class,
        () -> new ThermalBasis(1e-4, -1e-10, 200e9, 0.3, 12e-6, true, "Invalid"));
  }

  /**
   * Frozen synthetic notebook geometry/basis; no stochastic building generator is rerun here. The seven material
   * intervals are the corrected notebook's published route table.
   *
   * @param classOneWall Class1 wall in metres
   * @return 600 independent 100m spans
   */
  static List<Span> workedRoute(double classOneWall) {
    double[] elevation = {50, 120, 310, 420, 260, 90, 40, 180, 350, 520, 400, 230, 150};
    List<Span> spans = new ArrayList<Span>();
    for (int i = 0; i < 600; i++) {
      double x = i * 100.0;
      int location = x < 17600 ? 1 : x < 22400 ? 2 : x < 37600 ? 1 : x < 39600 ? 2 : x < 43200 ? 3 : x < 44500 ? 2 : 1;
      double wall = location == 1 ? classOneWall : location == 2 ? 0.01191 : 0.01427;
      spans.add(new Span("span-" + i, "X65 illustrative448MPa", x, x + 100, elevation(elevation, i),
          elevation(elevation, i + 1), 0.6096, wall, wall, 448, location == 3 ? 15.0 : 12.5, 0.95,
          "Synthetic60km route; explicit project factors; licensedtableverificationopen"));
    }
    return spans;
  }

  /**
   * @param anchors elevations at5km anchors
   * @param station 100m station index
   * @return linearly interpolated elevation
   */
  private static double elevation(double[] anchors, int station) {
    if (station == 600) {
      return anchors[12];
    }
    int segment = station / 50;
    return anchors[segment] + (anchors[segment + 1] - anchors[segment]) * (station % 50) / 50.0;
  }

  /**
   * Independent shortest-path dynamic program over every feasible boundary pair. It reconstructs endpoint gauge
   * pressure relative to each proposed pump location.
   *
   * @param spans synthetic route
   * @return minimum number of feasible edges from first to last boundary
   */
  private static int independentShortestPartition(List<Span> spans) {
    int[] cost = new int[spans.size() + 1];
    Arrays.fill(cost, spans.size() + 1);
    cost[0] = 0;
    for (int start = 0; start < spans.size(); start++) {
      double referenceElevation = spans.get(start).getFromElevationM();
      double lower = Double.NEGATIVE_INFINITY, upper = Double.POSITIVE_INFINITY;
      for (int end = start; end < spans.size(); end++) {
        Span span = spans.get(end);
        for (double z : new double[] {span.getFromElevationM(), span.getToElevationM()}) {
          double head = (z - referenceElevation) * 1000.0 * 9.80665 / 1.0e6;
          lower = Math.max(lower, span.getMinimumPressureMPa() + head);
          upper = Math.min(upper, span.getMaximumPressureMPa() + head);
        }
        if (lower > upper) {
          break;
        }
        cost[end + 1] = Math.min(cost[end + 1], cost[start] + 1);
      }
    }
    return cost[spans.size()];
  }
}
