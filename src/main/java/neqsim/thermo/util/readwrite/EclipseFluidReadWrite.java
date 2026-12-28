package neqsim.thermo.util.readwrite;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.LBCViscosityMethod;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentEos;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentPR;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * EclipseFluidReadWrite class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class EclipseFluidReadWrite {
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(EclipseFluidReadWrite.class);

  /** Constant <code>pseudoName=""</code> */
  public static String pseudoName = "";

  /**
   * Cache of parsed E300 fluids, keyed on the absolute file path, its last-modified timestamp and length, and the
   * {@link #pseudoName} prefix in force when the file was parsed.
   *
   * <p>
   * Parsing an E300 file costs on the order of 50 ms while cloning the resulting fluid costs less than 0.1 ms, so
   * flowsheets that build many fluids from the same file (one per feed stream, per scenario or per optimizer trial)
   * spend most of their build time re-parsing identical text. The cache stores an independent copy and every read
   * returns a fresh object, so callers may freely mutate the fluid they receive.
   * </p>
   *
   * <p>
   * The cache is a bounded least-recently-used map (see {@link #getMaxCacheSize()}) so that a long-running service that
   * reads many distinct fluid files - or the same file repeatedly after edits - cannot grow without limit.
   * </p>
   */
  private static final java.util.Map<String, SystemInterface> fluidCache = java.util.Collections
      .synchronizedMap(new java.util.LinkedHashMap<String, SystemInterface>(16, 0.75f, true) {
        private static final long serialVersionUID = 1000L;

        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, SystemInterface> eldest) {
          return size() > maxCacheSize;
        }
      });

  /** Default number of parsed E300 fluids retained by the cache. */
  public static final int DEFAULT_MAX_CACHE_SIZE = 64;

  /** Maximum size of an in-memory process E300 deck, in bytes. */
  public static final int MAX_PROCESS_DECK_BYTES = 2 * 1024 * 1024;

  /** Maximum component count accepted by the strict process E300 reader. */
  public static final int MAX_PROCESS_COMPONENTS = 256;

  /** Conversion between NeqSim critical volume (cm3/mol) and the E300 VCRIT unit (m3/kmol). */
  private static final double CM3_PER_MOL_PER_M3_PER_KMOL = 1000.0;

  /**
   * Largest VCRIT value (m3/kmol) that is still interpreted as being in E300 units. The lightest real component has Vc
   * of about 50 cm3/mol (0.05 m3/kmol) and even very heavy pseudo-components stay below about 5 m3/kmol, whereas legacy
   * NeqSim-written files hold cm3/mol values of 56 or more.
   */
  private static final double MAX_VCRIT_M3_PER_KMOL = 20.0;

  /**
   * Checks the critical point from a file against the database values that the component still holds.
   *
   * @param units unit system of the file
   * @param component component before the file values are applied
   * @param criticalTemperature critical temperature from the file [K]
   * @param criticalPressure critical pressure from the file [bara]
   * @throws IllegalArgumentException if the file values cannot be in the declared units
   */
  private static void checkAgainstDatabase(E300UnitSystem units, ComponentInterface component,
      double criticalTemperature, double criticalPressure) {
    units.checkCriticalProperties(component.getComponentName(), criticalTemperature, criticalPressure,
        component.getTC(), component.getPC());
  }

  /**
   * Converts the VCRIT section read from an E300 file to NeqSim critical volume (cm3/mol).
   *
   * <p>
   * Standard E300 files (Eclipse, PVTsim) hold VCRIT in m3/kmol and are scaled by 1000. Files written by earlier NeqSim
   * versions stored cm3/mol under the same keyword and are returned unchanged. Those versions only wrote METRIC files,
   * so the magnitude test is used for METRIC only: in ft3/lb-mole ordinary heavy pseudo-components exceed the limit.
   * </p>
   *
   * @param vcrit values read from the VCRIT section
   * @param units unit system of the file
   * @return critical volumes in cm3/mol, same order as the input
   */
  private static ArrayList<Double> vcritToCm3PerMol(List<Double> vcrit, E300UnitSystem units) {
    double max = 0.0;
    for (Double v : vcrit) {
      max = Math.max(max, Math.abs(v));
    }
    ArrayList<Double> converted = new ArrayList<Double>(vcrit.size());
    boolean legacyFile = units == E300UnitSystem.METRIC && max >= MAX_VCRIT_M3_PER_KMOL;
    double factor = legacyFile ? 1.0 : CM3_PER_MOL_PER_M3_PER_KMOL;
    for (Double v : units.toCubicMetrePerKmol(vcrit)) {
      converted.add(v * factor);
    }
    return converted;
  }

  /** Upper bound on the number of parsed E300 fluids retained by the cache. */
  private static volatile int maxCacheSize = DEFAULT_MAX_CACHE_SIZE;

  /** When true (default), parsed E300 files are cached and repeated reads are served from the cache. */
  private static volatile boolean useCache = true;

  /**
   * Enables or disables caching of parsed E300 fluid files.
   *
   * <p>
   * The cache key includes the file's last-modified timestamp and length, so edits to a file on disk are picked up
   * automatically. Disable the cache only when files are rewritten within the same timestamp resolution or when the
   * extra memory is undesirable. Disabling also clears the cache.
   * </p>
   *
   * @param useCacheIn true to cache parsed fluids (default), false to parse on every read
   */
  public static void setUseCache(boolean useCacheIn) {
    useCache = useCacheIn;
    if (!useCacheIn) {
      clearCache();
    }
  }

  /**
   * Returns whether parsed E300 fluid files are cached.
   *
   * @return true if caching is enabled
   */
  public static boolean isUseCache() {
    return useCache;
  }

  /**
   * Returns the maximum number of parsed E300 fluids retained by the cache.
   *
   * @return the cache capacity
   */
  public static int getMaxCacheSize() {
    return maxCacheSize;
  }

  /**
   * Sets the maximum number of parsed E300 fluids retained by the cache. The least recently used entries are evicted
   * once the cache exceeds this size.
   *
   * @param maxCacheSizeIn the cache capacity; must be at least 1
   * @throws IllegalArgumentException if {@code maxCacheSizeIn} is less than 1
   */
  public static void setMaxCacheSize(int maxCacheSizeIn) {
    if (maxCacheSizeIn < 1) {
      throw new IllegalArgumentException("maxCacheSize must be at least 1");
    }
    maxCacheSize = maxCacheSizeIn;
    synchronized (fluidCache) {
      java.util.Iterator<java.util.Map.Entry<String, SystemInterface>> it = fluidCache.entrySet().iterator();
      while (fluidCache.size() > maxCacheSizeIn && it.hasNext()) {
        it.next();
        it.remove();
      }
    }
  }

  /**
   * Clears the parsed E300 fluid cache.
   */
  public static void clearCache() {
    fluidCache.clear();
  }

  /**
   * Builds the cache key for an E300 file.
   *
   * <p>
   * {@link #pseudoName} is part of the key because it changes how components are named while the file is parsed. It is
   * read once here and passed through the whole read, so a concurrent change of the static field cannot mismatch a
   * cached entry with the prefix it was parsed under.
   * </p>
   *
   * @param file the E300 file being read; must exist
   * @param activePseudoName the pseudo-name prefix in force for this read
   * @return a key combining absolute path, last-modified timestamp, file length and the pseudo-name prefix
   */
  private static String cacheKey(File file, String activePseudoName) {
    return file.getAbsolutePath() + "|" + file.lastModified() + "|" + file.length() + "|" + activePseudoName;
  }

  /**
   * Maps common E300 component aliases to NeqSim database component names.
   *
   * @param name component name read from the E300 {@code CNAMES} section
   * @return NeqSim database component name, or {@code null} when the component should be treated as a characterized TBP
   * pseudo-fraction
   */
  private static String mapE300ComponentName(String name) {
    if (name == null) {
      return null;
    }
    String trimmedName = name.trim();
    String normalized = name.trim().replace(" ", "").replace("_", "").replace("-", "").toUpperCase();
    switch (normalized) {
    case "C1":
    case "METHANE":
      return "methane";
    case "C2":
    case "ETHANE":
      return "ethane";
    case "C3":
    case "PROPANE":
      return "propane";
    case "IC4":
    case "IBUTANE":
    case "ISOBUTANE":
      return "i-butane";
    case "C4":
    case "NC4":
    case "NBUTANE":
      return "n-butane";
    case "IC5":
    case "IPENTANE":
    case "ISOPENTANE":
      return "i-pentane";
    case "C5":
    case "NC5":
    case "NPENTANE":
      return "n-pentane";
    case "C6":
    case "NC6":
    case "NHEXANE":
      return "n-hexane";
    case "NC7":
    case "NHEPTANE":
      return "n-heptane";
    case "NC8":
    case "NOCTANE":
      return "n-octane";
    case "NC9":
    case "NNONANE":
      return "n-nonane";
    case "NC10":
    case "NDECANE":
      return "nC10";
    case "NC11":
      return "nC11";
    case "NC12":
      return "nC12";
    case "NC13":
      return "nC13";
    case "NC14":
      return "nC14";
    case "NC15":
      return "nC15";
    case "NC16":
      return "nC16";
    case "NC17":
      return "nC17";
    case "NC18":
      return "nC18";
    case "NC19":
      return "nC19";
    case "NC20":
      return "nC20";
    case "N2":
    case "NITROGEN":
      return "nitrogen";
    case "CO2":
    case "CARBONDIOXIDE":
      return "CO2";
    case "H2O":
    case "WATER":
      return "water";
    case "H2S":
    case "HYDROGENSULFIDE":
    case "HYDROGENSULPHIDE":
      return "H2S";
    case "H2":
    case "HYDROGEN":
      return "hydrogen";
    case "O2":
    case "OXYGEN":
      return "oxygen";
    case "AR":
    case "ARGON":
      return "argon";
    case "HE":
    case "HELIUM":
      return "helium";
    case "CO":
    case "CARBONMONOXIDE":
      return "CO";
    case "MEOH":
    case "METHANOL":
      return "methanol";
    case "MEG":
    case "EGLYCOL":
      return "MEG";
    case "DEG":
    case "DEGLYCOL":
      return "DEG";
    case "TEG":
    case "TEGLYCOL":
      return "TEG";
    case "BENZENE":
      return "benzene";
    case "TOLUENE":
      return "toluene";
    case "ETHYLBENZENE":
    case "EBENZENE":
      return "ethylbenzene";
    default:
      // Any other spelling of a database component (case, hyphens, synonyms). Bare Cn names (C7, C10 ...)
      // are characterized pseudo-fractions in E300 files and are not resolved.
      if (!normalized.matches("C\\d+") && neqsim.thermo.component.ComponentNameResolver.isKnownName(trimmedName)) {
        return neqsim.thermo.component.ComponentNameResolver.resolve(trimmedName);
      }
      return null;
    }
  }

  /**
   * setComposition.
   *
   * @param fluid a {@link neqsim.thermo.system.SystemInterface} object
   * @param inputFile a {@link java.lang.String} object
   * @param pseudoNameIn a {@link java.lang.String} object
   */
  public static void setComposition(SystemInterface fluid, String inputFile, String pseudoNameIn) {
    pseudoName = pseudoNameIn;
    setComposition(fluid, inputFile);
  }

  /**
   * setComposition.
   *
   * @param fluid a {@link neqsim.thermo.system.SystemInterface} object
   * @param inputFile a {@link java.lang.String} object
   */
  public static void setComposition(SystemInterface fluid, String inputFile) {
    try (BufferedReader br = Files.newBufferedReader(Paths.get(inputFile), StandardCharsets.UTF_8)) {
      String st;
      ArrayList<String> names = new ArrayList<String>();
      ArrayList<Double> ZI = new ArrayList<Double>();
      while ((st = br.readLine()) != null) {
        st = st.trim();
        if (st.equals("CNAMES")) {
          names.addAll(readNames(br));
        } else if (st.equals("ZI")) {
          readNumericRecord(br, st, ZI);
        }
      }
      if (!names.isEmpty()) {
        checkCount("ZI", names.size(), ZI);
      }
      double[] composition = ZI.stream().mapToDouble(Double::doubleValue).toArray();
      String nameDef = pseudoName.startsWith("_") ? pseudoName.substring(1) : pseudoName;
      fluid.setMolarCompositionOfNamedComponents(nameDef, composition);
    } catch (RuntimeException ex) {
      logger.error(ex.getMessage());
    } catch (Exception ex) {
      logger.error(ex.getMessage());
    }
  }

  /**
   * read.
   *
   * @param inputFile a {@link java.lang.String} object
   * @param pseudoNameIn a {@link java.lang.String} object
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public static SystemInterface read(String inputFile, String pseudoNameIn) {
    pseudoName = pseudoNameIn;
    return read(inputFile);
  }

  /**
   * Read an Eclipse E300 fluid file and load components into the supplied fluid system, ignoring the EOS keyword in the
   * file. This allows any NeqSim EOS (e.g. SystemPrLeeKeslerEos) to be used with an E300 composition file that was
   * written for a different EOS.
   *
   * <p>
   * Usage example:
   * </p>
   *
   * <pre>
   * SystemInterface fluid = new SystemPrLeeKeslerEos(288.15, 1.01325);
   * EclipseFluidReadWrite.read(e300Path, fluid);
   * </pre>
   *
   * @param inputFile a {@link java.lang.String} object — path to the E300 file
   * @param targetFluid a pre-created {@link neqsim.thermo.system.SystemInterface} to populate
   * @return the same {@code targetFluid} instance, now populated with components and BIPs
   * @throws java.lang.IllegalArgumentException if the input file cannot be read
   */
  public static SystemInterface read(String inputFile, SystemInterface targetFluid) {
    return readImpl(inputFile, targetFluid, false, false);
  }

  /**
   * read.
   *
   * @param inputFile a {@link java.lang.String} object
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface read(String inputFile) {
    return readImpl(inputFile, null, false, false);
  }

  /**
   * Reads a PR fluid and explicitly applies its OMEGAB section. Ordinary {@link #read(String)} retains the historical
   * behavior of ignoring that section, so existing imported-fluid results do not change. Use this method to reload a
   * fluid exported with covolume tuning. File EOS selection, naming, and other import behavior are unchanged.
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @return populated PR fluid with persistent covolume coefficients
   * @throws IllegalArgumentException if the file or supplied PR coefficients are invalid
   */
  public static SystemInterface readWithPrOmegaB(String inputFile) {
    return readImpl(inputFile, null, true, false);
  }

  /**
   * Reads a process input deck with ZI expressed as mole fractions. Legacy Java reads also accept relative amounts.
   *
   * @param inputFile path to the E300 file
   * @return imported fluid
   */
  public static SystemInterface readForProcess(String inputFile) {
    return readImpl(inputFile, null, null, false, true);
  }

  /**
   * Reads a self-contained process E300 deck directly from immutable bytes. The strict process rules are identical to
   * {@link #readForProcess(String)}. Input must be valid UTF-8, no larger than {@link #MAX_PROCESS_DECK_BYTES}, and no
   * host file is created or opened. Parsed byte decks are deliberately not added to the path cache.
   *
   * @param deckBytes complete E300 deck encoded as UTF-8
   * @return imported fluid independent of the supplied byte array
   * @throws IllegalArgumentException if the bytes are empty, oversized, malformed, or do not define a valid process
   * fluid
   */
  public static SystemInterface readForProcess(byte[] deckBytes) {
    if (deckBytes == null || deckBytes.length == 0) {
      throw new IllegalArgumentException("Embedded E300 deck must not be empty");
    }
    if (deckBytes.length > MAX_PROCESS_DECK_BYTES) {
      throw new IllegalArgumentException(
          "Embedded E300 deck contains " + deckBytes.length + " bytes, maximum is " + MAX_PROCESS_DECK_BYTES);
    }
    return readImpl(null, deckBytes.clone(), null, false, true);
  }

  /**
   * Reads quoted or bare names independently of record wrapping.
   *
   * @param reader input after CNAMES
   * @return component names in file order
   * @throws IOException on read failure
   */
  private static List<String> readNames(BufferedReader reader) throws IOException {
    List<String> names = new ArrayList<>();
    java.util.regex.Pattern token = java.util.regex.Pattern.compile("'([^']*)'|\"([^\"]*)\"|[^\\s'\"]+");
    for (String line : readKeywordRecord(reader)) {
      java.util.regex.Matcher match = token.matcher(line);
      int end = 0;
      while (match.find()) {
        if (!line.substring(end, match.start()).trim().isEmpty()) {
          throw new IllegalArgumentException("Malformed CNAMES entry: " + line);
        }
        String name = match.group(1) != null ? match.group(1) : match.group(2);
        if (name != null && name.trim().isEmpty()) {
          throw new IllegalArgumentException("Empty CNAMES entry");
        }
        names.add(name == null ? match.group() : name.trim());
        end = match.end();
      }
      if (end != line.length()) {
        throw new IllegalArgumentException("Malformed CNAMES entry: " + line);
      }
    }
    return names;
  }

  /**
   * Checks a required component array before constructing any phases.
   *
   * @param keyword array keyword
   * @param count expected component count
   * @param values parsed values
   */
  private static void checkCount(String keyword, int count, List<?> values) {
    if (values.size() != count) {
      throw new IllegalArgumentException(keyword + " contains " + values.size() + " entries, expected " + count);
    }
  }

  /**
   * Applies the component bound only to strict process imports. Legacy file APIs retain their historical range.
   *
   * @param count declared or parsed component count
   * @param requireFractions true for strict process input
   * @throws IllegalArgumentException if a strict process deck exceeds the supported bound
   */
  private static void checkProcessComponentLimit(int count, boolean requireFractions) {
    if (requireFractions && (count < 1 || count > MAX_PROCESS_COMPONENTS)) {
      throw new IllegalArgumentException(
          "Process E300 deck component count " + count + " must be between 1 and " + MAX_PROCESS_COMPONENTS);
    }
  }

  /**
   * Reads data lines in a keyword record. A slash after the last value terminates the record even when the next keyword
   * follows immediately. Blank lines and comment separators also end legacy records without a slash.
   *
   * @param reader reader positioned after the keyword
   * @return nonempty data lines with the delimiter and trailing comments removed
   * @throws IOException if the input cannot be read
   */
  private static List<String> readKeywordRecord(BufferedReader reader) throws IOException {
    List<String> values = new ArrayList<>();
    String line;
    while ((line = reader.readLine()) != null) {
      int comment = line.indexOf("--");
      String data = comment < 0 ? line : line.substring(0, comment);
      int slash = data.indexOf('/');
      String value = (slash < 0 ? data : data.substring(0, slash)).trim();
      if (value.isEmpty()) {
        break;
      }
      values.add(value);
      if (slash >= 0) {
        break;
      }
    }
    return values;
  }

  /**
   * Reads a numeric keyword array, preserving the component order.
   *
   * @param reader reader positioned after the keyword
   * @param keyword keyword name for parse diagnostics
   * @param values destination for the parsed numbers
   * @throws IOException if the input cannot be read
   */
  private static void readNumericRecord(BufferedReader reader, String keyword, List<Double> values) throws IOException {
    for (String line : readKeywordRecord(reader)) {
      for (String token : line.split("\\s+")) {
        try {
          values.add(Double.parseDouble(token));
        } catch (NumberFormatException ex) {
          throw new IllegalArgumentException("Invalid " + keyword + " value: " + token, ex);
        }
      }
    }
  }

  /**
   * Reads the lower triangular BIC record in row order, independent of line wrapping.
   *
   * @param reader reader positioned after BIC
   * @param count number of source components
   * @return symmetric matrix of binary interaction coefficients
   * @throws IOException if the input cannot be read
   */
  private static Double[][] readBicRecord(BufferedReader reader, int count) throws IOException {
    List<Double> values = new ArrayList<>();
    readNumericRecord(reader, "BIC", values);
    if (values.size() > (long) count * (count - 1) / 2) {
      throw new IllegalArgumentException("BIC requires the lower triangle for " + count + " components");
    }
    Double[][] matrix = new Double[count][count];
    int index = 0;
    for (int row = 0; row < count; row++) {
      matrix[row][row] = 0.0;
      for (int col = 0; col < row; col++) {
        matrix[row][col] = index < values.size() ? values.get(index++) : 0.0;
        matrix[col][row] = matrix[row][col];
      }
    }
    return matrix;
  }

  /**
   * Chooses the dimensionless shifts for the imported components. The existing surface-shift precedence applies equally
   * to positive, negative and zero entries.
   *
   * @param reservoir values supplied by SSHIFT (null for an absent keyword)
   * @param surface values supplied by SSHIFTS (null for an absent keyword)
   * @param count number of components in the source slate
   * @return selected shifts or null to retain the component defaults
   */
  private static List<Double> selectVolumeShifts(List<Double> reservoir, List<Double> surface, int count) {
    if (reservoir == null && surface == null) {
      logger.info("No SSHIFT or SSHIFTS in E300 input; using component volume-correction defaults");
      return null;
    }
    validateVolumeShifts("SSHIFT", reservoir, count);
    validateVolumeShifts("SSHIFTS", surface, count);
    return surface != null ? surface : reservoir;
  }

  /**
   * Checks that an explicit shift array is complete before any component is modified.
   *
   * @param keyword source keyword
   * @param values dimensionless shifts or null for an absent keyword
   * @param count source component count
   */
  private static void validateVolumeShifts(String keyword, List<Double> values, int count) {
    if (values != null && (values.size() != count || !values.stream().allMatch(Double::isFinite))) {
      throw new IllegalArgumentException(
          keyword + " requires one finite value for each of the " + count + " source components");
    }
  }

  /**
   * Applies an explicit E300 translation, including the exact unshifted case. For zero, the existing absolute override
   * distinguishes it from the legacy unset dimensionless coefficient in the cubic EOS models.
   *
   * @param component phase component to configure
   * @param shift source coefficient multiplying the EOS covolume
   */
  private static void applyVolumeShift(ComponentInterface component, double shift) {
    component.setVolumeCorrectionConst(shift);
    if (shift == 0.0) {
      component.setVolumeCorrection(0.0);
    }
  }

  /**
   * Reads the optional Peng-Robinson correction keyword that may follow the EOS keyword. A plain (1976) PR file carries
   * no correction keyword, so the line is only consumed when it actually is PRCORR or PRLKCORR.
   *
   * @param br the BufferedReader positioned just after the EOS value line
   * @return "PRCORR", "PRLKCORR" or null when no correction keyword is present
   * @throws IOException if an I/O error occurs
   */
  private static String readCorrectionKeyword(BufferedReader br) throws IOException {
    br.mark(4096);
    String line = br.readLine();
    if (line != null) {
      String corr = line.trim().replace("/", "").trim();
      if ("PRCORR".equals(corr) || "PRLKCORR".equals(corr)) {
        return corr;
      }
    }
    br.reset();
    return null;
  }

  /**
   * Internal implementation. If {@code forcedFluid} is non-null it is used as the target (EOS keyword in file is
   * ignored). Otherwise the EOS keyword drives fluid creation.
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param forcedFluid optional pre-created fluid to populate (null to auto-create from EOS keyword)
   * @param applyPrOmegaB whether to apply the OMEGAB section to PR components
   * @param requireFractions require normalized mole fractions for JSON process input
   * @return the populated fluid system
   */
  private static SystemInterface readImpl(String inputFile, SystemInterface forcedFluid, boolean applyPrOmegaB,
      boolean requireFractions) {
    return readImpl(inputFile, null, forcedFluid, applyPrOmegaB, requireFractions);
  }

  /**
   * Internal implementation for file-backed and in-memory process decks.
   *
   * @param inputFile source path, or null for an in-memory deck
   * @param deckBytes immutable deck bytes, or null for a file-backed read
   * @param forcedFluid optional pre-created fluid to populate
   * @param applyPrOmegaB whether to apply the OMEGAB section to PR components
   * @param requireFractions require normalized mole fractions and bounded component count
   * @return populated fluid system
   */
  private static SystemInterface readImpl(String inputFile, byte[] deckBytes, SystemInterface forcedFluid,
      boolean applyPrOmegaB, boolean requireFractions) {
    File file = deckBytes == null ? new File(inputFile) : null;
    if (file != null && !file.exists()) {
      throw new IllegalArgumentException(
          "Eclipse fluid file does not exist: " + inputFile + ". Provide a valid file path.");
    }
    if (file != null && !file.canRead()) {
      throw new IllegalArgumentException(
          "Eclipse fluid file cannot be read: " + inputFile + ". Check file permissions.");
    }

    // Serve repeated reads of an unchanged file from the parse cache. Only the auto-created
    // path is cacheable - when the caller supplies its own fluid the components must be added
    // to that exact instance. The pseudo-name prefix is snapshotted here so a concurrent change
    // of the static field cannot mismatch a cached entry with the prefix it was parsed under.
    String activePseudoName = pseudoName;
    boolean cacheable = file != null && forcedFluid == null && useCache;
    String key = cacheable
        ? cacheKey(file, activePseudoName) + (requireFractions ? ":fractions" : "")
            + (applyPrOmegaB ? ":with-pr-omegab" : "")
        : null;
    if (cacheable) {
      SystemInterface cached = fluidCache.get(key);
      if (cached != null) {
        return cached.clone();
      }
    }

    neqsim.thermo.system.SystemInterface fluid = (forcedFluid != null) ? forcedFluid
        : new neqsim.thermo.system.SystemSrkEos(288.15, ThermodynamicConstantsInterface.referencePressure);

    Double[][] kij = null;
    String source = file == null ? "embedded E300 deck" : "Eclipse fluid file " + inputFile;
    try (BufferedReader br = file == null
        ? new BufferedReader(new InputStreamReader(new ByteArrayInputStream(deckBytes),
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)))
        : Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
      String st;

      ArrayList<String> names = new ArrayList<String>();
      ArrayList<Double> TC = new ArrayList<Double>();
      ArrayList<Double> PC = new ArrayList<Double>();
      ArrayList<Double> ACF = new ArrayList<Double>();
      ArrayList<Double> MW = new ArrayList<Double>();
      List<Double> SSHIFT = null;
      List<Double> SSHIFTS = null;
      ArrayList<Double> TBOIL = new ArrayList<Double>();
      ArrayList<Double> VCRIT = new ArrayList<Double>();
      ArrayList<Double> VCRITVIS = new ArrayList<Double>();
      ArrayList<Double> PARACHOR = new ArrayList<Double>();
      ArrayList<Double> ZI = new ArrayList<Double>();
      ArrayList<Double> LBCCOEF = new ArrayList<Double>();
      ArrayList<Double> OMEGAA_list = new ArrayList<Double>();
      ArrayList<Double> OMEGAB_list = new ArrayList<Double>();
      boolean usePedersen = false;
      E300UnitSystem declaredUnits = null;
      String EOS;
      Integer declaredCount = null;
      while ((st = br.readLine()) != null) {
        st = st.trim();
        declaredUnits = E300UnitSystem.update(st, declaredUnits);

        // System.out.println("EOS " +EOS );
        if (st.trim().equals("EOS")) {
          String eosLine = br.readLine();
          if (eosLine == null) {
            break;
          }
          EOS = eosLine.trim().replace("/", "");
          if (forcedFluid == null) {
            // Only auto-create the fluid system when no target was forced by the
            // caller.
            if (EOS.contains("SRK")) {
              fluid = new neqsim.thermo.system.SystemSrkEos(288.15, ThermodynamicConstantsInterface.referencePressure);
            } else if (EOS.contains("PR")) {
              String corr = readCorrectionKeyword(br);
              if ("PRLKCORR".equals(corr)) {
                fluid = new neqsim.thermo.system.SystemPrLeeKeslerEos(288.15,
                    ThermodynamicConstantsInterface.referencePressure);
              } else if ("PRCORR".equals(corr)) {
                fluid = new neqsim.thermo.system.SystemPrEos1978(288.15,
                    ThermodynamicConstantsInterface.referencePressure);
              } else {
                fluid = new neqsim.thermo.system.SystemPrEos(288.15, ThermodynamicConstantsInterface.referencePressure);
              }
            } else {
              fluid = new neqsim.thermo.system.SystemPrEos(288.15, ThermodynamicConstantsInterface.referencePressure);
            }
          } else if (EOS.contains("PR")) {
            // Consume the PRCORR / PRLKCORR line, if present, so the reader stays in sync.
            readCorrectionKeyword(br);
          }
        }
        switch (st) {
        case "NCOMPS":
          List<String> count = readKeywordRecord(br);
          checkCount("NCOMPS", 1, count);
          declaredCount = Integer.valueOf(count.get(0));
          checkProcessComponentLimit(declaredCount, requireFractions);
          break;
        case "CNAMES":
          names.addAll(readNames(br));
          checkProcessComponentLimit(names.size(), requireFractions);
          break;
        case "TCRIT":
          readNumericRecord(br, st, TC);
          break;
        case "PCRIT":
          readNumericRecord(br, st, PC);
          break;
        case "ACF":
          readNumericRecord(br, st, ACF);
          break;
        case "MW":
          readNumericRecord(br, st, MW);
          break;
        case "TBOIL":
          readNumericRecord(br, st, TBOIL);
          break;
        case "VCRIT":
          readNumericRecord(br, st, VCRIT);
          break;
        case "PARACHOR":
          readNumericRecord(br, st, PARACHOR);
          break;
        case "ZI":
          readNumericRecord(br, st, ZI);
          break;
        case "OMEGAA":
          readNumericRecord(br, st, OMEGAA_list);
          break;
        case "OMEGAB":
          readNumericRecord(br, st, OMEGAB_list);
          break;
        case "LBCCOEF":
          readNumericRecord(br, st, LBCCOEF);
          break;
        case "SSHIFT":
          SSHIFT = new ArrayList<>();
          readNumericRecord(br, st, SSHIFT);
          break;
        case "SSHIFTS":
          SSHIFTS = new ArrayList<>();
          readNumericRecord(br, st, SSHIFTS);
          break;
        case "VCRITVIS":
          VCRITVIS.addAll(readViscosityCriticalVolumes(br));
          break;
        case "BIC":
          kij = readBicRecord(br, names.size());
          break;
        case "PEDERSEN":
          usePedersen = true;
          break;
        case "BICS":
        case "ZCRIT":
          readKeywordRecord(br);
          break;
        default:
          break;
        }
      }
      int n = names.size();
      if (declaredCount != null && declaredCount != n) {
        throw new IllegalArgumentException("NCOMPS " + declaredCount + " does not match CNAMES count " + n);
      }
      if (n == 0) {
        throw new IllegalArgumentException("Missing or empty CNAMES record");
      }
      checkCount("TCRIT", n, TC);
      checkCount("PCRIT", n, PC);
      checkCount("ACF", n, ACF);
      checkCount("MW", n, MW);
      checkCount("ZI", n, ZI);
      double total = 0.0;
      for (double fraction : ZI) {
        if (!Double.isFinite(fraction) || fraction < 0.0) {
          throw new IllegalArgumentException("Invalid ZI value: " + fraction);
        }
        total += fraction;
      }
      if (!Double.isFinite(total) || total <= 0.0 || (requireFractions && Math.abs(total - 1.0) > 1.0e-5)) {
        throw new IllegalArgumentException("Invalid ZI sum " + total + (requireFractions ? ", expected 1" : ""));
      }
      List<Double> shifts = selectVolumeShifts(SSHIFT, SSHIFTS, n);
      // Everything below this point works in K, bara and m3/kmol (cm3/mol for VCRIT).
      E300UnitSystem units = E300UnitSystem.orMetric(declaredUnits);
      TC = units.toKelvin(TC);
      PC = units.toBara(PC);
      TBOIL = units.toKelvin(TBOIL);
      VCRIT = vcritToCm3PerMol(VCRIT, units);
      VCRITVIS = units.toCubicMetrePerKmol(VCRITVIS);
      for (int counter = 0; counter < names.size(); counter++) {
        String name = mapE300ComponentName(names.get(counter));
        if (name != null) {
          fluid.addComponent(name, ZI.get(counter));
        } else {
          name = names.get(counter);
          Double stddensity = 0.5046 * MW.get(counter) / 1000.0 + 0.668468;
          fluid.addTBPfraction(name, ZI.get(counter), MW.get(counter) / 1000.0, stddensity);
          name = name + "_PC";
        }
        // fluid.addComponent(name, ZI.get(counter));
        for (int i = 0; i < fluid.getMaxNumberOfPhases(); i++) {
          // Preserve database water parameters only when the file omits both shift keywords.
          if ("water".equals(name) && shifts == null) {
            continue;
          }
          if (i == 0 && !fluid.getPhase(i).getComponent(name).isIsTBPfraction()) {
            checkAgainstDatabase(units, fluid.getPhase(i).getComponent(name), TC.get(counter), PC.get(counter));
          }
          fluid.getPhase(i).getComponent(name).setTC(TC.get(counter));
          fluid.getPhase(i).getComponent(name).setPC(PC.get(counter));
          fluid.getPhase(i).getComponent(name).setAcentricFactor(ACF.get(counter));
          fluid.getPhase(i).getComponent(name).setMolarMass(MW.get(counter) / 1000.0);
          if (TBOIL.size() > counter) {
            fluid.getPhase(i).getComponent(name).setNormalBoilingPoint(TBOIL.get(counter));
          }
          if (VCRIT.size() > counter) {
            fluid.getPhase(i).getComponent(name).setCriticalVolume(VCRIT.get(counter));
          }
          if (PARACHOR.size() > counter) {
            fluid.getPhase(i).getComponent(name).setParachorParameter(PARACHOR.get(counter));
          }
          if (shifts != null) {
            applyVolumeShift(fluid.getPhase(i).getComponent(name), shifts.get(counter));
          }
          fluid.getPhase(i).getComponent(name).setRacketZ(0.29056 - 0.08775 * ACF.get(counter));
        }
        if (fluid.getPhase(0).getComponent(name).isIsTBPfraction()) {
          fluid.changeComponentName(name, names.get(counter).replaceAll("_PC", "") + activePseudoName);
        } else {
        }
      }

      fluid.setMixingRule(2);
      fluid.useVolumeCorrection(true);
      fluid.init(0);
      // Apply per-component OmegaA overrides when OMEGAA section was present in the
      // file.
      // setOmegaA() stores the value so calca() uses it in every subsequent init()
      // call.
      if (!OMEGAA_list.isEmpty()) {
        for (int phaseNum = 0; phaseNum < fluid.getMaxNumberOfPhases(); phaseNum++) {
          for (int k = 0; k < names.size() && k < OMEGAA_list.size(); k++) {
            neqsim.thermo.component.ComponentEos comp = (neqsim.thermo.component.ComponentEos) fluid.getPhase(phaseNum)
                .getComponent(k);
            comp.setOmegaA(OMEGAA_list.get(k));
          }
        }
        // Re-init so calca() runs with the new OmegaA values.
        fluid.init(0);
      }
      if (applyPrOmegaB) {
        applyPrOmegaB(fluid, OMEGAB_list, names.size());
      }
      if (kij == null) {
        kij = new Double[names.size()][names.size()];
        for (Double[] row : kij) {
          Arrays.fill(row, 0.0);
        }
      }
      for (int i = 0; i < names.size(); i++) {
        for (int j = i; j < names.size(); j++) {
          for (int phaseNum = 0; phaseNum < fluid.getMaxNumberOfPhases(); phaseNum++) {
            ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(i, j,
                kij[i][j].doubleValue());
            ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(j, i,
                kij[i][j]);
          }
        }
      }

      // Apply LBC viscosity model if LBCCOEF was found
      if (LBCCOEF.size() >= 5) {
        double[] lbcParams = new double[5];
        for (int i = 0; i < 5; i++) {
          lbcParams[i] = LBCCOEF.get(i);
        }
        applyLBCViscosityModel(fluid, lbcParams);
      } else if (usePedersen) {
        // Apply Pedersen (PFCT) viscosity model if PEDERSEN keyword was found
        applyPFCTViscosityModel(fluid);
      }
      if (!VCRITVIS.isEmpty() && (LBCCOEF.size() >= 5 || !usePedersen)) {
        applyLbcCriticalVolumes(fluid, VCRITVIS, names.size());
      } else if (LBCCOEF.size() >= 5) {
        applyVcritAsLbcCriticalVolumes(fluid, VCRIT, names.size());
      }

      // Enable the multi-phase (VLLE) flash when the fluid contains water. A
      // water + hydrocarbon system is liquid-liquid immiscible, and the default
      // two-phase (vapour-liquid) flash can converge to a spurious higher-Gibbs
      // solution that places the water-rich phase on the vapour EOS root
      // (density ~20 kg/m3, Z > 1 at elevated pressure) instead of the correct
      // aqueous liquid root (density ~1000). Enabling the multi-phase check
      // triggers the proper stability analysis, so every downstream unit
      // operation (each of which clones this fluid) performs a correct
      // three-phase (gas / oil / aqueous) flash. This mirrors the
      // addWater(...) read path, which already enables it.
      boolean fluidHasWater = false;
      String[] componentNames = fluid.getComponentNames();
      if (componentNames != null) {
        for (int i = 0; i < componentNames.length; i++) {
          if ("water".equalsIgnoreCase(componentNames[i])) {
            fluidHasWater = true;
            break;
          }
        }
      }
      if (fluidHasWater) {
        fluid.setMultiPhaseCheck(true);
      }
    } catch (IOException ex) {
      throw new IllegalArgumentException("Failed to read " + source + ". " + ex.getMessage(), ex);
    } catch (Exception ex) {
      throw new IllegalArgumentException("Error parsing " + source + ". " + ex.getMessage(), ex);
    }
    if (cacheable) {
      fluidCache.put(key, fluid.clone());
    }
    return fluid;
  }

  /**
   * Read an Eclipse E300 fluid file and optionally add a water component.
   *
   * <p>
   * When {@code addWater} is true and the fluid does not already contain water, a water component is added with zero
   * mole fraction and binary interaction parameters (kij) of 0.5 against all other components. This matches the water
   * parameterization used in PVTsim-generated E300 files (e.g., osebergfluid_water.e300). Multi-phase check is also
   * enabled so that an aqueous phase can form.
   * </p>
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param addWater if true, add a water component with default kij = 0.5
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface read(String inputFile, boolean addWater) {
    return read(inputFile, addWater, 0.5);
  }

  /**
   * Read an Eclipse E300 fluid file and optionally add a water component with a custom kij value.
   *
   * <p>
   * When {@code addWater} is true and the fluid does not already contain water, a water component is added with zero
   * mole fraction and the specified binary interaction parameter (kij) against all other components. Multi-phase check
   * is enabled so that an aqueous phase can form.
   * </p>
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param addWater if true, add a water component
   * @param waterKij binary interaction parameter between water and all other components (typical value: 0.5)
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface read(String inputFile, boolean addWater, double waterKij) {
    SystemInterface fluid = read(inputFile);
    if (addWater) {
      addWaterToFluid(fluid, waterKij);
    }
    return fluid;
  }

  /**
   * Read an Eclipse E300 fluid file with a pseudo-name suffix and optionally add a water component.
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param pseudoNameIn pseudo-name suffix appended to pseudo-component names
   * @param addWater if true, add a water component with default kij = 0.5
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface read(String inputFile, String pseudoNameIn, boolean addWater) {
    return read(inputFile, pseudoNameIn, addWater, 0.5);
  }

  /**
   * Read an Eclipse E300 fluid file with a pseudo-name suffix and optionally add a water component with a custom kij
   * value.
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param pseudoNameIn pseudo-name suffix appended to pseudo-component names
   * @param addWater if true, add a water component
   * @param waterKij binary interaction parameter between water and all other components
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface read(String inputFile, String pseudoNameIn, boolean addWater, double waterKij) {
    pseudoName = pseudoNameIn;
    SystemInterface fluid = read(inputFile);
    if (addWater) {
      addWaterToFluid(fluid, waterKij);
    }
    return fluid;
  }

  /**
   * Add a water component to an existing fluid with specified binary interaction parameters.
   *
   * <p>
   * This method adds water as a component with zero mole fraction to a fluid that was typically read from an E300 file
   * without water. The water component is added with standard NeqSim water properties from the component database, a
   * specified kij value against all other components (default: 0.5), a volume correction constant of 0.084004, and a
   * parachor parameter of 10.0 (matching PVTsim water calibration). Multi-phase check is enabled so that an aqueous
   * phase can be identified.
   * </p>
   * <p>
   * If the fluid already contains a water component, this method does nothing.
   * </p>
   *
   * @param fluid the fluid to add water to
   * @param waterKij binary interaction parameter between water and all other components (typical value: 0.5)
   */
  public static void addWaterToFluid(SystemInterface fluid, double waterKij) {
    if (fluid.hasComponent("water")) {
      logger.info("Fluid already contains water component, skipping water addition");
      return;
    }

    int nComps = fluid.getNumberOfComponents();

    // Save existing kij values before modifying the mixing rule
    double[][] savedKij = new double[nComps][nComps];
    for (int i = 0; i < nComps; i++) {
      for (int j = 0; j < nComps; j++) {
        savedKij[i][j] = ((PhaseEosInterface) fluid.getPhase(0)).getEosMixingRule().getBinaryInteractionParameter(i, j);
      }
    }

    // Add water component with zero mole fraction
    fluid.addComponent("water", 0.0);

    // Set water-specific volume correction and parachor matching PVTsim
    // parameterization
    for (int phaseIdx = 0; phaseIdx < fluid.getMaxNumberOfPhases(); phaseIdx++) {
      fluid.getPhase(phaseIdx).getComponent("water").setVolumeCorrectionConst(0.084004);
      fluid.getPhase(phaseIdx).getComponent("water").setParachorParameter(10.0);
    }

    // Re-initialize mixing rule to include the new water component
    fluid.setMixingRule(2);
    fluid.useVolumeCorrection(true);
    fluid.init(0);

    // Restore original kij values for all non-water component pairs
    for (int i = 0; i < nComps; i++) {
      for (int j = i; j < nComps; j++) {
        for (int phaseNum = 0; phaseNum < fluid.getMaxNumberOfPhases(); phaseNum++) {
          ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(i, j,
              savedKij[i][j]);
          ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(j, i,
              savedKij[i][j]);
        }
      }
    }

    // Set water kij with all other components
    int waterIdx = nComps; // water was added as the last component
    for (int i = 0; i < nComps; i++) {
      for (int phaseNum = 0; phaseNum < fluid.getMaxNumberOfPhases(); phaseNum++) {
        ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(i, waterIdx,
            waterKij);
        ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(waterIdx, i,
            waterKij);
      }
    }

    fluid.setMultiPhaseCheck(true);
  }

  /**
   * read.
   *
   * @param inputFile a {@link java.lang.String} object representing the path to the input file
   * @param fluidNames an array of {@link java.lang.String} objects representing the names of the fluids
   * @return a {@link neqsim.thermo.system.SystemInterface} object representing the thermodynamic system
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface read(String inputFile, String[] fluidNames) {
    return readReplicated(inputFile, fluidNames, false);
  }

  /**
   * Reads replicated named PR fluids while applying the source OMEGAB section to every component block.
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param fluidNames names for replicated source fluids
   * @return populated fluid with persistent per-component PR covolume coefficients
   * @throws IllegalArgumentException if the file or supplied PR coefficients are invalid
   */
  public static SystemInterface readWithPrOmegaB(String inputFile, String[] fluidNames) {
    return readReplicated(inputFile, fluidNames, true);
  }

  /**
   * Reads replicated named fluid blocks with optional PR covolume tuning.
   *
   * @param inputFile path to the Eclipse E300 fluid file
   * @param fluidNames names for replicated source fluids
   * @param applyPrOmegaB whether to apply the OMEGAB section to PR components
   * @return populated fluid with replicated components and BIPs
   * @throws IllegalArgumentException if the file or supplied PR coefficients are invalid
   */
  private static SystemInterface readReplicated(String inputFile, String[] fluidNames, boolean applyPrOmegaB) {
    File file = new File(inputFile);
    if (!file.exists()) {
      throw new IllegalArgumentException(
          "Eclipse fluid file does not exist: " + inputFile + ". Provide a valid file path.");
    }
    if (!file.canRead()) {
      throw new IllegalArgumentException(
          "Eclipse fluid file cannot be read: " + inputFile + ". Check file permissions.");
    }

    neqsim.thermo.system.SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(288.15,
        ThermodynamicConstantsInterface.referencePressure);

    Double[][] kij = null;
    try (BufferedReader br = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
      String st;

      ArrayList<String> names = new ArrayList<String>();
      ArrayList<Double> TC = new ArrayList<Double>();
      ArrayList<Double> PC = new ArrayList<Double>();
      ArrayList<Double> ACF = new ArrayList<Double>();
      ArrayList<Double> MW = new ArrayList<Double>();
      List<Double> SSHIFT = null;
      List<Double> SSHIFTS = null;
      ArrayList<Double> TBOIL = new ArrayList<Double>();
      ArrayList<Double> VCRIT = new ArrayList<Double>();
      ArrayList<Double> VCRITVIS = new ArrayList<Double>();
      ArrayList<Double> PARACHOR = new ArrayList<Double>();
      ArrayList<Double> ZI = new ArrayList<Double>();
      ArrayList<Double> LBCCOEF = new ArrayList<Double>();
      ArrayList<Double> OMEGAA_list = new ArrayList<Double>();
      ArrayList<Double> OMEGAB_list = new ArrayList<Double>();
      boolean usePedersen = false;
      E300UnitSystem declaredUnits = null;
      String EOS;
      while ((st = br.readLine()) != null) {
        st = st.trim();
        declaredUnits = E300UnitSystem.update(st, declaredUnits);
        // System.out.println("EOS " +EOS );
        if (st.equals("EOS")) {
          st = st.trim();
          EOS = br.readLine().trim().replace("/", "");
          if (EOS.contains("SRK")) {
            fluid = new neqsim.thermo.system.SystemSrkEos(288.15, ThermodynamicConstantsInterface.referencePressure);
          } else if (EOS.contains("PR")) {
            String corr = readCorrectionKeyword(br);
            if ("PRLKCORR".equals(corr)) {
              fluid = new neqsim.thermo.system.SystemPrLeeKeslerEos(288.15,
                  ThermodynamicConstantsInterface.referencePressure);
            } else if ("PRCORR".equals(corr)) {
              fluid = new neqsim.thermo.system.SystemPrEos1978(288.15,
                  ThermodynamicConstantsInterface.referencePressure);
            } else {
              fluid = new neqsim.thermo.system.SystemPrEos(288.15, ThermodynamicConstantsInterface.referencePressure);
            }
          } else {
            fluid = new neqsim.thermo.system.SystemPrEos(288.15, ThermodynamicConstantsInterface.referencePressure);
          }
        }
        switch (st) {
        case "CNAMES":
          names.addAll(readNames(br));
          break;
        case "TCRIT":
          readNumericRecord(br, st, TC);
          break;
        case "PCRIT":
          readNumericRecord(br, st, PC);
          break;
        case "ACF":
          readNumericRecord(br, st, ACF);
          break;
        case "MW":
          readNumericRecord(br, st, MW);
          break;
        case "TBOIL":
          readNumericRecord(br, st, TBOIL);
          break;
        case "VCRIT":
          readNumericRecord(br, st, VCRIT);
          break;
        case "PARACHOR":
          readNumericRecord(br, st, PARACHOR);
          break;
        case "ZI":
          readNumericRecord(br, st, ZI);
          break;
        case "OMEGAA":
          readNumericRecord(br, st, OMEGAA_list);
          break;
        case "OMEGAB":
          readNumericRecord(br, st, OMEGAB_list);
          break;
        case "LBCCOEF":
          readNumericRecord(br, st, LBCCOEF);
          break;
        case "SSHIFT":
          SSHIFT = new ArrayList<>();
          readNumericRecord(br, st, SSHIFT);
          break;
        case "SSHIFTS":
          SSHIFTS = new ArrayList<>();
          readNumericRecord(br, st, SSHIFTS);
          break;
        case "VCRITVIS":
          VCRITVIS.addAll(readViscosityCriticalVolumes(br));
          break;
        case "BIC":
          kij = readBicRecord(br, names.size());
          break;
        case "PEDERSEN":
          usePedersen = true;
          break;
        case "BICS":
        case "ZCRIT":
          readKeywordRecord(br);
          break;
        default:
          break;
        }
      }

      List<Double> shifts = selectVolumeShifts(SSHIFT, SSHIFTS, names.size());
      // Everything below this point works in K, bara and m3/kmol (cm3/mol for VCRIT).
      E300UnitSystem units = E300UnitSystem.orMetric(declaredUnits);
      TC = units.toKelvin(TC);
      PC = units.toBara(PC);
      TBOIL = units.toKelvin(TBOIL);
      VCRIT = vcritToCm3PerMol(VCRIT, units);
      VCRITVIS = units.toCubicMetrePerKmol(VCRITVIS);
      for (String fluidName : fluidNames) {
        for (int counter = 0; counter < names.size(); counter++) {
          String name = mapE300ComponentName(names.get(counter));
          if (name != null) {
            fluid.addComponent(name, ZI.get(counter));
          } else {
            name = names.get(counter);
            Double stddensity = 0.5046 * MW.get(counter) / 1000.0 + 0.668468;
            fluid.addTBPfraction(name, ZI.get(counter), MW.get(counter) / 1000.0, stddensity);
            name = name + "_PC";
          }
          // fluid.addComponent(name, ZI.get(counter));
          for (int i = 0; i < fluid.getMaxNumberOfPhases(); i++) {
            // Preserve database water parameters only when the file omits both shift keywords.
            if ("water".equals(name) && shifts == null) {
              continue;
            }
            if (i == 0 && !fluid.getPhase(i).getComponent(name).isIsTBPfraction()) {
              checkAgainstDatabase(units, fluid.getPhase(i).getComponent(name), TC.get(counter), PC.get(counter));
            }
            fluid.getPhase(i).getComponent(name).setTC(TC.get(counter));
            fluid.getPhase(i).getComponent(name).setPC(PC.get(counter));
            fluid.getPhase(i).getComponent(name).setAcentricFactor(ACF.get(counter));
            fluid.getPhase(i).getComponent(name).setMolarMass(MW.get(counter) / 1000.0);
            fluid.getPhase(i).getComponent(name).setNormalBoilingPoint(TBOIL.get(counter));
            fluid.getPhase(i).getComponent(name).setCriticalVolume(VCRIT.get(counter));
            fluid.getPhase(i).getComponent(name).setParachorParameter(PARACHOR.get(counter));
            if (shifts != null) {
              applyVolumeShift(fluid.getPhase(i).getComponent(name), shifts.get(counter));
            }
            fluid.getPhase(i).getComponent(name).setRacketZ(0.29056 - 0.08775 * ACF.get(counter));
          }

          fluid.changeComponentName(name, name + "_" + fluidName);
        }
      }

      fluid.setMixingRule(2);
      fluid.useVolumeCorrection(true);
      fluid.init(0);
      // Apply per-component OmegaA overrides when OMEGAA section was present.
      if (!OMEGAA_list.isEmpty()) {
        for (int phaseNum = 0; phaseNum < fluid.getMaxNumberOfPhases(); phaseNum++) {
          for (int componentIndex = 0; componentIndex < fluid.getNumberOfComponents(); componentIndex++) {
            int baseIndex = componentIndex % names.size();
            if (baseIndex < OMEGAA_list.size()) {
              neqsim.thermo.component.ComponentEos comp = (neqsim.thermo.component.ComponentEos) fluid
                  .getPhase(phaseNum).getComponent(componentIndex);
              comp.setOmegaA(OMEGAA_list.get(baseIndex));
            }
          }
        }
        fluid.init(0);
      }
      if (applyPrOmegaB) {
        applyPrOmegaB(fluid, OMEGAB_list, names.size());
      }

      int nCompsPerFluid = names.size(); // base number of components
      int nFluids = fluidNames.length; // number of times you replicate

      // We end up with N * nFluids total components in the fluid
      // Suppose we want to replicate the same kij block for each fluid
      // and across the same fluid. Typically you'd do:
      if (kij == null) {
        kij = new Double[nCompsPerFluid][nCompsPerFluid];
        for (Double[] row : kij) {
          Arrays.fill(row, 0.0);
        }
      }
      for (int i = 0; i < nCompsPerFluid * nFluids; i++) {
        // Map each replicated component back to its base component index.
        int baseIndexI = i % nCompsPerFluid;

        for (int j = 0; j < nCompsPerFluid * nFluids; j++) {
          int baseIndexJ = j % nCompsPerFluid;

          // Then, to replicate the original kij,
          // we just pick the old kij[baseIndexI][baseIndexJ].
          // System.out.println("i: " + i + " j: " + j);
          // System.out.println("baseIndexI: " + baseIndexI + " baseIndexJ: " +
          // baseIndexJ);
          double kijVal = kij[baseIndexI][baseIndexJ];

          // Finally set it in the fluid

          for (int phaseNum = 0; phaseNum < fluid.getMaxNumberOfPhases(); phaseNum++) {
            ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(i, j,
                kijVal);
            ((PhaseEosInterface) fluid.getPhase(phaseNum)).getEosMixingRule().setBinaryInteractionParameter(j, i,
                kijVal);
          }
        }
      }

      // Apply LBC viscosity model if LBCCOEF was found
      if (LBCCOEF.size() >= 5) {
        double[] lbcParams = new double[5];
        for (int i = 0; i < 5; i++) {
          lbcParams[i] = LBCCOEF.get(i);
        }
        applyLBCViscosityModel(fluid, lbcParams);
      } else if (usePedersen) {
        // Apply Pedersen (PFCT) viscosity model if PEDERSEN keyword was found
        applyPFCTViscosityModel(fluid);
      }
      if (!VCRITVIS.isEmpty() && (LBCCOEF.size() >= 5 || !usePedersen)) {
        applyLbcCriticalVolumes(fluid, VCRITVIS, names.size());
      } else if (LBCCOEF.size() >= 5) {
        applyVcritAsLbcCriticalVolumes(fluid, VCRIT, names.size());
      }
      for (String componentName : names) {
        if ("water".equals(mapE300ComponentName(componentName))) {
          fluid.setMultiPhaseCheck(true);
          break;
        }
      }
    } catch (IOException ex) {
      throw new IllegalArgumentException("Failed to read Eclipse fluid file: " + inputFile + ". " + ex.getMessage(),
          ex);
    } catch (Exception ex) {
      throw new IllegalArgumentException("Error parsing Eclipse fluid file: " + inputFile + ". " + ex.getMessage(), ex);
    }
    return fluid;
  }

  /**
   * readE300File.
   *
   * @param inputFile a {@link java.lang.String} object
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   * @throws java.lang.IllegalArgumentException if the input file does not exist or cannot be read
   */
  public static SystemInterface readE300File(String inputFile) {
    File file = new File(inputFile);
    if (!file.exists()) {
      throw new IllegalArgumentException(
          "E300 fluid file does not exist: " + inputFile + ". Provide a valid file path.");
    }
    if (!file.canRead()) {
      throw new IllegalArgumentException("E300 fluid file cannot be read: " + inputFile + ". Check file permissions.");
    }

    neqsim.thermo.system.SystemInterface fluid = new neqsim.thermo.system.SystemSrkEos(288.15,
        ThermodynamicConstantsInterface.referencePressure);

    try (BufferedReader br = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
      String line;
      ArrayList<String> names = new ArrayList<>();
      ArrayList<Double> TC = new ArrayList<>();
      ArrayList<Double> PC = new ArrayList<>();
      ArrayList<Double> ACF = new ArrayList<>();
      ArrayList<Double> MW = new ArrayList<>();
      ArrayList<Double> ZI = new ArrayList<>();
      List<Double> reservoirShifts = null;
      List<Double> surfaceShifts = null;
      E300UnitSystem declaredUnits = null;
      while ((line = br.readLine()) != null) {
        String keyword = line.trim();
        declaredUnits = E300UnitSystem.update(keyword, declaredUnits);
        switch (keyword) {
        case "CNAMES":
          names.addAll(readNames(br));
          break;
        case "TCRIT":
          readNumericRecord(br, keyword, TC);
          break;
        case "PCRIT":
          readNumericRecord(br, keyword, PC);
          break;
        case "ACF":
          readNumericRecord(br, keyword, ACF);
          break;
        case "MW":
          readNumericRecord(br, keyword, MW);
          break;
        case "ZI":
          readNumericRecord(br, keyword, ZI);
          break;
        case "SSHIFT":
          reservoirShifts = new ArrayList<>();
          readNumericRecord(br, keyword, reservoirShifts);
          break;
        case "SSHIFTS":
          surfaceShifts = new ArrayList<>();
          readNumericRecord(br, keyword, surfaceShifts);
          break;
        default:
          break;
        }
      }
      List<Double> shifts = selectVolumeShifts(reservoirShifts, surfaceShifts, names.size());
      E300UnitSystem units = E300UnitSystem.orMetric(declaredUnits);
      TC = units.toKelvin(TC);
      PC = units.toBara(PC);

      // Add components to the fluid
      for (int i = 0; i < names.size(); i++) {
        String name = names.get(i);
        double zi = ZI.get(i);
        fluid.addComponent(name, zi);
        checkAgainstDatabase(units, fluid.getPhase(0).getComponent(name), TC.get(i), PC.get(i));

        for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
          fluid.getPhase(phase).getComponent(name).setTC(TC.get(i));
          fluid.getPhase(phase).getComponent(name).setPC(PC.get(i));
          fluid.getPhase(phase).getComponent(name).setAcentricFactor(ACF.get(i));
          fluid.getPhase(phase).getComponent(name).setMolarMass(MW.get(i) / 1000.0);
          if (shifts != null) {
            applyVolumeShift(fluid.getPhase(phase).getComponent(name), shifts.get(i));
          }
        }
      }

      fluid.setMixingRule(2);
      fluid.useVolumeCorrection(true);
      fluid.init(0);
    } catch (IOException ex) {
      throw new IllegalArgumentException("Failed to read E300 file: " + inputFile + ". " + ex.getMessage(), ex);
    } catch (Exception ex) {
      throw new IllegalArgumentException("Error parsing E300 file: " + inputFile + ". " + ex.getMessage(), ex);
    }

    return fluid;
  }

  /**
   * Write a NeqSim fluid to Eclipse E300 compositional EOS file format.
   *
   * <p>
   * The exported file contains all EOS parameters needed to recreate the fluid in Eclipse 300 or read it back into
   * NeqSim, including: component names, critical properties, acentric factors, molecular weights, volume shifts,
   * parachors, mole fractions, and binary interaction coefficients.
   * </p>
   *
   * @param fluid the fluid to export
   * @param outputFile path to output file (e.g., "myfluid.e300")
   * @throws IOException if writing fails
   */
  public static void write(SystemInterface fluid, String outputFile) throws IOException {
    write(fluid, Paths.get(outputFile), 100.0);
  }

  /**
   * Write a NeqSim fluid to Eclipse E300 compositional EOS file format.
   *
   * @param fluid the fluid to export
   * @param outputFile path to output file
   * @param reservoirTempC reservoir temperature in Celsius for RTEMP keyword
   * @throws IOException if writing fails
   */
  public static void write(SystemInterface fluid, String outputFile, double reservoirTempC) throws IOException {
    write(fluid, Paths.get(outputFile), reservoirTempC);
  }

  /**
   * Write a NeqSim fluid to Eclipse E300 compositional EOS file format.
   *
   * @param fluid the fluid to export
   * @param outputPath output file path
   * @param reservoirTempC reservoir temperature in Celsius
   * @throws IOException if writing fails
   */
  public static void write(SystemInterface fluid, Path outputPath, double reservoirTempC) throws IOException {
    double[] shifts = exportVolumeShifts(fluid);
    try (BufferedWriter writer = Files.newBufferedWriter(outputPath, StandardCharsets.UTF_8)) {
      writeToWriter(fluid, writer, reservoirTempC, shifts);
    }
  }

  /**
   * Convert a NeqSim fluid to Eclipse E300 format string.
   *
   * @param fluid the fluid to export
   * @return E300 format content as string
   */
  public static String toE300String(SystemInterface fluid) {
    return toE300String(fluid, 100.0);
  }

  /**
   * Convert a NeqSim fluid to Eclipse E300 format string.
   *
   * Fresh TBP fluids with non-finite shifts are initialized on a copy before export.
   *
   * @param fluid the fluid to export
   * @param reservoirTempC reservoir temperature in Celsius
   * @return E300 format content as string
   * @throws IllegalArgumentException if an SSHIFT remains non-finite after initialization
   */
  public static String toE300String(SystemInterface fluid, double reservoirTempC) {
    StringBuilder sb = new StringBuilder();
    try {
      writeToWriter(fluid, new java.io.StringWriter() {
        @Override
        public void write(String str) {
          sb.append(str);
        }

        @Override
        public void write(String str, int off, int len) {
          sb.append(str, off, off + len);
        }
      }, reservoirTempC, exportVolumeShifts(fluid));
    } catch (IOException e) {
      logger.error("Error converting fluid to E300 string: " + e.getMessage(), e);
    }
    return sb.toString();
  }

  /**
   * Internal method to write E300 content to a Writer.
   *
   * @param fluid the fluid to export
   * @param writer output writer
   * @param reservoirTempC reservoir temperature in Celsius
   * @param shifts finite dimensionless component translations for both shift records
   * @throws IOException if writing fails
   */
  private static void writeToWriter(SystemInterface fluid, java.io.Writer writer, double reservoirTempC,
      double[] shifts) throws IOException {
    int nComps = fluid.getNumberOfComponents();
    String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));

    // Header
    writer.write("-- Eclipse 300 Compositional EOS File\n");
    writer.write("-- Generated by NeqSim on " + timestamp + "\n");
    writer.write("-- EOS: " + getEOSType(fluid) + "\n");
    writer.write("--\n");

    // Units
    writer.write("METRIC\n");

    // Number of components
    writer.write("-- Number of components:\n");
    writer.write("NCOMPS\n");
    writer.write(nComps + " /\n");

    // Equation of state - detect from fluid class name
    writer.write("-- Equation of state\n");
    writer.write("EOS\n");
    String eosType = getEOSType(fluid);
    // PR-LK and PR-1978 are written as "PR" in the EOS line (same family) and are
    // distinguished by the following PRLKCORR / PRCORR keyword.
    String eosLine = eosType.startsWith("PR") ? "PR" : eosType;
    writer.write(eosLine + " /\n");

    // Correction keyword for Peng-Robinson variants. A plain (1976) PR fluid gets
    // no correction keyword - writing PRCORR there would read back as PR-1978.
    if ("PR-LK".equals(eosType)) {
      writer.write("PRLKCORR\n");
    } else if ("PR-1978".equals(eosType)) {
      writer.write("PRCORR\n");
    }

    // Reservoir temperature
    writer.write("-- Reservoir temperature (C)\n");
    writer.write("RTEMP\n");
    writer.write(String.format(java.util.Locale.US, "    %.2f /", reservoirTempC) + "\n");

    // Standard conditions
    writer.write("-- Standard Conditions (C and bara)\n");
    writer.write("STCOND\n");
    writer.write("   15.00000    1.01325  /\n");

    // Component names
    writer.write("-- Component names\n");
    writer.write("CNAMES\n");
    for (int i = 0; i < nComps; i++) {
      String name = shortenComponentName(fluid.getComponent(i).getComponentName());
      writer.write(name + "\n");
    }
    writer.write("/\n");

    // Critical temperatures (K)
    writer.write("-- Tc (K)\n");
    writer.write("TCRIT\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.3f", fluid.getComponent(i).getTC()) + "\n");
    }
    writer.write("/\n");

    // Critical pressures (bar)
    writer.write("-- Pc (Bar)\n");
    writer.write("PCRIT\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.4f", fluid.getComponent(i).getPC()) + "\n");
    }
    writer.write("/\n");

    // Acentric factors
    writer.write("-- Omega\n");
    writer.write("ACF\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.5f", fluid.getComponent(i).getAcentricFactor()) + "\n");
    }
    writer.write("/\n");

    // OmegaA EOS parameter — use per-component override when available
    writer.write("-- OmegaA\n");
    writer.write("OMEGAA\n");
    double omegaADefault = eosType.startsWith("PR") ? 0.45724 : 0.42748;
    for (int i = 0; i < nComps; i++) {
      double omegaAVal = omegaADefault;
      if (fluid.getComponent(i) instanceof ComponentEos) {
        ComponentEos ce = (ComponentEos) fluid.getComponent(i);
        if (ce.hasOmegaAOverride()) {
          omegaAVal = ce.getOmegaAOverride();
        }
      }
      writer.write(String.format(java.util.Locale.US, "     %.8f", omegaAVal) + "\n");
    }
    writer.write("/\n");

    // OmegaB EOS parameter
    writer.write("-- OmegaB\n");
    writer.write("OMEGAB\n");
    double omegaBDefault = eosType.startsWith("PR") ? 0.07780 : 0.08664;
    boolean hasPrOmegaBOverrides = false;
    if (eosType.startsWith("PR")) {
      for (int i = 0; i < nComps; i++) {
        if (fluid.getComponent(i) instanceof ComponentPR && ((ComponentPR) fluid.getComponent(i)).hasOmegaBOverride()) {
          hasPrOmegaBOverrides = true;
          break;
        }
      }
    }
    for (int i = 0; i < nComps; i++) {
      if (hasPrOmegaBOverrides && fluid.getComponent(i) instanceof ComponentPR) {
        writer.write("     " + Double.toString(((ComponentPR) fluid.getComponent(i)).getOmegaB()) + "\n");
      } else {
        writer.write(String.format(java.util.Locale.US, "     %.5f", omegaBDefault) + "\n");
      }
    }
    writer.write("/\n");

    // Molecular weights (g/mol)
    writer.write("-- Molecular Weight (g/mol)\n");
    writer.write("MW\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.4f", fluid.getComponent(i).getMolarMass() * 1000.0) + "\n");
    }
    writer.write("/\n");

    // Normal boiling points (K)
    writer.write("-- Normal Boiling Point (K)\n");
    writer.write("TBOIL\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.3f", fluid.getComponent(i).getNormalBoilingPoint()) + "\n");
    }
    writer.write("/\n");

    // Critical volumes (m3/kmol). NeqSim stores critical volume in cm3/mol, so divide by 1000.
    writer.write("-- Critical Volume (m3/kmol)\n");
    writer.write("VCRIT\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.6f",
          fluid.getComponent(i).getCriticalVolume() / CM3_PER_MOL_PER_M3_PER_KMOL) + "\n");
    }
    writer.write("/\n");

    if (fluid.getPhase(0).getPhysicalProperties().isLBCViscosityModel()) {
      writer.write("-- Critical volumes for viscosity only (m3/kmol)\n");
      writer.write("VCRITVIS\n");
      LBCViscosityMethod lbc = (LBCViscosityMethod) fluid.getPhase(0).getPhysicalProperties().getViscosityModel();
      for (double volume : lbc.getCriticalVolumes()) {
        writer.write("   " + Double.toString(volume / CM3_PER_MOL_PER_M3_PER_KMOL) + "\n");
      }
      writer.write("/\n");
    }

    // Critical Z-factors
    writer.write("-- Critical Z-factors\n");
    writer.write("ZCRIT\n");
    for (int i = 0; i < nComps; i++) {
      // Zcrit = Pc * Vc / (R * Tc) with Pc in Pa, Vc in m3/mol (cm3/mol * 1e-6), R = 8.314 J/(mol K)
      double pc = fluid.getComponent(i).getPC() * 1e5; // bar to Pa
      double vc = fluid.getComponent(i).getCriticalVolume() * 1.0e-6; // cm3/mol to m3/mol
      double tc = fluid.getComponent(i).getTC();
      double zcrit = pc * vc / (8.314 * tc);
      writer.write(String.format(java.util.Locale.US, "   %.5f", zcrit) + "\n");
    }
    writer.write("/\n");

    // Volume shift (dimensionless)
    writer.write("-- Volume Translation\n");
    writer.write("SSHIFT\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.6f", shifts[i]) + "\n");
    }
    writer.write("/\n");

    // Parachors
    writer.write("-- Parachor\n");
    writer.write("PARACHOR\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.4f", fluid.getComponent(i).getParachorParameter()) + "\n");
    }
    writer.write("/\n");

    // Molar compositions (mole fractions)
    writer.write("-- Mole Fractions\n");
    // Before the first init(), cached z values can still be zero even for a populated fluid.
    double totalMoles = fluid.getTotalNumberOfMoles();
    writer.write("ZI\n");
    for (int i = 0; i < nComps; i++) {
      double fraction = totalMoles > 0.0 ? fluid.getComponent(i).getNumberOfmoles() / totalMoles
          : fluid.getComponent(i).getz();
      writer.write(String.format(java.util.Locale.US, "   %.10f", fraction) + "\n");
    }
    writer.write("/\n");

    // Binary Interaction Coefficients
    writer.write("-- Binary Interaction Coefficients (lower triangular)\n");
    writer.write("BIC\n");
    double[][] kij = getBinaryInteractionParameters(fluid);
    for (int i = 1; i < nComps; i++) {
      StringBuilder line = new StringBuilder();
      for (int j = 0; j < i; j++) {
        line.append("  ").append(formatRoundTrip(kij[i][j]));
      }
      writer.write(line.toString() + "\n");
    }
    writer.write("/\n");

    // BIC at surface conditions (same as BIC for now)
    writer.write("-- Binary Interaction Coefficients at surface conditions (lower triangular)\n");
    writer.write("BICS\n");
    for (int i = 1; i < nComps; i++) {
      StringBuilder line = new StringBuilder();
      for (int j = 0; j < i; j++) {
        line.append("  ").append(formatRoundTrip(kij[i][j]));
      }
      writer.write(line.toString() + "\n");
    }
    writer.write("/\n");

    // Check if PFCT (Pedersen) viscosity model is used
    if (isPFCTViscosityModelActive(fluid)) {
      writer.write("-- Viscosity correlation\n");
      writer.write("PEDERSEN\n");
    }

    // Volume shift at surface conditions (SSHIFTS)
    writer.write("-- Volume translation at surface conditions\n");
    writer.write("SSHIFTS\n");
    for (int i = 0; i < nComps; i++) {
      writer.write(String.format(java.util.Locale.US, "   %.6f", shifts[i]) + "\n");
    }
    writer.write("/\n");

    // LBC Viscosity Coefficients (if using LBC model)
    double[] lbcParams = getLBCParametersFromFluid(fluid);
    if (lbcParams != null && lbcParams.length >= 5) {
      writer.write("-- LBC coefficients\n");
      writer.write("LBCCOEF\n");
      StringBuilder lbcLine = new StringBuilder("  ");
      for (int i = 0; i < 5; i++) {
        lbcLine.append(String.format(java.util.Locale.US, " %.7f ", lbcParams[i]));
      }
      writer.write(lbcLine.toString().trim() + " /\n");
    }
  }

  /**
   * Resolve both shift records before opening the output file. Fresh TBP fractions may lack initialized cubic EOS
   * parameters. Retry once on a copy so the export does not reset a caller's phase state.
   *
   * @param fluid source fluid
   * @return one finite dimensionless shift per component
   */
  private static double[] exportVolumeShifts(SystemInterface fluid) {
    double[] shifts = new double[fluid.getNumberOfComponents()];
    SystemInterface source = fluid;
    for (int i = 0; i < shifts.length; i++) {
      shifts[i] = getDimensionlessVolumeShift(source, i);
      if (!Double.isFinite(shifts[i]) && source == fluid) {
        source = fluid.clone();
        source.init(0);
        shifts[i] = getDimensionlessVolumeShift(source, i);
      }
      if (!Double.isFinite(shifts[i])) {
        throw new IllegalArgumentException(
            "Non-finite SSHIFT for component " + fluid.getComponent(i).getComponentName());
      }
    }
    return shifts;
  }

  /**
   * Effective dimensionless Peneloux volume shift of a component, in the Eclipse SSHIFT convention v = v_EOS - s * b.
   *
   * <p>
   * The component's own {@code volumeCorrectionConst} is only populated when a shift has been set explicitly.
   * Characterised TBP and plus fractions instead derive their volume translation from the Rackett compressibility of
   * the characterisation, so reading the constant back would write SSHIFT = 0 and silently drop the translation.
   * Dividing the applied volume correction by the covolume recovers the dimensionless shift in both cases, and the
   * reader reproduces the original molar volume exactly.
   * </p>
   *
   * @param fluid the fluid being written
   * @param i index of the component
   * @return the dimensionless volume shift, or zero when the component has no covolume
   */
  private static double getDimensionlessVolumeShift(SystemInterface fluid, int i) {
    ComponentInterface component = fluid.getComponent(i);
    if (!(component instanceof ComponentEosInterface)) {
      return component.getVolumeCorrectionConst();
    }
    double covolume = ((ComponentEosInterface) component).getb();
    if (Math.abs(covolume) < 1.0e-12) {
      return component.getVolumeCorrectionConst();
    }
    return component.getVolumeCorrection() / covolume;
  }

  /**
   * Check if PFCT (Pedersen) viscosity model is active on any phase.
   *
   * @param fluid the fluid
   * @return true if PFCT viscosity model is active
   */
  private static boolean isPFCTViscosityModelActive(SystemInterface fluid) {
    try {
      for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
        if (fluid.getPhase(phase).getPhysicalProperties() != null
            && fluid.getPhase(phase).getPhysicalProperties().isPFCTViscosityModel()) {
          return true;
        }
      }
    } catch (Exception e) {
      logger.debug("Could not check PFCT viscosity model: " + e.getMessage());
    }
    return false;
  }

  /**
   * Applies E300 PR covolume coefficients to every allocated phase and every replicated fluid block.
   *
   * @param fluid imported fluid
   * @param values dimensionless OMEGAB values in base component order
   * @param blockSize number of components in one source-fluid block
   * @throws IllegalArgumentException if a supplied PR coefficient is not positive and finite
   */
  private static void applyPrOmegaB(SystemInterface fluid, List<Double> values, int blockSize) {
    if (values.isEmpty()) {
      return;
    }
    if (!(fluid.getComponent(0) instanceof ComponentPR)) {
      throw new IllegalArgumentException("OMEGAB overrides require a PR fluid");
    }
    if (values.size() != blockSize) {
      throw new IllegalArgumentException("OMEGAB must contain one value per component");
    }
    for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
      for (int component = 0; component < fluid.getNumberOfComponents(); component++) {
        ComponentInterface current = fluid.getPhase(phase).getComponent(component);
        if (current instanceof ComponentPR) {
          ((ComponentPR) current).setOmegaB(values.get(component % blockSize));
        }
      }
    }
    fluid.init(0);
  }

  /**
   * Determines the EOS type string for the fluid.
   *
   * @param fluid the fluid
   * @return EOS type string (SRK, PR, etc.)
   */
  private static String getEOSType(SystemInterface fluid) {
    String className = fluid.getClass().getSimpleName().toLowerCase();
    if (className.contains("srk")) {
      return "SRK";
    } else if (className.contains("leekes") || className.contains("leekesler")) {
      return "PR-LK";
    } else if (className.contains("pr")) {
      return className.contains("1978") ? "PR-1978" : "PR";
    } else {
      return "SRK"; // Default
    }
  }

  /**
   * Shortens component names to E300 compatible format.
   *
   * @param name original component name
   * @return shortened name
   */
  private static String shortenComponentName(String name) {
    String lowerName = name.toLowerCase();
    if (lowerName.equals("nitrogen")) {
      return "N2";
    } else if (lowerName.equals("methane")) {
      return "C1";
    } else if (lowerName.equals("ethane")) {
      return "C2";
    } else if (lowerName.equals("propane")) {
      return "C3";
    } else if (lowerName.equals("i-butane")) {
      return "iC4";
    } else if (lowerName.equals("n-butane")) {
      return "C4";
    } else if (lowerName.equals("i-pentane")) {
      return "iC5";
    } else if (lowerName.equals("n-pentane")) {
      return "C5";
    } else if (lowerName.equals("n-hexane")) {
      return "C6";
    } else if (lowerName.equals("water")) {
      return "H2O";
    } else {
      // For pseudo-components, remove "_PC" suffix if present
      return name.replace("_PC", "");
    }
  }

  /**
   * Formats a double so that parsing the text returns exactly the same value.
   *
   * @param value number to format
   * @return plain decimal text with the shortest round-trip digits, 0.0 for non-finite input
   */
  private static String formatRoundTrip(double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      return "0.0";
    }
    return java.math.BigDecimal.valueOf(value).toPlainString();
  }

  /**
   * Gets binary interaction parameters from fluid.
   *
   * @param fluid the fluid
   * @return 2D array of kij values
   */
  private static double[][] getBinaryInteractionParameters(SystemInterface fluid) {
    int n = fluid.getNumberOfComponents();
    double[][] kij = new double[n][n];

    if (fluid.getPhase(0) instanceof PhaseEosInterface) {
      PhaseEosInterface phase = (PhaseEosInterface) fluid.getPhase(0);
      for (int i = 0; i < n; i++) {
        for (int j = 0; j < n; j++) {
          kij[i][j] = phase.getEosMixingRule().getBinaryInteractionParameter(i, j);
        }
      }
    }
    return kij;
  }

  /**
   * Read a slash-terminated VCRITVIS array, retaining component order and accepting inline comments.
   *
   * @param reader reader positioned immediately after the VCRITVIS keyword
   * @return positive finite values in the units of the source file
   * @throws IOException if the input cannot be read
   * @throws IllegalArgumentException if values are invalid or the block has no terminator
   */
  private static List<Double> readViscosityCriticalVolumes(BufferedReader reader) throws IOException {
    List<Double> volumes = new ArrayList<Double>();
    String line;
    while ((line = reader.readLine()) != null) {
      int comment = line.indexOf("--");
      String numeric = comment >= 0 ? line.substring(0, comment) : line;
      int terminator = numeric.indexOf('/');
      String values = (terminator >= 0 ? numeric.substring(0, terminator) : numeric).trim();
      if (!values.isEmpty()) {
        for (String token : values.split("\\s+")) {
          double value = Double.parseDouble(token);
          if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException("VCRITVIS values must be finite and positive");
          }
          volumes.add(value);
        }
      }
      if (terminator >= 0) {
        if (volumes.isEmpty()) {
          throw new IllegalArgumentException("VCRITVIS requires one value per source component");
        }
        return volumes;
      }
    }
    throw new IllegalArgumentException("VCRITVIS must be terminated by a slash");
  }

  /**
   * Use the thermodynamic VCRIT values as LBC critical volumes when a file has LBCCOEF but no VCRITVIS.
   *
   * <p>
   * Eclipse E300 evaluates the LBC correlation with VCRIT unless VCRITVIS is given. Without this, NeqSim would estimate
   * critical volumes of the (TBP) imported components from a correlation and ignore the file values. Only files with
   * one positive finite value per source component are handled; other cases keep the default estimate.
   * </p>
   *
   * @param fluid model containing one or more replicated component blocks
   * @param vcritCm3PerMol VCRIT values already converted to cm3/mol, in source component order
   * @param blockSize number of source components before optional replication
   */
  private static void applyVcritAsLbcCriticalVolumes(SystemInterface fluid, List<Double> vcritCm3PerMol,
      int blockSize) {
    if (vcritCm3PerMol.size() != blockSize) {
      return;
    }
    ArrayList<Double> metricVolumes = new ArrayList<Double>(blockSize);
    for (Double value : vcritCm3PerMol) {
      if (value == null || !Double.isFinite(value) || value <= 0.0) {
        return;
      }
      metricVolumes.add(value / CM3_PER_MOL_PER_M3_PER_KMOL);
    }
    applyLbcCriticalVolumes(fluid, metricVolumes, blockSize);
  }

  /**
   * Apply viscosity-only volumes in m3/kmol while preserving the separate thermodynamic VCRIT values.
   *
   * @param fluid model containing one or more replicated component blocks
   * @param metricVolumes one positive finite m3/kmol value per source component
   * @param blockSize number of source components before optional replication
   * @throws IllegalArgumentException if component counts or volume values are invalid
   */
  private static void applyLbcCriticalVolumes(SystemInterface fluid, List<Double> metricVolumes, int blockSize) {
    if (blockSize < 1 || metricVolumes.size() != blockSize || fluid.getNumberOfComponents() % blockSize != 0) {
      throw new IllegalArgumentException("VCRITVIS requires one value per source component");
    }
    double[] volumes = new double[fluid.getNumberOfComponents()];
    for (int i = 0; i < volumes.length; i++) {
      double value = metricVolumes.get(i % blockSize);
      if (!Double.isFinite(value) || value <= 0.0) {
        throw new IllegalArgumentException("VCRITVIS values must be finite and positive");
      }
      volumes[i] = value * CM3_PER_MOL_PER_M3_PER_KMOL;
    }
    for (int p = 0; p < fluid.getMaxNumberOfPhases(); p++) {
      PhaseInterface phase = fluid.getPhase(p);
      PhaseType originalType = phase.getType();
      try {
        for (PhaseType type : new PhaseType[] {originalType, PhaseType.GAS, PhaseType.OIL}) {
          phase.setType(type);
          if (!phase.getPhysicalProperties().isLBCViscosityModel()) {
            phase.getPhysicalProperties().setViscosityModel("LBC");
          }
          ((LBCViscosityMethod) phase.getPhysicalProperties().getViscosityModel()).setCriticalVolumes(volumes);
        }
      } finally {
        phase.setType(originalType);
      }
    }
  }

  /**
   * Apply LBC viscosity model with custom parameters to fluid.
   *
   * @param fluid the fluid to configure
   * @param lbcParams array of 5 LBC dense contribution parameters
   */
  private static void applyLBCViscosityModel(SystemInterface fluid, double[] lbcParams) {
    for (int p = 0; p < fluid.getMaxNumberOfPhases(); p++) {
      PhaseInterface phase = fluid.getPhase(p);
      PhaseType originalType = phase.getType();
      try {
        for (PhaseType type : new PhaseType[] {originalType, PhaseType.GAS, PhaseType.OIL}) {
          phase.setType(type);
          phase.getPhysicalProperties().setViscosityModel("LBC");
          phase.getPhysicalProperties().setLbcParameters(lbcParams);
        }
      } finally {
        phase.setType(originalType);
      }
    }
  }

  /**
   * Apply PFCT (Pedersen) viscosity model to all phases.
   *
   * @param fluid the fluid to configure
   */
  private static void applyPFCTViscosityModel(SystemInterface fluid) {
    for (int p = 0; p < fluid.getMaxNumberOfPhases(); p++) {
      PhaseInterface phase = fluid.getPhase(p);
      PhaseType originalType = phase.getType();
      try {
        for (PhaseType type : new PhaseType[] {originalType, PhaseType.GAS, PhaseType.OIL}) {
          phase.setType(type);
          phase.getPhysicalProperties().setViscosityModel("PFCT");
        }
      } finally {
        phase.setType(originalType);
      }
    }
  }

  /**
   * Get LBC parameters from fluid if LBC viscosity model is active.
   *
   * @param fluid the fluid
   * @return array of 5 LBC parameters, or null if not using LBC model
   */
  private static double[] getLBCParametersFromFluid(SystemInterface fluid) {
    try {
      // Check if LBC model is active on any phase
      for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
        if (fluid.getPhase(phase).getPhysicalProperties() != null
            && fluid.getPhase(phase).getPhysicalProperties().isLBCViscosityModel()) {
          return fluid.getPhase(phase).getPhysicalProperties().getLbcParameters();
        }
      }
    } catch (Exception e) {
      logger.debug("Could not get LBC parameters: " + e.getMessage());
    }
    return null;
  }
}
