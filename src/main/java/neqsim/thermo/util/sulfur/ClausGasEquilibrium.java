package neqsim.thermo.util.sulfur;

import java.util.Arrays;
import neqsim.mathlib.linearalgebra.EjmlLinearAlgebra;
import neqsim.mathlib.linearalgebra.LinearAlgebraOperations;

/**
 * Ideal-gas chemical equilibrium for Claus sulfur-recovery gases, with sulfur vapour as S2 to S8.
 *
 * <p>
 * Two calculations are available: the equilibrium of the Claus reaction alone, and the full equilibrium of all species
 * in {@link ClausGasSpecies} together with the sulfur allotropes. Condensed sulfur, soot and radicals are not included.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class ClausGasEquilibrium {
  /** Elements below this fraction of all atoms are left out of the full equilibrium. */
  private static final double MINIMUM_ELEMENT_FRACTION = 1.0e-12;

  /** Limit for Newton steps in the full equilibrium. */
  private static final int MAXIMUM_ITERATIONS = 500;

  /** Largest accepted relative change in the last Newton step. */
  private static final double TOLERANCE = 1.0e-10;

  /** Species below exp(-18.42), a mole fraction of 1e-8, are traces and do not limit the Newton step. */
  private static final double LOG_TRACE_FRACTION = -18.420681;

  /** A trace may grow to this logarithmic mole fraction, 1e-4, in one step. */
  private static final double LOG_TRACE_GROWTH_LIMIT = -9.2103404;

  /** Position of sulfur in the element list of {@link ClausGasSpecies}. */
  private static final int SULFUR = ClausGasSpecies.NUMBER_OF_ELEMENTS - 1;

  /** Species that are not elemental sulfur. Sulfur vapour is added from {@link SulfurThermodynamics}. */
  private static final ClausGasSpecies[] MOLECULES = Arrays.stream(ClausGasSpecies.values())
      .filter(species -> species != ClausGasSpecies.S2).toArray(ClausGasSpecies[]::new);

  /** Allotropes S2 to S8. */
  private static final int NUMBER_OF_ALLOTROPES = 7;

  /** Dense solver for the small Newton system. */
  private static final LinearAlgebraOperations ALGEBRA = new EjmlLinearAlgebra();

  /** Utility class; do not instantiate. */
  private ClausGasEquilibrium() {
  }

  /**
   * Calculate how far the Claus reaction, 2 H2S + SO2 = 2 H2O + 3/n Sn, goes at equilibrium.
   *
   * <p>
   * The unknown is the chemical potential of a sulfur atom. It gives the pressures of S2 to S8, and with the sulfur
   * balance also the extent of the reaction. A higher potential means more sulfur and a larger extent, and then both
   * sides of the reaction move the same way. The driving force has therefore only one zero, which bisection finds.
   * </p>
   *
   * @param temperatureK temperature [K]
   * @param pressureBar total pressure [bar]
   * @param h2sMoles moles of H2S before the reaction
   * @param so2Moles moles of SO2 before the reaction
   * @param waterMoles moles of water before the reaction
   * @param otherMoles moles of all other species, without elemental sulfur
   * @param sulfurAtomMoles sulfur atoms in elemental sulfur before the reaction
   * @return moles of SO2 that react, from zero to the limiting reactant; the reaction is not reversed
   */
  public static double calculateClausExtent(double temperatureK, double pressureBar, double h2sMoles, double so2Moles,
      double waterMoles, double otherMoles, double sulfurAtomMoles) {
    double maximumExtent = Math.min(0.5 * h2sMoles, so2Moles);
    double startMoles = h2sMoles + so2Moles + waterMoles + otherMoles;
    if (!(temperatureK > 0.0) || !(pressureBar > 0.0) || !Double.isFinite(startMoles) || !(sulfurAtomMoles >= 0.0)) {
      throw new IllegalArgumentException("Temperature, pressure and moles must be finite and positive");
    }
    if (maximumExtent <= 0.0) {
      return 0.0;
    }
    double[] sulfurGibbs = SulfurThermodynamics.reducedGibbsEnergies(temperatureK);
    double reactionGibbs = 2.0 * ClausGasSpecies.WATER.reducedGibbsEnergy(temperatureK)
        - 2.0 * ClausGasSpecies.H2S.reducedGibbsEnergy(temperatureK)
        - ClausGasSpecies.SO2.reducedGibbsEnergy(temperatureK);
    double upper = SulfurThermodynamics.upperPotential(sulfurGibbs, pressureBar);
    double lower = SulfurThermodynamics.lowerPotential(sulfurGibbs, 1.0e-30 * pressureBar);
    double extent = 0.0;
    for (int iteration = 0; iteration < SulfurThermodynamics.POTENTIAL_ITERATIONS; iteration++) {
      double potential = 0.5 * (lower + upper);
      // Atoms per other molecule: r = (a0 + 3 x) / (n0 - x), solved for the extent x.
      double ratio = SulfurThermodynamics.atomsPerOtherMolecule(sulfurGibbs, potential, pressureBar);
      extent = Double.isInfinite(ratio) ? maximumExtent : (startMoles * ratio - sulfurAtomMoles) / (3.0 + ratio);
      boolean tooFar;
      if (extent >= maximumExtent) {
        tooFar = true;
      } else if (extent <= 0.0) {
        tooFar = false;
      } else {
        // (P - Psulfur) / (n0 - x) converts moles of the other species to partial pressures.
        double pressurePerMole = SulfurThermodynamics.otherPressure(sulfurGibbs, potential, pressureBar)
            / (startMoles - extent);
        double drivingForce = reactionGibbs + 3.0 * potential + 2.0 * Math.log(waterMoles + 2.0 * extent)
            - 2.0 * Math.log(h2sMoles - 2.0 * extent) - Math.log((so2Moles - extent) * pressurePerMole);
        tooFar = drivingForce > 0.0;
      }
      if (tooFar) {
        upper = potential;
      } else {
        lower = potential;
      }
    }
    return Math.max(0.0, Math.min(maximumExtent, extent));
  }

  /**
   * Calculate the full gas equilibrium at given temperature and pressure.
   *
   * <p>
   * The method minimizes the Gibbs energy with the element balances as constraints (Gordon and McBride, NASA RP-1311,
   * 1994). Each Newton step solves a small system with one unknown for each element and one for the total moles. The
   * unknowns of all species follow from these. Steps are shortened when a species would change too much.
   * </p>
   *
   * @param temperatureK temperature [K]
   * @param pressureBar total pressure [bar]
   * @param moles moles of each species in {@link ClausGasSpecies#values()}; the value of S2 is ignored
   * @param sulfurAtomMoles sulfur atoms in elemental sulfur
   * @param inertMoles moles of species that do not react
   * @return equilibrium moles in the same order, with all elemental sulfur atoms, not S2 molecules, in the place of S2
   * @throws IllegalStateException if the iteration does not converge
   */
  public static double[] calculateFullEquilibrium(double temperatureK, double pressureBar, double[] moles,
      double sulfurAtomMoles, double inertMoles) {
    if (!(temperatureK > 0.0) || !(pressureBar > 0.0) || moles.length != ClausGasSpecies.values().length) {
      throw new IllegalArgumentException("A positive temperature and pressure and one amount per species are needed");
    }
    double[] elements = elementMoles(moles, sulfurAtomMoles);
    double scale = Arrays.stream(elements).sum();
    if (!(scale > 0.0) || !Double.isFinite(scale)) {
      throw new IllegalArgumentException("The gas has no reacting species");
    }
    int[] active = new int[elements.length];
    int count = 0;
    for (int element = 0; element < elements.length; element++) {
      elements[element] /= scale;
      if (elements[element] > MINIMUM_ELEMENT_FRACTION) {
        active[count++] = element;
      }
    }
    GasMixture mixture = new GasMixture(temperatureK, pressureBar, elements, Arrays.copyOf(active, count),
        inertMoles / scale);
    mixture.solve();
    return mixture.molesInSpeciesOrder(scale);
  }

  /**
   * Count the atoms of each element.
   *
   * @param moles moles of each species
   * @param sulfurAtomMoles sulfur atoms in elemental sulfur
   * @return moles of H, O, N, C and S atoms
   */
  private static double[] elementMoles(double[] moles, double sulfurAtomMoles) {
    double[] elements = new double[ClausGasSpecies.NUMBER_OF_ELEMENTS];
    for (ClausGasSpecies species : MOLECULES) {
      for (int element = 0; element < elements.length; element++) {
        elements[element] += species.getAtoms(element) * moles[species.ordinal()];
      }
    }
    elements[SULFUR] += sulfurAtomMoles;
    return elements;
  }

  /** Newton iteration for one temperature, pressure and set of elements. */
  private static final class GasMixture {
    /** Element balances to fulfil, scaled to one mole of atoms. */
    private final double[] elements;

    /** Elements that are present. */
    private final int[] active;

    /** Moles of gas that does not react. */
    private final double inertMoles;

    /** Atoms of each element in each species. */
    private final int[][] atoms = new int[MOLECULES.length + NUMBER_OF_ALLOTROPES][ClausGasSpecies.NUMBER_OF_ELEMENTS];

    /** Reduced Gibbs energy at the total pressure, infinite for species with an absent element. */
    private final double[] gibbs = new double[atoms.length];

    /** Logarithm of the moles of each species. */
    private final double[] logMoles = new double[atoms.length];

    /** Logarithm of the total moles, with the inert gas. */
    private double logTotal;

    /**
     * Set up the species and a uniform first estimate.
     *
     * @param temperatureK temperature [K]
     * @param pressureBar pressure [bar]
     * @param elements scaled element moles
     * @param active indexes of the elements that are present
     * @param inertMoles scaled moles of inert gas
     */
    private GasMixture(double temperatureK, double pressureBar, double[] elements, int[] active, double inertMoles) {
      this.elements = elements;
      this.active = active;
      this.inertMoles = inertMoles;
      double[] sulfurGibbs = SulfurThermodynamics.reducedGibbsEnergies(temperatureK);
      for (int i = 0; i < atoms.length; i++) {
        if (i < MOLECULES.length) {
          for (int element = 0; element < elements.length; element++) {
            atoms[i][element] = MOLECULES[i].getAtoms(element);
          }
          gibbs[i] = MOLECULES[i].reducedGibbsEnergy(temperatureK) + Math.log(pressureBar);
        } else {
          atoms[i][SULFUR] = i - MOLECULES.length + 2;
          gibbs[i] = sulfurGibbs[i - MOLECULES.length] + Math.log(pressureBar);
        }
        for (int element = 0; element < elements.length; element++) {
          if (atoms[i][element] > 0 && elements[element] <= MINIMUM_ELEMENT_FRACTION) {
            gibbs[i] = Double.POSITIVE_INFINITY;
          }
        }
      }
      Arrays.fill(logMoles, Math.log(0.5 / atoms.length));
      logTotal = Math.log(0.5 + inertMoles);
    }

    /** Repeat Newton steps until all species and element balances are constant. */
    private void solve() {
      for (int iteration = 0; iteration < MAXIMUM_ITERATIONS; iteration++) {
        if (step() < TOLERANCE) {
          return;
        }
      }
      throw new IllegalStateException("The Claus gas equilibrium did not converge");
    }

    /**
     * Do one Newton step.
     *
     * @return largest change of a species or of the total, relative to the total moles
     */
    private double step() {
      int size = active.length + 1;
      double[][] matrix = new double[size][size];
      double[] right = new double[size];
      double total = Math.exp(logTotal);
      double reacting = 0.0;
      double[] potentials = new double[atoms.length];
      for (int k = 0; k < active.length; k++) {
        right[k] = elements[active[k]];
      }
      for (int i = 0; i < atoms.length; i++) {
        if (Double.isInfinite(gibbs[i])) {
          continue;
        }
        double amount = Math.exp(logMoles[i]);
        potentials[i] = gibbs[i] + logMoles[i] - logTotal;
        reacting += amount;
        for (int k = 0; k < active.length; k++) {
          double weighted = atoms[i][active[k]] * amount;
          for (int j = 0; j < active.length; j++) {
            matrix[k][j] += weighted * atoms[i][active[j]];
          }
          matrix[k][size - 1] += weighted;
          matrix[size - 1][k] += weighted;
          right[k] += weighted * (potentials[i] - 1.0);
        }
        right[size - 1] += amount * potentials[i];
      }
      matrix[size - 1][size - 1] = reacting - total;
      right[size - 1] += total - reacting - inertMoles;
      return update(ALGEBRA.solve(matrix, right), potentials, total);
    }

    /**
     * Apply the solution of the Newton system with a step length that keeps the species in a sensible range.
     *
     * @param solution element potentials and change of the logarithm of the total moles
     * @param potentials reduced chemical potentials before the step
     * @param total total moles before the step
     * @return largest change relative to the total moles
     */
    private double update(double[] solution, double[] potentials, double total) {
      double totalChange = solution[active.length];
      double[] changes = new double[atoms.length];
      double largest = 5.0 * Math.abs(totalChange);
      double stepLength = 1.0;
      double error = Math.abs(totalChange);
      for (int i = 0; i < atoms.length; i++) {
        if (Double.isInfinite(gibbs[i])) {
          continue;
        }
        changes[i] = totalChange - potentials[i];
        for (int k = 0; k < active.length; k++) {
          changes[i] += atoms[i][active[k]] * solution[k];
        }
        double logFraction = logMoles[i] - logTotal;
        if (logFraction > LOG_TRACE_FRACTION) {
          largest = Math.max(largest, Math.abs(changes[i]));
        } else if (changes[i] > totalChange) {
          stepLength = Math.min(stepLength,
              Math.abs((LOG_TRACE_GROWTH_LIMIT - logFraction) / (changes[i] - totalChange)));
        }
        error = Math.max(error, Math.exp(logMoles[i]) * Math.abs(changes[i]) / total);
      }
      stepLength = Math.min(stepLength, 2.0 / Math.max(largest, 2.0));
      for (int i = 0; i < atoms.length; i++) {
        logMoles[i] += stepLength * changes[i];
      }
      logTotal += stepLength * totalChange;
      if (!Double.isFinite(error) || !Double.isFinite(logTotal)) {
        throw new IllegalStateException("The Claus gas equilibrium did not converge");
      }
      return error;
    }

    /**
     * Collect the result.
     *
     * @param scale moles of atoms in the original gas
     * @return moles of each species, with elemental sulfur atoms in the place of S2
     */
    private double[] molesInSpeciesOrder(double scale) {
      double[] result = new double[ClausGasSpecies.values().length];
      for (int i = 0; i < atoms.length; i++) {
        if (Double.isInfinite(gibbs[i])) {
          continue;
        }
        double amount = scale * Math.exp(logMoles[i]);
        if (i < MOLECULES.length) {
          result[MOLECULES[i].ordinal()] = amount;
        } else {
          result[ClausGasSpecies.S2.ordinal()] += atoms[i][SULFUR] * amount;
        }
      }
      return result;
    }
  }
}
