package neqsim.standards.gasquality;

import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Standard_ISO6976 class.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class Standard_ISO6976 extends neqsim.standards.Standard
    implements neqsim.thermo.ThermodynamicConstantsInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Standard_ISO6976.class);

  // metering conditions
  ArrayList<String> componentsNotDefinedByStandard = new ArrayList<String>();
  /** Components that may burn, but count with zero heating value because none could be found. */
  private final ArrayList<String> componentsWithoutHeatingValue = new ArrayList<String>();
  double volRefT = 0;
  double volRefP = ThermodynamicConstantsInterface.referencePressure;
  // ThermodynamicConstantsInterface.R
  double R = 8.314510;
  double molRefm3 = 0.0;
  // combustion conditions
  double energyRefT = 25;
  double energyRefP = ThermodynamicConstantsInterface.referencePressure;
  String referenceType = "volume"; // mass volume molar
  double energy = 1.0;
  double Zmix0 = 1.0;
  double Zmix15 = 1.0;
  double Zmix20 = 1.0;
  double Zair0 = 0.99941;
  double Zair15 = 0.99958;
  double Zair20 = 0.99963;
  double averageCarbonNumber = 0.0;
  int[] carbonNumber;
  double[] M;
  double[] Z0;
  double[] Z15;
  double[] Z20;
  double[] bsqrt0;
  double[] bsqrt15;
  double[] bsqrt20;
  double[] Hsup0;
  double[] Hsup15;
  double[] Hsup20;
  double[] Hsup25;
  double[] Hsup60F;
  double[] Hinf0;
  double[] Hinf15;
  double[] Hinf20;
  double[] Hinf25;
  double[] Hinf60F;
  double Mmix = 0.0;
  double HsupIdeal0 = 0.0;
  double HsupIdeal15 = 0.0;
  double HsupIdeal20 = 0.0;
  double HsupIdeal25 = 0.0;
  double HsupIdeal60F = 0.0;
  double HinfIdeal0 = 0.0;
  double HinfIdeal15 = 0.0;
  double HinfIdeal20 = 0.0;
  double HinfIdeal25 = 0.0;
  double HinfIdeal60F = 0.0;
  double wobbeIdeal = 0.0;
  double wobbeReal = 0.0;
  double relDensIdeal = 0.0;
  double relDensReal = 0.0;
  double densIdeal = 0.0;
  double densReal = 0.0;

  /**
   * Constructor for Standard_ISO6976.
   *
   * @param thermoSystem SystemInterface to base object on
   */
  public Standard_ISO6976(SystemInterface thermoSystem) {
    this("Standard_ISO6976",
        "Calculation of calorific values, density, relative density and Wobbe index from composition", thermoSystem);
  }

  /**
   * Constructor for Standard_ISO6976.
   *
   * @param name Name of standard
   * @param description Description of standard
   * @param thermoSystem SystemInterface to base object on
   */
  public Standard_ISO6976(String name, String description, SystemInterface thermoSystem) {
    super(name, description, thermoSystem);
    M = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    carbonNumber = new int[thermoSystem.getPhase(0).getNumberOfComponents()];

    Z0 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Z15 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Z20 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];

    bsqrt0 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    bsqrt15 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    bsqrt20 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];

    Hsup0 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hsup15 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hsup20 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hsup25 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hsup60F = new double[thermoSystem.getPhase(0).getNumberOfComponents()];

    Hinf0 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hinf15 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hinf20 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hinf25 = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    Hinf60F = new double[thermoSystem.getPhase(0).getNumberOfComponents()];
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
      for (int i = 0; i < thermoSystem.getPhase(0).getNumberOfComponents(); i++) {
        Iso6976ComponentData data = loadComponentData(database, "ISO6976constants", i);
        Z0[i] = data.get("Z0");
        Z15[i] = data.get("Z15");
        Z20[i] = data.get("Z20");

        bsqrt0[i] = data.get("srtb0");
        bsqrt15[i] = data.get("srtb15");
        bsqrt20[i] = data.get("srtb20");

        Hsup0[i] = data.get("Hsupmolar0");
        Hsup15[i] = data.get("Hsupmolar15");
        Hsup20[i] = data.get("Hsupmolar20");
        Hsup25[i] = data.get("Hsupmolar25");
        Hsup60F[i] = data.get("Hsupmolar60F");

        Hinf0[i] = data.get("Hinfmolar0");
        Hinf15[i] = data.get("Hinfmolar15");
        Hinf20[i] = data.get("Hinfmolar20");
        Hinf25[i] = data.get("Hinfmolar25");
        Hinf60F[i] = data.get("Hinfmolar60F");
      }
    } catch (java.sql.SQLException ex) {
      throw new IllegalStateException("Could not read the ISO 6976 constants from ISO6976constants", ex);
    }
  }

  /**
   * Finds the constants of one component, and stores its molar mass and carbon number. A component that the standard
   * does not list is added to the lists that tell the user about it.
   *
   * @param database open database
   * @param table name of the table with the constants
   * @param index index of the component
   * @return the constants of the component
   * @throws java.sql.SQLException if the table can not be read
   */
  final Iso6976ComponentData loadComponentData(neqsim.util.database.NeqSimDataBase database, String table, int index)
      throws java.sql.SQLException {
    ComponentInterface component = thermoSystem.getPhase(0).getComponent(index);
    Iso6976ComponentData data = Iso6976ComponentData.load(database, table, component);
    M[index] = data.get("MolarMass");
    carbonNumber[index] = data.getCarbonNumber();
    if (!data.isDefinedByStandard()) {
      componentsNotDefinedByStandard.add(component.getComponentName());
    }
    if (data.isHeatingValueMissing()) {
      componentsWithoutHeatingValue.add(component.getComponentName());
      logger.warn("ISO 6976: no heating value found for {}, it is counted as zero", component.getComponentName());
    }
    return data;
  }

  /**
   * Constructor for Standard_ISO6976.
   *
   * @param thermoSystem a {@link neqsim.thermo.system.SystemInterface} object
   * @param volumetricReferenceTemperaturedegC metering reference in degrees Celsius; table keys are 0, 15, 15.55 and 20
   * (legacy 25 acceptance is retained without a 25-degree correction)
   * @param energyReferenceTemperaturedegC combustion reference in degrees Celsius: 0, 15, 15.55, 20 or 25
   * @param calculationType a {@link java.lang.String} object
   */
  public Standard_ISO6976(SystemInterface thermoSystem, double volumetricReferenceTemperaturedegC,
      double energyReferenceTemperaturedegC, String calculationType) {
    this(thermoSystem);
    this.referenceType = calculationType;
    volRefT = volumetricReferenceTemperaturedegC;
    energyRefT = energyReferenceTemperaturedegC;
  }

  /** {@inheritDoc} */
  @Override
  public void calculate() {
    checkReferenceCondition();
    double[] composition = feedMoleFractions();
    Zmix0 = 1.0;
    Zmix15 = 1.0;
    Zmix20 = 1.0;
    double Zmixtemp0 = 0.0;
    double Zmixtemp15 = 0.0;
    double Zmixtemp20 = 0.0;
    Mmix = 0.0;
    relDensIdeal = 0.0;
    HsupIdeal0 = 0.0;
    HsupIdeal15 = 0.0;
    HsupIdeal20 = 0.0;
    HsupIdeal25 = 0.0;
    HsupIdeal60F = 0.0;
    HinfIdeal0 = 0.0;
    HinfIdeal15 = 0.0;
    HinfIdeal20 = 0.0;
    HinfIdeal25 = 0.0;
    HinfIdeal60F = 0.0;

    for (int i = 0; i < composition.length; i++) {
      Mmix += composition[i] * M[i];

      Zmixtemp0 += composition[i] * bsqrt0[i];
      Zmixtemp15 += composition[i] * bsqrt15[i];
      Zmixtemp20 += composition[i] * bsqrt20[i];

      HsupIdeal0 += composition[i] * Hsup0[i];
      HsupIdeal15 += composition[i] * Hsup15[i];
      HsupIdeal20 += composition[i] * Hsup20[i];
      HsupIdeal25 += composition[i] * Hsup25[i];
      HsupIdeal60F += composition[i] * Hsup60F[i];

      HinfIdeal0 += composition[i] * Hinf0[i];
      HinfIdeal15 += composition[i] * Hinf15[i];
      HinfIdeal20 += composition[i] * Hinf20[i];
      HinfIdeal25 += composition[i] * Hinf25[i];
      HinfIdeal60F += composition[i] * Hinf60F[i];

      relDensIdeal += composition[i] * M[i] / molarMassAir;
    }
    Zmix0 -= Math.pow(Zmixtemp0, 2.0);
    Zmix15 -= Math.pow(Zmixtemp15, 2.0);
    Zmix20 -= Math.pow(Zmixtemp20, 2.0);
    molRefm3 = volRefP * 1.0e5 * 1.0 / (R * (getVolRefT() + 273.15) * getValue("CompressionFactor"));
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter, String returnUnit) {
    checkReferenceCondition();

    if (returnParameter.equals("GCV")) {
      returnParameter = "SuperiorCalorificValue";
    }
    if (returnParameter.equals("LCV")) {
      returnParameter = "InferiorCalorificValue";
    }
    if (returnParameter.equals("WI") || returnParameter.equals("WobbeIndex")) {
      returnParameter = "SuperiorWobbeIndex";
    }

    double unitFactor = explicitUnitFactor(returnParameter, returnUnit);
    double returnValue = 0.0;

    if (getVolRefT() == 0) {
      returnValue = Zmix0;
    } else if (getVolRefT() == 15) {
      returnValue = Zmix15;
    } else if (getVolRefT() == 15.55) {
      returnValue = Zmix15;
    } else if (getVolRefT() == 20) {
      returnValue = Zmix20;
    } else {
      returnValue = Zmix15;
    }

    if (returnParameter.equals("CompressionFactor")) {
      return returnValue * unitFactor;
    }
    if (returnParameter.equals("MolarMass")) {
      return Mmix * unitFactor;
    }

    double realCorrection = 1.0;
    if (getReferenceState().equals("ideal")) {
      realCorrection = 1.0;
    } else {
      realCorrection = returnValue;
    }

    if (returnParameter.equals("SuperiorCalorificValue") && getEnergyRefT() == 0) {
      returnValue = HsupIdeal0;
    } else if (returnParameter.equals("SuperiorCalorificValue") && getEnergyRefT() == 15) {
      returnValue = HsupIdeal15;
    } else if (returnParameter.equals("SuperiorCalorificValue") && getEnergyRefT() == 20) {
      returnValue = HsupIdeal20;
    } else if (returnParameter.equals("SuperiorCalorificValue") && getEnergyRefT() == 25) {
      returnValue = HsupIdeal25;
    } else if (returnParameter.equals("SuperiorCalorificValue") && getEnergyRefT() == 15.55) {
      returnValue = HsupIdeal60F;
    } else if (returnParameter.equals("InferiorCalorificValue") && getEnergyRefT() == 0) {
      returnValue = HinfIdeal0;
    } else if (returnParameter.equals("InferiorCalorificValue") && getEnergyRefT() == 15) {
      returnValue = HinfIdeal15;
    } else if (returnParameter.equals("InferiorCalorificValue") && getEnergyRefT() == 20) {
      returnValue = HinfIdeal20;
    } else if (returnParameter.equals("InferiorCalorificValue") && getEnergyRefT() == 25) {
      returnValue = HinfIdeal25;
    } else if (returnParameter.equals("InferiorCalorificValue") && getEnergyRefT() == 15.55) {
      returnValue = HinfIdeal60F;
    } else if (returnParameter.equals("SuperiorWobbeIndex") && getEnergyRefT() == 0) {
      returnValue = HsupIdeal0;
    } else if (returnParameter.equals("SuperiorWobbeIndex") && getEnergyRefT() == 15) {
      returnValue = HsupIdeal15;
    } else if (returnParameter.equals("SuperiorWobbeIndex") && getEnergyRefT() == 20) {
      returnValue = HsupIdeal20;
    } else if (returnParameter.equals("SuperiorWobbeIndex") && getEnergyRefT() == 25) {
      returnValue = HsupIdeal25;
    } else if (returnParameter.equals("SuperiorWobbeIndex") && getEnergyRefT() == 15.55) {
      returnValue = HsupIdeal60F;
    } else if (returnParameter.equals("InferiorWobbeIndex") && getEnergyRefT() == 0) {
      returnValue = HinfIdeal0;
    } else if (returnParameter.equals("InferiorWobbeIndex") && getEnergyRefT() == 15) {
      returnValue = HinfIdeal15;
    } else if (returnParameter.equals("InferiorWobbeIndex") && getEnergyRefT() == 20) {
      returnValue = HinfIdeal20;
    } else if (returnParameter.equals("InferiorWobbeIndex") && getEnergyRefT() == 15.55) {
      returnValue = HinfIdeal60F;
    } else if (returnParameter.equals("InferiorWobbeIndex") && getEnergyRefT() == 25) {
      returnValue = HinfIdeal25;
    }
    returnValue *= unitFactor;

    double relativeDens = 0.0;
    // System.out.println("reference state " + getReferenceState());
    if (getReferenceState().equals("ideal")) {
      relativeDens = relDensIdeal;
    } else if (getVolRefT() == 0) {
      relativeDens = relDensIdeal * Zair0 / Zmix0;
    } else if (getVolRefT() == 15) {
      relativeDens = relDensIdeal * Zair15 / Zmix15;
    } else if (getVolRefT() == 15.55) {
      relativeDens = relDensIdeal * Zair15 / Zmix15;
    } else if (getVolRefT() == 20) {
      relativeDens = relDensIdeal * Zair20 / Zmix20;
    }
    if (returnParameter.equals("RelativeDensity")) {
      return relativeDens * unitFactor;
    }
    if (returnParameter.equals("InferiorWobbeIndex") || returnParameter.equals("SuperiorWobbeIndex")) {
      returnValue /= Math.sqrt(relativeDens);
    }
    if (returnParameter.equals("DensityIdeal")) {
      return volRefP * 1e5 / (R * (getVolRefT() + 273.15)) * Mmix / 1.0e3 * unitFactor;
    }
    if (returnParameter.equals("DensityReal")) {
      return volRefP * 1e5 / (R * (getVolRefT() + 273.15)) * Mmix / 1.0e3 / realCorrection * unitFactor;
    }

    if (getReferenceType().equals("molar")) {
      return returnValue;
    } else if (getReferenceType().equals("mass")) {
      return returnValue / (Mmix / 1000.0);
    } else {
      return returnValue * volRefP * 1.0e5 / (R * (getVolRefT() + 273.15)) / realCorrection;
    }
  }

  /**
   * Gets overall composition directly from the feed's component amounts. ISO 6976 is a composition calculation, not a
   * phase equilibrium calculation; no flash or mutation of the caller's fluid is needed.
   *
   * @return normalized overall mole fractions
   */
  final double[] feedMoleFractions() {
    int count = thermoSystem.getPhase(0).getNumberOfComponents();
    double total = thermoSystem.getTotalNumberOfMoles();
    if (count != M.length || count == 0 || !Double.isFinite(total) || total <= 0.0) {
      throw new IllegalArgumentException("ISO 6976 requires a nonempty fluid with the original component list");
    }
    double[] composition = new double[count];
    double sum = 0.0;
    for (int i = 0; i < count; i++) {
      double moles = thermoSystem.getPhase(0).getComponent(i).getNumberOfmoles();
      if (!Double.isFinite(moles) || moles < 0.0) {
        throw new IllegalArgumentException("ISO 6976 component amounts must be finite and nonnegative");
      }
      composition[i] = moles / total;
      sum += composition[i];
    }
    if (!Double.isFinite(sum) || Math.abs(sum - 1.0) > 1.0e-8) {
      throw new IllegalArgumentException("ISO 6976 component amounts do not match the total fluid amount");
    }
    return composition;
  }

  /**
   * Validates an explicit result unit and converts the default numerical unit. Bare energy units (including the legacy
   * kWh shorthand) use the currently selected reference basis. A denominator may not change the basis or reference
   * temperature implicitly.
   *
   * @param parameter canonical result parameter
   * @param unit requested unit, or empty for the default
   * @return multiplication factor
   */
  final double explicitUnitFactor(String parameter, String unit) {
    if (unit == null || unit.trim().isEmpty()) {
      return 1.0;
    }
    String requested = unit.trim().replace("³", "3").replace("m^3", "m3");
    switch (parameter) {
    case "CompressionFactor":
    case "RelativeDensity":
      if ("-".equals(requested) || "1".equals(requested)) {
        return 1.0;
      }
      break;
    case "MolarMass":
      if ("g/mol".equals(requested)) {
        return 1.0;
      }
      if ("kg/mol".equals(requested)) {
        return 1.0e-3;
      }
      break;
    case "DensityIdeal":
    case "DensityReal":
      if ("kg/m3".equals(requested) || "g/L".equals(requested)) {
        return 1.0;
      }
      break;
    case "SuperiorCalorificValue":
    case "InferiorCalorificValue":
    case "SuperiorWobbeIndex":
    case "InferiorWobbeIndex":
      String[] parts = requested.split("/", -1);
      if (parts.length > 2 || (parts.length == 2 && !parts[1].equals(energyBasisUnit())
          && !("m3".equals(parts[1]) && "volume".equals(getReferenceType())))) {
        break;
      }
      switch (parts[0]) {
      case "J":
        return 1000.0;
      case "kJ":
        return 1.0;
      case "MJ":
        return 1.0e-3;
      case "kWh":
        return 1.0 / 3600.0;
      default:
        break;
      }
      break;
    default:
      break;
    }
    throw new IllegalArgumentException("Unsupported ISO 6976 unit '" + unit + "' for " + parameter
        + " at the selected reference basis (" + getUnit(parameter) + ")");
  }

  /**
   * Validates both reference temperatures before calculation or result access.
   *
   * <p>
   * The existing table keys are 0, 15, 15.55, 20 and 25 degrees Celsius. Values within 1e-9 degrees Celsius of a key
   * are canonicalized to that key to accommodate floating-point roundoff. This does not interpolate tables or qualify
   * nearby reference conditions. In particular, the exact conversion of 60 degrees Fahrenheit is not the legacy 15.55
   * key. Both inputs are checked before either field is changed. The legacy acceptance of a 25 degree volume reference
   * is retained; volume corrections remain tabulated only through 20 degrees.
   *
   * @throws IllegalArgumentException if either reference is non-finite or unsupported
   */
  public void checkReferenceCondition() {
    double checkedEnergy = referenceTableTemperature(energyRefT, "energy");
    double checkedVolume = referenceTableTemperature(volRefT, "volume");
    energyRefT = checkedEnergy;
    volRefT = checkedVolume;
  }

  /**
   * Resolves floating-point roundoff around an existing reference-table key.
   *
   * @param temperature requested reference in degrees Celsius
   * @param reference reference role for the diagnostic
   * @return the matching table temperature in degrees Celsius
   * @throws IllegalArgumentException if the temperature is non-finite or not a table key
   */
  private static double referenceTableTemperature(double temperature, String reference) {
    if (Double.isFinite(temperature)) {
      for (double valid : new double[] {0.0, 15.0, 15.55, 20.0, 25.0}) {
        if (Math.abs(temperature - valid) <= 1.0e-9) {
          return valid;
        }
      }
    }
    throw new IllegalArgumentException("Unsupported ISO 6976 " + reference + " reference temperature: " + temperature
        + " degC. Select 0, 15, 15.55, 20 or 25 degC explicitly; "
        + "15.55 is the legacy table key, not the exact conversion of 60 degF.");
  }

  /** {@inheritDoc} */
  @Override
  public double getValue(String returnParameter) {
    return getValue(returnParameter, "");
  }

  /** {@inheritDoc} */
  @Override
  public String getUnit(String returnParameter) {
    if ("CompressionFactor".equals(returnParameter) || "RelativeDensity".equals(returnParameter)) {
      return "-";
    }
    if ("MolarMass".equals(returnParameter)) {
      return "g/mol";
    }
    if ("DensityIdeal".equals(returnParameter) || "DensityReal".equals(returnParameter)) {
      return "kg/m3";
    }
    return "kJ/" + energyBasisUnit();
  }

  /** Returns the denominator of the default calorific value and Wobbe index for this reference. */
  private String energyBasisUnit() {
    if ("mass".equals(getReferenceType())) {
      return "kg";
    }
    if ("molar".equals(getReferenceType())) {
      return "mol";
    }
    double temperature = referenceTableTemperature(getVolRefT(), "volume");
    if (temperature == 0.0) {
      return "Nm3";
    }
    return temperature == 15.0 ? "Sm3" : "m3";
  }

  /** {@inheritDoc} */
  @Override
  public boolean isOnSpec() {
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public String[][] createTable(String name) {
    if (thermoSystem == null) {
      String[][] table = new String[0][6];
      return table;
    }

    thermoSystem.setNumberOfPhases(1);
    thermoSystem.createTable(name);

    DecimalFormat nf = new DecimalFormat();
    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.#####E0");

    int rows = thermoSystem.getPhases()[0].getNumberOfComponents() + 30;
    String[][] table = new String[rows][6];

    // String[] names = { "", "Phase 1", "Phase 2", "Phase 3", "Unit" };
    table[0][0] = ""; // getPhases()[0].getType(); //"";

    for (int i = 0; i < thermoSystem.getPhases()[0].getNumberOfComponents() + 30; i++) {
      for (int j = 0; j < 6; j++) {
        table[i][j] = "";
      }
    }
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      table[0][i + 1] = thermoSystem.getPhase(i).getType().toString();
    }

    StringBuffer buf = new StringBuffer();
    FieldPosition test = new FieldPosition(0);

    String referenceTypeUnit = energyBasisUnit();
    for (int i = 0; i < thermoSystem.getNumberOfPhases(); i++) {
      for (int j = 0; j < thermoSystem.getPhases()[0].getNumberOfComponents(); j++) {
        table[j + 1][0] = thermoSystem.getPhases()[0].getComponent(j).getName();
        buf = new StringBuffer();
        table[j + 1][i + 1] = nf
            .format(thermoSystem.getPhase(thermoSystem.getPhaseIndex(i)).getComponent(j).getx(), buf, test).toString();
        table[j + 1][4] = "[-]";
      }

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][0] = "Compressibility Factor";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][i + 1] = nf.format(getValue("CompressionFactor"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 3][4] = "[-]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][0] = "Superior Calorific Value";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][i + 1] = nf
          .format(getValue("SuperiorCalorificValue"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 4][4] = "[kJ/" + referenceTypeUnit + "]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][0] = "Inferior Calorific Value";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][i + 1] = nf
          .format(getValue("InferiorCalorificValue"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 5][4] = "[kJ/" + referenceTypeUnit + "]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 6][0] = "Superior Wobbe Index";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 6][i + 1] = nf
          .format(getValue("SuperiorWobbeIndex") / 3600.0);
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 6][4] = "[kWh/" + referenceTypeUnit + "]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][0] = "Superior Wobbe Index";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][i + 1] = nf.format(getValue("SuperiorWobbeIndex"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 7][4] = "[kJ/" + referenceTypeUnit + "]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][0] = "Inferior Wobbe Index";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][i + 1] = nf.format(getValue("InferiorWobbeIndex"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 8][4] = "[kJ/" + referenceTypeUnit + "]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 9][0] = "Relative Density";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 9][i + 1] = nf.format(getValue("RelativeDensity"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 9][4] = "[-]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][0] = "Molar Mass";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][i + 1] = nf.format(getValue("MolarMass"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 10][4] = "[gr/mol]";

      buf = new StringBuffer();
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][0] = "Density";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][i + 1] = nf.format(getValue("DensityReal"));
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 11][4] = "[kg/m^3]";

      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][0] = "Reference Temperature Combustion";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][i + 1] = Double.toString(getEnergyRefT());
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 13][4] = "[C]";

      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 14][0] = "Reference Temperature Volume";
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 14][i + 1] = Double.toString(getVolRefT());
      table[thermoSystem.getPhases()[0].getNumberOfComponents() + 14][4] = "[C]";
    }

    resultTable = table;
    return table;
  }

  /**
   * Getter for the field <code>energyRefT</code>. // combustion conditions
   *
   * @return the energyRefT
   */
  public double getEnergyRefT() {
    return energyRefT;
  }

  /**
   * Setter for the field <code>energyRefT</code>.
   *
   * @param energyRefT requested reference in degrees Celsius, validated on calculation or result access
   */
  public void setEnergyRefT(double energyRefT) {
    this.energyRefT = energyRefT;
  }

  /**
   * Getter for the field <code>energyRefP</code>.
   *
   * @return the energyRefP
   */
  public double getEnergyRefP() {
    return energyRefP;
  }

  /**
   * Setter for the field <code>energyRefP</code>.
   *
   * @param energyRefP the energyRefP to set
   */
  public void setEnergyRefP(double energyRefP) {
    this.energyRefP = energyRefP;
  }

  /**
   * Getter for the field <code>volRefT</code>. metering conditions
   *
   * @return the volRefT
   */
  public double getVolRefT() {
    return volRefT;
  }

  /**
   * Setter for the field <code>volRefT</code>.
   *
   * @param volRefT requested reference in degrees Celsius, validated on calculation or result access
   */
  public void setVolRefT(double volRefT) {
    this.volRefT = volRefT;
  }

  /**
   * Returns the components that are not listed in the ISO 6976 table. Their heating value is estimated, or zero when
   * they can not burn.
   *
   * @return names of the components, each once
   */
  public ArrayList<String> getComponentsNotDefinedByStandard() {
    return componentsNotDefinedByStandard;
  }

  /**
   * Returns the components that may burn, but count with zero heating value because no value could be found or
   * estimated. The calorific values and Wobbe index are too low when this list is not empty.
   *
   * @return names of the components
   */
  public List<String> getComponentsWithoutHeatingValue() {
    return Collections.unmodifiableList(componentsWithoutHeatingValue);
  }

  /** Empties the lists of components that need attention, before another table is read. */
  final void clearComponentLists() {
    componentsNotDefinedByStandard.clear();
    componentsWithoutHeatingValue.clear();
  }

  /**
   * getTotalMolesOfInerts.
   *
   * @return a double
   */
  public double getTotalMolesOfInerts() {
    double inerts = 0.0;
    for (int j = 0; j < thermoSystem.getPhases()[0].getNumberOfComponents(); j++) {
      if (carbonNumber[j] == 0) {
        inerts += thermoSystem.getPhase(0).getComponent(j).getNumberOfmoles();
      }
    }

    return inerts;
  }

  /**
   * removeInertsButNitrogen.
   */
  public void removeInertsButNitrogen() {
    for (int j = 0; j < thermoSystem.getPhases()[0].getNumberOfComponents(); j++) {
      if (carbonNumber[j] == 0 && !thermoSystem.getPhase(0).getComponent(j).getName().equals("nitrogen")) {
        thermoSystem.addComponent("nitrogen", thermoSystem.getPhase(0).getComponent(j).getNumberOfmoles());
        thermoSystem.addComponent(thermoSystem.getPhase(0).getComponent(j).getName(),
            -thermoSystem.getPhase(0).getComponent(j).getNumberOfmoles() * 0.99999);
      }
    }
  }

  /**
   * Getter for the field <code>averageCarbonNumber</code>.
   *
   * @return the averageCarbonNumber
   */
  public double getAverageCarbonNumber() {
    double inerts = getTotalMolesOfInerts();
    averageCarbonNumber = 0;
    for (int j = 0; j < thermoSystem.getPhases()[0].getNumberOfComponents(); j++) {
      averageCarbonNumber += carbonNumber[j] * thermoSystem.getPhase(0).getComponent(j).getNumberOfmoles()
          / (thermoSystem.getTotalNumberOfMoles() - inerts);
    }
    System.out.println("average carbon number " + averageCarbonNumber);
    return averageCarbonNumber;
  }

  /**
   * Getter for the field <code>referenceType</code>.
   *
   * @return the referenceType
   */
  public String getReferenceType() {
    return referenceType;
  }

  /**
   * Setter for the field <code>referenceType</code>.
   *
   * @param referenceType the referenceType to set
   */
  public void setReferenceType(String referenceType) {
    this.referenceType = referenceType;
  }
}
