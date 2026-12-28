package neqsim.thermo.util.sulfur;

/**
 * Elemental sulfur vapour, as an equilibrium mixture of S2 to S8, in a gas with other species.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class SulfurVapourState {
  /** Moles of all sulfur molecules. */
  private final double moleculeMoles;

  /** Sum of the partial pressures of S2 to S8 [bar]. */
  private final double partialPressureBar;

  /** Total enthalpy relative to orthorhombic sulfur at 298.15 K [J]. */
  private final double enthalpyJ;

  /**
   * Creates a state.
   *
   * @param moleculeMoles moles of sulfur molecules
   * @param partialPressureBar partial pressure of all sulfur molecules [bar]
   * @param enthalpyJ total enthalpy relative to orthorhombic sulfur at 298.15 K [J]
   */
  SulfurVapourState(double moleculeMoles, double partialPressureBar, double enthalpyJ) {
    this.moleculeMoles = moleculeMoles;
    this.partialPressureBar = partialPressureBar;
    this.enthalpyJ = enthalpyJ;
  }

  /**
   * Returns the amount of sulfur molecules.
   *
   * @return moles of S2 to S8 together
   */
  public double getMoleculeMoles() {
    return moleculeMoles;
  }

  /**
   * Returns the partial pressure of all sulfur molecules.
   *
   * @return pressure [bar]
   */
  public double getPartialPressureBar() {
    return partialPressureBar;
  }

  /**
   * Returns the total enthalpy, with the heat of formation of the vapour.
   *
   * @return enthalpy relative to orthorhombic sulfur at 298.15 K [J]
   */
  public double getEnthalpyJ() {
    return enthalpyJ;
  }
}
