package neqsim.physicalproperties.interfaceproperties.surfacetension;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Increase of the gas-liquid surface tension of water per mol ion and kg solvent.
 *
 * <p>
 * The measured surface tension of a salt solution rises linearly with the molality, and the slope of a salt is close to
 * the sum of one value per ion. The ion values are a least-squares fit to the 19 salts in Table 1 of Pegram and Record
 * (2006), doi:10.1073/pnas.0606256103. Only sums over neutral salts can be measured, so the split between cations and
 * anions needs a convention: Na+ and SO4-- have the same value. Ca++ is fitted to the CaCl2 solutions of Sadeghi et al.
 * (2010), doi:10.1007/s10765-010-0725-9.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class IonSurfaceTensionIncrements {
  /** Value for Ca++, also used as an estimate for the other alkaline earth ions, in mN/m per mol/kg. */
  private static final double CALCIUM = 1.28;
  /** Increments in mN/m per mol/kg solvent, by component name. */
  private static final Map<String, Double> INCREMENTS = createIncrements();

  /** Utility class. */
  private IonSurfaceTensionIncrements() {
  }

  /**
   * Creates the table of increments.
   *
   * @return increments in mN/m per mol/kg solvent, by component name
   */
  private static Map<String, Double> createIncrements() {
    Map<String, Double> values = new HashMap<>();
    values.put("Na+", 0.92);
    values.put("K+", 0.85);
    values.put("Li+", 0.76);
    values.put("H+", -1.08);
    values.put("H3O+", -1.08);
    values.put("Ca++", CALCIUM);
    values.put("Mg++", CALCIUM);
    values.put("Sr++", CALCIUM);
    values.put("Ba++", CALCIUM);
    values.put("Cl-", 0.81);
    values.put("Br-", 0.55);
    values.put("I-", 0.18);
    values.put("NO3-", 0.32);
    values.put("OH-", 0.95);
    values.put("SO4--", 0.92);
    // Undissociated salts in the component database act as the sum of their ions.
    values.put("NaCl", 0.92 + 0.81);
    values.put("CaCl2", CALCIUM + 2.0 * 0.81);
    return Collections.unmodifiableMap(values);
  }

  /**
   * Tells whether a component belongs to the dissolved salt and not to the solvent.
   *
   * @param component component to test
   * @return true for ions and salts
   */
  static boolean isIon(ComponentInterface component) {
    return component.getIonicCharge() != 0.0 || component.isIsIon();
  }

  /**
   * Tells whether the increment of an ion is known.
   *
   * @param component ion
   * @return true if the table has the ion
   */
  static boolean isKnown(ComponentInterface component) {
    return INCREMENTS.containsKey(component.getComponentName());
  }

  /**
   * Sums the mole fractions of the ions in a phase.
   *
   * @param phase phase to inspect
   * @return mole fraction of all ions together
   */
  static double ionMoleFraction(PhaseInterface phase) {
    double sum = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      if (isIon(phase.getComponent(i))) {
        sum += phase.getComponent(i).getx();
      }
    }
    return sum;
  }

  /**
   * Sums molality times increment over the ions of a phase. Ions without a known value count as zero.
   *
   * @param phase liquid phase with ions
   * @return change of the surface tension in mN/m
   */
  static double sum(PhaseInterface phase) {
    double solventMass = 0.0; // kg per mol phase
    double weightedIons = 0.0; // mN/m * kg per mol phase
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface component = phase.getComponent(i);
      if (isIon(component)) {
        weightedIons += component.getx() * INCREMENTS.getOrDefault(component.getComponentName(), 0.0);
      } else {
        solventMass += component.getx() * component.getMolarMass();
      }
    }
    return weightedIons / solventMass;
  }
}
