package neqsim.thermodynamicoperations.flashops.saturationops;

import static neqsim.thermo.ThermodynamicConstantsInterface.R;

import org.apache.commons.math3.analysis.UnivariateFunction;
import org.apache.commons.math3.analysis.solvers.BrentSolver;
import neqsim.thermo.component.ComponentHydrateGF;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Dissociation boundary for coexisting ice Ih, structure I methane hydrate and methane-rich vapor.
 *
 * <p>
 * Computes (mu_hydrate - mu_ice)/(RT) per water molecule using the NeqSim GF cage model and dry SRK methane fugacity.
 * The empty-lattice reference is constrained by the measured quadruple point and the calorimetric dissociation
 * enthalpy. See docs/benchmarks/methane_ice_hydrate.md for the equations, approximations and benchmark. These intensive
 * properties assume coexistence. They do not determine the phase split or the amounts of hydrate and ice.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class MethaneIceHydrateEquilibrium {
  private static final double MIN_T = 240.0;
  // Circone, Kirby and Stern (2005), 2.55 MPa and 272.85 K.
  private static final double TQ = 272.85;
  private static final double PQ = 25.5;
  // Handa (1986), CH4.6H2O to ice and gas, J/mol of methane, 273.15 K and 1 atm.
  private static final double DISSOCIATION_ENTHALPY = 18130.0;
  private static final double CALORIMETRY_PRESSURE = 1.01325;
  private static final double PA_PER_BAR = 1.0e5;
  private static final double CLOSURE = 1.0e-11;
  private final SystemInterface gas = new SystemSrkEos(TQ, PQ);
  private final ComponentHydrateGF methane = new ComponentHydrateGF("methane", 1, 1, 0);
  private final double deltaVolume;
  private final double referenceOccupancyTerm;
  private final double referenceEnthalpy;

  /** Prepares one isolated gas calculation and the reference terms for structure I. */
  MethaneIceHydrateEquilibrium() {
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    gas.init(0);
    gas.init(1);
    PhaseInterface vapor = gas.getPhase(0);
    deltaVolume = methane.getMolarVolumeHydrate(0, TQ) - methane.getMolarVolumeHydrate(-1, TQ);
    double h = 0;
    for (int cage = 0; cage < 2; cage++) {
      double product = langmuirProduct(cage, vapor);
      double theta = product / (1.0 + product);
      // Match the derivative at fixed guest fugacity to the heat released per occupied cage.
      double binding = R * methane.logLangmuirInverseTemperatureDerivative(0, cage, vapor);
      h += methane.getCavprwat(0, cage) * theta * (binding - DISSOCIATION_ENTHALPY);
    }
    referenceEnthalpy = h;
    referenceOccupancyTerm = occupancyTerm(vapor);
  }

  /**
   * Checks the chemical identity for a boundary query. Positive inventory does not establish coexistence.
   *
   * @param fluid feed to inspect
   * @throws IllegalArgumentException for any feed other than binary methane and water
   */
  public static void requireBinaryFeed(SystemInterface fluid) {
    if (fluid == null || fluid.getNumberOfComponents() != 2 || fluid.isChemicalSystem()
        || !fluid.hasComponent("methane", false) || !fluid.hasComponent("water", false)) {
      throw new IllegalArgumentException("Ice-hydrate boundary requires binary methane and water");
    }
    for (int i = 0; i < 2; i++) {
      double amount = fluid.getPhase(0).getComponent(i).getNumberOfmoles();
      if (!(amount > 0) || !Double.isFinite(amount)) {
        throw new IllegalArgumentException("Ice-hydrate boundary requires positive finite methane and water amounts");
      }
    }
  }

  /**
   * Computes the methane hydrate dissociation temperature in equilibrium with ice and vapor.
   *
   * @param pressureBar absolute pressure in bar
   * @return boundary temperature in K
   * @throws IllegalArgumentException if pressure has no boundary between 240 K and 272.85 K
   * @throws IllegalStateException if the model fails numerical closure
   */
  public static double temperature(double pressureBar) {
    if (!(pressureBar >= 1.0 && pressureBar <= PQ)) {
      throw new IllegalArgumentException("Pressure outside the methane ice-hydrate branch, upper limit 25.5 bara");
    }
    MethaneIceHydrateEquilibrium model = new MethaneIceHydrateEquilibrium();
    return solve(t -> model.evaluate(t, pressureBar), MIN_T, TQ);
  }

  /**
   * Computes the methane hydrate dissociation pressure in equilibrium with ice and vapor.
   *
   * @param temperatureK temperature in K
   * @return absolute boundary pressure in bar
   * @throws IllegalArgumentException if temperature is outside 240-272.85 K
   * @throws IllegalStateException if the model fails numerical closure
   */
  public static double pressure(double temperatureK) {
    if (!(temperatureK >= MIN_T && temperatureK <= TQ)) {
      throw new IllegalArgumentException("Ice-hydrate boundary requires temperature within 240-272.85 K");
    }
    MethaneIceHydrateEquilibrium model = new MethaneIceHydrateEquilibrium();
    return solve(p -> model.evaluate(temperatureK, p), 1.0, PQ);
  }

  /**
   * Solves the bracketed chemical potential equality and rechecks the residual.
   *
   * @param function dimensionless residual
   * @param low lower bound
   * @param high upper bound
   * @return verified root
   */
  private static double solve(UnivariateFunction function, double low, double high) {
    double left = function.value(low);
    double right = function.value(high);
    if (Math.abs(left) <= CLOSURE) {
      return low;
    }
    if (Math.abs(right) <= CLOSURE) {
      return high;
    }
    if (Math.signum(left) == Math.signum(right)) {
      throw new IllegalArgumentException("No methane ice-hydrate equilibrium within 240-272.85 K at this pressure");
    }
    double root = new BrentSolver(1.e-10).solve(64, function, low, high);
    if (!(Math.abs(function.value(root)) <= CLOSURE)) {
      throw new IllegalStateException("Ice-hydrate chemical potential residual did not close");
    }
    return root;
  }

  /**
   * Evaluates a fresh model at a candidate solution for verification.
   *
   * @param t temperature in K
   * @param p absolute pressure in bar
   * @return dimensionless chemical potential difference
   */
  static double residual(double t, double p) {
    return new MethaneIceHydrateEquilibrium().evaluate(t, p);
  }

  /**
   * Evaluates the empty lattice relative to ice, then accounts for cage filling.
   *
   * @param t temperature in K
   * @param p absolute pressure in bar
   * @return dimensionless chemical potential difference
   */
  private double evaluate(double t, double p) {
    gas.setTemperature(t);
    gas.setPressure(p);
    gas.init(1);
    return emptyLatticeDifference(t, p) - occupancyTerm(gas.getPhase(0));
  }

  /**
   * Dimensionless sI empty lattice chemical potential relative to ice Ih, per mole of water.
   *
   * @param t temperature in K
   * @param p absolute pressure in bar
   * @return chemical potential difference divided by RT
   */
  double emptyLatticeDifference(double t, double p) {
    double thermal = referenceEnthalpy / R * (1.0 / t - 1.0 / TQ);
    double compression = deltaVolume * PA_PER_BAR / R
        * ((p - CALORIMETRY_PRESSURE) / t - (PQ - CALORIMETRY_PRESSURE) / TQ);
    return referenceOccupancyTerm + thermal + compression;
  }

  /**
   * Evaluates the guest contribution for the two types of structure I cages.
   *
   * @param vapor initialized methane phase
   * @return positive dimensionless stabilization
   */
  private double occupancyTerm(PhaseInterface vapor) {
    double sum = 0;
    for (int cage = 0; cage < 2; cage++) {
      sum += methane.getCavprwat(0, cage) * Math.log1p(langmuirProduct(cage, vapor));
    }
    return sum;
  }

  /**
   * Computes the product of Langmuir constant and fugacity, rejecting missing cage data.
   *
   * @param cage zero-based cage index
   * @param vapor initialized methane phase
   * @return dimensionless product
   */
  private double langmuirProduct(int cage, PhaseInterface vapor) {
    double product = methane.calcCKI(0, cage, vapor) * vapor.getFugacity(0);
    if (!(product > 0.0) || !Double.isFinite(product)) {
      throw new IllegalStateException("Invalid methane fugacity or GF parameters for the ice-hydrate boundary");
    }
    return product;
  }
}
