package neqsim.process.equipment.subsea;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.util.validation.ValidationResult;

/**
 * Mooring system design for floating offshore structures.
 *
 * <p>
 * Calculates catenary mooring line geometry, tensions, anchor loads, and provides concept-level mooring design per
 * applicable standards. Supports single-line and multi-line configurations with chain, wire rope, and polyester rope
 * segments.
 * </p>
 *
 * <h2>Key Calculations</h2>
 * <ul>
 * <li>Catenary geometry (line profile, touchdown point)</li>
 * <li>Line tensions (fairlead, anchor, maximum)</li>
 * <li>Anchor holding capacity requirements</li>
 * <li>Line weight and length estimation</li>
 * <li>Offset and restoring force characteristics</li>
 * <li>Breaking strength and safety factor checks</li>
 * </ul>
 *
 * <h2>Method and limits</h2>
 *
 * <p>
 * Chain and wire rope are calculated as one catenary at rest. The pull at the fairlead then includes the weight of the
 * hanging line: with a part of the line on the seabed it is {@code T = H + w h}, where {@code H} is the horizontal
 * force, {@code w} the weight in water per metre and {@code h} the height from the seabed to the fairlead. Waves,
 * vessel motion, current on the line, stretch and seabed friction are not included, so the result is a concept check
 * and not a mooring analysis.
 * </p>
 *
 * <p>
 * For polyester and chain-polyester-chain lines the vertical force is an input, see
 * {@link #setDesignVerticalForce(double)}. Their stiffness and offset are controlled by the stretch of the rope, which
 * is not modelled, and are returned as {@code NaN}.
 * </p>
 *
 * <h2>Line Types</h2>
 * <ul>
 * <li><b>Chain</b>: R3, R4, R5 studless chain per DNV-OS-E302</li>
 * <li><b>Wire rope</b>: Six-strand or spiral strand</li>
 * <li><b>Polyester rope</b>: Lightweight synthetic for deep water</li>
 * <li><b>Chain-wire-chain</b>: Combined catenary for deep water</li>
 * </ul>
 *
 * <h2>Design Standards</h2>
 * <ul>
 * <li>DNV-OS-E301 — Position mooring</li>
 * <li>DNV-OS-E302 — Offshore mooring chain</li>
 * <li>API RP 2SK — Design and analysis of stationkeeping systems</li>
 * <li>ABS Guide for Position Mooring Systems</li>
 * </ul>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>{@code
 * MooringSystem ms = new MooringSystem("Mooring Alpha");
 * ms.setWaterDepth(265.0); // m
 * ms.setNumberOfLines(3);
 * ms.setLineType(MooringSystem.LineType.CHAIN);
 * ms.setChainDiameter(0.127); // m (127 mm)
 * ms.setDesignHorizontalForce(2500.0); // kN in the most loaded line
 * ms.setPretensionHorizontalForce(1000.0); // kN in each line before the load
 * ms.setAnchorRadius(1500.0); // m
 * ms.run();
 * double tension = ms.getFairleadTension(); // 3254 kN
 * double safetyFactor = ms.getBreakingStrengthSafetyFactor(); // 4.60
 * double offset = ms.getMaxOffset(); // 30.6 m
 * }</pre>
 *
 * @author esol
 * @version 1.1
 */
public class MooringSystem extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(MooringSystem.class);

  /** Standard gravity [m/s2]. */
  private static final double GRAVITY = 9.81;

  /** Part of the vertical force that may be missing before it is reported, because the line weight is an estimate. */
  private static final double VERTICAL_FORCE_TOLERANCE = 0.01;

  /**
   * Mooring line material types.
   */
  public enum LineType {
    /** Studless R4 chain. */
    CHAIN("Chain"),
    /** Six-strand wire rope. */
    WIRE_ROPE("Wire Rope"),
    /** Polyester synthetic rope. */
    POLYESTER("Polyester"),
    /** Chain-polyester-chain (deep water). */
    CHAIN_POLYESTER_CHAIN("Chain-Polyester-Chain");

    private final String displayName;

    LineType(String displayName) {
      this.displayName = displayName;
    }

    /**
     * Get display name.
     *
     * @return display name string
     */
    public String getDisplayName() {
      return displayName;
    }
  }

  /**
   * Anchor types.
   */
  public enum AnchorType {
    /** Drag embedment anchor. */
    DRAG_EMBEDMENT("Drag Embedment"),
    /** Suction pile anchor. */
    SUCTION_PILE("Suction Pile"),
    /** Driven pile anchor. */
    DRIVEN_PILE("Driven Pile"),
    /** Gravity anchor (concrete/steel). */
    GRAVITY("Gravity");

    private final String displayName;

    AnchorType(String displayName) {
      this.displayName = displayName;
    }

    /**
     * Get display name.
     *
     * @return display name string
     */
    public String getDisplayName() {
      return displayName;
    }
  }

  // --- Input parameters ---

  /** Water depth [m]. */
  private double waterDepth = 265.0;

  /** Number of mooring lines. */
  private int numberOfLines = 3;

  /** Line type. */
  private LineType lineType = LineType.CHAIN_POLYESTER_CHAIN;

  /** Anchor type. */
  private AnchorType anchorType = AnchorType.SUCTION_PILE;

  /** Chain nominal diameter [m]. */
  private double chainDiameter = 0.127; // 127 mm

  /** Chain grade (R3=3, R4=4, R5=5). */
  private int chainGrade = 4;

  /** Polyester rope diameter [m] (for hybrid lines). */
  private double polyesterDiameter = 0.200; // 200mm

  /** Wire rope diameter [m]. */
  private double wireRopeDiameter = 0.127;

  /** Design horizontal force per line at fairlead [kN]. */
  private double designHorizontalForce = 2500.0;

  /** Design vertical force per line at fairlead [kN], used for polyester and hybrid lines only. */
  private double designVerticalForce = 500.0;

  /** Horizontal force in each line before the platform is loaded [kN], or NaN when it is not known. */
  private double pretensionHorizontalForce = Double.NaN;

  /** Anchor radius (horizontal distance fairlead to anchor) [m]. */
  private double anchorRadius = 800.0;

  /** Fairlead depth below waterline [m]. */
  private double fairleadDepth = 15.0;

  /** Seabed soil type for anchor design. */
  private String soilType = "soft clay";

  /** Required safety factor per DNV-OS-E301 (ULS). */
  private double requiredSafetyFactor = 1.80;

  /** Seawater density [kg/m3]. */
  private double seawaterDensity = 1025.0;

  // --- Computed results ---

  /** Total line length per line [m]. */
  private double lineLength = 0.0;

  /** Chain segment length (at seabed end) [m]. */
  private double bottomChainLength = 0.0;

  /** Polyester / wire segment length [m]. */
  private double middleSegmentLength = 0.0;

  /** Top chain segment length [m]. */
  private double topChainLength = 0.0;

  /** Fairlead tension (resultant) per line [kN]. */
  private double fairleadTension = 0.0;

  /** Anchor tension (horizontal at seabed) per line [kN]. */
  private double anchorTension = 0.0;

  /** Maximum line tension [kN]. */
  private double maxLineTension = 0.0;

  /** Line weight in water per unit length [kN/m]. */
  private double lineWeightPerMeter = 0.0;

  /** Minimum breaking load of critical section [kN]. */
  private double minimumBreakingLoad = 0.0;

  /** Safety factor (MBL / max tension). */
  private double safetyFactor = 0.0;

  /** Touchdown length (line lying on seabed) [m]. */
  private double touchdownLength = 0.0;

  /** Catenary angle at fairlead [deg]. */
  private double fairleadAngle = 0.0;

  /** Total mooring system steel weight [tonnes]. */
  private double totalWeight = 0.0;

  /** Estimated mooring system cost [MNOK]. */
  private double estimatedCost = 0.0;

  /** Anchor holding capacity required [kN]. */
  private double requiredAnchorCapacity = 0.0;

  /** Vertical force on the anchor per line [kN]. */
  private double anchorVerticalForce = 0.0;

  /** Whether the vertical force at the fairlead carries the line. */
  private boolean verticalForceSufficient = true;

  /** Horizontal stiffness of the most loaded line at design load [kN/m]. */
  private double lineStiffness = Double.NaN;

  /** Horizontal stiffness of all lines together at design load [kN/m]. */
  private double restoringStiffness = Double.NaN;

  /** Horizontal force on the platform that gives the design force in the most loaded line [kN]. */
  private double designExternalForce = Double.NaN;

  /** Maximum vessel offset [m] (at design load). */
  private double maxOffset = Double.NaN;

  /**
   * Default constructor.
   */
  public MooringSystem() {
    this("MooringSystem");
  }

  /**
   * Construct with name.
   *
   * @param name equipment name
   */
  public MooringSystem(String name) {
    super(name);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if the input can not describe a mooring line, see {@link #validateSetup()}
   */
  @Override
  public void run(UUID id) {
    ValidationResult setup = validateSetup();
    if (!setup.isValid()) {
      StringBuilder message = new StringBuilder("Mooring system '" + getName() + "' can not be calculated.");
      for (ValidationResult.ValidationIssue error : setup.getErrors()) {
        message.append(' ').append(error.getMessage()).append(". ").append(error.getRemediation()).append('.');
      }
      throw new IllegalArgumentException(message.toString());
    }
    calculateLineProperties();
    calculateCatenary();
    calculateBreakingStrength();
    calculateAnchorRequirements();
    calculateRestoringForce();
    estimateCost();
    setCalculationIdentifier(id);
  }

  /** {@inheritDoc} */
  @Override
  public ValidationResult validateSetup() {
    ValidationResult result = new ValidationResult(getName());
    if (lineType == null || anchorType == null) {
      result.addError("type", "Line type and anchor type must be set", "Use setLineType and setAnchorType");
      return result;
    }
    if (numberOfLines < 1) {
      result.addError("numberOfLines", "Number of lines is " + numberOfLines, "Use one line or more");
    }
    requirePositive(result, "designHorizontalForce", designHorizontalForce, "kN");
    requirePositive(result, "anchorRadius", anchorRadius, "m");
    requirePositive(result, "requiredSafetyFactor", requiredSafetyFactor, "-");
    if (!(fairleadDepth >= 0.0) || !(waterDepth > fairleadDepth) || Double.isInfinite(waterDepth)) {
      result.addError("waterDepth",
          "Water depth " + waterDepth + " m must be larger than the fairlead depth " + fairleadDepth + " m",
          "Give both depths in metres below the waterline");
    }
    if (usesChain()) {
      requireDiameter(result, "chainDiameter", chainDiameter);
      if (chainGrade < 3 || chainGrade > 5) {
        result.addError("chainGrade", "Chain grade " + chainGrade + " is not known", "Use 3, 4 or 5");
      }
    }
    if (lineType == LineType.WIRE_ROPE) {
      requireDiameter(result, "wireRopeDiameter", wireRopeDiameter);
    }
    if (lineType == LineType.POLYESTER || lineType == LineType.CHAIN_POLYESTER_CHAIN) {
      requireDiameter(result, "polyesterDiameter", polyesterDiameter);
    }
    if (isCatenaryLine()) {
      // NaN means that no pretension is given, and both comparisons are then false
      if (pretensionHorizontalForce < 0.0 || pretensionHorizontalForce >= designHorizontalForce) {
        result.addError("pretensionHorizontalForce",
            "Horizontal pretension " + pretensionHorizontalForce + " kN must be from 0 to below the design force "
                + designHorizontalForce + " kN",
            "Give the horizontal force in each line before the platform is loaded");
      }
    } else if (!(designVerticalForce >= 0.0) || Double.isInfinite(designVerticalForce)) {
      result.addError("designVerticalForce", "Vertical force is " + designVerticalForce + " kN",
          "Give a vertical force of zero or more");
    }
    return result;
  }

  /**
   * Adds an error when a value is not a positive, finite number.
   *
   * @param result validation result to add to
   * @param field name of the input
   * @param value value to check
   * @param unit unit used in the message
   */
  private static void requirePositive(ValidationResult result, String field, double value, String unit) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      result.addError(field, field + " is " + value + " " + unit, "Use a value above zero");
    }
  }

  /**
   * Adds an error when a diameter is not positive, or so large that it was probably given in millimetres.
   *
   * @param result validation result to add to
   * @param field name of the input
   * @param diameter diameter to check [m]
   */
  private static void requireDiameter(ValidationResult result, String field, double diameter) {
    if (!(diameter > 0.0) || diameter >= 1.0) {
      result.addError(field, field + " is " + diameter + " m", "Give the diameter in metres, for example 0.127");
    }
  }

  /**
   * Checks if the line is one hanging catenary of chain or wire rope.
   *
   * @return true for chain and wire rope
   */
  private boolean isCatenaryLine() {
    return lineType == LineType.CHAIN || lineType == LineType.WIRE_ROPE;
  }

  /**
   * Checks if a part of the line is chain.
   *
   * @return true for chain and chain-polyester-chain
   */
  private boolean usesChain() {
    return lineType == LineType.CHAIN || lineType == LineType.CHAIN_POLYESTER_CHAIN;
  }

  /**
   * Calculate line weight and segment lengths based on line type.
   */
  private void calculateLineProperties() {
    double effectiveDepth = waterDepth - fairleadDepth;

    switch (lineType) {
    case CHAIN:
      // R4 studless chain: weight ~ 21.9 * d^2 kg/m (d in mm)
      double dMm = chainDiameter * 1000.0;
      lineWeightPerMeter = getChainWeightPerMeter(dMm);
      bottomChainLength = 0;
      middleSegmentLength = 0;
      topChainLength = 0;
      // Entire line is chain for pure chain mooring
      break;

    case WIRE_ROPE:
      bottomChainLength = 0;
      middleSegmentLength = 0;
      topChainLength = 0;
      double dWireMm = wireRopeDiameter * 1000.0;
      lineWeightPerMeter = 0.034 * dWireMm * dWireMm / 1000.0; // kN/m approx
      break;

    case POLYESTER:
      bottomChainLength = 0;
      middleSegmentLength = 0;
      topChainLength = 0;
      lineWeightPerMeter = getPolyesterWeightPerMeter();
      break;

    case CHAIN_POLYESTER_CHAIN:
      // Bottom chain + polyester middle + top chain
      double dChainMm = chainDiameter * 1000.0;
      double chainWeight = getChainWeightPerMeter(dChainMm);

      // Bottom chain: ~100-200m on seabed for catenary
      bottomChainLength = 200.0;
      // Top chain: depth + some catenary
      topChainLength = fairleadDepth + 50.0;
      // Middle: polyester covering most of the depth
      middleSegmentLength = effectiveDepth * 1.05; // 5% margin
      lineWeightPerMeter = chainWeight; // Critical section is chain
      break;

    default:
      lineWeightPerMeter = 0.1;
    }
  }

  /**
   * Calculate chain weight in water per meter [kN/m].
   *
   * @param diameterMm chain diameter in mm
   * @return submerged weight per meter in kN/m
   */
  private double getChainWeightPerMeter(double diameterMm) {
    // R4 studless: W_air ~ 21.9 * d^2 kg/m, submerged ~ 0.87 * W_air
    double wSubmerged = getChainMassPerMeter(diameterMm) * 0.87; // buoyancy reduction
    return wSubmerged * GRAVITY; // kN/m
  }

  /**
   * Calculate chain mass in air per meter.
   *
   * @param diameterMm chain diameter in mm
   * @return mass in tonnes/m
   */
  private static double getChainMassPerMeter(double diameterMm) {
    return 21.9 * diameterMm * diameterMm / 1.0e6;
  }

  /**
   * Calculate polyester rope weight in water per meter. The rope is nearly neutral in water.
   *
   * @return submerged weight in kN/m
   */
  private double getPolyesterWeightPerMeter() {
    double diameterMm = polyesterDiameter * 1000.0;
    return 0.005 * diameterMm * diameterMm / 1000.0;
  }

  /**
   * Calculate line geometry, tensions and total weight.
   */
  private void calculateCatenary() {
    if (isCatenaryLine()) {
      calculateHangingLine();
    } else {
      calculateLineWithGivenVerticalForce();
    }
    maxLineTension = fairleadTension; // the line is always most loaded at the top
    totalWeight = calculateMassPerLine() * numberOfLines;
  }

  /**
   * Calculate a chain or wire rope that hangs as a catenary. The vertical force is a result here: it is the weight of
   * the hanging line, plus the uplift on the anchor when no part of the line rests on the seabed.
   */
  private void calculateHangingLine() {
    CatenaryMooringLine line = createCatenaryLine();
    double force = designHorizontalForce;
    double verticalForce = line.getFairleadVerticalForce(force);

    lineLength = line.getLength();
    touchdownLength = line.getSeabedLength(force);
    fairleadTension = Math.hypot(force, verticalForce);
    fairleadAngle = Math.toDegrees(Math.atan2(verticalForce, force));
    anchorVerticalForce = line.getAnchorVerticalForce(force);
    anchorTension = Math.hypot(force, anchorVerticalForce);
    verticalForceSufficient = true;

    if (anchorVerticalForce > 0.0) {
      logger.warn("{}: no part of the line rests on the seabed, and it lifts the anchor with {} kN. "
          + "Use a larger anchor radius, or an anchor that can take uplift.", getName(), anchorVerticalForce);
    }
  }

  /**
   * Create the catenary of the most loaded line at design load.
   *
   * @return catenary with the length that fits the anchor radius
   */
  private CatenaryMooringLine createCatenaryLine() {
    return CatenaryMooringLine.forDesignPoint(lineWeightPerMeter, waterDepth - fairleadDepth, designHorizontalForce,
        anchorRadius);
  }

  /**
   * Calculate a polyester or hybrid line, where the vertical force at the fairlead is an input.
   */
  private void calculateLineWithGivenVerticalForce() {
    double height = waterDepth - fairleadDepth;
    fairleadTension = Math.hypot(designHorizontalForce, designVerticalForce);
    fairleadAngle = Math.toDegrees(Math.atan2(designVerticalForce, designHorizontalForce));

    double balancingVerticalForce;
    if (lineType == LineType.CHAIN_POLYESTER_CHAIN) {
      // Bottom chain takes the first metres above the seabed as a catenary
      double bottomCatenaryDepth = 20.0;
      double chainWeight = getChainWeightPerMeter(chainDiameter * 1000.0);
      double parameter = designHorizontalForce / chainWeight;
      double hangingChain = Math.sqrt(bottomCatenaryDepth * (bottomCatenaryDepth + 2.0 * parameter));

      touchdownLength = Math.max(0, bottomChainLength - hangingChain);
      middleSegmentLength = (height - bottomCatenaryDepth) * 1.02; // 2% stretch
      lineLength = hangingChain + touchdownLength + middleSegmentLength + topChainLength;
      anchorTension = designHorizontalForce;
      anchorVerticalForce = 0.0;
      balancingVerticalForce = (hangingChain + topChainLength) * chainWeight
          + middleSegmentLength * getPolyesterWeightPerMeter();
    } else {
      // Taut leg: the pull follows the straight line to the anchor, and the top also carries half of the weight
      lineLength = Math.hypot(height, anchorRadius);
      touchdownLength = 0;
      anchorTension = fairleadTension;
      anchorVerticalForce = designVerticalForce;
      balancingVerticalForce = designHorizontalForce * height / anchorRadius + 0.5 * lineLength * lineWeightPerMeter;
    }

    verticalForceSufficient = designVerticalForce >= balancingVerticalForce * (1.0 - VERTICAL_FORCE_TOLERANCE);
    if (!verticalForceSufficient) {
      logger.warn("{}: the vertical force {} kN is less than the {} kN that the line needs. The tension is too low; "
          + "use setDesignVerticalForce.", getName(), designVerticalForce, balancingVerticalForce);
    }
  }

  /**
   * Calculate the mass in air of one line. The factors for wire rope (steel core) and polyester are typical catalogue
   * values that follow the square of the diameter.
   *
   * @return mass in tonnes
   */
  private double calculateMassPerLine() {
    double chainMass = getChainMassPerMeter(chainDiameter * 1000.0);
    double wireMass = 3.99 * wireRopeDiameter * wireRopeDiameter;
    double polyesterMass = 0.80 * polyesterDiameter * polyesterDiameter;
    switch (lineType) {
    case WIRE_ROPE:
      return lineLength * wireMass;
    case POLYESTER:
      return lineLength * polyesterMass;
    case CHAIN_POLYESTER_CHAIN:
      return (bottomChainLength + topChainLength) * chainMass + middleSegmentLength * polyesterMass;
    default:
      return lineLength * chainMass;
    }
  }

  /**
   * Calculate minimum breaking load and safety factor.
   */
  private void calculateBreakingStrength() {
    double dMm = chainDiameter * 1000.0;

    switch (lineType) {
    case CHAIN:
    case CHAIN_POLYESTER_CHAIN:
      // MBL for R4 studless chain: MBL = 0.0274 * d^2 * (44 - 0.08*d) kN (d in mm)
      minimumBreakingLoad = 0.0274 * dMm * dMm * (44.0 - 0.08 * dMm);
      if (chainGrade == 3) {
        minimumBreakingLoad *= 0.85;
      } else if (chainGrade == 5) {
        minimumBreakingLoad *= 1.15;
      }
      break;
    case WIRE_ROPE:
      double dWireMm = wireRopeDiameter * 1000.0;
      minimumBreakingLoad = 0.5 * dWireMm * dWireMm; // kN approx for 6-strand
      break;
    case POLYESTER:
      double dPolyMm = polyesterDiameter * 1000.0;
      minimumBreakingLoad = 0.12 * dPolyMm * dPolyMm; // kN approx
      break;
    default:
      minimumBreakingLoad = 10000.0;
    }

    safetyFactor = maxLineTension > 0 ? minimumBreakingLoad / maxLineTension : 0.0;
  }

  /**
   * Calculate anchor holding capacity requirements.
   */
  private void calculateAnchorRequirements() {
    // Required anchor capacity with safety factor
    double anchorDesignFactor = 1.5; // DNV-OS-E301
    requiredAnchorCapacity = anchorTension * anchorDesignFactor;

    // For suction piles: account for vertical component if taut mooring
    // (for chain and wire rope the anchor tension already includes it)
    if (!isCatenaryLine() && anchorType == AnchorType.SUCTION_PILE && touchdownLength <= 0) {
      double verticalAtAnchor = designVerticalForce;
      requiredAnchorCapacity = Math.sqrt(anchorTension * anchorTension + verticalAtAnchor * verticalAtAnchor)
          * anchorDesignFactor;
    }
  }

  /**
   * Calculate stiffness, offset and the outer force that belong to the design force in the most loaded line.
   *
   * <p>
   * The lines are spread evenly around the platform, and the outer force pulls the platform straight away from the
   * anchor of line 1. All lines have the same length and the same horizontal force before the load:
   * </p>
   * <ol>
   * <li>The offset is the distance to anchor 1 at design force minus the distance at pretension.</li>
   * <li>The new distance to each of the other anchors gives the force in that line. A slack line gives zero.</li>
   * <li>The outer force is the sum of the forces along the load direction. The stiffness is its derivative: a line at
   * an angle adds its own stiffness times cos2, and force divided by distance times sin2 because it also turns.</li>
   * </ol>
   *
   * <p>
   * Without a pretension the lines are taken as slack before the load. The offset is then the largest one that is
   * possible for this line length. Lines that are controlled by stretch give {@code NaN}.
   * </p>
   */
  private void calculateRestoringForce() {
    lineStiffness = Double.NaN;
    restoringStiffness = Double.NaN;
    designExternalForce = Double.NaN;
    maxOffset = Double.NaN;
    if (!isCatenaryLine()) {
      return;
    }

    CatenaryMooringLine line = createCatenaryLine();
    double calmForce = Double.isNaN(pretensionHorizontalForce) ? 0.0 : pretensionHorizontalForce;
    double calmDistance = line.getDistance(calmForce);
    maxOffset = anchorRadius - calmDistance;
    lineStiffness = line.getStiffness(designHorizontalForce);

    // Line 1 lies along the x axis, and the platform has moved the distance maxOffset in negative x direction
    restoringStiffness = lineStiffness;
    designExternalForce = designHorizontalForce;
    for (int i = 1; i < numberOfLines; i++) {
      double direction = 2.0 * Math.PI * i / numberOfLines;
      double toAnchorX = calmDistance * Math.cos(direction) + maxOffset;
      double toAnchorY = calmDistance * Math.sin(direction);
      double distance = Math.hypot(toAnchorX, toAnchorY);
      double force = line.getHorizontalForce(distance, designHorizontalForce);
      if (force > 0.0) {
        double cosine = toAnchorX / distance;
        designExternalForce += force * cosine;
        restoringStiffness += line.getStiffness(force) * cosine * cosine
            + force / distance * (1.0 - cosine * cosine);
      }
    }
  }

  /**
   * Estimate mooring system cost.
   */
  private void estimateCost() {
    // Chain cost: ~2000-4000 NOK/m for heavy offshore chain
    double dMm = chainDiameter * 1000.0;
    double chainCostPerM = 0.002 * dMm * dMm + 500.0; // NOK/m simplified

    double lineCost = 0;
    switch (lineType) {
    case CHAIN:
      lineCost = lineLength * chainCostPerM * numberOfLines / 1.0e6; // MNOK
      break;
    case CHAIN_POLYESTER_CHAIN:
      double polyesterCostPerM = 800.0; // NOK/m
      lineCost = ((bottomChainLength + topChainLength) * chainCostPerM + middleSegmentLength * polyesterCostPerM)
          * numberOfLines / 1.0e6;
      break;
    case WIRE_ROPE:
      double wireCostPerM = 1500.0;
      lineCost = lineLength * wireCostPerM * numberOfLines / 1.0e6;
      break;
    case POLYESTER:
      double polyCostPerM = 600.0;
      lineCost = lineLength * polyCostPerM * numberOfLines / 1.0e6;
      break;
    default:
      lineCost = 10.0;
    }

    // Anchor cost
    double anchorCostPerUnit;
    switch (anchorType) {
    case DRAG_EMBEDMENT:
      anchorCostPerUnit = 2.0; // MNOK
      break;
    case SUCTION_PILE:
      anchorCostPerUnit = 5.0; // MNOK
      break;
    case DRIVEN_PILE:
      anchorCostPerUnit = 8.0; // MNOK
      break;
    case GRAVITY:
      anchorCostPerUnit = 3.0; // MNOK
      break;
    default:
      anchorCostPerUnit = 5.0;
    }
    double anchorCost = anchorCostPerUnit * numberOfLines;

    // Installation cost (marine operations)
    double installCost = numberOfLines * 3.0; // ~3 MNOK per line installation

    estimatedCost = lineCost + anchorCost + installCost;
  }

  // ---- Result getters ----

  /**
   * Get total line length per line [m].
   *
   * @return line length in metres
   */
  public double getLineLength() {
    return lineLength;
  }

  /**
   * Get fairlead tension per line [kN].
   *
   * @return fairlead tension in kN
   */
  public double getFairleadTension() {
    return fairleadTension;
  }

  /**
   * Get anchor tension per line [kN].
   *
   * @return anchor tension in kN
   */
  public double getAnchorTension() {
    return anchorTension;
  }

  /**
   * Get maximum line tension [kN].
   *
   * @return max tension in kN
   */
  public double getMaxLineTension() {
    return maxLineTension;
  }

  /**
   * Get minimum breaking load [kN].
   *
   * @return MBL in kN
   */
  public double getMinimumBreakingLoad() {
    return minimumBreakingLoad;
  }

  /**
   * Get breaking strength safety factor.
   *
   * @return safety factor (MBL / max tension)
   */
  public double getBreakingStrengthSafetyFactor() {
    return safetyFactor;
  }

  /**
   * Check if the safety factor meets the required minimum per DNV-OS-E301.
   *
   * @return true if safety factor meets requirement
   */
  public boolean isSafetyFactorAdequate() {
    return safetyFactor >= requiredSafetyFactor;
  }

  /**
   * Get touchdown length [m] (line lying on seabed).
   *
   * @return touchdown length in metres
   */
  public double getTouchdownLength() {
    return touchdownLength;
  }

  /**
   * Get fairlead angle [deg].
   *
   * @return fairlead angle in degrees
   */
  public double getFairleadAngle() {
    return fairleadAngle;
  }

  /**
   * Get total mooring system weight [tonnes].
   *
   * @return total weight in tonnes
   */
  public double getTotalWeight() {
    return totalWeight;
  }

  /**
   * Get estimated mooring system cost [MNOK].
   *
   * @return cost in MNOK
   */
  public double getEstimatedCost() {
    return estimatedCost;
  }

  /**
   * Get required anchor holding capacity [kN].
   *
   * @return required anchor capacity in kN
   */
  public double getRequiredAnchorCapacity() {
    return requiredAnchorCapacity;
  }

  /**
   * Get the vertical force on the anchor per line [kN]. It is zero when a part of the line rests on the seabed.
   *
   * @return uplift on the anchor in kN
   */
  public double getAnchorVerticalForce() {
    return anchorVerticalForce;
  }

  /**
   * Check that the vertical force at the fairlead is large enough to carry the line. It is always true for chain and
   * wire rope, where the vertical force is calculated. For polyester and hybrid lines it is false when
   * {@link #setDesignVerticalForce(double)} is too low, and then the tension is too low and the safety factor too high.
   *
   * @return true if the vertical force carries the line
   */
  public boolean isVerticalForceSufficient() {
    return verticalForceSufficient;
  }

  /**
   * Get the horizontal stiffness of the most loaded line alone at design load [kN/m].
   *
   * @return stiffness of one line in kN/m, or NaN for polyester and hybrid lines
   */
  public double getLineStiffness() {
    return lineStiffness;
  }

  /**
   * Get the horizontal force on the platform that gives the design force in the most loaded line [kN]. The lines on the
   * other side pull back, so it is not the design force times the number of lines.
   *
   * @return outer force in kN, or NaN for polyester and hybrid lines
   */
  public double getDesignExternalForce() {
    return designExternalForce;
  }

  /**
   * Get horizontal restoring stiffness of all lines together at design load [kN/m]. The lines are spread evenly, and
   * the platform moves straight away from one anchor.
   *
   * @return restoring stiffness in kN/m, or NaN for polyester and hybrid lines
   */
  public double getRestoringStiffness() {
    return restoringStiffness;
  }

  /**
   * Get maximum vessel offset at design load [m], measured from the position before the load. Without
   * {@link #setPretensionHorizontalForce(double)} the lines are taken as slack before the load, and this is the upper
   * limit of the offset.
   *
   * @return maximum offset in metres, or NaN for polyester and hybrid lines
   */
  public double getMaxOffset() {
    return maxOffset;
  }

  /**
   * Get line weight in water per unit length [kN/m].
   *
   * @return line weight per meter in kN/m
   */
  public double getLineWeightPerMeter() {
    return lineWeightPerMeter;
  }

  /**
   * Get all design results as a map for JSON reporting.
   *
   * @return map of design results
   */
  public Map<String, Object> getDesignResults() {
    Map<String, Object> results = new LinkedHashMap<String, Object>();
    results.put("lineType", lineType.getDisplayName());
    results.put("anchorType", anchorType.getDisplayName());
    results.put("numberOfLines", numberOfLines);
    results.put("waterDepth_m", waterDepth);
    results.put("chainDiameter_mm", chainDiameter * 1000.0);
    results.put("lineLength_m", Math.round(lineLength));
    results.put("touchdownLength_m", Math.round(touchdownLength));
    results.put("fairleadTension_kN", Math.round(fairleadTension));
    results.put("anchorTension_kN", Math.round(anchorTension));
    results.put("maxLineTension_kN", Math.round(maxLineTension));
    results.put("minimumBreakingLoad_kN", Math.round(minimumBreakingLoad));
    results.put("safetyFactor", Math.round(safetyFactor * 100.0) / 100.0);
    results.put("safetyFactorAdequate", isSafetyFactorAdequate());
    results.put("requiredAnchorCapacity_kN", Math.round(requiredAnchorCapacity));
    results.put("anchorVerticalForce_kN", Math.round(anchorVerticalForce));
    results.put("verticalForceSufficient", verticalForceSufficient);
    results.put("lineStiffness_kN_per_m", roundOrNull(lineStiffness));
    results.put("restoringStiffness_kN_per_m", roundOrNull(restoringStiffness));
    results.put("designExternalForce_kN", roundOrNull(designExternalForce));
    results.put("maxOffset_m", roundOrNull(maxOffset));
    results.put("maxOffsetBasis", getOffsetBasis());
    results.put("totalWeight_tonnes", Math.round(totalWeight));
    results.put("estimatedCost_MNOK", Math.round(estimatedCost));

    if (lineType == LineType.CHAIN_POLYESTER_CHAIN) {
      results.put("bottomChainLength_m", Math.round(bottomChainLength));
      results.put("polyesterLength_m", Math.round(middleSegmentLength));
      results.put("topChainLength_m", Math.round(topChainLength));
    }

    return results;
  }

  /**
   * Rounds a result to one decimal. Math.round changes NaN to zero, which would look like a calculated value.
   *
   * @param value value to round
   * @return rounded value, or null when it is not calculated
   */
  private static Double roundOrNull(double value) {
    return Double.isNaN(value) ? null : Double.valueOf(Math.round(value * 10.0) / 10.0);
  }

  /**
   * Describe what the maximum offset is measured from.
   *
   * @return short text for the design results
   */
  private String getOffsetBasis() {
    if (!isCatenaryLine()) {
      return "not calculated, controlled by the stretch of the rope";
    }
    return Double.isNaN(pretensionHorizontalForce) ? "upper limit, from slack lines" : "from the given pretension";
  }

  /**
   * Get catenary profile as list of (x, z) coordinate pairs, from the fairlead to the anchor. x is horizontal distance
   * from fairlead [m], z is depth below waterline [m]. The part on the seabed, if any, is added with ten extra points.
   * Polyester is a straight line. A hybrid line is drawn as a chain that hangs from the fairlead, which is only a
   * sketch.
   *
   * @param nPoints number of intervals along the hanging part of the line, one or more
   * @return list of double arrays [x, z]
   * @throws IllegalArgumentException if nPoints is less than one
   */
  public List<double[]> getCatenaryProfile(int nPoints) {
    if (nPoints < 1) {
      throw new IllegalArgumentException("nPoints must be one or more, but is " + nPoints);
    }
    List<double[]> profile = new ArrayList<double[]>();
    double height = waterDepth - fairleadDepth;

    if (lineWeightPerMeter <= 0 || designHorizontalForce <= 0 || lineType == LineType.POLYESTER) {
      // Taut mooring — straight line
      for (int i = 0; i <= nPoints; i++) {
        double t = (double) i / nPoints;
        profile.add(new double[] {t * anchorRadius, fairleadDepth + t * height});
      }
      return profile;
    }

    CatenaryMooringLine line = createCatenaryLine();
    double hangingDistance = line.getSuspendedDistance(designHorizontalForce);
    for (int i = 0; i <= nPoints; i++) {
      double x = hangingDistance * i / nPoints;
      double heightAboveSeabed = line.getHeight(hangingDistance - x, designHorizontalForce);
      profile.add(new double[] {x, waterDepth - heightAboveSeabed});
    }

    double seabedLength = line.getSeabedLength(designHorizontalForce);
    if (seabedLength > 0) {
      for (int i = 1; i <= 10; i++) {
        profile.add(new double[] {hangingDistance + seabedLength * i / 10.0, waterDepth});
      }
    }

    return profile;
  }

  // ---- Setters ----

  /**
   * Set water depth [m].
   *
   * @param depth water depth in metres
   */
  public void setWaterDepth(double depth) {
    this.waterDepth = depth;
  }

  /**
   * Set number of mooring lines.
   *
   * @param n number of lines
   */
  public void setNumberOfLines(int n) {
    this.numberOfLines = n;
  }

  /**
   * Set mooring line type.
   *
   * @param type line type
   */
  public void setLineType(LineType type) {
    this.lineType = type;
  }

  /**
   * Set anchor type.
   *
   * @param type anchor type
   */
  public void setAnchorType(AnchorType type) {
    this.anchorType = type;
  }

  /**
   * Set chain nominal diameter [m].
   *
   * @param diameter chain diameter in metres
   */
  public void setChainDiameter(double diameter) {
    this.chainDiameter = diameter;
  }

  /**
   * Set chain grade (3=R3, 4=R4, 5=R5).
   *
   * @param grade chain grade
   */
  public void setChainGrade(int grade) {
    this.chainGrade = grade;
  }

  /**
   * Set polyester rope diameter [m].
   *
   * @param diameter polyester diameter in metres
   */
  public void setPolyesterDiameter(double diameter) {
    this.polyesterDiameter = diameter;
  }

  /**
   * Set wire rope diameter [m].
   *
   * @param diameter wire rope diameter in metres
   */
  public void setWireRopeDiameter(double diameter) {
    this.wireRopeDiameter = diameter;
  }

  /**
   * Set the horizontal force in each line before the platform is loaded [kN]. It is used for the offset, the stiffness
   * and the outer force of chain and wire rope moorings. Without it, or with NaN, the lines are taken as slack before
   * the load, which gives the largest possible offset.
   *
   * @param force horizontal pretension per line in kN, from zero to below the design horizontal force
   */
  public void setPretensionHorizontalForce(double force) {
    this.pretensionHorizontalForce = force;
  }

  /**
   * Set design horizontal force at the fairlead of the most loaded line [kN].
   *
   * @param force horizontal force in kN
   */
  public void setDesignHorizontalForce(double force) {
    this.designHorizontalForce = force;
  }

  /**
   * Set design vertical force per line at fairlead [kN], for polyester and chain-polyester-chain lines. It must be at
   * least the force that carries the line, see {@link #isVerticalForceSufficient()}.
   *
   * <p>
   * It is not used for chain and wire rope, where the vertical force follows from the weight of the hanging line.
   * </p>
   *
   * @param force vertical force in kN
   */
  public void setDesignVerticalForce(double force) {
    this.designVerticalForce = force;
  }

  /**
   * Set anchor radius [m].
   *
   * @param radius anchor radius in metres
   */
  public void setAnchorRadius(double radius) {
    this.anchorRadius = radius;
  }

  /**
   * Set fairlead depth below waterline [m].
   *
   * @param depth fairlead depth in metres
   */
  public void setFairleadDepth(double depth) {
    this.fairleadDepth = depth;
  }

  /**
   * Set seabed soil type.
   *
   * @param type soil type description
   */
  public void setSoilType(String type) {
    this.soilType = type;
  }

  /**
   * Set required safety factor.
   *
   * @param sf required safety factor
   */
  public void setRequiredSafetyFactor(double sf) {
    this.requiredSafetyFactor = sf;
  }

  /**
   * Set seawater density [kg/m3].
   *
   * @param density seawater density in kg/m3
   */
  public void setSeawaterDensity(double density) {
    this.seawaterDensity = density;
  }
}
