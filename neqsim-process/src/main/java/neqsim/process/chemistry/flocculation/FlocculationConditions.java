package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Water chemistry, particle, mixing and settling inputs of one flocculation test or operating point.
 *
 * <p>
 * Every field starts as NaN and has to be stated. {@link #validate()} lists the fields that are missing, so a
 * prediction can never run on a silent default. The dispersed material may be oil droplets (rising) or solids
 * (settling): the model uses the magnitude of the density difference.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculationConditions implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Hydraulic regime of the separation zone.
   */
  public enum SettlingRegime {
    /**
     * Quiescent, plug-like separation: a size class is removed in proportion to the fraction of the depth it travels
     * (Hazen ideal basin). Use for a jar that is left undisturbed and sampled as a column average.
     */
    IDEAL_QUIESCENT,
    /**
     * Vertically mixed separation zone: removal follows an exponential in the ratio of travel to depth. Use for
     * turbulent vessels.
     */
    VERTICALLY_MIXED;
  }

  /** Water temperature in degrees Celsius. */
  private double temperatureC = Double.NaN;

  /** Water pH. */
  private double pH = Double.NaN;

  /** Total dissolved solids of the water in mg/L. */
  private double salinityMgL = Double.NaN;

  /** Water density in kg/m3. */
  private double waterDensityKgM3 = Double.NaN;

  /** Water dynamic viscosity in Pa s. */
  private double waterViscosityPas = Double.NaN;

  /** Concentration of dispersed oil or solids before treatment in mg/L. */
  private double inletConcentrationMgL = Double.NaN;

  /** Volume median diameter of the dispersed particles in micrometre. */
  private double particleDiameterUm = Double.NaN;

  /** Geometric standard deviation of the particle volume distribution, 1 for a single size. */
  private double particleGeometricStdDev = Double.NaN;

  /** Density of the dispersed particles in kg/m3. */
  private double particleDensityKgM3 = Double.NaN;

  /** Root mean square velocity gradient during flocculation in 1/s. */
  private double velocityGradientPerS = Double.NaN;

  /** Flocculation (slow mixing) time in seconds. */
  private double mixingTimeS = Double.NaN;

  /** Time available for settling or flotation in seconds. */
  private double settlingTimeS = Double.NaN;

  /** Depth a particle has to travel to be removed in metres. */
  private double settlingDepthM = Double.NaN;

  /** Hydraulic regime of the separation zone. */
  private SettlingRegime settlingRegime;

  /**
   * Creates conditions with every field unset.
   */
  public FlocculationConditions() {
  }

  /**
   * Sets the water chemistry.
   *
   * @param temperatureC water temperature in degrees Celsius
   * @param pH water pH
   * @param salinityMgL total dissolved solids in mg/L, larger than 0
   * @return these conditions
   */
  public FlocculationConditions setWaterChemistry(double temperatureC, double pH, double salinityMgL) {
    this.temperatureC = temperatureC;
    this.pH = pH;
    this.salinityMgL = salinityMgL;
    return this;
  }

  /**
   * Sets the water physical properties at the test temperature and salinity.
   *
   * @param densityKgM3 water density in kg/m3
   * @param viscosityPas water dynamic viscosity in Pa s
   * @return these conditions
   */
  public FlocculationConditions setWaterProperties(double densityKgM3, double viscosityPas) {
    this.waterDensityKgM3 = densityKgM3;
    this.waterViscosityPas = viscosityPas;
    return this;
  }

  /**
   * Sets the dispersed oil or solids before treatment.
   *
   * @param inletConcentrationMgL concentration in mg/L
   * @param volumeMedianDiameterUm volume median diameter in micrometre
   * @param geometricStdDev geometric standard deviation of the volume distribution, 1 for a single size
   * @param particleDensityKgM3 particle density in kg/m3
   * @return these conditions
   */
  public FlocculationConditions setParticles(double inletConcentrationMgL, double volumeMedianDiameterUm,
      double geometricStdDev, double particleDensityKgM3) {
    this.inletConcentrationMgL = inletConcentrationMgL;
    this.particleDiameterUm = volumeMedianDiameterUm;
    this.particleGeometricStdDev = geometricStdDev;
    this.particleDensityKgM3 = particleDensityKgM3;
    return this;
  }

  /**
   * Sets the flocculation mixing.
   *
   * @param velocityGradientPerS root mean square velocity gradient G in 1/s
   * @param mixingTimeS flocculation time in seconds
   * @return these conditions
   */
  public FlocculationConditions setMixing(double velocityGradientPerS, double mixingTimeS) {
    this.velocityGradientPerS = velocityGradientPerS;
    this.mixingTimeS = mixingTimeS;
    return this;
  }

  /**
   * Sets the separation zone.
   *
   * @param settlingTimeS time available for settling or flotation in seconds
   * @param settlingDepthM depth a particle has to travel to be removed in metres
   * @param regime hydraulic regime of the separation zone
   * @return these conditions
   */
  public FlocculationConditions setSettling(double settlingTimeS, double settlingDepthM, SettlingRegime regime) {
    this.settlingTimeS = settlingTimeS;
    this.settlingDepthM = settlingDepthM;
    this.settlingRegime = regime;
    return this;
  }

  /**
   * Returns the water temperature.
   *
   * @return temperature in degrees Celsius
   */
  public double getTemperatureC() {
    return temperatureC;
  }

  /**
   * Returns the water pH.
   *
   * @return pH
   */
  public double getPH() {
    return pH;
  }

  /**
   * Returns the total dissolved solids.
   *
   * @return salinity in mg/L
   */
  public double getSalinityMgL() {
    return salinityMgL;
  }

  /**
   * Returns the water density.
   *
   * @return density in kg/m3
   */
  public double getWaterDensityKgM3() {
    return waterDensityKgM3;
  }

  /**
   * Returns the water dynamic viscosity.
   *
   * @return viscosity in Pa s
   */
  public double getWaterViscosityPas() {
    return waterViscosityPas;
  }

  /**
   * Returns the dispersed concentration before treatment.
   *
   * @return concentration in mg/L
   */
  public double getInletConcentrationMgL() {
    return inletConcentrationMgL;
  }

  /**
   * Returns the volume median particle diameter.
   *
   * @return diameter in micrometre
   */
  public double getParticleDiameterUm() {
    return particleDiameterUm;
  }

  /**
   * Returns the geometric standard deviation of the particle volume distribution.
   *
   * @return geometric standard deviation, 1 for a single size
   */
  public double getParticleGeometricStdDev() {
    return particleGeometricStdDev;
  }

  /**
   * Returns the particle density.
   *
   * @return density in kg/m3
   */
  public double getParticleDensityKgM3() {
    return particleDensityKgM3;
  }

  /**
   * Returns the velocity gradient during flocculation.
   *
   * @return velocity gradient in 1/s
   */
  public double getVelocityGradientPerS() {
    return velocityGradientPerS;
  }

  /**
   * Returns the flocculation time.
   *
   * @return mixing time in seconds
   */
  public double getMixingTimeS() {
    return mixingTimeS;
  }

  /**
   * Returns the settling or flotation time.
   *
   * @return settling time in seconds
   */
  public double getSettlingTimeS() {
    return settlingTimeS;
  }

  /**
   * Returns the depth a particle has to travel to be removed.
   *
   * @return settling depth in metres
   */
  public double getSettlingDepthM() {
    return settlingDepthM;
  }

  /**
   * Returns the hydraulic regime of the separation zone.
   *
   * @return settling regime, or null when not set
   */
  public SettlingRegime getSettlingRegime() {
    return settlingRegime;
  }

  /**
   * Returns the Sauter mean diameter of the particles.
   *
   * <p>
   * For a log-normal volume distribution with volume median diameter d50 and geometric standard deviation s, the Sauter
   * diameter is d50 exp(-0.5 ln(s)^2) (Hatch-Choate relation).
   * </p>
   *
   * @return Sauter mean diameter in metres
   */
  public double getSauterDiameterM() {
    double lnS = Math.log(particleGeometricStdDev);
    return particleDiameterUm * 1.0e-6 * Math.exp(-0.5 * lnS * lnS);
  }

  /**
   * Returns the particle surface area per litre of water.
   *
   * @return surface area in m2 per litre
   */
  public double getSurfaceAreaM2PerL() {
    double massKgPerL = inletConcentrationMgL * 1.0e-6;
    return massKgPerL * 6.0 / (particleDensityKgM3 * getSauterDiameterM());
  }

  /**
   * Returns the particle volume fraction.
   *
   * @return volume of particles per volume of water
   */
  public double getVolumeFraction() {
    return inletConcentrationMgL * 1.0e-3 / particleDensityKgM3;
  }

  /**
   * Returns the surface loading that corresponds to the settling time and depth.
   *
   * @return settling depth divided by settling time in m/s
   */
  public double getOverflowVelocityMPerS() {
    return settlingDepthM / settlingTimeS;
  }

  /**
   * Lists the inputs that are missing or outside their physical range.
   *
   * @return descriptions of the invalid inputs, empty when the conditions are usable
   */
  public List<String> getInvalidInputs() {
    List<String> invalid = new ArrayList<String>();
    checkFinite(invalid, "temperatureC", temperatureC);
    checkFinite(invalid, "pH", pH);
    checkPositive(invalid, "salinityMgL", salinityMgL);
    checkPositive(invalid, "waterDensityKgM3", waterDensityKgM3);
    checkPositive(invalid, "waterViscosityPas", waterViscosityPas);
    checkPositive(invalid, "inletConcentrationMgL", inletConcentrationMgL);
    checkPositive(invalid, "particleDiameterUm", particleDiameterUm);
    checkPositive(invalid, "particleDensityKgM3", particleDensityKgM3);
    checkPositive(invalid, "velocityGradientPerS", velocityGradientPerS);
    checkPositive(invalid, "mixingTimeS", mixingTimeS);
    checkPositive(invalid, "settlingTimeS", settlingTimeS);
    checkPositive(invalid, "settlingDepthM", settlingDepthM);
    if (!(particleGeometricStdDev >= 1.0) || Double.isInfinite(particleGeometricStdDev)) {
      invalid.add("particleGeometricStdDev must be at least 1");
    }
    if (settlingRegime == null) {
      invalid.add("settlingRegime is not set");
    }
    if (particleDensityKgM3 > 0.0 && waterDensityKgM3 > 0.0 && particleDensityKgM3 == waterDensityKgM3) {
      invalid.add("particleDensityKgM3 equals waterDensityKgM3, so nothing separates by gravity");
    }
    return invalid;
  }

  /**
   * Checks that every input is stated and physical.
   *
   * @throws IllegalStateException if an input is missing or outside its physical range
   */
  public void validate() {
    List<String> invalid = getInvalidInputs();
    if (!invalid.isEmpty()) {
      throw new IllegalStateException("Flocculation conditions are incomplete: " + invalid);
    }
  }

  /**
   * Estimates the dynamic viscosity of fresh water from temperature.
   *
   * <p>
   * Uses the Vogel type relation mu = 2.414e-5 * 10^(247.8 / (T - 140)) with T in kelvin. Dissolved salt raises the
   * viscosity, so use a measured or calculated brine viscosity when the salinity is high.
   * </p>
   *
   * @param temperatureC water temperature in degrees Celsius, between 0 and 150
   * @return fresh water dynamic viscosity in Pa s
   * @throws IllegalArgumentException if the temperature is outside 0 to 150 degrees Celsius
   */
  public static double freshWaterViscosityPas(double temperatureC) {
    if (!(temperatureC >= 0.0 && temperatureC <= 150.0)) {
      throw new IllegalArgumentException("Temperature must be between 0 and 150 C, got " + temperatureC);
    }
    double temperatureK = temperatureC + 273.15;
    return 2.414e-5 * Math.pow(10.0, 247.8 / (temperatureK - 140.0));
  }

  /**
   * Exports the conditions.
   *
   * @return ordered map of the inputs
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("temperatureC", Double.valueOf(temperatureC));
    map.put("pH", Double.valueOf(pH));
    map.put("salinityMgL", Double.valueOf(salinityMgL));
    map.put("waterDensityKgM3", Double.valueOf(waterDensityKgM3));
    map.put("waterViscosityPas", Double.valueOf(waterViscosityPas));
    map.put("inletConcentrationMgL", Double.valueOf(inletConcentrationMgL));
    map.put("particleDiameterUm", Double.valueOf(particleDiameterUm));
    map.put("particleGeometricStdDev", Double.valueOf(particleGeometricStdDev));
    map.put("particleDensityKgM3", Double.valueOf(particleDensityKgM3));
    map.put("velocityGradientPerS", Double.valueOf(velocityGradientPerS));
    map.put("mixingTimeS", Double.valueOf(mixingTimeS));
    map.put("settlingTimeS", Double.valueOf(settlingTimeS));
    map.put("settlingDepthM", Double.valueOf(settlingDepthM));
    map.put("settlingRegime", settlingRegime == null ? null : settlingRegime.name());
    return map;
  }

  /**
   * Adds a message when a value is not finite.
   *
   * @param invalid list that receives the message
   * @param name input name
   * @param value input value
   */
  private static void checkFinite(List<String> invalid, String name, double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      invalid.add(name + " is not set");
    }
  }

  /**
   * Adds a message when a value is not positive and finite.
   *
   * @param invalid list that receives the message
   * @param name input name
   * @param value input value
   */
  private static void checkPositive(List<String> invalid, String name, double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      invalid.add(name + " is not set");
    } else if (value <= 0.0) {
      invalid.add(name + " must be larger than 0");
    }
  }
}
