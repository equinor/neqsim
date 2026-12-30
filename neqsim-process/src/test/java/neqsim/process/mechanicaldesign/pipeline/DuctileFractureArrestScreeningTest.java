package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.mechanicaldesign.pipeline.DuctileFractureArrestScreening.Parameters;
import neqsim.process.mechanicaldesign.pipeline.DuctileFractureArrestScreening.Service;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Formula, between-sample crossing, correction-basis and unsupported-service regression evidence.
 *
 * @author NeqSim
 * @version 1.0
 */
class DuctileFractureArrestScreeningTest extends NeqSimTest {
  private static PipelineDecompressionCurve referenceCurve;

  /** Constructs a shared immutable reference curve once; material assessments never mutate it. */
  @BeforeAll
  static void createReference() {
    referenceCurve = PipelineDecompressionCurve.calculate(PipelineDecompressionCurveTest.gas("methane", 315.0, 40.0),
        5.0e5, 96);
  }

  /** Independently implements the published SI equation using its direct inverse cosine. */
  @Test
  void arrestPressureMatchesThePublishedSiEquation() {
    Parameters parameters = parameters(40.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS);
    for (double energy : new double[] {1.0, 20.0, 40.0, 95.0}) {
      double resistance = energy / 8.0e-5;
      double expected = 2.0 * 0.01 * 420.0e6 / (3.33 * Math.PI * 0.3)
          * Math.acos(Math.exp(-Math.PI * resistance * 207.0e9 / (24.0 * 420.0e6 * 420.0e6 * Math.sqrt(0.3 * 0.01))));
      assertEquals(expected, DuctileFractureArrestScreening.arrestPressurePa(parameters, energy), expected * 1.0e-13);
    }
    assertTrue(DuctileFractureArrestScreening.arrestPressurePa(parameters, 1.0e-12) > 0.0);
  }

  /** Verifies the minimum by a separate dense sweep and detects a just-insufficient energy. */
  @Test
  void minimumToughnessPassesIndependentDensePressureSweep() {
    Parameters parameters = parameters(40.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS);
    DuctileFractureArrestScreening result = DuctileFractureArrestScreening.assess(referenceCurve, parameters);
    assertFalse(result.isReferralRequired());
    assertTrue(result.getMinimumRawCharpyJ() > 0.0 && result.getMinimumRawCharpyJ() < 95.0);
    assertTrue(denseSweepMinimum(referenceCurve, result.getMinimumRawCharpyJ()) >= -1.0e-5);
    assertTrue(denseSweepMinimum(referenceCurve, result.getMinimumRawCharpyJ() * 0.99) < -0.01);
    assertTrue(result.getChecks().get(0).isPassing());
    assertTrue(result.getSuppliedMinimumVelocityMarginMPerS() >= -1.0e-9);
    assertEquals("NUMERICAL_SCREENING_ONLY", result.toMap().get("status"));
    assertThrows(UnsupportedOperationException.class, () -> result.getChecks().clear());
  }

  /**
   * Sweeps a dense pressure grid with a direct transcription of the cited formulas.
   *
   * @param curve frozen decompression samples
   * @param energy trial raw Charpy energy in J
   * @return smallest sampled decompression-minus-fracture speed in m/s
   */
  private static double denseSweepMinimum(PipelineDecompressionCurve curve, double energy) {
    double fractureAreaResistance = energy / 8.0e-5;
    double arrestPressure = 2.0 * 0.01 * 420.0e6 / (3.33 * Math.PI * 0.3) * Math.acos(
        Math.exp(-Math.PI * fractureAreaResistance * 207.0e9 / (24.0 * 420.0e6 * 420.0e6 * Math.sqrt(0.3 * 0.01))));
    double minimum = Double.POSITIVE_INFINITY;
    List<PipelineDecompressionCurve.Point> points = curve.getPoints();
    for (int index = 1; index < points.size(); index++) {
      PipelineDecompressionCurve.Point high = points.get(index - 1);
      PipelineDecompressionCurve.Point low = points.get(index);
      for (int sample = 0; sample <= 500; sample++) {
        double fraction = sample / 500.0;
        double pressure = low.getPressurePa() + fraction * (high.getPressurePa() - low.getPressurePa());
        double wave = low.getWaveSpeedMPerS() + fraction * (high.getWaveSpeedMPerS() - low.getWaveSpeedMPerS());
        if (wave < 0.0) {
          continue;
        }
        double ratio = (pressure - 101325.0) / arrestPressure;
        double fracture = ratio <= 1.0 ? 0.0
            : 2.75e-4 * 420.0e6 / Math.sqrt(fractureAreaResistance) * Math.pow(ratio - 1.0, 1.0 / 6.0);
        minimum = Math.min(minimum, wave - fracture);
      }
    }
    return minimum;
  }

  /** Keeps raw model energy separate from a caller-sourced correction multiplier. */
  @Test
  void explicitCorrectionChangesRequiredAndAvailableEnergyConsistently() {
    DuctileFractureArrestScreening original = DuctileFractureArrestScreening.assess(referenceCurve,
        parameters(40.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS));
    DuctileFractureArrestScreening corrected = DuctileFractureArrestScreening.assess(referenceCurve,
        parameters(80.0, 2.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS));
    assertEquals(original.getMinimumRawCharpyJ(), corrected.getMinimumRawCharpyJ());
    assertEquals(original.getMinimumCorrectedCharpyJ() * 2.0, corrected.getMinimumCorrectedCharpyJ(), 1.0e-12);
    assertEquals(original.getSuppliedMinimumVelocityMarginMPerS(), corrected.getSuppliedMinimumVelocityMarginMPerS());
    assertEquals(original.getChecks().get(0).getUtilization(), corrected.getChecks().get(0).getUtilization(), 1.0e-12);
  }

  /** Confirms absolute fluid pressures are converted to differential fracture driving pressure. */
  @Test
  void externalPressureReducesTheSameFluidCurveDrivingPressure() {
    DuctileFractureArrestScreening seaLevel = DuctileFractureArrestScreening.assess(referenceCurve,
        parameters(40.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS));
    DuctileFractureArrestScreening external = DuctileFractureArrestScreening.assess(referenceCurve,
        parameters(40.0, 1.0, 359.0e6, 1.0e6, Service.HYDROCARBON_GAS));
    assertTrue(external.getMinimumRawCharpyJ() < seaLevel.getMinimumRawCharpyJ());
    assertReferral(DuctileFractureArrestScreening.assess(referenceCurve,
        parameters(40.0, 1.0, 359.0e6, 4.0e6, Service.HYDROCARBON_GAS)), "NO_POSITIVE_INITIAL_DRIVING_PRESSURE");
  }

  /** High grade, high raw toughness, CO2 and hydrogen declarations never manufacture a required toughness. */
  @Test
  void unsupportedMaterialsAndServicesReturnReferralsWithoutToughness() {
    assertReferral(DuctileFractureArrestScreening.assess(referenceCurve,
        parameters(40.0, 1.0, 450.0e6, 101325.0, Service.HYDROCARBON_GAS)), "X65_OR_HIGHER_STRENGTH");
    assertReferral(
        DuctileFractureArrestScreening.assess(referenceCurve,
            parameters(120.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS)),
        "SUPPLIED_RAW_TOUGHNESS_ABOVE_EMPIRICAL_RANGE");
    for (Service service : new Service[] {Service.CO2_RICH, Service.HYDROGEN_SERVICE, Service.OTHER}) {
      assertReferral(
          DuctileFractureArrestScreening.assess(referenceCurve, parameters(40.0, 1.0, 359.0e6, 101325.0, service)),
          "SERVICE_OUTSIDE_BOUNDED_BATTELLE_SCOPE");
    }
  }

  /** Fluid composition guards remain active when the caller supplies a hydrocarbon service label. */
  @Test
  void compositionGuardsCannotBeBypassedWithAServiceLabel() {
    SystemInterface hydrogenBlend = new SystemSrkEos(315.0, 40.0);
    hydrogenBlend.addComponent("methane", 0.999);
    hydrogenBlend.addComponent("hydrogen", 0.001);
    hydrogenBlend.setMixingRule(2);
    Parameters parameters = parameters(40.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS);
    assertReferral(DuctileFractureArrestScreening.assess(PipelineDecompressionCurve.calculate(hydrogenBlend, 5.0e5, 16),
        parameters), "HYDROGEN_PRESENT");
    PipelineDecompressionCurve co2 = PipelineDecompressionCurve
        .calculate(PipelineDecompressionCurveTest.gas("CO2", 315.0, 40.0), 5.0e5, 16);
    assertReferral(DuctileFractureArrestScreening.assess(co2, parameters), "CO2_DOMINANT_FLUID");
  }

  /** Truncated paths and cases beyond the low-toughness bracket are visibly unsupported. */
  @Test
  void incompleteCurvesAndUnbracketedEnergyStayUnqualified() {
    PipelineDecompressionCurve shortCurve = PipelineDecompressionCurve
        .calculate(PipelineDecompressionCurveTest.gas("methane", 315.0, 40.0), 3.8e6, 8);
    assertReferral(DuctileFractureArrestScreening.assess(shortCurve,
        parameters(40.0, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS)), "INCOMPLETE_DECOMPRESSION_CURVE");
    Parameters thinWall = new Parameters(1.2, 0.006, 359.0e6, 420.0e6, 207.0e9, 40.0, 8.0e-5, 2.75e-4, 1.0, 101325.0,
        Service.HYDROCARBON_GAS, "Synthetic thin-wall case", "Explicit uncorrected case");
    assertReferral(DuctileFractureArrestScreening.assess(referenceCurve, thinWall),
        "RAW_TOUGHNESS_ABOVE_EMPIRICAL_RANGE");
  }

  /** Required dimensional inputs and factor provenance cannot be omitted. */
  @Test
  void rejectsInvalidGeometryAndMissingInputSources() {
    assertThrows(IllegalArgumentException.class, () -> new Parameters(0.6, 0.3, 359.0e6, 420.0e6, 207.0e9, 40.0, 8.0e-5,
        2.75e-4, 1.0, 101325.0, Service.HYDROCARBON_GAS, "fixture", "uncorrected"));
    assertThrows(IllegalArgumentException.class,
        () -> parameters(40.0, 0.9, 359.0e6, 101325.0, Service.HYDROCARBON_GAS));
    assertThrows(IllegalArgumentException.class,
        () -> parameters(Double.NaN, 1.0, 359.0e6, 101325.0, Service.HYDROCARBON_GAS));
    assertThrows(IllegalArgumentException.class, () -> new Parameters(0.6, 0.01, 359.0e6, 420.0e6, 207.0e9, 40.0,
        8.0e-5, 2.75e-4, 1.0, 101325.0, Service.HYDROCARBON_GAS, " ", "uncorrected"));
  }

  /**
   * Verifies an explicit referral has no numerical acceptance artifact.
   *
   * @param result assessment
   * @param rule expected referral identifier
   */
  private static void assertReferral(DuctileFractureArrestScreening result, String rule) {
    assertTrue(result.isReferralRequired());
    assertNull(result.getMinimumRawCharpyJ());
    assertNull(result.getMinimumCorrectedCharpyJ());
    assertNull(result.getSuppliedMinimumVelocityMarginMPerS());
    assertTrue(result.getChecks().isEmpty());
    assertTrue(result.getReferrals().stream().anyMatch(item -> rule.equals(item.getRule())));
  }

  /**
   * Creates explicit material inputs for an ordinary low-strength natural-gas fixture.
   *
   * @param charpy supplied energy in J
   * @param factor project multiplier
   * @param yield yield strength in Pa
   * @param external external absolute pressure in Pa
   * @param service declared service
   * @return validated inputs
   */
  private static Parameters parameters(double charpy, double factor, double yield, double external, Service service) {
    return new Parameters(0.6, 0.01, yield, Math.max(420.0e6, yield + 60.0e6), 207.0e9, charpy, 8.0e-5, 2.75e-4, factor,
        external, service, "Synthetic geometry/materials; APGA soil-backfill coefficient",
        "Explicit regression factor; no extension of empirical qualification");
  }
}
