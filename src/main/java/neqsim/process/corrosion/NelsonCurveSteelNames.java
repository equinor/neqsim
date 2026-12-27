package neqsim.process.corrosion;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Finds the API 941 Nelson curve that belongs to a steel name from a material register.
 *
 * <p>
 * The same steel has many names, for example 2.25Cr-1Mo, 2 1/4Cr-1Mo, P22, F22, Grade 22 and 10CrMo9-10. The name is
 * first written in one way (upper case, decimal point, no fractions) and then compared with one pattern for each curve.
 * </p>
 *
 * <p>
 * The patterns are tried from the lowest curve to the highest. A name with more than one steel, such as "carbon steel
 * clad with 316L", therefore gets the curve of the weakest steel. This is the safe choice, because hydrogen goes
 * through a cladding and reaches the steel behind it.
 * </p>
 *
 * <p>
 * A name without a known steel gives no curve. It is never read as carbon steel or as a similar steel.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
final class NelsonCurveSteelNames {
  /** Start of a product form letter group, such as P in P22, that is not part of a longer word. */
  private static final String WORD_START = "(?<![A-Z0-9])";

  /** Carbon and carbon-manganese steel: common names, API 5L and ISO 3183, ASTM and EN grades. */
  private static final String CARBON_STEEL = "CARBON[ _-]?STEEL|MILD[ _-]STEEL|" + WORD_START
      + "(?:C[ -]STEEL|(?:LT)?CS|C-?MN)(?![A-Z0-9])" + "|" + WORD_START + "5L(?!C)" + "|" + WORD_START
      + "X(?:42|46|52|56|60|65|70|80|90|100|120)[MNOQRS]*(?![A-Z0-9])" + "|" + WORD_START
      + "L(?:245|290|320|360|390|415|450|485|555)(?!\\d)" + "|" + WORD_START
      + "S?A[ -]?(?:36|53|105|106|179|192|210|216|283|285|299|515|516|537)(?!\\d)" + "|" + WORD_START
      + "(?:WP[BC]|WC[ABC]|LC[BC]|LF2)(?![A-Z0-9])" + "|" + WORD_START
      + "S?A[ -]?333[ -]*(?:GR(?:ADE)?[. ]*)?[16](?!\\d)" + "|" + WORD_START
      + "[SP](?:235|245|265|275|295|355|420|460)(?!\\d)";

  /** Carbon steel with 0.5 % molybdenum and no chromium. A grade number 1 counts only together with its standard. */
  private static final String C_0_5MO = "(?<![A-Z0-9.])C(?:ARBON)?[ _/-]*(?:0?\\.5 ?)?MO(?![A-Z0-9])|^0?\\.5 ?MO"
      + "|16 ?MO ?3(?!\\d)|335[ -]*P1(?!\\d)|182[ -]*F1(?!\\d)|209[ -]*T1(?!\\d)|" + WORD_START + "S?A[ -]?204(?!\\d)|"
      + WORD_START + "WC1(?!\\d)";

  /** Steel with 1 % chromium and 0.5 % molybdenum. */
  private static final String CR1_0_5MO = chromiumMolybdenum("1(?:\\.0)?", "0?\\.5") + "|" + gradeNumber("12")
      + "|K11562|K11757|13 ?CRMO ?4-?[45]";

  /** Steel with 1.25 % chromium and 0.5 % molybdenum. */
  private static final String CR1_25_0_5MO = chromiumMolybdenum("1\\.25", "0?\\.5") + "|" + gradeNumber("11") + "|"
      + WORD_START + "WC6(?!\\d)|K11597|K11789|13 ?CRMOSI ?5-?5";

  /** Steel with 2.25 % chromium and 1 % molybdenum, also with vanadium, which has a higher limit than this curve. */
  private static final String CR2_25_1MO = chromiumMolybdenum("2\\.25", "1(?:\\.0)?") + "|" + gradeNumber("22") + "|"
      + WORD_START + "WC9(?!\\d)|K21590|1[01] ?CRMO ?9-?10";

  /**
   * Austenitic stainless steel of the 300 series. A number after the letter A is an ASTM standard and not a steel.
   */
  private static final String AUSTENITIC = "(?<!FERRITIC[ /_-])AUSTENITIC(?![ /_-]*FERRITIC)"
      + "|(?<![0-9.])(?<!A)(?<!A[ -])(?:304|316|321|347)(?!\\d)" + "|" + WORD_START
      + "S(?:304|316|321|347)\\d\\d(?!\\d)" + "|1\\.(?:4301|4306|4307|4401|4404|4435|4541|4550|4571)(?!\\d)";

  /** Pattern of each material type of {@link NelsonCurveAssessment}, from the lowest curve to the highest. */
  private static final Map<String, Pattern> PATTERNS = createPatterns();

  /** A decimal written with underscore or comma in a chromium or molybdenum content, such as 2_25Cr. */
  private static final Pattern DECIMAL = Pattern.compile("(?<!\\d)(\\d)[_,](\\d{1,2})(?= ?(?:CR|MO))");

  /** A whole number and a quarter, such as 2 1/4 or 2-1/4. */
  private static final Pattern AND_A_QUARTER = Pattern.compile("(?<!\\d)(\\d)[ -]*1/4");

  /** One half that is not the end of a longer number. */
  private static final Pattern ONE_HALF = Pattern.compile("(?<!\\d)1/2");

  /** Grade numbers of titanium, which are other alloys than the steels with the same number. */
  private static final Pattern TITANIUM_GRADE = Pattern.compile("GR(?:ADE)?[. ]*\\d+");

  /**
   * Prevents construction of a utility class.
   */
  private NelsonCurveSteelNames() {
  }

  /**
   * Finds the material type with the lowest curve among the steels in a name.
   *
   * @param name steel name, grade or material type identifier, or null
   * @return material type identifier of {@link NelsonCurveAssessment}, or null when no steel with a curve is found
   */
  static String findMaterialType(String name) {
    if (name == null) {
      return null;
    }
    String text = normalize(name);
    for (Map.Entry<String, Pattern> entry : PATTERNS.entrySet()) {
      if (entry.getValue().matcher(text).find()) {
        return entry.getKey();
      }
    }
    return null;
  }

  /**
   * Writes a steel name in upper case with decimal points, so that 2 1/4Cr, 2_25cr and 2,25Cr all become 2.25CR.
   *
   * @param name steel name
   * @return name in the form that the patterns use
   */
  private static String normalize(String name) {
    String text = name.trim().toUpperCase(Locale.ROOT).replace("\u00BC", " 1/4").replace("\u00BD", " 1/2");
    text = AND_A_QUARTER.matcher(text).replaceAll("$1.25");
    text = ONE_HALF.matcher(text).replaceAll("0.5");
    text = DECIMAL.matcher(text).replaceAll("$1.$2");
    return text.contains("TITANIUM") ? TITANIUM_GRADE.matcher(text).replaceAll("") : text;
  }

  /**
   * Makes the pattern of a chromium-molybdenum steel. The molybdenum content can be left out, but another content than
   * the given one is another steel. Chromium followed by a number for another element, as in 1Cr18Ni9, is refused too.
   *
   * @param chromium pattern of the chromium content in percent
   * @param molybdenum pattern of the molybdenum content in percent
   * @return regular expression
   */
  private static String chromiumMolybdenum(String chromium, String molybdenum) {
    return "(?<![0-9.])" + chromium + " ?CR(?:[ _/-]*" + molybdenum + " ?MO|(?![ _/-]*[0-9.]))";
  }

  /**
   * Makes the pattern of an ASTM grade number with its product form (P22, F22, T22, WP22), with the word grade, or
   * after the plate standard A387.
   *
   * @param number grade number
   * @return regular expression
   */
  private static String gradeNumber(String number) {
    return "(?:" + WORD_START + "(?:WP|FP|[PFT])[ -]?|" + WORD_START + "GR(?:ADE)?[. -]*|387[ -]+)" + number
        + "(?!\\d)";
  }

  /**
   * Lists the patterns from the lowest curve to the highest.
   *
   * @return pattern by material type identifier
   */
  private static Map<String, Pattern> createPatterns() {
    Map<String, Pattern> patterns = new LinkedHashMap<String, Pattern>();
    patterns.put("carbon_steel", Pattern.compile(CARBON_STEEL));
    patterns.put("c_0_5mo", Pattern.compile(C_0_5MO));
    patterns.put("1cr_0_5mo", Pattern.compile(CR1_0_5MO));
    patterns.put("1_25cr_0_5mo", Pattern.compile(CR1_25_0_5MO));
    patterns.put("2_25cr_1mo", Pattern.compile(CR2_25_1MO));
    patterns.put("austenitic_ss", Pattern.compile("AUSTENITIC_SS|" + AUSTENITIC));
    return Collections.unmodifiableMap(patterns);
  }
}
