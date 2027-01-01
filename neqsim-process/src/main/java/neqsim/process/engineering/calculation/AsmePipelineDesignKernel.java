package neqsim.process.engineering.calculation;

import neqsim.process.mechanicaldesign.designstandards.StandardApplicability;
import neqsim.process.mechanicaldesign.designstandards.StandardEdition;
import neqsim.process.mechanicaldesign.designstandards.StandardSupportLevel;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineAssessment;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignCalculator;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput;

/**
 * Common readiness and provenance contract for explicit-factor onshore pipeline kernels.
 *
 * @author Even Solbraa
 * @version 1.0
 */
abstract class AsmePipelineDesignKernel
    implements EquipmentDesignKernel<AsmePipelineDesignInput, AsmePipelineAssessment> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Creates a pipeline design kernel with default configuration.
   */
  AsmePipelineDesignKernel() {
  }

  /** {@inheritDoc} */
  @Override
  public StandardSupportLevel maturity() {
    return StandardSupportLevel.SCREENING;
  }

  /**
   * Identifies editions for which this equation-level adapter is exposed. Table selection and amendments remain an
   * explicitly external review; support is not a conformity claim.
   *
   * @param edition requested explicit basis
   * @return whether the registered family and unamended edition match
   */
  @Override
  public boolean supports(StandardEdition edition) {
    return edition != null && edition.getStandardType() == standard() && edition.getAmendments().isEmpty()
        && ("2022".equals(edition.getEdition()) || "2025".equals(edition.getEdition()));
  }

  /** {@inheritDoc} */
  @Override
  public StandardApplicability applicability(AsmePipelineDesignInput input) {
    return StandardApplicability.assess(standard(), "Pipeline");
  }

  /** {@inheritDoc} */
  @Override
  public String getMethodVersion() {
    return "1.0.0";
  }

  /** {@inheritDoc} */
  @Override
  public CalculationReadiness assess(AsmePipelineDesignInput input, EngineeringCalculationContext context) {
    CalculationReadiness.Builder readiness = CalculationReadiness.builder();
    if (input == null) {
      return readiness.addBlocker("B31_INPUT_MISSING", "Pipeline input is required",
          "Supply geometry, material, loads, explicit factors and available wall sizes").build();
    }
    if (!supports(input.getEdition())) {
      readiness.addBlocker("B31_EDITION_NOT_SUPPORTED", "Requested family, edition or amendments are not supported",
          "Use an explicit unamended 2022 or 2025 basis with reviewed project factors");
    }
    int index = 0;
    for (String error : input.validationErrors()) {
      readiness.addBlocker("B31_INPUT_" + (++index), error, "Correct the named input and preserve its source");
    }
    readiness.addWarning("B31_CODE_TABLE_REVIEW_OPEN",
        "Factors are caller supplied; licensed edition-specific tables have not been independently verified",
        "Review class/division, facility, wall convention, factor provenance and all applicability requirements");
    readiness.addWarning("B31_STRAIGHT_PIPE_BOUNDARY",
        "The result screens straight elastic pipe with the supplied load case and acceptance limits",
        "Assess soil restraint, fittings, thermal cycles, fatigue, corrosion, fracture and complete route load cases");
    return readiness.build();
  }

  /** {@inheritDoc} */
  @Override
  public EngineeringCalculationResult<AsmePipelineAssessment> calculate(AsmePipelineDesignInput input,
      EngineeringCalculationContext context) {
    EngineeringCalculationContext effective = context == null ? EngineeringCalculationContext.builder().build()
        : context;
    CalculationReadiness readiness = assess(input, effective);
    EngineeringCalculationResult.Builder<AsmePipelineAssessment> result = EngineeringCalculationResult
        .<AsmePipelineAssessment>builder(getMethod(), getMethod(), getMethodVersion()).context(effective)
        .readiness(readiness);
    if (!readiness.isReady()) {
      return result.status(EngineeringCalculationResult.Status.BLOCKED)
          .message("Resolve the explicit input and edition findings before calculation").build();
    }
    try {
      AsmePipelineAssessment assessment = AsmePipelineDesignCalculator.calculate(input);
      return result.status(EngineeringCalculationResult.Status.CALCULATED_REVIEW_REQUIRED).value(assessment)
          .input("standard", input.getEdition().getDisplayName()).input("designInput", input)
          .warning("Code-table verification and accountable engineering review remain open")
          .message(assessment.areAllChecksPassing()
              ? "Implemented screening checks pass; engineering review remains required"
              : "Screening calculated; one or more implemented checks fail")
          .build();
    } catch (IllegalArgumentException exception) {
      return result.status(EngineeringCalculationResult.Status.FAILED).message(exception.getMessage()).build();
    }
  }
}
