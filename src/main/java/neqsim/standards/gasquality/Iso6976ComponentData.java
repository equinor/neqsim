package neqsim.standards.gasquality;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.thermo.component.ComponentInterface;
import neqsim.util.database.NeqSimDataBase;

/**
 * ISO 6976 constants of one component: molar mass, summation factors and molar heating values.
 *
 * <p>
 * A component that is listed in the ISO 6976 table gets the values of the table. All other components are handled one
 * by one, so that they never change the values of the rest of the gas:
 * </p>
 * <ul>
 * <li>A component that can not burn, such as mercury, counts with its own molar mass and no heating value.</li>
 * <li>A component that can burn gets a heating value from the oxygen its atoms need. Fuels made of carbon, hydrogen and
 * oxygen release almost the same heat per mole of oxygen used (Thornton's rule), so the heat per mole of oxygen is
 * taken from the listed n-alkane of about the same size, with a small addition for each oxygen atom in the molecule. A
 * formation enthalpy with a stated source is used instead when the component has one, because it is exact.</li>
 * <li>A TBP or plus fraction has no formula. It is treated as an alkane with the molar mass of the fraction.</li>
 * <li>If neither is possible, the heating value is zero and {@link #isHeatingValueMissing()} is true.</li>
 * </ul>
 *
 * @author ESOL
 * @version $Id: $Id
 */
final class Iso6976ComponentData {
  /** Atoms in a formula such as C2H6O2. */
  private static final Pattern ATOM = Pattern.compile("([A-Z][a-z]?)(\\d*)");
  /** Molar masses in g/mol of the elements the heating value can be estimated for. */
  private static final Map<String, Double> ELEMENT_MOLAR_MASS = elementMolarMasses();
  /** Largest relative difference between the mass of the formula and the molar mass of the component. */
  private static final double FORMULA_MASS_TOLERANCE = 0.01;
  /** Other NeqSim names of substances that are listed in the ISO 6976 tables. */
  private static final Map<String, String> SAME_SUBSTANCE = sameSubstanceNames();
  /** Listed n-alkanes by carbon number, starting with methane. */
  private static final String[] ALKANES = {"methane", "ethane", "propane", "n-butane", "n-pentane", "n-hexane",
      "n-heptane", "n-octane", "n-nonane", "nC10"};
  /** Names of the combustion temperatures in the column names. */
  private static final String[] COMBUSTION_TEMPERATURES = {"0", "15", "20", "25", "60F"};

  /** Molar mass of one CH2 group, g/mol. */
  private static final double CH2_MOLAR_MASS = 14.0266;
  /** Molar mass of the two end hydrogen atoms of an alkane, g/mol. */
  private static final double H2_MOLAR_MASS = 2.0159;
  /** Heat from burning one mole of carbon atoms to CO2 at 25 degC, kJ/mol. */
  private static final double CARBON_HEAT = 393.51;
  /** Heat from burning one mole of hydrogen atoms to water vapour at 25 degC, kJ/mol. */
  private static final double HYDROGEN_ATOM_HEAT = 120.91;
  /** Heat from burning one mole of sulfur atoms to SO2 at 25 degC, kJ/mol. */
  private static final double SULFUR_HEAT = 296.81;

  /**
   * Extra heat for each oxygen atom in a fuel molecule, kJ/mol. This is what methanol in the ISO 6976 table gives above
   * the heat an alkane gives for the same amount of O2: 676 - 1.5 x 409.
   */
  private static final double OXYGEN_ATOM_HEAT = 62.0;

  /** Values by upper-case column name of the ISO 6976 table. */
  private final Map<String, Double> values;
  /** True when the component is a row of the table. */
  private final boolean definedByStandard;
  /** True when the component may burn, but no heating value could be found. */
  private final boolean heatingValueMissing;

  /**
   * Constructor for Iso6976ComponentData.
   *
   * @param values values by upper-case column name
   * @param definedByStandard true when the values are a row of the table
   * @param heatingValueMissing true when the heating value is unknown and counted as zero
   */
  private Iso6976ComponentData(Map<String, Double> values, boolean definedByStandard, boolean heatingValueMissing) {
    this.values = values;
    this.definedByStandard = definedByStandard;
    this.heatingValueMissing = heatingValueMissing;
  }

  /**
   * Finds the ISO 6976 constants of a component.
   *
   * @param database open database with the ISO 6976 table
   * @param table name of the table, one for each edition of the standard
   * @param component component to find
   * @return the constants, never null
   * @throws SQLException if the table can not be read
   */
  static Iso6976ComponentData load(NeqSimDataBase database, String table, ComponentInterface component)
      throws SQLException {
    String name = component.getName();
    Map<String, Double> row = readRow(database, table, SAME_SUBSTANCE.getOrDefault(name, name));
    if (row != null) {
      return new Iso6976ComponentData(row, true, false);
    }

    double molarMass = component.getMolarMass() * 1000.0;
    Atoms atoms = findAtoms(component, molarMass);
    if (atoms == null) {
      return withoutHeat(molarMass, component.getIonicCharge() == 0 && mayBurn(component.getFormulae()));
    }
    return estimate(database, table, component, molarMass, atoms);
  }

  /**
   * Estimates the constants of a component with known atoms.
   *
   * @param database open database with the ISO 6976 table
   * @param table name of the table
   * @param component component to estimate
   * @param molarMass molar mass in g/mol
   * @param atoms atoms of one molecule
   * @return the estimated constants
   * @throws SQLException if the table can not be read
   */
  private static Iso6976ComponentData estimate(NeqSimDataBase database, String table, ComponentInterface component,
      double molarMass, Atoms atoms) throws SQLException {
    int alkaneCarbons = (int) Math.max(1, Math.min(ALKANES.length, Math.round(alkaneCarbonNumber(molarMass))));
    Map<String, Double> alkane = requireRow(database, table, ALKANES[alkaneCarbons - 1]);
    double alkaneOxygen = alkaneOxygenDemand(alkaneCarbons);
    if (!atoms.canBurn(alkane.get("HINFMOLAR25") / alkaneOxygen)) {
      return withoutHeat(molarMass, false);
    }

    // The summation factors describe how far the vapour is from an ideal gas, which mostly follows the molecule size.
    Map<String, Double> values = new HashMap<>(alkane);
    values.put("MOLARMASS", molarMass);
    values.put("NUMBEROFCARBON", (double) Math.round(atoms.carbon));

    // A formation enthalpy is only valid for the exact molecule, so it can not be used for a TBP or plus fraction.
    boolean exact = !isFraction(component) && component.hasIdealGasEnthalpyOfFormation();
    double exactHeat = atoms.carbon * CARBON_HEAT + atoms.hydrogen * HYDROGEN_ATOM_HEAT + atoms.sulfur * SULFUR_HEAT
        + component.getIdealGasEnthalpyOfFormation() / 1000.0;
    Map<String, Double> water = requireRow(database, table, "water");
    for (String temperature : COMBUSTION_TEMPERATURES) {
      double inferior = exact ? exactHeat : atoms.inferiorHeat(alkane.get("HINFMOLAR" + temperature) / alkaneOxygen);
      // The superior value also counts the condensation heat of the water, one mole for two hydrogen atoms. The table
      // lists that heat as the superior value of water.
      values.put("HINFMOLAR" + temperature, inferior);
      values.put("HSUPMOLAR" + temperature, inferior + 0.5 * atoms.hydrogen * water.get("HSUPMOLAR" + temperature));
    }
    return new Iso6976ComponentData(values, false, false);
  }

  /**
   * Creates constants without a heating value, for an ideal gas with the given molar mass.
   *
   * @param molarMass molar mass in g/mol
   * @param heatingValueMissing true when the component may burn
   * @return the constants
   */
  private static Iso6976ComponentData withoutHeat(double molarMass, boolean heatingValueMissing) {
    Map<String, Double> values = new HashMap<>();
    values.put("MOLARMASS", molarMass);
    values.put("NUMBEROFCARBON", 0.0);
    for (String temperature : COMBUSTION_TEMPERATURES) {
      values.put("Z" + temperature, 1.0);
      values.put("SRTB" + temperature, 0.0);
      values.put("HINFMOLAR" + temperature, 0.0);
      values.put("HSUPMOLAR" + temperature, 0.0);
    }
    return new Iso6976ComponentData(values, false, heatingValueMissing);
  }

  /**
   * Finds the atoms of a component from its formula, or from its molar mass for a TBP or plus fraction.
   *
   * @param component component to look at
   * @param molarMass molar mass in g/mol
   * @return the atoms, or null when they are not known
   */
  private static Atoms findAtoms(ComponentInterface component, double molarMass) {
    if (isFraction(component)) {
      double carbons = alkaneCarbonNumber(molarMass);
      return carbons > 0.0 ? new Atoms(carbons, 2.0 * carbons + 2.0, 0.0, 0.0) : null;
    }
    String formula = component.getFormulae();
    if (formula == null || component.getIonicCharge() != 0) {
      return null;
    }

    Map<String, Double> count = new HashMap<>();
    double formulaMass = 0.0;
    int parsedTo = 0;
    Matcher matcher = ATOM.matcher(formula);
    while (matcher.find()) {
      Double elementMass = ELEMENT_MOLAR_MASS.get(matcher.group(1));
      if (matcher.start() != parsedTo || elementMass == null) {
        return null;
      }
      double number = matcher.group(2).isEmpty() ? 1.0 : Double.parseDouble(matcher.group(2));
      count.merge(matcher.group(1), number, Double::sum);
      formulaMass += number * elementMass;
      parsedTo = matcher.end();
    }
    // A formula that does not fit the molar mass is a name or a placeholder, not the molecule.
    boolean complete = parsedTo > 0 && parsedTo == formula.length();
    if (!complete || !(Math.abs(formulaMass - molarMass) <= FORMULA_MASS_TOLERANCE * molarMass)) {
      return null;
    }
    return new Atoms(count.getOrDefault("C", 0.0), count.getOrDefault("H", 0.0), count.getOrDefault("O", 0.0),
        count.getOrDefault("S", 0.0));
  }

  /**
   * Tells if a component without a usable formula may burn. Only a readable formula without carbon and hydrogen, such
   * as Hg or SF6, is taken as proof that it does not.
   *
   * @param formula formula of the component, can be null
   * @return true when burning can not be excluded
   */
  private static boolean mayBurn(String formula) {
    if (formula == null || !formula.matches("([A-Z][a-z]?\\d*)+")) {
      return true;
    }
    Matcher matcher = ATOM.matcher(formula);
    while (matcher.find()) {
      if ("C".equals(matcher.group(1)) || "H".equals(matcher.group(1))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tells if a component is a TBP or plus fraction.
   *
   * @param component component to look at
   * @return true for a TBP or plus fraction
   */
  private static boolean isFraction(ComponentInterface component) {
    return component.isIsTBPfraction() || component.isIsPlusFraction();
  }

  /**
   * Calculates the carbon number of an alkane, CnH2n+2, with a given molar mass.
   *
   * @param molarMass molar mass in g/mol
   * @return carbon number, not rounded
   */
  private static double alkaneCarbonNumber(double molarMass) {
    return (molarMass - H2_MOLAR_MASS) / CH2_MOLAR_MASS;
  }

  /**
   * Calculates the oxygen needed to burn one mole of an alkane.
   *
   * @param carbons carbon number
   * @return moles of O2
   */
  private static double alkaneOxygenDemand(int carbons) {
    return 1.5 * carbons + 0.5;
  }

  /**
   * Reads a row that must be in the table.
   *
   * @param database open database
   * @param table name of the table
   * @param name name of the component
   * @return values by upper-case column name
   * @throws SQLException if the row is missing or can not be read
   */
  private static Map<String, Double> requireRow(NeqSimDataBase database, String table, String name)
      throws SQLException {
    Map<String, Double> row = readRow(database, table, name);
    if (row == null) {
      throw new SQLException("Table " + table + " has no row for " + name);
    }
    return row;
  }

  /**
   * Reads the row of a component.
   *
   * @param database open database
   * @param table name of the table
   * @param name name of the component
   * @return values by upper-case column name, or null when the component is not in the table
   * @throws SQLException if the row can not be read
   */
  private static Map<String, Double> readRow(NeqSimDataBase database, String table, String name) throws SQLException {
    String sql = "SELECT * FROM " + table + " WHERE ComponentName='" + name.replace("'", "''") + "'";
    try (ResultSet dataSet = database.getResultSet(sql)) {
      if (!dataSet.next()) {
        return null;
      }
      Map<String, Double> row = new HashMap<>();
      ResultSetMetaData columns = dataSet.getMetaData();
      for (int column = 1; column <= columns.getColumnCount(); column++) {
        String columnName = columns.getColumnName(column).toUpperCase(Locale.ROOT);
        if (!"ID".equals(columnName) && !"COMPONENTNAME".equals(columnName)) {
          row.put(columnName, Double.valueOf(dataSet.getString(column)));
        }
      }
      return row;
    }
  }

  /**
   * Returns a value of the table.
   *
   * @param column column name, for example Hsupmolar15
   * @return the value
   * @throws IllegalArgumentException if the table has no such column
   */
  double get(String column) {
    Double value = values.get(column.toUpperCase(Locale.ROOT));
    if (value == null) {
      throw new IllegalArgumentException("The ISO 6976 table has no column " + column);
    }
    return value;
  }

  /**
   * Returns the number of carbon atoms, as used for the average carbon number.
   *
   * @return number of carbon atoms, zero for components that count as inert
   */
  int getCarbonNumber() {
    return (int) get("numberOfCarbon");
  }

  /**
   * Tells if the component is listed in the ISO 6976 table.
   *
   * @return true when the values come from the table
   */
  boolean isDefinedByStandard() {
    return definedByStandard;
  }

  /**
   * Tells if the heating value is unknown.
   *
   * @return true when the component may burn, but counts with zero heating value
   */
  boolean isHeatingValueMissing() {
    return heatingValueMissing;
  }

  /**
   * Creates the table of element molar masses.
   *
   * @return molar mass in g/mol by element
   */
  private static Map<String, Double> elementMolarMasses() {
    Map<String, Double> masses = new HashMap<>();
    masses.put("C", 12.011);
    masses.put("H", 1.00794);
    masses.put("O", 15.9994);
    masses.put("N", 14.0067);
    masses.put("S", 32.065);
    return Collections.unmodifiableMap(masses);
  }

  /**
   * Creates the map from other NeqSim names to the name in the ISO 6976 tables.
   *
   * @return name in the table by NeqSim name
   */
  private static Map<String, String> sameSubstanceNames() {
    Map<String, String> names = new HashMap<>();
    names.put("ice", "water");
    names.put("seawater", "water");
    names.put("para-hydrogen", "hydrogen");
    names.put("ortho-hydrogen", "hydrogen");
    names.put("methanolPVTsim", "methanol");
    names.put("propanePVTsim", "propane");
    names.put("nbutanePVTsim", "n-butane");
    names.put("C2H4", "ethylene");
    names.put("methylcyclohexane", "M-cy-C6");
    return Collections.unmodifiableMap(names);
  }

  /** Atoms of one molecule that take part in combustion. */
  private static final class Atoms {
    /** Number of carbon atoms. */
    private final double carbon;
    /** Number of hydrogen atoms. */
    private final double hydrogen;
    /** Number of oxygen atoms. */
    private final double oxygen;
    /** Number of sulfur atoms. */
    private final double sulfur;

    /**
     * Constructor for Atoms.
     *
     * @param carbon number of carbon atoms
     * @param hydrogen number of hydrogen atoms
     * @param oxygen number of oxygen atoms
     * @param sulfur number of sulfur atoms
     */
    private Atoms(double carbon, double hydrogen, double oxygen, double sulfur) {
      this.carbon = carbon;
      this.hydrogen = hydrogen;
      this.oxygen = oxygen;
      this.sulfur = sulfur;
    }

    /**
     * Heat from the O2 that the molecule uses. Carbon needs one O2, hydrogen a quarter, and each oxygen atom in the
     * molecule replaces half an O2. Sulfur releases less heat per O2 and is counted separately.
     *
     * @param heatPerOxygen heat per mole of O2, kJ/mol
     * @return heat in kJ/mol, negative for a molecule with more oxygen than it can use
     */
    private double oxygenDemandHeat(double heatPerOxygen) {
      return heatPerOxygen * (carbon + 0.25 * hydrogen - 0.5 * oxygen) + SULFUR_HEAT * sulfur;
    }

    /**
     * Tells if the molecule is a fuel. Fully oxidized molecules such as CO2, water and sulfuric acid use no O2.
     *
     * @param heatPerOxygen heat per mole of O2, kJ/mol
     * @return true when the molecule can burn
     */
    private boolean canBurn(double heatPerOxygen) {
      return oxygenDemandHeat(heatPerOxygen) > 0.0;
    }

    /**
     * Estimates the inferior heating value of a fuel.
     *
     * @param heatPerOxygen heat per mole of O2, kJ/mol
     * @return heating value in kJ/mol
     */
    private double inferiorHeat(double heatPerOxygen) {
      return oxygenDemandHeat(heatPerOxygen) + OXYGEN_ATOM_HEAT * oxygen;
    }
  }
}
