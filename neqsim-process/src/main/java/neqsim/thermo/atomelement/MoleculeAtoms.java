package neqsim.thermo.atomelement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Number of carbon, hydrogen, oxygen, sulfur and nitrogen atoms in a molecule, or in a sum of molecules.
 *
 * <p>
 * Combustion and emission models share this class, so that the same fuel always gives the same carbon. The atoms of a
 * component are found in this order:
 * </p>
 * <ol>
 * <li>A TBP or plus fraction has no formula. It counts as an alkane with the same molar mass, as in the ISO 6976
 * calculation.</li>
 * <li>The formula in the component database, when its mass agrees with the molar mass of the component. Some rows hold
 * a name instead of a formula, and the mass tells them apart.</li>
 * <li>The element table in the database. It covers fewer components, and needs a database search.</li>
 * </ol>
 *
 * @author ESOL
 * @version 1.0
 */
public final class MoleculeAtoms {
  /** Molar mass of carbon, g/mol. */
  public static final double CARBON_MASS = 12.011;
  /** Molar mass of hydrogen atoms, g/mol. */
  public static final double HYDROGEN_MASS = 1.00794;
  /** Molar mass of oxygen atoms, g/mol. */
  public static final double OXYGEN_MASS = 15.9994;
  /** Molar mass of nitrogen atoms, g/mol. */
  public static final double NITROGEN_MASS = 14.0067;
  /** Molar mass of sulfur, g/mol. */
  public static final double SULFUR_MASS = 32.065;

  /** One element and its number in a formula such as C2H2F4. */
  private static final Pattern FORMULA_PART = Pattern.compile("([A-Z][a-z]?)(\\d*)");
  /** Charge at the end of the formula of an ion, such as the sign in NO2-. */
  private static final Pattern CHARGE = Pattern.compile("[+-]+$");
  /** Name of a carbon number group, such as C7, C10+ or nC12. */
  private static final Pattern CARBON_NUMBER_NAME = Pattern.compile("[ni]?C(\\d+)\\+?", Pattern.CASE_INSENSITIVE);
  /** Largest relative difference between the mass of the atoms and the molar mass of the component. */
  private static final double MASS_TOLERANCE = 0.01;
  /**
   * Carbon that may be left out, in atoms for each molecule of the fluid. A fluid often holds components with a mole
   * fraction near zero, and they must not stop a calculation.
   */
  private static final double NEGLIGIBLE_CARBON = 1.0e-6;
  /** Molar masses in g/mol of the elements that a formula with carbon can hold. */
  private static final Map<String, Double> ELEMENT_MASS = new HashMap<>();
  static {
    ELEMENT_MASS.put("C", CARBON_MASS);
    ELEMENT_MASS.put("H", HYDROGEN_MASS);
    ELEMENT_MASS.put("O", OXYGEN_MASS);
    ELEMENT_MASS.put("N", NITROGEN_MASS);
    ELEMENT_MASS.put("S", SULFUR_MASS);
    ELEMENT_MASS.put("F", 18.9984);
    ELEMENT_MASS.put("Cl", 35.453);
    ELEMENT_MASS.put("Br", 79.904);
    ELEMENT_MASS.put("I", 126.9045);
  }

  /** Carbon atoms. */
  private double carbon = 0.0;
  /** Hydrogen atoms. */
  private double hydrogen = 0.0;
  /** Oxygen atoms. */
  private double oxygen = 0.0;
  /** Sulfur atoms. */
  private double sulfur = 0.0;
  /** Nitrogen atoms. */
  private double nitrogen = 0.0;

  /** Creates a sum without atoms. */
  public MoleculeAtoms() {
  }

  /**
   * Finds the atoms of a component.
   *
   * @param component component to look up
   * @return the atoms of one molecule, or null when they are not known or when the formula has other elements
   */
  public static MoleculeAtoms of(ComponentInterface component) {
    double molarMass = component.getMolarMass() * 1000.0;
    if (component.isIsTBPfraction() || component.isIsPlusFraction()) {
      return alkane(molarMass);
    }
    MoleculeAtoms atoms = fromCounts(countFormula(component.getFormulae()), molarMass);
    return atoms != null ? atoms : fromElementTable(component.getElements());
  }

  /**
   * Finds the number of carbon atoms in a component. This also works for molecules with other elements, such as R134a
   * and mercury, for which {@link #of(ComponentInterface)} gives no atoms.
   *
   * @param component component to look up
   * @return carbon atoms in one molecule, or empty when the number is not known
   */
  public static OptionalDouble carbonNumber(ComponentInterface component) {
    MoleculeAtoms atoms = of(component);
    if (atoms != null) {
      return OptionalDouble.of(atoms.carbon);
    }
    // A molecule that is lighter than one carbon atom, such as para-hydrogen, holds no carbon.
    double molarMass = component.getMolarMass() * 1000.0;
    if (molarMass > 0.0 && molarMass < CARBON_MASS) {
      return OptionalDouble.of(0.0);
    }
    Map<String, Double> counts = countFormula(component.getFormulae());
    if (counts != null && !counts.containsKey("C")) {
      return OptionalDouble.of(0.0);
    }
    if (counts != null && fitsMolarMass(counts, molarMass)) {
      return OptionalDouble.of(counts.get("C"));
    }
    // Last way out: a component that the user made with a name such as C7+.
    Matcher name = CARBON_NUMBER_NAME.matcher(String.valueOf(component.getComponentName()).trim());
    return name.matches() ? OptionalDouble.of(Double.parseDouble(name.group(1))) : OptionalDouble.empty();
  }

  /**
   * Adds up the carbon atoms of all components in a fluid.
   *
   * <p>
   * A component with unknown carbon is never counted as zero without a message. It is left out only when the amount can
   * not matter: a molecule holds at most its molar mass divided by the mass of carbon.
   * </p>
   *
   * @param fluid fluid with overall mole fractions
   * @return moles of carbon atoms for each mole of the fluid
   * @throws IllegalArgumentException if the carbon of a component is not known, and the amount is not negligible
   */
  public static double carbonPerMole(SystemInterface fluid) {
    double carbon = 0.0;
    double largestUnknownCarbon = 0.0;
    List<String> unknown = new ArrayList<>();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      double moleFraction = component.getz();
      if (moleFraction == 0.0) {
        continue;
      }
      OptionalDouble atoms = carbonNumber(component);
      if (atoms.isPresent()) {
        carbon += moleFraction * atoms.getAsDouble();
      } else {
        double molarMass = component.getMolarMass() * 1000.0;
        largestUnknownCarbon += molarMass > 0.0 ? moleFraction * molarMass / CARBON_MASS : Double.POSITIVE_INFINITY;
        unknown.add(component.getComponentName());
      }
    }
    if (largestUnknownCarbon > NEGLIGIBLE_CARBON) {
      throw new IllegalArgumentException("The number of carbon atoms is not known for " + String.join(", ", unknown)
          + ", so the CO2 from this fluid can not be calculated. Set a formula that fits the molar mass with"
          + " setFormulae, for example C3H6, or add the component as a TBP fraction.");
    }
    return carbon;
  }

  /**
   * Finds the alkane CnH2n+2 with a given molar mass. Its mass is n (C + 2 H) + 2 H.
   *
   * @param molarMass molar mass in g/mol
   * @return the atoms, where the carbon number is not rounded
   */
  private static MoleculeAtoms alkane(double molarMass) {
    MoleculeAtoms atoms = new MoleculeAtoms();
    atoms.carbon = Math.max(0.0, (molarMass - 2.0 * HYDROGEN_MASS) / (CARBON_MASS + 2.0 * HYDROGEN_MASS));
    atoms.hydrogen = 2.0 * atoms.carbon + 2.0;
    return atoms;
  }

  /**
   * Reads the atoms from the element table.
   *
   * @param elements row of the component in the element table, can be null
   * @return the atoms, or null when the component is not in the table
   */
  private static MoleculeAtoms fromElementTable(Element elements) {
    if (elements == null || elements.getElementNames() == null) {
      return null;
    }
    MoleculeAtoms atoms = new MoleculeAtoms();
    atoms.carbon = elements.getNumberOfElements("C");
    atoms.hydrogen = elements.getNumberOfElements("H");
    atoms.oxygen = elements.getNumberOfElements("O");
    atoms.sulfur = elements.getNumberOfElements("S");
    atoms.nitrogen = elements.getNumberOfElements("N");
    return atoms;
  }

  /**
   * Makes atoms from the counts in a formula.
   *
   * @param counts number of atoms by element, can be null
   * @param molarMass molar mass of the component in g/mol
   * @return the atoms, or null when the formula has other elements or does not fit the molar mass
   */
  private static MoleculeAtoms fromCounts(Map<String, Double> counts, double molarMass) {
    if (counts == null || !fitsMolarMass(counts, molarMass)) {
      return null;
    }
    MoleculeAtoms atoms = new MoleculeAtoms();
    for (Map.Entry<String, Double> count : counts.entrySet()) {
      double number = count.getValue();
      switch (count.getKey()) {
      case "C":
        atoms.carbon = number;
        break;
      case "H":
        atoms.hydrogen = number;
        break;
      case "O":
        atoms.oxygen = number;
        break;
      case "S":
        atoms.sulfur = number;
        break;
      case "N":
        atoms.nitrogen = number;
        break;
      default:
        return null;
      }
    }
    return atoms;
  }

  /**
   * Counts the atoms in a formula.
   *
   * @param formula formula such as C2H6O2 or NO2-, can be null
   * @return number of atoms by element symbol, or null when the text is not a formula
   */
  private static Map<String, Double> countFormula(String formula) {
    if (formula == null || formula.isEmpty()) {
      return null;
    }
    String neutral = CHARGE.matcher(formula).replaceFirst("");
    Map<String, Double> counts = new HashMap<>();
    Matcher part = FORMULA_PART.matcher(neutral);
    int readTo = 0;
    while (part.find() && part.start() == readTo) {
      double number = part.group(2).isEmpty() ? 1.0 : Double.parseDouble(part.group(2));
      counts.merge(part.group(1), number, Double::sum);
      readTo = part.end();
    }
    return readTo > 0 && readTo == neutral.length() ? counts : null;
  }

  /**
   * Tells if the atoms of a formula have the same mass as the component.
   *
   * @param counts number of atoms by element
   * @param molarMass molar mass of the component in g/mol
   * @return true when all elements are known and the masses agree
   */
  private static boolean fitsMolarMass(Map<String, Double> counts, double molarMass) {
    double mass = 0.0;
    for (Map.Entry<String, Double> count : counts.entrySet()) {
      Double elementMass = ELEMENT_MASS.get(count.getKey());
      if (elementMass == null) {
        return false;
      }
      mass += count.getValue() * elementMass;
    }
    return Math.abs(mass - molarMass) <= MASS_TOLERANCE * molarMass;
  }

  /**
   * Adds the atoms of a number of molecules to this sum.
   *
   * @param molecule atoms of one molecule
   * @param moles number of molecules
   */
  public void add(MoleculeAtoms molecule, double moles) {
    carbon += moles * molecule.carbon;
    hydrogen += moles * molecule.hydrogen;
    oxygen += moles * molecule.oxygen;
    sulfur += moles * molecule.sulfur;
    nitrogen += moles * molecule.nitrogen;
  }

  /**
   * Oxygen needed to burn the atoms to CO2, water and SO2. Oxygen in the molecule replaces some of it.
   *
   * @return moles of O2, negative for a molecule with more oxygen than it needs
   */
  public double getOxygenDemand() {
    return carbon + 0.25 * hydrogen + sulfur - 0.5 * oxygen;
  }

  /**
   * Tells if the molecule is carbon monoxide.
   *
   * @return true for CO
   */
  public boolean isCarbonMonoxide() {
    return carbon == 1.0 && oxygen == 1.0 && hydrogen == 0.0 && sulfur == 0.0 && nitrogen == 0.0;
  }

  /**
   * Getter for the carbon atoms.
   *
   * @return number of carbon atoms
   */
  public double getCarbon() {
    return carbon;
  }

  /**
   * Getter for the hydrogen atoms.
   *
   * @return number of hydrogen atoms
   */
  public double getHydrogen() {
    return hydrogen;
  }

  /**
   * Getter for the oxygen atoms.
   *
   * @return number of oxygen atoms
   */
  public double getOxygen() {
    return oxygen;
  }

  /**
   * Getter for the sulfur atoms.
   *
   * @return number of sulfur atoms
   */
  public double getSulfur() {
    return sulfur;
  }

  /**
   * Getter for the nitrogen atoms.
   *
   * @return number of nitrogen atoms
   */
  public double getNitrogen() {
    return nitrogen;
  }
}
