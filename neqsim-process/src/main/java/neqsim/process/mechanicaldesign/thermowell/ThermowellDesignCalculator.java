package neqsim.process.mechanicaldesign.thermowell;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.pipeline.Pipeline;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Thermowell wake-frequency and strength calculator following the methodology of ASME PTC 19.3 TW-2016 (with a fallback
 * to the older TW-1974 frequency-limit basis).
 *
 * <p>
 * The calculation screens an intrusive thermowell against the four standard acceptance checks:
 * </p>
 * <ol>
 * <li><b>Frequency limit</b> &ndash; the vortex shedding frequency must stay sufficiently below the installed natural
 * frequency of the thermowell so that resonance is avoided.</li>
 * <li><b>Dynamic (oscillating) stress</b> &ndash; the peak alternating bending stress from vortex-induced lift,
 * including resonant magnification, must stay below the allowable fatigue stress amplitude of the material.</li>
 * <li><b>Static stress</b> &ndash; the steady-state bending stress from the drag force plus the axial pressure stress
 * must stay below the allowable static stress.</li>
 * <li><b>Hydrostatic (external pressure) limit</b> &ndash; the process pressure must stay below the pressure rating of
 * the thermowell tip treated as a flat circular plate.</li>
 * </ol>
 *
 * <p>
 * Implemented for straight and tapered shanks: the natural-frequency corrections for shank shape, fluid mass, sensor
 * mass and root compliance; the Scruton number and in-line resonance check that select the frequency-ratio limit (0.4
 * or 0.8); combined drag and lift cyclic stress with a stress concentration factor; the von Mises steady-state stress;
 * and the shank and tip external pressure ratings.
 * </p>
 *
 * <p>
 * Not covered: stepped shanks, the Reynolds-number dependence of the Strouhal number at low Reynolds numbers, material
 * temperature and environment de-rating of the fatigue limit (include them in the value given to
 * {@link #setMaterial(double, double, double, double)}), flange rating, and forces from slug flow or solids.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class ThermowellDesignCalculator implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(ThermowellDesignCalculator.class);

  /** First cantilever-beam eigenvalue (mode 1). */
  private static final double BETA1 = 1.875104068711961;

  // ====================== Geometry inputs ======================
  /** Unsupported (immersion) length of the thermowell in meters. */
  private double length = 0.15;

  /** Root (support) outside diameter in meters. */
  private double rootDiameter = 0.0226;

  /** Tip outside diameter in meters. */
  private double tipDiameter = 0.0226;

  /** Bore (internal) diameter in meters. */
  private double boreDiameter = 0.00665;

  /** Tip (bottom) wall thickness in meters. */
  private double tipThickness = 0.005;

  // ====================== Material inputs ======================
  /** Material density in kg/m3 (e.g. 316SS ~ 7960). */
  private double materialDensity = 7960.0;

  /** Material modulus of elasticity at temperature in Pa (e.g. 316SS ~ 1.93e11). */
  private double elasticModulus = 1.93e11;

  /** Allowable static (primary membrane + bending) stress in Pa. */
  private double allowableStaticStress = 1.38e8;

  /** Allowable fatigue stress amplitude in Pa (PTC 19.3 Class A/B endurance limit). */
  private double allowableFatigueStress = 4.83e7;

  // ====================== Process inputs ======================
  /** Fluid density at the thermowell in kg/m3. */
  private double fluidDensity = 50.0;

  /** Free-stream fluid velocity in m/s. */
  private double fluidVelocity = 20.0;

  /** Fluid dynamic viscosity in Pa-s. */
  private double fluidViscosity = 1.5e-5;

  /** Process pressure in Pa absolute. */
  private double processPressure = 7.0e6;

  /** Fillet radius at the root of the shank in meters. */
  private double filletRadius = 0.0;

  /** Average density of the temperature sensor in kg/m3. */
  private double sensorDensity = 2700.0;

  /** Stress concentration factor at the root for cyclic stress. */
  private double stressConcentrationFactor = 2.2;

  /** Structural damping ratio. */
  private static final double DAMPING_RATIO = 0.0005;

  // ====================== Correction factors ======================
  /** True when the correction factors were given by the user instead of being calculated from the geometry. */
  private boolean userCorrectionFactors = false;

  /** Root compliance correction (PTC 19.3 Hc). */
  private double mountingComplianceFactor = 1.0;

  /** Added fluid and sensor mass correction (PTC 19.3 Ha). */
  private double fluidMassFactor = 1.0;

  /** Shank shape correction (PTC 19.3 Hf). */
  private double geometryFactor = 1.0;

  /** Drag coefficient for steady drag force. */
  private double dragCoefficient = 1.4;

  /** Lift coefficient for oscillating (vortex) force. */
  private double liftCoefficient = 1.0;

  /** Drag coefficient for the oscillating in-line force. */
  private double oscillatingDragCoefficient = 0.1;

  // ====================== Results ======================
  private double reynoldsNumber = 0.0;
  private double strouhalNumber = 0.0;
  private double vortexSheddingFrequency = 0.0;
  private double naturalFrequency = 0.0;
  private double installedNaturalFrequency = 0.0;
  private double frequencyRatio = 0.0;
  private double scrutonNumber = 0.0;
  private double magnificationFactor = 0.0;
  private double staticStress = 0.0;
  private double dynamicStress = 0.0;
  private double maxAllowablePressure = 0.0;
  private double permittedFrequencyRatio = 0.0;
  private double inLineResonanceStress = 0.0;
  private boolean inLineResonanceSuppressed = false;

  private boolean frequencyCheckPassed = false;
  private boolean dynamicStressCheckPassed = false;
  private boolean staticStressCheckPassed = false;
  private boolean hydrostaticCheckPassed = false;

  /** Upper frequency ratio limit; reduced to 0.4 when in-line resonance cannot be tolerated. */
  private double frequencyRatioLimit = 0.8;

  /**
   * Default constructor for ThermowellDesignCalculator.
   */
  public ThermowellDesignCalculator() {
  }

  /**
   * Sets the thermowell geometry.
   *
   * @param lengthM unsupported length in meters (must be &gt; 0)
   * @param rootDiameterM root outside diameter in meters (must be &gt; bore)
   * @param tipDiameterM tip outside diameter in meters (must be &gt; bore)
   * @param boreDiameterM bore diameter in meters (must be &ge; 0)
   * @param tipThicknessM tip wall thickness in meters (must be &gt; 0)
   */
  public void setGeometry(double lengthM, double rootDiameterM, double tipDiameterM, double boreDiameterM,
      double tipThicknessM) {
    this.length = lengthM;
    this.rootDiameter = rootDiameterM;
    this.tipDiameter = tipDiameterM;
    this.boreDiameter = boreDiameterM;
    this.tipThickness = tipThicknessM;
  }

  /**
   * Sets the thermowell material properties.
   *
   * @param density material density in kg/m3 (must be &gt; 0)
   * @param modulusPa modulus of elasticity in Pa (must be &gt; 0)
   * @param allowableStaticPa allowable static stress in Pa (must be &gt; 0)
   * @param allowableFatiguePa allowable fatigue stress amplitude in Pa (must be &gt; 0)
   */
  public void setMaterial(double density, double modulusPa, double allowableStaticPa, double allowableFatiguePa) {
    this.materialDensity = density;
    this.elasticModulus = modulusPa;
    this.allowableStaticStress = allowableStaticPa;
    this.allowableFatigueStress = allowableFatiguePa;
  }

  /**
   * Sets the process (fluid) conditions at the thermowell.
   *
   * @param density fluid density in kg/m3 (must be &gt; 0)
   * @param velocity free-stream velocity in m/s (must be &ge; 0)
   * @param viscosity dynamic viscosity in Pa-s (must be &gt; 0)
   * @param pressurePa process pressure in Pa absolute (must be &ge; 0)
   */
  public void setProcessConditions(double density, double velocity, double viscosity, double pressurePa) {
    this.fluidDensity = density;
    this.fluidVelocity = velocity;
    this.fluidViscosity = viscosity;
    this.processPressure = pressurePa;
  }

  /**
   * Sets the process conditions from a stream flowing past the thermowell. The velocity is the mass flow divided by the
   * mixture density and the flow area, which for two-phase flow is the no-slip mixture velocity; slug impact loads are
   * not evaluated.
   *
   * @param stream stream at the thermowell; it is not modified
   * @param flowDiameter inside diameter of the pipe in meters
   * @return false if the stream has no fluid or the diameter is not positive
   */
  public boolean setProcessConditions(StreamInterface stream, double flowDiameter) {
    if (stream == null || stream.getThermoSystem() == null || !(flowDiameter > 0.0)) {
      return false;
    }
    SystemInterface fluid = stream.getThermoSystem().clone();
    fluid.initProperties();
    double density = fluid.getDensity("kg/m3");
    double velocity = fluid.getFlowRate("kg/sec") / (density * Math.PI / 4.0 * flowDiameter * flowDiameter);
    setProcessConditions(density, velocity, fluid.getViscosity("kg/msec"), fluid.getPressure("Pa"));
    return true;
  }

  /**
   * Creates the capacity constraints of this thermowell installed in a pipe, evaluated at the pipe outlet. The
   * frequency constraint value is the frequency ratio divided by the permitted ratio; the stress constraint value is
   * the largest stress or pressure utilization. Both are hard constraints with a limit of 1. Each evaluation overwrites
   * the process conditions and results of this calculator, so use one calculator per installed thermowell.
   *
   * @param name name of the thermowell, used in the constraint names
   * @param pipe pipe the thermowell is installed in
   * @return new constraints keyed by name
   */
  public Map<String, CapacityConstraint> createCapacityConstraints(String name, Pipeline pipe) {
    Map<String, CapacityConstraint> constraints = new LinkedHashMap<>();
    CapacityConstraint frequency = newConstraint("thermowellFrequency:" + name,
        "Wake frequency ratio divided by the permitted ratio")
        .setValueSupplier(() -> evaluateAtOutlet(pipe) ? frequencyRatio / permittedFrequencyRatio : Double.NaN);
    CapacityConstraint stress = newConstraint("thermowellStress:" + name,
        "Thermowell stress and external pressure utilization")
        .setValueSupplier(() -> evaluateAtOutlet(pipe) ? getStressUtilization() : Double.NaN);
    constraints.put(frequency.getName(), frequency);
    constraints.put(stress.getName(), stress);
    return constraints;
  }

  /**
   * Creates a hard capacity constraint with a limit of one.
   *
   * @param constraintName constraint name
   * @param description constraint description
   * @return the new constraint
   */
  private static CapacityConstraint newConstraint(String constraintName, String description) {
    return new CapacityConstraint(constraintName, "-", CapacityConstraint.ConstraintType.HARD).setDesignValue(1.0)
        .setMaxValue(1.0).setWarningThreshold(0.9).setDescription(description);
  }

  /**
   * Runs the calculation at the pipe outlet conditions.
   *
   * @param pipe pipe the thermowell is installed in
   * @return false if the pipe outlet cannot be evaluated
   */
  private boolean evaluateAtOutlet(Pipeline pipe) {
    if (!setProcessConditions(pipe.getOutletStream(), pipe.getDiameter())) {
      return false;
    }
    calcAll();
    return true;
  }

  /**
   * Overrides the frequency-correction factors that are otherwise calculated from the geometry.
   *
   * @param mountingCompliance root compliance factor Hc (0-1)
   * @param fluidMass added fluid and sensor mass factor Ha (0-1)
   * @param geometry shank shape factor Hf
   */
  public void setCorrectionFactors(double mountingCompliance, double fluidMass, double geometry) {
    this.mountingComplianceFactor = mountingCompliance;
    this.fluidMassFactor = fluidMass;
    this.geometryFactor = geometry;
    this.userCorrectionFactors = true;
  }

  /**
   * Sets the fillet radius at the root of the shank, used in the calculated root compliance factor.
   *
   * @param radiusM fillet radius in meters (must be &ge; 0)
   */
  public void setFilletRadius(double radiusM) {
    this.filletRadius = radiusM;
  }

  /**
   * Sets the average density of the temperature sensor, used in the calculated sensor mass factor.
   *
   * @param density sensor density in kg/m3 (must be &ge; 0)
   */
  public void setSensorDensity(double density) {
    this.sensorDensity = density;
  }

  /**
   * Sets the stress concentration factor at the root for the cyclic stress.
   *
   * @param factor stress concentration factor (must be &ge; 1)
   */
  public void setStressConcentrationFactor(double factor) {
    this.stressConcentrationFactor = factor;
  }

  /**
   * Computes the Strouhal number as a function of Reynolds number using the standard subcritical plateau value with the
   * PTC 19.3 low-Reynolds correction.
   *
   * @param re Reynolds number (must be &gt; 0)
   * @return Strouhal number (dimensionless)
   */
  private double computeStrouhal(double re) {
    if (re < 1.0) {
      return 0.2;
    }
    // Subcritical bluff-body plateau ~0.22 with a mild Reynolds correction.
    double s = 0.22 * (1.0 - 19.7 / re);
    if (s < 0.18) {
      s = 0.18;
    }
    if (s > 0.22) {
      s = 0.22;
    }
    return s;
  }

  /**
   * Calculates the shank shape, mass and root compliance correction factors from the geometry.
   */
  private void calcCorrectionFactors() {
    double meanDiameter = 0.5 * (rootDiameter + tipDiameter);
    double taper = 1.0 - tipDiameter / rootDiameter;
    double exponent = 3.0 * (1.0 - 0.8 * boreDiameter / meanDiameter);
    geometryFactor = 0.99 * (1.0 + taper + taper * taper) / (1.0 + 1.1 * Math.pow(meanDiameter / length, exponent));

    double fluidFactor = 1.0 - fluidDensity / (2.0 * materialDensity);
    double boreRatio = meanDiameter / boreDiameter;
    double sensorFactor = boreDiameter > 0.0
        ? 1.0 - sensorDensity / (2.0 * materialDensity) / (boreRatio * boreRatio - 1.0)
        : 1.0;
    fluidMassFactor = fluidFactor * sensorFactor;

    double fillet = 1.0 + 1.5 * filletRadius / rootDiameter;
    mountingComplianceFactor = 1.0 - 0.61 * (rootDiameter / length) / (fillet * fillet);
  }

  /**
   * Resonant magnification of a cyclic force, limited by structural damping.
   *
   * @param ratio forcing frequency divided by the installed natural frequency
   * @return magnification factor (dimensionless)
   */
  private double magnification(double ratio) {
    double limit = 1.0 / (2.0 * DAMPING_RATIO);
    double detuning = Math.abs(1.0 - ratio * ratio);
    return detuning * limit > 1.0 ? 1.0 / detuning : limit;
  }

  /**
   * Runs the full thermowell calculation and the four PTC 19.3 acceptance checks.
   */
  public void calcAll() {
    // --- Section properties ---
    double meanDiameter = 0.5 * (rootDiameter + tipDiameter);
    double area = Math.PI / 4.0 * (meanDiameter * meanDiameter - boreDiameter * boreDiameter);
    double inertia = Math.PI / 64.0 * (Math.pow(meanDiameter, 4) - Math.pow(boreDiameter, 4));
    double massPerLength = materialDensity * area;

    // --- Vortex shedding (use tip diameter as the characteristic dimension) ---
    reynoldsNumber = fluidDensity * fluidVelocity * tipDiameter / fluidViscosity;
    strouhalNumber = computeStrouhal(reynoldsNumber);
    vortexSheddingFrequency = strouhalNumber * fluidVelocity / tipDiameter;

    // --- Natural frequency (cantilever, mode 1) with corrections ---
    naturalFrequency = (BETA1 * BETA1 / (2.0 * Math.PI))
        * Math.sqrt(elasticModulus * inertia / (massPerLength * Math.pow(length, 4)));
    if (!userCorrectionFactors) {
      calcCorrectionFactors();
    }
    installedNaturalFrequency = mountingComplianceFactor * fluidMassFactor * geometryFactor * naturalFrequency;
    frequencyRatio = installedNaturalFrequency > 0.0 ? vortexSheddingFrequency / installedNaturalFrequency : 0.0;

    // --- Scruton number (mass-damping parameter) ---
    double tipBoreRatio = boreDiameter / tipDiameter;
    scrutonNumber = Math.PI * Math.PI * DAMPING_RATIO * materialDensity / fluidDensity
        * (1.0 - tipBoreRatio * tipBoreRatio);

    // --- Root stress per unit of distributed pressure load on the shank ---
    double boreRootRatio = boreDiameter / rootDiameter;
    double loadToStress = 16.0 * length * length
        / (3.0 * Math.PI * rootDiameter * rootDiameter * (1.0 - Math.pow(boreRootRatio, 4)))
        * (1.0 + 2.0 * tipDiameter / rootDiameter);
    double dynamicPressure = 0.5 * fluidDensity * fluidVelocity * fluidVelocity;

    // --- In-line resonance (shedding at half the natural frequency) and the permitted frequency ratio ---
    inLineResonanceSuppressed = scrutonNumber > 2.5 && reynoldsNumber < 1.0e5;
    double inLineVelocity = tipDiameter * installedNaturalFrequency / (2.0 * strouhalNumber);
    inLineResonanceStress = stressConcentrationFactor * loadToStress * magnification(1.0) * oscillatingDragCoefficient
        * 0.5 * fluidDensity * inLineVelocity * inLineVelocity;
    permittedFrequencyRatio = inLineResonanceSuppressed || inLineResonanceStress < allowableFatigueStress
        ? frequencyRatioLimit
        : Math.min(frequencyRatioLimit, 0.4);
    frequencyCheckPassed = frequencyRatio < permittedFrequencyRatio;

    // --- Steady-state stress at the root: pressure (radial, tangential, axial) plus drag bending, von Mises ---
    double b2 = boreRootRatio * boreRootRatio;
    double radial = processPressure;
    double tangential = processPressure * (1.0 + b2) / (1.0 - b2);
    double maxAxial = loadToStress * dragCoefficient * dynamicPressure + processPressure / (1.0 - b2);
    staticStress = Math.sqrt(
        (Math.pow(maxAxial - radial, 2) + Math.pow(maxAxial - tangential, 2) + Math.pow(tangential - radial, 2)) / 2.0);
    staticStressCheckPassed = staticStress < 1.5 * allowableStaticStress;

    // --- Cyclic stress: in-line drag and transverse lift, each resonantly amplified ---
    magnificationFactor = magnification(frequencyRatio);
    double liftStress = loadToStress * magnificationFactor * liftCoefficient * dynamicPressure;
    double inLineStress = loadToStress * magnification(2.0 * frequencyRatio) * oscillatingDragCoefficient
        * dynamicPressure;
    dynamicStress = stressConcentrationFactor * Math.hypot(inLineStress, liftStress);
    dynamicStressCheckPassed = dynamicStress < allowableFatigueStress;

    // --- External pressure rating: lesser of the shank and the tip ---
    double shankRating = 0.66 * allowableStaticStress
        * (2.167 * (tipDiameter - boreDiameter) / (2.0 * tipDiameter) - 0.0833);
    double tipRating = allowableStaticStress / 0.13 * Math.pow(tipThickness / boreDiameter, 2);
    maxAllowablePressure = Math.min(shankRating, tipRating);
    hydrostaticCheckPassed = processPressure < maxAllowablePressure;

    logger.debug("Thermowell calc: Re={}, fs={} Hz, fnc={} Hz, fr={}", reynoldsNumber, vortexSheddingFrequency,
        installedNaturalFrequency, frequencyRatio);
  }

  /**
   * Returns whether all four PTC 19.3 acceptance checks pass.
   *
   * @return true if the thermowell design is acceptable
   */
  public boolean isDesignAcceptable() {
    return frequencyCheckPassed && dynamicStressCheckPassed && staticStressCheckPassed && hydrostaticCheckPassed;
  }

  /**
   * Returns the calculated Reynolds number.
   *
   * @return Reynolds number (dimensionless)
   */
  public double getReynoldsNumber() {
    return reynoldsNumber;
  }

  /**
   * Returns the calculated Strouhal number.
   *
   * @return Strouhal number (dimensionless)
   */
  public double getStrouhalNumber() {
    return strouhalNumber;
  }

  /**
   * Returns the vortex shedding frequency.
   *
   * @return vortex shedding frequency in Hz
   */
  public double getVortexSheddingFrequency() {
    return vortexSheddingFrequency;
  }

  /**
   * Returns the uncorrected natural frequency.
   *
   * @return natural frequency in Hz
   */
  public double getNaturalFrequency() {
    return naturalFrequency;
  }

  /**
   * Returns the installed (corrected) natural frequency.
   *
   * @return installed natural frequency in Hz
   */
  public double getInstalledNaturalFrequency() {
    return installedNaturalFrequency;
  }

  /**
   * Returns the frequency ratio (shedding frequency / installed natural frequency).
   *
   * @return frequency ratio (dimensionless)
   */
  public double getFrequencyRatio() {
    return frequencyRatio;
  }

  /**
   * Returns the Scruton number (mass-damping parameter).
   *
   * @return Scruton number (dimensionless)
   */
  public double getScrutonNumber() {
    return scrutonNumber;
  }

  /**
   * Returns the frequency ratio permitted at the calculated conditions.
   *
   * @return permitted frequency ratio (dimensionless)
   */
  public double getPermittedFrequencyRatio() {
    return permittedFrequencyRatio;
  }

  /**
   * Returns whether in-line resonance is suppressed by damping (Scruton number above 2.5 and Reynolds number below
   * 1e5).
   *
   * @return true if in-line resonance is suppressed
   */
  public boolean isInLineResonanceSuppressed() {
    return inLineResonanceSuppressed;
  }

  /**
   * Returns the cyclic stress that would act if the flow dwelt at the in-line resonance.
   *
   * @return in-line resonance stress amplitude in Pa
   */
  public double getInLineResonanceStress() {
    return inLineResonanceStress;
  }

  /**
   * Returns the largest ratio of the steady-state stress, the cyclic stress and the external pressure to their limits.
   *
   * @return stress and pressure utilization (1.0 = at the limit)
   */
  public double getStressUtilization() {
    return Math.max(Math.max(staticStress / (1.5 * allowableStaticStress), dynamicStress / allowableFatigueStress),
        processPressure / maxAllowablePressure);
  }

  /**
   * Returns the calculated static stress at the root.
   *
   * @return von Mises steady-state stress in Pa, compared with 1.5 times the allowable static stress
   */
  public double getStaticStress() {
    return staticStress;
  }

  /**
   * Returns the calculated peak dynamic (oscillating) stress.
   *
   * @return dynamic stress in Pa
   */
  public double getDynamicStress() {
    return dynamicStress;
  }

  /**
   * Returns the maximum allowable external (hydrostatic) pressure of the tip.
   *
   * @return maximum allowable pressure in Pa
   */
  public double getMaxAllowablePressure() {
    return maxAllowablePressure;
  }

  /**
   * Returns whether the frequency-limit check passed.
   *
   * @return true if shedding frequency is sufficiently below the natural frequency
   */
  public boolean isFrequencyCheckPassed() {
    return frequencyCheckPassed;
  }

  /**
   * Returns whether the dynamic-stress check passed.
   *
   * @return true if the dynamic stress is below the allowable fatigue stress
   */
  public boolean isDynamicStressCheckPassed() {
    return dynamicStressCheckPassed;
  }

  /**
   * Returns whether the static-stress check passed.
   *
   * @return true if the static stress is below the allowable static stress
   */
  public boolean isStaticStressCheckPassed() {
    return staticStressCheckPassed;
  }

  /**
   * Returns whether the hydrostatic (external pressure) check passed.
   *
   * @return true if the process pressure is below the tip pressure rating
   */
  public boolean isHydrostaticCheckPassed() {
    return hydrostaticCheckPassed;
  }

  /**
   * Sets the upper frequency-ratio limit (default 0.8). The permitted ratio is further reduced to 0.4 when in-line
   * resonance is neither suppressed nor tolerable; set 0.4 to always use that limit.
   *
   * @param limit frequency-ratio limit (must be &gt; 0)
   */
  public void setFrequencyRatioLimit(double limit) {
    this.frequencyRatioLimit = limit;
  }

  /**
   * Serializes the calculated results to a pretty-printed JSON string.
   *
   * @return JSON representation of the calculation results
   */
  public String toJson() {
    return new GsonBuilder().setPrettyPrinting().create().toJson(this);
  }
}
