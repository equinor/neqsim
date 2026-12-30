package neqsim.process.mechanicaldesign.pipeline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.FactorType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.ProjectFact;

/**
 * Straight-pipe membrane screening on explicitly supplied B31.4/B31.8 design factors.
 *
 * <p>
 * The pressure equation is {@code P = 2 S t F E T / D}. Axial restraint follows plane-stress elasticity:
 * {@code epsilonL = (sigmaL - nu sigmaH)/Young + alpha deltaT = 0}. Thus a fully restrained pipe has
 * {@code sigmaL = nu sigmaH - Young alpha deltaT}; an additional closed-end pressure term must not be added. Free
 * closed-end pipe has {@code sigmaL = sigmaH/2}. B31.8 sections 841.1.1 and 833 and B31.4 sections 403/402 identify the
 * intended design checks; their edition-specific limits and applicability remain supplied, reviewable project inputs.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class AsmePipelineDesignCalculator {
  /** Utility class. */
  private AsmePipelineDesignCalculator() {
  }

  /**
   * Calculates a previously readiness-checked input.
   *
   * @param input complete explicit input
   * @return immutable assessment
   */
  public static AsmePipelineAssessment calculate(AsmePipelineDesignInput input) {
    if (input == null) {
      throw new IllegalArgumentException("Explicit pipeline input is required");
    }
    List<String> invalid = input.validationErrors();
    if (!invalid.isEmpty()) {
      throw new IllegalArgumentException(String.join("; ", invalid));
    }
    double diameter = input.getOutsideDiameterM();
    double pressureWall = nominalWall(input,
        input.getDesignPressureMPa() * diameter / (2.0 * input.getSmysMPa() * input.factor(FactorType.DESIGN_FACTOR)
            * input.factor(FactorType.JOINT_FACTOR) * input.factor(FactorType.TEMPERATURE_FACTOR)));
    double testWall = nominalWall(input, input.getTestPressureMPa() * diameter / (2.0 * input.getSmysMPa()
        * input.factor(FactorType.MAXIMUM_TEST_STRESS_FACTOR) * input.factor(FactorType.TEST_TEMPERATURE_FACTOR)));
    List<PipelineScreeningCheck> checks = wallChecks(input, input.getNominalWallM());
    double basisPressure = input.getTestPressureBasis() == AsmePipelineDesignInput.TestPressureBasis.DESIGN_PRESSURE
        ? input.getDesignPressureMPa()
        : input.getOperatingPressureMPa();
    checks.add(check(input, "MINIMUM_TEST_PRESSURE", basisPressure * input.factor(FactorType.MINIMUM_TEST_RATIO),
        input.getTestPressureMPa(), "MPa", FactorType.MINIMUM_TEST_RATIO));
    if (input.getBendRadiusM() > 0.0) {
      checks.add(check(input, "MINIMUM_BEND_RADIUS", diameter * input.factor(FactorType.MINIMUM_BEND_RADIUS_RATIO),
          input.getBendRadiusM(), "m", FactorType.MINIMUM_BEND_RADIUS_RATIO));
    }

    double[] stresses = stresses(input, input.getAssessmentWallM());
    double wall = input.getNominalWallM();
    double weight = Math.PI * wall * (diameter - wall) * input.getSteelDensityKgM3();
    if (!Double.isFinite(pressureWall) || !Double.isFinite(testWall) || !Double.isFinite(weight)) {
      throw new IllegalArgumentException("Pipe geometry, factors or density produce an unrepresentable result");
    }
    Double selected = selectWall(input);
    List<PipelineSpecialistReferral> referrals = new ArrayList<PipelineSpecialistReferral>();
    double combinedUtilization = stresses[2]
        / (input.getSmysMPa() * input.factor(FactorType.TEMPERATURE_FACTOR) * input.factor(FactorType.COMBINED_LIMIT));
    if (combinedUtilization > 0.9) {
      referrals.add(new PipelineSpecialistReferral("COMBINED_STRESS_NEAR_LIMIT", combinedUtilization, 0.9,
          "pipeline stress", "Review complete loads, soil restraint, fittings and stress concentrations"));
    }
    double diameterWallRatio = diameter / input.getAssessmentWallM();
    if (diameterWallRatio > input.factor(FactorType.MAXIMUM_DIAMETER_WALL_RATIO)) {
      referrals.add(new PipelineSpecialistReferral("DIAMETER_WALL_HANDLING", diameterWallRatio,
          input.factor(FactorType.MAXIMUM_DIAMETER_WALL_RATIO), "pipeline installation",
          "Review ovalization, handling, local buckling and installation loads"));
    }
    if (diameterWallRatio < 20.0) {
      referrals.add(new PipelineSpecialistReferral("THICK_WALL_STRESS_MODEL", diameterWallRatio, 20.0,
          "pipeline stress", "Use a reviewed thick-cylinder stress analysis beyond this membrane screen"));
    }
    if (selected == null) {
      referrals.add(new PipelineSpecialistReferral("NO_SUITABLE_STANDARD_WALL", 1.0, 0.0, "pipeline design",
          "No supplied catalogue wall passes pressure, test-stress, longitudinal, combined and handling checks"));
    }
    for (Map.Entry<ProjectFact, Boolean> fact : input.getProjectFacts().entrySet()) {
      if (Boolean.TRUE.equals(fact.getValue())) {
        referrals.add(new PipelineSpecialistReferral(fact.getKey().name(), 1.0, 0.0, discipline(fact.getKey()),
            "Recorded project fact requires a specific assessment outside straight-pipe screening"));
      }
    }
    if (input.getProjectFacts().size() < ProjectFact.values().length) {
      referrals.add(new PipelineSpecialistReferral("PROJECT_FACTS_INCOMPLETE",
          ProjectFact.values().length - input.getProjectFacts().size(), 0.0, "pipeline design",
          "Resolve unanswered sour-service, fluid, geohazard, crossing and interference questions"));
    }
    return new AsmePipelineAssessment(pressureWall, testWall, selected, stresses[0], stresses[1], stresses[2], weight,
        checks, referrals);
  }

  /**
   * Evaluates checks affected by a candidate nominal wall.
   *
   * @param input project inputs
   * @param nominal candidate nominal wall in metres
   * @return independent check rows
   */
  private static List<PipelineScreeningCheck> wallChecks(AsmePipelineDesignInput input, double nominal) {
    double retained = input.getWallBasis() == AsmePipelineDesignInput.WallBasis.MINIMUM_LESS_ALLOWANCE
        ? 1.0 - input.getFabricationToleranceFraction()
        : 1.0;
    double wall = nominal * retained - input.getCorrosionAllowanceM();
    double strength = input.getSmysMPa() * input.factor(FactorType.TEMPERATURE_FACTOR);
    double[] stress = stresses(input, wall);
    List<PipelineScreeningCheck> rows = new ArrayList<PipelineScreeningCheck>();
    rows.add(check(input, "PRESSURE_DESIGN", input.getDesignPressureMPa(), 2.0 * strength * wall
        * input.factor(FactorType.DESIGN_FACTOR) * input.factor(FactorType.JOINT_FACTOR) / input.getOutsideDiameterM(),
        "MPa", FactorType.DESIGN_FACTOR));
    rows.add(check(input, "LONGITUDINAL_STRESS", Math.abs(stress[1]),
        strength * input.factor(FactorType.LONGITUDINAL_LIMIT), "MPa", FactorType.LONGITUDINAL_LIMIT));
    rows.add(check(input, "COMBINED_STRESS", stress[2], strength * input.factor(FactorType.COMBINED_LIMIT), "MPa",
        FactorType.COMBINED_LIMIT));
    rows.add(check(input, "TEST_HOOP_STRESS", input.getTestPressureMPa() * input.getOutsideDiameterM() / (2.0 * wall),
        input.getSmysMPa() * input.factor(FactorType.TEST_TEMPERATURE_FACTOR)
            * input.factor(FactorType.MAXIMUM_TEST_STRESS_FACTOR),
        "MPa", FactorType.MAXIMUM_TEST_STRESS_FACTOR));
    rows.add(check(input, "DIAMETER_WALL_RATIO", input.getOutsideDiameterM() / wall,
        input.factor(FactorType.MAXIMUM_DIAMETER_WALL_RATIO), "1", FactorType.MAXIMUM_DIAMETER_WALL_RATIO));
    return rows;
  }

  /**
   * Calculates hoop, signed longitudinal and equivalent membrane stresses.
   *
   * @param input complete load/material input
   * @param wall assessment wall in metres
   * @return three stresses in MPa
   */
  private static double[] stresses(AsmePipelineDesignInput input, double wall) {
    double hoop = input.getOperatingPressureMPa() * input.getOutsideDiameterM() / (2.0 * wall);
    double longitudinal = input.getRestraint() == AsmePipelineDesignInput.Restraint.RESTRAINED
        ? input.getPoissonRatio() * hoop - input.getYoungsModulusMPa() * input.getThermalExpansionPerK()
            * (input.getOperatingTemperatureC() - input.getInstallationTemperatureC())
        : 0.5 * hoop;
    double combined = input.getStressCriterion() == AsmePipelineDesignInput.StressCriterion.TRESCA
        ? Math.max(hoop, Math.max(longitudinal, 0.0)) - Math.min(0.0, longitudinal)
        : Math.hypot(hoop - 0.5 * longitudinal, Math.sqrt(0.75) * longitudinal);
    return new double[] {hoop, longitudinal, combined};
  }

  /**
   * Selects a reviewed available wall without rounding the outside diameter.
   *
   * @param input explicit catalogue and design basis
   * @return smallest passing candidate or null
   */
  private static Double selectWall(AsmePipelineDesignInput input) {
    double[] candidates = input.getStandardWallsM();
    Arrays.sort(candidates);
    for (double wall : candidates) {
      double retained = input.getWallBasis() == AsmePipelineDesignInput.WallBasis.MINIMUM_LESS_ALLOWANCE
          ? 1.0 - input.getFabricationToleranceFraction()
          : 1.0;
      if (wall * retained <= input.getCorrosionAllowanceM()) {
        continue;
      }
      boolean passing = true;
      for (PipelineScreeningCheck check : wallChecks(input, wall)) {
        if (!check.isPassing()) {
          passing = false;
          break;
        }
      }
      if (passing) {
        return Double.valueOf(wall);
      }
    }
    return null;
  }

  /**
   * Converts an assessment wall into its nominal procurement thickness.
   *
   * @param input wall convention
   * @param effective effective required wall in metres
   * @return nominal required wall in metres
   */
  private static double nominalWall(AsmePipelineDesignInput input, double effective) {
    double retained = input.getWallBasis() == AsmePipelineDesignInput.WallBasis.MINIMUM_LESS_ALLOWANCE
        ? 1.0 - input.getFabricationToleranceFraction()
        : 1.0;
    return (effective + input.getCorrosionAllowanceM()) / retained;
  }

  /**
   * Creates a check preserving the supplied acceptance-factor reference.
   *
   * @param input source input
   * @param name stable check name
   * @param demand computed demand
   * @param resistance computed limit
   * @param unit common unit
   * @param factor governing acceptance factor
   * @return traceable check
   */
  private static PipelineScreeningCheck check(AsmePipelineDesignInput input, String name, double demand,
      double resistance, String unit, FactorType factor) {
    return new PipelineScreeningCheck(name, demand, resistance, unit,
        input.getEdition().getDisplayName() + "; " + input.getFactors().get(factor).getReference());
  }

  /**
   * Selects a first responsible discipline for a project fact.
   *
   * @param fact active fact
   * @return responsible engineering discipline
   */
  private static String discipline(ProjectFact fact) {
    switch (fact) {
    case SOUR_SERVICE:
    case HYDROGEN_SERVICE:
    case CO2_SERVICE:
    case DECOMPRESSION_LIQUID:
      return "materials and fracture control";
    case FAULT_CROSSING:
    case LANDSLIDE_CROSSING:
    case HDD_CROSSING:
    case RIVER_CROSSING:
      return "geotechnical and crossing design";
    case AC_INTERFERENCE:
      return "corrosion and electrical protection";
    default:
      return "pipeline integrity and route planning";
    }
  }
}
