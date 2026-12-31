package neqsim.process.chemistry.scale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import neqsim.process.equipment.pipeline.PipeBeggsAndBrills;
import neqsim.process.equipment.stream.Stream;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Mineral identity, ion conservation and inactive bounds for the sulfate transport screen.
 *
 * @author ESOL
 * @version 1.0
 */
class SulfateDepositionTest {
  private static final double WATER_KG_L = 0.98;
  private static final double FLOW = 1.0e-5;

  /**
   * Mixes NaCl, metal chloride and sodium sulfate on an explicit litre-of-solution basis.
   *
   * @param mineral sulfate mineral
   * @param metal metal chloride mol/L
   * @param sulfate sodium sulfate mol/L
   * @return free-ion feed mol/kg water
   */
  private static Map<String, Double> feed(ScaleMineral mineral, double metal, double sulfate) {
    Map<String, Double> ions = new LinkedHashMap<String, Double>();
    ions.put("Na+", (1.0 + 2.0 * sulfate) / WATER_KG_L);
    ions.put("Cl-", (1.0 + 2.0 * metal) / WATER_KG_L);
    ions.put(mineral.getCation(), metal / WATER_KG_L);
    ions.put("SO4--", sulfate / WATER_KG_L);
    return ions;
  }

  /**
   * Solves a horizontal isothermal brine carrier. The side calculation uses its own conservative salt feed.
   *
   * @return solved pipe
   */
  private static PipeBeggsAndBrills pipe() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 10.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule("classic");
    Stream inlet = new Stream("water", fluid);
    inlet.setFlowRate(36.0, "kg/hr");
    inlet.run();
    PipeBeggsAndBrills pipe = new PipeBeggsAndBrills("test section", inlet);
    pipe.setLength(3.0);
    pipe.setDiameter(0.02);
    pipe.setElevation(0.0);
    pipe.setAngle(0.0);
    pipe.setNumberOfIncrements(6);
    pipe.setRunIsothermal(true);
    pipe.run();
    return pipe;
  }

  /**
   * Exercises both the normal pipeline entry point and its structured reporting on the issue feed.
   *
   * @param model native electrolyte activity backend
   */
  @ParameterizedTest
  @EnumSource(ScaleBrineActivities.Model.class)
  void bariteClosesBothIonsOverSolvedPipe(ScaleBrineActivities.Model model) {
    ScaleMineral mineral = ScaleMineral.BARITE;
    Map<String, Double> ions = feed(mineral, 0.001, 0.001);
    ScalePredictionCalculator screen = new ScalePredictionCalculator();
    screen.setCalciumConcentration(0.0);
    screen.setBicarbonateConcentration(0.0);
    screen.setBariumConcentration(137.327);
    screen.setSulphateConcentration(96.06);
    screen.setSodiumConcentration(1.002 * 22990.0);
    screen.setTotalDissolvedSolids(58900.0);
    screen.setTemperatureCelsius(25.0);
    screen.setPressureBara(10.0);
    screen.setPH(7.0);
    screen.setCO2PartialPressure(0.0);
    screen.calculate();
    assertTrue(screen.getBaSO4SaturationIndex() > 0.0);
    assertEquals(Double.NEGATIVE_INFINITY, screen.getCaCO3SaturationIndex());

    SulfateDeposition transport = new SulfateDeposition(mineral, model, ions, 1000.0 * WATER_KG_L, FLOW, 0.04, 1.0e-4);
    ScaleDepositionAccumulator acc = new ScaleDepositionAccumulator(pipe()).setSulfateDeposition(transport)
        .setServiceYears(1.0 / 365.0).evaluate();
    List<Double> si = acc.getSegmentSaturationIndex();
    assertEquals(6, si.size());
    assertTrue(si.get(0) > 0.0 && si.get(5) < si.get(0));
    double massKg = acc.getTotalDepositionMassKg();
    assertTrue(massKg > 0.0);
    Map<?, ?> output = (Map<?, ?>) acc.toMap().get("sulfateTransport");
    Map<?, ?> dissolved = (Map<?, ?>) output.get("dissolvedMolKgWater");
    double wall = (Double) output.get("depositedMolKgWater");
    double suspended = (Double) output.get("suspendedMolKgWater");
    assertTrue(wall > 0.0 && suspended > 0.0);
    for (String ion : new String[] {"Ba++", "SO4--"}) {
      assertEquals(ions.get(ion), (Double) dissolved.get(ion) + suspended + wall, 1e-13);
    }
    assertEquals(wall * transport.getWaterMassRateKgS() * 86400.0 * mineral.getMolarMassKgMol(), massKg, 1e-12);
    assertEquals("OUT_OF_DOMAIN", output.get("qualification"));
    assertEquals(model.name(), output.get("activityModel"));
    assertEquals(massKg, acc.evaluate().getTotalDepositionMassKg(), 1e-12);
    assertEquals(0.0, acc.setInhibitorEfficiency(1.0).evaluate().getTotalDepositionMassKg());

    assertEquals(0.0, acc.setSulfateDeposition(null)
        .setBrineChemistry(0.0, 0.0, 96.06, 137.327, 1.002 * 22990.0, 58900.0).evaluate().getTotalDepositionMassKg());
  }

  /**
   * Covers sulfate-free, inhibited formation, no residence, undersaturation and no attachment, including a second
   * mineral with excess sulfate to detect double counting or incorrect stoichiometry.
   *
   * @param model native electrolyte backend
   */
  @ParameterizedTest
  @EnumSource(ScaleBrineActivities.Model.class)
  void sulfateBoundsAndCelestite(ScaleBrineActivities.Model model) {
    for (ScaleMineral mineral : new ScaleMineral[] {ScaleMineral.BARITE, ScaleMineral.CELESTITE}) {
      Map<String, Double> absent = feed(mineral, 0.001, 0.0);
      SulfateDeposition.Profile control = new SulfateDeposition(mineral, model, absent, 980.0, FLOW, 0.1, 0.01)
          .newProfile();
      control.advance(10.0, 0.02, 298.15, 10.0);
      assertEquals(Double.NEGATIVE_INFINITY, control.getLastSI());
      assertEquals(0.0, control.getLastWallMolKg());
      assertEquals(0.0, control.getSuspendedMolKg());
      Map<String, Double> ions = feed(mineral, 0.025, 0.04);
      SulfateDeposition.Profile inert = new SulfateDeposition(mineral, model, ions, 980.0, FLOW, 0.0, 0.01)
          .newProfile();
      inert.advance(10.0, 0.02, 298.15, 10.0);
      assertTrue(inert.getLastSI() > 0);
      assertEquals(0.0, inert.getSuspendedMolKg() + inert.getLastWallMolKg());
      SulfateDeposition.Profile active = new SulfateDeposition(mineral, model, ions, 980.0, FLOW, 0.1, 0.001)
          .newProfile();
      active.advance(0.0, 0.02, 298.15, 10.0);
      assertEquals(0.0, active.getSuspendedMolKg() + active.getLastWallMolKg());
      active.advance(1.0, 0.02, 298.15, 10.0);
      assertTrue(active.getLastWallMolKg() > 0.0);
      double solid = active.getSuspendedMolKg() + active.getLastWallMolKg();
      for (String ion : new String[] {mineral.getCation(), "SO4--"}) {
        assertEquals(ions.get(ion), active.getDissolvedMolKg(ion) + solid, 1e-12);
      }
      SulfateDeposition.Profile dilute = new SulfateDeposition(mineral, model, feed(mineral, 1e-9, 1e-9), 980.0, FLOW,
          0.1, 0.01).newProfile();
      dilute.advance(1.0, 0.02, 298.15, 10.0);
      assertTrue(dilute.getLastSI() < 0.0);
      assertEquals(0.0, dilute.getSuspendedMolKg() + dilute.getLastWallMolKg());
    }
  }

  /**
   * Checks simultaneous capture, bulk formation and direct wall growth when both dimensionless rates are equal.
   * Doubling the service duration or repeating the run must not double count an earlier parcel.
   */
  @Test
  void simultaneousPathwaysAndRepeatedExposure() {
    Map<String, Double> ions = feed(ScaleMineral.BARITE, 0.002, 0.001);
    SulfateDeposition transport = new SulfateDeposition(ScaleMineral.BARITE, ScaleBrineActivities.Model.PITZER, ions,
        980.0, FLOW, 0.02, 2e-4, 1e-4);
    ScaleDepositionAccumulator acc = new ScaleDepositionAccumulator(pipe()).setSulfateDeposition(transport);
    double wall = acc.evaluate().getTotalDepositionMassKg();
    assertTrue(wall > 0.0);
    assertEquals(wall, acc.evaluate().getTotalDepositionMassKg(), 1e-12);
    acc.setServiceYears(2.0);
    assertTrue(!acc.isEvaluated());
    assertTrue(acc.getSegmentDepositionMassKg().isEmpty());
    assertEquals(2.0 * wall, acc.evaluate().getTotalDepositionMassKg(), 1e-12);
    assertEquals(0.0, acc.setServiceYears(0.0).evaluate().getTotalDepositionMassKg());
    assertEquals(0.0, acc.setServiceYears(1.0).setInhibitorEfficiency(1.0).evaluate().getTotalDepositionMassKg());
    SulfateDeposition.Profile mixed = transport.newProfile();
    mixed.advance(0.75, 0.02, 298.15, 10.0);
    assertTrue(mixed.getSuspendedMolKg() > 0.0);
    assertTrue(mixed.getLastWallMolKg() > 0.0);
    double retained = mixed.getSuspendedMolKg() + mixed.getLastWallMolKg();
    assertEquals(ions.get("SO4--"), mixed.getDissolvedMolKg("SO4--") + retained, 1e-13);
  }

  /** The coupled solver uses the caller's current configuration and publishes results to that same accumulator. */
  @Test
  void closedLoopUsesLiveAccumulator() {
    PipeBeggsAndBrills pipe = pipe();
    ScaleDepositionAccumulator acc = new ScaleDepositionAccumulator(pipe);
    ClosedLoopDepositionSolver solver = new ClosedLoopDepositionSolver(pipe, acc).setMaxIterations(1);
    SulfateDeposition transport = new SulfateDeposition(ScaleMineral.BARITE, ScaleBrineActivities.Model.PITZER,
        feed(ScaleMineral.BARITE, 0.001, 0.001), 980.0, FLOW, 0.05, 1e-4);
    acc.setSulfateDeposition(transport).setServiceYears(1.0 / 365.0);
    solver.solve();
    assertTrue(acc.isEvaluated());
    assertTrue(acc.getMaxThicknessMm() > 0.0);
    assertEquals(acc.getMaxThicknessMm(), solver.getMaxThicknessHistoryMm().get(0), 0.0);
    acc.setInhibitorEfficiency(1.0);
    solver.solve();
    assertEquals(0.0, acc.getMaxThicknessMm());
    assertEquals(0.0, solver.getMaxThicknessHistoryMm().get(0));
  }

  /**
   * A serialized accumulator from 6db6939a predates the sulfate inventories. Its original pipe is transient.
   *
   * @throws IOException if the historical fixture cannot be read
   * @throws ClassNotFoundException if the accumulator is unavailable
   */
  @Test
  void restoresHistoricalCalciteConfiguration() throws IOException, ClassNotFoundException {
    try (InputStream fixture = getClass().getResourceAsStream("legacy_calcite_accumulator.b64");
        ObjectInputStream stream = new ObjectInputStream(Base64.getMimeDecoder().wrap(fixture))) {
      ScaleDepositionAccumulator accumulator = (ScaleDepositionAccumulator) stream.readObject();
      accumulator.setServiceYears(2.0);
      assertTrue(accumulator.getSegmentDepositionMassKg().isEmpty());
      assertEquals(false, accumulator.isEvaluated());
    }
  }

  /** Crystal molar volume changes the conversion for the same molar flux. */
  @Test
  void kineticsUsesSelectedSolidVolumeAndZeroTransportBound() {
    for (ScaleMineral mineral : ScaleMineral.values()) {
      ScaleKinetics kinetics = new ScaleKinetics().setMineral(mineral).setSaturationIndex(1.0)
          .setMassTransfer(1.0e-6, 1.0e-3, 0.0).evaluate();
      assertEquals(1.0e-6 * mineral.getMolarVolumeM3Mol() * 1000.0 * 31536000.0,
          kinetics.getTransportLimitedGrowthMmYr(), 1e-12);
      assertEquals(0.0, kinetics.setMassTransfer(0.0, 1.0e-3, 0.0).evaluate().getEffectiveGrowthRateMmYr());
    }
    assertThrows(IllegalArgumentException.class, () -> new SulfateDeposition(ScaleMineral.CALCITE,
        ScaleBrineActivities.Model.PITZER, feed(ScaleMineral.BARITE, 0.0, 0.0), 980.0, FLOW, 0.1, 0.01));
  }
}
