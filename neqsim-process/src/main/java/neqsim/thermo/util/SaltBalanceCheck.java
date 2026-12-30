package neqsim.thermo.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Checks that the phases of a flashed fluid with salt hold the whole feed.
 *
 * <p>
 * Ions can only be in an aqueous phase, and the electrolyte models have no solid salt. When much dry gas evaporates the
 * water, the flash returns gas, or gas and oil, and the ions are in no phase. A flash of a fluid with salt can also
 * stop before the phase amounts and compositions agree. In both cases the phases together hold something else than the
 * feed, and nothing in the result itself says so. This check adds up the phases, which needs no new flash.
 * </p>
 *
 * <p>
 * Fluids without ions and fluids with chemical reactions are not checked. Reactions change the amounts of the
 * components, so the feed is then not the right reference.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class SaltBalanceCheck {
  /** Smallest amount of ions in the feed that is checked, as a mole fraction. */
  private static final double SMALLEST_ION_FRACTION = 1.0e-9;
  /** Largest part of the ions that may be missing without a message. */
  private static final double LARGEST_MISSING_PART = 0.01;
  /** Largest error in the amount of another component without a message, as a mole fraction of the feed. */
  private static final double LARGEST_MOLECULAR_ERROR = 1.0e-3;

  /** Prevents creation of objects. */
  private SaltBalanceCheck() {
  }

  /** Difference between the feed and the sum of the phases. */
  public static final class Imbalance {
    private final List<String> missingIons;
    private final double missingIonFraction;
    private final double missingSaltMass;
    private final double saltMassFraction;
    private final String worstComponent;
    private final double worstError;

    /**
     * Stores the differences.
     *
     * @param missingIons names of the ions that are in no phase
     * @param missingIonFraction ions that are in no phase, as a mole fraction of the feed
     * @param missingSaltMass mass of these ions in kg
     * @param saltMassFraction mass of these ions as a fraction of the mass of the feed
     * @param worstComponent molecular component with the largest error
     * @param worstError sum over the phases minus the feed for that component, as a mole fraction of the feed
     */
    private Imbalance(List<String> missingIons, double missingIonFraction, double missingSaltMass,
        double saltMassFraction, String worstComponent, double worstError) {
      this.missingIons = missingIons;
      this.missingIonFraction = missingIonFraction;
      this.missingSaltMass = missingSaltMass;
      this.saltMassFraction = saltMassFraction;
      this.worstComponent = worstComponent;
      this.worstError = worstError;
    }

    /**
     * Gets the ions that are in no phase.
     *
     * @return ion names, empty when all salt is in the phases
     */
    public List<String> getMissingIons() {
      return new ArrayList<>(missingIons);
    }

    /**
     * Gets the amount of salt that is in no phase.
     *
     * @return mass in kg for the amount of fluid in the system
     */
    public double getMissingSaltMass() {
      return missingSaltMass;
    }

    /**
     * Gets the largest error in the amount of a component that is not an ion.
     *
     * @return sum over the phases minus the feed, as a mole fraction of the feed
     */
    public double getLargestMolecularError() {
      return worstError;
    }

    /**
     * Tells whether the phases also have the wrong amount of the components that are not ions.
     *
     * <p>
     * Without the ions, the phase fractions are normalized to the rest of the feed. That error is at most the mole
     * fraction of the ions and is not counted.
     * </p>
     *
     * @return {@code true} when the phase split itself is not converged
     */
    public boolean isPhaseSplitUnbalanced() {
      return !(Math.abs(worstError) <= missingIonFraction + LARGEST_MOLECULAR_ERROR);
    }

    /**
     * Explains what is wrong and what it means.
     *
     * @return text for the user, without a full stop at the end
     */
    public String describe() {
      StringBuilder text = new StringBuilder();
      if (!missingIons.isEmpty()) {
        text.append(String.format(Locale.ROOT,
            "The salt (%s, %.3g mass%% of the fluid) is in no phase of the result, because the flash found no brine. "
                + "It is left as solid salt or in a very concentrated brine, which the model does not calculate",
            String.join(", ", missingIons), 100.0 * saltMassFraction));
      }
      if (isPhaseSplitUnbalanced()) {
        text.append(text.length() > 0 ? ". " : "");
        text.append(String.format(Locale.ROOT,
            "The phase split did not converge: the phases hold %.2f mol%% %s %s than the feed, so do not use the phase "
                + "amounts and compositions",
            100.0 * Math.abs(worstError), worstError > 0.0 ? "more" : "less", worstComponent));
      }
      return text.toString();
    }
  }

  /**
   * Compares the feed of a flashed fluid with the sum of its phases.
   *
   * @param fluid fluid after a flash; it is not changed
   * @return the difference, or empty when the phases hold the feed or the fluid is not checked
   */
  public static Optional<Imbalance> find(SystemInterface fluid) {
    if (fluid == null || fluid.isChemicalSystem() || !fluid.hasIonicInventory()) {
      return Optional.empty();
    }
    List<String> missingIons = new ArrayList<>();
    double ionFraction = 0.0;
    double missingIonFraction = 0.0;
    double missingMassPerMole = 0.0;
    double feedMassPerMole = 0.0;
    double worstError = 0.0;
    String worstComponent = "";
    for (int i = 0; i < fluid.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getPhase(0).getComponent(i);
      double feed = component.getz();
      double error = sumOverPhases(fluid, i) - feed;
      feedMassPerMole += feed * component.getMolarMass();
      if (component.getIonicCharge() != 0 || component.isIsIon()) {
        ionFraction += feed;
        if (-error > LARGEST_MISSING_PART * feed && feed > SMALLEST_ION_FRACTION) {
          missingIons.add(component.getComponentName());
          missingIonFraction -= error;
          missingMassPerMole -= error * component.getMolarMass();
        }
      } else if (!(Math.abs(error) <= Math.abs(worstError))) {
        worstError = error;
        worstComponent = component.getComponentName();
      }
    }
    if (!(ionFraction > SMALLEST_ION_FRACTION)) {
      return Optional.empty();
    }
    Imbalance found = new Imbalance(missingIons, missingIonFraction, missingMassPerMole * fluid.getTotalNumberOfMoles(),
        missingMassPerMole / feedMassPerMole, worstComponent, worstError);
    return missingIons.isEmpty() && !found.isPhaseSplitUnbalanced() ? Optional.empty() : Optional.of(found);
  }

  /**
   * Adds the amounts of one component in all phases.
   *
   * @param fluid flashed fluid
   * @param component component index
   * @return amount as a mole fraction of the feed
   */
  private static double sumOverPhases(SystemInterface fluid, int component) {
    double sum = 0.0;
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      sum += fluid.getBeta(phase) * fluid.getPhase(phase).getComponent(component).getx();
    }
    return sum;
  }
}
