package neqsim.process.automation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.util.unit.LengthUnit;
import neqsim.util.unit.LinearScaleUnit;
import neqsim.util.unit.PowerUnit;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;
import neqsim.util.unit.TimeUnit;

/**
 * The physical quantity behind an automation variable. It knows the units of the quantity and converts between them.
 *
 * <p>
 * Equipment getters treat an unknown unit in different ways: some throw, some return the SI value, and some take no
 * unit at all. {@link ProcessAutomation} therefore reads every value in one known unit and converts it here, so a value
 * is either in the requested unit or refused with an {@link UnsupportedUnitException}.
 * </p>
 *
 * <p>
 * Most quantities are proportional: each unit has a factor to a common base, and the converted value is
 * {@code value * factor(from) / factor(to)}. Temperature and pressure also have an offset (0 °C is 273.15 K, 0 barg is
 * 1.01325 bara), so they use {@link TemperatureUnit} and {@link PressureUnit}. A pressure drop has no offset.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
enum VariableQuantity {
  /** Absolute temperature. */
  TEMPERATURE("temperature", null) {
    @Override
    String checked(String unit) {
      return "degC".equalsIgnoreCase(unit.trim()) ? "C" : super.checked(unit);
    }

    @Override
    double convertWithUnitClass(double value, String from, String to) {
      return new TemperatureUnit(value, from).getValue(to);
    }

    @Override
    List<String> unitNames() {
      return Arrays.asList(new TemperatureUnit(0.0, "K").getAllowedUnits());
    }
  },
  /** Pressure, absolute or gauge. */
  PRESSURE("pressure", null) {
    @Override
    double convertWithUnitClass(double value, String from, String to) {
      return new PressureUnit(value, from).getValue(to);
    }

    @Override
    List<String> unitNames() {
      return Arrays.asList(new PressureUnit(0.0, "bara").getAllowedUnits());
    }
  },
  /** Difference between two pressures. Absolute and gauge units give the same number. */
  PRESSURE_DROP("pressure drop", null) {
    @Override
    double convertWithUnitClass(double value, String from, String to) {
      return PressureUnit.convertDifference(value, from, to);
    }

    @Override
    List<String> unitNames() {
      return PRESSURE.unitNames();
    }
  },
  /** Power or heat duty. */
  POWER("power", factorsOf(new PowerUnit(0.0, "W"))),
  /** Length. */
  LENGTH("length", factorsOf(new LengthUnit(0.0, "m"))),
  /** Time. */
  TIME("time", factorsOf(new TimeUnit(0.0, "s"))),
  /** Volume. */
  VOLUME("volume", factors("m3", 1.0, "L", 1.0e-3)),
  /** Velocity. */
  VELOCITY("velocity", factors("m/s", 1.0, "m/sec", 1.0)),
  /** Rotational speed. */
  ROTATIONAL_SPEED("rotational speed", factors("rpm", 1.0, "Hz", 60.0)),
  /** Heat transfer coefficient times area. */
  HEAT_CONDUCTANCE("UA", factors("W/K", 1.0, "kW/K", 1.0e3, "MW/K", 1.0e6)),
  /** Mass density. */
  DENSITY("density", factors("kg/m3", 1.0, "g/cm3", 1.0e3, "lb/ft3", 0.45359237 / 0.028316846592)),
  /** Molar mass. */
  MOLAR_MASS("molar mass", factors("kg/mol", 1.0, "g/mol", 1.0e-3, "kg/kmol", 1.0e-3)),
  /** Compression head as energy for each mass, or as the height of a column. */
  HEAD("head", factors("kJ/kg", 1.0, "J/kg", 1.0e-3, "meter", 9.80665e-3, "m", 9.80665e-3)),
  /** Mass flow of a unit that does not carry a fluid, for example the fuel of a power system. */
  MASS_FLOW("mass flow", factors("kg/hr", 1.0, "kg/sec", 3600.0, "kg/s", 3600.0, "kg/min", 60.0, "kg/day", 1.0 / 24.0)),
  /** Valve flow coefficient: US is Cv and SI is Kv, with the factor of ThrottlingValve. */
  VALVE_COEFFICIENT("valve flow coefficient", factors("US", 1.0, "SI", 1.156, "Cv", 1.0, "Kv", 1.156)),
  /** Part of a whole, for example an efficiency or an opening. */
  FRACTION("fraction", factors("-", 1.0, "fraction", 1.0, "%", 0.01, "1", 1.0, "dimensionless", 1.0)),
  /** Number without unit that is not a part of a whole, for example a compression ratio or a node count. */
  NUMBER("dimensionless", factors("-", 1.0, "ratio", 1.0, "1", 1.0, "dimensionless", 1.0));

  /** Name in messages. */
  private final String label;

  /** Factor from each unit to the base unit, null for a quantity that is converted by a class in neqsim.util.unit. */
  private final Map<String, Double> factors;

  /**
   * Creates a quantity.
   *
   * @param label name in messages
   * @param factors factor from each unit to the base unit, or null when a unit class converts the quantity
   */
  VariableQuantity(String label, Map<String, Double> factors) {
    this.label = label;
    this.factors = factors;
  }

  /**
   * Finds the quantity that a unit in a variable list belongs to.
   *
   * @param unit unit from {@link SimulationVariable#getDefaultUnit()}
   * @return the quantity, or null when the unit is blank or not known here
   */
  static VariableQuantity ofUnit(String unit) {
    if (isBlank(unit)) {
      return null;
    }
    for (VariableQuantity quantity : values()) {
      if (quantity.unitNames().contains(unit)) {
        return quantity;
      }
    }
    return null;
  }

  /**
   * Tells whether no unit was given.
   *
   * @param unit unit, may be null
   * @return true for null, empty text and spaces
   */
  static boolean isBlank(String unit) {
    return unit == null || unit.trim().isEmpty();
  }

  /**
   * Converts a value between two units of this quantity.
   *
   * @param value value in {@code from}
   * @param from unit of the value
   * @param to requested unit
   * @return the value in {@code to}
   * @throws UnsupportedUnitException if one of the units does not belong to this quantity
   */
  double convert(double value, String from, String to) {
    String source = checked(from);
    String target = checked(to);
    if (source.equals(target)) {
      return value;
    }
    if (factors == null) {
      return convertWithUnitClass(value, source, target);
    }
    return value * factors.get(source) / factors.get(target);
  }

  /**
   * Checks that a unit belongs to this quantity. Upper and lower case are the same, except that a small m is never read
   * as mega: mW is a milliwatt, not a megawatt.
   *
   * @param unit requested unit
   * @return the unit as it is written in {@link #unitNames()}
   * @throws UnsupportedUnitException if it does not
   */
  String checked(String unit) {
    String name = unit.trim();
    List<String> names = unitNames();
    if (names.contains(name)) {
      return name;
    }
    for (String known : names) {
      boolean milliForMega = known.startsWith("M") && name.startsWith("m");
      if (known.equalsIgnoreCase(name) && !milliForMega) {
        return known;
      }
    }
    throw new UnsupportedUnitException(
        "Unit '" + unit + "' is not a " + label + " unit. Use " + String.join(", ", names));
  }

  /**
   * Lists the units of this quantity.
   *
   * @return unit names, the common ones first
   */
  List<String> unitNames() {
    return new ArrayList<>(factors.keySet());
  }

  /**
   * Converts a quantity that has no factors here.
   *
   * @param value value in {@code from}
   * @param from supported unit
   * @param to supported unit
   * @return the value in {@code to}
   */
  double convertWithUnitClass(double value, String from, String to) {
    throw new IllegalStateException("No unit class for " + label);
  }

  /**
   * Takes the units and factors of a unit class.
   *
   * @param scale unit class without offsets
   * @return factor for each unit, in the order of the class
   */
  private static Map<String, Double> factorsOf(LinearScaleUnit scale) {
    Map<String, Double> result = new LinkedHashMap<>();
    for (String unit : scale.getAllowedUnits()) {
      result.put(unit, scale.getConversionFactor(unit));
    }
    return result;
  }

  /**
   * Lists units with their factors.
   *
   * @param unitsAndFactors unit names and factors in turn
   * @return factor for each unit, in the given order
   */
  private static Map<String, Double> factors(Object... unitsAndFactors) {
    Map<String, Double> result = new LinkedHashMap<>();
    for (int i = 0; i < unitsAndFactors.length; i += 2) {
      result.put((String) unitsAndFactors[i], (Double) unitsAndFactors[i + 1]);
    }
    return result;
  }
}
