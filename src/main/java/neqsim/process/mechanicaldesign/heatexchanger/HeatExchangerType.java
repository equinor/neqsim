package neqsim.process.mechanicaldesign.heatexchanger;

import java.util.Objects;
import neqsim.process.equipment.heatexchanger.HeatExchanger;

/**
 * Catalogue of supported heat-exchanger configurations and their typical design data.
 */
public enum HeatExchangerType {
  /** Shell-and-tube exchanger with carbon steel tubes. */
  SHELL_AND_TUBE("Shell and tube", 580.0, 5.0, new ShellAndTubeGeometry()),

  /** Plate-and-frame exchanger for clean liquid service. */
  PLATE_AND_FRAME("Plate and frame", 1150.0, 2.0, new PlateAndFrameGeometry()),

  /** Air-cooled fin-fan exchanger. */
  AIR_COOLER("Air cooled", 90.0, 12.0, new AirCoolerGeometry()),

  /** Double-pipe exchanger suitable for smaller duties. */
  DOUBLE_PIPE("Double pipe", 350.0, 8.0, new DoublePipeGeometry()),

  /** Plate-fin / brazed aluminium heat exchanger (BAHX) for cryogenic service. */
  PLATE_FIN("Plate-fin (BAHX)", 600.0, 1.5, new PlateFinGeometry());

  private final String displayName;
  private final double typicalOverallHeatTransferCoefficient;
  private final double allowableApproachTemperature;
  private final GeometryModel geometryModel;

  HeatExchangerType(String displayName, double typicalOverallHeatTransferCoefficient,
      double allowableApproachTemperature, GeometryModel geometryModel) {
    this.displayName = Objects.requireNonNull(displayName, "displayName");
    this.typicalOverallHeatTransferCoefficient = typicalOverallHeatTransferCoefficient;
    this.allowableApproachTemperature = allowableApproachTemperature;
    this.geometryModel = Objects.requireNonNull(geometryModel, "geometryModel");
  }

  public String getDisplayName() {
    return displayName;
  }

  public double getTypicalOverallHeatTransferCoefficient() {
    return typicalOverallHeatTransferCoefficient;
  }

  public double getAllowableApproachTemperature() {
    return allowableApproachTemperature;
  }

  public HeatExchangerSizingResult createSizingResult(HeatExchanger exchanger, double requiredArea, double requiredUA,
      double approachTemperature) {
    return geometryModel.size(this, exchanger, requiredArea, requiredUA, approachTemperature);
  }

  /**
   * Returns the coefficient that the area was sized with, so that the reported U, area and UA agree.
   *
   * @param type exchanger type
   * @param requiredArea required area in m2
   * @param requiredUA required UA in W/K
   * @return overall coefficient in W/(m2 K)
   */
  private static double sizedCoefficient(HeatExchangerType type, double requiredArea, double requiredUA) {
    return requiredArea > 0.0 && requiredUA > 0.0 ? requiredUA / requiredArea
        : type.getTypicalOverallHeatTransferCoefficient();
  }

  interface GeometryModel {
    HeatExchangerSizingResult size(HeatExchangerType type, HeatExchanger exchanger, double requiredArea,
        double requiredUA, double approachTemperature);
  }

  private static final class ShellAndTubeGeometry implements GeometryModel {
    private static final double TUBE_OUTER_DIAMETER = 0.019; // m
    private static final double DEFAULT_TUBE_LENGTH = 6.0; // m
    private static final double SHELL_WALL_THICKNESS = 0.012; // m
    private static final double STEEL_DENSITY = 7850.0; // kg/m^3
    private static final double WATER_DENSITY = 1000.0; // kg/m^3
    /** Tube wall thickness, 14 BWG for 19.05 mm tubes (TEMA). */
    private static final double TUBE_WALL_THICKNESS = 0.00211; // m
    /** Diametral clearance between bundle and shell (split-ring floating head, Sinnott Fig. 12.10). */
    private static final double BUNDLE_SHELL_CLEARANCE = 0.06; // m

    @Override
    public HeatExchangerSizingResult size(HeatExchangerType type, HeatExchanger exchanger, double requiredArea,
        double requiredUA, double approachTemperature) {
      double tubeLength = Math.max(DEFAULT_TUBE_LENGTH,
          Math.min(requiredArea / (Math.PI * TUBE_OUTER_DIAMETER * 40.0), 12.0));
      int tubeCount = (int) Math.ceil(requiredArea / (Math.PI * TUBE_OUTER_DIAMETER * tubeLength));
      tubeCount = Math.max(tubeCount, 2);
      int tubePasses = tubeCount > 100 ? 4 : 2;
      // Bundle diameter, triangular pitch 1.25 do (Sinnott, C&R Vol 6, Eq. 12.3b / Table 12.4)
      double k1 = tubePasses == 4 ? 0.175 : 0.249;
      double n1 = tubePasses == 4 ? 2.285 : 2.207;
      double bundleDiameter = TUBE_OUTER_DIAMETER * Math.pow(tubeCount / k1, 1.0 / n1);
      double shellInnerDiameter = Math.max(bundleDiameter + BUNDLE_SHELL_CLEARANCE, 0.3);
      double shellOuterDiameter = shellInnerDiameter + 2.0 * SHELL_WALL_THICKNESS;

      // Dry weight: shell + tubes + tubesheets + channels/heads + baffles
      double shellSteelVolume = Math.PI * shellInnerDiameter * tubeLength * SHELL_WALL_THICKNESS;
      double tubeSteelVolume = tubeCount * Math.PI * (TUBE_OUTER_DIAMETER - TUBE_WALL_THICKNESS) * TUBE_WALL_THICKNESS
          * tubeLength;
      double discArea = Math.PI / 4.0 * shellInnerDiameter * shellInnerDiameter;
      double tubesheetThickness = Math.max(0.025, 0.05 * shellInnerDiameter);
      double tubesheetVolume = 2.0 * discArea * tubesheetThickness * 0.75; // 25 % drilled out
      double channelVolume = 2.0 * (Math.PI * shellInnerDiameter * 0.5 * shellInnerDiameter + discArea)
          * SHELL_WALL_THICKNESS;
      double baffleCount = Math.max(2.0, Math.floor(tubeLength / Math.max(0.4 * shellInnerDiameter, 0.2)));
      double baffleVolume = baffleCount * 0.75 * discArea * 0.006;
      double estimatedWeight = (shellSteelVolume + tubeSteelVolume + tubesheetVolume + channelVolume + baffleVolume)
          * STEEL_DENSITY;
      // Both sides full of water: everything inside the shell except the tube metal, plus the two channels.
      double channelContents = 2.0 * discArea * 0.5 * shellInnerDiameter;
      double waterVolume = discArea * tubeLength - tubeSteelVolume + channelContents;
      double waterFilledWeight = estimatedWeight + waterVolume * WATER_DENSITY;
      double estimatedPressureDrop = 0.05 * tubePasses * tubeLength; // qualitative proxy

      double moduleLength = tubeLength + 1.5;
      double moduleWidth = shellOuterDiameter + 0.8;
      double moduleHeight = shellOuterDiameter + 0.8;

      return HeatExchangerSizingResult.builder().type(type).requiredArea(requiredArea).requiredUA(requiredUA)
          .overallHeatTransferCoefficient(sizedCoefficient(type, requiredArea, requiredUA))
          .approachTemperature(approachTemperature).tubeCount(tubeCount).tubePasses(tubePasses)
          .innerDiameter(shellInnerDiameter).outerDiameter(shellOuterDiameter).wallThickness(SHELL_WALL_THICKNESS)
          .estimatedLength(tubeLength).estimatedPressureDrop(estimatedPressureDrop).estimatedWeight(estimatedWeight)
          .waterFilledWeight(waterFilledWeight).moduleLength(moduleLength).moduleWidth(moduleWidth)
          .moduleHeight(moduleHeight).build();
    }
  }

  private static final class PlateAndFrameGeometry implements GeometryModel {
    private static final double AREA_PER_PLATE_PAIR = 2.2; // m^2
    private static final double CHANNEL_SPACING = 0.003; // m
    private static final double BASE_WEIGHT_PER_PLATE = 12.0; // kg

    @Override
    public HeatExchangerSizingResult size(HeatExchangerType type, HeatExchanger exchanger, double requiredArea,
        double requiredUA, double approachTemperature) {
      int platePairs = (int) Math.ceil(requiredArea / AREA_PER_PLATE_PAIR);
      platePairs = Math.max(platePairs, 5);
      int plateCount = platePairs * 2 + 1;
      double stackLength = 0.6 + plateCount * CHANNEL_SPACING;
      double moduleHeight = 1.8;
      double moduleWidth = 1.0;
      double estimatedWeight = plateCount * BASE_WEIGHT_PER_PLATE;
      double estimatedPressureDrop = 0.02 * platePairs;
      double equivalentDiameter = Math.sqrt(requiredArea / Math.PI);
      double wallThickness = 0.008;
      double outerDiameter = equivalentDiameter + 2.0 * wallThickness;

      return HeatExchangerSizingResult.builder().type(type).requiredArea(requiredArea).requiredUA(requiredUA)
          .overallHeatTransferCoefficient(sizedCoefficient(type, requiredArea, requiredUA))
          .approachTemperature(approachTemperature).tubeCount(plateCount).tubePasses(platePairs)
          .innerDiameter(equivalentDiameter).outerDiameter(outerDiameter).wallThickness(wallThickness)
          .estimatedLength(stackLength).estimatedPressureDrop(estimatedPressureDrop).estimatedWeight(estimatedWeight)
          .moduleLength(stackLength).moduleWidth(moduleWidth).moduleHeight(moduleHeight).build();
    }
  }

  private static final class AirCoolerGeometry implements GeometryModel {
    private static final double FIN_SURFACE_MULTIPLIER = 2.5;
    private static final double STRUCTURE_WEIGHT_FACTOR = 45.0; // kg per m^2

    @Override
    public HeatExchangerSizingResult size(HeatExchangerType type, HeatExchanger exchanger, double requiredArea,
        double requiredUA, double approachTemperature) {
      double fanPlanArea = Math.max(requiredArea / FIN_SURFACE_MULTIPLIER, 5.0);
      double moduleWidth = Math.sqrt(fanPlanArea);
      double moduleLength = fanPlanArea / moduleWidth;
      double moduleHeight = 3.2;
      double finSurfaceArea = requiredArea * FIN_SURFACE_MULTIPLIER;
      double estimatedWeight = fanPlanArea * STRUCTURE_WEIGHT_FACTOR;
      double estimatedPressureDrop = 0.01 * requiredArea;
      double equivalentDiameter = Math.sqrt(4.0 * fanPlanArea / Math.PI);
      double wallThickness = 0.006;
      double outerDiameter = equivalentDiameter + 2.0 * wallThickness;

      return HeatExchangerSizingResult.builder().type(type).requiredArea(requiredArea).requiredUA(requiredUA)
          .overallHeatTransferCoefficient(sizedCoefficient(type, requiredArea, requiredUA))
          .approachTemperature(approachTemperature).tubeCount(0).tubePasses(0).innerDiameter(equivalentDiameter)
          .outerDiameter(outerDiameter).wallThickness(wallThickness).estimatedLength(moduleLength)
          .estimatedPressureDrop(estimatedPressureDrop).estimatedWeight(estimatedWeight).finSurfaceArea(finSurfaceArea)
          .moduleLength(moduleLength).moduleWidth(moduleWidth).moduleHeight(moduleHeight).build();
    }
  }

  private static final class DoublePipeGeometry implements GeometryModel {
    private static final double INNER_PIPE_OUTER_DIAMETER = 0.05; // m
    private static final double ANNULUS_OUTER_DIAMETER = 0.11; // m
    private static final double PIPE_WALL_THICKNESS = 0.005; // m
    private static final double STEEL_DENSITY = 7850.0; // kg/m^3

    @Override
    public HeatExchangerSizingResult size(HeatExchangerType type, HeatExchanger exchanger, double requiredArea,
        double requiredUA, double approachTemperature) {
      double effectivePerimeter = Math.PI * INNER_PIPE_OUTER_DIAMETER;
      double pipeLength = Math.max(requiredArea / effectivePerimeter, 2.5);
      int tubeCount = 2; // inner and annulus passes
      int tubePasses = 2;
      double innerDiameter = INNER_PIPE_OUTER_DIAMETER;
      double outerDiameter = ANNULUS_OUTER_DIAMETER;
      double metalSurfaceArea = Math.PI * outerDiameter * pipeLength;
      double metalVolume = metalSurfaceArea * PIPE_WALL_THICKNESS;
      double estimatedWeight = metalVolume * STEEL_DENSITY;
      double estimatedPressureDrop = 0.08 * pipeLength;
      double moduleLength = pipeLength + 0.5;
      double moduleWidth = outerDiameter + 0.6;
      double moduleHeight = outerDiameter + 0.6;

      return HeatExchangerSizingResult.builder().type(type).requiredArea(requiredArea).requiredUA(requiredUA)
          .overallHeatTransferCoefficient(sizedCoefficient(type, requiredArea, requiredUA))
          .approachTemperature(approachTemperature).tubeCount(tubeCount).tubePasses(tubePasses)
          .innerDiameter(innerDiameter).outerDiameter(outerDiameter).wallThickness(PIPE_WALL_THICKNESS)
          .estimatedLength(pipeLength).estimatedPressureDrop(estimatedPressureDrop).estimatedWeight(estimatedWeight)
          .moduleLength(moduleLength).moduleWidth(moduleWidth).moduleHeight(moduleHeight).build();
    }
  }

  /**
   * Geometry model for plate-fin / brazed aluminium heat exchangers (BAHX).
   *
   * <p>
   * Sizes a BAHX core from required heat transfer area using typical offset-strip fin geometry. Aluminium 3003-H14
   * construction with brazed joints. The aspect ratio follows standard BAHX practice of approximately 6:1:1 (L:W:H).
   * </p>
   */
  private static final class PlateFinGeometry implements GeometryModel {
    private static final double AL_DENSITY = 2730.0; // kg/m^3
    private static final double METAL_FRACTION = 0.30;
    private static final double SURFACE_AREA_DENSITY = 1000.0; // m^2/m^3 typical BAHX
    private static final double ASPECT_RATIO = 6.0; // L:W:H ~ 6:1:1
    private static final double PLATE_WALL_THICKNESS = 0.0016; // m (1.6 mm parting sheet)

    @Override
    public HeatExchangerSizingResult size(HeatExchangerType type, HeatExchanger exchanger, double requiredArea,
        double requiredUA, double approachTemperature) {
      double coreVolume = requiredArea / SURFACE_AREA_DENSITY;
      double wh = Math.pow(coreVolume / ASPECT_RATIO, 1.0 / 3.0);
      double coreLength = ASPECT_RATIO * wh;
      double coreWidth = wh;
      double coreHeight = wh;

      double estimatedWeight = coreVolume * METAL_FRACTION * AL_DENSITY;
      double estimatedPressureDrop = 0.03 * coreLength; // bar, qualitative proxy

      double moduleLength = coreLength + 2.0; // headers + nozzles
      double moduleWidth = coreWidth + 0.8;
      double moduleHeight = coreHeight + 0.5;

      return HeatExchangerSizingResult.builder().type(type).requiredArea(requiredArea).requiredUA(requiredUA)
          .overallHeatTransferCoefficient(sizedCoefficient(type, requiredArea, requiredUA))
          .approachTemperature(approachTemperature).tubeCount(0).tubePasses(0).innerDiameter(coreWidth)
          .outerDiameter(coreWidth + 2.0 * PLATE_WALL_THICKNESS).wallThickness(PLATE_WALL_THICKNESS)
          .estimatedLength(coreLength).estimatedPressureDrop(estimatedPressureDrop).estimatedWeight(estimatedWeight)
          .finSurfaceArea(requiredArea).moduleLength(moduleLength).moduleWidth(moduleWidth).moduleHeight(moduleHeight)
          .build();
    }
  }
}
