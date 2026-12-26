package neqsim.process.chemistry.scavenger;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neqsim.process.chemistry.util.StandardsRegistry;

/**
 * One-dimensional plug-flow model of a packed bed with a solid, non-regenerable H2S scavenger.
 *
 * <p>
 * Models a vertical bed of solid media (typically iron oxide, or triazine on a carrier) that is used up as gas with H2S
 * passes through it. The removal rate is first order in H2S and proportional to the capacity that is left:
 *
 * <pre>
 * u * dC/dz    = - k * voidage * (q / q0) * C     (gas, quasi-steady plug flow)
 * dq/dt        = - k * voidage * (q / q0) * C     (media, mol H2S per m3 of bed)
 * </pre>
 *
 * <p>
 * where {@code u} is the superficial velocity, {@code k} the rate constant per second of gas residence time in the
 * voids, {@code q} the remaining capacity and {@code q0} the capacity of fresh media. The H2S held in the gas between
 * the particles is left out, because it is negligible next to the capacity of the media.
 *
 * <p>
 * The capacity of the bed is
 *
 * <pre>
 * capacity [mol H2S] = bed volume * bulk density * site loading * stoichiometric ratio
 * </pre>
 *
 * <p>
 * The bulk density is the mass of media per volume of <em>bed</em>, so it already includes the empty space between the
 * particles. The voidage only decides the residence time of the gas.
 *
 * <p>
 * For constant feed these two equations have an exact solution (Bohart and Adams, 1920), which is used here. The answer
 * therefore does not depend on a grid or a time step. With {@code A = k * voidage * V / Q} and
 * {@code B = A * Q * C_in / capacity}:
 *
 * <pre>
 * C_out / C_in = 1 / (1 + (exp(A) - 1) * exp(-B * t))
 * </pre>
 *
 * <p>
 * Outputs are the breakthrough curve C_out(t), the breakthrough time (the first time C_out reaches
 * {@code breakthroughFraction * C_in}), and the H2S removed and the bed utilisation, both at breakthrough and at the
 * end of the simulated time.
 *
 * <p>
 * Standards informational: NACE TM0284 (sour service), API RP 945 (amine systems).
 *
 * @author ESOL
 * @version 1.1
 */
public class PackedBedScavengerReactor implements Serializable {

  private static final long serialVersionUID = 1000L;

  // Inputs
  private double bedDiameterM = 0.5;
  private double bedHeightM = 2.0;
  private double bedVoidage = 0.4;
  private double scavengerLoadingMolPerKg = 5.0;
  private double scavengerBulkDensityKgM3 = 1100.0;
  private double stoichiometricRatio = 1.0;
  private double rateConstantPerS = 5.0;
  private double inletConcentrationMolM3 = 1.0;
  private double volumetricFlowM3PerS = 0.01;
  private int numberOfCells = 50;
  private double simulationTimeS = 3600.0 * 24.0 * 30.0;
  private int timeSteps = 200;
  private double breakthroughFraction = 0.05;

  // Outputs
  private final List<Double> timeSeriesS = new ArrayList<Double>();
  private final List<Double> outletConcentrationProfile = new ArrayList<Double>();
  private final List<Double> bedUtilisationProfile = new ArrayList<Double>();
  private double breakthroughTimeS = Double.POSITIVE_INFINITY;
  private double bedCapacityH2sKg = 0.0;
  private double timeToUseWholeBedS = 0.0;
  private double h2sRemovedAtBreakthroughKg = Double.NaN;
  private double bedUtilisationAtBreakthrough = Double.NaN;
  private double totalH2sRemovedKg = 0.0;
  private double finalBedUtilisation = 0.0;
  private final List<String> warnings = new ArrayList<String>();
  private boolean evaluated = false;

  /** Number of points on the breakthrough curve when the caller asks for the automatic choice. */
  private static final int AUTOMATIC_TIME_STEPS = 200;

  // Molar mass H2S (g/mol)
  private static final double MM_H2S = 34.08;

  /**
   * Default constructor.
   */
  public PackedBedScavengerReactor() {
  }

  // ─── Setters ────────────────────────────────────────────

  /**
   * Sets bed geometry.
   *
   * @param diameterM bed inner diameter [m]
   * @param heightM bed packed height [m]
   * @param voidage empty fraction of the bed, above 0 and below 1. It sets the residence time of the gas, not the
   * capacity
   * @return this for chaining
   */
  public PackedBedScavengerReactor setGeometry(double diameterM, double heightM, double voidage) {
    this.bedDiameterM = diameterM;
    this.bedHeightM = heightM;
    this.bedVoidage = voidage;
    return this;
  }

  /**
   * Sets scavenger media properties.
   *
   * <p>
   * The capacity is loading multiplied by ratio, so the two must use the same definition of a site. If the vendor gives
   * the capacity directly as mol H2S per kg media, use that as loading and 1.0 as ratio. If the loading is mol Fe2O3
   * per kg media, the ratio is 3 (Fe2O3 + 3 H2S gives Fe2S3 + 3 H2O); per mol Fe it is 1.5. Use a lower ratio when only
   * a part of the sites can be reached.
   *
   * @param loadingMolPerKg active sites [mol/kg media]
   * @param bulkDensityKgM3 packed bulk density, mass of media per volume of bed including the voids [kg/m3]
   * @param stoichiometricRatio mol H2S consumed per mol active site
   * @return this for chaining
   */
  public PackedBedScavengerReactor setMedia(double loadingMolPerKg, double bulkDensityKgM3,
      double stoichiometricRatio) {
    this.scavengerLoadingMolPerKg = loadingMolPerKg;
    this.scavengerBulkDensityKgM3 = bulkDensityKgM3;
    this.stoichiometricRatio = stoichiometricRatio;
    return this;
  }

  /**
   * Sets the reaction rate constant (lumped first-order in H2S) of the fresh bed.
   *
   * @param kPerS rate constant per second of gas residence time in the voids [1/s], typical 1-50 for triazine, 0.1-5
   * for Fe oxide. A constant based on the empty-bed residence time must be divided by the voidage first
   * @return this for chaining
   */
  public PackedBedScavengerReactor setRateConstant(double kPerS) {
    this.rateConstantPerS = kPerS;
    return this;
  }

  /**
   * Sets feed conditions.
   *
   * @param cInletMolM3 inlet H2S molar concentration [mol/m3]
   * @param qM3PerS volumetric flow rate [m3/s]
   * @return this for chaining
   */
  public PackedBedScavengerReactor setFeed(double cInletMolM3, double qM3PerS) {
    this.inletConcentrationMolM3 = cInletMolM3;
    this.volumetricFlowM3PerS = qM3PerS;
    return this;
  }

  /**
   * Sets the number of points on the breakthrough curve.
   *
   * <p>
   * The model uses the exact solution, so neither argument changes the breakthrough time, the H2S removed or the
   * utilisation.
   *
   * @param nCells axial cells, kept for compatibility with earlier versions and not used in the calculation
   * @param nTimeSteps number of evenly spaced points on the breakthrough curve (at least 10); 0 or less gives 200
   * points
   * @return this for chaining
   */
  public PackedBedScavengerReactor setDiscretisation(int nCells, int nTimeSteps) {
    this.numberOfCells = Math.max(5, Math.min(1000, nCells));
    this.timeSteps = nTimeSteps <= 0 ? AUTOMATIC_TIME_STEPS : Math.max(10, nTimeSteps);
    return this;
  }

  /**
   * Sets simulation horizon and breakthrough threshold.
   *
   * @param simTimeS total simulated service time [s]
   * @param breakFrac outlet/inlet concentration ratio that defines breakthrough, above 0 and below 1
   * @return this for chaining
   */
  public PackedBedScavengerReactor setSimulationTime(double simTimeS, double breakFrac) {
    this.simulationTimeS = simTimeS;
    this.breakthroughFraction = breakFrac;
    return this;
  }

  // ─── Calculation ────────────────────────────────────────

  /**
   * Calculates the breakthrough curve, the breakthrough time and the use of the bed.
   *
   * @return this for chaining
   * @throws IllegalArgumentException if an input is not physically possible
   */
  public PackedBedScavengerReactor evaluate() {
    validateInput();
    resetResults();

    double bedVolumeM3 = Math.PI / 4.0 * bedDiameterM * bedDiameterM * bedHeightM;
    // Bulk density is per volume of bed, so it must not be multiplied by (1 - voidage).
    double capacityMol = bedVolumeM3 * scavengerBulkDensityKgM3 * scavengerLoadingMolPerKg * stoichiometricRatio;
    double feedMolPerS = volumetricFlowM3PerS * inletConcentrationMolM3;
    // A: how many times the fresh bed can reduce the concentration by a factor e.
    double transferUnits = rateConstantPerS * bedVoidage * bedVolumeM3 / volumetricFlowM3PerS;
    timeToUseWholeBedS = capacityMol / feedMolPerS;
    bedCapacityH2sKg = capacityMol * MM_H2S / 1000.0;
    if (!(transferUnits > 0.0) || Double.isInfinite(transferUnits) || !(timeToUseWholeBedS > 0.0)
        || Double.isInfinite(timeToUseWholeBedS)) {
      throw new IllegalArgumentException("The inputs give a bed that is too large or too small to calculate");
    }

    double timeStepS = simulationTimeS / timeSteps;
    for (int step = 1; step <= timeSteps; step++) {
      double timeS = step * timeStepS;
      timeSeriesS.add(timeS);
      outletConcentrationProfile.add(inletConcentrationMolM3 * outletFraction(timeS, transferUnits));
      bedUtilisationProfile.add(utilisation(timeS, transferUnits));
    }
    finalBedUtilisation = utilisation(simulationTimeS, transferUnits);
    totalH2sRemovedKg = finalBedUtilisation * bedCapacityH2sKg;

    double breakthroughS = solveBreakthroughTime(transferUnits);
    if (breakthroughS <= simulationTimeS) {
      breakthroughTimeS = breakthroughS;
      bedUtilisationAtBreakthrough = utilisation(breakthroughS, transferUnits);
      h2sRemovedAtBreakthroughKg = bedUtilisationAtBreakthrough * bedCapacityH2sKg;
    }
    if (breakthroughS <= 0.0) {
      warnings.add("The fresh bed is too short for this flow: the outlet concentration is above the breakthrough limit "
          + "from the start. Use a larger bed, a lower flow or media with a higher rate constant.");
    }
    evaluated = true;
    return this;
  }

  /** Clears the results of an earlier calculation. */
  private void resetResults() {
    timeSeriesS.clear();
    outletConcentrationProfile.clear();
    bedUtilisationProfile.clear();
    warnings.clear();
    breakthroughTimeS = Double.POSITIVE_INFINITY;
    h2sRemovedAtBreakthroughKg = Double.NaN;
    bedUtilisationAtBreakthrough = Double.NaN;
    evaluated = false;
  }

  /**
   * Natural logarithm of (exp(A) - 1), written so that it neither overflows for a long bed nor loses digits for a short
   * one.
   *
   * @param transferUnits number of transfer units A of the fresh bed
   * @return ln(exp(A) - 1)
   */
  private static double logFreshBedTerm(double transferUnits) {
    return transferUnits + Math.log(-Math.expm1(-transferUnits));
  }

  /**
   * Outlet concentration divided by inlet concentration.
   *
   * @param timeS time in service [s]
   * @param transferUnits number of transfer units A of the fresh bed
   * @return C_out / C_in, from exp(-A) for a fresh bed to 1 for a used bed
   */
  private double outletFraction(double timeS, double transferUnits) {
    double scaledTime = transferUnits * timeS / timeToUseWholeBedS;
    return 1.0 / (1.0 + Math.exp(logFreshBedTerm(transferUnits) - scaledTime));
  }

  /**
   * Fraction of the bed capacity that is used.
   *
   * <p>
   * This is the integral over time of (1 - C_out/C_in), divided by the time that uses the whole bed:
   *
   * <pre>
   * utilisation = (B * t - ln(1 + (exp(B * t) - 1) * exp(-A))) / A
   * </pre>
   *
   * <p>
   * The same expression is written in two ways, so that no exponent is large and positive.
   *
   * @param timeS time in service [s]
   * @param transferUnits number of transfer units A of the fresh bed
   * @return used fraction, 0 to 1
   */
  private double utilisation(double timeS, double transferUnits) {
    double scaledTime = transferUnits * timeS / timeToUseWholeBedS;
    double used;
    if (scaledTime <= transferUnits) {
      used = scaledTime - Math.log1p(-Math.exp(scaledTime - transferUnits) * Math.expm1(-scaledTime));
    } else {
      used = transferUnits - Math.log1p(Math.exp(logFreshBedTerm(transferUnits) - scaledTime));
    }
    return Math.max(0.0, Math.min(1.0, used / transferUnits));
  }

  /**
   * Time when the outlet reaches the breakthrough fraction f, from the outlet equation solved for time:
   * {@code B*t = ln(exp(A) - 1) + ln(f / (1 - f))}.
   *
   * @param transferUnits number of transfer units A of the fresh bed
   * @return breakthrough time [s]; 0 if the fresh bed is already above the limit
   */
  private double solveBreakthroughTime(double transferUnits) {
    double scaledTime = logFreshBedTerm(transferUnits) + Math.log(breakthroughFraction / (1.0 - breakthroughFraction));
    return Math.max(0.0, scaledTime / transferUnits * timeToUseWholeBedS);
  }

  /**
   * Stops on input that has no physical meaning, instead of returning a bed life for it.
   */
  private void validateInput() {
    requirePositive("Bed diameter [m]", bedDiameterM);
    requirePositive("Bed height [m]", bedHeightM);
    requireOpenFraction("Bed voidage", bedVoidage);
    requirePositive("Scavenger loading [mol/kg]", scavengerLoadingMolPerKg);
    requirePositive("Bulk density [kg/m3]", scavengerBulkDensityKgM3);
    requirePositive("Stoichiometric ratio", stoichiometricRatio);
    requirePositive("Rate constant [1/s]", rateConstantPerS);
    requirePositive("Inlet H2S concentration [mol/m3]", inletConcentrationMolM3);
    requirePositive("Gas flow [m3/s]", volumetricFlowM3PerS);
    requirePositive("Simulation time [s]", simulationTimeS);
    requireOpenFraction("Breakthrough fraction", breakthroughFraction);
  }

  /**
   * Checks that a value is finite and above zero.
   *
   * @param name name and unit for the message
   * @param value value to check
   */
  private static void requirePositive(String name, double value) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException(name + " must be a finite number above 0, but is " + value);
    }
  }

  /**
   * Checks that a value is above 0 and below 1.
   *
   * @param name name for the message
   * @param value value to check
   */
  private static void requireOpenFraction(String name, double value) {
    if (!(value > 0.0 && value < 1.0)) {
      throw new IllegalArgumentException(name + " must be above 0 and below 1, but is " + value);
    }
  }

  // ─── Getters ────────────────────────────────────────────

  /**
   * Returns the simulated time series.
   *
   * @return list of times [s]
   */
  public List<Double> getTimeSeriesS() {
    return new ArrayList<Double>(timeSeriesS);
  }

  /**
   * Returns the outlet concentration history.
   *
   * @return list of outlet H2S concentrations [mol/m3]
   */
  public List<Double> getOutletConcentrationProfile() {
    return new ArrayList<Double>(outletConcentrationProfile);
  }

  /**
   * Returns the bed utilisation profile (fraction of capacity consumed at each time).
   *
   * @return list of utilisation fractions in [0,1]
   */
  public List<Double> getBedUtilisationProfile() {
    return new ArrayList<Double>(bedUtilisationProfile);
  }

  /**
   * Returns the breakthrough time.
   *
   * @return breakthrough time [s]; positive infinity if no breakthrough within simulated horizon
   */
  public double getBreakthroughTimeS() {
    return breakthroughTimeS;
  }

  /**
   * Returns whether the outlet reached the breakthrough limit within the simulated time.
   *
   * @return true if breakthrough was reached
   */
  public boolean isBreakthroughReached() {
    return !Double.isInfinite(breakthroughTimeS);
  }

  /**
   * Returns the H2S mass removed until breakthrough. This is the number to use for bed sizing.
   *
   * @return removed mass [kg]; NaN if there is no breakthrough within the simulated time
   */
  public double getH2sRemovedAtBreakthroughKg() {
    return h2sRemovedAtBreakthroughKg;
  }

  /**
   * Returns the fraction of the bed capacity that is used at breakthrough. A low value means that much of the media is
   * thrown away unused when the bed is changed at breakthrough.
   *
   * @return utilisation fraction; NaN if there is no breakthrough within the simulated time
   */
  public double getBedUtilisationAtBreakthrough() {
    return bedUtilisationAtBreakthrough;
  }

  /**
   * Returns the H2S mass that the fresh bed can take up in total.
   *
   * @return capacity [kg H2S]
   */
  public double getBedCapacityH2sKg() {
    return bedCapacityH2sKg;
  }

  /**
   * Returns the time in which the feed brings as much H2S as the bed can take up. Breakthrough comes before this time
   * when the breakthrough fraction is 0.5 or lower.
   *
   * @return time [s]
   */
  public double getTimeToUseWholeBedS() {
    return timeToUseWholeBedS;
  }

  /**
   * Returns warnings about the calculated case.
   *
   * @return list of warnings, empty if there are none
   */
  public List<String> getWarnings() {
    return new ArrayList<String>(warnings);
  }

  /**
   * Returns the H2S mass removed until the end of the simulated time, which can be long after breakthrough.
   *
   * @return removed mass [kg]
   */
  public double getTotalH2sRemovedKg() {
    return totalH2sRemovedKg;
  }

  /**
   * Returns the bed utilisation at the end of the simulated time, which can be long after breakthrough. Use
   * {@link #getBedUtilisationAtBreakthrough()} to judge a bed design.
   *
   * @return utilisation fraction
   */
  public double getFinalBedUtilisation() {
    return finalBedUtilisation;
  }

  /**
   * Returns true if {@link #evaluate()} has been invoked.
   *
   * @return true if evaluated
   */
  public boolean isEvaluated() {
    return evaluated;
  }

  /**
   * Returns standards used by this reactor model.
   *
   * @return list of standard reference maps
   */
  public List<Map<String, Object>> getStandardsApplied() {
    return StandardsRegistry.toMapList(StandardsRegistry.NACE_TM0169);
  }

  /**
   * Returns a structured map representation.
   *
   * @return ordered map
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("bedDiameterM", bedDiameterM);
    map.put("bedHeightM", bedHeightM);
    map.put("bedVoidage", bedVoidage);
    map.put("scavengerLoadingMolPerKg", scavengerLoadingMolPerKg);
    map.put("scavengerBulkDensityKgM3", scavengerBulkDensityKgM3);
    map.put("stoichiometricRatio", stoichiometricRatio);
    map.put("rateConstantPerS", rateConstantPerS);
    map.put("inletConcentrationMolM3", inletConcentrationMolM3);
    map.put("volumetricFlowM3PerS", volumetricFlowM3PerS);
    map.put("numberOfCells", numberOfCells);
    map.put("breakthroughFraction", breakthroughFraction);
    map.put("bedCapacityH2sKg", bedCapacityH2sKg);
    map.put("timeToUseWholeBedS", timeToUseWholeBedS);
    map.put("simulationTimeS", simulationTimeS);
    map.put("breakthroughReached", isBreakthroughReached());
    map.put("breakthroughTimeS", breakthroughTimeS);
    map.put("h2sRemovedAtBreakthroughKg", isBreakthroughReached() ? h2sRemovedAtBreakthroughKg : null);
    map.put("bedUtilisationAtBreakthrough", isBreakthroughReached() ? bedUtilisationAtBreakthrough : null);
    map.put("totalH2sRemovedKg", totalH2sRemovedKg);
    map.put("finalBedUtilisation", finalBedUtilisation);
    map.put("warnings", getWarnings());
    map.put("standardsApplied", getStandardsApplied());
    return map;
  }

  /**
   * Returns a JSON representation.
   *
   * @return pretty-printed JSON string
   */
  public String toJson() {
    Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().serializeSpecialFloatingPointValues().create();
    return gson.toJson(toMap());
  }
}
