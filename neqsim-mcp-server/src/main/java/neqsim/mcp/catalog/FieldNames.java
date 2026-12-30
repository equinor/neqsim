package neqsim.mcp.catalog;

import java.util.Collection;
import java.util.Locale;

/**
 * Finds the field that a caller probably meant when an input holds an unknown field name.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class FieldNames {
  /** Most typing errors in a name that is still seen as the same word. */
  private static final int MAX_TYPING_ERRORS = 2;

  /** Shortest name that is compared with the end of a longer name, such as {@code efficiency}. */
  private static final int MIN_ENDING_LENGTH = 5;

  /**
   * Utility class.
   */
  private FieldNames() {
  }

  /**
   * Finds the known field that was probably meant.
   *
   * <p>
   * First choice is the same name in other letter case, then a name where one starts with the other, such as
   * {@code maximum} and {@code max}, then a name with at most two typing errors, then the same quantity in another
   * unit, such as {@code interval_hours} for {@code interval_hr}, and last a longer name with the same ending, such as
   * {@code boilerEfficiency} for {@code efficiency}. A tier with multiple equally plausible names returns no
   * suggestion; a spelling hint must not choose a pressure or temperature basis merely from schema order.
   * </p>
   *
   * @param field unknown field name
   * @param known field names to choose from
   * @return similar known name, or null
   */
  public static String similar(String field, Collection<String> known) {
    String written = field.toLowerCase(Locale.ROOT);
    String match = null;
    for (String candidate : known) {
      if (candidate.equalsIgnoreCase(field)) {
        if (match != null) {
          return null;
        }
        match = candidate;
      }
    }
    if (match != null) {
      return match;
    }
    for (String candidate : known) {
      String name = candidate.toLowerCase(Locale.ROOT);
      if (written.length() > MAX_TYPING_ERRORS && (written.startsWith(name) || name.startsWith(written))) {
        if (match != null) {
          return null;
        }
        match = candidate;
      }
    }
    if (match != null) {
      return match;
    }
    String closest = null;
    boolean tied = false;
    // A short name such as "min" is two typing errors from many other words. Require that most letters agree.
    int maximumErrors = Math.min(MAX_TYPING_ERRORS, (written.length() - 1) / 2);
    int fewestErrors = maximumErrors + 1;
    for (String candidate : known) {
      int errors = typingErrors(written, candidate.toLowerCase(Locale.ROOT));
      if (errors < fewestErrors) {
        fewestErrors = errors;
        closest = candidate;
        tied = false;
      } else if (errors == fewestErrors && closest != null) {
        tied = true;
      }
    }
    if (closest != null) {
      return tied ? null : closest;
    }
    return sameQuantityOrEnding(written, known);
  }

  /**
   * Finds a unique known name with the same text before the unit. The unit follows the first underscore. If no such
   * field exists, try the unique ending match; an ambiguous quantity must not fall through.
   *
   * @param written unknown field name in lower case
   * @param known field names to choose from
   * @return name of the same quantity, or null
   */
  private static String sameQuantityOrEnding(String written, Collection<String> known) {
    int unitStart = written.indexOf('_');
    if (unitStart > 0) {
      String quantity = written.substring(0, unitStart + 1);
      String match = null;
      for (String candidate : known) {
        if (candidate.toLowerCase(Locale.ROOT).startsWith(quantity)) {
          if (match != null) {
            return null;
          }
          match = candidate;
        }
      }
      if (match != null) {
        return match;
      }
    }
    return sameEnding(written, known);
  }

  /**
   * Finds the only known name that ends with the written name. Two such names give no answer, because a guess between
   * them could point the caller to the wrong quantity.
   *
   * @param written unknown field name in lower case
   * @param known field names to choose from
   * @return the one name with this ending, or null
   */
  private static String sameEnding(String written, Collection<String> known) {
    String match = null;
    if (written.length() >= MIN_ENDING_LENGTH) {
      for (String candidate : known) {
        if (candidate.toLowerCase(Locale.ROOT).endsWith(written)) {
          if (match != null) {
            return null;
          }
          match = candidate;
        }
      }
    }
    return match;
  }

  /**
   * Counts the inserted, deleted and replaced letters between two words (Levenshtein distance).
   *
   * @param first first word
   * @param second second word
   * @return number of single-letter changes
   */
  private static int typingErrors(String first, String second) {
    int[] previous = new int[second.length() + 1];
    for (int j = 0; j <= second.length(); j++) {
      previous[j] = j;
    }
    for (int i = 1; i <= first.length(); i++) {
      int[] current = new int[second.length() + 1];
      current[0] = i;
      for (int j = 1; j <= second.length(); j++) {
        int replaced = previous[j - 1] + (first.charAt(i - 1) == second.charAt(j - 1) ? 0 : 1);
        current[j] = Math.min(replaced, 1 + Math.min(previous[j], current[j - 1]));
      }
      previous = current;
    }
    return previous[second.length()];
  }
}
