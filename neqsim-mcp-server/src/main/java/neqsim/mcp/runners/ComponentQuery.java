package neqsim.mcp.runners;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import neqsim.thermo.component.ComponentNameResolver;
import neqsim.util.database.NeqSimDataBase;

/**
 * Queries the NeqSim component database for MCP and API integration.
 *
 * <p>
 * Provides fast, stateless lookup of component names for validation, search, and fuzzy matching. All methods return
 * JSON strings for direct use by MCP tool wrappers.
 * </p>
 *
 * <p>
 * Component names are loaded once from the COMP table of the NeqSim database and cached in memory. Rows without usable
 * critical data are left out, see {@link #unknownMessage(String)}. Explicit aliases are resolved through the same
 * {@link ComponentNameResolver} used by the thermodynamic engine.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class ComponentQuery {

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(ComponentQuery.class);

  /** Cached list of all component names (trimmed, original case). */
  private static volatile List<String> cachedNames;

  /** Cached list of all component names in lower case for matching. */
  private static volatile List<String> cachedNamesLower;

  /** CAS numbers of the usable components. */
  private static volatile Map<String, String> casToName;

  /** CAS numbers of the components that are left out, by name. */
  private static volatile Map<String, String> unusableToCas;

  /** Critical temperature in °C of rows that never got a real value. */
  private static final double PLACEHOLDER_TC = 318.8;

  /**
   * Rows with a real name but critical data of another substance, for example 358 °C for NO, where -93 °C is right.
   */
  private static final Set<String> WRONG_CRITICAL_DATA = Set.of("NO", "HNO3", "H2SO4", "NaNO2");

  /**
   * Private constructor to prevent instantiation.
   */
  private ComponentQuery() {
  }

  /**
   * Returns all known component names.
   *
   * @return unmodifiable list of component names
   */
  public static List<String> getAllNames() {
    ensureLoaded();
    return Collections.unmodifiableList(cachedNames);
  }

  /**
   * Checks whether a database component name or an explicit engine alias is known.
   *
   * @param name the component name to check (case-insensitive)
   * @return true if the component is known
   */
  public static boolean isValid(String name) {
    return resolveKnownName(name) != null;
  }

  /**
   * Resolves an exact engine alias and verifies its canonical identity against the component catalog.
   *
   * @param name component name or alias, possibly null or blank
   * @return the canonical component name, or null for an unknown name
   */
  private static String resolveKnownName(String name) {
    if (name == null || name.trim().isEmpty()) {
      return null;
    }
    ensureLoaded();
    String resolved = ComponentNameResolver.resolve(name.trim());
    int index = findCatalogIndex(resolved);
    if (index < 0) {
      return null;
    }
    String catalogName = cachedNames.get(index);
    return catalogName.equalsIgnoreCase(resolved) ? catalogName : resolved;
  }

  /**
   * Finds a catalog entry for a resolved engine name, including legacy catalog locant separators.
   *
   * @param resolved the resolved component name
   * @return catalog index, or -1 when the component is not in the catalog
   */
  private static int findCatalogIndex(String resolved) {
    int index = cachedNamesLower.indexOf(resolved.toLowerCase(Locale.ENGLISH));
    if (index >= 0 || !ComponentNameResolver.isKnownName(resolved)) {
      return index;
    }
    // The legacy catalog uses commas where some canonical database names use dots between digits.
    String key = ComponentNameResolver.normalize(resolved);
    for (int i = 0; i < cachedNames.size(); i++) {
      if (key.equals(ComponentNameResolver.normalize(cachedNames.get(i)))) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Searches for components whose name contains the query string (case-insensitive), including the canonical name of an
   * exact engine alias without duplicating an existing substring match.
   *
   * @param query the search term (substring match)
   * @return JSON string with an array of matching component names
   */
  public static String search(String query) {
    ensureLoaded();

    JsonObject result = new JsonObject();
    JsonArray matches = new JsonArray();

    if (query == null || query.trim().isEmpty()) {
      // Return all names
      for (String name : cachedNames) {
        matches.add(name);
      }
    } else {
      String queryLower = query.trim().toLowerCase(Locale.ENGLISH);
      String resolved = resolveKnownName(query);
      int resolvedIndex = resolved == null ? -1 : findCatalogIndex(resolved);
      for (int i = 0; i < cachedNames.size(); i++) {
        if (i == resolvedIndex) {
          matches.add(resolved);
        } else if (cachedNamesLower.get(i).contains(queryLower)) {
          matches.add(cachedNames.get(i));
        }
      }
    }

    result.addProperty("status", "success");
    result.addProperty("query", query != null ? query : "");
    result.addProperty("matchCount", matches.size());
    result.add("components", matches);

    Gson gson = new GsonBuilder().setPrettyPrinting().create();
    return gson.toJson(result);
  }

  /**
   * Finds the component that a possibly misspelled name stands for.
   *
   * <p>
   * Only spelling mistakes are corrected. A short formula never gets a suggestion, because SO2 and CO2 are different
   * substances although only one letter differs.
   * </p>
   *
   * @param name the possibly misspelled name
   * @return the closest valid component name, or null if no reasonable match
   */
  public static String closestMatch(String name) {
    if (name == null || name.trim().isEmpty()) {
      return null;
    }
    ensureLoaded();

    String inputLower = name.trim().toLowerCase(Locale.ENGLISH);

    // Resolve explicit aliases before offering a fuzzy spelling suggestion.
    String resolved = resolveKnownName(name);
    if (resolved != null) {
      return resolved;
    }

    String unusable = findUnusable(name);
    if (unusable != null) {
      return casToName.get(unusableToCas.get(unusable));
    }

    // One wrong letter in a formula is another substance, and so is another number.
    if (inputLower.length() <= 4) {
      return null;
    }
    String digits = inputLower.replaceAll("\\D", "");
    int bestDist = inputLower.length() <= 8 ? 2 : 3;
    String bestMatch = null;
    for (int i = 0; i < cachedNamesLower.size(); i++) {
      String candidate = cachedNamesLower.get(i);
      int dist = levenshteinDistance(inputLower, candidate);
      if (dist < bestDist && digits.equals(candidate.replaceAll("\\D", ""))) {
        bestDist = dist;
        bestMatch = cachedNames.get(i);
      }
    }
    return bestMatch;
  }

  /**
   * Finds a database row that is left out because its critical data can not be used.
   *
   * @param name component name
   * @return database name, or null
   */
  private static String findUnusable(String name) {
    for (String candidate : unusableToCas.keySet()) {
      if (candidate.equalsIgnoreCase(name.trim())) {
        return candidate;
      }
    }
    return null;
  }

  /**
   * Explains why a component can not be used.
   *
   * @param name component name that {@link #isValid(String)} refuses
   * @return message with a suggestion when there is a safe one
   */
  public static String unknownMessage(String name) {
    ensureLoaded();
    String suggestion = closestMatch(name);
    if (name != null && findUnusable(name) != null) {
      return "Component '" + name + "' has no usable critical data in the NeqSim database"
          + (suggestion == null ? "" : ". Use '" + suggestion + "' for the same substance");
    }
    return "Unknown component: '" + name + "'" + (suggestion == null ? "" : ". Did you mean '" + suggestion + "'?");
  }

  /**
   * Returns detailed information for a specific component as JSON.
   *
   * <p>
   * Queries the H2 database COMP table for properties like molar mass, critical temperature, critical pressure, and
   * acentric factor.
   * </p>
   *
   * @param name the component name or explicit engine alias (case-insensitive)
   * @return JSON string with component properties, or error if not found
   */
  public static String getInfo(String name) {
    if (name == null || name.trim().isEmpty()) {
      return errorJson("INVALID_INPUT", "Component name is null or empty", "Provide a valid component name");
    }

    String trimmed = name.trim();
    String resolved = resolveKnownName(trimmed);
    if (resolved == null) {
      String suggestion = closestMatch(trimmed);
      return errorJson("UNKNOWN_COMPONENT", unknownMessage(trimmed),
          suggestion == null ? "Use searchComponents to find valid names" : "Did you mean '" + suggestion + "'?");
    }

    // Query the H2 database for component properties
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
      java.sql.ResultSet dataSet = database
          .getResultSet("SELECT NAME, FORMULA, MOLARMASS, TC, PC, ACSFACT, NORMBOIL FROM comp " + "WHERE NAME='"
              + resolved.replace("'", "''") + "'");

      if (dataSet.next()) {
        JsonObject result = new JsonObject();
        result.addProperty("status", "success");

        JsonObject props = new JsonObject();
        props.addProperty("name", dataSet.getString("NAME"));
        props.addProperty("formula", dataSet.getString("FORMULA"));
        props.addProperty("molarMass_g_mol", safeDouble(dataSet.getString("MOLARMASS")));
        props.addProperty("criticalTemperature_C", safeDouble(dataSet.getString("TC")));
        props.addProperty("criticalPressure_bara", safeDouble(dataSet.getString("PC")));
        props.addProperty("acentricFactor", safeDouble(dataSet.getString("ACSFACT")));
        props.addProperty("normalBoilingPoint_C", safeDouble(dataSet.getString("NORMBOIL")));

        result.add("component", props);
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        return gson.toJson(result);
      } else {
        return errorJson("NOT_FOUND", "Component '" + trimmed + "' not in COMP table", "Check component name spelling");
      }
    } catch (Exception ex) {
      logger.error("Error querying component info", ex);
      return errorJson("DATABASE_ERROR", "Failed to query component: " + ex.getMessage(),
          "Ensure the database is initialized");
    }
  }

  /** Loads the usable component names from the database if they are not already cached. */
  private static void ensureLoaded() {
    if (cachedNames != null) {
      return;
    }
    synchronized (ComponentQuery.class) {
      if (cachedNames != null) {
        return;
      }
      List<String> names = new ArrayList<>();
      List<String> namesLower = new ArrayList<>();
      Map<String, String> usable = new HashMap<>();
      Map<String, String> unusable = new LinkedHashMap<>();
      try (NeqSimDataBase database = new NeqSimDataBase();
          ResultSet rows = database
              .getResultSet("SELECT NAME, CASNUMBER, COMPTYPE, TC, PC, MOLARMASS FROM comp ORDER BY ID")) {
        while (rows.next()) {
          String name = rows.getString("NAME").trim();
          String cas = String.valueOf(rows.getString("CASNUMBER")).trim();
          double criticalTemperature = safeDouble(rows.getString("TC"));
          if (name.isEmpty() || !name.chars().allMatch(character -> character < 128)) {
            continue;
          }
          boolean placeholder = "0".equals(rows.getString("COMPTYPE"))
              && Math.abs(criticalTemperature - PLACEHOLDER_TC) < 1.0e-6;
          if (placeholder || WRONG_CRITICAL_DATA.contains(name) || safeDouble(rows.getString("PC")) <= 0.0
              || safeDouble(rows.getString("MOLARMASS")) <= 0.0) {
            unusable.put(name, cas);
          } else {
            names.add(name);
            namesLower.add(name.toLowerCase(Locale.ENGLISH));
            // Ions can share the CAS number of the neutral component, but are not the same substance.
            if (!"ion".equalsIgnoreCase(rows.getString("COMPTYPE")) && !"0".equals(rows.getString("COMPTYPE"))
                && !name.endsWith("-") && !name.endsWith("+")) {
              usable.putIfAbsent(cas, name);
            }
          }
        }
      } catch (Exception ex) {
        throw new IllegalStateException("The component names could not be read from the NeqSim database", ex);
      }
      casToName = usable;
      unusableToCas = unusable;
      cachedNamesLower = namesLower;
      cachedNames = names;
    }
  }

  /**
   * Computes the Levenshtein edit distance between two strings.
   *
   * @param a first string
   * @param b second string
   * @return the edit distance
   */
  public static int levenshteinDistance(String a, String b) {
    int lenA = a.length();
    int lenB = b.length();
    int[] prev = new int[lenB + 1];
    int[] curr = new int[lenB + 1];

    for (int j = 0; j <= lenB; j++) {
      prev[j] = j;
    }

    for (int i = 1; i <= lenA; i++) {
      curr[0] = i;
      for (int j = 1; j <= lenB; j++) {
        int cost = (a.charAt(i - 1) == b.charAt(j - 1)) ? 0 : 1;
        curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
      }
      int[] temp = prev;
      prev = curr;
      curr = temp;
    }
    return prev[lenB];
  }

  /**
   * Safely parses a string to double, returning 0.0 on failure.
   *
   * @param value the string value
   * @return the parsed double, or 0.0
   */
  private static double safeDouble(String value) {
    if (value == null || value.trim().isEmpty()) {
      return 0.0;
    }
    try {
      return Double.parseDouble(value.trim());
    } catch (NumberFormatException e) {
      return 0.0;
    }
  }

  /**
   * Creates a standard error JSON response.
   *
   * @param code error code
   * @param message error description
   * @param remediation fix suggestion
   * @return JSON string
   */
  private static String errorJson(String code, String message, String remediation) {
    JsonObject result = new JsonObject();
    result.addProperty("status", "error");

    JsonArray errors = new JsonArray();
    JsonObject err = new JsonObject();
    err.addProperty("code", code);
    err.addProperty("message", message);
    err.addProperty("remediation", remediation);
    errors.add(err);

    result.add("errors", errors);

    Gson gson = new GsonBuilder().setPrettyPrinting().create();
    return gson.toJson(result);
  }
}
