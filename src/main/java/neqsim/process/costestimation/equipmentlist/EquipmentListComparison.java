package neqsim.process.costestimation.equipmentlist;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import neqsim.process.costestimation.equipmentlist.EquipmentListItem.Category;

/**
 * Reconciles an equipment list with a reference master equipment list (MEL): the equipment register of a plant (for
 * example the main-equipment tags of a tag register), the equipment of another simulator model, or a project MEL.
 *
 * <p>
 * Items are matched on the canonical plant tag ({@link EquipmentTag#key(String)}, so {@code 23-KA01A} and
 * {@code 23KA001A} match; a register sub-unit number such as {@code 30-VG101A(1)} is ignored), then a candidate tag
 * without suffix is matched to the reference parallel units with the same tag and a suffix (a train modelled once,
 * "parallel unit"), and a candidate tag with a suffix to a reference tag without one (one registered machine modelled
 * as parallel machines, "suffix variant"). Reference items are in scope when their category, from the item or from the
 * type code, is one of the scope categories (default: all process equipment categories). The comparison reports:
 * </p>
 * <ul>
 * <li>recall: matched in-scope reference items / in-scope reference items;</li>
 * <li>precision: matched candidate items / candidate items;</li>
 * <li>plant-tag rate: candidate items with a plant tag / candidate items;</li>
 * <li>category and type-code agreement of the matched pairs;</li>
 * <li>counts per category (candidate, reference, matched) and count coverage min(candidate, reference) /
 * reference;</li>
 * <li>deviations of design pressure and temperature, power, duty and dry weight of the matched pairs where both sides
 * have a value;</li>
 * <li>the unmatched items of both sides.</li>
 * </ul>
 *
 * <pre>
 * List&lt;Record&gt; mel = EquipmentListComparison.readCsv(Paths.get("plant_mel.csv"));
 * EquipmentListComparison c = new EquipmentListComparison(EquipmentListComparison.fromEquipmentList(list), mel);
 * c.compare();
 * double recall = c.getRecall();
 * </pre>
 *
 * @author esol
 * @version 1.0
 */
public class EquipmentListComparison {
  /** One item of an equipment list on the comparison basis. */
  public static class Record implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    private final String tag;
    private final String typeCode;
    private final String description;
    private Category category;
    private double designPressureBarg = Double.NaN;
    private double designTemperatureC = Double.NaN;
    private double powerKw = Double.NaN;
    private double dutyKw = Double.NaN;
    private double dryWeightTonnes = Double.NaN;

    /**
     * Creates a record. The category follows from the type code, or from the tag when no type code is given.
     *
     * @param tag tag
     * @param typeCode NORSOK Z-DP-002 style type code, may be empty
     * @param description service or description
     */
    public Record(String tag, String typeCode, String description) {
      this.tag = tag == null ? "" : tag.trim();
      String code = typeCode == null ? "" : typeCode.trim().toUpperCase(Locale.ROOT);
      if (code.isEmpty()) {
        EquipmentTag parsed = EquipmentTag.find(this.tag);
        code = parsed == null ? "" : parsed.getTypeCode();
      }
      this.typeCode = code;
      this.description = description == null ? "" : description;
      this.category = EquipmentTag.categoryOf(code);
    }

    /**
     * Sets the category (overrides the category of the type code).
     *
     * @param category category
     * @return this record
     */
    public Record setCategory(Category category) {
      this.category = category;
      return this;
    }

    /**
     * Sets the design data.
     *
     * @param designPressureBarg design pressure in barg (NaN when unknown)
     * @param designTemperatureC maximum design temperature in deg C (NaN when unknown)
     * @return this record
     */
    public Record setDesign(double designPressureBarg, double designTemperatureC) {
      this.designPressureBarg = designPressureBarg;
      this.designTemperatureC = designTemperatureC;
      return this;
    }

    /**
     * Sets the size data.
     *
     * @param powerKw shaft power in kW (NaN when unknown)
     * @param dutyKw heat duty in kW (NaN when unknown)
     * @param dryWeightTonnes dry weight in tonnes (NaN when unknown)
     * @return this record
     */
    public Record setSize(double powerKw, double dutyKw, double dryWeightTonnes) {
      this.powerKw = powerKw;
      this.dutyKw = dutyKw;
      this.dryWeightTonnes = dryWeightTonnes;
      return this;
    }

    /**
     * Returns the tag.
     *
     * @return tag
     */
    public String getTag() {
      return tag;
    }

    /**
     * Returns the type code.
     *
     * @return type code
     */
    public String getTypeCode() {
      return typeCode;
    }

    /**
     * Returns the description.
     *
     * @return description
     */
    public String getDescription() {
      return description;
    }

    /**
     * Returns the category.
     *
     * @return category
     */
    public Category getCategory() {
      return category;
    }

    /**
     * Returns the design pressure.
     *
     * @return design pressure in barg, NaN when unknown
     */
    public double getDesignPressureBarg() {
      return designPressureBarg;
    }

    /**
     * Returns the maximum design temperature.
     *
     * @return design temperature in deg C, NaN when unknown
     */
    public double getDesignTemperatureC() {
      return designTemperatureC;
    }

    /**
     * Returns the shaft power.
     *
     * @return power in kW, NaN when unknown
     */
    public double getPowerKw() {
      return powerKw;
    }

    /**
     * Returns the heat duty.
     *
     * @return duty in kW, NaN when unknown
     */
    public double getDutyKw() {
      return dutyKw;
    }

    /**
     * Returns the dry weight.
     *
     * @return dry weight in tonnes, NaN when unknown
     */
    public double getDryWeightTonnes() {
      return dryWeightTonnes;
    }

    /**
     * Returns the record as an ordered map.
     *
     * @return field name to value
     */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("tag", tag);
      map.put("typeCode", typeCode);
      map.put("category", category.name());
      map.put("description", description);
      return map;
    }
  }

  /** A matched pair of a candidate and a reference item. */
  public static class Match implements java.io.Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    private final Record candidate;
    private final Record reference;
    private final String matchType;

    /**
     * Creates a match.
     *
     * @param candidate candidate item
     * @param reference reference item
     * @param matchType "tag", "parallel unit" or "suffix variant"
     */
    Match(Record candidate, Record reference, String matchType) {
      this.candidate = candidate;
      this.reference = reference;
      this.matchType = matchType;
    }

    /**
     * Returns the candidate item.
     *
     * @return candidate
     */
    public Record getCandidate() {
      return candidate;
    }

    /**
     * Returns the reference item.
     *
     * @return reference
     */
    public Record getReference() {
      return reference;
    }

    /**
     * Returns how the pair was matched.
     *
     * @return "tag", "parallel unit" or "suffix variant"
     */
    public String getMatchType() {
      return matchType;
    }

    /**
     * Returns whether both sides have the same category.
     *
     * @return true when the categories agree
     */
    public boolean isCategoryAgreement() {
      return candidate.category == reference.category;
    }

    /**
     * Returns whether both sides have the same type code.
     *
     * @return true when the type codes agree
     */
    public boolean isTypeCodeAgreement() {
      return candidate.typeCode.equals(reference.typeCode);
    }

    /**
     * Returns the pair as an ordered map with the deviations (candidate minus reference; relative for power, duty and
     * weight).
     *
     * @return field name to value
     */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      map.put("candidateTag", candidate.tag);
      map.put("referenceTag", reference.tag);
      map.put("matchType", matchType);
      map.put("candidateCategory", candidate.category.name());
      map.put("referenceCategory", reference.category.name());
      map.put("candidateTypeCode", candidate.typeCode);
      map.put("referenceTypeCode", reference.typeCode);
      map.put("referenceDescription", reference.description);
      put(map, "designPressureDeviation_bar", candidate.designPressureBarg - reference.designPressureBarg);
      put(map, "designTemperatureDeviation_C", candidate.designTemperatureC - reference.designTemperatureC);
      put(map, "powerRelativeDeviation", relative(candidate.powerKw, reference.powerKw));
      put(map, "dutyRelativeDeviation", relative(candidate.dutyKw, reference.dutyKw));
      put(map, "dryWeightRelativeDeviation", relative(candidate.dryWeightTonnes, reference.dryWeightTonnes));
      return map;
    }
  }

  private final List<Record> candidates;
  private final List<Record> references;
  private final Set<Category> scope = EnumSet.noneOf(Category.class);
  private final List<Match> matches = new ArrayList<Match>();
  private final List<Record> unmatchedCandidates = new ArrayList<Record>();
  private final List<Record> unmatchedReferences = new ArrayList<Record>();
  private int referencesInScope;
  private int matchedReferences;
  private int matchedCandidates;
  private boolean compared;

  /**
   * Creates a comparison.
   *
   * @param candidates items of the list under test (for example from {@link #fromEquipmentList(EquipmentList)})
   * @param references items of the reference MEL
   */
  public EquipmentListComparison(List<Record> candidates, List<Record> references) {
    this.candidates = new ArrayList<Record>(candidates);
    this.references = new ArrayList<Record>(references);
    for (Category c : Category.values()) {
      if (c != Category.EXCLUDED && c != Category.VALVE) {
        scope.add(c);
      }
    }
  }

  /**
   * Sets the categories of reference items that are in scope (for example only vessels, exchangers, compressors and
   * pumps when the model does not represent packages).
   *
   * @param categories categories in scope
   * @return this comparison
   */
  public EquipmentListComparison setScope(Set<Category> categories) {
    scope.clear();
    scope.addAll(categories);
    compared = false;
    return this;
  }

  /**
   * Converts the equipment items (not the valves) of an equipment list to comparison records.
   *
   * @param list equipment list (generated if needed)
   * @return records
   */
  public static List<Record> fromEquipmentList(EquipmentList list) {
    List<Record> records = new ArrayList<Record>();
    for (EquipmentListItem item : list.getItems()) {
      Record r = new Record(item.getTag(), item.getTypeCode(), item.getService()).setCategory(item.getCategory());
      r.setDesign(item.getDesignPressureBarg(), item.getDesignTemperatureMaxC());
      r.setSize(item.getPowerKw(), item.getDutyKw(), item.getDryWeightTonnes());
      records.add(r);
    }
    return records;
  }

  /**
   * Reads reference records from a CSV file with a header row. Recognised columns (case-insensitive): tag, typeCode (or
   * type), description (or service), category, designPressure_barg, designTemperature_C, power_kW, duty_kW,
   * dryWeight_t. Fields may be quoted; missing or empty numbers are unknown.
   *
   * @param path CSV file (UTF-8)
   * @return records
   * @throws IOException when the file cannot be read
   */
  public static List<Record> readCsv(Path path) throws IOException {
    return parseCsv(new String(Files.readAllBytes(path), StandardCharsets.UTF_8));
  }

  /**
   * Parses reference records from CSV text; see {@link #readCsv(Path)}.
   *
   * @param csv CSV text with a header row
   * @return records
   */
  public static List<Record> parseCsv(String csv) {
    List<Record> records = new ArrayList<Record>();
    String[] lines = csv.replace("\r", "").split("\n");
    if (lines.length == 0) {
      return records;
    }
    List<String> header = splitCsvLine(lines[0].replace("\uFEFF", ""));
    Map<String, Integer> col = new HashMap<String, Integer>();
    for (int i = 0; i < header.size(); i++) {
      col.put(header.get(i).trim().toLowerCase(Locale.ROOT), i);
    }
    for (int l = 1; l < lines.length; l++) {
      if (lines[l].trim().isEmpty()) {
        continue;
      }
      List<String> f = splitCsvLine(lines[l]);
      String tag = field(f, col, "tag");
      if (tag.isEmpty()) {
        continue;
      }
      String type = field(f, col, "typecode");
      if (type.isEmpty()) {
        type = field(f, col, "type");
      }
      String description = field(f, col, "description");
      if (description.isEmpty()) {
        description = field(f, col, "service");
      }
      Record r = new Record(tag, type, description);
      String category = field(f, col, "category");
      if (!category.isEmpty()) {
        try {
          r.setCategory(Category.valueOf(category.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
          // keep the category of the type code
        }
      }
      r.setDesign(number(f, col, "designpressure_barg"), number(f, col, "designtemperature_c"));
      r.setSize(number(f, col, "power_kw"), number(f, col, "duty_kw"), number(f, col, "dryweight_t"));
      records.add(r);
    }
    return records;
  }

  /**
   * Runs the comparison.
   *
   * @return this comparison
   */
  public EquipmentListComparison compare() {
    matches.clear();
    unmatchedCandidates.clear();
    unmatchedReferences.clear();
    Map<String, List<Record>> byKey = new HashMap<String, List<Record>>();
    Map<String, List<Record>> byBase = new HashMap<String, List<Record>>();
    List<Record> inScope = new ArrayList<Record>();
    for (Record r : references) {
      if (!scope.contains(r.category)) {
        continue;
      }
      inScope.add(r);
      for (EquipmentTag t : tags(r.tag)) {
        add(byKey, t.getKey(), r);
        if (!t.getSuffix().isEmpty()) {
          add(byBase, t.getBaseKey(), r);
        }
      }
      if (tags(r.tag).isEmpty()) {
        add(byKey, EquipmentTag.key(r.tag), r);
      }
    }
    referencesInScope = inScope.size();
    Map<Record, Boolean> referenceMatched = new HashMap<Record, Boolean>();
    for (Record c : candidates) {
      java.util.Set<Record> exact = new java.util.LinkedHashSet<Record>();
      java.util.Set<Record> parallel = new java.util.LinkedHashSet<Record>();
      java.util.Set<Record> variant = new java.util.LinkedHashSet<Record>();
      List<EquipmentTag> ctags = tags(c.tag);
      if (ctags.isEmpty()) {
        List<Record> hit = byKey.get(EquipmentTag.key(c.tag));
        if (hit != null) {
          exact.addAll(hit);
        }
      }
      for (EquipmentTag t : ctags) {
        List<Record> hit = byKey.get(t.getKey());
        if (hit != null) {
          exact.addAll(hit);
        } else if (t.getSuffix().isEmpty() && byBase.containsKey(t.getBaseKey())) {
          parallel.addAll(byBase.get(t.getBaseKey()));
        } else if (!t.getSuffix().isEmpty() && byKey.containsKey(t.getBaseKey())) {
          // one registered unit modelled as several parallel machines (23-KA001A/B vs 23-KA001)
          variant.addAll(byKey.get(t.getBaseKey()));
        }
      }
      for (Record r : exact) {
        matches.add(new Match(c, r, "tag"));
        referenceMatched.put(r, Boolean.TRUE);
      }
      for (Record r : parallel) {
        if (!exact.contains(r)) {
          matches.add(new Match(c, r, "parallel unit"));
          referenceMatched.put(r, Boolean.TRUE);
        }
      }
      for (Record r : variant) {
        if (!exact.contains(r) && !parallel.contains(r)) {
          matches.add(new Match(c, r, "suffix variant"));
          referenceMatched.put(r, Boolean.TRUE);
        }
      }
      if (exact.isEmpty() && parallel.isEmpty() && variant.isEmpty()) {
        unmatchedCandidates.add(c);
      }
    }
    for (Record r : inScope) {
      if (!referenceMatched.containsKey(r)) {
        unmatchedReferences.add(r);
      }
    }
    matchedReferences = referenceMatched.size();
    matchedCandidates = candidates.size() - unmatchedCandidates.size();
    compared = true;
    return this;
  }

  /**
   * Returns the recall: matched in-scope reference items / in-scope reference items.
   *
   * @return recall 0..1, NaN when the reference has no item in scope
   */
  public double getRecall() {
    ensure();
    return referencesInScope == 0 ? Double.NaN : (double) matchedReferences / referencesInScope;
  }

  /**
   * Returns the precision: matched candidate items / candidate items.
   *
   * @return precision 0..1, NaN when there are no candidates
   */
  public double getPrecision() {
    ensure();
    return candidates.isEmpty() ? Double.NaN : (double) matchedCandidates / candidates.size();
  }

  /**
   * Returns the share of candidate items whose tag is in plant-tag form (system - type code - number) with a two-letter
   * NORSOK Z-DP-002 type code of process equipment. Generic generated tags such as 20-V-001 do not count.
   *
   * @return plant-tag rate 0..1, NaN when there are no candidates
   */
  public double getPlantTagRate() {
    int n = 0;
    for (Record c : candidates) {
      List<EquipmentTag> t = tags(c.tag);
      if (!t.isEmpty() && t.get(0).getTypeCode().length() == 2 && t.get(0).getCategory() != Category.EXCLUDED) {
        n++;
      }
    }
    return candidates.isEmpty() ? Double.NaN : (double) n / candidates.size();
  }

  /**
   * Returns the share of matched pairs with the same category.
   *
   * @return agreement 0..1, NaN without matches
   */
  public double getCategoryAgreement() {
    ensure();
    int n = 0;
    for (Match m : matches) {
      if (m.isCategoryAgreement()) {
        n++;
      }
    }
    return matches.isEmpty() ? Double.NaN : (double) n / matches.size();
  }

  /**
   * Returns the share of matched pairs with the same type code (for example VG scrubber on both sides).
   *
   * @return agreement 0..1, NaN without matches
   */
  public double getTypeCodeAgreement() {
    ensure();
    int n = 0;
    for (Match m : matches) {
      if (m.isTypeCodeAgreement()) {
        n++;
      }
    }
    return matches.isEmpty() ? Double.NaN : (double) n / matches.size();
  }

  /**
   * Returns the counts per category: candidate items, in-scope reference items and matched reference items.
   *
   * @return category to {candidate, reference, matched}
   */
  public Map<Category, int[]> getCategoryCounts() {
    ensure();
    Map<Category, int[]> counts = new EnumMap<Category, int[]>(Category.class);
    for (Record c : candidates) {
      counts(counts, c.category)[0]++;
    }
    for (Record r : references) {
      if (scope.contains(r.category)) {
        counts(counts, r.category)[1]++;
      }
    }
    for (Record r : references) {
      if (scope.contains(r.category) && !unmatchedReferences.contains(r)) {
        counts(counts, r.category)[2]++;
      }
    }
    return counts;
  }

  /**
   * Returns the matched pairs.
   *
   * @return matches
   */
  public List<Match> getMatches() {
    ensure();
    return Collections.unmodifiableList(matches);
  }

  /**
   * Returns the candidate items without a reference item.
   *
   * @return unmatched candidates
   */
  public List<Record> getUnmatchedCandidates() {
    ensure();
    return Collections.unmodifiableList(unmatchedCandidates);
  }

  /**
   * Returns the in-scope reference items without a candidate item.
   *
   * @return unmatched references
   */
  public List<Record> getUnmatchedReferences() {
    ensure();
    return Collections.unmodifiableList(unmatchedReferences);
  }

  /**
   * Returns the summary metrics, the category counts, the matches and the unmatched items as an ordered map.
   *
   * @return field name to value
   */
  public Map<String, Object> toMap() {
    ensure();
    Map<String, Object> root = new LinkedHashMap<String, Object>();
    Map<String, Object> metrics = new LinkedHashMap<String, Object>();
    metrics.put("candidateItems", candidates.size());
    metrics.put("referenceItemsInScope", referencesInScope);
    metrics.put("matchedPairs", matches.size());
    metrics.put("matchedCandidates", matchedCandidates);
    metrics.put("matchedReferences", matchedReferences);
    put(metrics, "recall", getRecall());
    put(metrics, "precision", getPrecision());
    put(metrics, "plantTagRate", getPlantTagRate());
    put(metrics, "categoryAgreement", getCategoryAgreement());
    put(metrics, "typeCodeAgreement", getTypeCodeAgreement());
    root.put("metrics", metrics);
    Map<String, Object> categories = new LinkedHashMap<String, Object>();
    for (Map.Entry<Category, int[]> e : getCategoryCounts().entrySet()) {
      Map<String, Object> c = new LinkedHashMap<String, Object>();
      int[] v = e.getValue();
      c.put("candidate", v[0]);
      c.put("reference", v[1]);
      c.put("matchedReference", v[2]);
      put(c, "countCoverage", v[1] == 0 ? Double.NaN : Math.min(v[0], v[1]) / (double) v[1]);
      categories.put(e.getKey().name(), c);
    }
    root.put("categories", categories);
    List<Object> m = new ArrayList<Object>();
    for (Match match : matches) {
      m.add(match.toMap());
    }
    root.put("matches", m);
    List<Object> uc = new ArrayList<Object>();
    for (Record r : unmatchedCandidates) {
      uc.add(r.toMap());
    }
    root.put("unmatchedCandidates", uc);
    List<Object> ur = new ArrayList<Object>();
    for (Record r : unmatchedReferences) {
      ur.add(r.toMap());
    }
    root.put("unmatchedReferences", ur);
    return root;
  }

  /**
   * Returns the comparison as JSON.
   *
   * @return JSON text
   */
  public String toJson() {
    return new com.google.gson.GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(toMap());
  }

  /**
   * Runs the comparison when it has not been run.
   */
  private void ensure() {
    if (!compared) {
      compare();
    }
  }

  /**
   * Returns the tags of a tag field: one tag, or the parallel units of a grouped tag such as 20-VA01A/B. A trailing
   * register sub-unit number such as (1) is dropped. Empty when the field is not a tag.
   *
   * @param text tag field
   * @return tags
   */
  public static List<EquipmentTag> tags(String text) {
    String trimmed = text == null ? "" : text.trim().replaceFirst("\\(\\d{1,2}\\)$", "");
    String group = EquipmentTag.findGroupText(trimmed);
    if (group == null || !group.equalsIgnoreCase(trimmed)) {
      return new ArrayList<EquipmentTag>();
    }
    return EquipmentTag.expand(trimmed);
  }

  /**
   * Returns the count array of a category, creating it when absent.
   *
   * @param counts counts by category
   * @param category category
   * @return count array {candidate, reference, matched}
   */
  private static int[] counts(Map<Category, int[]> counts, Category category) {
    int[] v = counts.get(category);
    if (v == null) {
      v = new int[3];
      counts.put(category, v);
    }
    return v;
  }

  /**
   * Adds a record to a multimap.
   *
   * @param map multimap
   * @param key key
   * @param record record
   */
  private static void add(Map<String, List<Record>> map, String key, Record record) {
    List<Record> list = map.get(key);
    if (list == null) {
      list = new ArrayList<Record>();
      map.put(key, list);
    }
    list.add(record);
  }

  /**
   * Returns the relative deviation (a - b) / |b|.
   *
   * @param a candidate value
   * @param b reference value
   * @return relative deviation, NaN when either is unknown or b is zero
   */
  static double relative(double a, double b) {
    return Double.isNaN(a) || Double.isNaN(b) || b == 0 ? Double.NaN : (a - b) / Math.abs(b);
  }

  /**
   * Puts a number into a map, or null when it is not available.
   *
   * @param map map
   * @param key key
   * @param value value
   */
  private static void put(Map<String, Object> map, String key, double value) {
    map.put(key, Double.isNaN(value) || Double.isInfinite(value) ? null : value);
  }

  /**
   * Returns a text field of a CSV row.
   *
   * @param fields row fields
   * @param col column index by lower-case header
   * @param name lower-case header
   * @return field text, empty when absent
   */
  private static String field(List<String> fields, Map<String, Integer> col, String name) {
    Integer i = col.get(name);
    return i == null || i >= fields.size() ? "" : fields.get(i).trim();
  }

  /**
   * Returns a number field of a CSV row.
   *
   * @param fields row fields
   * @param col column index by lower-case header
   * @param name lower-case header
   * @return number, NaN when absent or not a number
   */
  private static double number(List<String> fields, Map<String, Integer> col, String name) {
    String s = field(fields, col, name);
    if (s.isEmpty()) {
      return Double.NaN;
    }
    try {
      return Double.parseDouble(s);
    } catch (NumberFormatException ex) {
      return Double.NaN;
    }
  }

  /**
   * Splits one CSV line, honouring double-quoted fields with doubled quotes.
   *
   * @param line CSV line
   * @return fields
   */
  static List<String> splitCsvLine(String line) {
    List<String> out = new ArrayList<String>();
    StringBuilder sb = new StringBuilder();
    boolean quoted = false;
    for (int i = 0; i < line.length(); i++) {
      char ch = line.charAt(i);
      if (quoted) {
        if (ch == '"') {
          if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
            sb.append('"');
            i++;
          } else {
            quoted = false;
          }
        } else {
          sb.append(ch);
        }
      } else if (ch == '"') {
        quoted = true;
      } else if (ch == ',') {
        out.add(sb.toString());
        sb.setLength(0);
      } else {
        sb.append(ch);
      }
    }
    out.add(sb.toString());
    return out;
  }
}
