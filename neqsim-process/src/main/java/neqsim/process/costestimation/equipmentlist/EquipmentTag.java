package neqsim.process.costestimation.equipmentlist;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;

/**
 * A plant equipment tag in the system - type code - sequence style of NORSOK Z-DP-002 and of operator tag registers,
 * for example {@code 20-VA001}, {@code 23KA001A}, {@code 23-KA01A} or {@code 27-HX01B}.
 *
 * <p>
 * A tag has a two-digit system number, a one- or two-letter equipment type code, a sequence number and an optional
 * letter suffix for parallel units. Registers write the same tag in different ways (with or without a hyphen, with two
 * or three digits in the sequence), so tags are compared on a canonical key: system, type code, the sequence as a
 * number and the suffix ({@code 23-KA01A} and {@code 23KA001A} have the same key {@code 23|KA|1|A}).
 * </p>
 *
 * <p>
 * The type code also gives the equipment category, which is used to check that a tag found in a unit name belongs to
 * that unit (a cooler named "23-KA001 aftercooler" must not take the compressor tag). The code letters follow the
 * NORSOK Z-DP-002 equipment codes as used in operator tag registers: V vessels (VA separator, VG scrubber, VD drum, VB
 * contactor, VE column), K compressors (KA centrifugal, KB reciprocating, KC screw; KE/KF fans and blowers), P pumps, H
 * heat exchangers (HA shell and tube, HB plate, HC air cooled, HJ compact), F heaters (FE electric, FG boilers), T
 * tanks and C, X mechanical packages.
 * </p>
 *
 * @author esol
 * @version 1.0
 */
public final class EquipmentTag implements java.io.Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Tag pattern: two-digit system, optional separator, one or two letters, optional separator, two to four digits, and
   * an optional suffix of one or two letters. The tag must stand alone (not part of a longer word or number).
   */
  private static final Pattern TAG = Pattern
      .compile("(?<![A-Za-z0-9])(\\d{2})[- ]?([A-Z]{1,2})[- ]?(\\d{2,4})([A-Z]{0,2})(?![A-Za-z0-9])");

  /**
   * Type-first tag pattern of older registers, for example {@code VA20001}, {@code HA-21-009A} or, with an installation
   * prefix, {@code C-VA-20-007}: two letters, two-digit system and three-digit sequence.
   */
  private static final Pattern TYPE_FIRST = Pattern
      .compile("(?<![A-Za-z0-9])(?:[A-Z][- ])?([A-Z]{2})[- ]?(\\d{2})[- ]?(\\d{3})([A-Z]{0,2})(?![A-Za-z0-9])");

  /** Grouped parallel-unit suffixes after a tag, for example "/B" in 20-VA01A/B or "_A/B/C" in 20-PA01_A/B/C. */
  private static final Pattern GROUP = Pattern.compile("^[-_]?([A-Z])?((?:/[A-Z])+)(?![A-Za-z0-9])");

  private final String text;
  private final String system;
  private final String typeCode;
  private final int sequence;
  private final String suffix;

  /**
   * Creates a tag from its parts.
   *
   * @param text tag as written in the source
   * @param system two-digit system number
   * @param typeCode equipment type code, for example VA
   * @param sequence sequence number
   * @param suffix parallel-unit suffix, may be empty
   */
  private EquipmentTag(String text, String system, String typeCode, int sequence, String suffix) {
    this.text = text;
    this.system = system;
    this.typeCode = typeCode;
    this.sequence = sequence;
    this.suffix = suffix;
  }

  /**
   * Finds the first plant tag in a text, for example the tag part of the unit name "20-VA001 1st stage separator".
   *
   * @param text text to search, may be null
   * @return the tag, or null when the text contains no tag
   */
  public static EquipmentTag find(String text) {
    if (text == null) {
      return null;
    }
    String upper = text.toUpperCase(Locale.ROOT);
    Matcher m = TAG.matcher(upper);
    Matcher t = TYPE_FIRST.matcher(upper);
    boolean systemFirst = m.find();
    boolean typeFirst = t.find();
    if (systemFirst && (!typeFirst || m.start() <= t.start())) {
      return new EquipmentTag(text.substring(m.start(), m.end()), m.group(1), m.group(2), Integer.parseInt(m.group(3)),
          m.group(4));
    }
    if (typeFirst) {
      return new EquipmentTag(text.substring(t.start(), t.end()), t.group(2), t.group(1), Integer.parseInt(t.group(3)),
          t.group(4));
    }
    return null;
  }

  /**
   * Finds the first tag in a text and expands grouped parallel-unit suffixes: {@code 20-VA01A/B} gives 20-VA01A and
   * 20-VA01B, {@code 20-PA01_A/B/C} gives A, B and C, and two single letters such as {@code 20-HB05A/D} are read as the
   * inclusive range A to D (simulator models name one block for all parallel units this way).
   *
   * @param text text to search, may be null
   * @return tags, empty when the text contains no tag
   */
  public static java.util.List<EquipmentTag> expand(String text) {
    java.util.List<EquipmentTag> out = new java.util.ArrayList<EquipmentTag>();
    EquipmentTag first = find(text);
    if (first == null) {
      return out;
    }
    int end = text.toUpperCase(Locale.ROOT).indexOf(first.text.toUpperCase(Locale.ROOT)) + first.text.length();
    Matcher g = GROUP.matcher(text.substring(end).toUpperCase(Locale.ROOT));
    if (!g.find() || (first.suffix.length() > 1)) {
      out.add(first);
      return out;
    }
    java.util.List<Character> letters = new java.util.ArrayList<Character>();
    if (!first.suffix.isEmpty()) {
      letters.add(first.suffix.charAt(0));
    } else if (g.group(1) != null) {
      letters.add(g.group(1).charAt(0));
    }
    for (String part : g.group(2).substring(1).split("/")) {
      letters.add(part.charAt(0));
    }
    if (letters.size() == 2 && letters.get(1) > letters.get(0) + 1) {
      char last = letters.get(1);
      letters.remove(1);
      for (char c = (char) (letters.get(0) + 1); c <= last; c++) {
        letters.add(c);
      }
    }
    String base = first.text.substring(0, first.text.length() - first.suffix.length());
    for (Character c : letters) {
      out.add(new EquipmentTag(base + c, first.system, first.typeCode, first.sequence, String.valueOf(c)));
    }
    return out;
  }

  /**
   * Returns the tag text found in a text including grouped parallel-unit suffixes, for example "20-VA01A/B" in
   * "20-VA01A/B inlet separators".
   *
   * @param text text to search, may be null
   * @return tag text, or null when the text contains no tag
   */
  public static String findGroupText(String text) {
    EquipmentTag first = find(text);
    if (first == null) {
      return null;
    }
    int start = text.toUpperCase(Locale.ROOT).indexOf(first.text.toUpperCase(Locale.ROOT));
    int end = start + first.text.length();
    Matcher g = GROUP.matcher(text.substring(end).toUpperCase(Locale.ROOT));
    return g.find() && first.suffix.length() <= 1 ? text.substring(start, end + g.end()) : first.text;
  }

  /**
   * Parses a text that is a tag (allowing surrounding blanks only).
   *
   * @param text text, may be null
   * @return the tag, or null when the text is not a tag
   */
  public static EquipmentTag parse(String text) {
    if (text == null) {
      return null;
    }
    String trimmed = text.trim();
    EquipmentTag tag = find(trimmed);
    return tag != null && tag.text.length() == trimmed.length() ? tag : null;
  }

  /**
   * Returns the canonical key of a tag text, or the upper-case text without blanks and hyphens when it is not a tag.
   *
   * @param text tag text
   * @return comparison key
   */
  public static String key(String text) {
    EquipmentTag tag = parse(text);
    if (tag != null) {
      return tag.getKey();
    }
    return text == null ? "" : text.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "");
  }

  /**
   * Returns the category implied by an equipment type code.
   *
   * @param typeCode type code, for example VG or KA
   * @return category, {@link Category#EXCLUDED} for codes that are not process equipment (instruments, electrical,
   * fans, structures)
   */
  public static Category categoryOf(String typeCode) {
    if (typeCode == null || typeCode.isEmpty()) {
      return Category.EXCLUDED;
    }
    String c = typeCode.toUpperCase(Locale.ROOT);
    if (c.equals("VB") || c.equals("VC") || c.equals("VE")) {
      return Category.COLUMN;
    }
    switch (c.charAt(0)) {
    case 'V':
      return c.equals("VV") ? Category.PACKAGE : Category.VESSEL;
    case 'K':
      return c.equals("KE") || c.equals("KF") ? Category.EXCLUDED
          : c.equals("KT") ? Category.EXPANDER : Category.COMPRESSOR;
    case 'P':
      return Category.PUMP;
    case 'H':
      return c.equals("HV") ? Category.EXCLUDED : c.equals("HC") ? Category.AIR_COOLER : Category.HEAT_EXCHANGER;
    case 'F':
      return c.equals("FE") || c.equals("FG") || c.equals("FA") || c.equals("FH") ? Category.FIRED_HEATER
          : Category.PACKAGE;
    case 'T':
      return Category.TANK;
    case 'C':
    case 'X':
      return Category.PACKAGE;
    default:
      return Category.EXCLUDED;
    }
  }

  /**
   * Returns whether a unit of a category may carry this tag. Heaters and coolers may carry H or F tags; a vessel tag on
   * a column (or the reverse) is accepted because registers code contactors both ways.
   *
   * @param category category of the unit
   * @return true when the tag type is consistent with the category
   */
  public boolean isConsistentWith(Category category) {
    Category implied = getCategory();
    if (implied == category) {
      return true;
    }
    boolean heat = category == Category.HEAT_EXCHANGER || category == Category.AIR_COOLER
        || category == Category.FIRED_HEATER;
    boolean impliedHeat = implied == Category.HEAT_EXCHANGER || implied == Category.AIR_COOLER
        || implied == Category.FIRED_HEATER;
    if (heat && impliedHeat) {
      return true;
    }
    boolean vessel = category == Category.VESSEL || category == Category.COLUMN || category == Category.TANK;
    boolean impliedVessel = implied == Category.VESSEL || implied == Category.COLUMN || implied == Category.TANK;
    return vessel && impliedVessel;
  }

  /**
   * Returns the tag as written in the source.
   *
   * @return tag text
   */
  public String getText() {
    return text;
  }

  /**
   * Returns the two-digit system number.
   *
   * @return system number, for example 23
   */
  public String getSystem() {
    return system;
  }

  /**
   * Returns the equipment type code.
   *
   * @return type code, for example KA
   */
  public String getTypeCode() {
    return typeCode;
  }

  /**
   * Returns the sequence number.
   *
   * @return sequence number
   */
  public int getSequence() {
    return sequence;
  }

  /**
   * Returns the parallel-unit suffix.
   *
   * @return suffix, empty when none
   */
  public String getSuffix() {
    return suffix;
  }

  /**
   * Returns the category implied by the type code.
   *
   * @return category
   */
  public Category getCategory() {
    return categoryOf(typeCode);
  }

  /**
   * Returns the canonical comparison key {@code system|type|sequence|suffix}.
   *
   * @return key
   */
  public String getKey() {
    return system + "|" + typeCode + "|" + sequence + "|" + suffix;
  }

  /**
   * Returns the key without the parallel-unit suffix, used to match a modelled train ("23-KA001") to the registered
   * parallel units ("23-KA001A", "23-KA001B").
   *
   * @return key without suffix
   */
  public String getBaseKey() {
    return system + "|" + typeCode + "|" + sequence + "|";
  }

  /** {@inheritDoc} */
  @Override
  public String toString() {
    return text;
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object other) {
    return other instanceof EquipmentTag && ((EquipmentTag) other).getKey().equals(getKey());
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode() {
    return getKey().hashCode();
  }
}
