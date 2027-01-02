package neqsim.thermo.system;

/**
 * Named levels for thermodynamic fluid initialization. These do not initialize physical-property models.
 *
 * @author NeqSim Developers
 * @version 1.0
 */
public enum ThermodynamicInitLevel {
  /** Feed composition and phase bookkeeping, without evaluating the EOS. */
  COMPOSITION(0),
  /** EOS state, including molar volume, compressibility and fugacity coefficients. */
  EOS(1),
  /** EOS state and caloric properties, including enthalpy, entropy and heat capacities. */
  CALORIC(2),
  /** Caloric level plus composition derivatives of the fugacity coefficients. */
  COMPOSITION_DERIVATIVES(3),
  /** Legacy whole-fluid mode for numerical temperature and pressure derivatives of log fugacity coefficients. */
  NUMERICAL_TP_DERIVATIVES(4);

  private final int legacyCode;

  /**
   * Creates a named level with an explicit legacy integer code.
   *
   * @param legacyCode code accepted by the integer initialization API
   */
  ThermodynamicInitLevel(int legacyCode) {
    this.legacyCode = legacyCode;
  }

  /**
   * Returns the code used to dispatch to the model's existing integer implementation.
   *
   * @return legacy code, independent of enum declaration order
   */
  int legacyCode() {
    return legacyCode;
  }
}
