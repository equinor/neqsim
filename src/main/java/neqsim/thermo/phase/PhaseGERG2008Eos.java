package neqsim.thermo.phase;

import org.netlib.util.doubleW;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentGERG2008Eos;
import neqsim.thermo.util.gerg.GERG2008Type;
import neqsim.thermo.util.gerg.MultiFluidResidualDerivatives;
import neqsim.thermo.util.gerg.NeqSimGERG2008;

/**
 * PhaseGERG2008Eos class.
 *
 * @author victorigi
 * @version $Id: $Id
 */

// --- DISCLAIMER BEGIN ---
// This class is not yet done
// Some of the properties releated to the helmholtz free energy and its derivatives
// are not yet implemented
// --- DISCLAIMER END ---
public class PhaseGERG2008Eos extends PhaseEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  int IPHASE = 0;
  boolean okVolume = true;
  double enthalpy = 0.0;
  double entropy = 0.0;
  double gibbsEnergy = 0.0;
  double CpGERG2008 = 0.0;
  double CvGERG2008 = 0.0;
  double internalEnery = 0.0;
  double JTcoef = 0.0;
  transient doubleW[] a0 = null;
  transient doubleW[][] ar = null;
  double kappa = 0.0;
  double W = 0.0;

  /** The GERG-2008 model variant to use. Default is STANDARD. */
  private GERG2008Type gergModelType = GERG2008Type.STANDARD;

  // Caching state for performance optimization
  private transient double cachedTemperature = Double.NaN;
  private transient double cachedPressure = Double.NaN;
  private transient double[] cachedMoleFractions = null;
  /** Analytical mole-number derivatives of the residual Helmholtz energy at the cached state. */
  private transient MultiFluidResidualDerivatives residualDerivatives = null;
  /** Phase amount used to evaluate the cached mole-number Hessian. */
  private transient double derivativeAmount;
  private transient PhaseType cachedPhaseType = null;
  private transient boolean propertiesCalculated = false;
  private transient boolean phaseEnvelopeCalculation = false;

  /**
   * Constructor for PhaseGERG2008Eos.
   */
  public PhaseGERG2008Eos() {
    thermoPropertyModelName = "GERG2008 Eos";
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhaseGERG2008Eos clone() {
    PhaseGERG2008Eos clonedPhase = null;
    try {
      clonedPhase = (PhaseGERG2008Eos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhaseGERG2008Eos", ex);
    }

    if (cachedMoleFractions != null) {
      clonedPhase.cachedMoleFractions = cachedMoleFractions.clone();
    }
    return clonedPhase;
  }

  /**
   * Get the GERG-2008 model type used by this phase.
   *
   * @return the GERG model type
   */
  public GERG2008Type getGergModelType() {
    return gergModelType;
  }

  /**
   * Set the GERG-2008 model type for this phase.
   *
   * @param modelType the GERG model type to use
   */
  public void setGergModelType(GERG2008Type modelType) {
    if (gergModelType != modelType) {
      invalidateCache();
    }
    this.gergModelType = modelType;
    if (modelType == GERG2008Type.HYDROGEN_ENHANCED) {
      thermoPropertyModelName = "GERG2008-H2 Eos";
    } else if (modelType == GERG2008Type.AMMONIA_EXTENDED) {
      thermoPropertyModelName = "GERG2008-NH3 Eos";
    } else {
      thermoPropertyModelName = "GERG2008 Eos";
    }
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentGERG2008Eos(name, moles, molesInPhase, compNumber);
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    PhaseType referencePhaseType = isLiquidPhase(pt) ? PhaseType.LIQUID : PhaseType.GAS;
    IPHASE = referencePhaseType == PhaseType.LIQUID ? -1 : -2;
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    setType(referencePhaseType);

    if (!okVolume) {
      IPHASE = referencePhaseType == PhaseType.LIQUID ? -2 : -1;
      super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
      setType(referencePhaseType);
    }

    // For initType >= 1, check if state has changed since last calculation
    // The temperature and pressure are now updated by super.init()
    if (initType >= 1) {
      // Check if we can skip GERG calculations (state unchanged)
      if (propertiesCalculated && !hasStateChanged()) {
        // State unchanged - skip expensive GERG-2008 calculations, but keep the
        // component-level fugacity fields synchronized with the phase cache.
        synchronizeComponentFugacities();
        return;
      }

      double[] temp = new double[18];
      temp = getProperties_GERG2008();
      a0 = getAlpha0_GERG2008();
      ar = getAlphares_GERG2008();

      Z = temp[1];

      W = temp[11];

      JTcoef = temp[13];

      kappa = temp[14];
      gibbsEnergy = temp[12];
      internalEnery = temp[6];
      enthalpy = temp[7];
      entropy = temp[8];
      CpGERG2008 = temp[10];
      CvGERG2008 = temp[9];
      super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
      setType(referencePhaseType);

      // Cache current state after successful calculation
      cacheCurrentState();
      residualDerivatives = null;
      propertiesCalculated = true;
      synchronizeComponentFugacities();
    }
  }

  /**
   * Tests whether this initialized gas-labelled phase holds the subcritical dense root that a liquid request also
   * gives. A single-phase flash uses this to keep the liquid label when the dense root was found through its vapour
   * trial.
   *
   * @return true if the phase is labelled gas, is below the pseudo-critical temperature, is denser than the
   *         pseudo-critical density and a liquid request reproduces its density
   */
  public boolean isSubcriticalDenseGasRoot() {
    return new NeqSimGERG2008(this, gergModelType).isSubcriticalDenseGasRoot(solvedGergMolarDensity());
  }

  /**
   * Checks the gas or liquid label of this initialized phase against its solved molar density.
   *
   * @return confirmed fluid type, or the current type if the classification is ambiguous
   */
  public PhaseType getConfirmedFluidRootType() {
    return new NeqSimGERG2008(this, gergModelType).getConfirmedFluidRootType();
  }

  /**
   * Returns the molar density from the last initialization when it was solved with the GERG-2008 kernel.
   *
   * @return molar density in mol/L, or NaN when the density of this phase is not a GERG-2008 density
   */
  protected double solvedGergMolarDensity() {
    // NeqSim's internal molar volume is in 10^-5 m3/mol, GERG density is in mol/L.
    return 100.0 / getMolarVolume();
  }

  /** Copy the current phase fugacity coefficients into the component state used by flash algorithms. */
  private void synchronizeComponentFugacities() {
    for (int i = 0; i < numberOfComponents; i++) {
      componentArray[i].fugcoef(this);
    }
  }

  /** Return whether a phase type requests a liquid density root. */
  private boolean isLiquidPhase(PhaseType phaseType) {
    return phaseType == PhaseType.LIQUID || phaseType == PhaseType.OIL || phaseType == PhaseType.AQUEOUS;
  }

  /**
   * Check if the thermodynamic state (T, P, composition) has changed since last calculation.
   *
   * @return true if state has changed, false if unchanged
   */
  private boolean hasStateChanged() {
    // Check temperature
    if (Double.compare(temperature, cachedTemperature) != 0) {
      return true;
    }
    // Check pressure
    if (Double.compare(pressure, cachedPressure) != 0) {
      return true;
    }
    if (getType() != cachedPhaseType) {
      return true;
    }
    // Check composition
    if (cachedMoleFractions == null || cachedMoleFractions.length != numberOfComponents) {
      return true;
    }
    for (int i = 0; i < numberOfComponents; i++) {
      if (Double.compare(getComponent(i).getx(), cachedMoleFractions[i]) != 0) {
        return true;
      }
    }
    return false;
  }

  /**
   * Cache the current thermodynamic state for change detection.
   */
  private void cacheCurrentState() {
    cachedTemperature = temperature;
    cachedPressure = pressure;
    cachedPhaseType = getType();
    if (cachedMoleFractions == null || cachedMoleFractions.length != numberOfComponents) {
      cachedMoleFractions = new double[numberOfComponents];
    }
    for (int i = 0; i < numberOfComponents; i++) {
      cachedMoleFractions[i] = getComponent(i).getx();
    }
  }

  /**
   * Invalidate the cached state, forcing recalculation on next init.
   */
  public void invalidateCache() {
    propertiesCalculated = false;
    cachedTemperature = Double.NaN;
    cachedPressure = Double.NaN;
    cachedMoleFractions = null;
    residualDerivatives = null;
    cachedPhaseType = null;
  }

  /**
   * Select the density-root refinement that was used while the phase-envelope tracer differentiated fugacity
   * coefficients numerically. The tracer no longer sets it: the fugacity derivatives are analytical and do not depend
   * on how the density root is refined.
   *
   * @param enabled true to refine density roots without the analytical pressure slope
   */
  public void setPhaseEnvelopeCalculation(boolean enabled) {
    if (phaseEnvelopeCalculation != enabled) {
      phaseEnvelopeCalculation = enabled;
      residualDerivatives = null;
    }
  }

  /**
   * Check whether the density-root refinement of the former numerical phase-envelope derivatives is selected.
   *
   * @return true if density roots are refined without the analytical pressure slope
   */
  public boolean isPhaseEnvelopeCalculation() {
    return phaseEnvelopeCalculation;
  }

  /**
   * Get the logarithm of a component fugacity coefficient from the residual Helmholtz energy.
   *
   * <p>
   * The residual chemical potential is the analytical derivative {@code d(n*alphaR)/dni} at constant temperature and
   * volume, and {@code ln(phi_i) = mu_i^R/(RT) - ln(Z)}. The derivatives of all components are evaluated together and
   * kept for the current phase state.
   * </p>
   *
   * @param componentNumber component index in this phase
   * @return natural logarithm of the fugacity coefficient
   */
  public double getLogFugacityCoefficient(int componentNumber) {
    return getResidualDerivatives().getLogFugacityCoefficient(componentNumber);
  }

  /**
   * Get the dimensionless residual chemical potential of a component.
   *
   * @param componentNumber component index in this phase
   * @return residual chemical potential divided by {@code RT}
   */
  public double getResidualChemicalPotential(int componentNumber) {
    return getResidualDerivatives().getdFdN(componentNumber);
  }

  /**
   * Get the temperature derivative of the dimensionless residual chemical potential of a component.
   *
   * @param componentNumber component index in this phase
   * @return derivative in reciprocal kelvin, at constant volume and mole numbers
   */
  public double getResidualChemicalPotentialdT(int componentNumber) {
    return getResidualDerivatives().getdFdNdT(componentNumber);
  }

  /**
   * Get the volume derivative of the dimensionless residual chemical potential of a component.
   *
   * @param componentNumber component index in this phase
   * @return derivative per unit of the phase volume, at constant temperature and mole numbers
   */
  public double getResidualChemicalPotentialdV(int componentNumber) {
    MultiFluidResidualDerivatives derivatives = getResidualDerivatives();
    return derivatives.getdFdNdlnV(componentNumber) * derivatives.getMolarDensity() / (100.0 * getAmount());
  }

  /**
   * Get the derivative of the dimensionless residual chemical potential of a component with respect to the mole number
   * of another.
   *
   * @param componentNumber component index in this phase
   * @param otherComponentNumber index of the component whose mole number varies
   * @return derivative in reciprocal mole, at constant temperature and volume
   */
  public double getResidualChemicalPotentialdN(int componentNumber, int otherComponentNumber) {
    // At fixed T, density and composition the Hessian scales inversely with phase amount.
    double derivative = getResidualDerivatives().getdFdNdN(componentNumber, otherComponentNumber);
    double amount = getAmount();
    return amount == derivativeAmount ? derivative : derivative * derivativeAmount / amount;
  }

  /**
   * Get the temperature derivative of the logarithm of a component fugacity coefficient.
   *
   * @param componentNumber component index in this phase
   * @return derivative in reciprocal kelvin, at constant pressure and composition
   */
  public double getLogFugacityCoefficientdT(int componentNumber) {
    return getResidualDerivatives().getLogFugacityCoefficientdT(componentNumber);
  }

  /**
   * Get the partial molar volume of a component.
   *
   * @param componentNumber component index in this phase
   * @return partial molar volume in the unit of {@link #getMolarVolume()}
   */
  public double getPartialMolarVolume(int componentNumber) {
    MultiFluidResidualDerivatives derivatives = getResidualDerivatives();
    return derivatives.getRelativePartialMolarVolume(componentNumber) * 100.0 / derivatives.getMolarDensity();
  }

  /**
   * Mole number that the derivatives of this phase refer to.
   *
   * @return moles in the phase, or one mole for an empty phase
   */
  private double getAmount() {
    return numberOfMolesInPhase > 0.0 ? numberOfMolesInPhase : 1.0;
  }

  /**
   * Get the mole-number derivatives of the residual Helmholtz energy at the current phase state.
   *
   * @return derivatives at the temperature, the composition and the density root of this phase
   * @throws IllegalStateException if the phase has no positive density or compressibility factor
   */
  private MultiFluidResidualDerivatives getResidualDerivatives() {
    boolean changed = hasStateChanged();
    if (residualDerivatives == null || changed) {
      double molarDensity = getDensity_GERG2008() / getMolarMass() / 1000.0;
      MultiFluidResidualDerivatives derivatives = Double.isFinite(molarDensity) && molarDensity > 0.0
          ? evaluateResidualDerivatives(molarDensity)
          : null;
      if (derivatives == null || !(derivatives.getCompressibility() > 0.0)) {
        throw new IllegalStateException("GERG fugacity calculation requires positive density and compressibility: T="
            + getTemperature() + ", P=" + getPressure() + ", phase=" + getType() + ", density=" + molarDensity + ", Z="
            + (derivatives == null ? Double.NaN : derivatives.getCompressibility()));
      }
      // A direct read can precede init at a trial state. Publish its key with the derivatives,
      // while keeping bulk properties invalid until init has evaluated them for that key.
      if (changed) {
        propertiesCalculated = false;
        cacheCurrentState();
      }
      derivativeAmount = getAmount();
      residualDerivatives = derivatives;
    }
    return residualDerivatives;
  }

  /**
   * Evaluate residual Helmholtz energy at specified density and composition.
   *
   * @param molarDensity molar density in mol/L
   * @param composition NeqSim component mole fractions
   * @return dimensionless residual Helmholtz energy
   */
  protected double residualHelmholtzEnergy(double molarDensity, double[] composition) {
    NeqSimGERG2008 gerg = new NeqSimGERG2008(this, gergModelType);
    return gerg.getResidualHelmholtzEnergy(temperature, molarDensity, composition);
  }

  /**
   * Evaluate the mole-number derivatives of the residual Helmholtz energy of this phase with its mixture model.
   *
   * @param molarDensity molar density in mol/L
   * @return derivatives at the temperature and composition of this phase
   */
  protected MultiFluidResidualDerivatives evaluateResidualDerivatives(double molarDensity) {
    return new NeqSimGERG2008(this, gergModelType).getResidualDerivatives(temperature, molarDensity);
  }

  /** {@inheritDoc} */
  @Override
  public double getGibbsEnergy() {
    return gibbsEnergy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getZ() {
    return Z;
  }

  /** {@inheritDoc} */
  @Override
  public double getJouleThomsonCoefficient() {
    return JTcoef * 100.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getEnthalpy() {
    return enthalpy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropy() {
    return entropy * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getInternalEnergy() {
    return internalEnery * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getCp() {
    return CpGERG2008 * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getCv() {
    return CvGERG2008 * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    return getMolarMass() * 1e5 / getDensity_GERG2008();
  }

  /** {@inheritDoc} */
  @Override
  public double calcPressure() {
    return numberOfMolesInPhase / getVolume() * R * temperature * (1 + ar[0][1].val);
  }

  /** {@inheritDoc} */
  @Override
  public double calcPressuredV() {
    return -Math.pow(getDensity() / getMolarMass(), 2) * R * temperature * (1 + 2 * ar[0][1].val + ar[0][2].val)
        / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(int i) {
    return ((ComponentEosInterface) getComponent(i)).dFdN(this, this.getNumberOfComponents(), temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int i, int j) {
    return ((ComponentEosInterface) getComponent(i)).dFdNdN(j, this, this.getNumberOfComponents(), temperature,
        pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(int i) {
    return ((ComponentEosInterface) getComponent(i)).dFdNdV(this, this.getNumberOfComponents(), temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(int i) {
    return ((ComponentEosInterface) getComponent(i)).dFdNdT(this, this.getNumberOfComponents(), temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    // d/dT d/dV (F/RT) = -(1/(R T)) * (dP/dT)_V + P/(R T^2)
    if (ar == null) {
      return super.dFdTdV();
    }
    double dPdT = getdPdTVn();
    double p = calcPressure();
    return -dPdT / (R * temperature) + p / (R * temperature * temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdV() {
    // During early initialisation the Helmholtz derivative array may not yet be
    // populated. In that case fall back to the default implementation.
    if (ar == null) {
      return super.dFdVdV();
    }
    // F = n alphaR(tau, delta) with delta proportional to n / V
    double volume = getVolume();
    return numberOfMolesInPhase * (2.0 * ar[0][1].val + ar[0][2].val) / (volume * volume);
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity() {
    return getDensity_GERG2008();
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the density calculated directly from GERG-2008 equation of state without requiring physical property
   * initialization.
   * </p>
   */
  @Override
  public double getDensity(String unit) {
    double refDensity = getDensity_GERG2008(); // density in kg/m3
    double conversionFactor = 1.0;
    switch (unit) {
    case "kg/m3":
      conversionFactor = 1.0;
      break;
    case "mol/m3":
      conversionFactor = 1.0 / getMolarMass();
      break;
    case "lb/ft3":
      conversionFactor = 0.0624279606;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refDensity * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdTVn() {
    return (getNumberOfMolesInPhase() / getVolume()) * R * (1 + ar[0][1].val - ar[1][1].val);
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdVTn() {
    return -Math.pow(getNumberOfMolesInPhase() / getVolume(), 2) * R * temperature
        * (1 + 2 * ar[0][1].val + ar[0][2].val) / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getdPdrho() {
    return R * temperature * (1 + 2 * ar[0][1].val + ar[0][2].val);
  }

  /** {@inheritDoc} */
  @Override
  public double getGresTP() {
    double ar00 = ar != null ? ar[0][0].val : 0.0;
    double ar01 = ar != null ? ar[0][1].val : 0.0;
    return numberOfMolesInPhase * R * temperature * (ar00 + ar01);
  }

  /** {@inheritDoc} */
  @Override
  public double getHresTP() {
    double ar10 = ar != null ? ar[1][0].val : 0.0;
    double ar01 = ar != null ? ar[0][1].val : 0.0;
    return numberOfMolesInPhase * R * temperature * (ar10 + ar01);
  }

  /**
   * Get a snapshot of the cached ideal Helmholtz energy derivatives.
   *
   * @return array of {@link org.netlib.util.doubleW} containing \u03b1₀ and its derivatives
   */
  public doubleW[] getAlpha0() {
    return a0 == null ? null : copyDerivatives(a0);
  }

  /**
   * Get a snapshot of the cached residual Helmholtz energy derivatives.
   *
   * @return matrix of {@link org.netlib.util.doubleW} containing \u03b1ᵣ and its derivatives
   */
  public doubleW[][] getAlphaRes() {
    if (ar == null) {
      return null;
    }
    doubleW[][] snapshot = new doubleW[ar.length][];
    for (int i = 0; i < ar.length; i++) {
      snapshot[i] = copyDerivatives(ar[i]);
    }
    return snapshot;
  }

  /**
   * Copy the mutable wrappers when exporting cached Helmholtz derivatives.
   *
   * @param values initialized derivative vector
   * @return independent copy of the vector
   */
  private static doubleW[] copyDerivatives(doubleW[] values) {
    doubleW[] snapshot = new doubleW[values.length];
    for (int i = 0; i < values.length; i++) {
      snapshot[i] = new doubleW(values[i].val);
    }
    return snapshot;
  }

  /** {@inheritDoc} */
  @Override
  public double getDensity_GERG2008() {
    NeqSimGERG2008 gerg = new NeqSimGERG2008(this, gergModelType);
    return gerg.getMolarDensity() * getMolarMass() * 1000.0;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getProperties_GERG2008() {
    NeqSimGERG2008 gerg = new NeqSimGERG2008(this, gergModelType);
    return gerg.propertiesGERG();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[] getAlpha0_GERG2008() {
    NeqSimGERG2008 gerg = new NeqSimGERG2008(this, gergModelType);
    return gerg.getAlpha0_GERG2008();
  }

  /** {@inheritDoc} */
  @Override
  public doubleW[][] getAlphares_GERG2008() {
    NeqSimGERG2008 gerg = new NeqSimGERG2008(this, gergModelType);
    return gerg.getAlphares_GERG2008();
  }
}
