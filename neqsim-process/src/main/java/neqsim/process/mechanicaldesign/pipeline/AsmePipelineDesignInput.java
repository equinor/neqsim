package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.mechanicaldesign.designstandards.StandardEdition;
import neqsim.process.mechanicaldesign.designstandards.StandardType;

/**
 * Immutable, explicitly sourced inputs for B31.4/B31.8 straight-pipe screening.
 *
 * <p>
 * No licensed code table is inferred from a location class, facility label or edition. The caller supplies each factor
 * and its source. Missing numerical inputs remain NaN until the kernel reports them as blockers.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class AsmePipelineDesignInput implements Serializable {
  private static final long serialVersionUID = 1000L;

  /**
   * Explicit treatment of manufacturing tolerance in the pressure-wall basis.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum WallBasis {
    NOMINAL_LESS_ALLOWANCE, MINIMUM_LESS_ALLOWANCE
  }

  /**
   * Pressure to which the minimum test multiplier is applied.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum TestPressureBasis {
    DESIGN_PRESSURE, MAXIMUM_OPERATING_PRESSURE
  }

  /**
   * Axial boundary condition of the straight pipe.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum Restraint {
    RESTRAINED, UNRESTRAINED
  }

  /**
   * Explicit plane-stress comparison used for combined stress.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum StressCriterion {
    VON_MISES, TRESCA
  }

  /**
   * Facility identity retained with the supplied design factor.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum Facility {
    LINE_PIPE, ROAD_CROSSING, RAIL_CROSSING, STATION, FABRICATED_ASSEMBLY, BRIDGE, OTHER
  }

  /**
   * Origin of a supplied numerical design value.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum FactorOrigin {
    CODE, COMPANY, PROJECT
  }

  /**
   * Independently supplied factors; none has a silent code-table default.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum FactorType {
    DESIGN_FACTOR, JOINT_FACTOR, TEMPERATURE_FACTOR, LONGITUDINAL_LIMIT, COMBINED_LIMIT, MINIMUM_TEST_RATIO,
    MAXIMUM_TEST_STRESS_FACTOR, TEST_TEMPERATURE_FACTOR, MINIMUM_BEND_RADIUS_RATIO, MAXIMUM_DIAMETER_WALL_RATIO
  }

  /**
   * Explicit project facts which require specialist assessment when present.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public enum ProjectFact {
    SOUR_SERVICE, HYDROGEN_SERVICE, CO2_SERVICE, FAULT_CROSSING, LANDSLIDE_CROSSING, HDD_CROSSING, RIVER_CROSSING,
    AC_INTERFERENCE, PLANNED_CLASS_CHANGE, DECOMPRESSION_LIQUID
  }

  /**
   * One immutable factor with traceable origin and source.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Factor implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double value;
    private final FactorOrigin origin;
    private final String reference;

    /**
     * Creates a factor without claiming that its referenced table has been verified by NeqSim.
     *
     * @param value finite positive factor
     * @param origin code, company or project origin
     * @param reference specific edition/clause or controlled project document
     */
    public Factor(double value, FactorOrigin origin, String reference) {
      if (!Double.isFinite(value) || value <= 0.0 || origin == null) {
        throw new IllegalArgumentException("Factor must be positive, finite and have an origin");
      }
      this.value = value;
      this.origin = origin;
      this.reference = PipelineScreeningCheck.requireText(reference, "factor reference");
    }

    /**
     * Returns supplied numerical value.
     *
     * @return supplied numerical value
     */
    public double getValue() {
      return value;
    }

    /**
     * Returns source category.
     *
     * @return source category
     */
    public FactorOrigin getOrigin() {
      return origin;
    }

    /**
     * Returns controlled factor reference.
     *
     * @return controlled factor reference
     */
    public String getReference() {
      return reference;
    }

    /**
     * Returns factor and its provenance.
     *
     * @return factor and its provenance
     */
    public Map<String, Object> toMap() {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("value", value);
      row.put("origin", origin.name());
      row.put("reference", reference);
      return row;
    }
  }

  private final StandardEdition edition;
  private final String grade;
  private final double outsideDiameterM;
  private final double nominalWallM;
  private final double corrosionAllowanceM;
  private final double fabricationToleranceFraction;
  private final WallBasis wallBasis;
  private final double smysMPa;
  private final double youngsModulusMPa;
  private final double poissonRatio;
  private final double thermalExpansionPerK;
  private final double steelDensityKgM3;
  private final double designPressureMPa;
  private final double operatingPressureMPa;
  private final double testPressureMPa;
  private final TestPressureBasis testPressureBasis;
  private final double installationTemperatureC;
  private final double operatingTemperatureC;
  private final int locationClass;
  private final int classDivision;
  private final Facility facility;
  private final Restraint restraint;
  private final StressCriterion stressCriterion;
  private final double bendRadiusM;
  private final double[] standardWallsM;
  private final String wallCatalogueReference;
  private final Map<FactorType, Factor> factors;
  private final Map<ProjectFact, Boolean> projectFacts;

  /**
   * Takes an independent immutable snapshot of a builder.
   *
   * @param b mutable input builder
   */
  private AsmePipelineDesignInput(Builder b) {
    edition = b.edition;
    grade = b.grade;
    outsideDiameterM = b.outsideDiameterM;
    nominalWallM = b.nominalWallM;
    corrosionAllowanceM = b.corrosionAllowanceM;
    fabricationToleranceFraction = b.fabricationToleranceFraction;
    wallBasis = b.wallBasis;
    smysMPa = b.smysMPa;
    youngsModulusMPa = b.youngsModulusMPa;
    poissonRatio = b.poissonRatio;
    thermalExpansionPerK = b.thermalExpansionPerK;
    steelDensityKgM3 = b.steelDensityKgM3;
    designPressureMPa = b.designPressureMPa;
    operatingPressureMPa = b.operatingPressureMPa;
    testPressureMPa = b.testPressureMPa;
    testPressureBasis = b.testPressureBasis;
    installationTemperatureC = b.installationTemperatureC;
    operatingTemperatureC = b.operatingTemperatureC;
    locationClass = b.locationClass;
    classDivision = b.classDivision;
    facility = b.facility;
    restraint = b.restraint;
    stressCriterion = b.stressCriterion;
    bendRadiusM = b.bendRadiusM;
    standardWallsM = b.standardWallsM.clone();
    wallCatalogueReference = b.wallCatalogueReference;
    factors = Collections.unmodifiableMap(new EnumMap<FactorType, Factor>(b.factors));
    projectFacts = Collections.unmodifiableMap(new EnumMap<ProjectFact, Boolean>(b.projectFacts));
  }

  /**
   * Returns an empty explicit-input builder.
   *
   * @return an empty explicit-input builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Returns exact requested standard edition.
   *
   * @return exact requested standard edition
   */
  public StandardEdition getEdition() {
    return edition;
  }

  /**
   * Returns material grade identifier.
   *
   * @return material grade identifier
   */
  public String getGrade() {
    return grade;
  }

  /**
   * Returns outside diameter in metres.
   *
   * @return outside diameter in metres
   */
  public double getOutsideDiameterM() {
    return outsideDiameterM;
  }

  /**
   * Returns nominal wall in metres.
   *
   * @return nominal wall in metres
   */
  public double getNominalWallM() {
    return nominalWallM;
  }

  /**
   * Returns corrosion allowance in metres.
   *
   * @return corrosion allowance in metres
   */
  public double getCorrosionAllowanceM() {
    return corrosionAllowanceM;
  }

  /**
   * Returns negative wall tolerance as a fraction.
   *
   * @return negative wall tolerance as a fraction
   */
  public double getFabricationToleranceFraction() {
    return fabricationToleranceFraction;
  }

  /**
   * Returns explicit pressure and stress wall convention.
   *
   * @return explicit pressure and stress wall convention
   */
  public WallBasis getWallBasis() {
    return wallBasis;
  }

  /**
   * Returns specified minimum yield strength in MPa.
   *
   * @return specified minimum yield strength in MPa
   */
  public double getSmysMPa() {
    return smysMPa;
  }

  /**
   * Returns elastic modulus in MPa.
   *
   * @return elastic modulus in MPa
   */
  public double getYoungsModulusMPa() {
    return youngsModulusMPa;
  }

  /**
   * Returns Poisson ratio.
   *
   * @return Poisson ratio
   */
  public double getPoissonRatio() {
    return poissonRatio;
  }

  /**
   * Returns linear thermal expansion coefficient in inverse kelvin.
   *
   * @return linear thermal expansion coefficient in inverse kelvin
   */
  public double getThermalExpansionPerK() {
    return thermalExpansionPerK;
  }

  /**
   * Returns steel density in kilograms per cubic metre.
   *
   * @return steel density in kilograms per cubic metre
   */
  public double getSteelDensityKgM3() {
    return steelDensityKgM3;
  }

  /**
   * Returns design pressure differential in MPa.
   *
   * @return design pressure differential in MPa
   */
  public double getDesignPressureMPa() {
    return designPressureMPa;
  }

  /**
   * Returns maximum operating pressure differential in MPa.
   *
   * @return maximum operating pressure differential in MPa
   */
  public double getOperatingPressureMPa() {
    return operatingPressureMPa;
  }

  /**
   * Returns test pressure differential in MPa.
   *
   * @return test pressure differential in MPa
   */
  public double getTestPressureMPa() {
    return testPressureMPa;
  }

  /**
   * Returns declared minimum test pressure basis.
   *
   * @return declared minimum test pressure basis
   */
  public TestPressureBasis getTestPressureBasis() {
    return testPressureBasis;
  }

  /**
   * Returns stress-free installation temperature in degrees Celsius.
   *
   * @return stress-free installation temperature in degrees Celsius
   */
  public double getInstallationTemperatureC() {
    return installationTemperatureC;
  }

  /**
   * Returns operating temperature in degrees Celsius.
   *
   * @return operating temperature in degrees Celsius
   */
  public double getOperatingTemperatureC() {
    return operatingTemperatureC;
  }

  /**
   * Returns route location class, or zero if absent.
   *
   * @return route location class, or zero if absent
   */
  public int getLocationClass() {
    return locationClass;
  }

  /**
   * Returns Class 1 division; zero for classes without divisions.
   *
   * @return Class 1 division; zero for classes without divisions
   */
  public int getClassDivision() {
    return classDivision;
  }

  /**
   * Returns facility selection recorded with supplied factors.
   *
   * @return facility selection recorded with supplied factors
   */
  public Facility getFacility() {
    return facility;
  }

  /**
   * Returns axial boundary condition.
   *
   * @return axial boundary condition
   */
  public Restraint getRestraint() {
    return restraint;
  }

  /**
   * Returns combined-stress criterion.
   *
   * @return combined-stress criterion
   */
  public StressCriterion getStressCriterion() {
    return stressCriterion;
  }

  /**
   * Returns installed bend centreline radius in metres.
   *
   * @return installed bend centreline radius in metres
   */
  public double getBendRadiusM() {
    return bendRadiusM;
  }

  /**
   * Returns independent copy of available wall thicknesses in metres.
   *
   * @return independent copy of available wall thicknesses in metres
   */
  public double[] getStandardWallsM() {
    return standardWallsM.clone();
  }

  /**
   * Returns supplied pipe-size catalogue edition and table reference.
   *
   * @return supplied pipe-size catalogue edition and table reference
   */
  public String getWallCatalogueReference() {
    return wallCatalogueReference;
  }

  /**
   * Returns immutable factor definitions.
   *
   * @return immutable factor definitions
   */
  public Map<FactorType, Factor> getFactors() {
    return factors;
  }

  /**
   * Returns immutable explicitly answered project facts.
   *
   * @return immutable explicitly answered project facts
   */
  public Map<ProjectFact, Boolean> getProjectFacts() {
    return projectFacts;
  }

  /**
   * Gets a required supplied factor after readiness has been checked.
   *
   * @param type factor identifier
   * @return supplied value
   */
  public double factor(FactorType type) {
    Factor factor = factors.get(type);
    if (factor == null) {
      throw new IllegalArgumentException("Missing factor " + type);
    }
    return factor.getValue();
  }

  /**
   * Returns effective wall in metres on the explicitly selected basis.
   *
   * @return effective wall in metres on the explicitly selected basis
   */
  public double getAssessmentWallM() {
    double retained = wallBasis == WallBasis.MINIMUM_LESS_ALLOWANCE ? 1.0 - fabricationToleranceFraction : 1.0;
    return nominalWallM * retained - corrosionAllowanceM;
  }

  /**
   * Finds missing or inconsistent inputs without calculating a success from defaults.
   *
   * @return immutable list of actionable input errors
   */
  public List<String> validationErrors() {
    List<String> errors = new ArrayList<String>();
    if (edition == null || (edition.getStandardType() != StandardType.ASME_B31_4
        && edition.getStandardType() != StandardType.ASME_B31_8)) {
      errors.add("An explicit ASME B31.4 or B31.8 edition is required");
    }
    if (grade == null || grade.trim().isEmpty()) {
      errors.add("A material grade and property basis are required");
    }
    positive(outsideDiameterM, "outsideDiameterM", errors);
    positive(nominalWallM, "nominalWallM", errors);
    nonnegative(corrosionAllowanceM, "corrosionAllowanceM", errors);
    nonnegative(fabricationToleranceFraction, "fabricationToleranceFraction", errors);
    if (fabricationToleranceFraction >= 1.0) {
      errors.add("fabricationToleranceFraction must be below one");
    }
    if (wallBasis == null) {
      errors.add("Explicit nominal/minimum wall basis is required");
    }
    if (2.0 * nominalWallM >= outsideDiameterM || !(getAssessmentWallM() > 0.0)) {
      errors.add("Nominal bore and assessment wall must be positive");
    }
    positive(smysMPa, "smysMPa", errors);
    positive(youngsModulusMPa, "youngsModulusMPa", errors);
    positive(steelDensityKgM3, "steelDensityKgM3", errors);
    positive(thermalExpansionPerK, "thermalExpansionPerK", errors);
    if (!Double.isFinite(poissonRatio) || poissonRatio <= 0.0 || poissonRatio >= 0.5) {
      errors.add("poissonRatio must be between zero and one half");
    }
    positive(designPressureMPa, "designPressureMPa", errors);
    nonnegative(operatingPressureMPa, "operatingPressureMPa", errors);
    positive(testPressureMPa, "testPressureMPa", errors);
    if (operatingPressureMPa > designPressureMPa) {
      errors.add("Operating pressure exceeds design pressure");
    }
    if (testPressureBasis == null) {
      errors.add("Explicit minimum test pressure basis is required");
    }
    if (!Double.isFinite(installationTemperatureC) || !Double.isFinite(operatingTemperatureC)
        || installationTemperatureC <= -273.15 || operatingTemperatureC <= -273.15) {
      errors.add("Installation and operating temperatures must be finite and above absolute zero");
    }
    if (edition != null && edition.getStandardType() == StandardType.ASME_B31_8
        && (locationClass < 1 || locationClass > 4 || (locationClass == 1 && classDivision != 1 && classDivision != 2)
            || (locationClass != 1 && classDivision != 0))) {
      errors.add("B31.8 needs class 1-4 and Class 1 division 1 or 2; other classes use division zero");
    }
    if (facility == null || restraint == null || stressCriterion == null) {
      errors.add("Facility, restraint and stress criterion must be explicit");
    }
    nonnegative(bendRadiusM, "bendRadiusM (zero explicitly means no bend)", errors);
    for (FactorType type : FactorType.values()) {
      Factor factor = factors.get(type);
      if (factor == null) {
        errors.add("Missing factor " + type);
        continue;
      }
      if (type == FactorType.MINIMUM_TEST_RATIO && factor.getValue() < 1.0) {
        errors.add("MINIMUM_TEST_RATIO must be at least one");
      } else if (type != FactorType.MINIMUM_TEST_RATIO && type != FactorType.MINIMUM_BEND_RADIUS_RATIO
          && type != FactorType.MAXIMUM_DIAMETER_WALL_RATIO && factor.getValue() > 1.0) {
        errors.add(type + " must not exceed one in this elastic screening model");
      }
    }
    if (standardWallsM.length == 0 || wallCatalogueReference == null || wallCatalogueReference.trim().isEmpty()) {
      errors.add("Supply available nominal wall thicknesses and their size-table reference");
    }
    for (double wall : standardWallsM) {
      if (!Double.isFinite(wall) || wall <= 0.0 || 2.0 * wall >= outsideDiameterM) {
        errors.add("Every catalogue wall must be finite, positive and leave a positive bore");
        break;
      }
    }
    return Collections.unmodifiableList(errors);
  }

  /**
   * Checks a strictly positive finite input.
   *
   * @param value input value
   * @param field reported field name
   * @param errors result collector
   */
  private static void positive(double value, String field, List<String> errors) {
    if (!Double.isFinite(value) || value <= 0.0) {
      errors.add(field + " must be finite and positive");
    }
  }

  /**
   * Checks a nonnegative finite input.
   *
   * @param value input value
   * @param field reported field name
   * @param errors result collector
   */
  private static void nonnegative(double value, String field, List<String> errors) {
    if (!Double.isFinite(value) || value < 0.0) {
      errors.add(field + " must be finite and nonnegative");
    }
  }

  /**
   * Builder with no implicit numerical design-code defaults.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Builder {
    private StandardEdition edition;
    private String grade = "";
    private double outsideDiameterM = Double.NaN;
    private double nominalWallM = Double.NaN;
    private double corrosionAllowanceM = Double.NaN;
    private double fabricationToleranceFraction = Double.NaN;
    private WallBasis wallBasis;
    private double smysMPa = Double.NaN;
    private double youngsModulusMPa = Double.NaN;
    private double poissonRatio = Double.NaN;
    private double thermalExpansionPerK = Double.NaN;
    private double steelDensityKgM3 = Double.NaN;
    private double designPressureMPa = Double.NaN;
    private double operatingPressureMPa = Double.NaN;
    private double testPressureMPa = Double.NaN;
    private TestPressureBasis testPressureBasis;
    private double installationTemperatureC = Double.NaN;
    private double operatingTemperatureC = Double.NaN;
    private int locationClass;
    private int classDivision;
    private Facility facility;
    private Restraint restraint;
    private StressCriterion stressCriterion;
    private double bendRadiusM = Double.NaN;
    private double[] standardWallsM = new double[0];
    private String wallCatalogueReference = "";
    private final Map<FactorType, Factor> factors = new EnumMap<FactorType, Factor>(FactorType.class);
    private final Map<ProjectFact, Boolean> projectFacts = new EnumMap<ProjectFact, Boolean>(ProjectFact.class);

    /**
     * Sets the explicit standard edition.
     *
     * @param value explicit edition
     * @return this builder
     */
    public Builder edition(StandardEdition value) {
      edition = value;
      return this;
    }

    /**
     * Sets geometry and its wall convention.
     *
     * @param diameterM outside diameter in metres
     * @param wallM nominal wall in metres
     * @param allowanceM corrosion allowance in metres
     * @param toleranceFraction negative wall tolerance
     * @param basis explicit wall convention
     * @return this builder
     */
    public Builder geometry(double diameterM, double wallM, double allowanceM, double toleranceFraction,
        WallBasis basis) {
      outsideDiameterM = diameterM;
      nominalWallM = wallM;
      corrosionAllowanceM = allowanceM;
      fabricationToleranceFraction = toleranceFraction;
      wallBasis = basis;
      return this;
    }

    /**
     * Sets material properties on the recorded project basis.
     *
     * @param name material grade
     * @param smys specified minimum yield strength in MPa
     * @param modulus elastic modulus in MPa
     * @param poisson Poisson ratio
     * @param expansion linear thermal expansion per kelvin
     * @param density steel density in kilograms per cubic metre
     * @return this builder
     */
    public Builder material(String name, double smys, double modulus, double poisson, double expansion,
        double density) {
      grade = name;
      smysMPa = smys;
      youngsModulusMPa = modulus;
      poissonRatio = poisson;
      thermalExpansionPerK = expansion;
      steelDensityKgM3 = density;
      return this;
    }

    /**
     * Sets differential pressure cases and the minimum-test basis.
     *
     * @param design design pressure in MPa
     * @param operating maximum operating pressure in MPa
     * @param test test pressure in MPa
     * @param basis pressure to which the supplied test multiplier applies
     * @return this builder
     */
    public Builder pressures(double design, double operating, double test, TestPressureBasis basis) {
      designPressureMPa = design;
      operatingPressureMPa = operating;
      testPressureMPa = test;
      testPressureBasis = basis;
      return this;
    }

    /**
     * Sets the installation and operating temperatures.
     *
     * @param installation stress-free temperature in Celsius
     * @param operating operating temperature in Celsius
     * @return this builder
     */
    public Builder temperatures(double installation, double operating) {
      installationTemperatureC = installation;
      operatingTemperatureC = operating;
      return this;
    }

    /**
     * Sets the route location and facility category.
     *
     * @param location route class
     * @param division Class 1 division, zero otherwise
     * @param type facility identity
     * @return this builder
     */
    public Builder site(int location, int division, Facility type) {
      locationClass = location;
      classDivision = division;
      facility = type;
      return this;
    }

    /**
     * Selects the axial restraint and equivalent-stress criterion.
     *
     * @param boundary axial restraint
     * @param criterion equivalent-stress criterion
     * @return this builder
     */
    public Builder stress(Restraint boundary, StressCriterion criterion) {
      restraint = boundary;
      stressCriterion = criterion;
      return this;
    }

    /**
     * Declares the installed bend radius, or zero for no bend.
     *
     * @param radiusM installed centreline bend radius in metres
     * @return this builder
     */
    public Builder bendRadiusM(double radiusM) {
      bendRadiusM = radiusM;
      return this;
    }

    /**
     * Records one explicitly sourced numerical factor.
     *
     * @param type required factor
     * @param value supplied factor and source
     * @return this builder
     */
    public Builder factor(FactorType type, Factor value) {
      if (type == null || value == null) {
        throw new IllegalArgumentException("Factor and type are required");
      }
      factors.put(type, value);
      return this;
    }

    /**
     * Records available procurement walls and their catalogue reference.
     *
     * @param wallsM available nominal walls in metres
     * @param reference controlled size table
     * @return this builder
     */
    public Builder standardWalls(double[] wallsM, String reference) {
      standardWallsM = wallsM == null ? new double[0] : wallsM.clone();
      wallCatalogueReference = reference;
      return this;
    }

    /**
     * Records an explicitly answered specialist-referral question.
     *
     * @param fact project fact identifier
     * @param present explicitly present or absent
     * @return this builder
     */
    public Builder projectFact(ProjectFact fact, boolean present) {
      if (fact == null) {
        throw new IllegalArgumentException("Project fact is required");
      }
      projectFacts.put(fact, present);
      return this;
    }

    /**
     * Returns independent input snapshot, including any unresolved readiness gaps.
     *
     * @return independent input snapshot, including any unresolved readiness gaps
     */
    public AsmePipelineDesignInput build() {
      return new AsmePipelineDesignInput(this);
    }
  }
}
