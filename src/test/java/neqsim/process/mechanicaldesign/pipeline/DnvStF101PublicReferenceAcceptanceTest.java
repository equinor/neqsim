package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import neqsim.process.mechanicaldesign.designstandards.StandardEdition;
import neqsim.process.mechanicaldesign.designstandards.StandardType;
import neqsim.process.mechanicaldesign.pipeline.DnvStF101LimitStateCheck.LimitState;
import neqsim.process.mechanicaldesign.pipeline.DnvStF101PipelineDesignInput.FabricationRoute;
import neqsim.process.mechanicaldesign.pipeline.DnvStF101PipelineDesignInput.SafetyClass;

/**
 * Equation-level acceptance against the public DNV 2017 spreadsheet worked example.
 *
 * <p>
 * DNV's published user manual reports a 600 mm OD, 30 mm nominal-wall example with 27 mm used for collapse and 30 mm
 * for propagation buckling. It reports characteristic collapse pressure 257.7 barg and collapse/propagation
 * utilizations 0.51 and 1.76. This fixture checks only those two formula routes and the explicit thickness selection.
 * It does not qualify the 2021 edition, the other implemented limit states, or conformity with DNV-ST-F101.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class DnvStF101PublicReferenceAcceptanceTest {
  /** Material and safety resistance product used by the published medium-class example. */
  private static final double RESISTANCE_FACTOR = 1.15 * SafetyClass.MEDIUM.getResistanceFactor();

  /**
   * Reproduce the published collapse and propagation-buckling results within report precision.
   */
  @Test
  void matchesPublishedDnvCollapseAndPropagationExample() {
    DnvStF101PipelineDesignInput input = DnvStF101PipelineDesignInput.builder()
        .edition(StandardEdition.of(StandardType.DNV_ST_F101, "2017")).safetyClass(SafetyClass.MEDIUM)
        .fabricationRoute(FabricationRoute.UOE).geometry(0.600, 0.030, 0.002).limitStateWallThicknesses(0.027, 0.030)
        .fabrication(0.10, 0.01, 0.03, 0.85).material(450.0, 535.0, 207000.0, 0.30)
        .resistanceFactors(1.0, 1.0, 1.0, 1.15).pressures(20.0, 22.0, 10.055, 0.0, 23.1, 10.055)
        .designLoads(0.0, 0.0, 0.0).installationStrains(0.0, 0.0, 0.0, 0.02).fatigueCurve(12.0, 3.0, 1.0, 1.0)
        .addFatigueBin(20.0, 0.0).build();

    DnvStF101PipelineAssessment assessment = DnvStF101PipelineDesignCalculator.calculate(input);
    Map<LimitState, Double> utilization = utilizations(assessment);

    assertEquals(0.025, assessment.getCharacteristicWallThicknessM(), 1.0e-12);
    assertEquals(0.027, assessment.getCollapseWallThicknessM(), 1.0e-12);
    assertEquals(0.030, assessment.getPropagationWallThicknessM(), 1.0e-12);
    assertEquals(25.77, assessment.getCollapseResistanceMPa() * RESISTANCE_FACTOR, 0.01);
    assertEquals(0.51, utilization.get(LimitState.EXTERNAL_PRESSURE_COLLAPSE).doubleValue(), 0.01);
    assertEquals(1.76, utilization.get(LimitState.PROPAGATION_BUCKLING).doubleValue(), 0.01);
  }

  /**
   * Index the immutable check list by limit state.
   *
   * @param assessment calculated assessment
   * @return utilization by limit state
   */
  private Map<LimitState, Double> utilizations(DnvStF101PipelineAssessment assessment) {
    Map<LimitState, Double> values = new EnumMap<LimitState, Double>(LimitState.class);
    for (DnvStF101LimitStateCheck check : assessment.getChecks()) {
      values.put(check.getLimitState(), Double.valueOf(check.getUtilization()));
    }
    return values;
  }
}
