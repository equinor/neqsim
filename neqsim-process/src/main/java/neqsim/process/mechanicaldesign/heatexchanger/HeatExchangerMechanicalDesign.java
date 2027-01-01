package neqsim.process.mechanicaldesign.heatexchanger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import neqsim.process.costestimation.heatexchanger.HeatExchangerCostEstimate;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.heatexchanger.HeatExchanger;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.heatexchanger.ReBoiler;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.heatexchanger.UtilityStreamSpecification;
import neqsim.process.equipment.reactor.sulfurrecovery.SulfurHeatRecoveryEquipment;
import neqsim.process.mechanicaldesign.MechanicalDesign;
import neqsim.process.mechanicaldesign.data.ProcessDesignParameters;
import neqsim.process.mechanicaldesign.heatexchanger.TEMAStandard.TEMAClass;

/**
 * Mechanical design for a generic heat exchanger. Provides detailed sizing estimates for supported exchanger
 * configurations and selects a preferred option based on configurable criteria.
 *
 * <p>
 * The implementation supports both full two-stream heat exchangers and single-stream heaters or coolers that only know
 * their process-side conditions. When the utility side is described through {@link UtilityStreamSpecification} the
 * sizing routine derives approximate UA and approach temperatures before computing a simplified geometric layout.
 * </p>
 */
public class HeatExchangerMechanicalDesign extends MechanicalDesign {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  private static final double DEFAULT_OVERALL_HEAT_TRANSFER_COEFFICIENT = 500.0; // W/(m^2*K)

  private double usedOverallHeatTransferCoefficient = DEFAULT_OVERALL_HEAT_TRANSFER_COEFFICIENT;
  private double calculatedUA = Double.NaN;
  private double logMeanTemperatureDifference = Double.NaN;
  private double approachTemperature = Double.NaN;

  /** Shells in series above which a shell-and-tube exchanger is normally the wrong type. */
  private static final int MAX_PRACTICAL_SHELLS = 4;
  /** Upper limit of the search for the number of shells in series. */
  private static final int MAX_SHELL_SEARCH = 200;

  /** True when a utility temperature or approach gave the driving force of a single-stream exchanger. */
  private boolean utilityBasis;
  /** True when the overall coefficient came from the utility specification. */
  private boolean overallCoefficientSpecified;
  /** Shell-and-tube correction of the counter-current mean temperature difference. */
  private double lmtdCorrectionFactor = Double.NaN;
  /** Number of shell-and-tube shells in series that the correction factor needs. */
  private int shellsInSeries = 1;
  /** Limits and assumptions of the last single-stream sizing. */
  private List<String> thermalWarnings = new ArrayList<>();

  // ============================================================================
  // Process Design Parameters
  // ============================================================================

  /** Design pressure margin factor (e.g., 1.10 for 10% margin). */
  private double designPressureMargin = 1.10;

  /** Design temperature margin above max operating in Celsius. */
  private double designTemperatureMarginC = 25.0;

  /** Minimum approach temperature in Celsius. */
  private double minApproachTemperatureC = 10.0;

  /** Design duty margin factor (e.g., 1.10 for 10% margin). */
  private double dutyMargin = 1.10;

  /** Area margin factor (e.g., 1.15 for 15% excess area). */
  private double areaMargin = 1.15;

  // ============================================================================
  // Fouling Resistance Parameters (m²K/W per TEMA standards)
  // ============================================================================

  /** Shell side fouling resistance for water service. */
  private double foulingResistanceShellWater = 0.000176;

  /** Shell side fouling resistance for hydrocarbon service. */
  private double foulingResistanceShellHC = 0.000352;

  /** Tube side fouling resistance for water service. */
  private double foulingResistanceTubeWater = 0.000176;

  /** Tube side fouling resistance for hydrocarbon service. */
  private double foulingResistanceTubeHC = 0.000352;

  // ============================================================================
  // Velocity Limits (m/s per TEMA standards)
  // ============================================================================

  /** Maximum tube side velocity to prevent erosion. */
  private double maxTubeVelocity = 3.0;

  /** Minimum tube side velocity to prevent excessive fouling. */
  private double minTubeVelocity = 0.9;

  /** Maximum shell side velocity. */
  private double maxShellVelocity = 2.0;

  // ============================================================================
  // TEMA Classification
  // ============================================================================

  /**
   * TEMA class: "R" (refinery/severe), "C" (commercial), "B" (chemical).
   */
  private String temaClass = "R";

  /** TEMA shell type: "E", "F", "G", "H", "J", "K", "X". */
  private String temaShellType = "E";

  /** TEMA front head type: "A", "B", "C", "N", "D". */
  private String temaFrontHeadType = "A";

  /** TEMA rear head type: "L", "M", "N", "P", "S", "T", "U", "W". */
  private String temaRearHeadType = "S";

  // ============================================================================
  // Tube Bundle Parameters
  // ============================================================================

  /** Tube outer diameter in mm (standard sizes: 19.05, 25.4 mm). */
  private double tubeOuterDiameterMm = 19.05;

  /** Tube wall thickness in mm (BWG gauge). */
  private double tubeWallThicknessMm = 2.11;

  /** Maximum tube length in m. */
  private double maxTubeLengthM = 6.0;

  /** Tube pitch ratio (pitch/OD), typically 1.25-1.50. */
  private double tubePitchRatio = 1.25;

  /** Tube layout pattern: "triangular", "rotated_triangular", "square", "rotated_square". */
  private String tubeLayoutPattern = "triangular";

  /** Number of tube passes. */
  private int tubePasses = 2;

  /** Number of shell passes. */
  private int shellPasses = 1;

  /** Baffle cut as percentage of shell diameter (typically 20-35%). */
  private double baffleCutPercent = 25.0;

  /** Baffle spacing as fraction of shell diameter (typically 0.2-1.0). */
  private double baffleSpacingRatio = 0.4;

  // ============================================================================
  // Material and NACE Parameters
  // ============================================================================

  /** Shell material grade for property lookup from HeatExchangerTubeMaterials table. */
  private String shellMaterialGrade = "SA-516-70";

  /** Tube material grade for property lookup from HeatExchangerTubeMaterials table. */
  private String tubeMaterialGrade = "SA-179";

  /** H2S partial pressure in bar for NACE sour service determination. */
  private double h2sPartialPressure = 0.0;

  /** Whether to perform NACE MR0175 sour service assessment. */
  private boolean sourServiceAssessment = false;

  /** Shell joint efficiency per ASME VIII (0.65-1.0). */
  private double shellJointEfficiency = 0.85;

  /**
   * Ranking metric for automatic exchanger-type selection.
   */
  public enum SelectionCriterion {
    /** Select type with the smallest calculated heat-transfer area. */
    MIN_AREA,
    /** Select type with the lowest estimated dry weight. */
    MIN_WEIGHT,
    /** Select type with the lowest estimated pressure drop. */
    MIN_PRESSURE_DROP
  }

  private List<HeatExchangerType> candidateTypes = new ArrayList<>(Arrays.asList(HeatExchangerType.values()));
  private SelectionCriterion selectionCriterion = SelectionCriterion.MIN_AREA;
  private HeatExchangerType manualSelection;
  private transient List<HeatExchangerSizingResult> sizingResults = new ArrayList<>();
  private transient HeatExchangerSizingResult selectedSizingResult;
  private transient ShellAndTubeDesignCalculator shellAndTubeCalculator;

  /**
   * Constructor for HeatExchangerMechanicalDesign.
   *
   * @param equipment {@link neqsim.process.equipment.ProcessEquipmentInterface} object
   */
  public HeatExchangerMechanicalDesign(ProcessEquipmentInterface equipment) {
    super(equipment);
    costEstimate = new HeatExchangerCostEstimate(this);
  }

  /** {@inheritDoc} */
  @Override
  public HeatExchangerMechanicalDesignResponse getResponse() {
    return new HeatExchangerMechanicalDesignResponse(this);
  }

  /** {@inheritDoc} */
  @Override
  public void readDesignSpecifications() {
    super.readDesignSpecifications();
    loadProcessDesignParameters();
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    super.calcDesign();
    ProcessEquipmentInterface equipment = getProcessEquipment();
    double duty = determineDuty(equipment);

    usedOverallHeatTransferCoefficient = DEFAULT_OVERALL_HEAT_TRANSFER_COEFFICIENT;
    calculatedUA = Double.NaN;
    logMeanTemperatureDifference = Double.NaN;
    approachTemperature = Double.NaN;
    utilityBasis = false;
    overallCoefficientSpecified = false;
    lmtdCorrectionFactor = Double.NaN;
    shellsInSeries = 1;
    thermalWarnings = new ArrayList<>();

    if (equipment instanceof HeatExchanger) {
      HeatExchanger exchanger = (HeatExchanger) equipment;
      handleTwoStreamThermalData(exchanger, duty);
      finalizeThermalEstimates(duty);
      buildSizingResults(exchanger, duty, true);
    } else if (equipment instanceof Heater || equipment instanceof ReBoiler) {
      UtilityStreamSpecification specification = equipment instanceof Heater
          ? ((Heater) equipment).getUtilitySpecification()
          : ((ReBoiler) equipment).getUtilitySpecification();
      if (equipment instanceof ReBoiler && (specification == null || !specification.hasOverallHeatTransferCoefficient()
          || !(specification.hasApproachTemperature() || specification.hasSupplyTemperature()))) {
        throw new IllegalStateException(
            "Reboiler sizing requires utility temperature or approach and an overall coefficient");
      }
      // Old geometry must not survive when a utility that cannot do the job stops the calculation.
      sizingResults = new ArrayList<>();
      selectedSizingResult = null;
      handleSingleStreamThermalData((TwoPortEquipment) equipment, specification, duty);
      finalizeThermalEstimates(duty);
      buildSizingResults(null, duty, false);
    } else if (equipment instanceof SulfurHeatRecoveryEquipment) {
      sizeHeatRecoverySurface((SulfurHeatRecoveryEquipment) equipment);
    } else {
      sizingResults = new ArrayList<>();
      selectedSizingResult = null;
      return;
    }

    selectPreferredResult();
    if (equipment instanceof TwoPortEquipment && !(equipment instanceof HeatExchanger)) {
      reportSelectedSingleStreamType(duty);
    }
    applySelectedSizing();
    runShellAndTubeCalculator(equipment);
  }

  /**
   * Returns the required heat transfer area of the selected exchanger type, so cost estimates use the sized area.
   *
   * @return area in m2, or 0 when the exchanger has not been sized
   */
  @Override
  public double getHeatTransferArea() {
    if (selectedSizingResult == null || Double.isNaN(selectedSizingResult.getRequiredArea())) {
      return 0.0;
    }
    return selectedSizingResult.getRequiredArea();
  }

  /**
   * Sizes a tubular recovery surface from signed counter-current approaches and a specified service coefficient. Both
   * utility temperatures may be equal when raising saturated steam.
   *
   * @param unit solved boiler or sulfur condenser
   * @throws IllegalStateException if the duty, thermal approach or project utility basis cannot support sizing
   */
  private void sizeHeatRecoverySurface(SulfurHeatRecoveryEquipment unit) {
    sizingResults = new ArrayList<HeatExchangerSizingResult>();
    selectedSizingResult = null;
    shellAndTubeCalculator = null;
    innerDiameter = 0.0;
    outerDiameter = 0.0;
    wallThickness = 0.0;
    tantanLength = 0.0;
    setModuleLength(0.0);
    setModuleWidth(0.0);
    setModuleHeight(0.0);
    setWeightTotal(0.0);
    UtilityStreamSpecification utility = unit.getUtilitySpecification();
    double heatRemoved = -unit.getHeatDuty("W");
    if (!(Double.isFinite(heatRemoved) && heatRemoved > 0.0) || unit.getInletStream() == null
        || unit.getOutletStream() == null || !utility.hasOverallHeatTransferCoefficient()
        || !utility.hasSupplyTemperature() || !utility.hasReturnTemperature()) {
      throw new IllegalStateException("Provide a solved cooling duty, utility supply and return temperatures, and U");
    }
    double hotEnd = unit.getInletStream().getTemperature() - utility.getReturnTemperature();
    double coldEnd = unit.getOutletStream().getTemperature() - utility.getSupplyTemperature();
    usedOverallHeatTransferCoefficient = utility.getOverallHeatTransferCoefficient();
    if (!(Double.isFinite(hotEnd) && hotEnd > 0.0 && Double.isFinite(coldEnd) && coldEnd > 0.0
        && utility.getReturnTemperature() >= utility.getSupplyTemperature()
        && Double.isFinite(usedOverallHeatTransferCoefficient) && usedOverallHeatTransferCoefficient > 0.0)) {
      throw new IllegalStateException("Heat recovery requires positive terminal differences and a positive service U");
    }
    approachTemperature = Math.min(hotEnd, coldEnd);
    logMeanTemperatureDifference = calculateLmtd(hotEnd, coldEnd);
    calculatedUA = heatRemoved / logMeanTemperatureDifference;
    double area = calculatedUA / usedOverallHeatTransferCoefficient;
    sizingResults
        .add(HeatExchangerType.SHELL_AND_TUBE.createSizingResult(null, area, calculatedUA, approachTemperature));
  }

  private void handleTwoStreamThermalData(HeatExchanger exchanger, double duty) {
    double uaValue = exchanger.getUAvalue();
    if (uaValue > 0.0) {
      calculatedUA = uaValue;
    }

    double[] temperatures = determineTwoStreamTemperatures(exchanger);
    if (temperatures != null) {
      double deltaT1 = Math.abs(temperatures[0] - temperatures[3]);
      double deltaT2 = Math.abs(temperatures[1] - temperatures[2]);
      logMeanTemperatureDifference = calculateLmtd(deltaT1, deltaT2);
      approachTemperature = Math.min(deltaT1, deltaT2);
    }

    double effectiveness = exchanger.getThermalEffectiveness();
    if (duty > 0.0 && effectiveness > 0.0 && effectiveness < 0.999) {
      double deltaTmax = Math.abs(exchanger.getInTemperature(0) - exchanger.getInTemperature(1));
      if (deltaTmax > 0.0) {
        double cmin = duty / (effectiveness * deltaTmax);
        double ntu = -Math.log(1.0 - effectiveness);
        double uaFromEffectiveness = cmin * ntu;
        if (Double.isFinite(uaFromEffectiveness) && uaFromEffectiveness > 0.0) {
          if (!(calculatedUA > 0.0) || uaFromEffectiveness > calculatedUA) {
            calculatedUA = uaFromEffectiveness;
          }
        }
      }
    }
  }

  /**
   * Calculates the driving force and UA of an exchanger with one process stream.
   *
   * <p>
   * With a utility the driving force follows the process heating or cooling curve, see {@link UtilityDrivingForce}.
   * Without a utility there is no driving force to calculate. The temperature change of the process stream is then used
   * as a placeholder, as in earlier versions, and a warning says that the area is not a design value.
   * </p>
   *
   * @param heater solved heater, cooler or reboiler
   * @param specification utility specification, or null
   * @param duty absolute duty in W
   * @throws IllegalStateException if the utility temperatures cannot transfer the duty
   */
  private void handleSingleStreamThermalData(TwoPortEquipment heater, UtilityStreamSpecification specification,
      double duty) {
    if (specification != null && specification.hasOverallHeatTransferCoefficient()) {
      usedOverallHeatTransferCoefficient = specification.getOverallHeatTransferCoefficient();
      overallCoefficientSpecified = true;
    }

    boolean heating = isHeating(heater);
    double[] utility = duty > 0.0 ? determineUtilityTemperatures(heater, specification, duty, heating) : null;
    if (utility != null) {
      utilityBasis = true;
      applyUtilityDrivingForce(heater, specification, utility, heating);
    } else {
      double processIn = heater.getInletStream() != null ? heater.getInletStream().getTemperature() : Double.NaN;
      double processOut = heater.getOutletStream() != null ? heater.getOutletStream().getTemperature() : Double.NaN;
      double delta = Math.abs(processOut - processIn);
      if (delta > 0.0) {
        logMeanTemperatureDifference = delta;
        approachTemperature = delta;
      }
      if (duty > 0.0) {
        thermalWarnings.add("UTILITY_NOT_SPECIFIED: no utility temperature was given, so the area, dimensions and "
            + "weight are placeholders and not design values. Give the utility supply and return temperatures.");
      }
    }

    if (duty > 0.0 && logMeanTemperatureDifference > 0.0) {
      calculatedUA = duty / logMeanTemperatureDifference;
    }
  }

  /**
   * Finds the direction of the heat flow from the duty, because an evaporating or condensing stream can keep its
   * temperature or even change it the other way when the pressure drops.
   *
   * @param heater solved heater, cooler or reboiler
   * @return true when the process stream receives heat
   */
  private static boolean isHeating(TwoPortEquipment heater) {
    if (heater instanceof Heater) {
      return ((Heater) heater).getDuty() >= 0.0;
    }
    return true; // A reboiler always heats.
  }

  /**
   * Stores the mean temperature difference, approach and shell-and-tube correction for given utility temperatures.
   *
   * @param heater solved heater, cooler or reboiler
   * @param specification utility specification
   * @param utility utility supply and return temperature in K
   * @param heating true when the process stream is heated
   */
  private void applyUtilityDrivingForce(TwoPortEquipment heater, UtilityStreamSpecification specification,
      double[] utility, boolean heating) {
    UtilityDrivingForce drivingForce = UtilityDrivingForce.calculate(heater.getName(), heater.getInletStream(),
        heater.getOutletStream(), utility[0], utility[1], heating, UtilityDrivingForce.DEFAULT_STEPS);
    logMeanTemperatureDifference = drivingForce.getMeanTemperatureDifference();
    approachTemperature = drivingForce.getMinimumTemperatureDifference();

    if (!drivingForce.isCurveResolved()) {
      thermalWarnings.add("HEATING_CURVE_NOT_RESOLVED: the process temperatures between inlet and outlet could not be "
          + "calculated. The mean temperature difference uses the end temperatures only, which is wrong for a stream "
          + "that condenses or evaporates.");
    }
    if (!specification.hasReturnTemperature() && !specification.hasHeatCapacityRate()) {
      thermalWarnings.add("UTILITY_RETURN_ASSUMED: the utility is taken as isothermal, as for a boiling or condensing "
          + "utility. Give the return temperature or the heat capacity rate for water, oil or air.");
    }
    // An approach given together with a supply temperature is a requirement; alone, it defines the supply.
    double minimumApproach = specification.hasApproachTemperature() ? specification.getApproachTemperature()
        : minApproachTemperatureC;
    if (approachTemperature < minimumApproach - 1.0e-6) {
      thermalWarnings.add(String.format(Locale.ROOT,
          "APPROACH_BELOW_MINIMUM: the smallest temperature difference is %.2f K, below the minimum of %.2f K.",
          approachTemperature, minimumApproach));
    }

    double processIn = heater.getInletStream().getTemperature();
    double processOut = heater.getOutletStream().getTemperature();
    if (heating) {
      calculateShellCorrection(utility[0], utility[1], processIn, processOut);
    } else {
      calculateShellCorrection(processIn, processOut, utility[0], utility[1]);
    }
  }

  /**
   * Finds the correction factor for shells with two or more tube passes.
   *
   * <p>
   * Half of the tubes in such a shell run co-current, which lowers the driving force by the factor F of Bowman, Mueller
   * and Nagle. Below F = 0.75 the curve is so steep that a small change in temperature stops the exchanger, so shells
   * are added in series until F is at least 0.75. F is based on the end temperatures. It is conservative for a stream
   * that condenses or evaporates at constant temperature inside those ends.
   * </p>
   *
   * @param hotIn hot inlet temperature in K
   * @param hotOut hot outlet temperature in K
   * @param coldIn cold inlet temperature in K
   * @param coldOut cold outlet temperature in K
   */
  private void calculateShellCorrection(double hotIn, double hotOut, double coldIn, double coldOut) {
    for (int shells = 1; shells <= MAX_SHELL_SEARCH; shells++) {
      double factor = LMTDcorrectionFactor.calcFt(hotIn, hotOut, coldIn, coldOut, shells);
      if (factor >= LMTDcorrectionFactor.MIN_ACCEPTABLE_FT) {
        lmtdCorrectionFactor = Math.min(factor, 1.0);
        shellsInSeries = shells;
        return;
      }
    }
    // The ends almost touch. NaN removes the shell-and-tube type from the candidates.
    lmtdCorrectionFactor = Double.NaN;
  }

  /**
   * Adds the notes that depend on the selected type of a single-stream exchanger.
   *
   * @param duty absolute duty in W
   */
  private void reportSelectedSingleStreamType(double duty) {
    if (selectedSizingResult == null || !(duty > 0.0) || !utilityBasis) {
      return;
    }
    if (!overallCoefficientSpecified) {
      usedOverallHeatTransferCoefficient = selectedSizingResult.getOverallHeatTransferCoefficient();
      thermalWarnings.add(String.format(Locale.ROOT,
          "OVERALL_COEFFICIENT_ASSUMED: %.0f W/(m2 K) is a typical value for the type %s, not a value for this "
              + "service.",
          usedOverallHeatTransferCoefficient, selectedSizingResult.getType()));
    }
    if (selectedSizingResult.getType() == HeatExchangerType.SHELL_AND_TUBE && shellsInSeries > 1) {
      thermalWarnings.add(String.format(Locale.ROOT,
          "SHELLS_IN_SERIES: %d shells in series are needed. The area is the total, and the dimensions and weight are "
              + "for that area in one shell.%s",
          shellsInSeries,
          shellsInSeries > MAX_PRACTICAL_SHELLS ? " Consider a counter-current type such as plate or plate-fin." : ""));
    }
  }

  private void finalizeThermalEstimates(double duty) {
    if (Double.isNaN(approachTemperature) || approachTemperature < 0.0) {
      approachTemperature = 0.0;
    }

    if (Double.isNaN(logMeanTemperatureDifference) || logMeanTemperatureDifference <= 0.0) {
      if (approachTemperature > 0.0) {
        logMeanTemperatureDifference = approachTemperature;
      } else if (duty > 0.0 && usedOverallHeatTransferCoefficient > 0.0) {
        logMeanTemperatureDifference = duty / usedOverallHeatTransferCoefficient;
      } else {
        logMeanTemperatureDifference = 1.0;
      }
    }

    if (!(calculatedUA > 0.0) && duty > 0.0 && logMeanTemperatureDifference > 0.0) {
      calculatedUA = duty / logMeanTemperatureDifference;
    }

    if (Double.isNaN(calculatedUA) || calculatedUA <= 0.0) {
      calculatedUA = usedOverallHeatTransferCoefficient;
    }
  }

  private void buildSizingResults(HeatExchanger exchanger, double duty, boolean useTypeSpecificCoefficient) {
    List<HeatExchangerType> typesToEvaluate = determineTypesToEvaluate();
    sizingResults = new ArrayList<>(typesToEvaluate.size());

    for (HeatExchangerType type : typesToEvaluate) {
      double typeApproach = approachTemperature > 0.0
          ? Math.max(approachTemperature, type.getAllowableApproachTemperature())
          : type.getAllowableApproachTemperature();

      double uaForType = calculatedUA;
      if (!(uaForType > 0.0) && duty > 0.0) {
        uaForType = duty / Math.max(typeApproach, 1.0);
      }
      if (Double.isNaN(uaForType) || uaForType <= 0.0) {
        uaForType = type.getTypicalOverallHeatTransferCoefficient();
      }

      if (utilityBasis && type == HeatExchangerType.SHELL_AND_TUBE) {
        if (Double.isNaN(lmtdCorrectionFactor)) {
          if (manualSelection == type || typesToEvaluate.size() == 1) {
            throw new IllegalStateException("A shell-and-tube exchanger cannot reach these end temperatures with any "
                + "practical number of shells. Select a counter-current type or change the temperatures.");
          }
          continue;
        }
        // Q = U A F LMTD, so the required U A is larger than the counter-current value.
        uaForType /= lmtdCorrectionFactor;
      }

      double sizingCoefficient = sizingCoefficient(type, useTypeSpecificCoefficient);
      double requiredArea = Math.max(uaForType / Math.max(sizingCoefficient, 1e-6), 0.1);

      HeatExchangerSizingResult result = type.createSizingResult(exchanger, requiredArea, uaForType, typeApproach);
      sizingResults.add(result);
    }
  }

  /**
   * Selects the overall coefficient for the area of one exchanger type.
   *
   * <p>
   * A coefficient given for the service is used as it is, also when it is below the typical value. Without a utility
   * the earlier placeholder basis is kept, so that existing screening estimates do not change.
   * </p>
   *
   * @param type exchanger type
   * @param useTypeSpecificCoefficient true for exchangers with two process streams
   * @return overall coefficient in W/(m2 K)
   */
  private double sizingCoefficient(HeatExchangerType type, boolean useTypeSpecificCoefficient) {
    double typical = type.getTypicalOverallHeatTransferCoefficient();
    if (useTypeSpecificCoefficient) {
      return typical;
    }
    if (overallCoefficientSpecified) {
      return usedOverallHeatTransferCoefficient;
    }
    return utilityBasis ? typical : Math.max(usedOverallHeatTransferCoefficient, typical);
  }

  private List<HeatExchangerType> determineTypesToEvaluate() {
    Set<HeatExchangerType> uniqueTypes = new LinkedHashSet<>();
    if (manualSelection != null) {
      uniqueTypes.add(manualSelection);
    }
    uniqueTypes.addAll(candidateTypes);
    if (uniqueTypes.isEmpty()) {
      uniqueTypes.addAll(Arrays.asList(HeatExchangerType.values()));
    }
    return new ArrayList<>(uniqueTypes);
  }

  private void selectPreferredResult() {
    if (sizingResults.isEmpty()) {
      selectedSizingResult = null;
      return;
    }
    if (manualSelection != null) {
      selectedSizingResult = sizingResults.stream().filter(result -> result.getType() == manualSelection).findFirst()
          .orElse(sizingResults.get(0));
      return;
    }
    selectedSizingResult = sizingResults.stream()
        .min((a, b) -> Double.compare(a.getMetric(selectionCriterion), b.getMetric(selectionCriterion)))
        .orElse(sizingResults.get(0));
  }

  private void applySelectedSizing() {
    if (selectedSizingResult == null) {
      return;
    }
    innerDiameter = selectedSizingResult.getInnerDiameter();
    outerDiameter = selectedSizingResult.getOuterDiameter();
    wallThickness = selectedSizingResult.getWallThickness();
    tantanLength = selectedSizingResult.getEstimatedLength();
    weightVessel = selectedSizingResult.getEstimatedWeight();

    setTantanLength(tantanLength);
    setModuleLength(selectedSizingResult.getModuleLength());
    setModuleWidth(selectedSizingResult.getModuleWidth());
    setModuleHeight(selectedSizingResult.getModuleHeight());
    setWeigthVesselShell(weightVessel);
    setWeightVessel(weightVessel);
    setWeightTotal(weightVessel);
  }

  public void setCandidateTypes(List<HeatExchangerType> types) {
    Objects.requireNonNull(types, "types");
    if (types.isEmpty()) {
      this.candidateTypes = new ArrayList<>(Arrays.asList(HeatExchangerType.values()));
    } else {
      this.candidateTypes = new ArrayList<>(new LinkedHashSet<>(types));
    }
  }

  public void setCandidateTypes(HeatExchangerType... types) {
    setCandidateTypes(Arrays.asList(types));
  }

  public List<HeatExchangerType> getCandidateTypes() {
    return Collections.unmodifiableList(candidateTypes);
  }

  public SelectionCriterion getSelectionCriterion() {
    return selectionCriterion;
  }

  public void setSelectionCriterion(SelectionCriterion selectionCriterion) {
    this.selectionCriterion = Objects.requireNonNull(selectionCriterion, "selectionCriterion");
  }

  public HeatExchangerType getManualSelection() {
    return manualSelection;
  }

  public void setManualSelection(HeatExchangerType manualSelection) {
    this.manualSelection = manualSelection;
  }

  public List<HeatExchangerSizingResult> getSizingResults() {
    return Collections.unmodifiableList(sizingResults);
  }

  public HeatExchangerSizingResult getSelectedSizingResult() {
    return selectedSizingResult;
  }

  public HeatExchangerType getSelectedType() {
    return selectedSizingResult == null ? null : selectedSizingResult.getType();
  }

  public String getSizingSummary() {
    if (sizingResults.isEmpty()) {
      return "No sizing results available.";
    }
    return sizingResults.stream()
        .map(result -> result.getType().getDisplayName() + ": area=" + String.format("%.2f", result.getRequiredArea())
            + " m2, weight=" + String.format("%.1f", result.getEstimatedWeight()) + " kg")
        .collect(Collectors.joining("; "));
  }

  /**
   * Returns the calculated UA based on the available duty and temperature approach information.
   *
   * @return calculated UA in watts per kelvin
   */
  public double getCalculatedUA() {
    return calculatedUA;
  }

  /**
   * Returns the log-mean temperature difference used for simplified sizing.
   *
   * @return log-mean temperature difference in kelvin
   */
  public double getLogMeanTemperatureDifference() {
    return logMeanTemperatureDifference;
  }

  /**
   * Returns the minimum temperature difference between the hot and cold streams.
   *
   * @return minimum approach temperature in kelvin
   */
  public double getApproachTemperature() {
    return approachTemperature;
  }

  /**
   * Returns the overall heat-transfer coefficient used during the calculation.
   *
   * @return overall heat-transfer coefficient in watts per square meter-kelvin
   */
  public double getUsedOverallHeatTransferCoefficient() {
    return usedOverallHeatTransferCoefficient;
  }

  /**
   * Reports whether the last sizing of a heater, cooler or reboiler used utility temperatures.
   *
   * @return false when the area is only a placeholder, and always false for two-stream exchangers
   */
  public boolean hasUtilityBasis() {
    return utilityBasis;
  }

  /**
   * Reports whether the overall coefficient was given in the utility specification.
   *
   * @return false when a typical value for the exchanger type was used
   */
  public boolean isOverallCoefficientSpecified() {
    return overallCoefficientSpecified;
  }

  /**
   * Returns the shell-and-tube correction factor F of the counter-current mean temperature difference.
   *
   * @return factor between 0.75 and 1, or NaN when no utility was given or shell-and-tube cannot do the duty
   */
  public double getLmtdCorrectionFactor() {
    return lmtdCorrectionFactor;
  }

  /**
   * Returns the number of shell-and-tube shells in series that keeps the correction factor at or above 0.75.
   *
   * @return number of shells in series
   */
  public int getShellsInSeries() {
    return shellsInSeries;
  }

  /**
   * Returns the assumptions and limits of the last heater, cooler or reboiler sizing.
   *
   * @return unmodifiable list, each entry starting with a code such as UTILITY_NOT_SPECIFIED
   */
  public List<String> getThermalWarnings() {
    return thermalWarnings == null ? Collections.emptyList() : Collections.unmodifiableList(thermalWarnings);
  }

  /**
   * Collects the thermal sizing of a heater, cooler or reboiler for reports.
   *
   * <p>
   * Without a utility the status is NOT_CALCULATED and no area or size is given, because those values are placeholders.
   * The area is for the solved duty and has no design margin.
   * </p>
   *
   * @return ordered report values with the unit in each key
   */
  public Map<String, Object> getThermalDesignSummary() {
    Map<String, Object> summary = new LinkedHashMap<>();
    boolean calculated = utilityBasis && selectedSizingResult != null;
    summary.put("status", calculated ? "SCREENING" : "NOT_CALCULATED");
    if (calculated) {
      HeatExchangerSizingResult size = selectedSizingResult;
      boolean shellAndTube = size.getType() == HeatExchangerType.SHELL_AND_TUBE;
      summary.put("heatExchangerType", size.getType().name());
      summary.put("duty_kW", determineDuty(getProcessEquipment()) / 1000.0);
      summary.put("meanTemperatureDifference_K", logMeanTemperatureDifference);
      summary.put("minimumTemperatureDifference_K", approachTemperature);
      if (shellAndTube) {
        summary.put("lmtdCorrectionFactor", lmtdCorrectionFactor);
        summary.put("shellsInSeries", shellsInSeries);
      }
      summary.put("overallCoefficient_W_m2K", size.getOverallHeatTransferCoefficient());
      summary.put("overallCoefficientSource", overallCoefficientSpecified ? "SPECIFIED" : "TYPICAL_FOR_TYPE");
      summary.put("area_m2", size.getRequiredArea());
      if (shellAndTube) {
        summary.put("shellInnerDiameter_m", size.getInnerDiameter());
        summary.put("tubeLength_m", size.getEstimatedLength());
        summary.put("tubeCount", size.getTubeCount());
        summary.put("tubePasses", size.getTubePasses());
      }
      summary.put("envelopeLength_m", size.getModuleLength());
      summary.put("envelopeWidth_m", size.getModuleWidth());
      summary.put("envelopeHeight_m", size.getModuleHeight());
      summary.put("dryWeight_kg", size.getEstimatedWeight());
      if (Double.isFinite(size.getWaterFilledWeight())) {
        summary.put("waterFilledWeight_kg", size.getWaterFilledWeight());
      }
    }
    summary.put("warnings", new ArrayList<>(getThermalWarnings()));
    return summary;
  }

  private double determineDuty(ProcessEquipmentInterface equipment) {
    if (equipment instanceof HeatExchanger) {
      return Math.abs(((HeatExchanger) equipment).getDuty());
    } else if (equipment instanceof Heater) {
      return Math.abs(((Heater) equipment).getDuty());
    } else if (equipment instanceof ReBoiler) {
      return Math.abs(((ReBoiler) equipment).getReboilerDuty());
    }
    return 0.0;
  }

  private double[] determineTwoStreamTemperatures(HeatExchanger exchanger) {
    double in0 = exchanger.getInTemperature(0);
    double out0 = exchanger.getOutTemperature(0);
    double in1 = exchanger.getInTemperature(1);
    double out1 = exchanger.getOutTemperature(1);

    double avg0 = (in0 + out0) / 2.0;
    double avg1 = (in1 + out1) / 2.0;

    if (Double.isNaN(avg0) || Double.isNaN(avg1)) {
      return null;
    }

    if (avg0 >= avg1) {
      return new double[] {in0, out0, in1, out1};
    }
    return new double[] {in1, out1, in0, out0};
  }

  /**
   * Finds the utility supply and return temperatures from the values that were given.
   *
   * @param heater solved heater, cooler or reboiler
   * @param spec utility specification, or null
   * @param duty absolute duty in W
   * @param heating true when the process stream is heated
   * @return supply and return temperature in K, or null when the specification gives no temperature level
   */
  private double[] determineUtilityTemperatures(TwoPortEquipment heater, UtilityStreamSpecification spec, double duty,
      boolean heating) {
    if (spec == null || heater.getInletStream() == null || heater.getOutletStream() == null) {
      return null;
    }
    double processOut = heater.getOutletStream().getTemperature();
    if (Double.isNaN(heater.getInletStream().getTemperature()) || Double.isNaN(processOut)) {
      return null;
    }

    double direction = heating ? 1.0 : -1.0;
    double supply;
    if (spec.hasSupplyTemperature()) {
      supply = spec.getSupplyTemperature();
    } else if (spec.hasApproachTemperature()) {
      supply = processOut + direction * spec.getApproachTemperature();
    } else {
      return null;
    }

    double utilityReturn = supply;
    if (spec.hasReturnTemperature()) {
      utilityReturn = spec.getReturnTemperature();
    } else if (spec.hasHeatCapacityRate()) {
      utilityReturn = supply - direction * duty / spec.getHeatCapacityRate();
    }
    return new double[] {supply, utilityReturn};
  }

  private double calculateLmtd(double deltaT1, double deltaT2) {
    double safeDeltaT1 = Math.max(deltaT1, 1e-6);
    double safeDeltaT2 = Math.max(deltaT2, 1e-6);

    if (Math.abs(safeDeltaT1 - safeDeltaT2) < 1e-6) {
      return (safeDeltaT1 + safeDeltaT2) / 2.0;
    }
    return Math.abs((safeDeltaT1 - safeDeltaT2) / Math.log(safeDeltaT1 / safeDeltaT2));
  }

  // ============================================================================
  // Process Design Parameter Getters/Setters
  // ============================================================================

  /**
   * Gets the design pressure margin factor.
   *
   * @return design pressure margin (e.g., 1.10 for 10% margin)
   */
  public double getDesignPressureMargin() {
    return designPressureMargin;
  }

  /**
   * Sets the design pressure margin factor.
   *
   * @param margin margin factor (e.g., 1.10 for 10%)
   */
  public void setDesignPressureMargin(double margin) {
    overrideProcessDesignParameter("DesignPressureMargin");
    this.designPressureMargin = margin;
  }

  /**
   * Gets the design temperature margin in Celsius.
   *
   * @return temperature margin in Celsius
   */
  public double getDesignTemperatureMarginC() {
    return designTemperatureMarginC;
  }

  /**
   * Sets the design temperature margin in Celsius.
   *
   * @param marginC temperature margin in Celsius
   */
  public void setDesignTemperatureMarginC(double marginC) {
    overrideProcessDesignParameter("DesignTemperatureMargin");
    this.designTemperatureMarginC = marginC;
  }

  /**
   * Gets the minimum approach temperature.
   *
   * @return minimum approach temperature in Celsius
   */
  public double getMinApproachTemperatureC() {
    return minApproachTemperatureC;
  }

  /**
   * Sets the minimum approach temperature.
   *
   * @param tempC minimum approach temperature in Celsius
   */
  public void setMinApproachTemperatureC(double tempC) {
    overrideProcessDesignParameter("MinApproachTemperature");
    this.minApproachTemperatureC = tempC;
  }

  /**
   * Gets the duty margin factor.
   *
   * @return duty margin factor
   */
  public double getDutyMargin() {
    return dutyMargin;
  }

  /**
   * Sets the duty margin factor.
   *
   * @param margin duty margin factor
   */
  public void setDutyMargin(double margin) {
    this.dutyMargin = margin;
  }

  /**
   * Gets the area margin factor.
   *
   * @return area margin factor
   */
  public double getAreaMarginFactor() {
    return areaMargin;
  }

  /**
   * Sets the area margin factor.
   *
   * @param margin area margin factor
   */
  public void setAreaMarginFactor(double margin) {
    overrideProcessDesignParameter("AreaMargin");
    this.areaMargin = margin;
  }

  // ============================================================================
  // Fouling Resistance Getters/Setters
  // ============================================================================

  /**
   * Gets the shell side fouling resistance for water service.
   *
   * @return fouling resistance in m²K/W
   */
  public double getFoulingResistanceShellWater() {
    return foulingResistanceShellWater;
  }

  /**
   * Sets the shell side fouling resistance for water service.
   *
   * @param resistance fouling resistance in m²K/W
   */
  public void setFoulingResistanceShellWater(double resistance) {
    overrideProcessDesignParameter("FoulingResistanceShellWater");
    this.foulingResistanceShellWater = resistance;
  }

  /**
   * Gets the shell side fouling resistance for hydrocarbon service.
   *
   * @return fouling resistance in m²K/W
   */
  public double getFoulingResistanceShellHC() {
    return foulingResistanceShellHC;
  }

  /**
   * Sets the shell side fouling resistance for hydrocarbon service.
   *
   * @param resistance fouling resistance in m²K/W
   */
  public void setFoulingResistanceShellHC(double resistance) {
    overrideProcessDesignParameter("FoulingResistanceShellHC");
    this.foulingResistanceShellHC = resistance;
  }

  /**
   * Gets the tube side fouling resistance for water service.
   *
   * @return fouling resistance in m²K/W
   */
  public double getFoulingResistanceTubeWater() {
    return foulingResistanceTubeWater;
  }

  /**
   * Sets the tube side fouling resistance for water service.
   *
   * @param resistance fouling resistance in m²K/W
   */
  public void setFoulingResistanceTubeWater(double resistance) {
    overrideProcessDesignParameter("FoulingResistanceTubeWater");
    this.foulingResistanceTubeWater = resistance;
  }

  /**
   * Gets the tube side fouling resistance for hydrocarbon service.
   *
   * @return fouling resistance in m²K/W
   */
  public double getFoulingResistanceTubeHC() {
    return foulingResistanceTubeHC;
  }

  /**
   * Sets the tube side fouling resistance for hydrocarbon service.
   *
   * @param resistance fouling resistance in m²K/W
   */
  public void setFoulingResistanceTubeHC(double resistance) {
    overrideProcessDesignParameter("FoulingResistanceTubeHC");
    this.foulingResistanceTubeHC = resistance;
  }

  /**
   * Calculates the overall fouling resistance for given service types.
   *
   * @param shellServiceWater true if shell side is water service
   * @param tubeServiceWater true if tube side is water service
   * @return total fouling resistance in m²K/W
   */
  public double calculateTotalFoulingResistance(boolean shellServiceWater, boolean tubeServiceWater) {
    double shellFouling = shellServiceWater ? foulingResistanceShellWater : foulingResistanceShellHC;
    double tubeFouling = tubeServiceWater ? foulingResistanceTubeWater : foulingResistanceTubeHC;
    return shellFouling + tubeFouling;
  }

  // ============================================================================
  // Velocity Limit Getters/Setters
  // ============================================================================

  /**
   * Gets the maximum tube side velocity.
   *
   * @return maximum velocity in m/s
   */
  public double getMaxTubeVelocity() {
    return maxTubeVelocity;
  }

  /**
   * Sets the maximum tube side velocity.
   *
   * @param velocity maximum velocity in m/s
   */
  public void setMaxTubeVelocity(double velocity) {
    overrideProcessDesignParameter("MaxTubeVelocity");
    this.maxTubeVelocity = velocity;
  }

  /**
   * Gets the minimum tube side velocity.
   *
   * @return minimum velocity in m/s
   */
  public double getMinTubeVelocity() {
    return minTubeVelocity;
  }

  /**
   * Sets the minimum tube side velocity.
   *
   * @param velocity minimum velocity in m/s
   */
  public void setMinTubeVelocity(double velocity) {
    overrideProcessDesignParameter("MinTubeVelocity");
    this.minTubeVelocity = velocity;
  }

  /**
   * Gets the maximum shell side velocity.
   *
   * @return maximum velocity in m/s
   */
  public double getMaxShellVelocity() {
    return maxShellVelocity;
  }

  /**
   * Sets the maximum shell side velocity.
   *
   * @param velocity maximum velocity in m/s
   */
  public void setMaxShellVelocity(double velocity) {
    overrideProcessDesignParameter("MaxShellVelocity");
    this.maxShellVelocity = velocity;
  }

  // ============================================================================
  // TEMA Classification Getters/Setters
  // ============================================================================

  /**
   * Gets the TEMA class.
   *
   * @return TEMA class ("R", "C", or "B")
   */
  public String getTemaClass() {
    return temaClass;
  }

  /**
   * Sets the TEMA class.
   *
   * @param temaClass TEMA class ("R" refinery, "C" commercial, "B" chemical)
   */
  public void setTemaClass(String temaClass) {
    this.temaClass = temaClass;
  }

  /**
   * Gets the TEMA shell type.
   *
   * @return TEMA shell type code
   */
  public String getTemaShellType() {
    return temaShellType;
  }

  /**
   * Sets the TEMA shell type.
   *
   * @param shellType TEMA shell type ("E", "F", "G", "H", "J", "K", "X")
   */
  public void setTemaShellType(String shellType) {
    this.temaShellType = shellType;
  }

  /**
   * Gets the TEMA front head type.
   *
   * @return TEMA front head type code
   */
  public String getTemaFrontHeadType() {
    return temaFrontHeadType;
  }

  /**
   * Sets the TEMA front head type.
   *
   * @param headType TEMA front head type ("A", "B", "C", "N", "D")
   */
  public void setTemaFrontHeadType(String headType) {
    this.temaFrontHeadType = headType;
  }

  /**
   * Gets the TEMA rear head type.
   *
   * @return TEMA rear head type code
   */
  public String getTemaRearHeadType() {
    return temaRearHeadType;
  }

  /**
   * Sets the TEMA rear head type.
   *
   * @param headType TEMA rear head type
   */
  public void setTemaRearHeadType(String headType) {
    this.temaRearHeadType = headType;
  }

  /**
   * Gets the full TEMA designation (e.g., "AES").
   *
   * @return TEMA designation string
   */
  public String getTemaDesignation() {
    return temaFrontHeadType + temaShellType + temaRearHeadType;
  }

  // ============================================================================
  // Tube Bundle Parameter Getters/Setters
  // ============================================================================

  /**
   * Gets the tube outer diameter.
   *
   * @return tube OD in mm
   */
  public double getTubeOuterDiameterMm() {
    return tubeOuterDiameterMm;
  }

  /**
   * Sets the tube outer diameter.
   *
   * @param diameterMm tube OD in mm
   */
  public void setTubeOuterDiameterMm(double diameterMm) {
    this.tubeOuterDiameterMm = diameterMm;
  }

  /**
   * Gets the tube wall thickness.
   *
   * @return tube wall thickness in mm
   */
  public double getTubeWallThicknessMm() {
    return tubeWallThicknessMm;
  }

  /**
   * Sets the tube wall thickness.
   *
   * @param thicknessMm tube wall thickness in mm
   */
  public void setTubeWallThicknessMm(double thicknessMm) {
    overrideProcessDesignParameter("TubeWallThickness");
    this.tubeWallThicknessMm = thicknessMm;
  }

  /**
   * Gets the maximum tube length.
   *
   * @return maximum tube length in m
   */
  public double getMaxTubeLengthM() {
    return maxTubeLengthM;
  }

  /**
   * Sets the maximum tube length.
   *
   * @param lengthM maximum tube length in m
   */
  public void setMaxTubeLengthM(double lengthM) {
    overrideProcessDesignParameter("MaxTubeLength");
    this.maxTubeLengthM = lengthM;
  }

  /**
   * Gets the tube pitch ratio.
   *
   * @return tube pitch ratio (pitch/OD)
   */
  public double getTubePitchRatio() {
    return tubePitchRatio;
  }

  /**
   * Sets the tube pitch ratio.
   *
   * @param ratio tube pitch ratio (typically 1.25-1.50)
   */
  public void setTubePitchRatio(double ratio) {
    this.tubePitchRatio = ratio;
  }

  /**
   * Gets the tube layout pattern.
   *
   * @return tube layout pattern
   */
  public String getTubeLayoutPattern() {
    return tubeLayoutPattern;
  }

  /**
   * Sets the tube layout pattern.
   *
   * @param pattern layout pattern ("triangular", "rotated_triangular", "square", "rotated_square")
   */
  public void setTubeLayoutPattern(String pattern) {
    this.tubeLayoutPattern = pattern;
  }

  /**
   * Gets the number of tube passes.
   *
   * @return number of tube passes
   */
  public int getTubePasses() {
    return tubePasses;
  }

  /**
   * Sets the number of tube passes.
   *
   * @param passes number of tube passes
   */
  public void setTubePasses(int passes) {
    this.tubePasses = passes;
  }

  /**
   * Gets the number of shell passes.
   *
   * @return number of shell passes
   */
  public int getShellPasses() {
    return shellPasses;
  }

  /**
   * Sets the number of shell passes.
   *
   * @param passes number of shell passes
   */
  public void setShellPasses(int passes) {
    this.shellPasses = passes;
  }

  /**
   * Gets the baffle cut percentage.
   *
   * @return baffle cut as percentage of shell diameter
   */
  public double getBaffleCutPercent() {
    return baffleCutPercent;
  }

  /**
   * Sets the baffle cut percentage.
   *
   * @param percent baffle cut as percentage (typically 20-35)
   */
  public void setBaffleCutPercent(double percent) {
    this.baffleCutPercent = percent;
  }

  /**
   * Gets the baffle spacing ratio.
   *
   * @return baffle spacing as fraction of shell diameter
   */
  public double getBaffleSpacingRatio() {
    return baffleSpacingRatio;
  }

  /**
   * Sets the baffle spacing ratio.
   *
   * @param ratio baffle spacing as fraction of shell diameter (0.2-1.0)
   */
  public void setBaffleSpacingRatio(double ratio) {
    this.baffleSpacingRatio = ratio;
  }

  /**
   * Runs the ShellAndTubeDesignCalculator with current settings to perform ASME VIII and NACE calculations.
   *
   * @param equipment the process equipment
   */
  private void runShellAndTubeCalculator(ProcessEquipmentInterface equipment) {
    shellAndTubeCalculator = new ShellAndTubeDesignCalculator(equipment);
    shellAndTubeCalculator.setTemaDesignation(getTemaDesignation());

    TEMAClass temaClassEnum = TEMAClass.R;
    if ("C".equals(temaClass)) {
      temaClassEnum = TEMAClass.C;
    } else if ("B".equals(temaClass)) {
      temaClassEnum = TEMAClass.B;
    }
    shellAndTubeCalculator.setTemaClass(temaClassEnum);

    // Transfer process conditions
    double maxPressure = getMaxOperationPressure();
    if (maxPressure > 0) {
      shellAndTubeCalculator.setShellSidePressure(maxPressure * designPressureMargin);
      shellAndTubeCalculator.setTubeSidePressure(maxPressure * designPressureMargin);
    }
    double maxTemp = getMaxOperationTemperature();
    if (maxTemp > 0) {
      shellAndTubeCalculator.setDesignTemperature(maxTemp - 273.15 + designTemperatureMarginC);
    }

    // Transfer area from sizing results
    if (selectedSizingResult != null && selectedSizingResult.getRequiredArea() > 0) {
      shellAndTubeCalculator.setRequiredArea(selectedSizingResult.getRequiredArea() * areaMargin);
    }

    // Transfer material grades
    shellAndTubeCalculator.setShellMaterialGrade(shellMaterialGrade);
    shellAndTubeCalculator.setTubeMaterialGrade(tubeMaterialGrade);
    shellAndTubeCalculator.setShellJointEfficiency(shellJointEfficiency);

    // Transfer NACE settings
    shellAndTubeCalculator.setSourServiceAssessment(sourServiceAssessment);
    shellAndTubeCalculator.setH2sPartialPressure(h2sPartialPressure);

    // Transfer fluid properties from streams for thermal-hydraulic calculation
    transferFluidProperties(equipment);

    // Transfer fouling resistances
    shellAndTubeCalculator.setFoulingTube(foulingResistanceTubeHC);
    shellAndTubeCalculator.setFoulingShell(foulingResistanceShellHC);

    // Run the full calculation
    shellAndTubeCalculator.calculate();
  }

  /**
   * Extracts fluid properties from the heat exchanger streams and passes them to the ShellAndTubeDesignCalculator for
   * thermal-hydraulic analysis.
   *
   * @param equipment the process equipment
   */
  private void transferFluidProperties(ProcessEquipmentInterface equipment) {
    if (!(equipment instanceof HeatExchanger)) {
      return;
    }

    HeatExchanger hx = (HeatExchanger) equipment;

    // Stream 0 = tube side (process), Stream 1 = shell side (utility)
    try {
      neqsim.process.equipment.stream.StreamInterface tubeStream = hx.getInStream(0);
      if (tubeStream != null && tubeStream.getThermoSystem() != null) {
        neqsim.thermo.system.SystemInterface tubeFluid = tubeStream.getThermoSystem();
        tubeFluid.initProperties();
        double density = tubeFluid.getDensity("kg/m3");
        double viscosity = tubeFluid.getViscosity("kg/msec");
        double cp = tubeFluid.getCp("J/kgK");
        double conductivity = tubeFluid.getThermalConductivity("W/mK");
        double massFlow = tubeFluid.getFlowRate("kg/sec");
        boolean heating = false;
        if (hx.getOutStream(0) != null) {
          heating = hx.getOutStream(0).getTemperature() > tubeStream.getTemperature();
        }
        if (density > 0 && viscosity > 0 && cp > 0 && conductivity > 0 && massFlow > 0) {
          shellAndTubeCalculator.setTubeSideFluidProperties(density, viscosity, cp, conductivity, massFlow, heating);
        }
      }
    } catch (Exception ex) {
      // Fluid property extraction can fail for unconfigured streams
    }

    try {
      neqsim.process.equipment.stream.StreamInterface shellStream = hx.getInStream(1);
      if (shellStream != null && shellStream.getThermoSystem() != null) {
        neqsim.thermo.system.SystemInterface shellFluid = shellStream.getThermoSystem();
        shellFluid.initProperties();
        double density = shellFluid.getDensity("kg/m3");
        double viscosity = shellFluid.getViscosity("kg/msec");
        double cp = shellFluid.getCp("J/kgK");
        double conductivity = shellFluid.getThermalConductivity("W/mK");
        double massFlow = shellFluid.getFlowRate("kg/sec");
        if (density > 0 && viscosity > 0 && cp > 0 && conductivity > 0 && massFlow > 0) {
          shellAndTubeCalculator.setShellSideFluidProperties(density, viscosity, cp, conductivity, massFlow);
        }
      }
    } catch (Exception ex) {
      // Fluid property extraction can fail for unconfigured streams
    }
  }

  /**
   * Gets the ShellAndTubeDesignCalculator for accessing ASME VIII results, MAWP, hydro test, and NACE assessment.
   *
   * @return the calculator, or null if calcDesign has not been called
   */
  public ShellAndTubeDesignCalculator getShellAndTubeCalculator() {
    return shellAndTubeCalculator;
  }

  // ============================================================================
  // Material and NACE Getters/Setters
  // ============================================================================

  /**
   * Gets the shell material grade.
   *
   * @return shell material grade (e.g., "SA-516-70")
   */
  public String getShellMaterialGrade() {
    return shellMaterialGrade;
  }

  /**
   * Sets the shell material grade for property lookup from HeatExchangerTubeMaterials.
   *
   * @param grade material grade
   */
  public void setShellMaterialGrade(String grade) {
    this.shellMaterialGrade = grade;
  }

  /**
   * Gets the tube material grade.
   *
   * @return tube material grade
   */
  public String getTubeMaterialGrade() {
    return tubeMaterialGrade;
  }

  /**
   * Sets the tube material grade for property lookup from HeatExchangerTubeMaterials.
   *
   * @param grade material grade (e.g., "SA-179", "SA-213-TP316")
   */
  public void setTubeMaterialGrade(String grade) {
    this.tubeMaterialGrade = grade;
  }

  /**
   * Gets the H2S partial pressure for sour service determination.
   *
   * @return H2S partial pressure in bar
   */
  public double getH2sPartialPressure() {
    return h2sPartialPressure;
  }

  /**
   * Sets the H2S partial pressure for NACE assessment.
   *
   * @param pressure H2S partial pressure in bar
   */
  public void setH2sPartialPressure(double pressure) {
    this.h2sPartialPressure = pressure;
  }

  /**
   * Gets whether NACE sour service assessment is enabled.
   *
   * @return true if enabled
   */
  public boolean isSourServiceAssessment() {
    return sourServiceAssessment;
  }

  /**
   * Enables or disables NACE MR0175 sour service assessment.
   *
   * @param enabled true to enable
   */
  public void setSourServiceAssessment(boolean enabled) {
    this.sourServiceAssessment = enabled;
  }

  /**
   * Gets the shell joint efficiency per ASME VIII.
   *
   * @return joint efficiency (0.65 to 1.0)
   */
  public double getShellJointEfficiency() {
    return shellJointEfficiency;
  }

  /**
   * Sets the shell joint efficiency per ASME VIII.
   *
   * @param efficiency joint efficiency (0.65 to 1.0)
   */
  public void setShellJointEfficiency(double efficiency) {
    this.shellJointEfficiency = efficiency;
  }

  /**
   * Loads heat exchanger design parameters from the database.
   */
  public void loadProcessDesignParameters() {
    java.util.Map<String, ProcessDesignParameters.Value> parameters = ProcessDesignParameters.load("HeatExchanger",
        getProcessDesignCompanyIdentifier());
    validateProcessDesignParameters(parameters, "DesignPressureMargin", "DesignTemperatureMargin",
        "MinApproachTemperature", "FoulingResistanceShellWater", "FoulingResistanceShellHC",
        "FoulingResistanceTubeWater", "FoulingResistanceTubeHC", "MaxTubeVelocity", "MinTubeVelocity",
        "MaxShellVelocity", "MaxTubeLength", "AreaMargin", "TubeWallThickness");
    this.designPressureMargin = processDesignParameter(parameters, "DesignPressureMargin", this.designPressureMargin,
        1.0);
    this.designTemperatureMarginC = processDesignParameter(parameters, "DesignTemperatureMargin",
        this.designTemperatureMarginC, 1.0);
    this.minApproachTemperatureC = processDesignParameter(parameters, "MinApproachTemperature",
        this.minApproachTemperatureC, 1.0);
    this.foulingResistanceShellWater = processDesignParameter(parameters, "FoulingResistanceShellWater",
        this.foulingResistanceShellWater, 1.0);
    this.foulingResistanceShellHC = processDesignParameter(parameters, "FoulingResistanceShellHC",
        this.foulingResistanceShellHC, 1.0);
    this.foulingResistanceTubeWater = processDesignParameter(parameters, "FoulingResistanceTubeWater",
        this.foulingResistanceTubeWater, 1.0);
    this.foulingResistanceTubeHC = processDesignParameter(parameters, "FoulingResistanceTubeHC",
        this.foulingResistanceTubeHC, 1.0);
    this.maxTubeVelocity = processDesignParameter(parameters, "MaxTubeVelocity", this.maxTubeVelocity, 1.0);
    this.minTubeVelocity = processDesignParameter(parameters, "MinTubeVelocity", this.minTubeVelocity, 1.0);
    this.maxShellVelocity = processDesignParameter(parameters, "MaxShellVelocity", this.maxShellVelocity, 1.0);
    this.maxTubeLengthM = processDesignParameter(parameters, "MaxTubeLength", this.maxTubeLengthM, 1.0);
    this.areaMargin = processDesignParameter(parameters, "AreaMargin", this.areaMargin, 1.0);
    this.tubeWallThicknessMm = processDesignParameter(parameters, "TubeWallThickness", this.tubeWallThicknessMm, 1.0);
  }

  // ============================================================================
  // Validation Methods
  // ============================================================================

  /**
   * Validates that tube side velocity is within acceptable limits.
   *
   * @param actualVelocity actual tube side velocity in m/s
   * @return true if velocity is within acceptable range
   */
  public boolean validateTubeVelocity(double actualVelocity) {
    return actualVelocity >= minTubeVelocity && actualVelocity <= maxTubeVelocity;
  }

  /**
   * Validates that shell side velocity is within acceptable limits.
   *
   * @param actualVelocity actual shell side velocity in m/s
   * @return true if velocity is acceptable
   */
  public boolean validateShellVelocity(double actualVelocity) {
    return actualVelocity <= maxShellVelocity;
  }

  /**
   * Validates that approach temperature meets minimum requirements.
   *
   * @param actualApproach actual approach temperature in Celsius
   * @return true if approach temperature is acceptable
   */
  public boolean validateApproachTemperature(double actualApproach) {
    return actualApproach >= minApproachTemperatureC;
  }

  /**
   * Validates that tube length is within acceptable limits.
   *
   * @param actualLengthM actual tube length in meters
   * @return true if tube length is acceptable
   */
  public boolean validateTubeLength(double actualLengthM) {
    return actualLengthM <= maxTubeLengthM;
  }

  /**
   * Calculates the clean overall heat transfer coefficient (without fouling).
   *
   * @param shellHTC shell side heat transfer coefficient in W/(m²K)
   * @param tubeHTC tube side heat transfer coefficient in W/(m²K)
   * @param wallThicknessMm tube wall thickness in mm
   * @param wallConductivity tube wall thermal conductivity in W/(mK), typically 45 for CS
   * @return clean U-value in W/(m²K)
   */
  public double calculateCleanU(double shellHTC, double tubeHTC, double wallThicknessMm, double wallConductivity) {
    double wallResistance = (wallThicknessMm / 1000.0) / wallConductivity;
    return 1.0 / (1.0 / shellHTC + wallResistance + 1.0 / tubeHTC);
  }

  /**
   * Calculates the fouled overall heat transfer coefficient.
   *
   * @param cleanU clean U-value in W/(m²K)
   * @param shellServiceWater true if shell side is water service
   * @param tubeServiceWater true if tube side is water service
   * @return fouled U-value in W/(m²K)
   */
  public double calculateFouledU(double cleanU, boolean shellServiceWater, boolean tubeServiceWater) {
    double totalFouling = calculateTotalFoulingResistance(shellServiceWater, tubeServiceWater);
    return 1.0 / (1.0 / cleanU + totalFouling);
  }

  /**
   * Performs comprehensive validation of heat exchanger design.
   *
   * @return HeatExchangerValidationResult with status and any issues found
   */
  public HeatExchangerValidationResult validateDesign() {
    HeatExchangerValidationResult result = new HeatExchangerValidationResult();

    // Validate approach temperature
    if (approachTemperature > 0 && !validateApproachTemperature(approachTemperature)) {
      result.addIssue("Approach temperature " + String.format("%.1f", approachTemperature) + " °C below minimum "
          + String.format("%.1f", minApproachTemperatureC) + " °C");
    }

    // Validate tube length if set
    if (tantanLength > 0 && !validateTubeLength(tantanLength)) {
      result.addIssue("Tube length " + String.format("%.1f", tantanLength) + " m exceeds maximum "
          + String.format("%.1f", maxTubeLengthM) + " m");
    }

    // Validate design margins
    if (designPressureMargin < 1.05) {
      result.addIssue(
          "Design pressure margin " + String.format("%.2f", designPressureMargin) + " below recommended 1.05");
    }

    result.setValid(result.getIssues().isEmpty());
    return result;
  }

  /**
   * Inner class to hold validation results.
   */
  public static class HeatExchangerValidationResult {
    private boolean valid = true;
    private java.util.List<String> issues = new java.util.ArrayList<>();

    public boolean isValid() {
      return valid;
    }

    public void setValid(boolean valid) {
      this.valid = valid;
    }

    public java.util.List<String> getIssues() {
      return issues;
    }

    public void addIssue(String issue) {
      issues.add(issue);
    }
  }
}
