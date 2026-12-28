package neqsim.thermo.system;

import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.util.exception.IsNaNException;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhasePureComponentSolid;
import neqsim.thermo.util.gerg.GERG2008Type;
import neqsim.thermo.util.gerg.NeqSimGERG2008;
import neqsim.thermo.util.gerg.ReferenceFluidMapping;

/**
 * This class defines a thermodynamic system using the GERG2008Eos equation of state.
 *
 * <p>
 * The system can use either the standard GERG-2008 model or the GERG-2008-H2 variant with improved hydrogen parameters.
 * The default is the standard GERG-2008 model.
 * </p>
 *
 * @author victorigi
 * @version $Id: $Id
 */

// --- DISCLAIMER BEGIN ---
// This class is not yet done
// Some of the properties releated to the helmholtz energy and its derivatives
// are not yet implemented
// --- DISCLAIMER END ---
public class SystemGERG2008Eos extends SystemEos {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Fraction of the critical temperature above which the bubble pressure is searched between the spinodals. */
  private static final double NEAR_CRITICAL_REDUCED_TEMPERATURE = 0.99;
  /** Margin for a critical temperature of the equation of state above the database value. It is 0.1 % for n-octane. */
  private static final double MAX_CRITICAL_TEMPERATURE_RATIO = 1.01;

  /** The GERG-2008 model variant to use. Default is STANDARD. */
  private GERG2008Type gergModelType = GERG2008Type.STANDARD;

  /**
   * Constructor for SystemGERG2008Eos.
   */
  public SystemGERG2008Eos() {
    this(298.15, 1.0, false);
  }

  /**
   * Constructor for SystemGERG2008Eos.
   *
   * @param T The temperature in unit Kelvin
   * @param P The pressure in unit bara (absolute pressure)
   */
  public SystemGERG2008Eos(double T, double P) {
    this(T, P, false);
  }

  /**
   * Constructor for SystemGERG2008Eos.
   *
   * @param T The temperature in unit Kelvin
   * @param P The pressure in unit bara (absolute pressure)
   * @param checkForSolids Set true to do solid phase check and calculations
   */
  public SystemGERG2008Eos(double T, double P, boolean checkForSolids) {
    super(T, P, checkForSolids);
    modelName = "GERG2008-EOS";
    setDirectTpdStabilitySeedSupported(getClass() == SystemGERG2008Eos.class);

    for (int i = 0; i < numberOfPhases; i++) {
      phaseArray[i] = new PhaseGERG2008Eos();
      phaseArray[i].setTemperature(T);
      phaseArray[i].setPressure(P);
    }

    if (solidPhaseCheck) {
      setNumberOfPhases(5);
      phaseArray[numberOfPhases - 1] = new PhasePureComponentSolid();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }

    // What could set hydratecheck? Will never be true
    if (hydrateCheck) {
      phaseArray[numberOfPhases - 1] = new PhaseHydrate();
      phaseArray[numberOfPhases - 1].setTemperature(T);
      phaseArray[numberOfPhases - 1].setPressure(P);
      phaseArray[numberOfPhases - 1].setRefPhase(phaseArray[1].getRefPhase());
    }
    this.useVolumeCorrection(false);
    commonInitialization();
  }

  /**
   * Solve the pure-fluid bubble pressure by equating the fugacities of two distinct GERG density roots. The residual
   * uses the GERG-2008 Helmholtz model of Kunz and Wagner (2012), doi:10.1021/je300655b. Close to the critical
   * temperature the search is limited to the pressures between the two spinodals, where both roots exist.
   *
   * @param fixedTemperature true for a pressure calculation at specified temperature
   * @return true when the pure-fluid pressure solve was handled here
   * @throws IsNaNException if no distinct, mechanically stable saturation roots can be resolved
   */
  @Override
  public boolean tryDirectBubblePoint(boolean fixedTemperature) throws IsNaNException {
    if (!fixedTemperature || getNumberOfComponents() != 1 || gergModelType != GERG2008Type.STANDARD
        || !(getPhase(0) instanceof PhaseGERG2008Eos)) {
      return false;
    }
    ComponentInterface component = getComponent(0);
    double temperature = getTemperature();
    if (!(temperature > 0.0 && temperature < MAX_CRITICAL_TEMPERATURE_RATIO * component.getTC())) {
      throw new IsNaNException(this, "tryDirectBubblePoint", "A subcritical temperature is required");
    }
    // Wilson's K correlation at K = 1 supplies only the starting pressure. The database vapor-pressure
    // extrapolation can already be outside the two-root interval (e.g. propane at 313.15 K).
    double pressureGuess = component.getPC()
        * Math.exp(5.373 * (1.0 + component.getAcentricFactor()) * (1.0 - component.getTC() / temperature));
    init(0);
    setBeta(1.0e-10);
    PhaseGERG2008Eos vapor = (PhaseGERG2008Eos) getPhase(0);
    PhaseGERG2008Eos liquid = (PhaseGERG2008Eos) getPhase(1);
    vapor.getComponent(0).setK(1.0);
    liquid.getComponent(0).setK(1.0);
    double low = 0.0;
    // Leave a margin above the tabulated critical pressure for differences between database and EOS constants.
    double high = 1.1 * component.getPC();
    if (temperature > NEAR_CRITICAL_REDUCED_TEMPERATURE * component.getTC()) {
      // Close to Tc both roots exist only in a pressure interval that is too narrow to find by trial: 0.04 bar for
      // ethane 0.3 K below Tc. The spinodal pressures are the ends of that interval.
      double[] spinodals = new NeqSimGERG2008(vapor, gergModelType).getNearCriticalSpinodalPressures();
      if (spinodals == null) {
        throw new IsNaNException(this, "tryDirectBubblePoint",
            "saturation pressure at or above the critical temperature of the equation of state");
      }
      low = Math.max(low, spinodals[0]);
      high = spinodals[1];
      pressureGuess = 0.5 * (low + high);
    }
    for (int iteration = 0; iteration < 40 && pressureGuess > low && pressureGuess < high; iteration++) {
      setPressure(pressureGuess);
      init(1);
      double gap = vapor.getZ() - liquid.getZ();
      double next = Double.NaN;
      if (gap > 1.0e-8 && liquid.getZ() > 0.0 && vapor.getdPdVTn() < 0.0 && liquid.getdPdVTn() < 0.0) {
        // At fixed T, d(mu)/dP = V. Thus d ln(phiL/phiV) / d ln(P) = ZL - ZV.
        // Require a small pressure correction as well as equal fugacity when the roots approach one another.
        double residual = liquid.getComponent(0).getLogFugacityCoefficient()
            - vapor.getComponent(0).getLogFugacityCoefficient();
        if (!Double.isFinite(residual)) {
          break;
        }
        if (Math.abs(residual) <= 1.0e-9 * Math.min(1.0, gap)) {
          return true;
        }
        if (residual > 0.0) {
          low = pressureGuess;
        } else {
          high = pressureGuess;
        }
        next = pressureGuess * Math.exp(residual / gap);
      } else if (vapor.getConfirmedFluidRootType() == PhaseType.LIQUID) {
        // Near Tc even the Wilson seed may have only one root. A dense root reproduced by both requests
        // places the trial above saturation, a vapor root below. Neither is a converged bubble point.
        high = pressureGuess;
      } else if (liquid.getConfirmedFluidRootType() == PhaseType.GAS) {
        low = pressureGuess;
      } else {
        break;
      }
      pressureGuess = next > low && next < high ? next : 0.5 * (low + high);
    }
    throw new IsNaNException(this, "tryDirectBubblePoint", "Could not resolve two GERG saturation roots");
  }

  /** {@inheritDoc} */
  @Override
  protected void validateNewDatabaseComponent(String name) {
    super.validateNewDatabaseComponent(name);
    ReferenceFluidMapping.checkGergComponent(name, gergModelType);
  }

  /** {@inheritDoc} */
  @Override
  public SystemGERG2008Eos clone() {
    SystemGERG2008Eos clonedSystem = null;
    try {
      clonedSystem = (SystemGERG2008Eos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }

    return clonedSystem;
  }

  /**
   * commonInitialization.
   */
  public void commonInitialization() {
    setImplementedCompositionDeriativesofFugacity(false);
    setImplementedPressureDeriativesofFugacity(false);
    setImplementedTemperatureDeriativesofFugacity(false);
  }

  /**
   * Get the current GERG-2008 model type.
   *
   * @return the GERG model type (STANDARD or HYDROGEN_ENHANCED)
   */
  public GERG2008Type getGergModelType() {
    return gergModelType;
  }

  /**
   * Set the GERG-2008 model type.
   *
   * <p>
   * Use {@link GERG2008Type#STANDARD} for the original GERG-2008 model, or {@link GERG2008Type#HYDROGEN_ENHANCED} for
   * the GERG-2008-H2 model with improved hydrogen parameters from Beckmüller et al. (2021).
   * </p>
   *
   * @param modelType the GERG model type to use
   */
  public void setGergModelType(GERG2008Type modelType) {
    this.gergModelType = modelType;
    setDirectTpdStabilitySeedSupported(getClass() == SystemGERG2008Eos.class && modelType == GERG2008Type.STANDARD);
    if (modelType == GERG2008Type.HYDROGEN_ENHANCED) {
      modelName = "GERG2008-H2-EOS";
    } else if (modelType == GERG2008Type.AMMONIA_EXTENDED) {
      modelName = "GERG2008-NH3-EOS";
    } else {
      modelName = "GERG2008-EOS";
    }
    // Update all phases to use the new model type
    for (int i = 0; i < numberOfPhases; i++) {
      if (phaseArray[i] instanceof PhaseGERG2008Eos) {
        ((PhaseGERG2008Eos) phaseArray[i]).setGergModelType(modelType);
      }
    }
  }

  /**
   * Enable the GERG-2008-H2 model with improved hydrogen parameters.
   *
   * <p>
   * This is a convenience method equivalent to calling {@code setGergModelType(GERG2008Type.HYDROGEN_ENHANCED)}.
   * </p>
   *
   * <p>
   * Reference: Beckmüller et al., J. Phys. Chem. Ref. Data 50, 013102 (2021), doi:10.1063/5.0040533.
   * </p>
   */
  public void useHydrogenEnhancedModel() {
    setGergModelType(GERG2008Type.HYDROGEN_ENHANCED);
  }

  /**
   * Check if the hydrogen-enhanced GERG-2008-H2 model is being used.
   *
   * @return true if using GERG-2008-H2, false if using standard GERG-2008
   */
  public boolean isUsingHydrogenEnhancedModel() {
    return gergModelType == GERG2008Type.HYDROGEN_ENHANCED;
  }

  /**
   * Enable the GERG-2008-NH3 model with ammonia as the 22nd component.
   *
   * <p>
   * This is a convenience method equivalent to calling {@code setGergModelType(GERG2008Type.AMMONIA_EXTENDED)}.
   * </p>
   *
   * <p>
   * Reference: Neumann, T., Herrig, S., Bell, I.H., Beckmüller, R., Span, R., Thol, M. (2020). "Ammonia as a
   * constituent in natural gases - Tables for the GERG-2008 mixture model". Fluid Phase Equilibria, 511, 112496.
   * </p>
   */
  public void useAmmoniaExtendedModel() {
    setGergModelType(GERG2008Type.AMMONIA_EXTENDED);
  }

  /**
   * Check if the ammonia-extended GERG-2008-NH3 model is being used.
   *
   * @return true if using GERG-2008-NH3, false otherwise
   */
  public boolean isUsingAmmoniaExtendedModel() {
    return gergModelType == GERG2008Type.AMMONIA_EXTENDED;
  }
}
