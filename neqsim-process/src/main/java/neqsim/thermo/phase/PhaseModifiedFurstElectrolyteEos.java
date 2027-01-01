/*
 * PhaseModifiedFurstElectrolyteEos.java
 *
 * Created on 26. februar 2001, 17:54
 */

package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.mixingrule.EosMixingRuleHandler;
import neqsim.thermo.component.ComponentModifiedFurstElectrolyteEos;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;

/**
 * PhaseModifiedFurstElectrolyteEos class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhaseModifiedFurstElectrolyteEos extends PhaseSrkEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Largest remaining Newton step of a volume root, relative to the reduced density. */
  private static final double ROOT_STEP_TOLERANCE = 1.0e-8;

  /** Number of densities used to bracket a volume root. */
  private static final int ROOT_SCAN_POINTS = 200;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhaseModifiedFurstElectrolyteEos.class);

  /**
   * Enum for selecting dielectric constant mixing rules for mixed solvents.
   *
   * <p>
   * Molar averaging is the default. Both volume-based rules use constant critical-volume weights.
   * </p>
   */
  public enum DielectricMixingRule {
    /** Molar average: eps_mix = sum(x_i * eps_i). Standard NeqSim approach. Fully consistent. */
    MOLAR_AVERAGE,
    /**
     * Volume average: eps_mix = sum(phi_i * eps_i).
     */
    VOLUME_AVERAGE,
    /**
     * Looyenga: eps_mix^(1/3) = sum(phi_i * eps_i^(1/3)).
     */
    LOOYENGA
  }

  /** The dielectric constant mixing rule to use for mixed solvents. */
  private DielectricMixingRule dielectricMixingRule = DielectricMixingRule.MOLAR_AVERAGE;

  double gammaold = 0;
  double alphaLRdTdV = 0;
  double W = 0;
  double WT = 0;
  double WTT = 0;
  double eps = 0;
  double epsdV = 0;
  double epsdVdV = 0;
  double epsIonic = 0;
  double bornX = 0;
  double epsIonicdV = 0;
  double epsIonicdVdV = 0;
  double alphaLR2 = 0;
  double alphaLRdT = 0.0;
  double alphaLRdTdT = 0.0;
  double alphaLRdV = 0.0;
  double XLR = 0;
  double XLRdT = 0;
  double shieldingParameterdT = 0;
  double solventDiElectricConstant = 0;
  double solventDiElectricConstantdT = 0.0;
  double solventDiElectricConstantdTdT = 0;
  double shieldingParameter = 0;
  double gamma = 0;
  double diElectricConstantdV = 0;
  double diElectricConstantdVdV = 0;
  double alphaLRdVdV = 0;
  double diElectricConstantdT = 0;
  double diElectricConstantdTdT = 0.0;
  double diElectricConstantdTdV = 0;
  neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface electrolyteMixingRule;
  /** Species count at the last level-zero setup. Selecting a mixing rule replaces the interaction matrix. */
  private transient int initializedSpeciesCount;
  double sr2On = 1.0;
  double lrOn = 1.0;
  double bornOn = 1.0;
  // double gammLRdV=0.0;
  // PhaseInterface[] refPhase; // = new PhaseInterface[10];

  /**
   * Constructor for PhaseModifiedFurstElectrolyteEos.
   */
  public PhaseModifiedFurstElectrolyteEos() {
    electrolyteMixingRule = mixSelect.getElectrolyteMixingRule(this);
  }

  /**
   * Getter for the field <code>electrolyteMixingRule</code>.
   *
   * @return a {@link neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface} object
   */
  public neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface getElectrolyteMixingRule() {
    return electrolyteMixingRule;
  }

  /**
   * reInitFurstParam.
   */
  public void reInitFurstParam() {
    for (int k = 0; k < numberOfComponents; k++) {
      ((ComponentModifiedFurstElectrolyteEos) componentArray[k]).initFurstParam();
    }
    electrolyteMixingRule = mixSelect.getElectrolyteMixingRule(this);
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRule(MixingRuleTypeInterface mr) {
    initializedSpeciesCount = 0;
    super.setMixingRule(mr);
  }

  /** {@inheritDoc} */
  @Override
  public boolean needsReactiveFlashInitialization() {
    return initializedSpeciesCount != numberOfComponents;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * The ion mixing rule of this phase is bound to its handler, so the same handler is loaded again.
   * </p>
   */
  @Override
  EosMixingRuleHandler handlerForNewRule() {
    return mixSelect;
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    invalidateVolumeIndependentTerms();
    // Electrolyte interactions require the complete configured species set, including at init(0).
    if (isMixingRuleDefined()) {
      mixSelect.requireCurrentComponentCount(this);
    }
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    if (initType == 0) {
      electrolyteMixingRule = mixSelect.getElectrolyteMixingRule(this);
      initializedSpeciesCount = numberOfComponents;
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseModifiedFurstElectrolyteEos clone() {
    PhaseModifiedFurstElectrolyteEos clonedPhase = null;
    try {
      clonedPhase = (PhaseModifiedFurstElectrolyteEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseModifiedFurstElectrolyteEos", ex);
    }
    // clonedPhase.electrolyteMixingRule =
    // (thermo.mixingRule.ElectrolyteMixingRulesInterface)
    // electrolyteMixingRule.clone();

    return clonedPhase;
  }

  /**
   * volInit.
   */
  public void volInit() {
    updateVolumeIndependentTerms();
    // Same operation order as calcEps()/calcEpsIonic() so results are bit-identical to the uncached evaluation.
    double packingDenominator = numberOfMolesInPhase * getMolarVolume() * 1e-5;
    double packing = 0.0;
    double ionicPacking = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      double term = packingTerms[i] / packingDenominator;
      packing += term;
      if (componentArray[i].getIonicCharge() != 0) {
        ionicPacking += term;
      }
    }
    eps = packing;
    epsdV = calcEpsV();
    epsdVdV = calcEpsVV();
    epsIonic = ionicPacking;
    epsIonicdV = calcEpsIonicdV();
    epsIonicdVdV = calcEpsIonicdVdV();

    diElectricConstant = calcDiElectricConstant(temperature);
    diElectricConstantdT = calcDiElectricConstantdT(temperature);
    diElectricConstantdTdT = calcDiElectricConstantdTdT(temperature);
    diElectricConstantdV = calcDiElectricConstantdV(temperature);
    diElectricConstantdVdV = calcDiElectricConstantdVdV(temperature);
    diElectricConstantdTdV = calcDiElectricConstantdTdV(temperature);
    alphaLR2 = electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * diElectricConstant * R * temperature);
    alphaLRdT = -electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * diElectricConstant * R * temperature * temperature)
        - electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature) * diElectricConstantdT;
    alphaLRdV = -electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature) * diElectricConstantdV;
    alphaLRdTdT = 2.0 * electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * diElectricConstant * R * Math.pow(temperature, 3.0))
        + electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature * temperature)
            * diElectricConstantdT
        - electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature) * diElectricConstantdTdT
        + electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature * temperature)
            * diElectricConstantdT
        + 2.0 * electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * Math.pow(diElectricConstant, 3.0) * R * temperature)
            * Math.pow(diElectricConstantdT, 2.0);
    alphaLRdTdV = electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature * temperature)
        * diElectricConstantdV
        + 2.0 * electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * diElectricConstant * diElectricConstant * diElectricConstant * R * temperature)
            * diElectricConstantdT * diElectricConstantdV
        - electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature) * diElectricConstantdTdV;
    alphaLRdVdV = -electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * diElectricConstant * diElectricConstant * R * temperature) * diElectricConstantdVdV
        + 2.0 * electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * Math.pow(diElectricConstant, 3.0) * R * temperature) * diElectricConstantdV
            * diElectricConstantdV;
    shieldingParameter = calcShieldingParameter();
    shieldingParameterdT = calcShieldingParameterdT();
    // gammLRdV = calcGammaLRdV();
    XLR = calcXLR();
    XLRdT = calcXLRdT();
    bornX = calcBornX();
  }

  /** Temperature of the cached volume-independent electrolyte terms, K; NaN when invalid. */
  private transient double cachedTermsTemperature = Double.NaN;
  /** Phase mole numbers of the cached volume-independent electrolyte terms. */
  private transient double[] cachedTermsMoles;
  /** Mixing rule of the cached volume-independent electrolyte terms. */
  private transient Object cachedTermsMixingRule;
  /** Per-component packing-fraction numerators N_A pi/6 n_i sigma_i^3; eps = sum(term_i / (n V)). */
  private transient double[] packingTerms;

  /**
   * Marks the cached volume-independent electrolyte terms stale. Called at every phase initialisation so that parameter
   * changes between initialisations are always picked up.
   */
  protected void invalidateVolumeIndependentTerms() {
    cachedTermsTemperature = Double.NaN;
  }

  /**
   * Updates the electrolyte terms that depend on temperature and composition but not on volume.
   *
   * <p>
   * The short-range interaction sums W, WT and WTT, the solvent dielectric constant and its temperature derivatives,
   * and the per-component packing-fraction numerators are evaluated once per temperature and composition instead of in
   * every iteration of the volume solver. The cache is keyed on exact temperature, phase mole numbers and the
   * mixing-rule instance, and is cleared at each {@code init}.
   * </p>
   */
  private void updateVolumeIndependentTerms() {
    boolean sameState = cachedTermsTemperature == temperature && cachedTermsMixingRule == electrolyteMixingRule;
    if (sameState && cachedTermsMoles != null && cachedTermsMoles.length == numberOfComponents) {
      boolean same = true;
      for (int i = 0; i < numberOfComponents; i++) {
        if (cachedTermsMoles[i] != componentArray[i].getNumberOfMolesInPhase()) {
          same = false;
          break;
        }
      }
      if (same) {
        return;
      }
    }
    W = electrolyteMixingRule.calcW(this, temperature, pressure, numberOfComponents);
    WT = electrolyteMixingRule.calcWT(this, temperature, pressure, numberOfComponents);
    WTT = electrolyteMixingRule.calcWTT(this, temperature, pressure, numberOfComponents);
    solventDiElectricConstant = calcSolventDiElectricConstant(temperature);
    solventDiElectricConstantdT = calcSolventDiElectricConstantdT(temperature);
    solventDiElectricConstantdTdT = calcSolventDiElectricConstantdTdT(temperature);
    double[] moles = new double[numberOfComponents];
    double[] terms = new double[numberOfComponents];
    for (int i = 0; i < numberOfComponents; i++) {
      moles[i] = componentArray[i].getNumberOfMolesInPhase();
      terms[i] = avagadroNumber * pi / 6.0 * componentArray[i].getNumberOfMolesInPhase()
          * Math.pow(componentArray[i].getLennardJonesMolecularDiameter() * 1e-10, 3.0) * 1.0;
    }
    packingTerms = terms;
    cachedTermsMoles = moles;
    cachedTermsMixingRule = electrolyteMixingRule;
    cachedTermsTemperature = temperature;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentModifiedFurstElectrolyteEos(name, moles, molesInPhase, compNumber);
  }

  /**
   * calcSolventDiElectricConstant.
   *
   * <p>
   * Calculates the dielectric constant of the solvent mixture using the selected mixing rule. For mixed solvents like
   * water-glycol, the VOLUME_AVERAGE rule gives better accuracy (2.4% avg error) compared to MOLAR_AVERAGE (4.2% avg
   * error) based on Ma et al. (2010) data for EG-water.
   * </p>
   *
   * @param temperature a double
   * @return a double
   */
  public double calcSolventDiElectricConstant(double temperature) {
    switch (dielectricMixingRule) {
    case VOLUME_AVERAGE:
      return calcSolventDiElectricConstantVolumeAvg(temperature);
    case LOOYENGA:
      return calcSolventDiElectricConstantLooyenga(temperature);
    case MOLAR_AVERAGE:
    default:
      return calcSolventDiElectricConstantMolarAvg(temperature);
    }
  }

  /**
   * Calculate solvent dielectric constant using molar average mixing rule. This is the original NeqSim approach:
   * eps_mix = sum(x_i * eps_i)
   *
   * @param temperature Temperature in K
   * @return Molar-average dielectric constant
   */
  private double calcSolventDiElectricConstantMolarAvg(double temperature) {
    double ans1 = 0.0;
    double ans2 = 1e-50;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        ans1 += componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getDielectricConstant(temperature);
        ans2 += componentArray[i].getNumberOfMolesInPhase();
      }
    }
    return ans1 / ans2;
  }

  /**
   * Calculate solvent dielectric constant using volume average mixing rule. eps_mix = sum(phi_i * eps_i) where phi_i =
   * x_i*V_i/sum(x_j*V_j)
   *
   * <p>
   * This gives better accuracy for water-glycol mixtures (2.4% vs 4.2% for molar average).
   * </p>
   *
   * @param temperature Temperature in K
   * @return Volume-average dielectric constant
   */
  private double calcSolventDiElectricConstantVolumeAvg(double temperature) {
    double totalVolume = 1e-50;
    double weightedSum = 0.0;

    // First pass: calculate total molar volume
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        double moles = componentArray[i].getNumberOfMolesInPhase();
        // Use critical volume as approximation for molar volume (Vc in L/mol)
        double molarVolume = componentArray[i].getCriticalVolume();
        totalVolume += moles * molarVolume;
      }
    }

    // Second pass: calculate volume-weighted average
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        double moles = componentArray[i].getNumberOfMolesInPhase();
        double molarVolume = componentArray[i].getCriticalVolume();
        double volumeFraction = (moles * molarVolume) / totalVolume;
        weightedSum += volumeFraction * componentArray[i].getDielectricConstant(temperature);
      }
    }
    return weightedSum;
  }

  /**
   * Calculate solvent dielectric constant using Looyenga mixing rule. eps_mix^(1/3) = sum(phi_i * eps_i^(1/3))
   *
   * <p>
   * This has theoretical basis for polar molecule mixtures.
   * </p>
   *
   * @param temperature Temperature in K
   * @return Looyenga-rule dielectric constant
   */
  private double calcSolventDiElectricConstantLooyenga(double temperature) {
    double totalVolume = 1e-50;
    double looyengaSum = 0.0;

    // First pass: calculate total molar volume
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        double moles = componentArray[i].getNumberOfMolesInPhase();
        double molarVolume = componentArray[i].getCriticalVolume();
        totalVolume += moles * molarVolume;
      }
    }

    // Second pass: calculate Looyenga sum
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        double moles = componentArray[i].getNumberOfMolesInPhase();
        double molarVolume = componentArray[i].getCriticalVolume();
        double volumeFraction = (moles * molarVolume) / totalVolume;
        double eps_i = componentArray[i].getDielectricConstant(temperature);
        looyengaSum += volumeFraction * Math.pow(eps_i, 1.0 / 3.0);
      }
    }
    return Math.pow(looyengaSum, 3.0);
  }

  /**
   * Set the dielectric constant mixing rule for mixed solvents.
   *
   * <p>
   * Reinitialize the phase after changing the rule to refresh the stored derivatives.
   * </p>
   *
   * @param rule The mixing rule to use (MOLAR_AVERAGE, VOLUME_AVERAGE, or LOOYENGA)
   */
  public void setDielectricMixingRule(DielectricMixingRule rule) {
    this.dielectricMixingRule = rule;
  }

  /**
   * Get the current dielectric constant mixing rule.
   *
   * @return The current mixing rule
   */
  public DielectricMixingRule getDielectricMixingRule() {
    return dielectricMixingRule;
  }

  /**
   * calcSolventDiElectricConstantdT.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcSolventDiElectricConstantdT(double temperature) {
    if (dielectricMixingRule != DielectricMixingRule.MOLAR_AVERAGE) {
      return volumeTemperatureDerivative(temperature, false);
    }
    double ans1 = 0.0;
    double ans2 = 1e-50;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        ans1 += componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getDielectricConstantdT(temperature);
        ans2 += componentArray[i].getNumberOfMolesInPhase();
      }
    }
    return ans1 / ans2;
  }

  /**
   * calcSolventDiElectricConstantdTdT.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcSolventDiElectricConstantdTdT(double temperature) {
    if (dielectricMixingRule != DielectricMixingRule.MOLAR_AVERAGE) {
      return volumeTemperatureDerivative(temperature, true);
    }
    double ans1 = 0.0;
    double ans2 = 1e-50;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() == 0) {
        ans1 += componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getDielectricConstantdTdT(temperature);
        ans2 += componentArray[i].getNumberOfMolesInPhase();
      }
    }
    return ans1 / ans2;
  }

  private double volumeTemperatureDerivative(double temperature, boolean second) {
    boolean cube = dielectricMixingRule == DielectricMixingRule.LOOYENGA;
    double volume = 1e-50;
    double mean = 0.0;
    double first = 0.0;
    double curvature = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() != 0) {
        continue;
      }
      double weight = componentArray[i].getNumberOfMolesInPhase() * componentArray[i].getCriticalVolume();
      volume += weight;
      double slope = componentArray[i].getDielectricConstantdT(temperature);
      double accel = second ? componentArray[i].getDielectricConstantdTdT(temperature) : 0.0;
      if (cube) {
        double root = Math.cbrt(componentArray[i].getDielectricConstant(temperature));
        mean += weight * root;
        if (root == 0.0 && slope == 0.0 && accel == 0.0) {
          continue;
        }
        slope /= 3.0 * root * root;
        accel = accel / (3.0 * root * root) - 2.0 * slope * slope / root;
      }
      first += weight * slope;
      curvature += weight * accel;
    }
    mean /= volume;
    first /= volume;
    curvature /= volume;
    if (!cube) {
      return second ? curvature : first;
    }
    return second ? 6.0 * mean * first * first + 3.0 * mean * mean * curvature : 3.0 * mean * mean * first;
  }

  /**
   * calcEps.
   *
   * @return a double
   */
  public double calcEps() {
    double eps = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      eps += avagadroNumber * pi / 6.0 * componentArray[i].getNumberOfMolesInPhase()
          * Math.pow(componentArray[i].getLennardJonesMolecularDiameter() * 1e-10, 3.0) * 1.0
          / (numberOfMolesInPhase * getMolarVolume() * 1e-5);
    }
    return eps;
  }

  /**
   * calcEpsV.
   *
   * @return a double
   */
  public double calcEpsV() {
    return -getEps() / (getMolarVolume() * 1e-5 * numberOfMolesInPhase);
  }

  /**
   * calcEpsVV.
   *
   * @return a double
   */
  public double calcEpsVV() {
    return 2.0 * getEps() / Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 2.0);
  }

  /**
   * calcEpsIonic.
   *
   * @return a double
   */
  public double calcEpsIonic() {
    double epsIonicLoc = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() != 0) {
        epsIonicLoc += avagadroNumber * pi / 6.0 * componentArray[i].getNumberOfMolesInPhase()
            * Math.pow(componentArray[i].getLennardJonesMolecularDiameter() * 1e-10, 3.0)
            / (numberOfMolesInPhase * getMolarVolume() * 1e-5);
      }
    }
    return epsIonicLoc;
  }

  /**
   * calcEpsIonicdV.
   *
   * @return a double
   */
  public double calcEpsIonicdV() {
    return -getEpsIonic() / (getMolarVolume() * 1e-5 * numberOfMolesInPhase);
  }

  /**
   * calcEpsIonicdVdV.
   *
   * @return a double
   */
  public double calcEpsIonicdVdV() {
    return 2.0 * getEpsIonic() / Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 2.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getF() {
    return super.getF() + FSR2() * sr2On + FLR() * lrOn + FBorn() * bornOn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdT() {
    return super.dFdT() + dFSR2dT() * sr2On + dFLRdT() * lrOn + dFBorndT() * bornOn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    return super.dFdTdV() + dFSR2dTdV() * sr2On + dFLRdTdV() * lrOn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdV() {
    return super.dFdV() + dFSR2dV() * sr2On + dFLRdV() * lrOn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdV() {
    return super.dFdVdV() + dFSR2dVdV() * sr2On + dFLRdVdV() * lrOn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdVdV() {
    return super.dFdVdVdV() + dFSR2dVdVdV() * sr2On + dFLRdVdVdV() * lrOn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    return super.dFdTdT() + dFSR2dTdT() * sr2On + dFLRdTdT() * lrOn + dFBorndTdT() * bornOn;
  }

  /**
   * calcXLR.
   *
   * @return a double
   */
  public double calcXLR() {
    double ans = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() != 0) {
        ans += componentArray[i].getNumberOfMolesInPhase() * Math.pow(componentArray[i].getIonicCharge(), 2.0)
            * getShieldingParameter()
            / (1.0 + getShieldingParameter() * componentArray[i].getLennardJonesMolecularDiameter() * 1e-10);
      }
    }
    return ans;
  }

  /**
   * Calculates the temperature derivative of XLR using the chain rule. XLR depends on gamma (shielding parameter) which
   * depends on temperature.
   *
   * @return dXLR/dT
   */
  public double calcXLRdT() {
    double ans = 0.0;
    double dgammadT = shieldingParameterdT;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getIonicCharge() != 0) {
        double zi2 = Math.pow(componentArray[i].getIonicCharge(), 2.0);
        double ni = componentArray[i].getNumberOfMolesInPhase();
        double sigma = componentArray[i].getLennardJonesMolecularDiameter() * 1e-10;
        double denom = 1.0 + getShieldingParameter() * sigma;
        // d/dT of [ni * zi² * γ / (1 + γσ)] using chain rule
        // = ni * zi² * dγ/dT * (1 + γσ - γσ) / (1 + γσ)²
        // = ni * zi² * dγ/dT / (1 + γσ)²
        ans += ni * zi2 * dgammadT / (denom * denom);
      }
    }
    return ans;
  }

  /**
   * Calculates the temperature derivative of the shielding parameter using implicit differentiation. The shielding
   * parameter gamma satisfies: f(γ) = 4γ²/NA - αLR2 * Σ(ni/V * zi²/(1+γσi)²) = 0
   * <p>
   * By implicit differentiation: dγ/dT = -∂f/∂T / (∂f/∂γ)
   * </p>
   *
   * @return dγ/dT
   */
  public double calcShieldingParameterdT() {
    return shieldingParameter == 0.0 ? 0.0 : alphaLRdT * XLRdGammaLR() / (4.0 * pi * dFLRdGammaLRdGammaLR());
  }

  /**
   * calcGammaLRdV.
   *
   * @return a double
   */
  public double calcGammaLRdV() {
    if (shieldingParameter == 0.0) {
      return 0.0;
    }
    double mixedDerivative = -alphaLRdV * XLRdGammaLR() / (4.0 * pi)
        + shieldingParameter * shieldingParameter / (pi * avagadroNumber);
    return -mixedDerivative / dFLRdGammaLRdGammaLR();
  }

  /**
   * Curvature of the long-range Helmholtz contribution with respect to its stationary shielding parameter.
   *
   * <p>
   * The remaining derivatives hold temperature, total volume and component amounts fixed. Eliminating the shielding
   * parameter contributes the corresponding Schur-complement term to each thermodynamic Hessian.
   * </p>
   *
   * @return positive shielding curvature for an ionic state, or zero without ions
   */
  public double dFLRdGammaLRdGammaLR() {
    double sum = 0.0;
    for (int component = 0; component < numberOfComponents; component++) {
      double sigma = componentArray[component].getLennardJonesMolecularDiameter() * 1e-10;
      double charge = componentArray[component].getIonicCharge();
      sum += componentArray[component].getNumberOfMolesInPhase() * charge * charge * sigma
          / Math.pow(1.0 + shieldingParameter * sigma, 3.0);
    }
    return alphaLR2 * sum / (2.0 * pi)
        + 2.0 * getMolarVolume() * numberOfMolesInPhase * 1e-5 * shieldingParameter / (pi * avagadroNumber);
  }

  /**
   * Calculates the nonnegative shielding parameter for the current ionic inventory.
   *
   * @return the converged shielding parameter, or zero when no ions are present
   * @throws IllegalStateException if an ionic state has nonpositive or nonfinite permittivity, or the solve fails
   */
  public double calcShieldingParameter() {
    boolean containsIons = false;
    for (int component = 0; component < numberOfComponents; component++) {
      containsIons |= componentArray[component].getIonicCharge() != 0
          && componentArray[component].getNumberOfMolesInPhase() > 0.0;
    }
    if (!containsIons) {
      gamma = 0.0;
      return 0.0;
    }
    if (!(diElectricConstant > 0.0) || !Double.isFinite(diElectricConstant)) {
      throw new IllegalStateException(
          "Electrolyte shielding requires a finite positive dielectric constant; calculated " + diElectricConstant
              + " at " + temperature + " K");
    }
    double volume = getMolarVolume() * numberOfMolesInPhase * 1e-5;
    double ionicSquareCharge = 0.0;
    for (int component = 0; component < numberOfComponents; component++) {
      double charge = componentArray[component].getIonicCharge();
      ionicSquareCharge += componentArray[component].getNumberOfMolesInPhase() * charge * charge;
    }
    // Omitting the finite ion-diameter denominators gives an upper bound on the positive shielding root.
    double upperBound = Math.sqrt(avagadroNumber * alphaLR2 * ionicSquareCharge / (4.0 * volume));
    gamma = upperBound > 0.0 && Double.isFinite(upperBound) ? upperBound : 1e10;
    for (int iteration = 0; iteration < 1000; iteration++) {
      double repulsive = 4.0 * gamma * gamma / avagadroNumber;
      double attractive = 0.0;
      double derivative = 8.0 * gamma / avagadroNumber;
      for (int component = 0; component < numberOfComponents; component++) {
        double charge = componentArray[component].getIonicCharge();
        if (charge != 0) {
          double sigma = componentArray[component].getLennardJonesMolecularDiameter() * 1e-10;
          double coefficient = alphaLR2 * componentArray[component].getNumberOfMolesInPhase() / volume * charge
              * charge;
          double denominator = 1.0 + gamma * sigma;
          attractive += coefficient / (denominator * denominator);
          derivative += 2.0 * coefficient * sigma / Math.pow(denominator, 3.0);
        }
      }
      double residual = repulsive - attractive;
      // A relative residual is required: the dimensional equation can be far smaller than 1e-10.
      if (Double.isFinite(residual) && Math.abs(residual) <= 1e-12 * Math.max(repulsive, attractive)) {
        return gamma;
      }
      gamma -= 0.8 * residual / derivative;
      if (!(gamma > 0.0) || !Double.isFinite(gamma)) {
        break;
      }
    }
    throw new IllegalStateException("Electrolyte shielding parameter did not converge");
  }

  // public double calcShieldingParameter2(){
  // if(pt==1) return 0.0;

  // double df=0, f=0;
  // int ions=0;
  // int iterations=0;
  // gamma=1e10;
  // do{
  // iterations++;
  // gammaold = gamma;
  // ions=0;
  // f = 4.0*Math.pow(gamma,2)/avagadroNumber;
  // df = 8.0*gamma/avagadroNumber;
  // for(int i=0;i<numberOfComponents;i++){
  // if(componentArray[i].getIonicCharge()!=0){
  // ions++;
  // f += -
  // getAlphaLR2()*componentArray[i].getNumberOfMolesInPhase()/(molarVolume*numberOfMolesInPhase*1e-5)*Math.pow(componentArray[i].getIonicCharge(),2.0)/Math.pow((1.0+gamma*componentArray[i].getLennardJonesMolecularDiameter()*1e-10),3.0);
  // df +=
  // getAlphaLR2()*componentArray[i].getNumberOfMolesInPhase()/(molarVolume*numberOfMolesInPhase*1e-5)*Math.pow(componentArray[i].getIonicCharge(),2.0)*(componentArray[i].getLennardJonesMolecularDiameter()*1e-10)/Math.pow(1.0+gamma*componentArray[i].getLennardJonesMolecularDiameter()*1e-10,4.0);
  // }
  // }
  // gamma = ions>0 ? gammaold - 0.8*f/df : 0;
  // }
  // while((Math.abs(f)>1e-10 && iterations<1000) || iterations<5);
  // //System.out.println("gama " + gamma*1e-10);
  // return gamma;
  // }

  /** {@inheritDoc} */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    // double BonV = phase== 0 ?
    // 2.0/(2.0+temperature/getPseudoCriticalTemperature()):0.1*pressure*getB()/(numberOfMolesInPhase*temperature*R);
    double BonV = pt == PhaseType.LIQUID ? 0.99 : 1e-5;

    if (BonV < 0) {
      BonV = 1.0e-6;
    }
    if (BonV > 1.0) {
      BonV = 1.0 - 1.0e-6;
    }
    double BonVold = BonV;
    double Btemp = 0;
    double h = 0;
    double dh = 0;
    double dhh = 0;
    double d1 = 0;
    double d2 = 0;
    Btemp = getB();
    if (Btemp <= 0) {
      logger.info("b negative in volume calc");
    }
    setMolarVolume(1.0 / BonV * Btemp / numberOfMolesInPhase);
    int iterations = 0;
    int maxIterations = 1000;
    do {
      iterations++;
      this.volInit();
      BonVold = BonV;
      h = BonV - Btemp / numberOfMolesInPhase * dFdV() - pressure * Btemp / (numberOfMolesInPhase * R * temperature);
      dh = 1.0 + Btemp / Math.pow(BonV, 2.0) * (Btemp / numberOfMolesInPhase * dFdVdV());
      dhh = -2.0 * Btemp / Math.pow(BonV, 3.0) * (Btemp / numberOfMolesInPhase * dFdVdV())
          - Math.pow(Btemp, 2.0) / Math.pow(BonV, 4.0) * (Btemp / numberOfMolesInPhase * dFdVdVdV());

      d1 = -h / dh;
      d2 = -dh / dhh;

      if (Math.abs(d1 / d2) <= 1.0) {
        BonV += d1 * (1.0 + 0.5 * d1 / d2);
      } else if (d1 / d2 < -1) {
        BonV += d1 * (1.0 + 0.5 * -1.0);
      } else if (d1 / d2 > 1) {
        BonV += d2;
        double hnew = h + d2 * -h / d1;
        if (Math.abs(hnew) > Math.abs(h)) {
          logger.info("volume correction needed....");
          BonV = pt == PhaseType.GAS ? 2.0 / (2.0 + temperature / getPseudoCriticalTemperature())
              : pressure * getB() / (numberOfMolesInPhase * temperature * R);
        }
      }

      if (BonV > 1) {
        BonV = 1.0 - 1.0e-6;
        BonVold = 10;
      }
      if (BonV < 0) {
        BonV = 1.0e-6;
        BonVold = 10;
      }

      setMolarVolume(1.0 / BonV * Btemp / numberOfMolesInPhase);
      Z = pressure * getMolarVolume() / (R * temperature);
    } while (Math.abs((BonV - BonVold) / BonV) > 1.0e-10 && iterations < maxIterations);
    this.volInit();
    if (Double.isNaN(d1)) {
      // A non-finite energy term stops the loop at once, so the volume is still the start value and not a root.
      throw new neqsim.util.exception.IsNaNException(this, "molarVolume", "Volume correction");
    }
    if (iterations >= maxIterations || Math.abs(d1 / BonV) > ROOT_STEP_TOLERANCE) {
      // The damped steps can stop or cycle where the requested root does not exist.
      return findBracketedVolume(pressure, temperature, Btemp, pt);
    }
    if (Double.isNaN(getMolarVolume())) {
      throw new neqsim.util.exception.IsNaNException(this, "molarVolume", "Molar volume");
    }

    // if(pt==0) System.out.println("density " + getDensity()); //"BonV: " +
    // BonV + " "+" itert: " + iterations +" " + " phase " + pt+ " " + h + "
    // " +dh + " B " + Btemp + " D " + Dtemp + " gv" + gV() + " fv " + fv() + " fvv"
    // + fVV());

    return getMolarVolume();
  }

  /**
   * Find a volume root by scanning the reduced density and bisection. The residual is negative for a dilute gas and
   * positive near the co-volume, so at least one root exists. A phase without its own root gets the remaining one.
   *
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param coVolume co-volume of the phase
   * @param pt requested root; the root of lowest density for a gas, otherwise the root of highest density
   * @return molar volume
   * @throws neqsim.util.exception.TooManyIterationsException if the pressure equation has no root
   */
  private double findBracketedVolume(double pressure, double temperature, double coVolume, PhaseType pt)
      throws neqsim.util.exception.TooManyIterationsException {
    double start = pt == PhaseType.GAS ? 1.0e-8 : 1.0 - 1.0e-8;
    double end = pt == PhaseType.GAS ? 1.0 - 1.0e-8 : 1.0e-8;
    double lower = start;
    double startResidual = calcVolumeResidual(start, pressure, temperature, coVolume);
    for (int point = 1; point <= ROOT_SCAN_POINTS; point++) {
      double upper = start + (end - start) * point / ROOT_SCAN_POINTS;
      if (calcVolumeResidual(upper, pressure, temperature, coVolume) * startResidual > 0.0) {
        lower = upper;
        continue;
      }
      for (int bisection = 0; bisection < 60 && Math.abs(upper - lower) > 1.0e-14 * upper; bisection++) {
        double middle = 0.5 * (lower + upper);
        if (calcVolumeResidual(middle, pressure, temperature, coVolume) * startResidual > 0.0) {
          lower = middle;
        } else {
          upper = middle;
        }
      }
      calcVolumeResidual(upper, pressure, temperature, coVolume);
      Z = pressure * getMolarVolume() / (R * temperature);
      return getMolarVolume();
    }
    throw new neqsim.util.exception.TooManyIterationsException(this, "molarVolume", ROOT_SCAN_POINTS);
  }

  /**
   * Set the volume and evaluate the pressure equation.
   *
   * @param reducedDensity co-volume divided by volume
   * @param pressure pressure in bara
   * @param temperature temperature in K
   * @param coVolume co-volume of the phase
   * @return residual of the pressure equation, zero at a root
   */
  private double calcVolumeResidual(double reducedDensity, double pressure, double temperature, double coVolume) {
    setMolarVolume(coVolume / numberOfMolesInPhase / reducedDensity);
    volInit();
    return reducedDensity - coVolume / numberOfMolesInPhase * dFdV()
        - pressure * coVolume / (numberOfMolesInPhase * R * temperature);
  }

  /**
   * calcW.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcW(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    W = electrolyteMixingRule.calcW(phase, temperature, pressure, numbcomp);
    return W;
  }

  /**
   * calcWi.
   *
   * @param compNumb a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcWi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return electrolyteMixingRule.calcWi(compNumb, phase, temperature, pressure, numbcomp);
  }

  /**
   * calcWiT.
   *
   * @param compNumb a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcWiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
    return electrolyteMixingRule.calcWiT(compNumb, phase, temperature, pressure, numbcomp);
  }

  /**
   * calcWij.
   *
   * @param compNumb a int
   * @param compNumbj a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param temperature a double
   * @param pressure a double
   * @param numbcomp a int
   * @return a double
   */
  public double calcWij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
      int numbcomp) {
    return electrolyteMixingRule.calcWij(compNumb, compNumbj, phase, temperature, pressure, numbcomp);
  }

  /** {@inheritDoc} */
  @Override
  public double calcDiElectricConstant(double temperature) {
    return 1.0 + (getSolventDiElectricConstant() - 1.0) * (1.0 - getEpsIonic()) / (1.0 + getEpsIonic() / 2.0);
  }

  /**
   * calcDiElectricConstantdV.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcDiElectricConstantdV(double temperature) {
    double X = (1.0 - getEpsIonic()) / (1.0 + getEpsIonic() / 2.0);
    // double Y= getSolventDiElectricConstant(); 10-2002
    double Y = getSolventDiElectricConstant() - 1.0;
    double dXdf = getEpsIonicdV() * -3.0 / 2.0 / Math.pow(getEpsIonic() / 2.0 + 1.0, 2.0);
    double dYdf = 0;
    return dYdf * X + Y * dXdf;
  }

  /**
   * calcDiElectricConstantdVdV.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcDiElectricConstantdVdV(double temperature) {
    double Y = getSolventDiElectricConstant() - 1.0;
    double dXdf = getEpsIonicdVdV() * -3.0 / 2.0 / Math.pow(getEpsIonic() / 2.0 + 1.0, 2.0)
        + getEpsIonicdV() * getEpsIonicdV() * 3.0 / 2.0 / Math.pow(getEpsIonic() / 2.0 + 1.0, 3.0);
    return Y * dXdf; // + Y*dXdf;
  }

  /** {@inheritDoc} */
  @Override
  public double calcDiElectricConstantdT(double temperature) {
    double X = (1.0 - getEpsIonic()) / (1.0 + getEpsIonic() / 2.0);
    double Y = getSolventDiElectricConstant() - 1.0;
    double dXdf = 0;
    double dYdf = getSolventDiElectricConstantdT();
    return dYdf * X + Y * dXdf;
  }

  /** {@inheritDoc} */
  @Override
  public double calcDiElectricConstantdTdT(double temperature) {
    return getSolventDiElectricConstantdTdT() * (1.0 - epsIonic) / (1.0 + epsIonic / 2.0);
  }

  /**
   * calcDiElectricConstantdTdV.
   *
   * @param temperature a double
   * @return a double
   */
  public double calcDiElectricConstantdTdV(double temperature) {
    double Y = getSolventDiElectricConstantdT();
    double dXdf = getEpsIonicdV() * -3.0 / 2.0 / Math.pow(getEpsIonic() / 2.0 + 1.0, 2.0);
    return Y * dXdf;
  }

  /**
   * calcBornX.
   *
   * @return a double
   */
  public double calcBornX() {
    double ans = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (componentArray[i].getLennardJonesMolecularDiameter() > 0) {
        ans += componentArray[i].getNumberOfMolesInPhase() * Math.pow(componentArray[i].getIonicCharge(), 2.0)
            / (componentArray[i].getLennardJonesMolecularDiameter() * 1e-10);
      }
    }
    return ans;
  }

  // Long Range term equations and derivatives

  /**
   * FLR. MSA long-range ion-ion interaction contribution to Helmholtz free energy.
   *
   * @return a double
   */
  public double FLR() {
    double ans = 0.0;
    ans -= (1.0 / (4.0 * pi) * getAlphaLR2() * getXLR());
    ans += (numberOfMolesInPhase * getMolarVolume() * 1e-5 * Math.pow(getShieldingParameter(), 3.0))
        / (3.0 * pi * avagadroNumber);
    return ans;
  }

  /**
   * Temperature derivative of the stationary long-range Helmholtz contribution at constant total volume.
   *
   * @return the envelope derivative, with the shielding equation satisfied
   */
  public double dFLRdT() {
    return dFdAlphaLR() * alphaLRdT;
  }

  /**
   * Mixed temperature-volume derivative including the implicit shielding response.
   *
   * @return derivative in the phase's internal volume units
   */
  public double dFLRdTdV() {
    return (dFdAlphaLR() * alphaLRdTdV - alphaLRdT * XLRdGammaLR() / (4.0 * pi) * calcGammaLRdV()) * 1e-5;
  }

  /**
   * Second temperature derivative including the implicit shielding response at constant total volume.
   *
   * @return the stationary long-range temperature curvature
   */
  public double dFLRdTdT() {
    return dFdAlphaLR() * alphaLRdTdT - alphaLRdT * XLRdGammaLR() / (4.0 * pi) * shieldingParameterdT;
  }

  /**
   * dFLRdV. Volume derivative of FLR.
   *
   * @return a double
   */
  public double dFLRdV() {
    return (FLRV() + dFdAlphaLR() * alphaLRdV) * 1e-5;
  }

  /**
   * dFLRdVdV. Second volume derivative of FLR.
   *
   * @return a double
   */
  public double dFLRdVdV() {
    double mixedDerivative = -alphaLRdV * XLRdGammaLR() / (4.0 * pi)
        + shieldingParameter * shieldingParameter / (pi * avagadroNumber);
    return (dFdAlphaLR() * alphaLRdVdV + mixedDerivative * calcGammaLRdV()) * 1e-10;
  }

  /**
   * dFLRdVdVdV.
   *
   * @return a double
   */
  public double dFLRdVdVdV() {
    return 0.0;
  }

  // first order derivatives

  /**
   * FLRXLR. Derivative of FLR with respect to XLR.
   *
   * @return a double
   */
  public double FLRXLR() {
    return -getAlphaLR2() / (4.0 * pi);
  }

  /**
   * FLRGammaLR. Derivative of FLR with respect to gamma (shielding parameter).
   *
   * @return a double
   */
  public double FLRGammaLR() {
    return 3.0 * numberOfMolesInPhase * getMolarVolume() * 1e-5 * Math.pow(getShieldingParameter(), 2.0)
        / (3.0 * pi * avagadroNumber);
  }

  /**
   * dFdAlphaLR. Derivative of FLR with respect to alphaLR.
   *
   * @return a double
   */
  public double dFdAlphaLR() {
    return -1.0 / (4.0 * pi) * XLR;
  }

  /**
   * dFdAlphaLRdV.
   *
   * @return a double
   */
  public double dFdAlphaLRdV() {
    return 0.0;
  }

  /**
   * dFdAlphaLRdX.
   *
   * @return a double
   */
  public double dFdAlphaLRdX() {
    return -1.0 / (4.0 * pi);
  }

  /**
   * dFdAlphaLRdGamma.
   *
   * @return a double
   */
  public double dFdAlphaLRdGamma() {
    return 0;
  }

  /**
   * FLRV. Volume derivative helper for FLR.
   *
   * @return a double
   */
  public double FLRV() {
    return Math.pow(getShieldingParameter(), 3.0) / (3.0 * pi * avagadroNumber);
  }

  /**
   * FLRVV.
   *
   * @return a double
   */
  public double FLRVV() {
    return 0.0;
  }

  // second order derivatives

  /**
   * dFdAlphaLRdAlphaLR.
   *
   * @return a double
   */
  public double dFdAlphaLRdAlphaLR() {
    return 0.0;
  }

  /**
   * XLRdndn.
   *
   * @param i a int
   * @param j a int
   * @return a double
   */
  public double XLRdndn(int i, int j) {
    return 0.0;
  }

  /**
   * XLRdGammaLR.
   *
   * @return a double
   */
  public double XLRdGammaLR() {
    // if(pt==1) return 0.0;
    double ans = 0.0;
    double ans2 = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      ans -= componentArray[i].getLennardJonesMolecularDiameter() * 1e-10 * componentArray[i].getNumberOfMolesInPhase()
          * Math.pow(componentArray[i].getIonicCharge(), 2.0) * getShieldingParameter()
          / Math.pow(1.0 + getShieldingParameter() * componentArray[i].getLennardJonesMolecularDiameter() * 1e-10, 2.0);
      ans2 += componentArray[i].getNumberOfMolesInPhase() * Math.pow(componentArray[i].getIonicCharge(), 2.0)
          / (1.0 + getShieldingParameter() * componentArray[i].getLennardJonesMolecularDiameter() * 1e-10);
    }
    return ans2 + ans;
  }

  /**
   * XBorndndn.
   *
   * @param i a int
   * @param j a int
   * @return a double
   */
  public double XBorndndn(int i, int j) {
    return 0.0;
  }

  // Short Range term equations and derivatives
  /**
   * FSR2. Short-range ion-solvent and ion-ion interaction contribution to Helmholtz free energy.
   *
   * @return a double
   */
  public double FSR2() {
    return getW() / (getMolarVolume() * 1e-5 * numberOfMolesInPhase * (1.0 - eps));
  }

  /**
   * dFSR2dT.
   *
   * @return a double
   */
  public double dFSR2dT() {
    return FSR2W() * WT;
  }

  /**
   * dFSR2dTdT.
   *
   * @return a double
   */
  public double dFSR2dTdT() {
    return FSR2W() * WTT;
  }

  /**
   * dFSR2dV.
   *
   * @return a double
   */
  public double dFSR2dV() {
    return (FSR2V() + FSR2eps() * getEpsdV()) * 1e-5;
  }

  /**
   * dFSR2dTdV.
   *
   * @return a double
   */
  public double dFSR2dTdV() {
    return (FSR2VW() * WT + FSR2epsW() * epsdV * WT) * 1e-5;
  }

  /**
   * dFSR2dVdV.
   *
   * @return a double
   */
  public double dFSR2dVdV() {
    return (FSR2VV() + 2.0 * FSR2epsV() * getEpsdV() + FSR2epseps() * Math.pow(getEpsdV(), 2.0)
        + FSR2eps() * getEpsdVdV()) * 1e-10;
  }

  /**
   * dFSR2dVdVdV.
   *
   * @return a double
   */
  public double dFSR2dVdVdV() {
    return (FSR2VVV() + 3 * FSR2epsepsV() * Math.pow(getEpsdV(), 2.0) + 3 * FSR2VVeps() * getEpsdV()
        + FSR2epsepseps() * Math.pow(getEpsdV(), 3.0)) * 1e-15;
  }

  // first order derivatives
  /**
   * FSR2W. Partial derivative of FSR2 with respect to W.
   *
   * @return a double
   */
  public double FSR2W() {
    return 1.0 / (getMolarVolume() * 1e-5 * numberOfMolesInPhase * (1.0 - eps));
  }

  /**
   * FSR2V. Partial derivative of FSR2 with respect to V.
   *
   * @return a double
   */
  public double FSR2V() {
    return -W / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 2.0) * (1.0 - eps));
  }

  /**
   * FSR2T.
   *
   * @return a double
   */
  public double FSR2T() {
    return 0.0;
  }

  /**
   * FSR2n.
   *
   * @return a double
   */
  public double FSR2n() {
    return 0;
  }

  /**
   * FSR2eps. Partial derivative of FSR2 with respect to epsilon.
   *
   * @return a double
   */
  public double FSR2eps() {
    return W / ((getMolarVolume() * 1e-5 * numberOfMolesInPhase) * Math.pow(1.0 - eps, 2.0));
  }

  // second order derivatives

  /**
   * FSR2nn.
   *
   * @return a double
   */
  public double FSR2nn() {
    return 0;
  }

  /**
   * FSR2nT.
   *
   * @return a double
   */
  public double FSR2nT() {
    return 0;
  }

  /**
   * FSR2nV.
   *
   * @return a double
   */
  public double FSR2nV() {
    return 0;
  }

  /**
   * FSR2neps.
   *
   * @return a double
   */
  public double FSR2neps() {
    return 0;
  }

  /**
   * FSR2nW.
   *
   * @return a double
   */
  public double FSR2nW() {
    return 0;
  }

  /**
   * FSR2Tn.
   *
   * @return a double
   */
  public double FSR2Tn() {
    return 0;
  }

  /**
   * FSR2TT.
   *
   * @return a double
   */
  public double FSR2TT() {
    return 0;
  }

  /**
   * FSR2TV.
   *
   * @return a double
   */
  public double FSR2TV() {
    return 0;
  }

  /**
   * FSR2Teps.
   *
   * @return a double
   */
  public double FSR2Teps() {
    return 0;
  }

  /**
   * FSR2TW.
   *
   * @return a double
   */
  public double FSR2TW() {
    return 0;
  }

  /**
   * FSR2VV. Second partial derivative of FSR2 with respect to V.
   *
   * @return a double
   */
  public double FSR2VV() {
    return 2.0 * W / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 3.0) * (1.0 - eps));
  }

  /**
   * FSR2epsV. Mixed partial derivative of FSR2 with respect to epsilon and V.
   *
   * @return a double
   */
  public double FSR2epsV() {
    return -W / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 2.0) * Math.pow((1.0 - eps), 2.0));
  }

  /**
   * FSR2epsW. Mixed partial derivative of FSR2 with respect to epsilon and W.
   *
   * @return a double
   */
  public double FSR2epsW() {
    return 1.0 / (getMolarVolume() * 1e-5 * numberOfMolesInPhase * Math.pow(1.0 - eps, 2.0));
  }

  /**
   * FSR2WW.
   *
   * @return a double
   */
  public double FSR2WW() {
    return 0.0;
  }

  /**
   * FSR2VW. Mixed partial derivative of FSR2 with respect to V and W.
   *
   * @return a double
   */
  public double FSR2VW() {
    return -1.0 / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 2.0) * (1.0 - eps));
  }

  /**
   * FSR2epseps. Second partial derivative of FSR2 with respect to epsilon.
   *
   * @return a double
   */
  public double FSR2epseps() {
    return 2.0 * W / ((getMolarVolume() * 1e-5 * numberOfMolesInPhase) * Math.pow(1.0 - eps, 3.0));
  }

  /**
   * FSR2VVV. Third partial derivative of FSR2 with respect to V.
   *
   * @return a double
   */
  public double FSR2VVV() {
    return -6.0 * W / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 4.0) * (1.0 - eps));
  }

  // third order derivatives
  /**
   * FSR2epsepsV.
   *
   * @return a double
   */
  public double FSR2epsepsV() {
    return -2.0 * W / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 2.0) * Math.pow((1 - eps), 3.0));
  }

  /**
   * FSR2VVeps.
   *
   * @return a double
   */
  public double FSR2VVeps() {
    return 2.0 * W / (Math.pow(getMolarVolume() * 1e-5 * numberOfMolesInPhase, 3.0) * Math.pow((1 - eps), 2.0));
  }

  /**
   * FSR2epsepseps.
   *
   * @return a double
   */
  public double FSR2epsepseps() {
    return 6.0 * W / ((getMolarVolume() * 1e-5 * numberOfMolesInPhase) * Math.pow(1.0 - eps, 4.0));
  }

  // Born term equations and derivatives
  /**
   * FBorn. Born solvation contribution to Helmholtz free energy.
   *
   * @return a double
   */
  public double FBorn() {
    return (avagadroNumber * electronCharge * electronCharge / (4.0 * pi * vacumPermittivity * R * temperature))
        * (1.0 / getSolventDiElectricConstant() - 1.0) * bornX;
  }

  /**
   * dFBorndT.
   *
   * @return a double
   */
  public double dFBorndT() {
    return (FBornT() + FBornD() * solventDiElectricConstantdT);
  }

  /**
   * dFBorndTdT.
   *
   * @return a double
   */
  public double dFBorndTdT() {
    return FBornTT() + 2.0 * FBornTD() * solventDiElectricConstantdT
        + FBornDD() * solventDiElectricConstantdT * solventDiElectricConstantdT
        + FBornD() * solventDiElectricConstantdTdT;
  }

  // first order derivatives
  /**
   * FBornT. Temperature derivative of Born term.
   *
   * @return a double
   */
  public double FBornT() {
    return -(avagadroNumber * electronCharge * electronCharge
        / (4.0 * pi * vacumPermittivity * R * temperature * temperature)) * (1.0 / getSolventDiElectricConstant() - 1.0)
        * bornX;
  }

  /**
   * FBornX. Derivative of Born term with respect to bornX sum.
   *
   * @return a double
   */
  public double FBornX() {
    return (avagadroNumber * electronCharge * electronCharge / (4.0 * pi * vacumPermittivity * R * temperature))
        * (1.0 / getSolventDiElectricConstant() - 1.0);
  }

  /**
   * FBornD. Derivative of Born term with respect to dielectric constant.
   *
   * @return a double
   */
  public double FBornD() {
    return -(avagadroNumber * electronCharge * electronCharge / (4.0 * pi * vacumPermittivity * R * temperature)) * 1.0
        / Math.pow(getSolventDiElectricConstant(), 2.0) * bornX;
  }

  // second order derivatives

  /**
   * FBornTT. Second temperature derivative of Born term.
   *
   * @return a double
   */
  public double FBornTT() {
    return 2.0
        * (avagadroNumber * electronCharge * electronCharge
            / (4.0 * pi * vacumPermittivity * R * temperature * temperature * temperature))
        * (1.0 / getSolventDiElectricConstant() - 1.0) * bornX;
  }

  /**
   * FBornTD. Mixed temperature-dielectric derivative of Born term.
   *
   * @return a double
   */
  public double FBornTD() {
    return (avagadroNumber * electronCharge * electronCharge
        / (4.0 * pi * vacumPermittivity * R * temperature * temperature)) * 1.0
        / Math.pow(getSolventDiElectricConstant(), 2.0) * bornX;
  }

  /**
   * FBornTX. Mixed temperature-bornX derivative of Born term.
   *
   * @return a double
   */
  public double FBornTX() {
    return -(avagadroNumber * electronCharge * electronCharge
        / (4.0 * pi * vacumPermittivity * R * temperature * temperature))
        * (1.0 / getSolventDiElectricConstant() - 1.0);
  }

  /**
   * FBornDD. Second dielectric derivative of Born term.
   *
   * @return a double
   */
  public double FBornDD() {
    return 2.0 * (avagadroNumber * electronCharge * electronCharge / (4.0 * pi * vacumPermittivity * R * temperature))
        * 1.0 / Math.pow(getSolventDiElectricConstant(), 3.0) * bornX;
  }

  /**
   * FBornDX. Mixed dielectric-bornX derivative of Born term.
   *
   * @return a double
   */
  public double FBornDX() {
    return -(avagadroNumber * electronCharge * electronCharge / (4.0 * pi * vacumPermittivity * R * temperature)) * 1.0
        / Math.pow(getSolventDiElectricConstant(), 2.0);
  }

  /**
   * FBornXX.
   *
   * @return a double
   */
  public double FBornXX() {
    return 0.0;
  }

  /**
   * Getter for the field <code>eps</code>.
   *
   * @return a double
   */
  public double getEps() {
    return eps;
  }

  /**
   * Getter for the field <code>epsIonic</code>.
   *
   * @return a double
   */
  public double getEpsIonic() {
    return epsIonic;
  }

  /**
   * Getter for the field <code>epsIonicdV</code>.
   *
   * @return a double
   */
  public double getEpsIonicdV() {
    return epsIonicdV;
  }

  /**
   * Getter for the field <code>epsdV</code>.
   *
   * @return a double
   */
  public double getEpsdV() {
    return epsdV;
  }

  /**
   * Getter for the field <code>epsdVdV</code>.
   *
   * @return a double
   */
  public double getEpsdVdV() {
    return epsdVdV;
  }

  /**
   * Getter for the field <code>solventDiElectricConstant</code>.
   *
   * @return a double
   */
  public double getSolventDiElectricConstant() {
    return solventDiElectricConstant;
  }

  /**
   * Getter for the field <code>solventDiElectricConstantdT</code>.
   *
   * @return a double
   */
  public double getSolventDiElectricConstantdT() {
    return solventDiElectricConstantdT;
  }

  /**
   * Getter for the field <code>solventDiElectricConstantdTdT</code>.
   *
   * @return a double
   */
  public double getSolventDiElectricConstantdTdT() {
    return solventDiElectricConstantdTdT;
  }

  /**
   * Getter for the field <code>alphaLR2</code>.
   *
   * @return a double
   */
  public double getAlphaLR2() {
    return alphaLR2;
  }

  /**
   * getW.
   *
   * @return a double
   */
  public double getW() {
    return W;
  }

  /**
   * getWT.
   *
   * @return a double
   */
  public double getWT() {
    return WT;
  }

  /**
   * Getter for the field <code>diElectricConstantdT</code>.
   *
   * @return a double
   */
  public double getDielectricConstantdT() {
    return diElectricConstantdT;
  }

  /**
   * Getter for the field <code>diElectricConstantdV</code>.
   *
   * @return a double
   */
  public double getDielectricConstantdV() {
    return diElectricConstantdV;
  }

  /**
   * getXLR.
   *
   * @return a double
   */
  public double getXLR() {
    return XLR;
  }

  /**
   * Getter for the field <code>shieldingParameter</code>.
   *
   * @return a double
   */
  public double getShieldingParameter() {
    return shieldingParameter;
  }

  /**
   * getAlphaLRT.
   *
   * @return a double
   */
  public double getAlphaLRT() {
    return alphaLRdT;
  }

  /**
   * getAlphaLRV.
   *
   * @return a double
   */
  public double getAlphaLRV() {
    return alphaLRdV;
  }

  /**
   * getDielectricT.
   *
   * @return a double
   */
  public double getDielectricT() {
    return diElectricConstantdT;
  }

  /**
   * getDielectricV.
   *
   * @return a double
   */
  public double getDielectricV() {
    return diElectricConstantdV;
  }

  /**
   * setFurstIonicCoefficient.
   *
   * @param params an array of type double
   */
  public void setFurstIonicCoefficient(double[] params) {
  }

  /**
   * Getter for the field <code>epsIonicdVdV</code>.
   *
   * @return a double
   */
  public double getEpsIonicdVdV() {
    return epsIonicdVdV;
  }
}
