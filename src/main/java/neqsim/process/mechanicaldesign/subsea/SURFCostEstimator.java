package neqsim.process.mechanicaldesign.subsea;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.google.gson.GsonBuilder;
import neqsim.process.costestimation.CostEstimateBasis;
import neqsim.process.costestimation.CostEstimateResult;
import neqsim.process.costestimation.EstimateClass;
import neqsim.process.costestimation.MaterialTakeOffItem;
import neqsim.process.engineering.calculation.DnvRpF109OnBottomStabilityKernel;
import neqsim.process.engineering.calculation.DnvStF101PipelineDesignKernel;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.calculation.EngineeringCalculationResult;
import neqsim.process.equipment.pipeline.MultilayerThermalCalculator;
import neqsim.process.equipment.pipeline.RadialThermalLayer;
import neqsim.process.mechanicaldesign.pipeline.DnvStF101PipelineAssessment;
import neqsim.process.mechanicaldesign.pipeline.DnvStF101PipelineDesignInput;
import neqsim.process.mechanicaldesign.pipeline.PipeMechanicalDesignCalculator;

/**
 * SURF (Subsea, Umbilicals, Risers, Flowlines) CAPEX estimator for field development.
 *
 * <p>
 * Aggregates cost estimates for all major SURF equipment categories:
 * </p>
 * <ul>
 * <li><b>S</b> — Subsea infrastructure: Christmas trees, manifolds, PLETs, PLEMs, jumpers</li>
 * <li><b>U</b> — Umbilicals: control umbilicals from host platform to subsea field</li>
 * <li><b>R</b> — Risers: dynamic or rigid risers from seabed to host platform</li>
 * <li><b>F</b> — Flowlines: infield flowlines and export pipelines</li>
 * </ul>
 *
 * <p>
 * Cost estimates are based on industry benchmarks for the Norwegian Continental Shelf (NCS) and can be adjusted for
 * other regions using the {@link SubseaCostEstimator.Region} parameter. All costs are in USD unless converted.
 * </p>
 *
 * <p>
 * <b>Defaults that change the total.</b> The aggregate (scalar) path, used when no route segment has been added, always
 * includes an infield flowline (default 10 km, 14 in) and an export pipeline (default 80 km, 24 in). A study with its
 * own routes must either add them with {@link #addLineSegment(String, LineCategory, double, double)} (the aggregate
 * lines are then ignored) or set {@link #setInfieldFlowlineLengthKm(double)} and
 * {@link #setExportPipelineLengthKm(double)} explicitly, using 0 for a line that does not exist. Library unit rates
 * (for example about 15 MUSD base equipment cost for a 10 000 psi tree) are not calibrated to project data; replace
 * them with {@link #setTreeUnitCostUSD(double)} and read {@link #getBasisWarnings()} before quoting a total.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 * @see SubseaCostEstimator
 */
public class SURFCostEstimator {

  /**
   * Immutable mechanical and installation basis for one physical line segment.
   *
   * <p>
   * The basis is deliberately independent of hydraulic-model selection. It supplements a canonical route with the outer
   * diameter, wall, material and installation inputs needed for Class 4 costing. A zero wall thickness requests the
   * existing {@link PipeMechanicalDesignCalculator} screening calculation; it does not represent a qualified
   * DNV-ST-F101 design.
   * </p>
   */
  public static final class LineDesign implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    private final double outerDiameterInches;
    private final double wallThicknessMm;
    private final String materialGrade;
    private final String installationMethod;
    private final double designPressureBar;
    private final String designCode;
    private final boolean flexible;
    private final String insulationType;
    private final double insulationThicknessMm;
    private final RadialThermalLayer.MaterialType insulationMaterial;
    private final double innerHeatTransferCoefficientWm2K;
    private final double outerHeatTransferCoefficientWm2K;
    private final double ambientTemperatureC;
    private final double overallHeatTransferCoefficientWm2K;
    private final double[] heatTransferProfileDistanceM;
    private final double[] heatTransferProfileWm2K;
    private final double[] ambientTemperatureProfileDistanceM;
    private final double[] ambientTemperatureProfileC;
    private final double minimumOutletTemperatureC;
    private final boolean thermalBoundaryConfigured;
    private final DnvStF101PipelineDesignInput dnvStF101Input;
    private final DnvRpF109OnBottomStabilityInput onBottomStabilityInput;

    /** Create an immutable line design from a validated builder. */
    private LineDesign(Builder builder) {
      outerDiameterInches = builder.outerDiameterInches;
      wallThicknessMm = builder.wallThicknessMm;
      materialGrade = builder.materialGrade;
      installationMethod = builder.installationMethod;
      designPressureBar = builder.designPressureBar;
      designCode = builder.designCode;
      flexible = builder.flexible;
      insulationType = builder.insulationType;
      insulationThicknessMm = builder.insulationThicknessMm;
      insulationMaterial = builder.insulationMaterial;
      innerHeatTransferCoefficientWm2K = builder.innerHeatTransferCoefficientWm2K;
      outerHeatTransferCoefficientWm2K = builder.outerHeatTransferCoefficientWm2K;
      ambientTemperatureC = builder.ambientTemperatureC;
      overallHeatTransferCoefficientWm2K = builder.overallHeatTransferCoefficientWm2K;
      heatTransferProfileDistanceM = cloneProfile(builder.heatTransferProfileDistanceM);
      heatTransferProfileWm2K = cloneProfile(builder.heatTransferProfileWm2K);
      ambientTemperatureProfileDistanceM = cloneProfile(builder.ambientTemperatureProfileDistanceM);
      ambientTemperatureProfileC = cloneProfile(builder.ambientTemperatureProfileC);
      minimumOutletTemperatureC = builder.minimumOutletTemperatureC;
      thermalBoundaryConfigured = builder.thermalBoundaryConfigured;
      dnvStF101Input = builder.dnvStF101Input;
      onBottomStabilityInput = builder.onBottomStabilityInput;
    }

    /**
     * Start a route-specific design basis.
     *
     * @param outerDiameterInches pipe outer diameter in inches
     * @return mutable builder with conservative screening defaults
     */
    public static Builder builder(double outerDiameterInches) {
      return new Builder(outerDiameterInches);
    }

    /** @return pipe outer diameter in inches */
    public double getOuterDiameterInches() {
      return outerDiameterInches;
    }

    /** @return explicit wall thickness in mm, or zero when screening calculation is requested */
    public double getWallThicknessMm() {
      return wallThicknessMm;
    }

    /** @return material grade used for screening */
    public String getMaterialGrade() {
      return materialGrade;
    }

    /** @return route installation method */
    public String getInstallationMethod() {
      return installationMethod;
    }

    /** @return design pressure in bar */
    public double getDesignPressureBar() {
      return designPressureBar;
    }

    /** @return legacy screening design-code identifier */
    public String getDesignCode() {
      return designCode;
    }

    /** @return true for flexible construction */
    public boolean isFlexible() {
      return flexible;
    }

    /** @return insulation material/type label */
    public String getInsulationType() {
      return insulationType;
    }

    /** @return insulation thickness in mm */
    public double getInsulationThicknessMm() {
      return insulationThicknessMm;
    }

    /** @return typed insulation material used for thermal resistance, or null for cost-only metadata */
    public RadialThermalLayer.MaterialType getInsulationMaterial() {
      return insulationMaterial;
    }

    /** @return fluid-side heat-transfer coefficient in W/(m2 K) */
    public double getInnerHeatTransferCoefficientWm2K() {
      return innerHeatTransferCoefficientWm2K;
    }

    /** @return ambient-side heat-transfer coefficient in W/(m2 K) */
    public double getOuterHeatTransferCoefficientWm2K() {
      return outerHeatTransferCoefficientWm2K;
    }

    /** @return route ambient temperature in degrees Celsius */
    public double getAmbientTemperatureC() {
      return ambientTemperatureC;
    }

    /** @return explicit U-value in W/(m2 K), or NaN when it must be derived */
    public double getOverallHeatTransferCoefficientWm2K() {
      return overallHeatTransferCoefficientWm2K;
    }

    /** @return defensive copy of heat-transfer profile distances in m, or null when unset */
    public double[] getHeatTransferProfileDistanceM() {
      return cloneProfile(heatTransferProfileDistanceM);
    }

    /** @return defensive copy of route U-values in W/(m2 K), or null when unset */
    public double[] getHeatTransferProfileWm2K() {
      return cloneProfile(heatTransferProfileWm2K);
    }

    /** @return defensive copy of ambient-temperature profile distances in m, or null when unset */
    public double[] getAmbientTemperatureProfileDistanceM() {
      return cloneProfile(ambientTemperatureProfileDistanceM);
    }

    /** @return defensive copy of route ambient temperatures in degrees Celsius, or null when unset */
    public double[] getAmbientTemperatureProfileC() {
      return cloneProfile(ambientTemperatureProfileC);
    }

    /** @return true when this design carries a route-dependent U-value profile */
    public boolean hasHeatTransferProfile() {
      return heatTransferProfileDistanceM != null;
    }

    /** @return true when this design carries a route-dependent ambient-temperature profile */
    public boolean hasAmbientTemperatureProfile() {
      return ambientTemperatureProfileDistanceM != null;
    }

    /** @return true when either route-dependent thermal profile is configured */
    public boolean hasRouteThermalProfile() {
      return hasHeatTransferProfile() || hasAmbientTemperatureProfile();
    }

    /** @return minimum solved outlet temperature in degrees Celsius, or NaN when unset */
    public double getMinimumOutletTemperatureC() {
      return minimumOutletTemperatureC;
    }

    /** @return true when this design supplies thermal properties to a hydraulic edge */
    public boolean hasThermalHydraulicConfiguration() {
      return thermalBoundaryConfigured || insulationMaterial != null
          || Double.isFinite(overallHeatTransferCoefficientWm2K) || hasRouteThermalProfile();
    }

    /** @return true when the solved edge has a minimum outlet-temperature requirement */
    public boolean hasMinimumOutletTemperature() {
      return Double.isFinite(minimumOutletTemperatureC);
    }

    /** @return explicit DNV-ST-F101 screening input, or null when unconfigured */
    public DnvStF101PipelineDesignInput getDnvStF101Input() {
      return dnvStF101Input;
    }

    /** @return explicit DNV-RP-F109 screening input, or null when unconfigured */
    public DnvRpF109OnBottomStabilityInput getOnBottomStabilityInput() {
      return onBottomStabilityInput;
    }

    /** @return true when this route has explicit DNV-ST-F101 limit-state input */
    public boolean hasDnvStF101Input() {
      return dnvStF101Input != null;
    }

    /** @return true when this route has explicit DNV-RP-F109 stability input */
    public boolean hasOnBottomStabilityInput() {
      return onBottomStabilityInput != null;
    }

    /**
     * Evaluate the existing DNV-ST-F101 screening kernel for this route.
     *
     * @param context controlled case and evidence context
     * @return fail-closed result containing readiness findings and, when calculable, the immutable assessment
     */
    public EngineeringCalculationResult<DnvStF101PipelineAssessment> screenDnvStF101(
        EngineeringCalculationContext context) {
      return new DnvStF101PipelineDesignKernel().calculate(dnvStF101Input, context);
    }

    /**
     * Evaluate the existing DNV-RP-F109 on-bottom-stability screening kernel for this route.
     *
     * @param context controlled case and evidence context
     * @return fail-closed result containing readiness findings and, when calculable, the immutable assessment
     */
    public EngineeringCalculationResult<DnvRpF109OnBottomStabilityAssessment> screenOnBottomStability(
        EngineeringCalculationContext context) {
      return new DnvRpF109OnBottomStabilityKernel().calculate(onBottomStabilityInput, context);
    }

    /**
     * Resolve the steady overall heat-transfer coefficient on the pipe-bore area basis.
     *
     * <p>
     * An explicit value is authoritative. Otherwise, rigid-pipe wall and typed insulation data are routed through the
     * existing multilayer thermal calculator. Flexible constructions require an explicit qualified U-value because a
     * steel-wall radial model does not represent their layer stack.
     * </p>
     *
     * @return overall heat-transfer coefficient in W/(m2 K)
     */
    public double resolveOverallHeatTransferCoefficientWm2K() {
      if (Double.isFinite(overallHeatTransferCoefficientWm2K)) {
        return overallHeatTransferCoefficientWm2K;
      }
      if (flexible) {
        throw new IllegalStateException("Flexible line thermal design requires an explicit U-value");
      }
      if (insulationThicknessMm > 0.0 && insulationMaterial == null) {
        throw new IllegalStateException(
            "Thermal insulation requires a typed material; string insulation labels are cost metadata only");
      }
      MultilayerThermalCalculator calculator = new MultilayerThermalCalculator();
      calculator.setInnerHTC(innerHeatTransferCoefficientWm2K);
      calculator.setOuterHTC(outerHeatTransferCoefficientWm2K);
      calculator.createSubseaPipeConfig(getResolvedInnerDiameterM(), resolveWallThicknessMm() / 1000.0,
          insulationThicknessMm / 1000.0, 0.0, insulationMaterial);
      return calculator.calculateOverallUValue();
    }

    /**
     * Resolve the cost-basis wall thickness through existing pipeline mechanical screening.
     *
     * @return explicit or calculated wall thickness in mm
     */
    public double resolveWallThicknessMm() {
      if (wallThicknessMm > 0.0) {
        return wallThicknessMm;
      }
      if (flexible) {
        return 0.0;
      }
      PipeMechanicalDesignCalculator calculator = createMechanicalCalculator();
      double calculatedMm = calculator.calculateMinimumWallThickness() * 1000.0;
      return Math.ceil(calculatedMm * 2.0) / 2.0;
    }

    /**
     * Get the inside diameter implied by OD and resolved wall thickness.
     *
     * @return inside diameter in metres
     */
    public double getResolvedInnerDiameterM() {
      if (flexible) {
        return Double.NaN;
      }
      return outerDiameterInches * 0.0254 - 2.0 * resolveWallThicknessMm() / 1000.0;
    }

    /** Create a configured existing mechanical-design calculator. */
    private PipeMechanicalDesignCalculator createMechanicalCalculator() {
      PipeMechanicalDesignCalculator calculator = new PipeMechanicalDesignCalculator();
      calculator.setOuterDiameter(outerDiameterInches, "inch");
      calculator.setDesignPressure(designPressureBar, "bar");
      calculator.setMaterialGrade(materialGrade);
      calculator.setDesignCode(designCode);
      calculator.setInstallationMethod(installationMethod);
      calculator.setInsulationType(insulationType);
      calculator.setInsulationThickness(insulationThicknessMm / 1000.0);
      if (wallThicknessMm > 0.0) {
        calculator.setNominalWallThickness(wallThicknessMm, "mm");
      }
      return calculator;
    }

    /** Return a defensive profile copy. */
    private static double[] cloneProfile(double[] values) {
      return values == null ? null : values.clone();
    }

    /** Builder for an immutable {@link LineDesign}. */
    public static final class Builder {
      private final double outerDiameterInches;
      private double wallThicknessMm;
      private String materialGrade = "X65";
      private String installationMethod = "S-lay";
      private double designPressureBar = 165.0;
      private String designCode = PipeMechanicalDesignCalculator.ASME_B31_8;
      private boolean flexible;
      private String insulationType = "none";
      private double insulationThicknessMm;
      private RadialThermalLayer.MaterialType insulationMaterial;
      private double innerHeatTransferCoefficientWm2K = 300.0;
      private double outerHeatTransferCoefficientWm2K = 100.0;
      private double ambientTemperatureC = 4.0;
      private double overallHeatTransferCoefficientWm2K = Double.NaN;
      private double[] heatTransferProfileDistanceM;
      private double[] heatTransferProfileWm2K;
      private double[] ambientTemperatureProfileDistanceM;
      private double[] ambientTemperatureProfileC;
      private double minimumOutletTemperatureC = Double.NaN;
      private boolean thermalBoundaryConfigured;
      private DnvStF101PipelineDesignInput dnvStF101Input;
      private DnvRpF109OnBottomStabilityInput onBottomStabilityInput;

      /**
       * Create a line-design builder.
       *
       * @param outerDiameterInches pipe outer diameter in inches
       */
      private Builder(double outerDiameterInches) {
        if (!(outerDiameterInches > 0.0) || !Double.isFinite(outerDiameterInches)) {
          throw new IllegalArgumentException("Line-design outer diameter must be finite and positive");
        }
        this.outerDiameterInches = outerDiameterInches;
      }

      /** @param value wall thickness in mm; zero requests screening calculation @return this builder */
      public Builder wallThicknessMm(double value) {
        if (value < 0.0 || !Double.isFinite(value)) {
          throw new IllegalArgumentException("Line-design wall thickness must be finite and non-negative");
        }
        wallThicknessMm = value;
        return this;
      }

      /** @param value API 5L material grade @return this builder */
      public Builder materialGrade(String value) {
        String checked = requireLineDesignText(value, "material grade");
        if (!PipeMechanicalDesignCalculator.isSupportedMaterialGrade(checked)) {
          throw new IllegalArgumentException("Unsupported line-design API 5L material grade '" + checked + "'");
        }
        materialGrade = checked;
        return this;
      }

      /** @param value S-lay, J-lay or Reel-lay @return this builder */
      public Builder installationMethod(String value) {
        String checked = requireLineDesignText(value, "installation method");
        if (!"S-lay".equals(checked) && !"J-lay".equals(checked) && !"Reel-lay".equals(checked)) {
          throw new IllegalArgumentException("Unsupported line-design installation method '" + checked + "'");
        }
        installationMethod = checked;
        return this;
      }

      /** @param value design pressure in bar @return this builder */
      public Builder designPressureBar(double value) {
        if (!(value > 0.0) || !Double.isFinite(value)) {
          throw new IllegalArgumentException("Line-design pressure must be finite and positive");
        }
        designPressureBar = value;
        return this;
      }

      /**
       * Select an existing legacy screening code.
       *
       * <p>
       * The constants on {@link PipeMechanicalDesignCalculator} are accepted together with their usual written forms,
       * for example {@code "DNV-OS-F101"} or {@code "ASME B31.8"}. The current DNV-ST-F101 limit states are not a
       * legacy screening code. Attach them with {@link #dnvStF101Input(DnvStF101PipelineDesignInput)}.
       * </p>
       *
       * @param value one of the constants on {@link PipeMechanicalDesignCalculator} or its written form
       * @return this builder
       * @throws IllegalArgumentException if the code is not a supported legacy screening code
       */
      public Builder designCode(String value) {
        String checked = requireLineDesignText(value, "design code");
        String normalized = checked.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s.\\-]+", "_");
        if ("DNV_ST_F101".equals(normalized)) {
          throw new IllegalArgumentException("DNV-ST-F101 limit states are assessed from dnvStF101Input(...); "
              + "designCode selects a legacy screening code: " + PipeMechanicalDesignCalculator.DNV_OS_F101 + ", "
              + PipeMechanicalDesignCalculator.ASME_B31_3 + ", " + PipeMechanicalDesignCalculator.ASME_B31_4 + " or "
              + PipeMechanicalDesignCalculator.ASME_B31_8);
        }
        if (!PipeMechanicalDesignCalculator.ASME_B31_3.equals(normalized)
            && !PipeMechanicalDesignCalculator.ASME_B31_4.equals(normalized)
            && !PipeMechanicalDesignCalculator.ASME_B31_8.equals(normalized)
            && !PipeMechanicalDesignCalculator.DNV_OS_F101.equals(normalized)) {
          throw new IllegalArgumentException("Unsupported line-design screening code '" + checked + "'");
        }
        designCode = normalized;
        return this;
      }

      /** @param value true for flexible construction @return this builder */
      public Builder flexible(boolean value) {
        flexible = value;
        return this;
      }

      /**
       * Configure an insulation layer.
       *
       * @param type insulation material/type label
       * @param thicknessMm thickness in mm
       * @return this builder
       */
      public Builder insulation(String type, double thicknessMm) {
        insulationType = requireLineDesignText(type, "insulation type");
        if (thicknessMm < 0.0 || !Double.isFinite(thicknessMm)) {
          throw new IllegalArgumentException("Line-design insulation thickness must be finite and non-negative");
        }
        insulationMaterial = null;
        insulationThicknessMm = thicknessMm;
        return this;
      }

      /**
       * Configure a typed insulation layer for both cost and steady thermal resistance.
       *
       * @param material existing radial thermal material preset
       * @param thicknessMm thickness in mm
       * @return this builder
       */
      public Builder insulation(RadialThermalLayer.MaterialType material, double thicknessMm) {
        if (!isInsulationMaterial(material)) {
          throw new IllegalArgumentException("Line-design thermal insulation requires an insulation material preset");
        }
        if (thicknessMm < 0.0 || !Double.isFinite(thicknessMm)) {
          throw new IllegalArgumentException("Line-design insulation thickness must be finite and non-negative");
        }
        insulationMaterial = material;
        insulationType = material.name();
        insulationThicknessMm = thicknessMm;
        return this;
      }

      /** Return whether a radial material preset is suitable as an insulation layer. */
      private boolean isInsulationMaterial(RadialThermalLayer.MaterialType material) {
        return material == RadialThermalLayer.MaterialType.PU_FOAM
            || material == RadialThermalLayer.MaterialType.SYNTACTIC_FOAM
            || material == RadialThermalLayer.MaterialType.AEROGEL
            || material == RadialThermalLayer.MaterialType.MICROPOROUS
            || material == RadialThermalLayer.MaterialType.AIR_GAP
            || material == RadialThermalLayer.MaterialType.VACUUM_GAP
            || material == RadialThermalLayer.MaterialType.GENERIC_INSULATION;
      }

      /**
       * Configure the uniform steady thermal boundary for this route.
       *
       * @param ambientC ambient temperature in degrees Celsius
       * @param innerHtcWm2K fluid-side heat-transfer coefficient in W/(m2 K)
       * @param outerHtcWm2K ambient-side heat-transfer coefficient in W/(m2 K)
       * @return this builder
       */
      public Builder thermalBoundary(double ambientC, double innerHtcWm2K, double outerHtcWm2K) {
        if (!Double.isFinite(ambientC) || !(innerHtcWm2K > 0.0) || !Double.isFinite(innerHtcWm2K)
            || !(outerHtcWm2K > 0.0) || !Double.isFinite(outerHtcWm2K)) {
          throw new IllegalArgumentException(
              "Thermal boundary requires finite ambient temperature and positive finite heat-transfer coefficients");
        }
        ambientTemperatureC = ambientC;
        innerHeatTransferCoefficientWm2K = innerHtcWm2K;
        outerHeatTransferCoefficientWm2K = outerHtcWm2K;
        thermalBoundaryConfigured = true;
        return this;
      }

      /**
       * Set an authoritative uniform U-value, including for qualified flexible-pipe data.
       *
       * @param value coefficient in W/(m2 K)
       * @return this builder
       */
      public Builder overallHeatTransferCoefficientWm2K(double value) {
        if (!(value >= 0.0) || !Double.isFinite(value)) {
          throw new IllegalArgumentException("Line-design U-value must be finite and non-negative");
        }
        if (heatTransferProfileDistanceM != null) {
          throw new IllegalStateException(
              "A uniform U-value cannot be combined with a route-dependent U-value profile");
        }
        overallHeatTransferCoefficientWm2K = value;
        return this;
      }

      /**
       * Configure route-dependent U-values on the existing canonical edge.
       *
       * <p>
       * Distances are measured from the edge from-node. The first station must be zero; the final station is checked
       * against the exact hydraulic edge length when the design is applied.
       * </p>
       *
       * @param distanceM route distances in m
       * @param heatTransferWm2K U-values in W/(m2 K)
       * @return this builder
       */
      public Builder heatTransferProfile(double[] distanceM, double[] heatTransferWm2K) {
        if (Double.isFinite(overallHeatTransferCoefficientWm2K)) {
          throw new IllegalStateException(
              "A route-dependent U-value profile cannot be combined with a uniform U-value");
        }
        validateRouteProfile(distanceM, heatTransferWm2K, "heat transfer");
        for (double value : heatTransferWm2K) {
          if (value < 0.0) {
            throw new IllegalArgumentException("Route heat-transfer coefficients cannot be negative");
          }
        }
        heatTransferProfileDistanceM = distanceM.clone();
        heatTransferProfileWm2K = heatTransferWm2K.clone();
        return this;
      }

      /**
       * Configure route-dependent ambient temperatures on the existing canonical edge.
       *
       * <p>
       * Distances are measured from the edge from-node. The first station must be zero; the final station is checked
       * against the exact hydraulic edge length when the design is applied.
       * </p>
       *
       * @param distanceM route distances in m
       * @param temperatureC ambient temperatures in degrees Celsius
       * @return this builder
       */
      public Builder ambientTemperatureProfile(double[] distanceM, double[] temperatureC) {
        validateRouteProfile(distanceM, temperatureC, "ambient temperature");
        for (double value : temperatureC) {
          if (value <= -273.15) {
            throw new IllegalArgumentException("Route ambient temperatures must be above absolute zero");
          }
        }
        ambientTemperatureProfileDistanceM = distanceM.clone();
        ambientTemperatureProfileC = temperatureC.clone();
        return this;
      }

      /**
       * Set a solved outlet-temperature requirement for this canonical edge.
       *
       * @param value minimum temperature in degrees Celsius
       * @return this builder
       */
      public Builder minimumOutletTemperatureC(double value) {
        if (!Double.isFinite(value) || value <= -273.15) {
          throw new IllegalArgumentException("Minimum outlet temperature must be finite and above absolute zero");
        }
        minimumOutletTemperatureC = value;
        return this;
      }

      /**
       * Attach complete project-controlled DNV-ST-F101 screening input to this rigid route.
       *
       * @param value explicit limit-state input
       * @return this builder
       */
      public Builder dnvStF101Input(DnvStF101PipelineDesignInput value) {
        if (value == null) {
          throw new IllegalArgumentException("DNV-ST-F101 line-design input cannot be null");
        }
        dnvStF101Input = value;
        return this;
      }

      /**
       * Attach complete project-controlled DNV-RP-F109 on-bottom-stability input to this route.
       *
       * @param value explicit environmental and soil input
       * @return this builder
       */
      public Builder onBottomStabilityInput(DnvRpF109OnBottomStabilityInput value) {
        if (value == null) {
          throw new IllegalArgumentException("DNV-RP-F109 line-design input cannot be null");
        }
        onBottomStabilityInput = value;
        return this;
      }

      /** Validate common route-profile structure before edge-length binding. */
      private void validateRouteProfile(double[] distanceM, double[] values, String profileName) {
        if (distanceM == null || values == null || distanceM.length != values.length || distanceM.length < 2) {
          throw new IllegalArgumentException(
              "Line-design " + profileName + " profile requires equal arrays with at least two points");
        }
        if (Math.abs(distanceM[0]) > 1.0e-12) {
          throw new IllegalArgumentException("Line-design " + profileName + " profile must start at 0 m");
        }
        for (int index = 0; index < distanceM.length; index++) {
          if (!Double.isFinite(distanceM[index]) || !Double.isFinite(values[index])) {
            throw new IllegalArgumentException("Line-design " + profileName + " profile values must be finite");
          }
          if (index > 0 && distanceM[index] <= distanceM[index - 1]) {
            throw new IllegalArgumentException(
                "Line-design " + profileName + " profile distances must be strictly increasing");
          }
        }
      }

      /** @return validated immutable design */
      public LineDesign build() {
        if (wallThicknessMm > 0.0 && 2.0 * wallThicknessMm / 1000.0 >= outerDiameterInches * 0.0254) {
          throw new IllegalArgumentException("Line-design wall thickness leaves no positive inside diameter");
        }
        LineDesign result = new LineDesign(this);
        if (!flexible && !(result.getResolvedInnerDiameterM() > 0.0)) {
          throw new IllegalArgumentException(
              "Calculated line-design wall thickness leaves no positive inside diameter");
        }
        validateMechanicalScreeningGeometry();
        return result;
      }

      /** Validate that structural inputs describe this exact route geometry. */
      private void validateMechanicalScreeningGeometry() {
        double outsideDiameterM = outerDiameterInches * 0.0254;
        if (dnvStF101Input != null) {
          if (flexible) {
            throw new IllegalArgumentException(
                "DNV-ST-F101 steel limit-state input cannot be applied to a flexible line");
          }
          if (!(wallThicknessMm > 0.0)) {
            throw new IllegalArgumentException(
                "DNV-ST-F101 line design requires an explicit wall thickness; legacy screening wall defaults are not authoritative");
          }
          requireMatchingGeometry(dnvStF101Input.getOutsideDiameterM(), outsideDiameterM,
              "DNV-ST-F101 outside diameter");
          requireMatchingGeometry(dnvStF101Input.getNominalWallThicknessM(), wallThicknessMm / 1000.0,
              "DNV-ST-F101 nominal wall thickness");
        }
        if (onBottomStabilityInput != null) {
          requireMatchingGeometry(onBottomStabilityInput.getOutsideDiameterM(), outsideDiameterM,
              "DNV-RP-F109 outside diameter");
        }
      }

      /**
       * Require an exact route-geometry match within a numerical construction tolerance.
       *
       * @param actual structural-input dimension in metres
       * @param expected line-design dimension in metres
       * @param field field label used in failure diagnostics
       */
      private void requireMatchingGeometry(double actual, double expected, String field) {
        double tolerance = Math.max(1.0e-12, 1.0e-9 * Math.abs(expected));
        if (!Double.isFinite(actual) || Math.abs(actual - expected) > tolerance) {
          throw new IllegalArgumentException(
              field + " " + actual + " m does not match line-design value " + expected + " m");
        }
      }
    }
  }

  /** Validate required line-design text. */
  private static String requireLineDesignText(String value, String field) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException("Line-design " + field + " cannot be empty");
    }
    return value.trim();
  }

  /** Physical line categories accepted by the disaggregated route-cost API. */
  public enum LineCategory {
    /** Well-to-tree or tree-to-manifold jumper. */
    JUMPER,
    /** Infield flowline or tie-in spool. */
    INFIELD_FLOWLINE,
    /** Export pipeline or trunkline. */
    EXPORT_PIPELINE,
    /** Production, injection or shared riser. */
    RISER
  }

  /** Immutable internal cost basis for one physical route segment. */
  private static final class LineSegmentBasis {
    private final String identifier;
    private final LineCategory category;
    private final double lengthM;
    private final double diameterInches;
    private final LineDesign design;

    /**
     * Create one route-segment basis.
     *
     * @param identifier stable edge identifier or equipment tag
     * @param category physical line category
     * @param lengthM route length in metres
     * @param diameterInches line diameter in inches
     */
    private LineSegmentBasis(String identifier, LineCategory category, double lengthM, double diameterInches,
        LineDesign design) {
      this.identifier = identifier;
      this.category = category;
      this.lengthM = lengthM;
      this.diameterInches = diameterInches;
      this.design = design;
    }
  }

  // ============ Field Configuration ============
  /** Number of production wells. */
  private int numberOfWells = 4;

  /** Water depth in meters. */
  private double waterDepthM = 300.0;

  /** Region for cost adjustment. */
  private SubseaCostEstimator.Region region = SubseaCostEstimator.Region.NORWAY;

  // ============ Subsea Infrastructure ============
  /** Tree pressure rating in psi. */
  private double treePressureRatingPsi = 10000.0;

  /** Tree bore size in inches. */
  private double treeBoreSizeInches = 5.0;

  /** Whether trees are horizontal. */
  private boolean horizontalTrees = true;

  /** Whether trees are dual bore. */
  private boolean dualBoreTrees = false;

  /** Project unit cost of one installed tree in USD; NaN uses the library rate. */
  private double treeUnitCostUSD = Double.NaN;

  /** Number of manifold slots. */
  private int manifoldSlots = 4;

  /** Number of subsea manifolds or templates. */
  private int numberOfManifolds = 1;

  /** Manifold dry weight in tonnes. */
  private double manifoldWeightTonnes = 120.0;

  /** Whether manifold has test header. */
  private boolean manifoldHasTestHeader = true;

  /** Number of PLETs. */
  private int numberOfPLETs = 2;

  /** PLET dry weight in tonnes. */
  private double pletWeightTonnes = 25.0;

  /** PLET hub size in inches. */
  private double pletHubSizeInches = 16.0;

  /** Number of PLEMs. */
  private int numberOfPLEMs = 0;

  /** PLEM dry weight in tonnes. */
  private double plemWeightTonnes = 45.0;

  /** PLEM header size in inches. */
  private double plemHeaderSizeInches = 16.0;

  /** Common number of slots per PLEM for the procurement cost band. */
  private int plemSlots = 4;

  /** Common PLEM branch isolation-valve size in inches. */
  private double plemBranchSizeInches = 8.0;

  /** Number of jumpers (well to manifold). */
  private int numberOfJumpers = 0;

  /** Jumper length in meters. */
  private double jumperLengthM = 30.0;

  /** Jumper diameter in inches. */
  private double jumperDiameterInches = 6.0;

  /** Whether jumpers are rigid. */
  private boolean rigidJumpers = true;

  // ============ Umbilical Configuration ============
  /** Umbilical length in km. */
  private double umbilicalLengthKm = 10.0;

  /** Number of hydraulic lines. */
  private int umbilicalHydraulicLines = 4;

  /** Number of chemical injection lines. */
  private int umbilicalChemicalLines = 2;

  /** Number of electrical cables. */
  private int umbilicalElectricalCables = 2;

  /** Whether umbilical has dynamic section. */
  private boolean umbilicalDynamic = true;

  // ============ Riser Configuration ============
  /** Whether risers are included. */
  private boolean includeRisers = true;

  /** Riser inner diameter in inches. */
  private double riserDiameterInches = 8.0;

  /** Number of production risers. */
  private int numberOfProductionRisers = 1;

  /** Riser length in meters. */
  private double riserLengthM = 0.0;

  /** Whether riser is flexible. */
  private boolean flexibleRiser = true;

  /** Whether dynamic riser has buoyancy modules. */
  private boolean riserHasBuoyancy = true;

  // ============ Flowline Configuration ============
  /** Infield flowline length in km. */
  private double infieldFlowlineLengthKm = 10.0;

  /** Infield flowline diameter in inches. */
  private double infieldFlowlineDiameterInches = 14.0;

  /** Whether infield flowline is flexible. */
  private boolean infieldFlowlineFlexible = false;

  /** Export pipeline length in km. */
  private double exportPipelineLengthKm = 80.0;

  /** Export pipeline diameter in inches. */
  private double exportPipelineDiameterInches = 24.0;

  /** Pipeline installation method. */
  private String pipelineInstallMethod = "S-lay";

  /** Pipeline steel grade. */
  private String pipelineMaterialGrade = "X65";

  /** Pipeline design pressure in bar. */
  private double pipelineDesignPressureBar = 165.0;

  /** Pipeline wall thickness in mm (0 = auto-calculate). */
  private double pipelineWallThicknessMm = 0.0;

  // ============ Cost Overrides ============
  /** Pipeline steel price per kg USD. */
  private double steelPricePerKg = 1.50;

  /** Pipeline coating price per m2 USD. */
  private double coatingPricePerM2 = 80.0;

  /** Pipeline insulation price per m3 USD. */
  private double insulationPricePerM3 = 150.0;

  /** Contingency percentage (0-1). */
  private double contingencyPct = 0.15;

  // ============ Calculated Results ============
  /** Total subsea infrastructure cost (trees + manifold + PLETs + PLEMs + jumpers) in USD. */
  private double subseaCostUSD = 0.0;

  /** Total umbilical cost in USD. */
  private double umbilicalCostUSD = 0.0;

  /** Total riser cost in USD. */
  private double riserCostUSD = 0.0;

  /** Total flowline cost in USD. */
  private double flowlineCostUSD = 0.0;

  /** Grand total SURF CAPEX in USD. */
  private double totalSURFCostUSD = 0.0;

  /** Line-item cost breakdown. */
  private List<Map<String, Object>> lineItems = new ArrayList<Map<String, Object>>();

  /** Exact physical route segments; when populated these replace scalar line-category quantities. */
  private final List<LineSegmentBasis> routeSegments = new ArrayList<LineSegmentBasis>();

  /** Estimate basis for detailed SURF cost reporting. */
  private CostEstimateBasis estimateBasis;

  /**
   * Default constructor.
   */
  public SURFCostEstimator() {
  }

  /**
   * Constructor with basic field parameters.
   *
   * @param numberOfWells number of production wells
   * @param waterDepthM water depth in meters
   * @param region cost estimation region
   */
  public SURFCostEstimator(int numberOfWells, double waterDepthM, SubseaCostEstimator.Region region) {
    this.numberOfWells = numberOfWells;
    this.waterDepthM = waterDepthM;
    this.region = region;
    this.numberOfJumpers = numberOfWells;
    this.manifoldSlots = numberOfWells;
  }

  /**
   * Gets the detailed estimate basis for this SURF estimate.
   *
   * @return estimate basis
   */
  public CostEstimateBasis getEstimateBasis() {
    if (estimateBasis == null) {
      estimateBasis = createDefaultEstimateBasis();
    }
    return estimateBasis;
  }

  /**
   * Sets the detailed estimate basis for this SURF estimate.
   *
   * @param estimateBasis estimate basis; {@code null} resets to the default SURF basis
   */
  public void setEstimateBasis(CostEstimateBasis estimateBasis) {
    this.estimateBasis = estimateBasis == null ? createDefaultEstimateBasis() : estimateBasis;
  }

  /**
   * Gets the estimate class for this SURF estimate.
   *
   * @return estimate class
   */
  public EstimateClass getEstimateClass() {
    return getEstimateBasis().getEstimateClass();
  }

  /**
   * Sets the estimate class for this SURF estimate.
   *
   * @param estimateClass estimate class; {@code null} resets to Class 4
   */
  public void setEstimateClass(EstimateClass estimateClass) {
    getEstimateBasis().setEstimateClass(estimateClass);
  }

  /**
   * Creates the default SURF estimate basis for the current region.
   *
   * @return default SURF estimate basis
   */
  private CostEstimateBasis createDefaultEstimateBasis() {
    return new CostEstimateBasis().setEstimateClass(EstimateClass.CLASS_4)
        .setEstimatingMethod("SURF benchmark line-item estimate").setDataSource("subsea benchmark correlations")
        .setLocationFactor(getRegionFactor()).setLocationBasis(region.name())
        .setNotes("SURF estimate with line-item MTO for subsea infrastructure, umbilicals, risers and flowlines.");
  }

  /**
   * Calculate complete SURF CAPEX breakdown.
   *
   * <p>
   * Estimates costs for all SURF components using industry benchmark rates and scales for water depth, number of wells,
   * and region.
   * </p>
   *
   * @return total SURF cost in USD
   */
  public double calculate() {
    lineItems.clear();
    subseaCostUSD = 0.0;
    umbilicalCostUSD = 0.0;
    riserCostUSD = 0.0;
    flowlineCostUSD = 0.0;

    calculateSubseaInfrastructure();
    calculateUmbilicals();
    calculateRisers();
    calculateFlowlines();

    totalSURFCostUSD = subseaCostUSD + umbilicalCostUSD + riserCostUSD + flowlineCostUSD;

    return totalSURFCostUSD;
  }

  /**
   * Calculate Subsea infrastructure costs (trees, manifold, PLETs, PLEMs, jumpers).
   */
  private void calculateSubseaInfrastructure() {
    SubseaCostEstimator est = new SubseaCostEstimator(region);

    // Christmas trees
    est.calculateTreeCost(treePressureRatingPsi, treeBoreSizeInches, waterDepthM, horizontalTrees, dualBoreTrees);
    double treeCost = Double.isNaN(treeUnitCostUSD) ? est.getTotalCost() : treeUnitCostUSD;
    double totalTreeCost = treeCost * numberOfWells;
    subseaCostUSD += totalTreeCost;
    addLineItem("S", "Christmas Trees", numberOfWells, "ea", treeCost, totalTreeCost,
        est.getVesselDays() * numberOfWells);

    // Manifolds and templates
    if (numberOfManifolds > 0) {
      est = new SubseaCostEstimator(region);
      est.calculateManifoldCost(manifoldSlots, manifoldWeightTonnes, waterDepthM, manifoldHasTestHeader);
      double manifoldCost = est.getTotalCost();
      double totalManifoldCost = manifoldCost * numberOfManifolds;
      subseaCostUSD += totalManifoldCost;
      addLineItem("S", "Subsea Manifold/Template (" + manifoldSlots + "-slot)", numberOfManifolds, "ea", manifoldCost,
          totalManifoldCost, est.getVesselDays() * numberOfManifolds);
    }

    // PLETs
    if (numberOfPLETs > 0) {
      est = new SubseaCostEstimator(region);
      est.calculatePLETCost(pletWeightTonnes, pletHubSizeInches, waterDepthM, true, false);
      double pletCost = est.getTotalCost();
      double totalPletCost = pletCost * numberOfPLETs;
      subseaCostUSD += totalPletCost;
      addLineItem("S", "PLETs", numberOfPLETs, "ea", pletCost, totalPletCost, est.getVesselDays() * numberOfPLETs);
    }

    // PLEMs
    if (numberOfPLEMs > 0) {
      est = new SubseaCostEstimator(region);
      est.calculatePLEMCost(plemWeightTonnes, plemSlots, plemBranchSizeInches, waterDepthM, true);
      double plemCost = est.getTotalCost();
      double totalPlemCost = plemCost * numberOfPLEMs;
      subseaCostUSD += totalPlemCost;
      addLineItem("S", "PLEMs", numberOfPLEMs, "ea", plemCost, totalPlemCost, est.getVesselDays() * numberOfPLEMs);
    }

    // Jumpers (well to manifold)
    if (!routeSegments.isEmpty()) {
      for (LineSegmentBasis segment : routeSegments) {
        if (segment.category != LineCategory.JUMPER) {
          continue;
        }
        est = new SubseaCostEstimator(region);
        double diameterInches = segment.design == null ? segment.diameterInches : segment.design.outerDiameterInches;
        boolean rigid = segment.design == null ? rigidJumpers : !segment.design.flexible;
        est.calculateJumperCost(segment.lengthM, diameterInches, rigid, waterDepthM);
        double jumperCost = est.getTotalCost();
        subseaCostUSD += jumperCost;
        Map<String, Object> item = addLineItem("S",
            (rigid ? "Rigid" : "Flexible") + " Jumper " + segment.identifier + " "
                + String.format("%.0f", diameterInches) + "\" (" + String.format("%.0f", segment.lengthM) + " m)",
            1, "ea", jumperCost, jumperCost, est.getVesselDays());
        addLineDesignMetadata(item, segment.design);
      }
    } else if (numberOfJumpers > 0) {
      est = new SubseaCostEstimator(region);
      est.calculateJumperCost(jumperLengthM, jumperDiameterInches, rigidJumpers, waterDepthM);
      double jumperCost = est.getTotalCost();
      double totalJumperCost = jumperCost * numberOfJumpers;
      subseaCostUSD += totalJumperCost;
      addLineItem("S", "Jumpers (well-manifold)", numberOfJumpers, "ea", jumperCost, totalJumperCost,
          est.getVesselDays() * numberOfJumpers);
    }
  }

  /**
   * Calculate umbilical costs.
   */
  private void calculateUmbilicals() {
    SubseaCostEstimator est = new SubseaCostEstimator(region);
    est.calculateUmbilicalCost(umbilicalLengthKm, umbilicalHydraulicLines, umbilicalChemicalLines,
        umbilicalElectricalCables, waterDepthM, umbilicalDynamic);
    umbilicalCostUSD = est.getTotalCost();
    addLineItem("U", "Control Umbilical (" + String.format("%.0f", umbilicalLengthKm) + " km)", 1, "ea",
        umbilicalCostUSD, umbilicalCostUSD, est.getVesselDays());
  }

  /**
   * Calculate riser costs.
   */
  private void calculateRisers() {
    if (!includeRisers) {
      return;
    }

    if (!routeSegments.isEmpty()) {
      for (LineSegmentBasis segment : routeSegments) {
        if (segment.category != LineCategory.RISER) {
          continue;
        }
        SubseaCostEstimator est = new SubseaCostEstimator(region);
        double diameterInches = segment.design == null ? segment.diameterInches : segment.design.outerDiameterInches;
        boolean flexible = segment.design == null ? flexibleRiser : segment.design.flexible;
        if (flexible) {
          est.calculateFlexiblePipeCost(segment.lengthM, diameterInches, waterDepthM, true, riserHasBuoyancy);
        } else {
          est.calculateJumperCost(segment.lengthM, diameterInches, true, waterDepthM);
        }
        double riserCost = est.getTotalCost();
        riserCostUSD += riserCost;
        Map<String, Object> item = addLineItem("R",
            (flexible ? "Flexible" : "Rigid") + " Riser " + segment.identifier + " "
                + String.format("%.0f", diameterInches) + "\" (" + String.format("%.0f", segment.lengthM) + " m)",
            1, "ea", riserCost, riserCost, est.getVesselDays());
        addLineDesignMetadata(item, segment.design);
      }
      return;
    }

    double effectiveRiserLength = riserLengthM > 0 ? riserLengthM : waterDepthM * 1.5;

    for (int i = 0; i < numberOfProductionRisers; i++) {
      SubseaCostEstimator est = new SubseaCostEstimator(region);
      if (flexibleRiser) {
        est.calculateFlexiblePipeCost(effectiveRiserLength, riserDiameterInches, waterDepthM, true, riserHasBuoyancy);
      } else {
        // Rigid riser treated as rigid jumper with vertical orientation
        est.calculateJumperCost(effectiveRiserLength, riserDiameterInches, true, waterDepthM);
      }
      double riserCost = est.getTotalCost();
      riserCostUSD += riserCost;
      addLineItem("R", (flexibleRiser ? "Flexible" : "Rigid") + " Production Riser "
          + String.format("%.0f", riserDiameterInches) + "\"", 1, "ea", riserCost, riserCost, est.getVesselDays());
    }
  }

  /**
   * Calculate flowline and pipeline costs.
   */
  private void calculateFlowlines() {
    if (!routeSegments.isEmpty()) {
      for (LineSegmentBasis segment : routeSegments) {
        if (segment.category == LineCategory.INFIELD_FLOWLINE) {
          boolean flexible = segment.design == null ? infieldFlowlineFlexible : segment.design.flexible;
          double diameterInches = segment.design == null ? segment.diameterInches : segment.design.outerDiameterInches;
          if (flexible) {
            SubseaCostEstimator est = new SubseaCostEstimator(region);
            est.calculateFlexiblePipeCost(segment.lengthM, diameterInches, waterDepthM, false, false);
            double cost = est.getTotalCost();
            flowlineCostUSD += cost;
            Map<String, Object> item = addLineItem("F",
                "Infield Flowline " + segment.identifier + " " + String.format("%.0f", diameterInches) + "\" ("
                    + String.format("%.2f", segment.lengthM / 1000.0) + " km, flexible)",
                1, "ea", cost, cost, est.getVesselDays());
            addLineDesignMetadata(item, segment.design);
          } else {
            calculateRigidPipelineCost(segment.lengthM / 1000.0, diameterInches,
                "Infield Flowline " + segment.identifier, segment.design);
          }
        } else if (segment.category == LineCategory.EXPORT_PIPELINE) {
          double diameterInches = segment.design == null ? segment.diameterInches : segment.design.outerDiameterInches;
          calculateRigidPipelineCost(segment.lengthM / 1000.0, diameterInches, "Export Pipeline " + segment.identifier,
              segment.design);
        }
      }
      return;
    }

    // Infield flowline
    if (infieldFlowlineLengthKm > 0) {
      double infieldCost;
      if (infieldFlowlineFlexible) {
        SubseaCostEstimator est = new SubseaCostEstimator(region);
        est.calculateFlexiblePipeCost(infieldFlowlineLengthKm * 1000, infieldFlowlineDiameterInches, waterDepthM, false,
            false);
        infieldCost = est.getTotalCost();
        flowlineCostUSD += infieldCost;
        addLineItem("F",
            "Infield Flowline " + String.format("%.0f", infieldFlowlineDiameterInches) + "\" ("
                + String.format("%.0f", infieldFlowlineLengthKm) + " km, flexible)",
            1, "ea", infieldCost, infieldCost, est.getVesselDays());
      } else {
        infieldCost = calculateRigidPipelineCost(infieldFlowlineLengthKm, infieldFlowlineDiameterInches,
            "Infield Flowline", null);
      }
    }

    // Export pipeline
    if (exportPipelineLengthKm > 0) {
      calculateRigidPipelineCost(exportPipelineLengthKm, exportPipelineDiameterInches, "Export Pipeline", null);
    }
  }

  /**
   * Calculate cost for a rigid steel pipeline.
   *
   * @param lengthKm pipeline length in km
   * @param diameterInches outer diameter in inches
   * @param label description label
   * @param design optional route-specific design basis; {@code null} uses scalar legacy settings
   * @return total cost in USD
   */
  private double calculateRigidPipelineCost(double lengthKm, double diameterInches, String label, LineDesign design) {
    double lengthM = lengthKm * 1000.0;
    double outerDiameterM = diameterInches * 0.0254;
    String materialGrade = design == null ? pipelineMaterialGrade : design.materialGrade;
    String installationMethod = design == null ? pipelineInstallMethod : design.installationMethod;
    double designPressureBar = design == null ? pipelineDesignPressureBar : design.designPressureBar;
    String designCode = design == null ? PipeMechanicalDesignCalculator.ASME_B31_8 : design.designCode;
    double insulationThicknessM = design == null ? 0.0 : design.insulationThicknessMm / 1000.0;
    String insulationType = design == null ? "none" : design.insulationType;

    // Reuse the existing pipeline mechanical-screening calculator for wall and material quantities.
    PipeMechanicalDesignCalculator mechanical = new PipeMechanicalDesignCalculator();
    mechanical.setOuterDiameter(outerDiameterM);
    mechanical.setDesignPressure(designPressureBar, "bar");
    mechanical.setMaterialGrade(materialGrade);
    mechanical.setDesignCode(designCode);
    mechanical.setPipelineLength(lengthM);
    mechanical.setInstallationMethod(installationMethod);
    mechanical.setWaterDepth(waterDepthM);
    mechanical.setInsulationType(insulationType);
    mechanical.setInsulationThickness(insulationThicknessM);
    double wallThicknessM;
    double requestedWallThicknessMm = design == null ? pipelineWallThicknessMm : design.wallThicknessMm;
    if (requestedWallThicknessMm > 0.0) {
      wallThicknessM = requestedWallThicknessMm / 1000.0;
    } else {
      wallThicknessM = Math.ceil(mechanical.calculateMinimumWallThickness() * 2000.0) / 2000.0;
    }
    mechanical.setNominalWallThickness(wallThicknessM);
    mechanical.calculateWeightsAndAreas();

    double innerDiameterM = outerDiameterM - 2.0 * wallThicknessM;
    double totalSteelWeight = mechanical.getSteelWeightPerMeter() * lengthM;

    // Material cost
    double steelCostUSD = totalSteelWeight * steelPricePerKg;

    // Coating cost (external surface)
    double externalSurfaceM2 = Math.PI * outerDiameterM * lengthM;
    double coatingCostUSD = externalSurfaceM2 * coatingPricePerM2;

    // Route-specific insulation volume and screening material cost.
    double insulationVolumeM3 = insulationThicknessM > 0.0
        ? Math.PI * (Math.pow(outerDiameterM / 2.0 + insulationThicknessM, 2) - Math.pow(outerDiameterM / 2.0, 2))
            * lengthM
        : 0.0;
    double insulationCostUSD = insulationVolumeM3 * insulationPricePerM3;

    // Installation cost per meter (varies by method and diameter)
    double installCostPerM = getInstallationCostPerMeter(installationMethod, outerDiameterM, waterDepthM);
    double installCostUSD = installCostPerM * lengthM;

    // Welding cost
    double jointLength = 12.2; // standard pipe joint length in meters
    int numberOfJoints = (int) Math.ceil(lengthM / jointLength);
    double weldCostPerJoint = 3000.0; // USD per field weld
    double weldingCostUSD = numberOfJoints * weldCostPerJoint;

    // Direct cost subtotal
    double directCost = steelCostUSD + coatingCostUSD + insulationCostUSD + installCostUSD + weldingCostUSD;

    // Indirect costs
    double engineeringUSD = directCost * 0.08;
    double testingUSD = directCost * 0.03;
    double contingencyUSD = directCost * contingencyPct;

    double totalCost = directCost + engineeringUSD + testingUSD + contingencyUSD;
    flowlineCostUSD += totalCost;

    // Estimate vessel days
    double layRateKmPerDay;
    if ("S-lay".equals(installationMethod)) {
      layRateKmPerDay = 2.0;
    } else if ("J-lay".equals(installationMethod)) {
      layRateKmPerDay = 1.5;
    } else if ("Reel-lay".equals(installationMethod)) {
      layRateKmPerDay = 3.0;
    } else {
      layRateKmPerDay = 2.0;
    }
    double vesselDays = lengthKm / layRateKmPerDay + 5; // Plus mob/demob

    Map<String, Object> lineItem = addLineItem("F",
        label + " " + String.format("%.0f", diameterInches) + "\" x " + String.format("%.1f", wallThicknessM * 1000)
            + "mm WT (" + String.format("%.0f", lengthKm) + " km, " + materialGrade + ", " + installationMethod + ")",
        1, "ea", totalCost, totalCost, vesselDays);
    lineItem.put("length_km", lengthKm);
    lineItem.put("diameter_inches", diameterInches);
    lineItem.put("wallThickness_mm", wallThicknessM * 1000.0);
    lineItem.put("outerDiameter_inches", diameterInches);
    lineItem.put("innerDiameter_m", innerDiameterM);
    lineItem.put("materialGrade", materialGrade);
    lineItem.put("installationMethod", installationMethod);
    lineItem.put("designPressure_bar", designPressureBar);
    lineItem.put("designCode", designCode);
    lineItem.put("insulationType", insulationType);
    lineItem.put("insulationThickness_mm", insulationThicknessM * 1000.0);
    lineItem.put("insulationVolume_m3", insulationVolumeM3);
    lineItem.put("insulationCostUSD", insulationCostUSD);
    lineItem.put("steelWeight_kg", totalSteelWeight);
    lineItem.put("steelCostUSD", steelCostUSD);
    lineItem.put("coatingArea_m2", externalSurfaceM2);
    lineItem.put("coatingCostUSD", coatingCostUSD);
    lineItem.put("installationCostUSD", installCostUSD);
    lineItem.put("fieldWelds", numberOfJoints);
    lineItem.put("weldingCostUSD", weldingCostUSD);
    lineItem.put("engineeringCostUSD", engineeringUSD);
    lineItem.put("testingCostUSD", testingUSD);
    lineItem.put("contingencyCostUSD", contingencyUSD);

    return totalCost;
  }

  /**
   * Get installation cost per meter for pipeline.
   *
   * @param method installation method (S-lay, J-lay, Reel-lay)
   * @param outerDiameterM outer diameter in meters
   * @param waterDepth water depth in meters
   * @return cost per meter in USD
   */
  private double getInstallationCostPerMeter(String method, double outerDiameterM, double waterDepth) {
    double baseCost;
    double depthFactor;

    if ("S-lay".equals(method)) {
      baseCost = 800.0;
      depthFactor = 2.0;
    } else if ("J-lay".equals(method)) {
      baseCost = 1200.0;
      depthFactor = 3.0;
    } else if ("Reel-lay".equals(method)) {
      baseCost = 600.0;
      depthFactor = 1.5;
    } else {
      baseCost = 300.0;
      depthFactor = 0.0;
    }

    // Scale by diameter (normalized to 20" = 0.508m)
    double diameterFactor = outerDiameterM / 0.508;

    // Region factor
    double regionFactor = getRegionFactor();

    return (baseCost + waterDepth * depthFactor) * diameterFactor * regionFactor;
  }

  /**
   * Get cost adjustment factor for region.
   *
   * @return region factor
   */
  private double getRegionFactor() {
    switch (region) {
    case NORWAY:
      return 1.35;
    case UK:
      return 1.25;
    case GOM:
      return 1.0;
    case BRAZIL:
      return 0.85;
    case WEST_AFRICA:
      return 1.1;
    default:
      return 1.0;
    }
  }

  /**
   * Replace scalar line-category aggregation with exact physical route segments.
   *
   * <p>
   * Once at least one segment is registered, scalar jumper, flowline, pipeline and riser quantities are ignored. This
   * prevents double counting while retaining the scalar API for backward compatibility.
   * </p>
   *
   * @param identifier stable edge identifier or equipment tag
   * @param category physical line category
   * @param lengthM exact route length in metres
   * @param diameterInches exact line diameter in inches
   */
  public void addLineSegment(String identifier, LineCategory category, double lengthM, double diameterInches) {
    validateLineSegment(identifier, category, lengthM);
    if (!(diameterInches > 0.0) || !Double.isFinite(diameterInches)) {
      throw new IllegalArgumentException("Line-segment diameter must be finite and positive");
    }
    routeSegments.add(new LineSegmentBasis(identifier, category, lengthM, diameterInches, null));
  }

  /**
   * Replace scalar line-category aggregation with one physical route segment and its explicit design basis.
   *
   * @param identifier stable edge identifier or equipment tag
   * @param category physical line category
   * @param lengthM exact route length in metres
   * @param design immutable mechanical and installation basis
   */
  public void addLineSegment(String identifier, LineCategory category, double lengthM, LineDesign design) {
    if (design == null) {
      throw new IllegalArgumentException("Line-segment design cannot be null");
    }
    validateLineSegment(identifier, category, lengthM);
    routeSegments.add(new LineSegmentBasis(identifier, category, lengthM, design.outerDiameterInches, design));
  }

  /** Validate identity, category and length shared by line-segment registration paths. */
  private void validateLineSegment(String identifier, LineCategory category, double lengthM) {
    if (identifier == null || identifier.trim().isEmpty()) {
      throw new IllegalArgumentException("Line-segment identifier cannot be empty");
    }
    if (category == null) {
      throw new IllegalArgumentException("Line-segment category cannot be null");
    }
    if (!(lengthM > 0.0) || !Double.isFinite(lengthM)) {
      throw new IllegalArgumentException("Line-segment length must be finite and positive");
    }
  }

  /** Clear all exact route segments and return to the legacy scalar line basis. */
  public void clearLineSegments() {
    routeSegments.clear();
  }

  /** @return number of exact route segments in the current cost basis */
  public int getLineSegmentCount() {
    return routeSegments.size();
  }

  /** Add route-design metadata to one line item when available. */
  private void addLineDesignMetadata(Map<String, Object> item, LineDesign design) {
    if (design == null) {
      return;
    }
    item.put("outerDiameter_inches", design.outerDiameterInches);
    item.put("wallThickness_mm", design.resolveWallThicknessMm());
    item.put("innerDiameter_m", design.getResolvedInnerDiameterM());
    item.put("materialGrade", design.materialGrade);
    item.put("installationMethod", design.installationMethod);
    item.put("designPressure_bar", design.designPressureBar);
    item.put("designCode", design.designCode);
    item.put("flexible", design.flexible);
    item.put("insulationType", design.insulationType);
    item.put("insulationThickness_mm", design.insulationThicknessMm);
  }

  /**
   * Add a line item to the cost breakdown.
   *
   * @param category SURF category (S, U, R, F)
   * @param description item description
   * @param quantity quantity
   * @param unit unit of measure
   * @param unitCostUSD unit cost in USD
   * @param totalCostUSD total cost in USD
   * @param vesselDays vessel days required
   * @return created mutable line-item map
   */
  private Map<String, Object> addLineItem(String category, String description, int quantity, String unit,
      double unitCostUSD, double totalCostUSD, double vesselDays) {
    Map<String, Object> item = new LinkedHashMap<String, Object>();
    item.put("category", category);
    item.put("description", description);
    item.put("quantity", quantity);
    item.put("unit", unit);
    item.put("unitCostUSD", unitCostUSD);
    item.put("totalCostUSD", totalCostUSD);
    item.put("vesselDays", vesselDays);
    lineItems.add(item);
    return item;
  }

  /**
   * Get complete cost breakdown as a map.
   *
   * @return map with SURF cost breakdown
   */
  public Map<String, Object> getCostBreakdown() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();

    // Summary by SURF category
    Map<String, Object> summary = new LinkedHashMap<String, Object>();
    summary.put("subsea_S_USD", subseaCostUSD);
    summary.put("umbilical_U_USD", umbilicalCostUSD);
    summary.put("riser_R_USD", riserCostUSD);
    summary.put("flowline_F_USD", flowlineCostUSD);
    summary.put("totalSURF_USD", totalSURFCostUSD);
    result.put("categorySummary", summary);

    // Percentage breakdown
    if (totalSURFCostUSD > 0) {
      Map<String, Object> pct = new LinkedHashMap<String, Object>();
      pct.put("subsea_S_pct", subseaCostUSD / totalSURFCostUSD * 100);
      pct.put("umbilical_U_pct", umbilicalCostUSD / totalSURFCostUSD * 100);
      pct.put("riser_R_pct", riserCostUSD / totalSURFCostUSD * 100);
      pct.put("flowline_F_pct", flowlineCostUSD / totalSURFCostUSD * 100);
      result.put("categoryPercentages", pct);
    }

    // Line items
    result.put("lineItems", lineItems);

    // Field configuration
    Map<String, Object> config = new LinkedHashMap<String, Object>();
    config.put("numberOfWells", numberOfWells);
    config.put("numberOfManifolds", numberOfManifolds);
    config.put("routeSegmentCount", routeSegments.size());
    config.put("waterDepthM", waterDepthM);
    config.put("region", region.name());
    config.put("contingencyPct", contingencyPct * 100);
    result.put("fieldConfiguration", config);

    // Total vessel days
    result.put("totalVesselDays", getTotalVesselDays());
    result.put("basisWarnings", getBasisWarnings());

    return result;
  }

  /**
   * Lists the basis limitations that a reader must know before quoting the total.
   *
   * <p>
   * The list always states that library unit rates are not calibrated to project data (so the result is a Class 5
   * screening value whatever the estimate class label says), reports a default export pipeline or infield flowline that
   * is included by the aggregate path, and states whether the tree cost is a library rate or a project value.
   * </p>
   *
   * @return list of warning texts, never empty
   */
  public List<String> getBasisWarnings() {
    List<String> warnings = new ArrayList<String>();
    warnings.add("Library unit rates are not calibrated to project data: treat the total as a Class 5 screening value "
        + "whatever the estimate class label says");
    if (routeSegments.isEmpty()) {
      if (exportPipelineLengthKm > 0.0) {
        warnings
            .add("The aggregate path includes an export pipeline of " + String.format("%.1f", exportPipelineLengthKm)
                + " km, " + String.format("%.0f", exportPipelineDiameterInches)
                + " in; set the export pipeline length to 0 or add route segments if there is none");
      }
      if (infieldFlowlineLengthKm > 0.0) {
        warnings
            .add("The aggregate path includes an infield flowline of " + String.format("%.1f", infieldFlowlineLengthKm)
                + " km, " + String.format("%.0f", infieldFlowlineDiameterInches)
                + " in; replace it with route segments when the routes are known");
      }
    }
    if (Double.isNaN(treeUnitCostUSD)) {
      warnings.add("Christmas tree cost is the library rate (" + String.format("%.0f", treePressureRatingPsi) + " psi, "
          + String.format("%.1f", treeBoreSizeInches) + " in bore); set a project unit cost with setTreeUnitCostUSD");
    }
    return warnings;
  }

  /**
   * Sets a project unit cost for one installed Christmas tree, replacing the library rate.
   *
   * @param unitCostUSD installed cost of one tree in USD (positive), or NaN to use the library rate
   */
  public void setTreeUnitCostUSD(double unitCostUSD) {
    this.treeUnitCostUSD = unitCostUSD;
  }

  /**
   * Builds a detailed, report-ready SURF cost estimate result.
   *
   * <p>
   * The method maps the existing SURF benchmark line items into the common NeqSim cost-estimate contract. Rigid
   * pipeline entries are decomposed into steel, coating, field weld, and installation material take-off lines when the
   * quantities are available.
   * </p>
   *
   * @return detailed SURF estimate result
   */
  public CostEstimateResult getDetailedEstimateResult() {
    if (lineItems.isEmpty() && totalSURFCostUSD <= 0.0) {
      calculate();
    }

    CostEstimateResult result = new CostEstimateResult().setIdentification("SURF", "SURF", "subsea-surf")
        .setBasis(getEstimateBasis()).addCapitalCost("subseaInfrastructure", subseaCostUSD)
        .addCapitalCost("umbilicals", umbilicalCostUSD).addCapitalCost("risers", riserCostUSD)
        .addCapitalCost("flowlinesAndPipelines", flowlineCostUSD).addCapitalCostSummary("totalSURF", totalSURFCostUSD)
        .addQuantityBasis("totalVesselDays", getTotalVesselDays(), "vessel-day");

    for (Map<String, Object> item : lineItems) {
      addLineItemToDetailedResult(result, item);
    }
    if (result.getMaterialTakeOff().isEmpty()) {
      result.addQualityFlag("No SURF line items were available; run calculate() before reporting the estimate.");
    }
    return result;
  }

  /**
   * Adds one SURF line item to a detailed estimate result.
   *
   * @param result target detailed estimate result
   * @param item source SURF line-item map
   */
  private void addLineItemToDetailedResult(CostEstimateResult result, Map<String, Object> item) {
    String description = getText(item.get("description"));
    String category = getText(item.get("category"));
    double totalCost = getNumber(item.get("totalCostUSD"));
    double steelWeight = getNumber(item.get("steelWeight_kg"));

    if (steelWeight > 0.0) {
      String materialGrade = getText(item.get("materialGrade"));
      result.addMaterialTakeOff(new MaterialTakeOffItem(description + " steel pipe", category, materialGrade,
          steelWeight, "kg", steelWeight, getNumber(item.get("steelCostUSD")), "surf-pipeline-sizing"));
      result.addMaterialTakeOff(new MaterialTakeOffItem(description + " external coating", category, "pipeline coating",
          getNumber(item.get("coatingArea_m2")), "m2", Double.NaN, getNumber(item.get("coatingCostUSD")),
          "surf-pipeline-sizing"));
      if (getNumber(item.get("insulationVolume_m3")) > 0.0) {
        result.addMaterialTakeOff(new MaterialTakeOffItem(description + " insulation", category,
            getText(item.get("insulationType")), getNumber(item.get("insulationVolume_m3")), "m3", Double.NaN,
            getNumber(item.get("insulationCostUSD")), "surf-pipeline-sizing"));
      }
      result.addMaterialTakeOff(
          new MaterialTakeOffItem(description + " field welds", category, "welding", getNumber(item.get("fieldWelds")),
              "ea", Double.NaN, getNumber(item.get("weldingCostUSD")), "surf-pipeline-sizing"));
      result.addMaterialTakeOff(new MaterialTakeOffItem(description + " installation", category, "lay vessel",
          getNumber(item.get("length_km")), "km", Double.NaN, getNumber(item.get("installationCostUSD")),
          "surf-pipeline-sizing"));
      result.addProjectCost(description + " engineering", getNumber(item.get("engineeringCostUSD")));
      result.addProjectCost(description + " testing", getNumber(item.get("testingCostUSD")));
      result.addProjectCost(description + " contingency", getNumber(item.get("contingencyCostUSD")));
    } else {
      result.addMaterialTakeOff(new MaterialTakeOffItem(description, category, getCategoryMaterial(category),
          getNumber(item.get("quantity")), getText(item.get("unit")), Double.NaN, totalCost, "surf-benchmark"));
    }
  }

  /**
   * Gets the total installation vessel days in the current SURF line items.
   *
   * @return total vessel days
   */
  private double getTotalVesselDays() {
    double totalVesselDays = 0.0;
    for (Map<String, Object> item : lineItems) {
      totalVesselDays += getNumber(item.get("vesselDays"));
    }
    return totalVesselDays;
  }

  /**
   * Converts a value to text for report fields.
   *
   * @param value source value
   * @return value text, or an empty string for {@code null}
   */
  private String getText(Object value) {
    return value == null ? "" : String.valueOf(value);
  }

  /**
   * Converts a value to a double when it is numeric.
   *
   * @param value source value
   * @return numeric value, or zero when unavailable
   */
  private double getNumber(Object value) {
    if (value instanceof Number) {
      return ((Number) value).doubleValue();
    }
    return 0.0;
  }

  /**
   * Maps a SURF category code to a material or package basis label.
   *
   * @param category SURF category code
   * @return material or package basis label
   */
  private String getCategoryMaterial(String category) {
    if ("S".equals(category)) {
      return "subsea package";
    } else if ("U".equals(category)) {
      return "umbilical package";
    } else if ("R".equals(category)) {
      return "riser package";
    } else if ("F".equals(category)) {
      return "flowline package";
    }
    return "package";
  }

  /**
   * Get cost breakdown for a specific SURF category.
   *
   * @param category category code: "S", "U", "R", or "F"
   * @return list of line items for that category
   */
  public List<Map<String, Object>> getCategoryLineItems(String category) {
    List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
    for (Map<String, Object> item : lineItems) {
      if (category.equals(item.get("category"))) {
        items.add(item);
      }
    }
    return items;
  }

  /**
   * Convert total SURF cost from USD to another currency.
   *
   * @param exchangeRate exchange rate (units of target currency per 1 USD)
   * @return total cost in target currency
   */
  public double getTotalCostInCurrency(double exchangeRate) {
    return totalSURFCostUSD * exchangeRate;
  }

  /**
   * Get cost as JSON string.
   *
   * @return JSON string with complete SURF cost breakdown
   */
  public String toJson() {
    if (lineItems.isEmpty() && totalSURFCostUSD <= 0.0) {
      calculate();
    }
    Map<String, Object> result = new LinkedHashMap<String, Object>(getCostBreakdown());
    result.put("detailedEstimateResult", getDetailedEstimateResult().toMap());
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(result);
  }

  // ============ Getters for cost results ============

  /**
   * Get total SURF cost in USD.
   *
   * @return total SURF CAPEX in USD
   */
  public double getTotalSURFCostUSD() {
    return totalSURFCostUSD;
  }

  /**
   * Get subsea infrastructure cost in USD.
   *
   * @return subsea cost (trees + manifold + PLETs + PLEMs + jumpers) in USD
   */
  public double getSubseaCostUSD() {
    return subseaCostUSD;
  }

  /**
   * Get umbilical cost in USD.
   *
   * @return umbilical cost in USD
   */
  public double getUmbilicalCostUSD() {
    return umbilicalCostUSD;
  }

  /**
   * Get riser cost in USD.
   *
   * @return riser cost in USD
   */
  public double getRiserCostUSD() {
    return riserCostUSD;
  }

  /**
   * Get flowline cost in USD.
   *
   * @return flowline + pipeline cost in USD
   */
  public double getFlowlineCostUSD() {
    return flowlineCostUSD;
  }

  /**
   * Get all line items.
   *
   * @return list of cost line items
   */
  public List<Map<String, Object>> getLineItems() {
    return new ArrayList<Map<String, Object>>(lineItems);
  }

  // ============ Setters for configuration ============

  /**
   * Set number of production wells.
   *
   * @param numberOfWells number of wells
   */
  public void setNumberOfWells(int numberOfWells) {
    this.numberOfWells = numberOfWells;
  }

  /**
   * Set water depth.
   *
   * @param waterDepthM water depth in meters
   */
  public void setWaterDepthM(double waterDepthM) {
    this.waterDepthM = waterDepthM;
  }

  /**
   * Set region for cost estimation.
   *
   * @param region cost region
   */
  public void setRegion(SubseaCostEstimator.Region region) {
    this.region = region;
  }

  /**
   * Set Christmas tree pressure rating.
   *
   * @param treePressureRatingPsi pressure rating in psi
   */
  public void setTreePressureRatingPsi(double treePressureRatingPsi) {
    this.treePressureRatingPsi = treePressureRatingPsi;
  }

  /**
   * Set tree bore size.
   *
   * @param treeBoreSizeInches bore size in inches
   */
  public void setTreeBoreSizeInches(double treeBoreSizeInches) {
    this.treeBoreSizeInches = treeBoreSizeInches;
  }

  /**
   * Set whether trees are horizontal.
   *
   * @param horizontalTrees true for horizontal trees
   */
  public void setHorizontalTrees(boolean horizontalTrees) {
    this.horizontalTrees = horizontalTrees;
  }

  /**
   * Set whether trees are dual bore.
   *
   * @param dualBoreTrees true for dual bore trees
   */
  public void setDualBoreTrees(boolean dualBoreTrees) {
    this.dualBoreTrees = dualBoreTrees;
  }

  /**
   * Set number of manifold slots.
   *
   * @param manifoldSlots number of slots
   */
  public void setManifoldSlots(int manifoldSlots) {
    this.manifoldSlots = manifoldSlots;
  }

  /**
   * Set the number of subsea manifolds or templates.
   *
   * @param numberOfManifolds number of units; zero represents a direct tieback without a manifold
   */
  public void setNumberOfManifolds(int numberOfManifolds) {
    if (numberOfManifolds < 0) {
      throw new IllegalArgumentException("Number of manifolds cannot be negative");
    }
    this.numberOfManifolds = numberOfManifolds;
  }

  /**
   * Get the number of subsea manifolds or templates.
   *
   * @return configured unit count
   */
  public int getNumberOfManifolds() {
    return numberOfManifolds;
  }

  /**
   * Set manifold weight.
   *
   * @param manifoldWeightTonnes dry weight in tonnes
   */
  public void setManifoldWeightTonnes(double manifoldWeightTonnes) {
    this.manifoldWeightTonnes = manifoldWeightTonnes;
  }

  /**
   * Set whether manifold has test header.
   *
   * @param manifoldHasTestHeader true if has test header
   */
  public void setManifoldHasTestHeader(boolean manifoldHasTestHeader) {
    this.manifoldHasTestHeader = manifoldHasTestHeader;
  }

  /**
   * Set number of PLETs.
   *
   * @param numberOfPLETs number of PLETs
   */
  public void setNumberOfPLETs(int numberOfPLETs) {
    this.numberOfPLETs = numberOfPLETs;
  }

  /**
   * Set PLET weight.
   *
   * @param pletWeightTonnes dry weight in tonnes
   */
  public void setPletWeightTonnes(double pletWeightTonnes) {
    this.pletWeightTonnes = pletWeightTonnes;
  }

  /**
   * Set PLET hub size.
   *
   * @param pletHubSizeInches hub size in inches
   */
  public void setPletHubSizeInches(double pletHubSizeInches) {
    this.pletHubSizeInches = pletHubSizeInches;
  }

  /**
   * Set number of PLEMs.
   *
   * @param numberOfPLEMs number of PLEMs
   */
  public void setNumberOfPLEMs(int numberOfPLEMs) {
    this.numberOfPLEMs = numberOfPLEMs;
  }

  /**
   * Set PLEM weight.
   *
   * @param plemWeightTonnes dry weight in tonnes
   */
  public void setPlemWeightTonnes(double plemWeightTonnes) {
    this.plemWeightTonnes = plemWeightTonnes;
  }

  /**
   * Sets the PLEM header dimensional assumption. Procurement cost bands are selected by PLEM slot count; branch valve
   * costs use the separate branch-size assumption.
   *
   * @param plemHeaderSizeInches header size in inches
   */
  public void setPlemHeaderSizeInches(double plemHeaderSizeInches) {
    this.plemHeaderSizeInches = plemHeaderSizeInches;
  }

  /**
   * Sets the common number of branch slots per PLEM used for procurement costing.
   *
   * @param plemSlots number of slots, at least one; default four
   * @throws IllegalArgumentException if fewer than one slot is specified
   */
  public void setPlemSlots(int plemSlots) {
    if (plemSlots < 1) {
      throw new IllegalArgumentException("A PLEM requires at least one branch slot");
    }
    this.plemSlots = plemSlots;
  }

  /**
   * Sets the common PLEM branch isolation-valve size used for procurement costing.
   *
   * @param plemBranchSizeInches positive branch size in inches; default eight
   * @throws IllegalArgumentException if the size is nonpositive or nonfinite
   */
  public void setPlemBranchSizeInches(double plemBranchSizeInches) {
    if (!Double.isFinite(plemBranchSizeInches) || plemBranchSizeInches <= 0) {
      throw new IllegalArgumentException("PLEM branch size must be finite and positive");
    }
    this.plemBranchSizeInches = plemBranchSizeInches;
  }

  /**
   * Set number of jumpers.
   *
   * @param numberOfJumpers number of jumpers
   */
  public void setNumberOfJumpers(int numberOfJumpers) {
    this.numberOfJumpers = numberOfJumpers;
  }

  /**
   * Set jumper length.
   *
   * @param jumperLengthM jumper length in meters
   */
  public void setJumperLengthM(double jumperLengthM) {
    this.jumperLengthM = jumperLengthM;
  }

  /**
   * Set jumper diameter.
   *
   * @param jumperDiameterInches jumper diameter in inches
   */
  public void setJumperDiameterInches(double jumperDiameterInches) {
    this.jumperDiameterInches = jumperDiameterInches;
  }

  /**
   * Set whether jumpers are rigid.
   *
   * @param rigidJumpers true for rigid jumpers
   */
  public void setRigidJumpers(boolean rigidJumpers) {
    this.rigidJumpers = rigidJumpers;
  }

  /**
   * Set umbilical length.
   *
   * @param umbilicalLengthKm length in km
   */
  public void setUmbilicalLengthKm(double umbilicalLengthKm) {
    this.umbilicalLengthKm = umbilicalLengthKm;
  }

  /**
   * Set umbilical hydraulic lines.
   *
   * @param umbilicalHydraulicLines number of hydraulic lines
   */
  public void setUmbilicalHydraulicLines(int umbilicalHydraulicLines) {
    this.umbilicalHydraulicLines = umbilicalHydraulicLines;
  }

  /**
   * Set umbilical chemical lines.
   *
   * @param umbilicalChemicalLines number of chemical injection lines
   */
  public void setUmbilicalChemicalLines(int umbilicalChemicalLines) {
    this.umbilicalChemicalLines = umbilicalChemicalLines;
  }

  /**
   * Set umbilical electrical cables.
   *
   * @param umbilicalElectricalCables number of electrical cables
   */
  public void setUmbilicalElectricalCables(int umbilicalElectricalCables) {
    this.umbilicalElectricalCables = umbilicalElectricalCables;
  }

  /**
   * Set whether umbilical has dynamic section.
   *
   * @param umbilicalDynamic true for dynamic umbilical
   */
  public void setUmbilicalDynamic(boolean umbilicalDynamic) {
    this.umbilicalDynamic = umbilicalDynamic;
  }

  /**
   * Set whether risers are included in the estimate.
   *
   * @param includeRisers true to include risers
   */
  public void setIncludeRisers(boolean includeRisers) {
    this.includeRisers = includeRisers;
  }

  /**
   * Set riser inner diameter.
   *
   * @param riserDiameterInches riser inner diameter in inches
   */
  public void setRiserDiameterInches(double riserDiameterInches) {
    this.riserDiameterInches = riserDiameterInches;
  }

  /**
   * Set number of production risers.
   *
   * @param numberOfProductionRisers number of production risers
   */
  public void setNumberOfProductionRisers(int numberOfProductionRisers) {
    this.numberOfProductionRisers = numberOfProductionRisers;
  }

  /**
   * Set riser length.
   *
   * @param riserLengthM riser length in meters (0 = auto from water depth)
   */
  public void setRiserLengthM(double riserLengthM) {
    this.riserLengthM = riserLengthM;
  }

  /**
   * Set whether riser is flexible.
   *
   * @param flexibleRiser true for flexible riser
   */
  public void setFlexibleRiser(boolean flexibleRiser) {
    this.flexibleRiser = flexibleRiser;
  }

  /**
   * Set whether riser has buoyancy modules.
   *
   * @param riserHasBuoyancy true for buoyancy modules
   */
  public void setRiserHasBuoyancy(boolean riserHasBuoyancy) {
    this.riserHasBuoyancy = riserHasBuoyancy;
  }

  /**
   * Set infield flowline length for the aggregate path (ignored when route segments have been added).
   *
   * <p>
   * The aggregate path also includes an export pipeline (default 80 km, 24 in); set
   * {@link #setExportPipelineLengthKm(double)} to 0 when there is none.
   * </p>
   *
   * @param infieldFlowlineLengthKm length in km (0 removes the infield flowline)
   */
  public void setInfieldFlowlineLengthKm(double infieldFlowlineLengthKm) {
    this.infieldFlowlineLengthKm = infieldFlowlineLengthKm;
  }

  /**
   * Set infield flowline diameter.
   *
   * @param infieldFlowlineDiameterInches OD in inches
   */
  public void setInfieldFlowlineDiameterInches(double infieldFlowlineDiameterInches) {
    this.infieldFlowlineDiameterInches = infieldFlowlineDiameterInches;
  }

  /**
   * Set whether infield flowline is flexible.
   *
   * @param infieldFlowlineFlexible true for flexible flowline
   */
  public void setInfieldFlowlineFlexible(boolean infieldFlowlineFlexible) {
    this.infieldFlowlineFlexible = infieldFlowlineFlexible;
  }

  /**
   * Set export pipeline length for the aggregate path (ignored when route segments have been added).
   *
   * @param exportPipelineLengthKm length in km; the default is 80 km, and 0 removes the export pipeline
   */
  public void setExportPipelineLengthKm(double exportPipelineLengthKm) {
    this.exportPipelineLengthKm = exportPipelineLengthKm;
  }

  /**
   * Set export pipeline diameter.
   *
   * @param exportPipelineDiameterInches OD in inches
   */
  public void setExportPipelineDiameterInches(double exportPipelineDiameterInches) {
    this.exportPipelineDiameterInches = exportPipelineDiameterInches;
  }

  /**
   * Set pipeline installation method.
   *
   * @param pipelineInstallMethod installation method: "S-lay", "J-lay", "Reel-lay"
   */
  public void setPipelineInstallMethod(String pipelineInstallMethod) {
    this.pipelineInstallMethod = pipelineInstallMethod;
  }

  /**
   * Set pipeline material grade.
   *
   * @param pipelineMaterialGrade grade (e.g. "X65")
   */
  public void setPipelineMaterialGrade(String pipelineMaterialGrade) {
    this.pipelineMaterialGrade = pipelineMaterialGrade;
  }

  /**
   * Set pipeline design pressure.
   *
   * @param pipelineDesignPressureBar design pressure in bar
   */
  public void setPipelineDesignPressureBar(double pipelineDesignPressureBar) {
    this.pipelineDesignPressureBar = pipelineDesignPressureBar;
  }

  /**
   * Set pipeline wall thickness.
   *
   * @param pipelineWallThicknessMm wall thickness in mm (0 = auto-calculate)
   */
  public void setPipelineWallThicknessMm(double pipelineWallThicknessMm) {
    this.pipelineWallThicknessMm = pipelineWallThicknessMm;
  }

  /**
   * Set pipeline steel price.
   *
   * @param steelPricePerKg price per kg in USD
   */
  public void setSteelPricePerKg(double steelPricePerKg) {
    this.steelPricePerKg = steelPricePerKg;
  }

  /**
   * Set pipeline coating price.
   *
   * @param coatingPricePerM2 price per m2 in USD
   */
  public void setCoatingPricePerM2(double coatingPricePerM2) {
    this.coatingPricePerM2 = coatingPricePerM2;
  }

  /**
   * Set pipeline insulation price.
   *
   * @param insulationPricePerM3 price per cubic metre in USD
   */
  public void setInsulationPricePerM3(double insulationPricePerM3) {
    if (insulationPricePerM3 < 0.0 || !Double.isFinite(insulationPricePerM3)) {
      throw new IllegalArgumentException("Insulation price must be finite and non-negative");
    }
    this.insulationPricePerM3 = insulationPricePerM3;
  }

  /**
   * Set contingency percentage.
   *
   * @param contingencyPct contingency percentage (0.0 to 1.0)
   */
  public void setContingencyPct(double contingencyPct) {
    this.contingencyPct = contingencyPct;
  }

  /**
   * Set whether to exclude the export pipeline from the estimate.
   *
   * @param lengthKm set to 0.0 to exclude export pipeline
   */
  public void excludeExportPipeline(double lengthKm) {
    this.exportPipelineLengthKm = lengthKm;
  }
}
