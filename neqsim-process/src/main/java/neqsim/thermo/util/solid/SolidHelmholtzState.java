package neqsim.thermo.util.solid;

import java.io.Serializable;

/**
 * Immutable molar property state returned by a solid Helmholtz equation of state.
 *
 * @author esol
 * @version 1.0
 */
public final class SolidHelmholtzState implements Serializable {
  /** Serialization version identifier. */
  private static final long serialVersionUID = 1000L;

  /** Molar volume in m3/mol. */
  private final double molarVolume;
  /** Molar Helmholtz energy in J/mol. */
  private final double helmholtzEnergy;
  /** Molar internal energy in J/mol. */
  private final double internalEnergy;
  /** Molar entropy in J/(mol K). */
  private final double entropy;
  /** Molar enthalpy in J/mol. */
  private final double enthalpy;
  /** Molar Gibbs energy in J/mol. */
  private final double gibbsEnergy;
  /** Molar constant-pressure heat capacity in J/(mol K). */
  private final double heatCapacityCp;
  /** Molar constant-volume heat capacity in J/(mol K). */
  private final double heatCapacityCv;
  /** Natural logarithm of the fugacity coefficient. */
  private final double logFugacityCoefficient;

  /**
   * Construct a solid thermodynamic state.
   *
   * @param molarVolume molar volume in m3/mol; must be positive
   * @param helmholtzEnergy molar Helmholtz energy in J/mol
   * @param internalEnergy molar internal energy in J/mol
   * @param entropy molar entropy in J/(mol K)
   * @param enthalpy molar enthalpy in J/mol
   * @param gibbsEnergy molar Gibbs energy or chemical potential in J/mol
   * @param heatCapacityCp molar constant-pressure heat capacity in J/(mol K)
   * @param heatCapacityCv molar constant-volume heat capacity in J/(mol K)
   * @param logFugacityCoefficient natural logarithm of the fugacity coefficient
   * @throws IllegalArgumentException if molar volume is not finite and positive
   */
  public SolidHelmholtzState(double molarVolume, double helmholtzEnergy, double internalEnergy, double entropy,
      double enthalpy, double gibbsEnergy, double heatCapacityCp, double heatCapacityCv,
      double logFugacityCoefficient) {
    if (!(molarVolume > 0.0) || !Double.isFinite(molarVolume)) {
      throw new IllegalArgumentException("Molar volume must be finite and positive.");
    }
    this.molarVolume = molarVolume;
    this.helmholtzEnergy = helmholtzEnergy;
    this.internalEnergy = internalEnergy;
    this.entropy = entropy;
    this.enthalpy = enthalpy;
    this.gibbsEnergy = gibbsEnergy;
    this.heatCapacityCp = heatCapacityCp;
    this.heatCapacityCv = heatCapacityCv;
    this.logFugacityCoefficient = logFugacityCoefficient;
  }

  /**
   * Returns the molar volume.
   *
   * @return molar volume in m3/mol
   */
  public double getMolarVolume() {
    return molarVolume;
  }

  /**
   * Returns the molar Helmholtz energy.
   *
   * @return molar Helmholtz energy in J/mol
   */
  public double getHelmholtzEnergy() {
    return helmholtzEnergy;
  }

  /**
   * Returns the molar internal energy.
   *
   * @return molar internal energy in J/mol
   */
  public double getInternalEnergy() {
    return internalEnergy;
  }

  /**
   * Returns the molar entropy.
   *
   * @return molar entropy in J/(mol K)
   */
  public double getEntropy() {
    return entropy;
  }

  /**
   * Returns the molar enthalpy.
   *
   * @return molar enthalpy in J/mol
   */
  public double getEnthalpy() {
    return enthalpy;
  }

  /**
   * Returns the molar Gibbs energy.
   *
   * @return molar Gibbs energy in J/mol
   */
  public double getGibbsEnergy() {
    return gibbsEnergy;
  }

  /**
   * Returns the molar constant-pressure heat capacity.
   *
   * @return molar constant-pressure heat capacity in J/(mol K)
   */
  public double getHeatCapacityCp() {
    return heatCapacityCp;
  }

  /**
   * Returns the molar constant-volume heat capacity.
   *
   * @return molar constant-volume heat capacity in J/(mol K)
   */
  public double getHeatCapacityCv() {
    return heatCapacityCv;
  }

  /**
   * Returns the logarithmic fugacity coefficient.
   *
   * @return natural logarithm of the fugacity coefficient
   */
  public double getLogFugacityCoefficient() {
    return logFugacityCoefficient;
  }
}