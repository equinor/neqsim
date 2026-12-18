package neqsim.pvtsimulation.flowassurance;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import org.ejml.simple.SimpleMatrix;
import neqsim.thermo.characterization.PCSAFTPseudoComponent;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;

/**
 * Precipitant titration of an asphaltene-containing liquid with the PC-SAFT equation of state.
 *
 * <p>
 * The class describes the classical stability experiment: an oil or model oil is diluted with a precipitant such as
 * n-heptane until an asphaltene-rich liquid phase separates. Asphaltene precipitation is treated as liquid-liquid
 * equilibrium, the approach of Chapman and co-workers. Solvents and the precipitant are database components; oil
 * fractions, the asphaltene and an optional additive (dispersant, inhibitor or polymer) are
 * {@link PCSAFTPseudoComponent} objects.
 * </p>
 *
 * <p>
 * An additive acts here only through its segment parameters and its binary interaction parameters. That is the bulk
 * solvency effect of the additive. Specific asphaltene-additive association and adsorption on asphaltene aggregates are
 * not part of this model, so the effect of a dispersant at parts-per-million dose is underestimated unless those
 * interactions are represented by fitted binary interaction parameters. Asphaltene and additive parameters have to be
 * fitted to measured onset data of the actual materials.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PCSAFTAsphalteneTitration implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Largest precipitant mass fraction searched for an onset. */
  private static final double MAXIMUM_PRECIPITANT_MASS_FRACTION = 0.98;

  /** Temperature of the titration in kelvin. */
  private final double temperatureK;

  /** Pressure of the titration in bara. */
  private final double pressureBara;

  /** Mass of each database solvent in kg. */
  private final Map<String, Double> solventMassKg = new LinkedHashMap<String, Double>();

  /** Oil fractions described by PC-SAFT segment parameters. */
  private final List<PCSAFTPseudoComponent> fractions = new ArrayList<PCSAFTPseudoComponent>();

  /** Mass of each oil fraction in kg. */
  private final List<Double> fractionMassKg = new ArrayList<Double>();

  /** Binary interaction parameters as component name pairs. */
  private final List<String[]> interactionPairs = new ArrayList<String[]>();

  /** Binary interaction parameter values in the order of the pairs. */
  private final List<Double> interactionValues = new ArrayList<Double>();

  /** Asphaltene pseudo-component. */
  private PCSAFTPseudoComponent asphaltene;

  /** Asphaltene mass in kg. */
  private double asphalteneMassKg = Double.NaN;

  /** Additive pseudo-component, null when no additive is present. */
  private PCSAFTPseudoComponent additive;

  /** Additive mass in kg. */
  private double additiveMassKg;

  /** Database name of the precipitant. */
  private String precipitant;

  /** Tolerance of the onset search in precipitant mass fraction. */
  private double onsetTolerance = 5.0e-4;

  /**
   * Creates a titration at a temperature and pressure.
   *
   * @param temperatureK temperature in kelvin, larger than 0
   * @param pressureBara pressure in bara, larger than 0
   * @throws IllegalArgumentException if temperature or pressure is not positive
   */
  public PCSAFTAsphalteneTitration(double temperatureK, double pressureBara) {
    if (!(temperatureK > 0.0) || !(pressureBara > 0.0)) {
      throw new IllegalArgumentException("Temperature and pressure must be positive");
    }
    this.temperatureK = temperatureK;
    this.pressureBara = pressureBara;
  }

  /**
   * Adds a solvent from the component database, for example toluene.
   *
   * @param componentName database component name
   * @param massKg mass in kg, larger than 0
   * @return this titration
   * @throws IllegalArgumentException if the mass is not positive
   */
  public PCSAFTAsphalteneTitration addSolvent(String componentName, double massKg) {
    requirePositive("solvent mass", massKg);
    solventMassKg.put(componentName, Double.valueOf(massKg));
    return this;
  }

  /**
   * Adds an oil fraction described by PC-SAFT segment parameters, for example saturates or aromatics plus resins.
   *
   * @param fraction oil fraction
   * @param massKg mass in kg, larger than 0
   * @return this titration
   * @throws IllegalArgumentException if the mass is not positive
   */
  public PCSAFTAsphalteneTitration addFraction(PCSAFTPseudoComponent fraction, double massKg) {
    requirePositive("fraction mass", massKg);
    fractions.add(fraction);
    fractionMassKg.add(Double.valueOf(massKg));
    return this;
  }

  /**
   * Sets the asphaltene.
   *
   * @param asphaltene asphaltene pseudo-component with parameters fitted to measured onset data
   * @param massKg asphaltene mass in kg, larger than 0
   * @return this titration
   * @throws IllegalArgumentException if the mass is not positive
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP2", justification = "PCSAFTPseudoComponent is immutable: a final class with only final fields, and addTo changes the fluid, not the component")
  public PCSAFTAsphalteneTitration setAsphaltene(PCSAFTPseudoComponent asphaltene, double massKg) {
    requirePositive("asphaltene mass", massKg);
    this.asphaltene = asphaltene;
    this.asphalteneMassKg = massKg;
    return this;
  }

  /**
   * Sets the precipitant, a database component such as n-heptane or n-pentane.
   *
   * @param componentName database component name
   * @return this titration
   */
  public PCSAFTAsphalteneTitration setPrecipitant(String componentName) {
    this.precipitant = componentName;
    return this;
  }

  /**
   * Sets an additive such as a dispersant, an inhibitor or a polymer. A mass of 0 removes the additive.
   *
   * @param additive additive pseudo-component
   * @param massKg additive mass in kg, not negative
   * @return this titration
   * @throws IllegalArgumentException if the mass is negative
   */
  public PCSAFTAsphalteneTitration setAdditive(PCSAFTPseudoComponent additive, double massKg) {
    if (!(massKg >= 0.0) || Double.isInfinite(massKg)) {
      throw new IllegalArgumentException("Additive mass must be finite and not negative, got " + massKg);
    }
    this.additive = massKg > 0.0 ? additive : null;
    this.additiveMassKg = massKg;
    return this;
  }

  /**
   * Sets a binary interaction parameter between two components.
   *
   * <p>
   * Use the name a component has in the fluid: the database name for solvents and the precipitant, and
   * {@link PCSAFTPseudoComponent#getComponentName()} for pseudo-components. A pair with a component that is not in the
   * fluid, for example the additive when its mass is 0, is ignored.
   * </p>
   *
   * @param componentName1 name of the first component
   * @param componentName2 name of the second component
   * @param kij binary interaction parameter
   * @return this titration
   */
  public PCSAFTAsphalteneTitration setBinaryInteraction(String componentName1, String componentName2, double kij) {
    interactionPairs.add(new String[] {componentName1, componentName2});
    interactionValues.add(Double.valueOf(kij));
    return this;
  }

  /**
   * Sets the tolerance of the onset search.
   *
   * @param tolerance tolerance in precipitant mass fraction, larger than 0
   * @return this titration
   * @throws IllegalArgumentException if the tolerance is not positive
   */
  public PCSAFTAsphalteneTitration setOnsetTolerance(double tolerance) {
    requirePositive("onset tolerance", tolerance);
    this.onsetTolerance = tolerance;
    return this;
  }

  /**
   * Builds the PC-SAFT fluid for an amount of precipitant, with segment parameters and binary interaction parameters
   * set. The fluid is not flashed.
   *
   * @param precipitantMassKg added precipitant mass in kg, not negative
   * @return PC-SAFT fluid at the titration temperature and pressure
   * @throws IllegalStateException if the asphaltene, the precipitant or the solvent is not set
   * @throws IllegalArgumentException if the precipitant mass is negative
   */
  public SystemInterface createFluid(double precipitantMassKg) {
    checkSetup();
    if (!(precipitantMassKg >= 0.0) || Double.isInfinite(precipitantMassKg)) {
      throw new IllegalArgumentException("Precipitant mass must be finite and not negative");
    }
    SystemInterface fluid = new SystemPCSAFT(temperatureK, pressureBara);
    for (Map.Entry<String, Double> solvent : solventMassKg.entrySet()) {
      fluid.addComponent(solvent.getKey(), solvent.getValue().doubleValue(), "kg/sec");
    }
    if (precipitantMassKg > 0.0) {
      fluid.addComponent(precipitant, precipitantMassKg, "kg/sec");
    }
    for (int i = 0; i < fractions.size(); i++) {
      fractions.get(i).addMassTo(fluid, fractionMassKg.get(i).doubleValue());
    }
    asphaltene.addMassTo(fluid, asphalteneMassKg);
    if (additive != null) {
      additive.addMassTo(fluid, additiveMassKg);
    }
    fluid.setMixingRule(2);
    for (int i = 0; i < interactionPairs.size(); i++) {
      String[] pair = interactionPairs.get(i);
      if (fluid.getPhase(0).hasComponent(pair[0]) && fluid.getPhase(0).hasComponent(pair[1])) {
        fluid.setBinaryInteractionParameter(pair[0], pair[1], interactionValues.get(i).doubleValue());
      }
    }
    return fluid;
  }

  /**
   * Calculates the fraction of the asphaltene that separates into an asphaltene-rich liquid phase.
   *
   * <p>
   * The homogeneous liquid is first tested for stability against asphaltene-rich trial phases (tangent plane
   * criterion). When it is unstable, the two-liquid equilibrium is found by minimising the Gibbs energy. A vapour phase
   * is not considered, so the pressure has to be above the bubble point of the mixture.
   * </p>
   *
   * @param precipitantMassKg added precipitant mass in kg, not negative
   * @return precipitated asphaltene divided by total asphaltene, 0 when the liquid stays homogeneous
   */
  public double calcPrecipitatedFraction(double precipitantMassKg) {
    SystemInterface fluid = createFluid(precipitantMassKg);
    fluid.setNumberOfPhases(1);
    fluid.init(0);
    int count = fluid.getPhase(0).getNumberOfComponents();
    int asphalteneIndex = fluid.getPhase(0).getComponent(asphaltene.getComponentName()).getComponentNumber();
    double[] feed = new double[count];
    for (int i = 0; i < count; i++) {
      feed[i] = fluid.getPhase(0).getComponent(i).getz();
    }
    double[] feedLogFugacity = logFugacityCoefficients(fluid, feed);
    double[] trial = findUnstableTrialPhase(fluid, feed, feedLogFugacity, asphalteneIndex);
    if (trial == null) {
      return 0.0;
    }
    return solveTwoLiquid(fluid, feed, feedLogFugacity, trial)[asphalteneIndex];
  }

  /**
   * Finds the precipitant mass fraction at which an asphaltene-rich phase first separates.
   *
   * @return precipitant mass divided by total mass at the onset; 0 when the liquid is unstable without precipitant; NaN
   * when no phase separates up to a precipitant mass fraction of 0.98
   */
  public double calcOnsetPrecipitantMassFraction() {
    if (isUnstable(0.0)) {
      return 0.0;
    }
    if (!isUnstable(MAXIMUM_PRECIPITANT_MASS_FRACTION)) {
      return Double.NaN;
    }
    double stable = 0.0;
    double unstable = MAXIMUM_PRECIPITANT_MASS_FRACTION;
    while (unstable - stable > onsetTolerance) {
      double middle = 0.5 * (stable + unstable);
      if (isUnstable(middle)) {
        unstable = middle;
      } else {
        stable = middle;
      }
    }
    return 0.5 * (stable + unstable);
  }

  /**
   * Returns the mass of the liquid before precipitant is added.
   *
   * @return mass of solvents, oil fractions, asphaltene and additive in kg
   */
  public double getBaseMassKg() {
    double mass = asphalteneMassKg + (additive == null ? 0.0 : additiveMassKg);
    for (Double value : solventMassKg.values()) {
      mass += value.doubleValue();
    }
    for (Double value : fractionMassKg) {
      mass += value.doubleValue();
    }
    return mass;
  }

  /**
   * Converts a precipitant mass fraction of the total mixture to a precipitant mass.
   *
   * @param massFraction precipitant mass divided by total mass, 0 to below 1
   * @return precipitant mass in kg
   */
  public double toPrecipitantMassKg(double massFraction) {
    return massFraction / (1.0 - massFraction) * getBaseMassKg();
  }

  /**
   * Tells whether an asphaltene-rich phase separates at a precipitant mass fraction.
   *
   * @param massFraction precipitant mass divided by total mass
   * @return true when part of the asphaltene separates
   */
  private boolean isUnstable(double massFraction) {
    return calcPrecipitatedFraction(toPrecipitantMassKg(massFraction)) > 1.0e-8;
  }

  /**
   * Searches for an asphaltene-rich trial phase that lowers the Gibbs energy of the homogeneous liquid.
   *
   * <p>
   * The tangent plane distance is minimised from three asphaltene-rich starting compositions with a damped Newton
   * method in the logarithm of the trial mole numbers. Every step has to lower the tangent plane distance, which keeps
   * the search stable for long chain molecules whose fugacity coefficient changes by many orders of magnitude with
   * composition. The liquid is unstable as soon as a trial phase with a negative tangent plane distance is found.
   * </p>
   *
   * @param fluid PC-SAFT fluid used to evaluate fugacity coefficients
   * @param feed mole fractions of the homogeneous liquid
   * @param feedLogFugacity logarithm of the fugacity coefficients of the homogeneous liquid
   * @param asphalteneIndex component index of the asphaltene
   * @return mole fractions of a trial phase with negative tangent plane distance, or null when the liquid is stable
   */
  private double[] findUnstableTrialPhase(SystemInterface fluid, double[] feed, double[] feedLogFugacity,
      int asphalteneIndex) {
    int count = feed.length;
    double[] reference = new double[count];
    for (int i = 0; i < count; i++) {
      reference[i] = Math.log(feed[i]) + feedLogFugacity[i];
    }
    double[] startFractions = {0.1, 0.4, 0.8};
    for (double start : startFractions) {
      double[] logTrial = new double[count];
      for (int i = 0; i < count; i++) {
        logTrial[i] = Math.log(i == asphalteneIndex ? start : feed[i] * (1.0 - start) / (1.0 - feed[asphalteneIndex]));
      }
      double[] residual = stationarity(fluid, logTrial, reference);
      double distance = tangentPlaneDistance(logTrial, residual);
      for (int iteration = 0; iteration < 200 && distance >= -1.0e-9; iteration++) {
        if (maxAbs(residual) < 1.0e-9) {
          break;
        }
        double[][] jacobian = new double[count][count];
        for (int j = 0; j < count; j++) {
          double[] shifted = logTrial.clone();
          shifted[j] += 1.0e-6;
          double[] shiftedResidual = stationarity(fluid, shifted, reference);
          for (int i = 0; i < count; i++) {
            jacobian[i][j] = (shiftedResidual[i] - residual[i]) / 1.0e-6;
          }
        }
        double[] weights = new double[count];
        for (int i = 0; i < count; i++) {
          weights[i] = Math.exp(logTrial[i]);
        }
        double[] step = descentStep(jacobian, residual, weights);
        boolean improved = false;
        double length = 1.0;
        for (int attempt = 0; attempt < 40 && !improved; attempt++) {
          double[] candidate = new double[count];
          for (int i = 0; i < count; i++) {
            candidate[i] = logTrial[i] + length * step[i];
          }
          double[] candidateResidual = stationarity(fluid, candidate, reference);
          double candidateDistance = tangentPlaneDistance(candidate, candidateResidual);
          if (candidateDistance < distance) {
            logTrial = candidate;
            residual = candidateResidual;
            distance = candidateDistance;
            improved = true;
          } else {
            length *= 0.5;
          }
        }
        if (!improved) {
          break;
        }
      }
      if (distance < -1.0e-9) {
        double[] trial = new double[count];
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
          trial[i] = Math.exp(logTrial[i]);
          sum += trial[i];
        }
        for (int i = 0; i < count; i++) {
          trial[i] /= sum;
        }
        return trial;
      }
    }
    return null;
  }

  /**
   * Evaluates the stationarity residual of the tangent plane distance.
   *
   * @param fluid PC-SAFT fluid used to evaluate fugacity coefficients
   * @param logTrial logarithm of the trial mole numbers
   * @param reference logarithm of mole fraction plus fugacity coefficient of the homogeneous liquid
   * @return residual ln W + ln phi(W) - reference for each component; not finite values are replaced by a large number
   */
  private static double[] stationarity(SystemInterface fluid, double[] logTrial, double[] reference) {
    double[] trial = new double[logTrial.length];
    for (int i = 0; i < trial.length; i++) {
      trial[i] = Math.exp(logTrial[i]);
    }
    double[] logFugacity = logFugacityCoefficients(fluid, trial);
    double[] residual = new double[trial.length];
    for (int i = 0; i < trial.length; i++) {
      residual[i] = logTrial[i] + logFugacity[i] - reference[i];
      if (Double.isNaN(residual[i]) || Double.isInfinite(residual[i])) {
        residual[i] = 1.0e10;
      }
    }
    return residual;
  }

  /**
   * Evaluates the tangent plane distance of a trial phase.
   *
   * @param logTrial logarithm of the trial mole numbers
   * @param residual stationarity residual of the trial phase
   * @return tangent plane distance divided by RT; a negative value means the homogeneous liquid is unstable
   */
  private static double tangentPlaneDistance(double[] logTrial, double[] residual) {
    double distance = 1.0;
    for (int i = 0; i < logTrial.length; i++) {
      distance += Math.exp(logTrial[i]) * (residual[i] - 1.0);
    }
    return distance;
  }

  /**
   * Solves the two-liquid equilibrium by minimising the Gibbs energy.
   *
   * <p>
   * The unknowns are the fractions of each component that are in the asphaltene-rich phase. A damped Newton method on
   * the equality of chemical potentials is used, and every step has to lower the Gibbs energy. The search starts from a
   * small amount of the unstable trial phase, which has a lower Gibbs energy than the homogeneous liquid, so it cannot
   * return to the homogeneous solution.
   * </p>
   *
   * @param fluid PC-SAFT fluid used to evaluate fugacity coefficients
   * @param feed mole fractions of the total mixture
   * @param feedLogFugacity logarithm of the fugacity coefficients of the homogeneous liquid
   * @param trial mole fractions of an unstable trial phase
   * @return fraction of each component that is in the asphaltene-rich phase
   */
  private double[] solveTwoLiquid(SystemInterface fluid, double[] feed, double[] feedLogFugacity, double[] trial) {
    int count = feed.length;
    double homogeneous = 0.0;
    double amount = Double.POSITIVE_INFINITY;
    for (int i = 0; i < count; i++) {
      homogeneous += feed[i] * (Math.log(feed[i]) + feedLogFugacity[i]);
      amount = Math.min(amount, 0.5 * feed[i] / trial[i]);
    }
    double[] unknowns = new double[count];
    double[] difference = new double[count];
    double gibbs = Double.POSITIVE_INFINITY;
    for (int attempt = 0; attempt < 60 && !(gibbs < homogeneous); attempt++) {
      for (int i = 0; i < count; i++) {
        double split = amount * trial[i] / feed[i];
        unknowns[i] = Math.log(split / (1.0 - split));
      }
      gibbs = twoLiquidGibbs(fluid, feed, unknowns, difference);
      amount *= 0.5;
    }
    for (int iteration = 0; iteration < 300; iteration++) {
      if (maxAbs(difference) < 1.0e-9) {
        break;
      }
      double[][] jacobian = new double[count][count];
      double[] shiftedDifference = new double[count];
      for (int j = 0; j < count; j++) {
        double[] shifted = unknowns.clone();
        shifted[j] += 1.0e-6;
        twoLiquidGibbs(fluid, feed, shifted, shiftedDifference);
        for (int i = 0; i < count; i++) {
          jacobian[i][j] = (shiftedDifference[i] - difference[i]) / 1.0e-6;
        }
      }
      double[] weights = new double[count];
      for (int i = 0; i < count; i++) {
        double split = 1.0 / (1.0 + Math.exp(-unknowns[i]));
        weights[i] = feed[i] * split * (1.0 - split);
      }
      double[] step = descentStep(jacobian, difference, weights);
      boolean improved = false;
      double length = 1.0;
      for (int attempt = 0; attempt < 40 && !improved; attempt++) {
        double[] candidate = new double[count];
        for (int i = 0; i < count; i++) {
          candidate[i] = unknowns[i] + length * step[i];
        }
        double[] candidateDifference = new double[count];
        double candidateGibbs = twoLiquidGibbs(fluid, feed, candidate, candidateDifference);
        if (candidateGibbs < gibbs) {
          unknowns = candidate;
          difference = candidateDifference;
          gibbs = candidateGibbs;
          improved = true;
        } else {
          length *= 0.5;
        }
      }
      if (!improved) {
        break;
      }
    }
    double[] split = new double[count];
    for (int i = 0; i < count; i++) {
      split[i] = 1.0 / (1.0 + Math.exp(-unknowns[i]));
    }
    return split;
  }

  /**
   * Evaluates the Gibbs energy of a two-liquid state and the chemical potential differences between the phases.
   *
   * @param fluid PC-SAFT fluid used to evaluate fugacity coefficients
   * @param feed mole fractions of the total mixture
   * @param unknowns logit of the fraction of each component that is in the asphaltene-rich phase
   * @param difference receives the chemical potential in the rich phase minus the bulk phase, divided by RT
   * @return Gibbs energy of the two liquids divided by RT, per mole of total mixture; infinite when not finite
   */
  private static double twoLiquidGibbs(SystemInterface fluid, double[] feed, double[] unknowns, double[] difference) {
    int count = feed.length;
    double[] rich = new double[count];
    double[] bulk = new double[count];
    double richSum = 0.0;
    double bulkSum = 0.0;
    for (int i = 0; i < count; i++) {
      double split = 1.0 / (1.0 + Math.exp(-unknowns[i]));
      rich[i] = feed[i] * split;
      bulk[i] = feed[i] - rich[i];
      richSum += rich[i];
      bulkSum += bulk[i];
    }
    double[] richLogFugacity = logFugacityCoefficients(fluid, rich);
    double[] bulkLogFugacity = logFugacityCoefficients(fluid, bulk);
    double gibbs = 0.0;
    for (int i = 0; i < count; i++) {
      double richPotential = Math.log(rich[i] / richSum) + richLogFugacity[i];
      double bulkPotential = Math.log(bulk[i] / bulkSum) + bulkLogFugacity[i];
      difference[i] = richPotential - bulkPotential;
      gibbs += rich[i] * richPotential + bulk[i] * bulkPotential;
    }
    return Double.isNaN(gibbs) ? Double.POSITIVE_INFINITY : gibbs;
  }

  /**
   * Chooses a search direction that lowers the objective: the Newton direction when it is a descent direction, the
   * negative residual otherwise.
   *
   * @param jacobian derivative of the residual with respect to the unknowns
   * @param residual residual, the gradient of the objective divided by the weights
   * @param weights positive weights that turn the residual into the gradient of the objective
   * @return search direction
   */
  private static double[] descentStep(double[][] jacobian, double[] residual, double[] weights) {
    int count = residual.length;
    double[] step = new double[count];
    boolean newton = true;
    try {
      SimpleMatrix matrix = new SimpleMatrix(jacobian);
      SimpleMatrix rhs = new SimpleMatrix(count, 1);
      for (int i = 0; i < count; i++) {
        rhs.set(i, 0, -residual[i]);
      }
      SimpleMatrix solution = matrix.solve(rhs);
      double slope = 0.0;
      for (int i = 0; i < count; i++) {
        step[i] = solution.get(i, 0);
        slope += weights[i] * residual[i] * step[i];
        if (Double.isNaN(step[i]) || Double.isInfinite(step[i])) {
          newton = false;
        }
      }
      if (!(slope < 0.0)) {
        newton = false;
      }
    } catch (RuntimeException ex) {
      newton = false;
    }
    if (!newton) {
      for (int i = 0; i < count; i++) {
        step[i] = -residual[i];
      }
    }
    return step;
  }

  /**
   * Returns the largest magnitude in a vector.
   *
   * @param values vector
   * @return largest absolute value
   */
  private static double maxAbs(double[] values) {
    double max = 0.0;
    for (double value : values) {
      max = Math.max(max, Math.abs(value));
    }
    return max;
  }

  /**
   * Evaluates the logarithm of the liquid fugacity coefficients at a composition.
   *
   * @param fluid PC-SAFT fluid with one phase
   * @param moleNumbers composition; it is normalised before use
   * @return logarithm of the fugacity coefficient of each component
   */
  private static double[] logFugacityCoefficients(SystemInterface fluid, double[] moleNumbers) {
    double sum = 0.0;
    for (double value : moleNumbers) {
      sum += value;
    }
    for (int i = 0; i < moleNumbers.length; i++) {
      fluid.getPhase(0).getComponent(i).setx(moleNumbers[i] / sum);
    }
    fluid.setPhaseType(0, PhaseType.LIQUID);
    fluid.init(1, 0);
    double[] logFugacity = new double[moleNumbers.length];
    for (int i = 0; i < moleNumbers.length; i++) {
      logFugacity[i] = fluid.getPhase(0).getComponent(i).getLogFugacityCoefficient();
    }
    return logFugacity;
  }

  /**
   * Checks that the titration is completely defined.
   *
   * @throws IllegalStateException if the asphaltene, the precipitant or the solvent is not set
   */
  private void checkSetup() {
    if (asphaltene == null) {
      throw new IllegalStateException("Set the asphaltene with setAsphaltene(...) before a titration");
    }
    if (precipitant == null) {
      throw new IllegalStateException("Set the precipitant with setPrecipitant(...) before a titration");
    }
    if (solventMassKg.isEmpty() && fractions.isEmpty()) {
      throw new IllegalStateException("Add at least one solvent or oil fraction before a titration");
    }
  }

  /**
   * Checks that a value is positive and finite.
   *
   * @param quantity name of the quantity for the error message
   * @param value value to check
   * @throws IllegalArgumentException if the value is not positive and finite
   */
  private static void requirePositive(String quantity, double value) {
    if (!(value > 0.0) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("The " + quantity + " must be positive and finite, got " + value);
    }
  }
}
