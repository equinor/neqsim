package neqsim.process.corrosion;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Alloy families and their limits in sour service, shared by the corrosion classes.
 *
 * <p>
 * The limits for duplex steels are for the solution annealed and rapidly cooled condition up to 232 C. They are from
 * the data sheets of Alleima for SAF 2205 (1.5 psi, 0.1 bar) and SAF 2507 (3 psi, 0.20 bar), which refer to NACE MR0175
 * / ISO 15156. Cold worked SAF 2205 has a lower limit, 0.02 bar. The limit for 13Cr is the one NeqSim has used before.
 * Check the final selection against the tables of ISO 15156-3.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class SourServiceLimits {
  /** Lowest H2S partial pressure of sour service in bar: 0.3 kPa or 0.05 psi (NACE MR0175 / ISO 15156). */
  public static final double SOUR_SERVICE_H2S_BAR = 0.003;

  /** Highest temperature for duplex steels in sour service in C. */
  public static final double DUPLEX_MAX_TEMPERATURE_C = 232.0;

  /** 6Mo as a grade name, and not as the end of 16Mo3 or of a content such as 0.6Mo. */
  private static final Pattern GRADE_6MO = Pattern.compile("(?<![0-9.])6MO");

  /** Alloy family of a material. */
  public enum AlloyFamily {
    /** Carbon and low alloy steel, and everything that is not recognised. */
    CARBON_STEEL(Double.NaN),
    /** Martensitic steel with 13 % chromium. */
    MARTENSITIC_13CR(0.1),
    /** Low carbon 13 % chromium steel with nickel and molybdenum. */
    SUPER_13CR(0.1),
    /** Duplex steel with 22 % chromium. */
    DUPLEX(0.1),
    /** Duplex steel with 25 % chromium. */
    SUPER_DUPLEX(0.2),
    /** Austenitic stainless steel. No limit is available here. */
    AUSTENITIC(Double.NaN),
    /** Austenitic stainless steel with 6 % molybdenum, such as 254 SMO. No limit is available here. */
    SUPER_AUSTENITIC_6MO(Double.NaN),
    /** Austenitic steel 904L, between 316L and 6Mo. No limit is available here. */
    ALLOY_904L(Double.NaN),
    /** Alloy 825 and other iron-nickel-chromium alloys, with less nickel and molybdenum than alloy 625. */
    ALLOY_825(Double.POSITIVE_INFINITY),
    /** Nickel alloy, such as 625 and C-276. */
    NICKEL_ALLOY(Double.POSITIVE_INFINITY),
    /** Titanium. No limit is available here. */
    TITANIUM(Double.NaN);

    /** Highest H2S partial pressure in bar, NaN when it is not available here. */
    private final double maxH2SBar;

    /**
     * Creates a family.
     *
     * @param maxH2SBar highest H2S partial pressure in bar, NaN when it is not available
     */
    AlloyFamily(double maxH2SBar) {
      this.maxH2SBar = maxH2SBar;
    }

    /**
     * Gets the highest H2S partial pressure.
     *
     * @return limit in bar, infinite for nickel alloys, NaN when no limit is available here
     */
    public double getMaxH2SPartialPressureBar() {
      return maxH2SBar;
    }

    /**
     * Tells whether this is a corrosion resistant alloy. HIC, SOHIC and heat treatment after welding are questions for
     * carbon steel only.
     *
     * @return true for all families except carbon steel
     */
    public boolean isCorrosionResistant() {
      return this != CARBON_STEEL;
    }
  }

  /** Utility class. */
  private SourServiceLimits() {
  }

  /**
   * Finds the alloy family from a name or a UNS number.
   *
   * @param grade material name, for example "22Cr duplex", "SAF 2507" or "S31803"
   * @return alloy family, carbon steel when the name is not recognised
   */
  public static AlloyFamily familyOf(String grade) {
    String name = grade == null ? "" : grade.toUpperCase(Locale.ROOT).replaceAll("[\\s_-]", "");
    // The most specific names first: "25Cr super duplex" is also "duplex", and "super 13Cr" is also "13Cr".
    if (containsAny(name, "SUPERDUPLEX", "HYPERDUPLEX", "SDSS", "2507", "S32750", "S32760", "S32550", "ZERON100")
        || name.startsWith("25CR") && !name.contains("MO") || name.contains("SUPER25CR")) {
      return AlloyFamily.SUPER_DUPLEX;
    }
    if (containsAny(name, "SUPER13CR", "S13CR", "SUPERMARTENSITIC", "S41426", "S41425", "13CR5NI", "13CR6NI")) {
      return AlloyFamily.SUPER_13CR;
    }
    if (containsAny(name, "DUPLEX", "22CR", "2205", "S31803", "S32205")) {
      return AlloyFamily.DUPLEX;
    }
    if (containsAny(name, "254SMO", "S31254", "N08367", "N08926", "AL6XN", "SUPERAUSTENITIC")
        || GRADE_6MO.matcher(name).find()) {
      return AlloyFamily.SUPER_AUSTENITIC_6MO;
    }
    if (containsAny(name, "904L", "N08904")) {
      return AlloyFamily.ALLOY_904L;
    }
    if (containsAny(name, "TITANIUM", "TIGR") || name.matches("R5[0-9]{4}")) {
      return AlloyFamily.TITANIUM;
    }
    if (containsAny(name, "825", "INCOLOY")) {
      return AlloyFamily.ALLOY_825;
    }
    if (containsAny(name, "625", "C276", "C22", "INCONEL", "HASTELLOY", "NICKEL", "N06", "N10276")) {
      return AlloyFamily.NICKEL_ALLOY;
    }
    if (containsAny(name, "316", "304", "321", "347", "AUSTENITIC")) {
      return AlloyFamily.AUSTENITIC;
    }
    if (name.contains("13CR") && !name.contains("13CRMO") || name.contains("S41000")) {
      return AlloyFamily.MARTENSITIC_13CR;
    }
    return AlloyFamily.CARBON_STEEL;
  }

  /**
   * Tells whether a name is known as a carbon or low alloy steel. {@link #familyOf(String)} also returns carbon steel
   * for a name it does not know, so a check that must not guess asks here.
   *
   * @param grade material name
   * @return true for a known carbon or low alloy steel, false for an alloy and for an unknown name
   */
  static boolean isKnownCarbonOrLowAlloySteel(String grade) {
    if (grade == null || familyOf(grade).isCorrosionResistant()) {
      return false;
    }
    String upper = grade.toUpperCase(Locale.ROOT).trim();
    String name = upper.replaceAll("[\\s_-]", "");
    if (name.contains("STAINLESS")) {
      return false;
    }
    return containsAny(name, "CARBON", "LOWALLOY", "CMN", "CRMO", "16MO3", "API5L", "A105", "A106", "A216", "A333",
        "A350", "A352", "A516", "S235", "S275", "S355") || upper.equals("CS") || upper.startsWith("CS ")
        || upper.matches(".*\\b(1\\.25|2\\.25)CR.*") || upper.matches(".*\\bX(42|52|60|65|70|80)\\b.*");
  }

  /**
   * Tells whether a text has one of several parts.
   *
   * @param text text to search
   * @param parts parts to look for
   * @return true when one of the parts is found
   */
  private static boolean containsAny(String text, String... parts) {
    for (String part : parts) {
      if (text.contains(part)) {
        return true;
      }
    }
    return false;
  }
}
