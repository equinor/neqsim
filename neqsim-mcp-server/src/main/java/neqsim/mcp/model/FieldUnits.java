package neqsim.mcp.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the unit of a result from its field name, and never makes one up.
 *
 * <p>
 * A field name such as {@code gas_temperature_K}, {@code flow_kg_s}, {@code massFlowKgPerHr} or
 * {@code water_content_lb_per_MMscf} says its unit at the end. The name is divided into words, at characters that are
 * not letters or digits and where a capital letter follows a small letter or a digit. The words at the end that are
 * units are collected and joined to one unit:
 * </p>
 * <ul>
 * <li>one word is the unit: {@code _kPa} gives kPa;</li>
 * <li>words after "per" are the denominator: {@code KgPerHr} gives kg/hr;</li>
 * <li>two words without "per" are a fraction when the second can be a denominator: {@code _kg_s} gives kg/s;</li>
 * <li>three words that end with kelvin are a fraction with a product below the line: {@code _W_m2_K}.</li>
 * </ul>
 * <p>
 * Everything else gives an empty text, also when the words can be read in two ways: {@code _kg_m_s} is a momentum or a
 * viscosity, {@code _N_m} is a torque or a surface tension. A name without a unit gets none, because the same name has
 * different units in different places: the {@code temperature} of a process definition is in kelvin, and that of a
 * stream report is often in degrees Celsius.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class FieldUnits {
  /** Display text for a dimensional quantity with no unambiguous unit. */
  public static final String NOT_STATED = "not stated";

  /** Word between numerator and denominator. */
  private static final String PER = "per";

  /** Units as they are written in a name, with the text to show. */
  private static final Map<String, String> UNITS = new HashMap<>();

  /** The same for words in other letter cases, with small letters. Units that differ only in case are not here. */
  private static final Map<String, String> UNITS_ANY_CASE = new HashMap<>();

  /** Compound units that are written as one word, with small letters. */
  private static final Map<String, String> JOINED = new HashMap<>();

  /** Units that are also ordinary words or symbols, so they count only together with another unit. */
  private static final Set<String> ONLY_IN_COMPOUND = words("t g L d day min minute hour second yr year");

  /** Units that can stand below the line without the word "per". */
  private static final Set<String> DENOMINATORS = words(
      "s sec min minute h hr hour d day yr year m m2 m3 Sm3 Nm3 L kg mol kmol ft ft3 bbl stb scf Mscf MMscf");

  /** Letters that name a phase or a time more often than a numerator, as in {@code volume_L_m3}. */
  private static final Set<String> NEVER_NUMERATOR = words("L d h hr s sec day min yr year");

  /** Words after the unit that say which value it is. */
  private static final Set<String> QUALIFIERS = words("max maximum avg average mean in out inlet outlet design");

  /** Words of quantities that need a unit. */
  private static final Set<String> QUANTITIES = words("temperature temperatures pressure pressures flow flowrate "
      + "massflow power duty density viscosity velocity length diameter");

  /** Words that make a quantity a plain number. */
  private static final Set<String> PLAIN_NUMBERS = words("relative ratio fraction frac margin factor number count "
      + "coefficient index percent pct error exponent utilization multiplier tolerance rank id normalized reduced class "
      + "cash byte");

  /** Words of numbers that a letter at the end of the name belongs to, as in {@code skin_factor_s}. */
  private static final Set<String> SYMBOLS = words(
      "ratio fraction frac factor number count coefficient index exponent");

  /** Words for a time. */
  private static final Set<String> TIMES = words("time duration delay period");

  /** Words for a force. */
  private static final Set<String> FORCES = words(
      "force forces load thrust tension weight compression resistance uplift preload buoyancy drag");

  /** Words for temperatures and temperature differences. */
  private static final Set<String> TEMPERATURES = words("t dt temp temperature temperatures dewpoint point subcooling "
      + "superheat superheating approach cooling heating");

  /** Words before MW that make it a molecular weight and not megawatt. */
  private static final Set<String> SUBSTANCES = words(
      "gas oil liquid vapor vapour mixture fluid component plus molecular");

  /** Units of energy and power, which can be per kelvin. */
  private static final Set<String> ENERGY_AND_POWER = words("J kJ MJ GJ W kW MW GW");

  static {
    String asWritten = "C K F bara barg bar mbar mbara Pa kPa MPa mPa GPa psi psia psig atm mm cm m km um nm ft inch m2 mm2 "
        + "cm2 ft2 in2 m3 cm3 rm3 Sm3 kSm3 MSm3 GSm3 Nm3 ft3 scf Mscf MMscf bbl stb L ug mg g kg t lb mol kmol s min "
        + "day year W kW MW mW GW hp J kJ MJ mJ GJ kWh MWh GWh Btu MMBtu N kN kVA MVA kVAr MVAr cP cSt rpm Hz dB deg ppm "
        + "ppmv ppmw ppb USD NOK MNOK";
    for (String unit : words(asWritten)) {
      UNITS.put(unit, unit);
    }
    // Other spellings of the same units. Hours are written as hr, as in the rest of NeqSim.
    String[][] spellings = {{"h", "hr"}, {"hr", "hr"}, {"hour", "hr"}, {"hours", "hr"}, {"sec", "s"}, {"second", "s"},
        {"seconds", "s"}, {"minute", "min"}, {"minutes", "min"}, {"days", "day"}, {"d", "day"}, {"years", "year"},
        {"yr", "year"}, {"tonne", "t"}, {"tonnes", "t"}, {"inches", "inch"}, {"microns", "um"}, {"percent", "%"},
        {"pct", "%"}, {"Nm", "N·m"}, {"kNm", "kN·m"}, {"Pas", "Pa·s"}, {"mPas", "mPa·s"}, {"Musd", "MUSD"}};
    for (String[] spelling : spellings) {
      UNITS.put(spelling[0], spelling[1]);
    }
    for (Map.Entry<String, String> entry : UNITS.entrySet()) {
      if (entry.getKey().length() > 1) {
        UNITS_ANY_CASE.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
      }
    }
    // MW and mW, Nm and nm, mm and MM (million) and similar pairs need the right letters.
    UNITS_ANY_CASE.keySet().removeAll(words("mw mj mpa nm mm cm um pas cp"));

    String[][] joined = {{"kghr", "kg/hr"}, {"kgh", "kg/hr"}, {"kgs", "kg/s"}, {"kgday", "kg/day"}, {"kgm3", "kg/m3"},
        {"kgmol", "kg/mol"}, {"gmol", "g/mol"}, {"kgkmol", "kg/kmol"}, {"m3hr", "m3/hr"}, {"m3h", "m3/hr"},
        {"m3s", "m3/s"}, {"m3day", "m3/day"}, {"mgl", "mg/L"}, {"moll", "mol/L"}, {"mmyr", "mm/year"}, {"mps", "m/s"},
        {"kjkg", "kJ/kg"}, {"kjmol", "kJ/mol"}, {"jmol", "J/mol"}, {"kjkgk", "kJ/(kg·K)"}, {"jkgk", "J/(kg·K)"},
        {"wmk", "W/(m·K)"}, {"wm2k", "W/(m2·K)"}, {"wpmk", "W/(m·K)"}, {"wpm2k", "W/(m2·K)"}, {"jmolk", "J/(mol·K)"},
        {"m2kpw", "m2·K/W"}, {"wcm2", "W/cm2"}, {"mjsm3", "MJ/Sm3"}, {"lpm", "L/min"}};
    for (String[] unit : joined) {
      JOINED.put(unit[0], unit[1]);
    }
  }

  /**
   * One word of a field name.
   *
   * @param text the word as it is written
   * @param unit unit to show, or null when the word is not a unit
   * @param joined true when the word is a whole compound unit
   * @param piece number of the piece of the name between two separators
   * @param wholePiece true when all words of the piece are units
   */
  private record Word(String text, String unit, boolean joined, int piece, boolean wholePiece) {
    /**
     * Checks for a word of a unit.
     *
     * @return true for a unit or "per"
     */
    boolean inUnit() {
      return unit != null || isPer();
    }

    /**
     * Checks for the word between numerator and denominator.
     *
     * @return true for "per"
     */
    boolean isPer() {
      return PER.equalsIgnoreCase(text);
    }
  }

  /**
   * Private constructor, because all methods are static.
   */
  private FieldUnits() {
  }

  /**
   * Reads the unit at the end of a field name.
   *
   * @param name field name
   * @return unit, or an empty text when the name does not say it plainly
   */
  public static String fromName(String name) {
    List<Word> words = split(name);
    // "pressure_bara_max" has its unit before the last word. "min" can also be minutes, so it is not taken away.
    while (words.size() > 2 && QUALIFIERS.contains(lower(words.get(words.size() - 1)))
        && words.get(words.size() - 2).unit() != null) {
      words.remove(words.size() - 1);
    }
    // The first word is the quantity, also in a name such as "K" or "m".
    int start = words.size();
    while (start > 1 && continuesUnit(words, start)) {
      start--;
    }
    List<Word> before = words.subList(0, start);
    List<Word> unit = new ArrayList<>(words.subList(start, words.size()));
    if (unit.isEmpty()) {
      return "";
    }
    Word last = unit.get(unit.size() - 1);
    if (last.joined()) {
      return unit.size() == 1 ? last.unit() : "";
    }
    if ("%".equals(last.unit())) {
      return percentage(words);
    }
    return unit.stream().anyMatch(Word::isPer) ? fractionWithPer(unit) : withoutPer(before, unit);
  }

  /**
   * Checks whether the word before a unit is a part of it. The W of {@code rhoW_kg_per_m3} is not, because the rest of
   * its piece is a name.
   *
   * @param words all words
   * @param start first word that is known to be in the unit, or the number of words
   * @return true when the word before it is in the unit too
   */
  private static boolean continuesUnit(List<Word> words, int start) {
    Word word = words.get(start - 1);
    return word.inUnit() && (start == words.size() || word.wholePiece() || word.piece() == words.get(start).piece());
  }

  /**
   * Checks whether a field is a quantity with a unit that its name does not say. It is used to tell the reader that the
   * unit is missing. An efficiency up to 1 is a fraction, and a higher one can only be a percentage.
   *
   * @param name field name
   * @param value value of the field
   * @return true when the reader has to be told
   */
  public static boolean lacksUnit(String name, double value) {
    List<Word> words = split(name);
    int size = words.size();
    // Two unit words at the end are a unit of the author, also when it is not clear how to write it.
    boolean stated = size > 2 && words.get(size - 1).inUnit() && words.get(size - 2).inUnit();
    if (stated || !fromName(name).isEmpty()) {
      return false;
    }
    boolean quantity = false;
    boolean efficiency = false;
    for (Word word : words) {
      if (PLAIN_NUMBERS.contains(lower(word))) {
        return false;
      }
      quantity |= QUANTITIES.contains(lower(word));
      efficiency |= "efficiency".equals(lower(word));
    }
    return efficiency ? Math.abs(value) > 1.0 : quantity;
  }

  /**
   * Divides a name into words and looks up each as a unit.
   *
   * @param name field name
   * @return words in their order
   */
  private static List<Word> split(String name) {
    List<Word> words = new ArrayList<>();
    int piece = 0;
    for (String text : name.split("[^A-Za-z0-9]+")) {
      if (!text.isEmpty()) {
        words.addAll(splitPiece(text, piece++, words));
      }
    }
    return words;
  }

  /**
   * Divides the part of a name between two separators.
   *
   * @param text letters and digits
   * @param piece number of the part
   * @param before words before it
   * @return words of the part
   */
  private static List<Word> splitPiece(String text, int piece, List<Word> before) {
    String unit = lookUpWithContext(text, before);
    String compound = JOINED.get(text.toLowerCase(Locale.ROOT));
    if (unit != null || compound != null) {
      return List.of(new Word(text, unit != null ? unit : compound, unit == null, piece, true));
    }
    // A capital after a small letter or digit starts a word, and so does "per" before a capital: kJperSm3, NPerM.
    String[] parts = text.split("(?<=[a-z0-9])(?=[A-Z])|(?<=.)(?<![Uu]p|[Ss]u)(?=[Pp]er[A-Z])");
    List<Word> found = new ArrayList<>();
    List<Word> context = new ArrayList<>(before);
    boolean whole = true;
    for (int i = 0; i < parts.length; i++) {
      String single = i == 0 ? lookUp(parts[i]) : lookUpInCamelCase(parts[i], context);
      String joined = i == 0 || single != null ? null : JOINED.get(parts[i].toLowerCase(Locale.ROOT));
      Word word = new Word(parts[i], single != null ? single : joined, joined != null, piece, false);
      found.add(word);
      context.add(word);
      whole &= word.inUnit();
    }
    // "Wpm2K" after a separator is a unit that is not known, and not something in kelvin. "outletTempK" is a name.
    boolean percentage = "%".equals(found.get(found.size() - 1).unit());
    boolean unknownUnit = !whole && !percentage && piece > 0 && !parts[0].matches("[A-Za-z][a-z]{4,}");
    List<Word> words = new ArrayList<>();
    for (Word word : found) {
      words.add(new Word(word.text(), unknownUnit ? null : word.unit(), word.joined(), piece, whole));
    }
    return words;
  }

  /**
   * Finds a unit whose letters have another meaning without the words before it: {@code temperature_c},
   * {@code diameter_in} and {@code velocity_ms}.
   *
   * @param word word of a name
   * @param before words before it
   * @return unit to show, or null
   */
  private static String lookUpWithContext(String word, List<Word> before) {
    Set<String> context = context(before);
    if (("c".equals(word) || "k".equals(word)) && context.stream().anyMatch(TEMPERATURES::contains)) {
      return word.toUpperCase(Locale.ROOT);
    }
    if ("in".equals(word) && (context.contains("diameter") || context.contains("bore"))) {
      return "inch";
    }
    if ("ms".equalsIgnoreCase(word)) {
      return context.contains("velocity") || context.contains("speed") ? "m/s" : "ms".equals(word) ? word : null;
    }
    return lookUp(word);
  }

  /**
   * Finds a unit that is written with its own letters, or in another case where that is not another unit.
   *
   * @param word word of a name
   * @return unit to show, or null
   */
  private static String lookUp(String word) {
    String unit = UNITS.get(word);
    return unit != null ? unit : UNITS_ANY_CASE.get(word.toLowerCase(Locale.ROOT));
  }

  /**
   * Finds a unit in a name such as {@code pipeLengthM} or {@code flowM3PerS}, where the first letter is a capital.
   *
   * @param word word of a name
   * @param before words before it
   * @return unit to show, or null
   */
  private static String lookUpInCamelCase(String word, List<Word> before) {
    String unit = lookUpWithContext(word, before);
    if (unit != null || word.length() == 1 && !"MSHG".contains(word)) {
      return unit;
    }
    return UNITS.get(Character.toLowerCase(word.charAt(0)) + word.substring(1));
  }

  /**
   * Writes a percentage with its basis, when the name has one.
   *
   * @param words all words, the last one is the percentage
   * @return the unit
   */
  private static String percentage(List<Word> words) {
    String basis = lower(words.get(words.size() - 2));
    if ("mole".equals(basis)) {
      return "mol%";
    }
    return words("mol vol wt").contains(basis) ? basis + "%" : "%";
  }

  /**
   * Writes a unit with the word "per". All units after the first "per" are below the line.
   *
   * @param unit words of the unit
   * @return the unit, empty when it does not have one unit above the line
   */
  private static String fractionWithPer(List<Word> unit) {
    removeSymbols(unit);
    List<String> numerator = new ArrayList<>();
    List<String> denominator = new ArrayList<>();
    boolean below = false;
    for (Word word : unit) {
      if (word.isPer()) {
        below = true;
      } else {
        (below ? denominator : numerator).add(word.unit());
      }
    }
    return numerator.size() == 1 && !denominator.isEmpty() ? fraction(numerator.get(0), denominator) : "";
  }

  /**
   * Removes the first words when they name a phase or a lowest value, as in {@code volume_L_m3} and
   * {@code coefficientMinWPerM2K}.
   *
   * @param unit words of the unit, changed by this method
   */
  private static void removeSymbols(List<Word> unit) {
    while (unit.size() > 1 && !unit.get(1).isPer()
        && (NEVER_NUMERATOR.contains(unit.get(0).text()) || "min".equals(unit.get(0).unit()))) {
      unit.remove(0);
    }
  }

  /**
   * Writes a unit that has no "per" in the name.
   *
   * @param before words before the unit
   * @param unit words that are units
   * @return the unit, empty when the words can be read in more than one way
   */
  private static String withoutPer(List<Word> before, List<Word> unit) {
    removeSymbols(unit);
    Word first = unit.get(0);
    Word last = unit.get(unit.size() - 1);
    if (unit.size() == 1) {
      return single(before, first);
    }
    if (unit.size() == 2 && first.unit().endsWith("Pa") && "s".equals(last.unit())
        && context(before).contains("viscosity")) {
      return first.unit() + "·s";
    }
    boolean perKelvin = "K".equals(last.unit()) && ENERGY_AND_POWER.contains(first.unit());
    if (unit.size() == 3) {
      return perKelvin && isDenominator(unit.get(1)) ? fraction(first.unit(), List.of(unit.get(1).unit(), last.unit()))
          : "";
    }
    return unit.size() == 2 && (perKelvin || isDenominator(last)) && !canBeProduct(first, last)
        ? fraction(first.unit(), List.of(last.unit()))
        : "";
  }

  /**
   * Checks for two units that can be multiplied as well as divided, so that the name does not say which.
   *
   * @param first first unit
   * @param last second unit
   * @return true for force and length, pressure and time, power and time, and a temperature with "min"
   */
  private static boolean canBeProduct(Word first, Word last) {
    String unit = first.unit();
    boolean time = Arrays.asList("s", "min", "hr").contains(last.unit());
    return unit.endsWith("N") && "m".equals(last.unit()) || (unit.endsWith("Pa") || unit.startsWith("bar")) && time
        || unit.endsWith("W") && time || isTemperature(first) && "min".equals(last.unit());
  }

  /**
   * Checks a unit of one word against the words before it, because short units are also common symbols.
   *
   * @param before words before the unit
   * @param word word of the unit
   * @return the unit, empty when the word has another meaning here
   */
  private static String single(List<Word> before, Word word) {
    Set<String> context = context(before);
    String unit = word.unit();
    if (ONLY_IN_COMPOUND.contains(word.text()) || ONLY_IN_COMPOUND.contains(lower(word))) {
      return "";
    }
    if ("MW".equals(unit) && SUBSTANCES.contains(lower(before.get(before.size() - 1)))) {
      return "";
    }
    boolean temperature = context.stream().anyMatch(TEMPERATURES::contains);
    if (isTemperature(word)) {
      // "sodiumChloride40C" and "velocity_K" are not temperatures. "inlet_C" is.
      boolean plain = word.wholePiece() && !"F".equals(unit) && context.stream().noneMatch(QUANTITIES::contains)
          && context.stream().noneMatch(SYMBOLS::contains);
      return temperature || plain ? unit : "";
    }
    boolean letter = word.text().length() == 1;
    boolean symbol = letter && context.stream().anyMatch(SYMBOLS::contains);
    // "phaseS" and "stateH" are not times, "fetkovichN" is an exponent and "poreRadiusNm" is in nanometre.
    boolean noTime = letter && "SH".contains(word.text()) && context.stream().noneMatch(TIMES::contains);
    boolean noForce = "N".equals(unit) && context.stream().noneMatch(FORCES::contains);
    boolean noTorque = "N·m".equals(unit) && !context.contains("torque") && !context.contains("moment");
    if (symbol || noTime || noForce || noTorque) {
      return "";
    }
    return unit;
  }

  /**
   * Writes a fraction.
   *
   * @param numerator unit above the line
   * @param denominator units below the line
   * @return text such as kg/s or W/(m2·K)
   */
  private static String fraction(String numerator, List<String> denominator) {
    return numerator + "/" + (denominator.size() == 1 ? denominator.get(0) : "(" + String.join("·", denominator) + ")");
  }

  /**
   * Checks for a unit that can be below the line.
   *
   * @param word word of a unit
   * @return true when it can
   */
  private static boolean isDenominator(Word word) {
    return DENOMINATORS.contains(word.unit());
  }

  /**
   * Checks for a temperature unit.
   *
   * @param word word of a unit
   * @return true for degrees Celsius, kelvin and degrees Fahrenheit
   */
  private static boolean isTemperature(Word word) {
    return Arrays.asList("C", "K", "F").contains(word.unit());
  }

  /**
   * Collects words with small letters.
   *
   * @param words words of a name
   * @return texts of the words
   */
  private static Set<String> context(List<Word> words) {
    Set<String> texts = new HashSet<>();
    for (Word word : words) {
      texts.add(lower(word));
    }
    return texts;
  }

  /**
   * Gives a word with small letters.
   *
   * @param word word of a name
   * @return text with small letters
   */
  private static String lower(Word word) {
    return word.text().toLowerCase(Locale.ROOT);
  }

  /**
   * Makes a set of words.
   *
   * @param text words with a space between them
   * @return set of words
   */
  private static Set<String> words(String text) {
    return new HashSet<>(Arrays.asList(text.split(" ")));
  }
}
