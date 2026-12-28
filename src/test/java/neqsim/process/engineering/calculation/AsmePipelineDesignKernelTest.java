package neqsim.process.engineering.calculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import neqsim.process.mechanicaldesign.designstandards.StandardEdition;
import neqsim.process.mechanicaldesign.designstandards.StandardType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineAssessment;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignCalculator;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Factor;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.FactorOrigin;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.FactorType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.ProjectFact;
import neqsim.process.mechanicaldesign.pipeline.PipelineScreeningCheck;

/**
 * Independent decimal references, failure boundaries and immutable API contract for B31 screens.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AsmePipelineDesignKernelTest {
  /** Checks matches independent membrane and restraint references. */
  @Test
  void matchesIndependentMembraneAndRestraintReferences() {
    EngineeringCalculationResult<AsmePipelineAssessment> result = new AsmeB318PipelineDesignKernel()
        .calculate(project().build(), EngineeringCalculationContext.builder().designCaseId("synthetic-X65").build());
    assertEquals(EngineeringCalculationResult.Status.CALCULATED_REVIEW_REQUIRED, result.getStatus());
    AsmePipelineAssessment value = result.getValue();
    // Independent 40-digit decimal arithmetic of equilibrium and linear elasticity, not a fitted regression.
    assertEquals(295.635305528612997, value.getHoopStressMPa(), 1.0e-11);
    assertEquals(-20.294908341416101, value.getLongitudinalStressMPa(), 1.0e-11);
    assertEquals(306.287460741984311, value.getCombinedStressMPa(), 1.0e-11);
    assertEquals(0.009449404761904762, value.getPressureRequiredNominalWallM(), 1.0e-15);
    assertEquals(0.008952067669172932, value.getHydrotestRequiredNominalWallM(), 1.0e-15);
    assertEquals(0.00953, value.getSelectedStandardWallM().doubleValue(), 1.0e-15);
    assertTrue(value.areAllChecksPassing());
    assertTrue(value.getReferrals().isEmpty());
    assertEquals("EXTERNAL_REVIEW_REQUIRED", value.toMap().get("codeTableVerification"));
    assertEquals("synthetic-X65", result.getContext().getDesignCaseId());
    assertTrue(result.toMap().toString().contains("Code-table verification"));
  }

  /** Checks handles free closed ends and signed cold restraint. */
  @Test
  void handlesFreeClosedEndsAndSignedColdRestraint() {
    AsmePipelineAssessment free = value(project().stress(AsmePipelineDesignInput.Restraint.UNRESTRAINED,
        AsmePipelineDesignInput.StressCriterion.VON_MISES));
    assertEquals(147.8176527643065, free.getLongitudinalStressMPa(), 1.0e-11);
    AsmePipelineAssessment cold = value(project().temperatures(50.0, 5.0));
    assertEquals(197.6760916585839, cold.getLongitudinalStressMPa(), 1.0e-11);
    AsmePipelineAssessment tresca = value(
        project().stress(AsmePipelineDesignInput.Restraint.RESTRAINED, AsmePipelineDesignInput.StressCriterion.TRESCA));
    assertEquals(315.9302138700291, tresca.getCombinedStressMPa(), 1.0e-11);
  }

  /** Checks applies manufacturing tolerance only on the explicit minimum wall basis. */
  @Test
  void appliesManufacturingToleranceOnlyOnTheExplicitMinimumWallBasis() {
    AsmePipelineAssessment nominal = value(
        project().geometry(0.6096, 0.01031, 0.0, 0.125, AsmePipelineDesignInput.WallBasis.NOMINAL_LESS_ALLOWANCE));
    AsmePipelineAssessment minimum = value(
        project().geometry(0.6096, 0.01031, 0.0, 0.125, AsmePipelineDesignInput.WallBasis.MINIMUM_LESS_ALLOWANCE));
    assertEquals(0.009449404761904762, nominal.getPressureRequiredNominalWallM(), 1.0e-15);
    assertEquals(0.010799319727891156, minimum.getPressureRequiredNominalWallM(), 1.0e-15);
    assertEquals(0.01113, minimum.getSelectedStandardWallM().doubleValue(), 1.0e-15);
    assertEquals(nominal.getHoopStressMPa() / 0.875, minimum.getHoopStressMPa(), 1.0e-11);
  }

  /** Checks keeps minimum test pressure independent of installed wall capacity. */
  @Test
  void keepsMinimumTestPressureIndependentOfInstalledWallCapacity() {
    AsmePipelineAssessment operating = value(
        project().pressures(10.0, 8.0, 10.0, AsmePipelineDesignInput.TestPressureBasis.MAXIMUM_OPERATING_PRESSURE));
    AsmePipelineAssessment design = value(
        project().pressures(10.0, 8.0, 10.0, AsmePipelineDesignInput.TestPressureBasis.DESIGN_PRESSURE));
    assertEquals(1.0, check(operating, "MINIMUM_TEST_PRESSURE").getUtilization(), 0.0);
    assertEquals(1.25, check(design, "MINIMUM_TEST_PRESSURE").getUtilization(), 0.0);
    AsmePipelineAssessment heavier = value(
        project().geometry(0.6096, 0.0254, 0.0, 0.0, AsmePipelineDesignInput.WallBasis.NOMINAL_LESS_ALLOWANCE)
            .pressures(10.0, 8.0, 10.0, AsmePipelineDesignInput.TestPressureBasis.DESIGN_PRESSURE));
    assertEquals(check(design, "MINIMUM_TEST_PRESSURE").getDemand(),
        check(heavier, "MINIMUM_TEST_PRESSURE").getDemand(), 0.0);
  }

  /** Checks retains failure and referral when no available wall works. */
  @Test
  void retainsFailureAndReferralWhenNoAvailableWallWorks() {
    AsmePipelineAssessment value = value(project().standardWalls(new double[] {0.00792, 0.00874}, "Synthetic catalogue")
        .projectFact(ProjectFact.HYDROGEN_SERVICE, true));
    assertEquals(null, value.getSelectedStandardWallM());
    assertTrue(value.getReferrals().stream().anyMatch(r -> "NO_SUITABLE_STANDARD_WALL".equals(r.getRule())));
    assertTrue(value.getReferrals().stream().anyMatch(r -> "HYDROGEN_SERVICE".equals(r.getRule())));
    assertTrue(value.areAllChecksPassing(), "Installed wall can pass even when the supplied procurement list cannot");
  }

  /** Checks blocks missing inputs invalid divisions and unsupported editions. */
  @Test
  void blocksMissingInputsInvalidDivisionsAndUnsupportedEditions() {
    AsmeB318PipelineDesignKernel kernel = new AsmeB318PipelineDesignKernel();
    assertEquals(EngineeringCalculationResult.Status.BLOCKED, kernel.calculate(null, null).getStatus());
    assertEquals(EngineeringCalculationResult.Status.BLOCKED,
        kernel.calculate(AsmePipelineDesignInput.builder().build(), null).getStatus());
    assertEquals(EngineeringCalculationResult.Status.BLOCKED,
        kernel.calculate(project().site(7, 0, AsmePipelineDesignInput.Facility.LINE_PIPE).build(), null).getStatus());
    assertEquals(EngineeringCalculationResult.Status.BLOCKED,
        kernel.calculate(project().site(1, 0, AsmePipelineDesignInput.Facility.LINE_PIPE).build(), null).getStatus());
    assertEquals(EngineeringCalculationResult.Status.BLOCKED,
        kernel.calculate(project()
            .edition(
                StandardEdition.of(StandardType.ASME_B31_8, "2025", Collections.singletonList("unreviewed amendment")))
            .build(), null).getStatus());
    assertEquals(EngineeringCalculationResult.Status.BLOCKED,
        kernel.calculate(project()
            .geometry(0.6096, 0.01031, 0.02, 0.0, AsmePipelineDesignInput.WallBasis.NOMINAL_LESS_ALLOWANCE).build(),
            null).getStatus());
    assertThrows(IllegalArgumentException.class, () -> AsmePipelineDesignCalculator.calculate(
        project().pressures(-1.0, 0.0, 12.5, AsmePipelineDesignInput.TestPressureBasis.DESIGN_PRESSURE).build()));
  }

  /** Checks keeps each code temperature factor independent and records the edition. */
  @Test
  void keepsEachCodeTemperatureFactorIndependentAndRecordsTheEdition() {
    AsmePipelineDesignInput liquid = project().edition(StandardEdition.of(StandardType.ASME_B31_4, "2025"))
        .factor(FactorType.TEMPERATURE_FACTOR, factor(0.8)).build();
    EngineeringCalculationResult<AsmePipelineAssessment> result = new AsmeB314PipelineDesignKernel().calculate(liquid,
        null);
    assertEquals(EngineeringCalculationResult.Status.CALCULATED_REVIEW_REQUIRED, result.getStatus());
    assertEquals(0.011811755952380953, result.getValue().getPressureRequiredNominalWallM(), 1.0e-15);
    assertEquals(EngineeringCalculationResult.Status.BLOCKED,
        new AsmeB318PipelineDesignKernel().calculate(liquid, null).getStatus());
    assertNotNull(EquipmentDesignKernelRegistry.lookup(StandardType.ASME_B31_4).requireKernel());
    assertNotNull(EquipmentDesignKernelRegistry.lookup(StandardType.ASME_B31_8).requireKernel());
  }

  /** Checks snapshots arrays factors and serializable results. */
  @Test
  void snapshotsArraysFactorsAndSerializableResults() throws Exception {
    double[] walls = {0.01113, 0.00953, 0.01031};
    AsmePipelineDesignInput.Builder builder = project().standardWalls(walls, "Synthetic catalogue");
    AsmePipelineDesignInput input = builder.build();
    walls[1] = 0.1;
    input.getStandardWallsM()[1] = 0.2;
    builder.factor(FactorType.DESIGN_FACTOR, factor(0.4));
    assertEquals(0.72, input.factor(FactorType.DESIGN_FACTOR), 0.0);
    assertEquals(0.00953, input.getStandardWallsM()[1], 0.0);
    assertThrows(UnsupportedOperationException.class, () -> input.getFactors().clear());
    AsmePipelineAssessment result = new AsmeB318PipelineDesignKernel().calculate(input, null).getValue();
    assertThrows(UnsupportedOperationException.class, () -> result.getChecks().clear());
    assertEquals(result.getCombinedStressMPa(), roundTrip(result).getCombinedStressMPa(), 0.0);
    assertEquals(input.factor(FactorType.DESIGN_FACTOR), roundTrip(input).factor(FactorType.DESIGN_FACTOR), 0.0);
  }

  /** @return public synthetic project basis used by the documented example */
  static AsmePipelineDesignInput.Builder project() {
    AsmePipelineDesignInput.Builder b = AsmePipelineDesignInput.builder()
        .edition(StandardEdition.of(StandardType.ASME_B31_8, "2025"))
        .geometry(0.6096, 0.01031, 0.0, 0.0, AsmePipelineDesignInput.WallBasis.NOMINAL_LESS_ALLOWANCE)
        .material("X65; illustrative 448 MPa basis", 448.0, 207000.0, 0.30, 11.7e-6, 7850.0)
        .pressures(10.0, 10.0, 12.5, AsmePipelineDesignInput.TestPressureBasis.DESIGN_PRESSURE).temperatures(5.0, 50.0)
        .site(1, 2, AsmePipelineDesignInput.Facility.LINE_PIPE)
        .stress(AsmePipelineDesignInput.Restraint.RESTRAINED, AsmePipelineDesignInput.StressCriterion.VON_MISES)
        .bendRadiusM(0.0)
        .standardWalls(new double[] {0.01191, 0.00953, 0.01031, 0.01113}, "Illustrative NPS24 availability")
        .factor(FactorType.DESIGN_FACTOR, factor(0.72)).factor(FactorType.JOINT_FACTOR, factor(1.0))
        .factor(FactorType.TEMPERATURE_FACTOR, factor(1.0)).factor(FactorType.LONGITUDINAL_LIMIT, factor(0.9))
        .factor(FactorType.COMBINED_LIMIT, factor(0.9)).factor(FactorType.MINIMUM_TEST_RATIO, factor(1.25))
        .factor(FactorType.MAXIMUM_TEST_STRESS_FACTOR, factor(0.95))
        .factor(FactorType.TEST_TEMPERATURE_FACTOR, factor(1.0))
        .factor(FactorType.MINIMUM_BEND_RADIUS_RATIO, factor(40.0))
        .factor(FactorType.MAXIMUM_DIAMETER_WALL_RATIO, factor(100.0));
    for (ProjectFact fact : ProjectFact.values()) {
      b.projectFact(fact, false);
    }
    return b;
  }

  /**
   * @param number explicit project value
   * @return source-labelled factor
   */
  private static Factor factor(double number) {
    return new Factor(number, FactorOrigin.PROJECT, "Synthetic project example; table review open");
  }

  /**
   * @param b complete input builder
   * @return calculated review-required assessment
   */
  private static AsmePipelineAssessment value(AsmePipelineDesignInput.Builder b) {
    EngineeringCalculationResult<AsmePipelineAssessment> result = new AsmeB318PipelineDesignKernel()
        .calculate(b.build(), null);
    assertEquals(EngineeringCalculationResult.Status.CALCULATED_REVIEW_REQUIRED, result.getStatus(),
        result.toMap().toString());
    return result.getValue();
  }

  /**
   * @param value assessment
   * @param id check identifier
   * @return unique implemented check
   */
  private static PipelineScreeningCheck check(AsmePipelineAssessment value, String id) {
    return value.getChecks().stream().filter(c -> id.equals(c.getId())).findFirst().get();
  }

  /**
   * @param value serializable object
   * @param <T> object type
   * @return independent round-trip snapshot
   * @throws Exception if serialization fails
   */
  @SuppressWarnings("unchecked")
  private static <T> T roundTrip(T value) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(value);
    }
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      return (T) input.readObject();
    }
  }
}
