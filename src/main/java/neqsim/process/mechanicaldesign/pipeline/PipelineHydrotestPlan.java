package neqsim.process.mechanicaldesign.pipeline;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Minimum-section hydrotest planning on a supplied route/test-head grid.
 *
 * <p>
 * For a constant-density test liquid, {@code p(z) = p0 - rho*g*z}. A span with a linear elevation profile contributes
 * the closed interval {@code [pmin + rho*g*zmax, pmax + rho*g*zmin]} for the reference-elevation pressure. Every span
 * contributes both ends, including its incoming constraint at a wall or grade transition. The longest feasible prefix
 * is optimal on the supplied grid: deleting constraints cannot make a feasible suffix infeasible. This proves greedy
 * optimality without ignoring either side of a joint.
 * </p>
 *
 * <p>
 * Pressures are differential/gauge MPa. Chainage denotes installed pipe length. Intermediate elevation extrema and
 * every change of pipe or test basis must be represented by a boundary. This is a planning screen, not a test
 * procedure, pressure certification or a minimum over arbitrary off-grid head sites.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PipelineHydrotestPlan implements Serializable {
  private static final long serialVersionUID = 1000L;
  private static final double GRAVITY_M_S2 = 9.80665;

  /**
   * One homogeneous pipe span with its own grade and pressure limits.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Span implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String id;
    private final String grade;
    private final double fromM;
    private final double toM;
    private final double fromElevationM;
    private final double toElevationM;
    private final double outsideDiameterM;
    private final double nominalWallM;
    private final double assessmentWallM;
    private final double smysMPa;
    private final double minimumPressureMPa;
    private final double maximumHoopFraction;
    private final String reference;

    /**
     * Creates a traceable span; the hoop fraction includes any test-temperature strength reduction.
     *
     * @param id span identifier
     * @param grade material grade
     * @param fromM start chainage in metres
     * @param toM end chainage in metres
     * @param fromElevationM start elevation in metres
     * @param toElevationM end elevation in metres
     * @param outsideDiameterM outside diameter in metres
     * @param nominalWallM physical nominal wall used for fill volume
     * @param assessmentWallM explicitly selected stress wall in metres
     * @param smysMPa specified minimum yield strength in MPa
     * @param minimumPressureMPa local minimum test pressure on the intended design/MOP basis
     * @param maximumHoopFraction project maximum test stress divided by SMYS, including temperature reduction
     * @param reference source of pipe, pressure basis and factors
     */
    public Span(String id, String grade, double fromM, double toM, double fromElevationM, double toElevationM,
        double outsideDiameterM, double nominalWallM, double assessmentWallM, double smysMPa, double minimumPressureMPa,
        double maximumHoopFraction, String reference) {
      this.id = PipelineScreeningCheck.requireText(id, "span id");
      this.grade = PipelineScreeningCheck.requireText(grade, "grade");
      this.reference = PipelineScreeningCheck.requireText(reference, "span reference");
      finite(fromM, "fromM");
      finite(toM, "toM");
      finite(fromElevationM, "fromElevationM");
      finite(toElevationM, "toElevationM");
      positive(outsideDiameterM, "outsideDiameterM");
      positive(toM - fromM, "span length");
      positive(nominalWallM, "nominalWallM");
      positive(assessmentWallM, "assessmentWallM");
      positive(smysMPa, "smysMPa");
      positive(minimumPressureMPa, "minimumPressureMPa");
      positive(maximumHoopFraction, "maximumHoopFraction");
      if (toM <= fromM || 2.0 * nominalWallM >= outsideDiameterM || assessmentWallM > nominalWallM
          || maximumHoopFraction > 1.0 || Math.abs(toElevationM - fromElevationM) > toM - fromM) {
        throw new IllegalArgumentException(
            "Span must have positive length/bore, consistent wall, elastic stress and feasible elevation");
      }
      this.fromM = fromM;
      this.toM = toM;
      this.fromElevationM = fromElevationM;
      this.toElevationM = toElevationM;
      this.outsideDiameterM = outsideDiameterM;
      this.nominalWallM = nominalWallM;
      this.assessmentWallM = assessmentWallM;
      this.smysMPa = smysMPa;
      this.minimumPressureMPa = minimumPressureMPa;
      this.maximumHoopFraction = maximumHoopFraction;
      finite(getFillVolumeM3(), "span fill volume");
    }

    /**
     * Returns span identifier.
     *
     * @return span identifier
     */
    public String getId() {
      return id;
    }

    /**
     * Returns material grade.
     *
     * @return material grade
     */
    public String getGrade() {
      return grade;
    }

    /**
     * Returns start chainage in metres.
     *
     * @return start chainage in metres
     */
    public double getFromM() {
      return fromM;
    }

    /**
     * Returns end chainage in metres.
     *
     * @return end chainage in metres
     */
    public double getToM() {
      return toM;
    }

    /**
     * Returns start elevation in metres.
     *
     * @return start elevation in metres
     */
    public double getFromElevationM() {
      return fromElevationM;
    }

    /**
     * Returns end elevation in metres.
     *
     * @return end elevation in metres
     */
    public double getToElevationM() {
      return toElevationM;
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
     * Returns physical nominal wall in metres.
     *
     * @return physical nominal wall in metres
     */
    public double getNominalWallM() {
      return nominalWallM;
    }

    /**
     * Returns selected test stress wall in metres.
     *
     * @return selected test stress wall in metres
     */
    public double getAssessmentWallM() {
      return assessmentWallM;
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
     * Returns local required minimum gauge pressure in MPa.
     *
     * @return local required minimum gauge pressure in MPa
     */
    public double getMinimumPressureMPa() {
      return minimumPressureMPa;
    }

    /**
     * Returns supplied maximum hoop stress fraction of SMYS.
     *
     * @return supplied maximum hoop stress fraction of SMYS
     */
    public double getMaximumHoopFraction() {
      return maximumHoopFraction;
    }

    /**
     * Returns local maximum gauge pressure in MPa.
     *
     * @return local maximum gauge pressure in MPa
     */
    public double getMaximumPressureMPa() {
      return 2.0 * assessmentWallM * smysMPa * maximumHoopFraction / outsideDiameterM;
    }

    /**
     * Returns nominal fill volume in cubic metres.
     *
     * @return nominal fill volume in cubic metres
     */
    public double getFillVolumeM3() {
      double bore = outsideDiameterM - 2.0 * nominalWallM;
      return (Math.PI / 4.0) * bore * bore * (toM - fromM);
    }

    /**
     * Returns recorded pressure and material basis.
     *
     * @return recorded pressure and material basis
     */
    public String getReference() {
      return reference;
    }
  }

  /**
   * One endpoint retains the pipe-specific stress even at a shared joint.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Endpoint implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final String spanId;
    private final String grade;
    private final double chainageM;
    private final double elevationM;
    private final double pressureMPa;
    private final double minimumPressureMPa;
    private final double maximumPressureMPa;
    private final double hoopFractionSmys;
    private final String reference;

    /**
     * Captures one material-specific endpoint constraint.
     *
     * @param span owning span
     * @param chainage endpoint chainage
     * @param elevation endpoint elevation
     * @param pressure local gauge pressure in MPa
     */
    private Endpoint(Span span, double chainage, double elevation, double pressure) {
      spanId = span.id;
      grade = span.grade;
      chainageM = chainage;
      elevationM = elevation;
      pressureMPa = pressure;
      minimumPressureMPa = span.minimumPressureMPa;
      maximumPressureMPa = span.getMaximumPressureMPa();
      hoopFractionSmys = pressure * span.outsideDiameterM / (2.0 * span.assessmentWallM * span.smysMPa);
      reference = span.reference;
    }

    /**
     * Returns owning span identity.
     *
     * @return owning span identity
     */
    public String getSpanId() {
      return spanId;
    }

    /**
     * Returns chainage in metres.
     *
     * @return chainage in metres
     */
    public double getChainageM() {
      return chainageM;
    }

    /**
     * Returns elevation in metres.
     *
     * @return elevation in metres
     */
    public double getElevationM() {
      return elevationM;
    }

    /**
     * Returns gauge pressure in MPa.
     *
     * @return gauge pressure in MPa
     */
    public double getPressureMPa() {
      return pressureMPa;
    }

    /**
     * Returns local required minimum gauge pressure in MPa.
     *
     * @return local required minimum gauge pressure in MPa
     */
    public double getMinimumPressureMPa() {
      return minimumPressureMPa;
    }

    /**
     * Returns local allowable maximum gauge pressure in MPa.
     *
     * @return local allowable maximum gauge pressure in MPa
     */
    public double getMaximumPressureMPa() {
      return maximumPressureMPa;
    }

    /**
     * Returns hoop stress divided by this span's SMYS.
     *
     * @return hoop stress divided by this span's SMYS
     */
    public double getHoopFractionSmys() {
      return hoopFractionSmys;
    }

    /**
     * Returns endpoint including grade/source for independent verification.
     *
     * @return endpoint including grade/source for independent verification
     */
    public Map<String, Object> toMap() {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("spanId", spanId);
      row.put("grade", grade);
      row.put("chainageM", chainageM);
      row.put("elevationM", elevationM);
      row.put("pressureMPa", pressureMPa);
      row.put("minimumPressureMPa", minimumPressureMPa);
      row.put("maximumPressureMPa", maximumPressureMPa);
      row.put("hoopFractionSmys", hoopFractionSmys);
      row.put("reference", reference);
      return row;
    }
  }

  /**
   * A maximal feasible test section on the supplied candidate-head grid.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class Section implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final int firstSpan;
    private final int endSpanExclusive;
    private final double fromM;
    private final double toM;
    private final double minimumPumpPressureMPa;
    private final double maximumPumpPressureMPa;
    private final double minimumElevationM;
    private final double maximumElevationM;
    private final double fillVolumeM3;
    private final double peakHoopFractionSmys;
    private final List<Endpoint> endpoints;

    /**
     * Captures a maximal feasible test section.
     *
     * @param spans complete route
     * @param first first included span
     * @param end exclusive end span
     * @param low minimum reference-elevation pressure
     * @param high maximum reference-elevation pressure
     * @param headPerM liquid pressure gradient in MPa per metre
     */
    private Section(List<Span> spans, int first, int end, double low, double high, double headPerM) {
      firstSpan = first;
      endSpanExclusive = end;
      fromM = spans.get(first).fromM;
      toM = spans.get(end - 1).toM;
      double elevation = spans.get(first).fromElevationM;
      minimumPumpPressureMPa = low - headPerM * elevation;
      maximumPumpPressureMPa = high - headPerM * elevation;
      double zmin = Double.POSITIVE_INFINITY, zmax = Double.NEGATIVE_INFINITY, volume = 0.0, peak = 0.0;
      List<Endpoint> rows = new ArrayList<Endpoint>();
      for (int i = first; i < end; i++) {
        Span span = spans.get(i);
        rows.add(new Endpoint(span, span.fromM, span.fromElevationM, low - headPerM * span.fromElevationM));
        rows.add(new Endpoint(span, span.toM, span.toElevationM, low - headPerM * span.toElevationM));
        zmin = Math.min(zmin, Math.min(span.fromElevationM, span.toElevationM));
        zmax = Math.max(zmax, Math.max(span.fromElevationM, span.toElevationM));
        volume += span.getFillVolumeM3();
      }
      for (Endpoint row : rows) {
        peak = Math.max(peak, row.hoopFractionSmys);
      }
      finite(volume, "section fill volume");
      minimumElevationM = zmin;
      maximumElevationM = zmax;
      fillVolumeM3 = volume;
      peakHoopFractionSmys = peak;
      endpoints = Collections.unmodifiableList(rows);
    }

    /**
     * Returns first span index.
     *
     * @return first span index
     */
    public int getFirstSpan() {
      return firstSpan;
    }

    /**
     * Returns exclusive ending span index.
     *
     * @return exclusive ending span index
     */
    public int getEndSpanExclusive() {
      return endSpanExclusive;
    }

    /**
     * Returns start chainage in metres.
     *
     * @return start chainage in metres
     */
    public double getFromM() {
      return fromM;
    }

    /**
     * Returns end chainage in metres.
     *
     * @return end chainage in metres
     */
    public double getToM() {
      return toM;
    }

    /**
     * Returns minimum pump gauge pressure at the first endpoint, in MPa.
     *
     * @return minimum pump gauge pressure at the first endpoint, in MPa
     */
    public double getMinimumPumpPressureMPa() {
      return minimumPumpPressureMPa;
    }

    /**
     * Returns maximum pump gauge pressure at the first endpoint, in MPa.
     *
     * @return maximum pump gauge pressure at the first endpoint, in MPa
     */
    public double getMaximumPumpPressureMPa() {
      return maximumPumpPressureMPa;
    }

    /**
     * Returns available pump-pressure window in MPa.
     *
     * @return available pump-pressure window in MPa
     */
    public double getPressureMarginMPa() {
      return maximumPumpPressureMPa - minimumPumpPressureMPa;
    }

    /**
     * Returns section fill volume in cubic metres.
     *
     * @return section fill volume in cubic metres
     */
    public double getFillVolumeM3() {
      return fillVolumeM3;
    }

    /**
     * Returns highest hoop-stress fraction using each span's own grade.
     *
     * @return highest hoop-stress fraction using each span's own grade
     */
    public double getPeakHoopFractionSmys() {
      return peakHoopFractionSmys;
    }

    /**
     * Returns lowest endpoint elevation in metres.
     *
     * @return lowest endpoint elevation in metres
     */
    public double getMinimumElevationM() {
      return minimumElevationM;
    }

    /**
     * Returns highest endpoint elevation in metres.
     *
     * @return highest endpoint elevation in metres
     */
    public double getMaximumElevationM() {
      return maximumElevationM;
    }

    /**
     * Returns both endpoints of every included span, including duplicate joint locations.
     *
     * @return both endpoints of every included span, including duplicate joint locations
     */
    public List<Endpoint> getEndpoints() {
      return endpoints;
    }

    /**
     * Returns section summary and independently checkable endpoint rows.
     *
     * @return section summary and independently checkable endpoint rows
     */
    public Map<String, Object> toMap() {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("firstSpan", firstSpan);
      row.put("endSpanExclusive", endSpanExclusive);
      row.put("fromM", fromM);
      row.put("toM", toM);
      row.put("minimumPumpPressureMPa", minimumPumpPressureMPa);
      row.put("maximumPumpPressureMPa", maximumPumpPressureMPa);
      row.put("pressureMarginMPa", getPressureMarginMPa());
      row.put("minimumElevationM", minimumElevationM);
      row.put("maximumElevationM", maximumElevationM);
      row.put("fillVolumeM3", fillVolumeM3);
      row.put("peakHoopFractionSmys", peakHoopFractionSmys);
      double highPressure = Double.POSITIVE_INFINITY, lowPressure = Double.NEGATIVE_INFINITY;
      double highStress = 0.0, lowStress = 0.0;
      for (Endpoint endpoint : endpoints) {
        highPressure = Math.min(highPressure, endpoint.pressureMPa);
        lowPressure = Math.max(lowPressure, endpoint.pressureMPa);
        if (endpoint.elevationM == maximumElevationM) {
          highStress = Math.max(highStress, endpoint.hoopFractionSmys);
        }
        if (endpoint.elevationM == minimumElevationM) {
          lowStress = Math.max(lowStress, endpoint.hoopFractionSmys);
        }
      }
      row.put("highPointPressureMPa", highPressure);
      row.put("lowPointPressureMPa", lowPressure);
      row.put("highPointMaximumHoopFractionSmys", highStress);
      row.put("lowPointMaximumHoopFractionSmys", lowStress);
      List<Map<String, Object>> ends = new ArrayList<Map<String, Object>>();
      for (Endpoint endpoint : endpoints) {
        ends.add(endpoint.toMap());
      }
      row.put("endpoints", ends);
      return row;
    }
  }

  /**
   * Linear elastic liquid/pipe volume response for one span during a sealed hold.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class ThermalBasis implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double liquidExpansionPerK;
    private final double liquidCompressibilityPerPa;
    private final double youngsModulusPa;
    private final double poissonRatio;
    private final double steelExpansionPerK;
    private final boolean axiallyRestrained;
    private final String reference;

    /**
     * Creates properties on one consistent physical-volume basis.
     *
     * @param liquidExpansionPerK liquid volumetric expansion per kelvin (may be negative)
     * @param liquidCompressibilityPerPa liquid isothermal compressibility per pascal
     * @param youngsModulusPa steel modulus in pascals
     * @param poissonRatio Poisson ratio
     * @param steelExpansionPerK linear steel expansion per kelvin
     * @param axiallyRestrained whether axial strain is zero; otherwise the pipe has free closed ends
     * @param reference traceable liquid/property and material basis
     */
    public ThermalBasis(double liquidExpansionPerK, double liquidCompressibilityPerPa, double youngsModulusPa,
        double poissonRatio, double steelExpansionPerK, boolean axiallyRestrained, String reference) {
      finite(liquidExpansionPerK, "liquidExpansionPerK");
      positive(liquidCompressibilityPerPa, "liquidCompressibilityPerPa");
      positive(youngsModulusPa, "youngsModulusPa");
      positive(steelExpansionPerK, "steelExpansionPerK");
      finite(poissonRatio, "poissonRatio");
      if (poissonRatio < 0.0 || poissonRatio >= 0.5) {
        throw new IllegalArgumentException("Poisson ratio must be in [0,0.5)");
      }
      this.liquidExpansionPerK = liquidExpansionPerK;
      this.liquidCompressibilityPerPa = liquidCompressibilityPerPa;
      this.youngsModulusPa = youngsModulusPa;
      this.poissonRatio = poissonRatio;
      this.steelExpansionPerK = steelExpansionPerK;
      this.axiallyRestrained = axiallyRestrained;
      this.reference = PipelineScreeningCheck.requireText(reference, "thermal reference");
    }

    /**
     * Derives consistent physical-density derivatives from private copies of a NeqSim liquid.
     *
     * <p>
     * Central differences of log density give {@code beta = -d(log rho)/dT} and {@code kappa = d(log rho)/dP}. Both use
     * the same initialized physical-property density, including its selected volume correction. No EOS-volume
     * derivative is mixed with a separately translated volume. The caller's fluid is unchanged.
     * </p>
     *
     * @param liquid test liquid at the local absolute pressure and temperature
     * @param youngsModulusPa steel modulus in pascals
     * @param poissonRatio steel Poisson ratio
     * @param steelExpansionPerK linear steel expansion per kelvin
     * @param axiallyRestrained whether axial strain is zero
     * @param reference fluid characterization and steel-property source
     * @return immutable liquid/material derivative basis
     */
    public static ThermalBasis fromLiquid(SystemInterface liquid, double youngsModulusPa, double poissonRatio,
        double steelExpansionPerK, boolean axiallyRestrained, String reference) {
      if (liquid == null) {
        throw new IllegalArgumentException("A defined liquid fluid is required");
      }
      if (liquid.isForcePhaseTypes()) {
        throw new IllegalArgumentException("Equilibrium liquid properties cannot use forced phase types");
      }
      reference = PipelineScreeningCheck.requireText(reference, "fluid and material reference");
      SystemInterface state = liquid.clone();
      double temperature = state.getTemperature();
      double pressurePa = state.getPressure("Pa");
      positive(temperature, "liquid temperature");
      positive(pressurePa, "liquid absolute pressure");
      liquidDensity(state, temperature, pressurePa);
      double temperatureStep = Math.min(0.01, 0.01 * temperature);
      double pressureStep = Math.min(0.1 * pressurePa, Math.max(1.0, 1.0e-4 * pressurePa));
      double beta = (Math.log(liquidDensity(state, temperature - temperatureStep, pressurePa))
          - Math.log(liquidDensity(state, temperature + temperatureStep, pressurePa))) / (2.0 * temperatureStep);
      double kappa = (Math.log(liquidDensity(state, temperature, pressurePa + pressureStep))
          - Math.log(liquidDensity(state, temperature, pressurePa - pressureStep))) / (2.0 * pressureStep);
      return new ThermalBasis(beta, kappa, youngsModulusPa, poissonRatio, steelExpansionPerK, axiallyRestrained,
          reference + "; NeqSim physical-density central derivatives at " + temperature + " K and " + pressurePa
              + " Pa absolute");
    }

    /**
     * Flashes a private perturbed state and rejects gas, solids and multiphase hold conditions.
     *
     * @param fluid unchanged reference fluid
     * @param temperatureK trial temperature in kelvin
     * @param pressurePa trial absolute pressure in pascals
     * @return consistent physical density in kilograms per cubic metre
     */
    private static double liquidDensity(SystemInterface fluid, double temperatureK, double pressurePa) {
      SystemInterface trial = fluid.clone();
      trial.setTemperature(temperatureK);
      trial.setPressure(pressurePa, "Pa");
      trial.setMultiPhaseCheck(true);
      new ThermodynamicOperations(trial).TPflash();
      trial.initProperties();
      PhaseType type = trial.getPhase(0).getType();
      if (trial.getNumberOfPhases() != 1
          || (type != PhaseType.LIQUID && type != PhaseType.OIL && type != PhaseType.AQUEOUS)) {
        throw new IllegalArgumentException("Sealed-liquid response requires one liquid phase at all derivative states");
      }
      double density = trial.getDensity("kg/m3");
      positive(density, "physical liquid density");
      return density;
    }

    /**
     * Returns liquid volumetric expansion per kelvin.
     *
     * @return liquid volumetric expansion per kelvin
     */
    public double getLiquidExpansionPerK() {
      return liquidExpansionPerK;
    }

    /**
     * Returns liquid isothermal compressibility per pascal.
     *
     * @return liquid isothermal compressibility per pascal
     */
    public double getLiquidCompressibilityPerPa() {
      return liquidCompressibilityPerPa;
    }
  }

  /**
   * Signed sealed-section pressure response including a remaining test-pressure window.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class ThermalResponse implements Serializable {
    private static final long serialVersionUID = 1000L;
    private final double pressureRiseMPaPerK;
    private final double finalPumpPressureMPa;
    private final double minimumAllowedMPa;
    private final double maximumAllowedMPa;
    private final List<String> references;

    /**
     * Captures the signed pressure response and remaining pressure window.
     *
     * @param slope pressure response per kelvin
     * @param finalPressure predicted final gauge pressure
     * @param section selected section
     * @param sources property sources
     */
    private ThermalResponse(double slope, double finalPressure, Section section, List<String> sources) {
      pressureRiseMPaPerK = slope;
      finalPumpPressureMPa = finalPressure;
      minimumAllowedMPa = section.minimumPumpPressureMPa;
      maximumAllowedMPa = section.maximumPumpPressureMPa;
      references = Collections.unmodifiableList(new ArrayList<String>(sources));
    }

    /**
     * Returns pressure response in MPa per kelvin.
     *
     * @return pressure response in MPa per kelvin
     */
    public double getPressureRiseMPaPerK() {
      return pressureRiseMPaPerK;
    }

    /**
     * Returns predicted final pressure at the test head in MPa.
     *
     * @return predicted final pressure at the test head in MPa
     */
    public double getFinalPumpPressureMPa() {
      return finalPumpPressureMPa;
    }

    /**
     * Returns whether the predicted pressure stays within the initial section window.
     *
     * @return whether the predicted pressure stays within the initial section window
     */
    public boolean isWithinTestWindow() {
      return finalPumpPressureMPa >= minimumAllowedMPa && finalPumpPressureMPa <= maximumAllowedMPa;
    }

    /**
     * Returns thermal result with its approximation boundary.
     *
     * @return thermal result with its approximation boundary
     */
    public Map<String, Object> toMap() {
      Map<String, Object> row = new LinkedHashMap<String, Object>();
      row.put("pressureRiseMPaPerK", pressureRiseMPaPerK);
      row.put("finalPumpPressureMPa", finalPumpPressureMPa);
      row.put("minimumAllowedMPa", minimumAllowedMPa);
      row.put("maximumAllowedMPa", maximumAllowedMPa);
      row.put("withinTestWindow", isWithinTestWindow());
      row.put("references", references);
      row.put("status", "CALCULATED_REVIEW_REQUIRED");
      row.put("engineeringApprovalRequired", Boolean.TRUE);
      row.put("applicability",
          "Uniform small temperature change; fully liquid sealed elastic pipe; fixed initial hydrostatic gradient; no gas pockets, phase change or relief response");
      return row;
    }
  }

  private final double liquidDensityKgM3;
  private final List<Span> spans;
  private final List<Section> sections;
  private final double totalFillVolumeM3;

  /**
   * Captures the planned route and section partition.
   *
   * @param density test liquid density
   * @param spans immutable route
   * @param sections completed partition
   */
  private PipelineHydrotestPlan(double density, List<Span> spans, List<Section> sections) {
    liquidDensityKgM3 = density;
    this.spans = Collections.unmodifiableList(new ArrayList<Span>(spans));
    this.sections = Collections.unmodifiableList(new ArrayList<Section>(sections));
    double volume = 0.0;
    for (Section section : sections) {
      volume += section.fillVolumeM3;
    }
    finite(volume, "route fill volume");
    totalFillVolumeM3 = volume;
  }

  /**
   * Finds the minimum number of contiguous sections on the supplied boundary grid in linear time.
   *
   * @param route ordered homogeneous spans with all extrema and basis changes represented
   * @param liquidDensityKgM3 constant test-fluid density in kilograms per cubic metre
   * @return immutable plan with both sides of every transition retained
   */
  public static PipelineHydrotestPlan calculate(List<Span> route, double liquidDensityKgM3) {
    positive(liquidDensityKgM3, "liquidDensityKgM3");
    if (route == null || route.isEmpty()) {
      throw new IllegalArgumentException("At least one route span is required");
    }
    List<Span> spans = new ArrayList<Span>(route);
    double gradient = liquidDensityKgM3 * GRAVITY_M_S2 / 1.0e6;
    List<Section> sections = new ArrayList<Section>();
    int first = 0;
    double low = Double.NEGATIVE_INFINITY, high = Double.POSITIVE_INFINITY;
    for (int i = 0; i < spans.size(); i++) {
      Span span = spans.get(i);
      if (span == null) {
        throw new IllegalArgumentException("Route cannot contain a null span");
      }
      if (i > 0 && (span.fromM != spans.get(i - 1).toM || span.fromElevationM != spans.get(i - 1).toElevationM)) {
        throw new IllegalArgumentException("Route must be contiguous in chainage and elevation at span " + span.id);
      }
      double nextLow = span.minimumPressureMPa + gradient * Math.max(span.fromElevationM, span.toElevationM);
      double nextHigh = span.getMaximumPressureMPa() + gradient * Math.min(span.fromElevationM, span.toElevationM);
      if (!Double.isFinite(nextLow) || !Double.isFinite(nextHigh) || nextLow > nextHigh) {
        throw new IllegalArgumentException(
            "Span " + span.id + " has no feasible pressure window; revise wall/basis or add candidate head stations");
      }
      if (nextLow > high || nextHigh < low) {
        sections.add(new Section(spans, first, i, low, high, gradient));
        first = i;
        low = nextLow;
        high = nextHigh;
      } else {
        low = Math.max(low, nextLow);
        high = Math.min(high, nextHigh);
      }
    }
    sections.add(new Section(spans, first, spans.size(), low, high, gradient));
    return new PipelineHydrotestPlan(liquidDensityKgM3, spans, sections);
  }

  /**
   * Returns immutable optimal section partition on the supplied grid.
   *
   * @return immutable optimal section partition on the supplied grid
   */
  public List<Section> getSections() {
    return sections;
  }

  /**
   * Returns immutable homogeneous route spans.
   *
   * @return immutable homogeneous route spans
   */
  public List<Span> getSpans() {
    return spans;
  }

  /**
   * Returns minimum section count on the declared grid.
   *
   * @return minimum section count on the declared grid
   */
  public int getMinimumSectionCount() {
    return sections.size();
  }

  /**
   * Returns total nominal test-fluid fill volume in cubic metres.
   *
   * @return total nominal test-fluid fill volume in cubic metres
   */
  public double getFillVolumeM3() {
    return totalFillVolumeM3;
  }

  /**
   * Calculates nominal steel quantity for a stock-wall/section-count comparison.
   *
   * @param steelDensityKgM3 explicit steel density in kilograms per cubic metre
   * @return nominal steel mass in kilograms
   */
  public double getSteelMassKg(double steelDensityKgM3) {
    positive(steelDensityKgM3, "steelDensityKgM3");
    double mass = 0.0;
    for (Span span : spans) {
      mass += Math.PI * span.nominalWallM * (span.outsideDiameterM - span.nominalWallM) * (span.toM - span.fromM)
          * steelDensityKgM3;
    }
    finite(mass, "calculated steel mass");
    return mass;
  }

  /**
   * Calculates the first-order sealed-liquid pressure response from volume compatibility.
   *
   * <p>
   * {@code dP/dT = sum[V(betaLiquid-betaPipe)] / sum[V(kappaLiquid+compliancePipe)]}. Thin-wall elasticity gives free
   * closed-end pipe compliance {@code (1.25-nu)D/(E t)} and thermal volume expansion {@code 3 alpha}; zero axial strain
   * gives {@code (1-nu^2)D/(E t)} and {@code 2(1+nu)alpha}. These follow by adding two hoop strains and one axial
   * strain. Use physical wall and consistent liquid volume derivatives.
   * </p>
   *
   * @param sectionIndex selected test section
   * @param initialPumpPressureMPa selected hold pressure inside its admissible window
   * @param temperatureChangeK uniform small temperature change; cooling is negative
   * @param properties one thermal property basis per span in this section
   * @return signed pressure response and post-change window check
   */
  public ThermalResponse assessShutIn(int sectionIndex, double initialPumpPressureMPa, double temperatureChangeK,
      List<ThermalBasis> properties) {
    if (sectionIndex < 0 || sectionIndex >= sections.size()) {
      throw new IllegalArgumentException("Unknown section index");
    }
    finite(initialPumpPressureMPa, "initialPumpPressureMPa");
    finite(temperatureChangeK, "temperatureChangeK");
    Section section = sections.get(sectionIndex);
    if (initialPumpPressureMPa < section.minimumPumpPressureMPa
        || initialPumpPressureMPa > section.maximumPumpPressureMPa) {
      throw new IllegalArgumentException("Initial shut-in pressure must lie inside the section test window");
    }
    if (properties == null || properties.size() != section.endSpanExclusive - section.firstSpan) {
      throw new IllegalArgumentException("Supply one thermal basis for each span in the selected section");
    }
    double expansion = 0.0, compliance = 0.0;
    List<String> sources = new ArrayList<String>();
    for (int i = section.firstSpan; i < section.endSpanExclusive; i++) {
      Span span = spans.get(i);
      ThermalBasis basis = properties.get(i - section.firstSpan);
      if (basis == null) {
        throw new IllegalArgumentException("Thermal basis cannot be null");
      }
      double pipeExpansion = (basis.axiallyRestrained ? 2.0 * (1.0 + basis.poissonRatio) : 3.0)
          * basis.steelExpansionPerK;
      double pipeCompliance = (basis.axiallyRestrained ? 1.0 - basis.poissonRatio * basis.poissonRatio
          : 1.25 - basis.poissonRatio) * span.outsideDiameterM / (basis.youngsModulusPa * span.nominalWallM);
      double volume = span.getFillVolumeM3();
      expansion += volume * (basis.liquidExpansionPerK - pipeExpansion);
      compliance += volume * (basis.liquidCompressibilityPerPa + pipeCompliance);
      if (!sources.contains(basis.reference)) {
        sources.add(basis.reference);
      }
    }
    double slope = expansion / compliance / 1.0e6;
    double pressure = initialPumpPressureMPa + slope * temperatureChangeK;
    finite(slope, "calculated thermal pressure response");
    finite(pressure, "calculated hold pressure");
    return new ThermalResponse(slope, pressure, section, sources);
  }

  /**
   * Returns plan, source-bearing endpoint rows, and explicit qualification boundary.
   *
   * @return plan, source-bearing endpoint rows, and explicit qualification boundary
   */
  public Map<String, Object> toMap() {
    Map<String, Object> result = new LinkedHashMap<String, Object>();
    result.put("status", "CALCULATED_REVIEW_REQUIRED");
    result.put("liquidDensityKgM3", liquidDensityKgM3);
    result.put("minimumSectionCount", getMinimumSectionCount());
    result.put("fillVolumeM3", getFillVolumeM3());
    result.put("optimalityBasis",
        "Supplied span-boundary test-head grid; linear elevation and homogeneous pipe/test limits within each span");
    List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
    for (Section section : sections) {
      rows.add(section.toMap());
    }
    result.put("sections", rows);
    result.put("engineeringApprovalRequired", Boolean.TRUE);
    result.put("specialistTestPlanningRequired", sections.size() > 1);
    return result;
  }

  /**
   * Rejects nonfinite numerical input.
   *
   * @param value checked scalar
   * @param name field name
   */
  private static void finite(double value, String name) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException(name + " must be finite");
    }
  }

  /**
   * Requires a finite strictly positive input.
   *
   * @param value checked scalar
   * @param name field name
   */
  private static void positive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
  }
}
