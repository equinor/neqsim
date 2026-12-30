package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import neqsim.process.engineering.calculation.AsmeB318PipelineDesignKernel;
import neqsim.process.engineering.calculation.EngineeringCalculationContext;
import neqsim.process.engineering.calculation.EngineeringCalculationResult;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Facility;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.Factor;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.FactorType;
import neqsim.process.mechanicaldesign.pipeline.AsmePipelineDesignInput.ProjectFact;

/**
 * Route-segmented wall selection using source-labelled class/division/facility design cases.
 *
 * <p>
 * Each supplied case runs through {@link AsmeB318PipelineDesignKernel}. The selected catalogue wall is then reassessed
 * on the same input basis before steel mass is calculated. No factor is inferred from a location class, division or
 * facility name. Missing cases, unavailable catalogue walls and failed numerical checks leave the corresponding mass
 * and total mass undefined.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public final class ClassLocationRouteDesign implements Serializable {
  private static final long serialVersionUID = 1000L;
  private final List<SegmentDesign> segments;
  private final Map<Integer, Double> steelTonnesByClass;
  private final Double totalSteelTonnes;

  /**
   * Captures independently evaluated segment weights.
   *
   * @param rows route segments
   */
  private ClassLocationRouteDesign(List<SegmentDesign> rows) {
    segments = Collections.unmodifiableList(new ArrayList<SegmentDesign>(rows));
    Map<Integer, Double> masses = new LinkedHashMap<Integer, Double>();
    for (int locationClass = 1; locationClass <= 4; locationClass++) {
      masses.put(locationClass, 0.0);
    }
    boolean complete = true;
    double total = 0.0;
    for (SegmentDesign row : rows) {
      Double previous = masses.get(row.locationClass);
      if (row.steelTonnes == null) {
        masses.put(row.locationClass, null);
        complete = false;
      } else {
        if (previous != null) {
          masses.put(row.locationClass, previous + row.steelTonnes);
        }
        total += row.steelTonnes;
      }
    }
    if (!Double.isFinite(total)) {
      throw new IllegalArgumentException("Route steel mass exceeds the finite numeric range");
    }
    steelTonnesByClass = Collections.unmodifiableMap(masses);
    totalSteelTonnes = complete ? Double.valueOf(total) : null;
  }

  /**
   * Selects and assesses walls over exact class and facility intervals.
   *
   * @param study existing or future class-location study
   * @param designCases explicit typed B31.8 cases keyed by their class, division and facility
   * @param facilities nonoverlapping facility intervals; uncovered lengths are LINE_PIPE
   * @return immutable segment receipts and steel tonnage, with missing totals left null
   */
  public static ClassLocationRouteDesign calculate(ClassLocationStudy study, List<AsmePipelineDesignInput> designCases,
      List<FacilitySection> facilities) {
    if (study == null || designCases == null || facilities == null) {
      throw new IllegalArgumentException("Study, explicit design cases and facility sections are required");
    }
    Map<String, AsmePipelineDesignInput> cases = new LinkedHashMap<String, AsmePipelineDesignInput>();
    for (AsmePipelineDesignInput input : designCases) {
      if (input == null) {
        throw new IllegalArgumentException("Design cases must not contain null");
      }
      String key = key(input.getLocationClass(), input.getClassDivision(), input.getFacility());
      if (cases.put(key, input) != null) {
        throw new IllegalArgumentException("Repeated class/division/facility design case: " + key);
      }
    }
    List<FacilitySection> ordered = new ArrayList<FacilitySection>(facilities);
    for (FacilitySection section : ordered) {
      if (section == null || section.fromM < 0.0 || section.toM > study.getRouteLengthM()) {
        throw new IllegalArgumentException("Facility sections must lie within the supplied route");
      }
    }
    Collections.sort(ordered, Comparator.comparingDouble(section -> section.fromM));
    for (int index = 1; index < ordered.size(); index++) {
      if (ordered.get(index).fromM < ordered.get(index - 1).toM) {
        throw new IllegalArgumentException("Overlapping facilities need one explicit combined project design case");
      }
    }
    TreeSet<Double> edges = new TreeSet<Double>();
    for (ClassLocationStudy.Segment segment : study.getSegments()) {
      edges.add(segment.getFromM());
      edges.add(segment.getToM());
    }
    for (FacilitySection section : ordered) {
      edges.add(section.fromM);
      edges.add(section.toM);
    }
    List<Double> stations = new ArrayList<Double>(edges);
    Map<String, Selection> selections = new LinkedHashMap<String, Selection>();
    List<SegmentDesign> rows = new ArrayList<SegmentDesign>();
    int facilityIndex = 0;
    for (int index = 1; index < stations.size(); index++) {
      double from = stations.get(index - 1);
      double to = stations.get(index);
      double middle = from + 0.5 * (to - from);
      while (facilityIndex < ordered.size() && ordered.get(facilityIndex).toM <= middle) {
        facilityIndex++;
      }
      FacilitySection section = facilityIndex < ordered.size() && ordered.get(facilityIndex).fromM <= middle
          ? ordered.get(facilityIndex)
          : null;
      Facility facility = section == null ? Facility.LINE_PIPE : section.facility;
      ClassLocationStudy.Observation location = study.atChainage(middle);
      String key = key(location.getLocationClass(), location.getClassDivision(), facility);
      Selection selection = selections.get(key);
      if (selection == null) {
        selection = select(cases.get(key), key);
        selections.put(key, selection);
      }
      rows.add(new SegmentDesign(from, to, location, facility, section == null ? "LINE_PIPE" : section.id,
          section == null ? "Uncovered route length; explicit LINE_PIPE case required" : section.source, selection));
    }
    return new ClassLocationRouteDesign(rows);
  }

  /**
   * Calculates and reassesses the selected wall through the same typed kernel.
   *
   * @param input explicit case, or null when unavailable
   * @param key stable class/division/facility identifier
   * @return immutable numerical selection evidence
   */
  private static Selection select(AsmePipelineDesignInput input, String key) {
    if (input == null) {
      return new Selection(null, null, "MISSING_DESIGN_CASE");
    }
    AsmeB318PipelineDesignKernel kernel = new AsmeB318PipelineDesignKernel();
    EngineeringCalculationContext context = EngineeringCalculationContext.builder()
        .designCaseId("class-location/" + key).attribute("routeSelection", "EXPLICIT_CLASS_DIVISION_FACILITY_CASE")
        .addEvidenceReference(input.getWallCatalogueReference()).build();
    EngineeringCalculationResult<AsmePipelineAssessment> initial = kernel.calculate(input, context);
    if (initial.getValue() == null) {
      return new Selection(initial, null, "INVALID_DESIGN_CASE");
    }
    Double wall = initial.getValue().getSelectedStandardWallM();
    if (wall == null) {
      return new Selection(initial, null, "NO_SUITABLE_CATALOGUE_WALL");
    }
    EngineeringCalculationResult<AsmePipelineAssessment> selected = kernel.calculate(withWall(input, wall), context);
    if (selected.getValue() == null || !selected.getValue().areAllChecksPassing()) {
      return new Selection(selected, null, "SELECTED_WALL_CHECKS_FAILED");
    }
    return new Selection(selected, wall, "NUMERICAL_SELECTION_REQUIRES_ENGINEERING_REVIEW");
  }

  /**
   * Copies every typed input and changes only the assessed nominal wall.
   *
   * @param input source immutable input
   * @param nominalWall selected nominal wall in m
   * @return independent selected-wall input
   */
  private static AsmePipelineDesignInput withWall(AsmePipelineDesignInput input, double nominalWall) {
    AsmePipelineDesignInput.Builder builder = AsmePipelineDesignInput.builder().edition(input.getEdition())
        .geometry(input.getOutsideDiameterM(), nominalWall, input.getCorrosionAllowanceM(),
            input.getFabricationToleranceFraction(), input.getWallBasis())
        .material(input.getGrade(), input.getSmysMPa(), input.getYoungsModulusMPa(), input.getPoissonRatio(),
            input.getThermalExpansionPerK(), input.getSteelDensityKgM3())
        .pressures(input.getDesignPressureMPa(), input.getOperatingPressureMPa(), input.getTestPressureMPa(),
            input.getTestPressureBasis())
        .temperatures(input.getInstallationTemperatureC(), input.getOperatingTemperatureC())
        .site(input.getLocationClass(), input.getClassDivision(), input.getFacility())
        .stress(input.getRestraint(), input.getStressCriterion()).bendRadiusM(input.getBendRadiusM())
        .standardWalls(input.getStandardWallsM(), input.getWallCatalogueReference());
    for (Map.Entry<FactorType, Factor> factor : input.getFactors().entrySet()) {
      builder.factor(factor.getKey(), factor.getValue());
    }
    for (Map.Entry<ProjectFact, Boolean> fact : input.getProjectFacts().entrySet()) {
      builder.projectFact(fact.getKey(), fact.getValue());
    }
    return builder.build();
  }

  /**
   * Creates a deterministic lookup key without inferring factors.
   *
   * @param locationClass route class
   * @param division Class 1 division or zero otherwise
   * @param facility facility identity
   * @return source-case key
   */
  private static String key(int locationClass, int division, Facility facility) {
    return locationClass + "/" + division + "/" + facility;
  }

  /**
   * Returns immutable segment assessments.
   *
   *
   *
   * @return immutable segment assessments
   */
  public List<SegmentDesign> getSegments() {
    return segments;
  }

  /**
   * Returns complete selected steel tonnage, or null if any segment is unresolved.
   *
   * @return complete selected steel tonnage, or null if any segment is unresolved
   */
  public Double getTotalSteelTonnes() {
    return totalSteelTonnes;
  }

  /**
   * Returns class-specific tonnes; a class with an unresolved segment has a null total.
   *
   * @return class-specific tonnes; a class with an unresolved segment has a null total
   */
  public Map<Integer, Double> getSteelTonnesByClass() {
    return steelTonnesByClass;
  }

  /**
   * Returns exact-length mass accounting, kernel receipts and review state.
   *
   * @return exact-length mass accounting, kernel receipts and review state
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("status",
        totalSteelTonnes == null ? "INCOMPLETE_NUMERICAL_DESIGN" : "NUMERICAL_SELECTION_REQUIRES_ENGINEERING_REVIEW");
    result.put("totalSteelTonnes", totalSteelTonnes);
    result.put("steelTonnesByClass", steelTonnesByClass);
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    result.put("codeTableVerification", "EXTERNAL_REVIEW_REQUIRED");
    result.put("boundaryTreatment",
        "Open segment interiors; exact class boundary points require joint/transition detailing review");
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (SegmentDesign segment : segments) {
      rows.add(segment.toMap());
    }
    result.put("segments", rows);
    return result;
  }

  /**
   * Nonoverlapping route facility interval with a source for its extent and type.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class FacilitySection implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String id;
    private final double fromM;
    private final double toM;
    private final Facility facility;
    private final String source;

    /**
     * Declares a crossing, station, fabricated assembly, bridge or other reviewed facility span.
     *
     * @param id unique/descriptive facility identifier
     * @param fromM start chainage in m
     * @param toM end chainage in m
     * @param facility explicit facility type
     * @param source source of the facility extent and its design-factor applicability
     */
    public FacilitySection(String id, double fromM, double toM, Facility facility, String source) {
      this.id = PipelineScreeningCheck.requireText(id, "facility identifier");
      if (!Double.isFinite(fromM) || !Double.isFinite(toM) || fromM >= toM || facility == null) {
        throw new IllegalArgumentException("Facility needs finite ordered chainages and an explicit type");
      }
      this.fromM = fromM;
      this.toM = toM;
      this.facility = facility;
      this.source = PipelineScreeningCheck.requireText(source, "facility source");
    }
  }

  /**
   * Selected wall and independently calculated steel mass for one route interval.
   *
   * @author NeqSim
   * @version 1.0
   */
  public static final class SegmentDesign implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double fromM;
    private final double toM;
    private final int locationClass;
    private final int classDivision;
    private final Facility facility;
    private final String facilityId;
    private final String facilitySource;
    private final Selection selection;
    private final Double steelTonnes;

    /**
     * Calculates steel from the reassessed selected wall, never from an input trial wall.
     *
     * @param from interval start
     * @param to interval end
     * @param observation classification basis
     * @param facility facility identity
     * @param facilityId facility survey identifier
     * @param source facility extent source
     * @param selection typed kernel result at selected nominal wall
     */
    private SegmentDesign(double from, double to, ClassLocationStudy.Observation observation, Facility facility,
        String facilityId, String source, Selection selection) {
      fromM = from;
      toM = to;
      locationClass = observation.getLocationClass();
      classDivision = observation.getClassDivision();
      this.facility = facility;
      this.facilityId = facilityId;
      facilitySource = source;
      this.selection = selection;
      steelTonnes = selection.nominalWall == null ? null
          : selection.receipt.getValue().getSteelWeightKgM() * (to - from) / 1000.0;
      if (steelTonnes != null && !Double.isFinite(steelTonnes)) {
        throw new IllegalArgumentException("Segment steel mass exceeds the finite numeric range");
      }
    }

    /**
     * Returns interval start in m.
     *
     * @return interval start in m
     */
    public double getFromM() {
      return fromM;
    }

    /**
     * Returns interval end in m.
     *
     * @return interval end in m
     */
    public double getToM() {
      return toM;
    }

    /**
     * Returns selected location class.
     *
     * @return selected location class
     */
    public int getLocationClass() {
      return locationClass;
    }

    /**
     * Returns selected available nominal wall in m, or null for unresolved cases.
     *
     * @return selected available nominal wall in m, or null for unresolved cases
     */
    public Double getSelectedNominalWallM() {
      return selection.nominalWall;
    }

    /**
     * Returns independently computed segment steel mass in tonnes, or null.
     *
     * @return independently computed segment steel mass in tonnes, or null
     */
    public Double getSteelTonnes() {
      return steelTonnes;
    }

    /**
     * Returns full typed calculation receipt including factor provenance, or null when case is absent.
     *
     * @return full typed calculation receipt including factor provenance, or null when case is absent
     */
    public EngineeringCalculationResult<AsmePipelineAssessment> getReceipt() {
      return selection.receipt;
    }

    /**
     * Returns segment geometry, mass and complete numerical evidence.
     *
     * @return segment geometry, mass and complete numerical evidence
     */
    public Map<String, Object> toMap() {
      Map<String, Object> result = new LinkedHashMap<String, Object>();
      result.put("fromM", fromM);
      result.put("toM", toM);
      result.put("lengthM", toM - fromM);
      result.put("locationClass", locationClass);
      result.put("classDivision", classDivision);
      result.put("facility", facility.name());
      result.put("facilityId", facilityId);
      result.put("facilitySource", facilitySource);
      result.put("status", selection.status);
      result.put("selectedNominalWallM", selection.nominalWall);
      result.put("steelTonnes", steelTonnes);
      Map<String, Object> receipt = selection.receipt == null ? null : selection.receipt.toMap();
      if (receipt != null && selection.receipt.getValue() != null) {
        receipt.put("value", selection.receipt.getValue().toMap());
      }
      result.put("receipt", receipt);
      return result;
    }
  }

  /**
   * Immutable per-case selection reused by route intervals without sharing mutable design state.
   *
   * @author NeqSim
   * @version 1.0
   */
  private static final class Selection implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final EngineeringCalculationResult<AsmePipelineAssessment> receipt;
    private final Double nominalWall;
    private final String status;

    /**
     * Captures a kernel outcome.
     *
     * @param receipt kernel evidence, or null when the required case is absent
     * @param nominalWall accepted numerical wall, or null
     * @param status explicit selection outcome
     */
    private Selection(EngineeringCalculationResult<AsmePipelineAssessment> receipt, Double nominalWall, String status) {
      this.receipt = receipt;
      this.nominalWall = nominalWall;
      this.status = status;
    }
  }
}
