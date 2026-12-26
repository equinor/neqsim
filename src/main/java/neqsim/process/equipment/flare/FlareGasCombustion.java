package neqsim.process.equipment.flare;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.standards.gasquality.Standard_ISO6976;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Atoms, oxygen demand and heating value of one gas on its way to a flare.
 *
 * <p>
 * Each component is either a fuel or a gas that passes through the flame unchanged. A component is a fuel when its
 * atoms need more oxygen than the molecule already holds: C + H/4 + S - O/2 &gt; 0. Nitrogen, CO2, water, oxygen and
 * noble gases therefore pass through, and add neither heat nor carbon to the fuel.
 * </p>
 *
 * <p>
 * The heating values are the molar values of ISO 6976, the same as {@link Flare} uses. All amounts are for one mole of
 * the whole gas.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class FlareGasCombustion {
  /** Molar mass of carbon, g/mol. */
  static final double CARBON_MASS = 12.011;
  /** Molar mass of hydrogen atoms, g/mol. */
  static final double HYDROGEN_MASS = 1.00794;
  /** Molar mass of oxygen atoms, g/mol. */
  static final double OXYGEN_MASS = 15.9994;
  /** Molar mass of nitrogen atoms, g/mol. */
  static final double NITROGEN_MASS = 14.0067;
  /** Molar mass of sulfur, g/mol. */
  static final double SULFUR_MASS = 32.065;

  /** Atoms in a formula such as C2H6O2. */
  private static final Pattern ATOM = Pattern.compile("([CHOSN])(\\d*)");
  /** Largest relative difference between the mass of the atoms and the molar mass of the component. */
  private static final double ATOM_MASS_TOLERANCE = 0.01;

  /** Atoms in the fuel components. */
  final Atoms fuel = new Atoms();
  /** Atoms in the components that do not burn. */
  final Atoms passing = new Atoms();
  /** Carbon in carbon monoxide in the gas. It is also counted in {@link #fuel}. */
  double carbonInMonoxide = 0.0;
  /** Mass of the fuel components, g. */
  double fuelMass = 0.0;
  /** Mass of the components that do not burn, g. */
  double passingMass = 0.0;
  /** Lower (net) heating value, J. */
  final double lowerHeatingValue;
  /** Higher (gross) heating value, J. */
  final double higherHeatingValue;
  /** Components that may burn, but have no heating value or atoms in the data. */
  final List<String> componentsWithoutData;

  /**
   * Analyses the gas of a stream.
   *
   * @param gas stream to the flare
   */
  FlareGasCombustion(StreamInterface gas) {
    Standard_ISO6976 standard = gas.getISO6976("molar", 0.0, 15.55);
    standard.calculate();
    lowerHeatingValue = standard.getValue("InferiorCalorificValue") * 1000.0;
    higherHeatingValue = standard.getValue("SuperiorCalorificValue") * 1000.0;

    List<String> missing = new ArrayList<>();
    SystemInterface fluid = gas.getThermoSystem();
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      ComponentInterface component = fluid.getComponent(i);
      if (component.getz() > 0.0) {
        addComponent(component);
        if (standard.getComponentsWithoutHeatingValue().contains(component.getComponentName())) {
          missing.add(component.getComponentName());
        }
      }
    }
    componentsWithoutData = Collections.unmodifiableList(missing);
  }

  /**
   * Adds one component to the fuel or to the gas that passes through.
   *
   * @param component component with its overall mole fraction
   */
  private void addComponent(ComponentInterface component) {
    double moles = component.getz();
    double molarMass = component.getMolarMass() * 1000.0;
    Atoms atoms = Atoms.of(component, molarMass);
    if (atoms != null && atoms.oxygenDemand() > 0.0) {
      fuel.add(atoms, moles);
      fuelMass += moles * molarMass;
      if (atoms.isCarbonMonoxide()) {
        carbonInMonoxide += moles;
      }
      return;
    }
    passingMass += moles * molarMass;
    if (atoms != null) {
      passing.add(atoms, moles);
    }
  }

  /** Number of atoms that matter for combustion, for one molecule or for a sum of molecules. */
  static final class Atoms {
    /** Carbon atoms. */
    double carbon = 0.0;
    /** Hydrogen atoms. */
    double hydrogen = 0.0;
    /** Oxygen atoms. */
    double oxygen = 0.0;
    /** Sulfur atoms. */
    double sulfur = 0.0;
    /** Nitrogen atoms. */
    double nitrogen = 0.0;

    /**
     * Finds the atoms of a component. A TBP or plus fraction has no formula, and counts as an alkane with the same
     * molar mass, as in the ISO 6976 calculation. Other components use the element table, and then the formula.
     *
     * @param component component to look up
     * @param molarMass molar mass in g/mol
     * @return the atoms, or null when they are not known
     */
    static Atoms of(ComponentInterface component, double molarMass) {
      Atoms atoms = new Atoms();
      if (component.isIsTBPfraction() || component.isIsPlusFraction()) {
        // CnH2n+2 has the mass n (C + 2 H) + 2 H.
        atoms.carbon = Math.max(0.0, (molarMass - 2.0 * HYDROGEN_MASS) / (CARBON_MASS + 2.0 * HYDROGEN_MASS));
        atoms.hydrogen = 2.0 * atoms.carbon + 2.0;
        return atoms;
      }
      if (component.getElements() != null && component.getElements().getElementNames() != null) {
        atoms.carbon = component.getElements().getNumberOfElements("C");
        atoms.hydrogen = component.getElements().getNumberOfElements("H");
        atoms.oxygen = component.getElements().getNumberOfElements("O");
        atoms.sulfur = component.getElements().getNumberOfElements("S");
        atoms.nitrogen = component.getElements().getNumberOfElements("N");
        return atoms;
      }
      return fromFormula(component.getFormulae(), molarMass);
    }

    /**
     * Reads the atoms from a formula.
     *
     * @param formula formula such as C2H6O2, can be null
     * @param molarMass molar mass in g/mol
     * @return the atoms, or null when the formula can not be read or does not fit the molar mass
     */
    private static Atoms fromFormula(String formula, double molarMass) {
      if (formula == null) {
        return null;
      }
      Atoms atoms = new Atoms();
      Matcher matcher = ATOM.matcher(formula);
      int readTo = 0;
      while (matcher.find() && matcher.start() == readTo) {
        double number = matcher.group(2).isEmpty() ? 1.0 : Double.parseDouble(matcher.group(2));
        atoms.count(matcher.group(1).charAt(0), number);
        readTo = matcher.end();
      }
      // Some names in the formula column are not formulas. The mass tells them apart.
      boolean fits = readTo == formula.length()
          && Math.abs(atoms.mass() - molarMass) <= ATOM_MASS_TOLERANCE * molarMass;
      return fits ? atoms : null;
    }

    /**
     * Adds atoms of one element.
     *
     * @param element symbol of the element
     * @param number number of atoms
     */
    private void count(char element, double number) {
      switch (element) {
      case 'C':
        carbon += number;
        break;
      case 'H':
        hydrogen += number;
        break;
      case 'O':
        oxygen += number;
        break;
      case 'S':
        sulfur += number;
        break;
      default:
        nitrogen += number;
        break;
      }
    }

    /**
     * Adds the atoms of a number of molecules.
     *
     * @param molecule atoms of one molecule
     * @param moles number of molecules
     */
    private void add(Atoms molecule, double moles) {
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
    double oxygenDemand() {
      return carbon + 0.25 * hydrogen + sulfur - 0.5 * oxygen;
    }

    /**
     * Tells if the molecule is carbon monoxide.
     *
     * @return true for CO
     */
    private boolean isCarbonMonoxide() {
      return carbon == 1.0 && oxygen == 1.0 && hydrogen == 0.0 && sulfur == 0.0 && nitrogen == 0.0;
    }

    /**
     * Calculates the mass of the atoms.
     *
     * @return mass in g
     */
    private double mass() {
      return carbon * CARBON_MASS + hydrogen * HYDROGEN_MASS + oxygen * OXYGEN_MASS + sulfur * SULFUR_MASS
          + nitrogen * NITROGEN_MASS;
    }
  }
}
