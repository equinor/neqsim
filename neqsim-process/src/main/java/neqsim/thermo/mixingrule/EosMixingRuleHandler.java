/*
 * EosMixingRuleHandler.java
 *
 * Created on 4. juni 2000, 12:38
 */

package neqsim.thermo.mixingrule;

import java.awt.BorderLayout;
import java.awt.Container;
import java.sql.PreparedStatement;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.JFrame;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentEos;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentGEInterface;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseElectrolyteCPAstatoil;
import neqsim.thermo.phase.PhaseGE;
import neqsim.thermo.phase.PhaseGENRTLmodifiedHV;
import neqsim.thermo.phase.PhaseGEUnifac;
import neqsim.thermo.phase.PhaseGEUnifacPSRK;
import neqsim.thermo.phase.PhaseGEUnifacUMRPRU;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePrCPA;
import neqsim.thermo.phase.PhasePrEos;
import neqsim.thermo.phase.PhaseSoreideWhitson;
import neqsim.thermo.phase.PhaseSrkCPA;
import neqsim.thermo.phase.PhaseSrkEos;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.constants.FurstElectrolyteConstants;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.database.NeqSimDataBase;

/**
 * EosMixingRuleHandler class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class EosMixingRuleHandler extends MixingRuleHandler {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(EosMixingRuleHandler.class);

  /** Components already reported with an activity coefficient outside the range of a double. */
  static final Set<String> REPORTED_EXTREME_ACTIVITIES = ConcurrentHashMap.newKeySet();

  /**
   * Logger that is visible with the default settings, for parameters that give an activity without physical meaning.
   */
  private static final Logger EXTREME_ACTIVITY_LOGGER = LogManager
      .getLogger(EosMixingRuleHandler.class.getName() + ".extremeActivity");

  /** Excess-Gibbs-energy model selected for the mixing rule. */
  public String mixingRuleGEModel = "NRTL";

  /** Working total attraction parameter. */
  public double Atot = 0;
  /** Working total covolume parameter. */
  public double Btot = 0;
  /** Working intermediate for attraction calculations. */
  public double Ai = 0;
  /** Legacy working value for covolume calculations. */
  public double Bi = 0;
  /** Working attraction parameter. */
  public double A;
  /** Working covolume parameter. */
  public double B;

  /** Binary EOS interaction parameters. */
  public double[][] intparam;
  /** Temperature-dependent binary EOS interaction parameters. */
  public double[][] intparamT;
  /** Wong-Sandler binary interaction parameters. */
  public double[][] WSintparam;
  /** Directional binary interaction parameters for i to j. */
  public double[][] intparamij;
  /** Directional binary interaction parameters for j to i. */
  public double[][] intparamji;
  /**
   * Temperature coefficients of {@link #intparamij}. The matrix is allocated, together with {@link #intparamjiT}, when
   * the first pair gets a limit whose coefficient differs from {@link #intparamT}; null means that every pair uses
   * {@link #intparamT} for both of its limits.
   */
  private double[][] intparamijT;
  /**
   * Temperature coefficients of {@link #intparamji}. See {@link #intparamijT}.
   */
  private double[][] intparamjiT;
  /** Temperature-dependence type for each component pair. */
  public int[][] intparamTType;

  /** Huron-Vidal directional interaction parameters. */
  double[][] HVDij;
  /** Temperature coefficients for Huron-Vidal interaction parameters. */
  double[][] HVDijT;

  /** Huron-Vidal nonrandomness parameters. */
  double[][] HValpha;

  /** NRTL directional interaction parameters. */
  double[][] NRTLDij;
  /** Temperature coefficients for NRTL interaction parameters. */
  double[][] NRTLDijT;

  /** NRTL nonrandomness parameters. */
  double[][] NRTLalpha;

  /** Component-pair coefficients for the wij mixing rule. */
  double[][][] wij;
  /** Per-pair flags selecting calculated or fitted wij coefficients. */
  int[][] wijCalcOrFitted;
  /** Per-pair selection between classic and Huron-Vidal mixing. */
  String[][] classicOrHV;
  /** Per-pair selection between classic and Wong-Sandler mixing. */
  String[][] classicOrWS;

  /** Exponent used when estimating EOS interaction parameters. */
  public double nEOSkij = 3.0;
  /** Constant <code>calcEOSInteractionParameters=false</code>. */
  public static boolean calcEOSInteractionParameters = false;
  /** Selector for the covolume mixing rule. */
  private int bmixType = 0;

  /** Column names defining one complete EOS-specific Huron-Vidal parameter set. */
  private static final String[] HV_PARAMETER_COLUMNS = {"HVTYPE", "HVALPHA", "HVGIJ", "HVGJI", "HVGIJT", "HVGJIT"};

  /**
   * Rejects a malformed EOS-specific calibration instead of silently changing the pair to classic mixing.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class InvalidHuronVidalParametersException extends IllegalArgumentException {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates a calibration rejection with its original parsing or database cause.
     *
     * @param message rejection reason
     * @param cause original cause, or null for an incomplete set
     */
    private InvalidHuronVidalParametersException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /**
   * Optional INTER columns with the temperature coefficients of {@code cpakijx_SRK} and {@code cpakjix_SRK}, in that
   * order.
   */
  static final String[] DIRECTIONAL_TEMPERATURE_COLUMNS = {"cpakijxT_SRK", "cpakjixT_SRK"};

  /** Marks a populated directional temperature coefficient that cannot be used. */
  private static final class InvalidDirectionalTemperatureCoefficientException extends IllegalArgumentException {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates a rejection with its original parsing cause.
     *
     * @param message rejection reason
     * @param cause original cause, or null for a non-finite value
     */
    private InvalidDirectionalTemperatureCoefficientException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /**
   * Constructor for EosMixingRules.
   */
  public EosMixingRuleHandler() {
    this.mixingRuleName = "no (kij=0)";
  }

  /**
   * Initialize a new handler with the scalar settings used by a reduced mixture.
   *
   * @param source handler supplying the mixing model and fitted scalar parameters
   */
  private EosMixingRuleHandler(EosMixingRuleHandler source) {
    this();
    mixingRuleGEModel = source.mixingRuleGEModel;
    nEOSkij = source.nEOSkij;
    bmixType = source.bmixType;
  }

  /**
   * Creates a handler for a new selection of the mixing rule. It has the model settings of this handler, but no
   * interaction parameters.
   *
   * @return independent handler without interaction parameters
   */
  public EosMixingRuleHandler withoutParameters() {
    return new EosMixingRuleHandler(this);
  }

  /**
   * Reject interaction matrices built for a different number of components.
   *
   * <p>
   * Reaction initialization can append species after a mixing rule has been selected. Rebuilding the rule is an
   * explicit setup operation because it reloads database parameters and can replace user-fitted values. This check does
   * not resize, reload, or otherwise modify the configured parameters.
   * </p>
   *
   * @param phase phase whose component count must match the configured interaction matrices
   * @throws IllegalStateException if the mixing rule was configured for a different component count
   */
  public void requireCurrentComponentCount(PhaseInterface phase) {
    int configuredCount = intparam == null ? 0 : intparam.length;
    int currentCount = phase.getNumberOfComponents();
    if (configuredCount != currentCount) {
      throw new IllegalStateException("Mixing-rule state is stale: configured for " + configuredCount
          + " components, but phase contains " + currentCount + ". chemicalReactionInit() can add species. "
          + "After finalizing the components and chemicalReactionInit(), re-run createDatabase(true) and "
          + "setMixingRule(...) before init(...) or a flash; reapply any custom interaction parameters afterwards.");
    }
  }

  /**
   * Gives ln(gamma) of a component for the mixture attraction term of a Huron-Vidal or Wong-Sandler rule.
   *
   * <p>
   * The attraction term needs ln(gamma), but the activity models also store gamma = exp(ln(gamma)). That value is zero
   * or infinite when ln(gamma) is below -745 or above 709, as for Ca++ and Mg++ in water. Its logarithm would make the
   * attraction term of the whole phase infinite, even for a trace of the ion, so the stored ln(gamma) is used instead.
   * No measured activity coefficient is that extreme. The interaction parameters are then outside their valid range,
   * and a warning is logged once per component.
   * </p>
   *
   * @param gePhase activity-coefficient phase, calculated at the current composition and temperature
   * @param componentNumber index of the component
   * @return natural logarithm of the activity coefficient
   */
  private static double logActivityCoefficient(PhaseGE gePhase, int componentNumber) {
    ComponentGEInterface component = (ComponentGEInterface) gePhase.getComponent(componentNumber);
    double gamma = component.getGamma();
    double lnGamma = component.getLnGamma();
    if ((gamma == 0.0 || Double.isInfinite(gamma)) && Double.isFinite(lnGamma)
        && REPORTED_EXTREME_ACTIVITIES.add(component.getComponentName())) {
      EXTREME_ACTIVITY_LOGGER.warn(
          "The Huron-Vidal parameters of {} give ln(gamma) = {}, which is not physical. Density and phase equilibrium "
              + "are uncertain when more than a trace of it is present. Check the parameters or use the classic mixing "
              + "rule (2).",
          component.getComponentName(), lnGamma);
    }
    return ComponentGEInterface.logActivityCoefficient(gamma, lnGamma);
  }

  /**
   * Copy the configured interaction data for a phase that is removing one species. Both matrix coordinates follow the
   * retained component ordering. A separate handler prevents a working clone from modifying its caller's data.
   *
   * @param removed original component index
   * @return independent handler for the retained species
   */
  public EosMixingRuleHandler withoutComponent(int removed) {
    EosMixingRuleHandler result = new EosMixingRuleHandler(this);
    result.intparam = removeRowAndColumn(intparam, removed, double[]::new);
    result.intparamT = removeRowAndColumn(intparamT, removed, double[]::new);
    result.intparamij = removeRowAndColumn(intparamij, removed, double[]::new);
    result.intparamji = removeRowAndColumn(intparamji, removed, double[]::new);
    result.intparamijT = removeRowAndColumn(intparamijT, removed, double[]::new);
    result.intparamjiT = removeRowAndColumn(intparamjiT, removed, double[]::new);
    result.intparamTType = removeRowAndColumn(intparamTType, removed, int[]::new);
    result.WSintparam = removeRowAndColumn(WSintparam, removed, double[]::new);
    result.HVDij = removeRowAndColumn(HVDij, removed, double[]::new);
    result.HVDijT = removeRowAndColumn(HVDijT, removed, double[]::new);
    result.HValpha = removeRowAndColumn(HValpha, removed, double[]::new);
    result.NRTLDij = removeRowAndColumn(NRTLDij, removed, double[]::new);
    result.NRTLDijT = removeRowAndColumn(NRTLDijT, removed, double[]::new);
    result.NRTLalpha = removeRowAndColumn(NRTLalpha, removed, double[]::new);
    result.wijCalcOrFitted = removeRowAndColumn(wijCalcOrFitted, removed, int[]::new);
    result.classicOrHV = removeRowAndColumn(classicOrHV, removed, String[]::new);
    result.classicOrWS = removeRowAndColumn(classicOrWS, removed, String[]::new);
    if (wij != null) {
      result.wij = new double[wij.length][][];
      for (int k = 0; k < wij.length; k++) {
        result.wij[k] = removeRowAndColumn(wij[k], removed, double[]::new);
      }
    }
    return result;
  }

  /**
   * Tells whether components were added to a phase after the interaction parameters were configured. The check compares
   * two integers, so that it can run on every initialization of a phase.
   *
   * @param componentCount current number of components in the phase
   * @return true if the configured matrices have no row for one or more of the last components
   */
  public boolean lacksAddedComponents(int componentCount) {
    return intparam != null && intparam.length < componentCount;
  }

  /**
   * Tells whether any component pair has a binary interaction parameter.
   *
   * @return true if at least one value in {@link #intparam} is not zero
   */
  public boolean hasInteractionParameters() {
    return maxAbsoluteValue(intparam) > 0.0;
  }

  /**
   * Copy the configured interaction data for a phase that has new components at the end of its component list.
   *
   * <p>
   * Only the pairs with a new component are read from the database. All pairs that were configured before keep their
   * values, including values that were fitted or set by the user. A separate handler prevents a working clone from
   * modifying the data of the fluid that it was cloned from. The caller must build a new mixing rule with
   * {@link #resetMixingRule(int, PhaseInterface)} on the returned handler.
   * </p>
   *
   * @param mr number of the mixing rule that the parameters are for
   * @param phase phase with the configured components first, in unchanged order, and the new components after them
   * @return independent handler for all components of the phase
   */
  public EosMixingRuleHandler withAddedComponents(int mr, PhaseInterface phase) {
    EosMixingRuleHandler result = new EosMixingRuleHandler(this);
    // Temporary tables hold only the components that existed when they were created, so they lack the new pairs.
    result.loadInteractionParameters(mr, phase, intparam.length, false);

    int size = phase.getNumberOfComponents();
    result.intparam = keepConfiguredPairs(intparam, result.intparam, size, double[]::new);
    result.intparamT = keepConfiguredPairs(intparamT, result.intparamT, size, double[]::new);
    result.intparamij = keepConfiguredPairs(intparamij, result.intparamij, size, double[]::new);
    result.intparamji = keepConfiguredPairs(intparamji, result.intparamji, size, double[]::new);
    result.keepDirectionalTemperatureCoefficients(this, size);
    result.intparamTType = keepConfiguredPairs(intparamTType, result.intparamTType, size, int[]::new);
    result.WSintparam = keepConfiguredPairs(WSintparam, result.WSintparam, size, double[]::new);
    result.HVDij = keepConfiguredPairs(HVDij, result.HVDij, size, double[]::new);
    result.HVDijT = keepConfiguredPairs(HVDijT, result.HVDijT, size, double[]::new);
    result.HValpha = keepConfiguredPairs(HValpha, result.HValpha, size, double[]::new);
    result.NRTLDij = keepConfiguredPairs(NRTLDij, result.NRTLDij, size, double[]::new);
    result.NRTLDijT = keepConfiguredPairs(NRTLDijT, result.NRTLDijT, size, double[]::new);
    result.NRTLalpha = keepConfiguredPairs(NRTLalpha, result.NRTLalpha, size, double[]::new);
    result.wijCalcOrFitted = keepConfiguredPairs(wijCalcOrFitted, result.wijCalcOrFitted, size, int[]::new);
    result.classicOrHV = keepConfiguredPairs(classicOrHV, result.classicOrHV, size, String[]::new);
    result.classicOrWS = keepConfiguredPairs(classicOrWS, result.classicOrWS, size, String[]::new);
    for (int k = 0; wij != null && k < wij.length; k++) {
      result.wij[k] = keepConfiguredPairs(wij[k], result.wij[k], size, double[]::new);
    }
    return result;
  }

  /**
   * Keeps the temperature coefficients that a configured pair has for each of its two limits. The matrices exist only
   * when at least one pair has two different coefficients. A handler without them uses {@link #intparamT} for both
   * limits, so these values are written for the configured pairs when a new pair makes the matrices necessary.
   *
   * @param configured handler with the configured pairs
   * @param size number of components including the new ones
   */
  private void keepDirectionalTemperatureCoefficients(EosMixingRuleHandler configured, int size) {
    boolean configuredDirectional = configured.intparamijT != null || configured.intparamjiT != null;
    if (!configuredDirectional && intparamijT == null && intparamjiT == null) {
      return;
    }
    // intparamT already holds the values of both the configured and the new pairs.
    ensureDirectionalTemperatureCoefficients();
    intparamijT = keepConfiguredPairs(configured.intparamijT != null ? configured.intparamijT : configured.intparamT,
        intparamijT, size, double[]::new);
    intparamjiT = keepConfiguredPairs(configured.intparamjiT != null ? configured.intparamjiT : configured.intparamT,
        intparamjiT, size, double[]::new);
  }

  /**
   * Write the configured pairs of an optional binary-parameter matrix into the matrix for more components. The
   * configured components keep their indices, so their pairs are the upper left block of the larger matrix.
   *
   * @param <T> row array type
   * @param configured square matrix for the components that were configured before, or null if it is not in use
   * @param extended matrix for all components with the values of the new pairs, or null if it is not in use
   * @param size number of components including the new ones
   * @param newRow row constructor
   * @return matrix for all components, or null if neither matrix is in use
   */
  static <T> T[] keepConfiguredPairs(T[] configured, T[] extended, int size, java.util.function.IntFunction<T> newRow) {
    if (configured == null) {
      return extended;
    }
    T[] result = extended;
    if (result == null) {
      result = java.util.Arrays.copyOf(configured, size);
      for (int i = 0; i < size; i++) {
        result[i] = newRow.apply(size);
      }
    }
    for (int i = 0; i < configured.length; i++) {
      System.arraycopy(configured[i], 0, result[i], 0, configured.length);
    }
    return result;
  }

  /**
   * Select the surviving rows and columns of an optional binary-parameter matrix.
   *
   * @param <T> row array type
   * @param matrix square matrix in the original component order
   * @param removed omitted index
   * @param newRow row constructor
   * @return compacted independent matrix, or null for an unconfigured parameter family
   */
  private static <T> T[] removeRowAndColumn(T[] matrix, int removed, java.util.function.IntFunction<T> newRow) {
    if (matrix == null) {
      return null;
    }
    int size = matrix.length - 1;
    T[] result = java.util.Arrays.copyOf(matrix, size);
    for (int i = 0; i < size; i++) {
      T source = matrix[i < removed ? i : i + 1];
      T row = newRow.apply(size);
      System.arraycopy(source, 0, row, 0, removed);
      System.arraycopy(source, removed + 1, row, removed, size - removed);
      result[i] = row;
    }
    return result;
  }

  /**
   * getMixingRule.
   *
   * @param mr a int
   * @return a {@link neqsim.thermo.mixingrule.EosMixingRulesInterface} object
   */
  public EosMixingRulesInterface getMixingRule(int mr) {
    if (mr == 1) {
      mixingRuleName = "no (kij=0)";
      return new ClassicVdW();
    } else if (mr == 2) {
      mixingRuleName = "classic";
      return new ClassicSRK();
    } else if (mr == 3) {
      mixingRuleName = "HV";
      return new ClassicVdW();
    } else if (mr == 5) {
      mixingRuleName = "classic-T";
      return new ClassicSRKT(1);
    } else if (mr == 6) {
      mixingRuleName = "classic-Tx";
      return new ClassicSRKT2x();
    } else if (mr == 10) {
      mixingRuleName = "classic-CPA";
      return new ClassicSRK();
    } else if (mr == 11) {
      mixingRuleName = "Whitson-Soreide Mixing Rule";
      return new WhitsonSoreideMixingRule();
    } else if (mr == 12) {
      mixingRuleName = "Temperature dependent classic";
      return new ClassicSRKT(1);
    } else {
      // For mixing rules that require phase initialization (4, 7, 8, 9),
      // fall back to ClassicSRK. These will be properly initialized
      // when setMixingRule is called on the phase.
      mixingRuleName = "classic";
      return new ClassicSRK();
    }
  }

  /**
   * getMixingRule.
   *
   * @param mr a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a {@link neqsim.thermo.mixingrule.EosMixingRulesInterface} object
   * @throws IllegalArgumentException if the selected EOS-specific Huron-Vidal override is incomplete or invalid
   */
  public EosMixingRulesInterface getMixingRule(int mr, PhaseInterface phase) {
    loadInteractionParameters(mr, phase, 0, NeqSimDataBase.createTemporaryTables());
    return resetMixingRule(mr, phase);
  }

  /**
   * Allocates the interaction matrices for all components of a phase and reads the parameters of the pairs that are not
   * configured yet. Pairs of two configured components keep the value zero and must be filled in by the caller.
   *
   * @param mr number of the mixing rule that the parameters are for
   * @param phase phase with the components
   * @param configuredCount number of components at the start of the list whose mutual pairs are skipped; 0 reads all
   * @param useTemporaryTable true to read the temporary interaction table of the fluid, false to read the main table
   * @throws IllegalArgumentException if the selected EOS-specific Huron-Vidal override is incomplete or invalid
   */
  private void loadInteractionParameters(int mr, PhaseInterface phase, int configuredCount, boolean useTemporaryTable) {
    this.wij = new double[3][phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    intparam = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];

    if (mr == 1) {
      return;
    }
    intparamji = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    intparamij = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    intparamT = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    // Allocated by the database load only if a pair has two different temperature coefficients.
    intparamijT = null;
    intparamjiT = null;
    intparamTType = new int[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    HVDij = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    HVDijT = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    NRTLDij = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    NRTLDijT = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    WSintparam = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    HValpha = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    NRTLalpha = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    classicOrHV = new String[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    classicOrWS = new String[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    wijCalcOrFitted = new int[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    String hvEosSuffix = mr == 3 || mr == 4 ? getHuronVidalEosSuffix(phase) : "";
    int[] hvOverrideColumns = null;
    int[] directionalTemperatureColumns = null;
    try (NeqSimDataBase database = new NeqSimDataBase()) {
      // The fast query uses H2's _ROWID_ and the index on INTER. Temporary-table mode reads INTERTEMP.
      boolean useIndexedLookup = !useTemporaryTable && database.getConnection() instanceof org.h2.jdbc.JdbcConnection;
      PreparedStatement pairs = null;
      for (int k = 0; k < phase.getNumberOfComponents(); k++) {
        String component_name = phase.getComponent(k).getComponentName();

        for (int l = Math.max(k, configuredCount); l < phase.getNumberOfComponents(); l++) {
          String component_name2 = phase.getComponent(l).getComponentName();
          if (k == l) {
            classicOrHV[k][l] = "Classic";
            classicOrWS[k][l] = "Classic";
            classicOrHV[l][k] = classicOrHV[k][l];
            classicOrWS[l][k] = classicOrWS[k][l];
          } else {
            java.sql.ResultSet dataSet = null;
            // False until the pair's two limits get their own temperature coefficients from the database.
            boolean directionalTemperatureLoaded = false;
            try {
              int underscoreIndex = component_name.indexOf("__"); // double
                                                                  // underscore
              if (underscoreIndex != -1) {
                component_name = component_name.substring(0, underscoreIndex);
              }
              int underscoreIndex2 = component_name2.indexOf("__");
              if (underscoreIndex2 != -1) {
                component_name2 = component_name2.substring(0, underscoreIndex2);
              }
              if (phase.getComponent(k).isIsTBPfraction() || phase.getComponent(l).isIsTBPfraction()) {
                throw new Exception("no interaction coefficient for TBP fractions");
              }
              int templ = l;
              int tempk = k;

              if (useIndexedLookup) {
                try {
                  if (pairs == null) {
                    database.getStatement().close();
                    // Use the pair index while preserving the first row returned by a table scan.
                    pairs = database.getConnection().prepareStatement(
                        "SELECT * FROM inter WHERE (comp1, comp2) IN ((?, ?), (?, ?)) ORDER BY _ROWID_");
                    database.setStatement(pairs);
                  }
                  pairs.setString(1, component_name);
                  pairs.setString(2, component_name2);
                  pairs.setString(3, component_name2);
                  pairs.setString(4, component_name);
                  dataSet = pairs.executeQuery();
                } catch (java.sql.SQLException ex) {
                  // Fall back to the original lookup for custom schemas without row IDs or a failed prepare.
                  useIndexedLookup = false;
                  logger.error("Error reading indexed interaction parameters for {} and {}", component_name,
                      component_name2, ex);
                  database.getStatement().close();
                }
              }
              if (!useIndexedLookup) {
                String table = useTemporaryTable ? "intertemp" : "inter";
                dataSet = database.getResultSet(
                    "SELECT * FROM " + table + " WHERE (comp1='" + component_name + "' AND comp2='" + component_name2
                        + "') OR (comp1='" + component_name2 + "' AND comp2='" + component_name + "')");
              }
              dataSet.next();
              if (dataSet.getString("comp1").trim().equals(component_name2)) {
                templ = k;
                tempk = l;
              }

              if (isCalcEOSInteractionParameters()) {
                intparam[k][l] = BIPEstimator.estimateChuehPrausnitz(phase.getComponent(k), phase.getComponent(l),
                    nEOSkij);
                intparamT[k][l] = 0.0;
                // System.out.println("kij " + intparam[k][l]);
              } else {
                if (phase.getClass().getName().equals("neqsim.thermo.phase.PhasePrEos")) {
                  // System.out.println("using PR intparams");
                  intparam[k][l] = Double.parseDouble(dataSet.getString("kijpr"));
                  intparamT[k][l] = Double.parseDouble(dataSet.getString("KIJTpr"));
                } else {
                  intparam[k][l] = Double.parseDouble(dataSet.getString("kijsrk"));
                  intparamT[k][l] = Double.parseDouble(dataSet.getString("KIJTSRK"));
                }
                // Use instanceof to check for CPA phases - covers all
                // subclasses automatically
                if (phase instanceof PhasePrCPA) {
                  intparam[k][l] = Double.parseDouble(dataSet.getString("cpakij_PR"));
                  intparamT[k][l] = 0.0;
                } else if (phase instanceof PhaseSrkCPA) {
                  // Covers PhaseSrkCPA, PhaseSrkCPAs,
                  // PhaseElectrolyteCPAMM, and any future
                  // subclasses
                  intparam[k][l] = Double.parseDouble(dataSet.getString("cpakij_SRK"));
                  intparamT[k][l] = Double.parseDouble(dataSet.getString("cpakijT_SRK"));

                  intparamij[tempk][templ] = Double.parseDouble(dataSet.getString("cpakijx_SRK"));
                  intparamji[templ][tempk] = intparamij[tempk][templ];

                  intparamji[tempk][templ] = Double.parseDouble(dataSet.getString("cpakjix_SRK"));
                  intparamij[templ][tempk] = intparamji[tempk][templ];

                  if (directionalTemperatureColumns == null) {
                    directionalTemperatureColumns = findDirectionalTemperatureColumns(dataSet.getMetaData());
                  }
                  loadDirectionalTemperatureCoefficients(dataSet, directionalTemperatureColumns, tempk, templ,
                      intparamT[k][l]);
                  directionalTemperatureLoaded = true;
                } else if (phase instanceof PhaseCPAInterface) {
                  intparam[k][l] = Double.parseDouble(dataSet.getString("cpakij_SRK"));
                  intparamT[k][l] = Double.parseDouble(dataSet.getString("cpakijT_SRK"));
                  double firstLimit = intparam[k][l];
                  double secondLimit = firstLimit;
                  // Qualify only the newly fitted water–MEG pair for Statoil e-CPA. Other pairs keep
                  // their existing symmetric values even when water–MEG triggers classic-CPA_Tx.
                  if (phase instanceof PhaseElectrolyteCPAstatoil
                      && (("water".equals(component_name) && "MEG".equals(component_name2))
                          || ("MEG".equals(component_name) && "water".equals(component_name2)))) {
                    firstLimit = Double.parseDouble(dataSet.getString("cpakijx_SRK"));
                    secondLimit = Double.parseDouble(dataSet.getString("cpakjix_SRK"));
                    if (directionalTemperatureColumns == null) {
                      directionalTemperatureColumns = findDirectionalTemperatureColumns(dataSet.getMetaData());
                    }
                    loadDirectionalTemperatureCoefficients(dataSet, directionalTemperatureColumns, tempk, templ,
                        intparamT[k][l]);
                    directionalTemperatureLoaded = true;
                  }
                  intparamij[tempk][templ] = firstLimit;
                  intparamji[templ][tempk] = firstLimit;
                  intparamji[tempk][templ] = secondLimit;
                  intparamij[templ][tempk] = secondLimit;
                } else if (phase instanceof PhaseSoreideWhitson) {
                  intparam[k][l] = Double.parseDouble(dataSet.getString("KIJWhitsonSoriede"));
                  intparam[l][k] = intparam[k][l];

                  intparamij[k][l] = Double.parseDouble(dataSet.getString("KIJWhitsonSoriede"));
                  intparamij[l][k] = intparamij[k][l];

                  String componenti = component_name;
                  String componentj = component_name2;
                  double acentricFactori = phase.getComponent(k).getAcentricFactor();
                  double reducedTemperaturei = phase.getComponent(k).reducedTemperature(phase.getTemperature());
                  double salinityConcentration = ((PhaseSoreideWhitson) phase).getSalinityConcentration();
                  double kij = 0.0;

                  if (componentj.equalsIgnoreCase("water") || componentj.equalsIgnoreCase("H2O")) {
                    if (componenti.equalsIgnoreCase("N2") || componenti.equalsIgnoreCase("nitrogen")) {
                      kij = 0.997 * (-1.70235 * (1 + 0.025587 * Math.pow(salinityConcentration, 0.75))
                          + 0.44338 * (1 + 0.08126 * Math.pow(salinityConcentration, 0.75)) * reducedTemperaturei);
                    } else if (componenti.equalsIgnoreCase("CO2")) {
                      double multipK = 1.0;
                      if (salinityConcentration > 3.5) {
                        multipK = 0.8;
                      } else if (salinityConcentration > 2.0) {
                        multipK = 0.9;
                      }

                      kij = multipK * 0.989
                          * (-0.31092 * (1 + 0.15587 * Math.pow(salinityConcentration, 0.75))
                              + 0.2358 * (1 + 0.17837 * Math.pow(salinityConcentration, 0.98)) * reducedTemperaturei
                              - 21.2566 * Math.exp(-Math.pow(6.7222, reducedTemperaturei) - salinityConcentration));
                    } else if (componenti.equalsIgnoreCase("water") || componenti.equalsIgnoreCase("H2O")) {
                      kij = 0.0;
                    } else {
                      double a0 = 0.017407;
                      double a1 = 0.033516;
                      double a2 = 0.011478;
                      double A0 = 1.112 - 1.7369 * Math.pow(acentricFactori, -0.1);
                      double A1 = 1.1001 + 0.83 * acentricFactori;
                      double A2 = -0.15742 - 1.0988 * acentricFactori;
                      // The factor 0.777 is not in Soreide and Whitson (1992). It is kept in the LEGACY set.
                      kij = 0.777 * (((1 + a0 * salinityConcentration) * A0
                          + (1 + a1 * salinityConcentration) * A1 * reducedTemperaturei
                          + (1 + a2 * salinityConcentration) * A2 * Math.pow(reducedTemperaturei, 2)));
                    }
                  }

                  intparamji[k][l] = kij;
                  intparamji[l][k] = intparamji[k][l];

                  intparamT[k][l] = 0.0;
                  intparamT[l][k] = 0.0;
                }
                if (phase.getClass().getName().equals("neqsim.thermo.phase.PhasePCSAFTRahmat")
                    || phase.getClass().getName().equals("neqsim.thermo.phase.PhasePCSAFT")
                    || phase.getClass().getName().equals("neqsim.thermo.phase.PhasePCSAFTa")) {
                  intparam[k][l] = Double.parseDouble(dataSet.getString("KIJPCSAFT"));
                  intparamT[k][l] = 0.0;
                }
              }

              java.sql.ResultSetMetaData dataSetMD = dataSet.getMetaData();
              if (hvOverrideColumns == null) {
                hvOverrideColumns = findHuronVidalOverrideColumns(dataSetMD, hvEosSuffix);
              }
              int cols = dataSetMD.getColumnCount();
              boolean hasKIJTTypeCPAcol = false;
              String colname = "KIJTTypeCPA";
              for (int x = 1; x <= cols; x++) {
                if (colname.equals(dataSetMD.getColumnName(x))) {
                  hasKIJTTypeCPAcol = true;
                }
              }

              // System.out.println("class name " +
              // phase.getClass().getName());
              if ((!phase.getClass().getName().equals("neqsim.thermo.phase.PhaseSrkCPAs") || !hasKIJTTypeCPAcol)
                  && !phase.getClass().getName().equals("neqsim.thermo.phase.PhaseSoreideWhitson")) {
                intparamTType[k][l] = Integer.parseInt(dataSet.getString("KIJTType"));
              } else {
                intparamTType[k][l] = Integer.parseInt(dataSet.getString("KIJTTypeCPA"));
                // TODO: implement in all dbs
              }
              intparamTType[l][k] = intparamTType[k][l];

              loadHuronVidalParameters(dataSet, hvOverrideColumns, tempk, templ);

              wijCalcOrFitted[k][l] = Integer.parseInt(dataSet.getString("CalcWij"));
              wijCalcOrFitted[l][k] = wijCalcOrFitted[k][l];

              wij[0][k][l] = Double.parseDouble(dataSet.getString("w1"));
              wij[0][l][k] = wij[0][k][l];
              wij[1][k][l] = Double.parseDouble(dataSet.getString("w2"));
              wij[1][l][k] = wij[1][k][l];
              wij[2][k][l] = Double.parseDouble(dataSet.getString("w3"));
              wij[2][l][k] = wij[2][k][l];

              classicOrWS[k][l] = dataSet.getString("WSTYPE").trim();
              classicOrWS[l][k] = classicOrWS[k][l];

              WSintparam[k][l] = Double.parseDouble(dataSet.getString("kijWS"));
              WSintparam[k][l] = Double.parseDouble(dataSet.getString("KIJWSunifac"));
              WSintparam[l][k] = WSintparam[k][l];

              NRTLalpha[k][l] = Double.parseDouble(dataSet.getString("NRTLalpha"));
              NRTLalpha[l][k] = NRTLalpha[k][l];

              NRTLDij[tempk][templ] = Double.parseDouble(dataSet.getString("NRTLgij"));
              NRTLDij[templ][tempk] = Double.parseDouble(dataSet.getString("NRTLgji"));

              NRTLDijT[tempk][templ] = Double.parseDouble(dataSet.getString("WSgijT"));
              NRTLDijT[templ][tempk] = Double.parseDouble(dataSet.getString("WSgjiT"));
            } catch (InvalidHuronVidalParametersException | InvalidDirectionalTemperatureCoefficientException ex) {
              throw ex;
            } catch (Exception ex) {
              // System.out.println("err in thermo mix.....");
              // System.out.println(ex.toString());
              if (isCalcEOSInteractionParameters()) {
                intparam[k][l] = 1.0 - Math.pow((2.0
                    * Math.sqrt(Math.pow(phase.getComponent(l).getCriticalVolume(), 1.0 / 3.0)
                        * Math.pow(phase.getComponent(k).getCriticalVolume(), 1.0 / 3.0))
                    / (Math.pow(phase.getComponent(l).getCriticalVolume(), 1.0 / 3.0)
                        + Math.pow(phase.getComponent(k).getCriticalVolume(), 1.0 / 3.0))),
                    nEOSkij);
                // System.out.println("intparam not defined ....
                // CALCULATING intparam
                // between "
                // +component_name2 + " and " +
                // component_name+ " to " +
                // intparam[k][l]);
              } else if (BIPEstimator.canEstimateMercuryHydrocarbonKij(phase.getComponent(k), phase.getComponent(l))) {
                boolean usePR = phase.getClass().getName().toLowerCase().contains("phasepr");
                intparam[k][l] = BIPEstimator.estimateMercuryHydrocarbonKij(phase.getComponent(k),
                    phase.getComponent(l), usePR);
                intparamT[k][l] = 0.0;
              } else if ((component_name.equals("CO2") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("CO2") && phase.getComponent(k).isIsTBPfraction())) {
                intparam[k][l] = 0.1;
              } else if ((component_name.equals("nitrogen") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("nitrogen") && phase.getComponent(k).isIsTBPfraction())) {
                intparam[k][l] = 0.08;
              } else if ((component_name.equals("water") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("water") && phase.getComponent(k).isIsTBPfraction())) {
                intparam[k][l] = 0.2;

                if (phase instanceof PhaseSrkCPA) {
                  // Covers PhaseSrkCPA, PhaseSrkCPAs,
                  // PhaseElectrolyteCPAMM, and any future
                  // subclasses
                  // intparam[k][l] = -0.0685; // taken from Riaz
                  // et a. 2012

                  double molmassPC = phase.getComponent(l).getMolarMass();
                  if (phase.getComponent(k).isIsTBPfraction()) {
                    molmassPC = phase.getComponents()[k].getMolarMass();
                  }
                  double intparamkPC = -0.1533 * Math.log(1000.0 * molmassPC) + 0.7055;
                  intparam[k][l] = intparamkPC;
                  // System.out.println("kij water-HC " +
                  // intparam[k][l]);

                  intparamT[k][l] = 0.0;
                }
              } else if ((component_name.equals("MEG") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("MEG") && phase.getComponents()[k].isIsTBPfraction())) {
                intparam[k][l] = 0.2;
                if (phase instanceof PhaseSrkCPA) {
                  // Covers PhaseSrkCPA, PhaseSrkCPAs,
                  // PhaseElectrolyteCPAMM, and any future
                  // subclasses
                  double molmassPC = phase.getComponent(l).getMolarMass();
                  if (phase.getComponents()[k].isIsTBPfraction()) {
                    molmassPC = phase.getComponents()[k].getMolarMass();
                  }
                  double intparamkPC = -0.0701 * Math.log(1000.0 * molmassPC) + 0.3521;
                  intparam[k][l] = intparamkPC;
                  // System.out.println("kij MEG-HC " +
                  // intparam[k][l]);
                  // intparam[k][l] = 0.01;
                  intparamT[k][l] = 0.0;
                }
              } else if ((component_name.equals("ethanol") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("ethanol") && phase.getComponents()[k].isIsTBPfraction())) {
                intparam[k][l] = 0.0;
                if (phase instanceof PhaseSrkCPA) {
                  // Covers PhaseSrkCPA, PhaseSrkCPAs,
                  // PhaseElectrolyteCPAMM, and any future
                  // subclasses
                  intparam[k][l] = -0.05;
                  intparamT[k][l] = 0.0;
                  if (phase.getComponents()[k].getMolarMass() > (200.0 / 1000.0)
                      || phase.getComponent(l).getMolarMass() > (200.0 / 1000.0)) {
                    intparam[k][l] = -0.1;
                  }
                }
              } else if ((component_name.equals("methanol") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("methanol") && phase.getComponents()[k].isIsTBPfraction())) {
                intparam[k][l] = 0.0;
                if (phase instanceof PhaseSrkCPA) {
                  // Covers PhaseSrkCPA, PhaseSrkCPAs,
                  // PhaseElectrolyteCPAMM, and any future
                  // subclasses
                  intparam[k][l] = -0.1;
                  intparamT[k][l] = 0.0;
                  if (phase.getComponents()[k].getMolarMass() > (200.0 / 1000.0)
                      || phase.getComponent(l).getMolarMass() > (200.0 / 1000.0)) {
                    intparam[k][l] = -0.2;
                  }
                }
              } else if ((component_name.equals("TEG") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("TEG") && phase.getComponents()[k].isIsTBPfraction())) {
                intparam[k][l] = 0.12;
                if (phase instanceof PhaseSrkCPA) {
                  // Covers PhaseSrkCPA, PhaseSrkCPAs,
                  // PhaseElectrolyteCPAMM, and any future
                  // subclasses
                  intparam[k][l] = 0.12;
                  intparamT[k][l] = 0.0;
                }
              } else if ((component_name.equals("S8") && phase.getComponent(l).isIsTBPfraction())
                  || (component_name2.equals("S8") && phase.getComponents()[k].isIsTBPfraction())) {
                intparam[k][l] = 0.05;
              } else {
                // if((component_name2.equals("CO2") ||
                // component_name.equals("CO2")) && k!=l)
                // intparam[k][l] = 0.1;
                // else if((component_name2.equals("H2S") ||
                // component_name.equals("H2S")) && k!=l)
                // intparam[k][l] = 0.2;
                // else if((component_name2.equals("water")
                // ||
                // component_name.equals("water")) && k!=l)
                // intparam[k][l] = 0.5;
                // else intparam[k][l] = 0.0;
                // System.out.println("intparam not defined .... setting
                // intparam
                // between " +
                // component_name2 + " and " +
                // component_name + " to " +
                // intparam[k][l]);
              }

              // intparam[l][k] = intparam[k][l];
              // intparamT[l][k] = intparamT[k][l];
              if (!phase.getClass().getName().equals("neqsim.thermo.phase.PhaseSoreideWhitson")) {
                intparamij[k][l] = intparam[k][l];
                intparamij[l][k] = intparam[k][l];
                intparamji[k][l] = intparam[k][l];
                intparamji[l][k] = intparam[k][l];
              }
              // System.out.println("kij set to " + intparam[l][k] + " " +
              // component_name2 + " " +
              // component_name);

              classicOrHV[k][l] = "Classic";
              classicOrHV[l][k] = classicOrHV[k][l];

              classicOrWS[k][l] = "Classic";
              classicOrWS[l][k] = classicOrWS[k][l];
            } finally {
              intparam[l][k] = intparam[k][l];
              intparamT[l][k] = intparamT[k][l];
              if (!directionalTemperatureLoaded && (intparamijT != null || intparamjiT != null)) {
                // Another pair has directional coefficients; this one shares its single coefficient.
                ensureDirectionalTemperatureCoefficients();
                intparamijT[k][l] = intparamT[k][l];
                intparamijT[l][k] = intparamT[k][l];
                intparamjiT[k][l] = intparamT[k][l];
                intparamjiT[l][k] = intparamT[k][l];
              }
              try {
                if (dataSet != null) {
                  dataSet.close();
                }
              } catch (Exception ex) {
                logger.error("err closing dataSet IN MIX...", ex);
              }
            }
          }
        }
      }
    } catch (InvalidHuronVidalParametersException | InvalidDirectionalTemperatureCoefficientException ex) {
      throw ex;
    } catch (Exception ex) {
      logger.error("error reading from database", ex);
    }
  }

  /**
   * Finds the optional INTER columns that give each limit of a composition-dependent CPA pair its own temperature
   * coefficient.
   *
   * @param metadata interaction-table metadata
   * @return one-based indices of {@code cpakijxT_SRK} and {@code cpakjixT_SRK}, zero for a column the table lacks
   * @throws java.sql.SQLException if the table metadata cannot be read
   */
  static int[] findDirectionalTemperatureColumns(java.sql.ResultSetMetaData metadata) throws java.sql.SQLException {
    int[] indices = new int[DIRECTIONAL_TEMPERATURE_COLUMNS.length];
    for (int column = 1; column <= metadata.getColumnCount(); column++) {
      String name = metadata.getColumnName(column);
      for (int parameter = 0; parameter < indices.length; parameter++) {
        if (DIRECTIONAL_TEMPERATURE_COLUMNS[parameter].equalsIgnoreCase(name)) {
          indices[parameter] = column;
        }
      }
    }
    return indices;
  }

  /**
   * Loads the temperature coefficients of the two limits of a composition-dependent pair. A missing column or a blank
   * value gives that limit the pair's shared coefficient, so a table without the columns behaves as before. The
   * directional matrices are allocated only when a limit differs from the shared coefficient.
   *
   * @param row interaction-table row positioned on the selected component pair
   * @param columns indices from {@link #findDirectionalTemperatureColumns(java.sql.ResultSetMetaData)}
   * @param first phase index corresponding to the row's COMP1
   * @param second phase index corresponding to the row's COMP2
   * @param shared temperature coefficient used for a limit without a value of its own
   * @throws java.sql.SQLException if the row cannot be read
   * @throws IllegalArgumentException if a populated coefficient is malformed or not finite
   */
  void loadDirectionalTemperatureCoefficients(java.sql.ResultSet row, int[] columns, int first, int second,
      double shared) throws java.sql.SQLException {
    double firstLimit = readDirectionalTemperatureCoefficient(row, columns[0], shared);
    double secondLimit = readDirectionalTemperatureCoefficient(row, columns[1], shared);
    if (intparamijT == null && intparamjiT == null && firstLimit == shared && secondLimit == shared) {
      return;
    }
    ensureDirectionalTemperatureCoefficients();
    intparamijT[first][second] = firstLimit;
    intparamjiT[second][first] = firstLimit;
    intparamjiT[first][second] = secondLimit;
    intparamijT[second][first] = secondLimit;
  }

  /**
   * Reads one optional temperature coefficient.
   *
   * @param row interaction-table row positioned on the selected component pair
   * @param column one-based column index, or zero when the table lacks the column
   * @param shared value returned for a missing column or a blank cell
   * @return the coefficient to use
   * @throws java.sql.SQLException if the row cannot be read
   * @throws IllegalArgumentException if the cell is populated with a malformed or non-finite number
   */
  private static double readDirectionalTemperatureCoefficient(java.sql.ResultSet row, int column, double shared)
      throws java.sql.SQLException {
    if (column <= 0) {
      return shared;
    }
    String value = row.getString(column);
    if (value == null || value.trim().length() == 0) {
      return shared;
    }
    double coefficient;
    try {
      coefficient = Double.parseDouble(value.trim());
    } catch (NumberFormatException ex) {
      throw new InvalidDirectionalTemperatureCoefficientException(
          "Malformed " + DIRECTIONAL_TEMPERATURE_COLUMNS[0] + "/" + DIRECTIONAL_TEMPERATURE_COLUMNS[1] + " value '"
              + value + "' for " + row.getString("COMP1") + "/" + row.getString("COMP2"),
          ex);
    }
    if (Double.isNaN(coefficient) || Double.isInfinite(coefficient)) {
      throw new InvalidDirectionalTemperatureCoefficientException(
          DIRECTIONAL_TEMPERATURE_COLUMNS[0] + "/" + DIRECTIONAL_TEMPERATURE_COLUMNS[1] + " must be finite for "
              + row.getString("COMP1") + "/" + row.getString("COMP2"),
          null);
    }
    return coefficient;
  }

  /**
   * Chooses a cubic-EOS parameter family without applying it to CPA or unrelated models.
   *
   * @param phase phase selecting the equation of state
   * @return optional database suffix, or an empty string for legacy-only selection
   */
  static String getHuronVidalEosSuffix(PhaseInterface phase) {
    if (phase instanceof PhaseCPAInterface) {
      return "";
    }
    if (phase instanceof PhasePrEos) {
      return "_PR";
    }
    return phase instanceof PhaseSrkEos ? "_SRK" : "";
  }

  /**
   * Resolves optional override columns once for the interaction-table schema during fluid setup.
   *
   * @param metadata interaction-table metadata
   * @param suffix selected EOS suffix, or an empty string for legacy-only selection
   * @return six JDBC column indices, or an empty array when the optional family is absent
   * @throws java.sql.SQLException if the table metadata cannot be read
   * @throws IllegalArgumentException if only part of the selected optional family exists
   */
  static int[] findHuronVidalOverrideColumns(java.sql.ResultSetMetaData metadata, String suffix)
      throws java.sql.SQLException {
    if (suffix.length() == 0) {
      return new int[0];
    }
    int[] indices = new int[HV_PARAMETER_COLUMNS.length];
    int count = 0;
    for (int column = 1; column <= metadata.getColumnCount(); column++) {
      String name = metadata.getColumnName(column);
      for (int parameter = 0; parameter < HV_PARAMETER_COLUMNS.length; parameter++) {
        if ((HV_PARAMETER_COLUMNS[parameter] + suffix).equalsIgnoreCase(name)) {
          indices[parameter] = column;
          count++;
        }
      }
    }
    if (count != 0 && count != HV_PARAMETER_COLUMNS.length) {
      throw new InvalidHuronVidalParametersException(
          "Incomplete Huron-Vidal " + suffix + " column family: all six override columns are required", null);
    }
    return count == 0 ? new int[0] : indices;
  }

  /**
   * Loads one complete directed EOS-specific set, or the unchanged legacy set when every override is blank.
   *
   * @param row interaction-table row positioned on the selected component pair
   * @param overrideColumns selected EOS column indices, or an empty array when absent
   * @param first phase index corresponding to the row's COMP1
   * @param second phase index corresponding to the row's COMP2
   * @throws java.sql.SQLException if the legacy row cannot be read
   * @throws IllegalArgumentException if a populated selected override is partial, non-finite or malformed
   */
  void loadHuronVidalParameters(java.sql.ResultSet row, int[] overrideColumns, int first, int second)
      throws java.sql.SQLException {
    String[] values = new String[HV_PARAMETER_COLUMNS.length];
    int populated = 0;
    for (int parameter = 0; parameter < overrideColumns.length; parameter++) {
      String value = row.getString(overrideColumns[parameter]);
      if (value != null && value.trim().length() != 0) {
        values[parameter] = value.trim();
        populated++;
      }
    }
    boolean overridden = populated != 0;
    if (overridden && populated != values.length) {
      throw new InvalidHuronVidalParametersException(
          "Incomplete EOS-specific Huron-Vidal parameters for " + row.getString("COMP1") + "/" + row.getString("COMP2")
              + ": all six values are required; leave all blank for legacy fallback",
          null);
    }
    if (!overridden) {
      for (int parameter = 0; parameter < values.length; parameter++) {
        values[parameter] = row.getString(HV_PARAMETER_COLUMNS[parameter]);
      }
    }
    String type = values[0].trim();
    double[] coefficients = new double[values.length - 1];
    try {
      if (overridden && !"HV".equals(type) && !"Classic".equals(type)) {
        throw new IllegalArgumentException("HVTYPE must be HV or Classic");
      }
      for (int parameter = 1; parameter < values.length; parameter++) {
        coefficients[parameter - 1] = Double.parseDouble(values[parameter]);
        if (overridden && !Double.isFinite(coefficients[parameter - 1])) {
          throw new IllegalArgumentException("Huron-Vidal coefficients must be finite");
        }
      }
    } catch (IllegalArgumentException ex) {
      if (overridden) {
        throw new InvalidHuronVidalParametersException(
            "Invalid EOS-specific Huron-Vidal parameters for " + row.getString("COMP1") + "/" + row.getString("COMP2"),
            ex);
      }
      throw ex;
    }
    classicOrHV[first][second] = type;
    classicOrHV[second][first] = type;
    HValpha[first][second] = coefficients[0];
    HValpha[second][first] = coefficients[0];
    HVDij[first][second] = coefficients[1];
    HVDij[second][first] = coefficients[2];
    HVDijT[first][second] = coefficients[3];
    HVDijT[second][first] = coefficients[4];
  }

  /**
   * resetMixingRule.
   *
   * @param i a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a {@link neqsim.thermo.mixingrule.EosMixingRulesInterface} object
   */
  public EosMixingRulesInterface resetMixingRule(int i, PhaseInterface phase) {
    if (i == 1) {
      mixingRuleName = "no (kij=0)";
      return new ClassicVdW();
    } else if (i == 2) {
      mixingRuleName = "classic";
      return new ClassicSRK();
    } else if (i == 3) {
      // Classic Huron-Vidal
      mixingRuleName = "Huron-Vidal";
      return new SRKHuronVidal2(phase, HValpha, HVDij, classicOrHV);
    } else if (i == 4) {
      mixingRuleName = "Huron-Vidal";
      return new SRKHuronVidal2(phase, HValpha, HVDij, HVDijT, classicOrHV);
    } else if (i == 5) {
      mixingRuleName = "Wong-Sandler";
      return new WongSandlerMixingRule(phase, NRTLalpha, NRTLDij, NRTLDijT, classicOrWS);
    } else if (i == 6) {
      // Exactly the same as 5
      mixingRuleName = "Wong-Sandler";
      return new WongSandlerMixingRule(phase, NRTLalpha, NRTLDij, NRTLDijT, classicOrWS);
    } else if (i == 7) {
      mixingRuleName = "classic-CPA";
      return new ClassicSRK();
    } else if (i == 8) {
      mixingRuleName = "classic-T";
      return new ClassicSRKT();
    } else if (i == 9) {
      mixingRuleName = "classic-CPA_T";
      return new ClassicSRKT2();
    } else if (i == 10) {
      // return new ElectrolyteMixRule(phase, HValpha, HVgij, HVgii,
      // classicOrHV,wij);}
      if (areMatricesEqual(intparamij, intparamji, 1e-8) && !hasDirectionalTemperatureCoefficients()) {
        if (maxAbsoluteValue(intparamT) < 1e-8) {
          mixingRuleName = "classic-CPA";
          return new ClassicSRK();
        }
        mixingRuleName = "classic-CPA_T";
        return new ClassicSRKT2();
      } else {
        mixingRuleName = "classic-CPA_Tx";
        return new ClassicSRKT2x();
      }
    } else if (i == 11) {
      mixingRuleName = "Whitson-Soreide Mixing Rule";
      return new WhitsonSoreideMixingRule();
    } else if (i == 12) {
      mixingRuleName = "Temperature dependent classic";
      return new ClassicSRKT(1);
    } else {
      return new ClassicVdW();
    }
  }

  /**
   * Tells whether any pair has a limit whose temperature coefficient differs from the pair's shared coefficient. Such a
   * pair needs the composition-dependent rule even when its two limits are equal at one temperature.
   *
   * @return true if {@link #intparamijT} or {@link #intparamjiT} differs from {@link #intparamT}
   */
  private boolean hasDirectionalTemperatureCoefficients() {
    return (intparamijT != null && !areMatricesEqual(intparamijT, intparamT, 0.0))
        || (intparamjiT != null && !areMatricesEqual(intparamjiT, intparamT, 0.0));
  }

  /**
   * Gives each limit of every pair its own temperature coefficient, starting from the shared one, when a handler was
   * built or deserialized without them.
   */
  private void ensureDirectionalTemperatureCoefficients() {
    if (intparamijT == null) {
      intparamijT = copyMatrix(intparamT);
    }
    if (intparamjiT == null) {
      intparamjiT = copyMatrix(intparamT);
    }
  }

  /**
   * Copies a rectangular matrix.
   *
   * @param matrix matrix to copy
   * @return independent copy
   * @throws IllegalStateException if the matrix is null
   */
  private static double[][] copyMatrix(double[][] matrix) {
    if (matrix == null) {
      throw new IllegalStateException("The selected mixing rule has no temperature-dependent interaction parameters");
    }
    double[][] copy = new double[matrix.length][];
    for (int i = 0; i < matrix.length; i++) {
      copy[i] = matrix[i] == null ? null : matrix[i].clone();
    }
    return copy;
  }

  /**
   * Compares two numeric matrices using an absolute tolerance.
   *
   * @param firstMatrix the first matrix to compare, or {@code null}
   * @param secondMatrix the second matrix to compare, or {@code null}
   * @param tolerance the non-negative absolute tolerance for each element
   * @return {@code true} if both matrices have the same shape and all values differ by no more than {@code tolerance}
   */
  private static boolean areMatricesEqual(double[][] firstMatrix, double[][] secondMatrix, double tolerance) {
    if (firstMatrix == secondMatrix) {
      return true;
    }
    if (firstMatrix == null || secondMatrix == null || firstMatrix.length != secondMatrix.length) {
      return false;
    }

    for (int rowIndex = 0; rowIndex < firstMatrix.length; rowIndex++) {
      double[] firstRow = firstMatrix[rowIndex];
      double[] secondRow = secondMatrix[rowIndex];
      if (firstRow == secondRow) {
        continue;
      }
      if (firstRow == null || secondRow == null || firstRow.length != secondRow.length) {
        return false;
      }
      for (int columnIndex = 0; columnIndex < firstRow.length; columnIndex++) {
        if (Math.abs(firstRow[columnIndex] - secondRow[columnIndex]) > tolerance) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Calculates the largest absolute value in a numeric matrix.
   *
   * @param matrix the matrix to scan, or {@code null}
   * @return the maximum absolute value, or {@code 0.0} when the matrix has no values
   */
  private static double maxAbsoluteValue(double[][] matrix) {
    double maximumAbsoluteValue = 0.0;
    if (matrix == null) {
      return maximumAbsoluteValue;
    }

    for (int rowIndex = 0; rowIndex < matrix.length; rowIndex++) {
      double[] row = matrix[rowIndex];
      if (row == null) {
        continue;
      }
      for (int columnIndex = 0; columnIndex < row.length; columnIndex++) {
        maximumAbsoluteValue = Math.max(maximumAbsoluteValue, Math.abs(row[columnIndex]));
      }
    }
    return maximumAbsoluteValue;
  }

  /**
   * Identifies the HV rules whose calculation state can be copied independently.
   *
   * @param source configured rule
   * @return true for the standard HV implementation with a modified-NRTL or UNIFAC (also PSRK and UMR-PRU) GE phase
   */
  public boolean canCopyHuronVidalRule(EosMixingRulesInterface source) {
    if (source == null || source.getClass() != SRKHuronVidal2.class) {
      return false;
    }
    PhaseGE gePhase = ((SRKHuronVidal2) source).gePhase;
    return gePhase.getClass() == PhaseGENRTLmodifiedHV.class || gePhase instanceof PhaseGEUnifac;
  }

  /**
   * Copies retained HV work state into this already detached parameter handler.
   *
   * <p>
   * The caller must first clone the parameter handler. No database setup, flash or thermodynamic reevaluation is
   * performed. Other GE implementations require their own ownership contract and are rejected.
   * </p>
   *
   * @param source standard HV rule with a modified-NRTL or UNIFAC GE phase to copy
   * @param phase copied EOS phase that will own the rule
   * @return rule owned by this handler and bound to the copied phase
   * @throws IllegalArgumentException if the rule does not have the supported ownership contract
   */
  public EosMixingRulesInterface copyHuronVidalRule(EosMixingRulesInterface source, PhaseInterface phase) {
    if (!canCopyHuronVidalRule(source)) {
      throw new IllegalArgumentException("Only standard HV state with a modified-NRTL or UNIFAC phase can be copied");
    }
    return new SRKHuronVidal2((SRKHuronVidal2) source, phase);
  }

  /**
   * Copies a nullable calculation vector.
   *
   * @param values retained vector, or null before initialization
   * @return detached vector, or null
   */
  private static double[] copyHvVector(double[] values) {
    return values == null ? null : values.clone();
  }

  /**
   * Copies every row of a nullable calculation matrix.
   *
   * @param values retained matrix, or null before initialization
   * @return detached matrix, or null
   */
  private static double[][] copyHvMatrix(double[][] values) {
    if (values == null) {
      return null;
    }
    double[][] copy = new double[values.length][];
    for (int row = 0; row < values.length; row++) {
      copy[row] = copyHvVector(values[row]);
    }
    return copy;
  }

  /** {@inheritDoc} */
  @Override
  public EosMixingRuleHandler clone() {
    EosMixingRuleHandler clonedSystem = null;
    try {
      clonedSystem = (EosMixingRuleHandler) super.clone();
    } catch (CloneNotSupportedException ex) {
      logger.error("Cloning failed.", ex);
      throw new RuntimeException("Cloning EosMixingRuleHandler failed", ex);
    }

    // Deep copy 2D arrays to ensure thread safety
    if (intparam != null) {
      clonedSystem.intparam = new double[intparam.length][];
      for (int i = 0; i < intparam.length; i++) {
        if (intparam[i] != null) {
          clonedSystem.intparam[i] = intparam[i].clone();
        }
      }
    }
    if (intparamT != null) {
      clonedSystem.intparamT = new double[intparamT.length][];
      for (int i = 0; i < intparamT.length; i++) {
        if (intparamT[i] != null) {
          clonedSystem.intparamT[i] = intparamT[i].clone();
        }
      }
    }
    if (intparamij != null) {
      clonedSystem.intparamij = new double[intparamij.length][];
      for (int i = 0; i < intparamij.length; i++) {
        if (intparamij[i] != null) {
          clonedSystem.intparamij[i] = intparamij[i].clone();
        }
      }
    }
    if (intparamji != null) {
      clonedSystem.intparamji = new double[intparamji.length][];
      for (int i = 0; i < intparamji.length; i++) {
        if (intparamji[i] != null) {
          clonedSystem.intparamji[i] = intparamji[i].clone();
        }
      }
    }
    if (intparamijT != null) {
      clonedSystem.intparamijT = copyMatrix(intparamijT);
    }
    if (intparamjiT != null) {
      clonedSystem.intparamjiT = copyMatrix(intparamjiT);
    }
    if (intparamTType != null) {
      clonedSystem.intparamTType = new int[intparamTType.length][];
      for (int i = 0; i < intparamTType.length; i++) {
        if (intparamTType[i] != null) {
          clonedSystem.intparamTType[i] = intparamTType[i].clone();
        }
      }
    }
    if (WSintparam != null) {
      clonedSystem.WSintparam = new double[WSintparam.length][];
      for (int i = 0; i < WSintparam.length; i++) {
        if (WSintparam[i] != null) {
          clonedSystem.WSintparam[i] = WSintparam[i].clone();
        }
      }
    }
    if (HVDij != null) {
      clonedSystem.HVDij = new double[HVDij.length][];
      for (int i = 0; i < HVDij.length; i++) {
        if (HVDij[i] != null) {
          clonedSystem.HVDij[i] = HVDij[i].clone();
        }
      }
    }
    if (HVDijT != null) {
      clonedSystem.HVDijT = new double[HVDijT.length][];
      for (int i = 0; i < HVDijT.length; i++) {
        if (HVDijT[i] != null) {
          clonedSystem.HVDijT[i] = HVDijT[i].clone();
        }
      }
    }
    if (HValpha != null) {
      clonedSystem.HValpha = new double[HValpha.length][];
      for (int i = 0; i < HValpha.length; i++) {
        if (HValpha[i] != null) {
          clonedSystem.HValpha[i] = HValpha[i].clone();
        }
      }
    }
    if (NRTLDij != null) {
      clonedSystem.NRTLDij = new double[NRTLDij.length][];
      for (int i = 0; i < NRTLDij.length; i++) {
        if (NRTLDij[i] != null) {
          clonedSystem.NRTLDij[i] = NRTLDij[i].clone();
        }
      }
    }
    if (NRTLDijT != null) {
      clonedSystem.NRTLDijT = new double[NRTLDijT.length][];
      for (int i = 0; i < NRTLDijT.length; i++) {
        if (NRTLDijT[i] != null) {
          clonedSystem.NRTLDijT[i] = NRTLDijT[i].clone();
        }
      }
    }
    if (NRTLalpha != null) {
      clonedSystem.NRTLalpha = new double[NRTLalpha.length][];
      for (int i = 0; i < NRTLalpha.length; i++) {
        if (NRTLalpha[i] != null) {
          clonedSystem.NRTLalpha[i] = NRTLalpha[i].clone();
        }
      }
    }
    // Deep copy 3D array
    if (wij != null) {
      clonedSystem.wij = new double[wij.length][][];
      for (int i = 0; i < wij.length; i++) {
        if (wij[i] != null) {
          clonedSystem.wij[i] = new double[wij[i].length][];
          for (int j = 0; j < wij[i].length; j++) {
            if (wij[i][j] != null) {
              clonedSystem.wij[i][j] = wij[i][j].clone();
            }
          }
        }
      }
    }
    if (wijCalcOrFitted != null) {
      clonedSystem.wijCalcOrFitted = new int[wijCalcOrFitted.length][];
      for (int i = 0; i < wijCalcOrFitted.length; i++) {
        if (wijCalcOrFitted[i] != null) {
          clonedSystem.wijCalcOrFitted[i] = wijCalcOrFitted[i].clone();
        }
      }
    }
    if (classicOrHV != null) {
      clonedSystem.classicOrHV = new String[classicOrHV.length][];
      for (int i = 0; i < classicOrHV.length; i++) {
        if (classicOrHV[i] != null) {
          clonedSystem.classicOrHV[i] = classicOrHV[i].clone();
        }
      }
    }
    if (classicOrWS != null) {
      clonedSystem.classicOrWS = new String[classicOrWS.length][];
      for (int i = 0; i < classicOrWS.length; i++) {
        if (classicOrWS[i] != null) {
          clonedSystem.classicOrWS[i] = classicOrWS[i].clone();
        }
      }
    }
    return clonedSystem;
  }

  public class ClassicVdW implements EosMixingRulesInterface {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** {@inheritDoc} */
    @Override
    public String getName() {
      return mixingRuleName;
    }

    /** {@inheritDoc} */
    @Override
    public PhaseInterface getGEPhase() {
      return null;
    }

    /** {@inheritDoc} */
    @Override
    public void setMixingRuleGEModel(java.lang.String GEmodel) {
      mixingRuleGEModel = GEmodel;
    }

    /** {@inheritDoc} */
    @Override
    public double getBinaryInteractionParameter(int i, int j) {
      if (i == j) {
        return 0.0;
      }
      return intparam[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public double[][] getBinaryInteractionParameters() {
      return intparam;
    }

    public void prettyPrintKij() {
    }

    /** {@inheritDoc} */
    @Override
    public double getBinaryInteractionParameterT1(int i, int j) {
      // The rule without interactions has no temperature coefficients.
      if (i == j || intparamT == null) {
        return 0.0;
      }
      return intparamT[i][j];
    }

    /**
     * Getter for bmixType.
     *
     * @return the bmixType
     */
    @Override
    public int getBmixType() {
      return bmixType;
    }

    /**
     * Setter for bmixType.
     *
     * @param bmixType2 the bmixType to set
     */
    @Override
    public void setBmixType(int bmixType2) {
      bmixType = bmixType2;
    }

    /**
     * getbij.
     *
     * @param compi first component
     * @param compj second component
     * @return binary interaction parameter bij
     */
    public double getbij(ComponentEosInterface compi, ComponentEosInterface compj) {
      switch (getBmixType()) {
      case 0:
        return (compi.getb() + compj.getb()) * 0.5;
      case 1:
        // return (compi.getb() + compj.getb()) * 0.5;
        double temp = (Math.sqrt(compi.getb()) + Math.sqrt(compj.getb())) * 0.5;
        return temp * temp;
      // return Math.pow((Math.sqrt(compi.getb())+Math.sqrt(compj.getb()))/2.0, 2.0);
      // return
      // Math.pow(0.5*(Math.pow(compi.getb(),1.0/3.0)+Math.pow(compj.getb(),1.0/3.0)),3.0);
      // return
      // Math.sqrt(compi.getb()*compj.getb())*(1.0-intparam[compi.getComponentNumber()][compj.getComponentNumber()]);
      // return
      // Math.pow(0.5*(Math.pow(compi.getb(),3.0/4.0)+Math.pow(compj.getb(),3.0/4.0)),4.0/3.0);
      default:
        return (compi.getb() + compj.getb()) * 0.5;
      }
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryInteractionParameter(int i, int j, double value) {
      // System.out.println("intparam: " + intparam[i][j] + " value " + value);
      intparam[i][j] = value;
      intparam[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryInteractionParameterij(int i, int j, double value) {
      intparamij[i][j] = value;
      intparamji[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryInteractionParameterji(int i, int j, double value) {
      // System.out.println("intparam: " + intparam[i][j] + " value " + value);
      intparamji[i][j] = value;
      intparamij[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryInteractionParameterT1(int i, int j, double value) {
      // System.out.println("intparam: " + intparam[i][j] + " value " + value);
      intparamT[i][j] = value;
      intparamT[j][i] = value;
      // The shared coefficient applies to both limits of the pair.
      if (intparamijT != null) {
        intparamijT[i][j] = value;
        intparamijT[j][i] = value;
      }
      if (intparamjiT != null) {
        intparamjiT[i][j] = value;
        intparamjiT[j][i] = value;
      }
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryInteractionParameterijT1(int i, int j, double value) {
      ensureDirectionalTemperatureCoefficients();
      intparamijT[i][j] = value;
      intparamjiT[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public void setBinaryInteractionParameterjiT1(int i, int j, double value) {
      ensureDirectionalTemperatureCoefficients();
      intparamjiT[i][j] = value;
      intparamijT[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public double getBinaryInteractionParameterij(int i, int j) {
      if (i == j || intparamij == null) {
        return 0.0;
      }
      return intparamij[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public double getBinaryInteractionParameterji(int i, int j) {
      if (i == j || intparamji == null) {
        return 0.0;
      }
      return intparamji[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public double getBinaryInteractionParameterijT1(int i, int j) {
      final double[][] coefficients = intparamijT != null ? intparamijT : intparamT;
      if (i == j || coefficients == null) {
        return 0.0;
      }
      return coefficients[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public double getBinaryInteractionParameterjiT1(int i, int j) {
      final double[][] coefficients = intparamjiT != null ? intparamjiT : intparamT;
      if (i == j || coefficients == null) {
        return 0.0;
      }
      return coefficients[i][j];
    }

    /**
     * Setter for property CalcEOSInteractionParameters.
     *
     * @param CalcEOSInteractionParameters2 New value of property CalcEOSInteractionParameters.
     */
    @Override
    public void setCalcEOSInteractionParameters(boolean CalcEOSInteractionParameters2) {
      calcEOSInteractionParameters = CalcEOSInteractionParameters2;
    }

    /** {@inheritDoc} */
    @Override
    public void setnEOSkij(double n) {
      nEOSkij = n;
    }

    public double getA() {
      return Atot;
    }

    public double getB() {
      return Btot;
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      // Pre-compute n_i * sqrt(aT_i) for active components, skip zero-mole
      double[] nSqrtA = new double[numbcomp];
      int activeCount = 0;
      int[] activeIdx = new int[numbcomp];
      for (int i = 0; i < numbcomp; i++) {
        double ni = compArray[i].getNumberOfMolesInPhase();
        if (ni < 1e-100) {
          continue;
        }
        nSqrtA[i] = ni * Math.sqrt(compArray[i].getaT());
        activeIdx[activeCount++] = i;
      }

      // Upper-triangle sum: A = sum_i(nSqrtA_i^2) + 2*sum_{i<j}(nSqrtA_i*nSqrtA_j)
      for (int ii = 0; ii < activeCount; ii++) {
        int i = activeIdx[ii];
        double nSqrtAi = nSqrtA[i];
        A += nSqrtAi * nSqrtAi;
        for (int jj = ii + 1; jj < activeCount; jj++) {
          A += 2.0 * nSqrtAi * nSqrtA[activeIdx[jj]];
        }
      }

      Atot = A;
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcB(PhaseInterface phase, double T, double P, int n) {
      if (bmixType == 0) {
        double B = 0.0;
        final ComponentEosInterface[] comp = (ComponentEosInterface[]) phase.getcomponentArray();
        for (int i = 0; i < n; i++) {
          B += comp[i].getNumberOfMolesInPhase() * comp[i].getb();
        }
        return Btot = B;
      }
      // fallback: your current general double-sum
      return calcBFull(phase, T, P, n);
    }

    /** {@inheritDoc} */
    @Override
    public double calcBi(int i, PhaseInterface phase, double T, double P, int n) {
      if (bmixType == 0) {
        return ((ComponentEosInterface[]) phase.getcomponentArray())[i].getb();
      }
      return calcBiFull(i, phase, T, P, n);
    }

    /**
     * Calculates the general covolume sum with calculation-local accumulation.
     *
     * @param phase phase supplying independent component state
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return phase covolume from the general mixing rule
     */
    public double calcBFull(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double calculatedB = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          calculatedB += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase()
              * getbij(compArray[i], compArray[j]); // (compArray[i].getb()+compArray[j].getb())/2;
        }
      }
      calculatedB /= phase.getNumberOfMolesInPhase();
      // Retain the legacy result fields without using shared state as an accumulator.
      B = calculatedB;
      Btot = calculatedB;
      return calculatedB;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      double sqrtAi = ((neqsim.thermo.component.ComponentEos) compArray[compNumb]).sqrtAT;
      double calculatedAi = 0.0;
      for (int j = 0; j < numbcomp; j++) {
        double nj = compArray[j].getNumberOfMolesInPhase();
        if (nj < 1e-100) {
          continue;
        }
        calculatedAi += nj * ((neqsim.thermo.component.ComponentEos) compArray[j]).sqrtAT;
      }

      Ai = calculatedAi;
      return 2.0 * sqrtAi * calculatedAi;
    }

    public double calcBiFull(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double Bi = 0.0;

      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int j = 0; j < numbcomp; j++) {
        Bi += compArray[j].getNumberOfMolesInPhase() * getbij(compArray[compNumb], compArray[j]);
      }

      Bi = (2.0 * Bi - getB()) / phase.getNumberOfMolesInPhase();
      return Bi;
    }

    public double calcBi2(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double Bi = 0.0;

      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double sumk = 0;
      for (int j = 0; j < numbcomp; j++) {
        Bi += compArray[j].getNumberOfMolesInPhase() * getbij(compArray[compNumb], compArray[j]);
        for (int k = 0; k < numbcomp; k++) {
          sumk += compArray[j].getNumberOfMolesInPhase() * compArray[k].getNumberOfMolesInPhase()
              * getbij(compArray[j], compArray[k]);
        }
      }
      double ans1 = phase.getNumberOfMolesInPhase() * Bi - sumk;

      return ans1 / (phase.getNumberOfMolesInPhase() * phase.getNumberOfMolesInPhase());
    }

    /** {@inheritDoc} */
    @Override
    public double calcBij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      if (bmixType == 0) {
        // Linear covolume has no composition curvature. Cached Bi values may not yet
        // exist for later components during their first sequential Finit call.
        return 0.0;
      }
      double bij = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      bij = getbij(compArray[compNumb], compArray[compNumbj]);
      return (2.0 * bij - compArray[compNumb].getBi() - compArray[compNumbj].getBi()) / phase.getNumberOfMolesInPhase();
    }

    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int j = 0; j < numbcomp; j++) {
        aij = 0.5 / Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT())
            * (compArray[compNumb].getaT() * compArray[j].getaDiffT()
                + compArray[j].getaT() * compArray[compNumb].getaDiffT());
        A += compArray[j].getNumberOfMolesInPhase() * aij;
      }

      return 2.0 * A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      aij = ((neqsim.thermo.component.ComponentEos) compArray[compNumb]).sqrtAT
          * ((neqsim.thermo.component.ComponentEos) compArray[compNumbj]).sqrtAT;

      return 2.0 * aij;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int i = 0; i < numbcomp; i++) {
        A += compArray[i].getNumberOfMolesInPhase() * phase.calcAiT(i, phase, temperature, pressure, numbcomp);
      }

      return 0.5 * A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double aij = 0;
      double sqrtaij = 0;
      double tempPow = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      double calculatedATT = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          sqrtaij = Math.sqrt(compArray[i].getaT() * compArray[j].getaT());
          tempPow = compArray[i].getaT() * compArray[j].getaDiffT() + compArray[j].getaT() * compArray[i].getaDiffT();
          aij = 0.5 * ((2.0 * compArray[i].getaDiffT() * compArray[j].getaDiffT()
              + compArray[i].getaT() * compArray[j].getaDiffDiffT()
              + compArray[j].getaT() * compArray[i].getaDiffDiffT()) / sqrtaij
              - tempPow * tempPow / (2.0 * sqrtaij * compArray[i].getaT() * compArray[j].getaT()));
          calculatedATT += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * aij;
        }
      }
      A = calculatedATT;
      return calculatedATT;
    }

    /** {@inheritDoc} */
    @Override
    public ClassicVdW clone() {
      ClassicVdW clonedSystem = null;
      try {
        clonedSystem = (ClassicVdW) super.clone();
      } catch (Exception ex) {
        logger.error("Cloning failed.", ex);
      }

      return clonedSystem;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (obj == null || getClass() != obj.getClass()) {
        return false;
      }
      // ClassicVdW has no fields of its own, but subclasses may add fields.
      // If you add fields to ClassicVdW, compare them here.
      return true;
    }
  }

  public class ClassicSRK extends ClassicVdW {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    public double getkij(double temp, int i, int j) {
      // System.out.println("kij " +intparam[i][j] );
      return intparam[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] comp = (ComponentEosInterface[]) phase.getcomponentArray();

      // Pre-compute sqrt(aT) once per component and skip zero-mole components
      double[] sqrtAT = new double[numbcomp];
      double[] n = new double[numbcomp];
      int[] active = null;
      int m = 0;
      for (int i = 0; i < numbcomp; i++) {
        double ni = comp[i].getNumberOfMolesInPhase();
        if (ni >= 1e-100) {
          n[i] = ni;
          sqrtAT[i] = Math.sqrt(comp[i].getaT());
          if (active != null) {
            active[m] = i;
          }
          m++;
        } else if (active == null) {
          // The first gap ends the identity mapping. Preserve the original indices for kij.
          active = new int[numbcomp];
          for (int j = 0; j < m; j++) {
            active[j] = j;
          }
        }
      }

      // Soave (1972), doi:10.1016/0009-2509(72)80096-4. Count each unlike pair twice.
      double sum = 0.0;
      if (active == null) {
        for (int i = 0; i < numbcomp; i++) {
          for (int j = i; j < numbcomp; j++) {
            sum += pairContribution(i, j, n, sqrtAT, temperature);
          }
        }
      } else {
        for (int ii = 0; ii < m; ii++) {
          int i = active[ii];
          for (int jj = ii; jj < m; jj++) {
            int j = active[jj];
            sum += pairContribution(i, j, n, sqrtAT, temperature);
          }
        }
      }

      A = sum;
      Atot = sum;
      return sum;
    }

    /**
     * Evaluates one upper-triangle term of the classical quadratic mixing rule.
     *
     * @param i row component
     * @param j column component
     * @param n phase mole amounts
     * @param sqrtAT square roots of pure attraction parameters
     * @param temperature phase temperature in K
     * @return contribution including the symmetric term for unlike components
     */
    private double pairContribution(int i, int j, double[] n, double[] sqrtAT, double temperature) {
      double aij = sqrtAT[i] * sqrtAT[j] * (1.0 - getkij(temperature, i, j));
      double term = n[i] * n[j] * aij;
      return i == j ? term : 2.0 * term;
    }

    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] comp = (ComponentEosInterface[]) phase.getcomponentArray();

      double sqrtAi = ((neqsim.thermo.component.ComponentEos) comp[compNumb]).sqrtAT;
      double sum = 0.0;
      for (int j = 0; j < numbcomp; j++) {
        double nj = comp[j].getNumberOfMolesInPhase();
        if (nj < 1e-100) {
          continue;
        }
        double aij = sqrtAi * ((neqsim.thermo.component.ComponentEos) comp[j]).sqrtAT
            * (1.0 - getkij(temperature, compNumb, j));
        sum += nj * aij;
      }
      return 2.0 * sum;
    }

    // public double calcBi(int compNumb, PhaseInterface phase, double temperature,
    // double pressure, int numbcomp){
    // double Bi=0.0;

    // ComponentEosInterface[] compArray = (ComponentEosInterface[])
    // phase.getcomponentArray();

    // for (int j=0;j<numbcomp;j++){
    // Bi += compArray[j].getNumberOfMolesInPhase() *
    // (compArray[compNumb].getb()+compArray[j].getb())/2.0;
    // }

    // return (2*Bi-getB())/phase.getNumberOfMolesInPhase();
    // }

    // public double calcBij(int compNumb, int compNumbj, PhaseInterface phase,
    // double temperature, double pressure, int numbcomp){
    // ComponentEosInterface[] compArray = (ComponentEosInterface[])
    // phase.getcomponentArray();
    // double bij = (compArray[compNumb].getb()+compArray[compNumbj].getb())/2.0;
    // return (2*bij-phase.calcBi(compNumb, phase,temperature, pressure,
    // numbcomp)-calcBi(compNumbj, phase,temperature, pressure,
    // numbcomp))/phase.getNumberOfMolesInPhase();
    // }
    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] comp = (ComponentEosInterface[]) phase.getcomponentArray();

      // i-component caches
      final double eps = 1e-300; // guard against division by ~0
      final double ai = comp[compNumb].getaT();
      final double aiT = comp[compNumb].getaDiffT();
      final double aiPos = ai > eps ? ai : eps;
      final double sqrtAi = Math.sqrt(aiPos);
      final double logDeriv_i = aiT / aiPos; // (a_i'/a_i)

      double sum = 0.0;

      for (int j = 0; j < numbcomp; j++) {
        final double nj = comp[j].getNumberOfMolesInPhase();
        if (nj < 1e-100) {
          continue; // negligible in this phase
        }

        // j-component caches
        final double aj = comp[j].getaT();
        final double ajT = comp[j].getaDiffT();
        final double ajPos = aj > eps ? aj : eps;
        final double sqrtAj = Math.sqrt(ajPos);

        // sqrt(a_i a_j)
        final double sqrt_aiaj = sqrtAi * sqrtAj;

        // (1 - kij) is T-invariant by assumption
        final double oneMinusK = 1.0 - getkij(temperature, compNumb, j);

        // d/dT sqrt(a_i a_j) = 0.5*(a_i'/a_i + a_j'/a_j) * sqrt(a_i a_j)
        final double dSqrt_dT = 0.5 * (logDeriv_i + ajT / ajPos) * sqrt_aiaj;

        // Since dkij/dT = 0: da_ij/dT = dSqrt_dT * (1 - kij)
        sum += nj * dSqrt_dT * oneMinusK;
      }

      // d/dT(dA/dn_i) = 2 * sum_j n_j * da_ij/dT
      return 2.0 * sum;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      aij = ((neqsim.thermo.component.ComponentEos) compArray[compNumb]).sqrtAT
          * ((neqsim.thermo.component.ComponentEos) compArray[compNumbj]).sqrtAT
          * (1.0 - getkij(temperature, compNumb, compNumbj));
      return 2.0 * aij;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int i = 0; i < numbcomp; i++) {
        A += compArray[i].getNumberOfMolesInPhase() * ((ComponentEosInterface) phase.getComponent(i)).getAiT();
        // phase.calcAiT(i, phase, temperature, pressure, numbcomp);
      }
      // System.out.println("AT SRK: " + (0.5*A));
      return 0.5 * A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double aij = 0;
      double temp1;
      double[] sqrtai = new double[numbcomp];
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int i = 0; i < numbcomp; i++) {
        sqrtai[i] = Math.sqrt(compArray[i].getaT());
      }

      double calculatedATT = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        if (compArray[i].getNumberOfmoles() < 1e-100) {
          continue;
        }
        for (int j = 0; j < numbcomp; j++) {
          if (compArray[j].getNumberOfmoles() < 1e-100) {
            continue;
          }
          temp1 = compArray[i].getaT() * compArray[j].getaDiffT() + compArray[j].getaT() * compArray[i].getaDiffT();
          aij = 0.5
              * ((2.0 * compArray[i].getaDiffT() * compArray[j].getaDiffT()
                  + compArray[i].getaT() * compArray[j].getaDiffDiffT()
                  + compArray[j].getaT() * compArray[i].getaDiffDiffT()) / sqrtai[i] / sqrtai[j]
                  - temp1 * temp1 / (2.0 * sqrtai[i] * sqrtai[j] * compArray[i].getaT() * compArray[j].getaT()))
              * (1.0 - getkij(temperature, i, j));
          calculatedATT += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * aij;
        }
      }
      // Publish the legacy result only after the independent calculation is complete.
      A = calculatedATT;
      return calculatedATT;
    }

    /** {@inheritDoc} */
    @Override
    public ClassicSRK clone() {
      ClassicSRK clonedSystem = null;
      try {
        clonedSystem = (ClassicSRK) super.clone();
      } catch (Exception ex) {
        logger.error("Cloning failed.", ex);
      }

      // clonedSystem.intparam = (double[][]) clonedSystem.intparam.clone();
      return clonedSystem;
    }
  }

  public class ClassicSRKT extends ClassicSRK {
    int type = 0;

    public ClassicSRKT() {
    }

    public ClassicSRKT(int type) {
      this.type = type;
    }

    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /**
     * Returns the interaction parameter at the composition used by temperature derivatives.
     *
     * @param phase phase providing the component amounts
     * @param temperature temperature in K
     * @param i first component index
     * @param j second component index
     * @return binary interaction parameter
     */
    protected double getkij(PhaseInterface phase, double temperature, int i, int j) {
      return getkij(temperature, i, j);
    }

    /** {@inheritDoc} */
    @Override
    public double getkij(double temperature, int i, int j) {
      if (type == 1) {
        return intparam[i][j] + intparamT[i][j] / temperature;
      } else {
        return intparam[i][j] + intparamT[i][j] * (temperature / 273.15 - 1.0);
      }
    }

    public double getkijdT(double temperature, int i, int j) {
      if (type == 1) {
        return -intparamT[i][j] / (temperature * temperature);
      } else {
        return intparamT[i][j] * (1.0 / 273.15);
      }
    }

    public double getkijdTdT(double temperature, int i, int j) {
      if (type == 1) {
        return 2 * intparamT[i][j] / (temperature * temperature * temperature);
      } else {
        return 0.0;
      }
    }

    /**
     * Returns the temperature derivative of the interaction parameter at the composition of a phase.
     *
     * @param phase phase providing the component amounts
     * @param temperature temperature in K
     * @param i first component index
     * @param j second component index
     * @return temperature derivative of the binary interaction parameter in 1/K
     */
    protected double getkijdT(PhaseInterface phase, double temperature, int i, int j) {
      return getkijdT(temperature, i, j);
    }

    /**
     * Returns the second temperature derivative of the interaction parameter at the composition of a phase.
     *
     * @param phase phase providing the component amounts
     * @param temperature temperature in K
     * @param i first component index
     * @param j second component index
     * @return second temperature derivative of the binary interaction parameter in 1/K2
     */
    protected double getkijdTdT(PhaseInterface phase, double temperature, int i, int j) {
      return getkijdTdT(temperature, i, j);
    }

    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      double aij = 0.0;
      double aij2 = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int j = 0; j < numbcomp; j++) {
        aij = 0.5 / Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT())
            * (compArray[compNumb].getaT() * compArray[j].getaDiffT()
                + compArray[j].getaT() * compArray[compNumb].getaDiffT())
            * (1.0 - getkij(temperature, compNumb, j));
        aij2 = Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT()) * (-getkijdT(temperature, compNumb, j));
        A += compArray[j].getNumberOfMolesInPhase() * (aij + aij2);
      }
      // System.out.println("Ait SRK : " + (2*A));
      return 2.0 * A;
    }

    public double calcAiTT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      final ComponentEosInterface[] c = (ComponentEosInterface[]) phase.getcomponentArray();
      final ComponentEosInterface ci = c[compNumb];

      // a_i and its T-derivatives are constant over the j-loop
      final double ai = ci.getaT();
      final double ai1 = ci.getaDiffT();
      final double ai2 = ci.getaDiffDiffT();

      double sum = 0.0;

      for (int j = 0; j < numbcomp; j++) {
        final ComponentEosInterface cj = c[j];

        final double aj = cj.getaT();
        final double aj1 = cj.getaDiffT();
        final double aj2 = cj.getaDiffDiffT();

        // s = sqrt(a_i a_j)
        final double s = Math.sqrt(ai * aj);
        final double invS = 1.0 / s;

        // Useful middle terms
        final double N = ai * aj1 + aj * ai1; // f' for f = a_i a_j
        final double s1 = 0.5 * invS * N; // s' = 1/(2s) * f'
        final double s2 = 0.5 * ((2.0 * ai1 * aj1 + ai * aj2 + aj * ai2) * invS // 1/(2) * f''/s
            - 0.5 * invS * (N * N) / (ai * aj) // - 1/4 * f'^2/(s f)
        ); // => s''

        final double kij = getkij(temperature, compNumb, j);
        final double dk = getkijdT(temperature, compNumb, j);
        final double d2k = getkijdTdT(temperature, compNumb, j);

        final double term = s2 * (1.0 - kij) - 2.0 * s1 * dk - s * d2k;

        sum += cj.getNumberOfMolesInPhase() * term;
      }
      // By convention this method returns 2 * Σ_j n_j * (...)
      return 2.0 * sum;
    }

    @Override
    public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      final ComponentEosInterface[] c = (ComponentEosInterface[]) phase.getcomponentArray();

      // Pre-cache per-component values used many times
      final double[] a = new double[numbcomp];
      final double[] a1 = new double[numbcomp];
      final double[] a2 = new double[numbcomp];
      final double[] n = new double[numbcomp];
      final double[] rtA = new double[numbcomp]; // sqrt(a)

      for (int i = 0; i < numbcomp; i++) {
        final ComponentEosInterface ci = c[i];
        a[i] = ci.getaT();
        a1[i] = ci.getaDiffT();
        a2[i] = ci.getaDiffDiffT();
        n[i] = ci.getNumberOfMolesInPhase();
        rtA[i] = Math.sqrt(a[i]);
      }

      double Atot = 0.0;

      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          final double s = rtA[i] * rtA[j]; // sqrt(a_i a_j)
          final double invS = 1.0 / s;

          final double N = a[i] * a1[j] + a[j] * a1[i];
          final double s1 = 0.5 * invS * N;
          final double s2 = 0.5
              * ((2.0 * a1[i] * a1[j] + a[i] * a2[j] + a[j] * a2[i]) * invS - 0.5 * invS * (N * N) / (a[i] * a[j]));

          final double kij = getkij(phase, temperature, i, j);
          final double dk = getkijdT(phase, temperature, i, j);
          final double d2k = getkijdTdT(phase, temperature, i, j);

          final double term = s2 * (1.0 - kij) - 2.0 * s1 * dk - s * d2k;

          Atot += n[i] * n[j] * term;
        }
      }
      return Atot;
    }

    /** {@inheritDoc} */
    @Override
    public ClassicSRKT clone() {
      ClassicSRKT clonedSystem = null;
      try {
        clonedSystem = (ClassicSRKT) super.clone();
      } catch (Exception ex) {
        logger.error("Cloning failed.", ex);
      }

      return clonedSystem;
    }
  }

  /**
   * Classic mixing rule whose binary interaction parameter depends on composition and temperature. Each pair has two
   * limits, one for each component in excess, and each limit has its own temperature coefficient:
   *
   * <pre>
   * kij = (ni * (kij0 + kijT * f(T)) + nj * (kji0 + kjiT * f(T))) / (ni + nj)
   * </pre>
   *
   * where {@code f(T) = T}, or {@code 1/T} for temperature type 1. A pair with one temperature coefficient for both
   * limits evaluates {@code (ni * kij0 + nj * kji0) / (ni + nj) + kT * f(T)}, as before the limits had their own
   * coefficients, and a pair with equal limits skips the mole-weighted mean.
   *
   * @author NeqSim contributors
   * @version 1.1
   */
  public class ClassicSRKT2x extends ClassicSRKT2 {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /**
     * Temperature coefficients of the i-rich limits.
     *
     * @return the directional coefficients, or the shared ones for a handler without directional values
     */
    private double[][] kijTemperatureCoefficients() {
      return intparamijT != null ? intparamijT : intparamT;
    }

    /**
     * Temperature coefficients of the j-rich limits.
     *
     * @return the directional coefficients, or the shared ones for a handler without directional values
     */
    private double[][] kjiTemperatureCoefficients() {
      return intparamjiT != null ? intparamjiT : intparamT;
    }

    /**
     * Tells whether the two limits of a pair have different temperature coefficients. Without directional matrices no
     * pair has, and no coefficient is read.
     *
     * @param i first component
     * @param j second component
     * @return true if the temperature coefficient of the pair depends on composition
     */
    private boolean hasWeightedTemperatureCoefficient(int i, int j) {
      if (intparamijT == null && intparamjiT == null) {
        return false;
      }
      return kijTemperatureCoefficients()[i][j] != kjiTemperatureCoefficients()[i][j];
    }

    /**
     * Tells whether kij of a pair changes with the amounts of its two components. For any other pair every mole
     * derivative of kij from {@code getkijdn} and {@code getkijdndT} is exactly zero and need not be evaluated.
     *
     * @param i first component
     * @param j second component
     * @return true if the two limits of the pair differ in value or in temperature coefficient
     */
    private boolean isCompositionDependent(int i, int j) {
      return i != j
          && (Math.abs(intparamij[i][j] - intparamji[i][j]) >= 1e-10 || hasWeightedTemperatureCoefficient(i, j));
    }

    /** {@inheritDoc} */
    @Override
    public double getkij(PhaseInterface phase, double temperature, int i, int j) {
      if (i == j) {
        return 0.0;
      }
      neqsim.thermo.component.ComponentInterface[] comp = phase.getcomponentArray();
      return mixedKij(comp[i].getNumberOfMolesInPhase(), comp[j].getNumberOfMolesInPhase(), temperature, i, j);
    }

    /**
     * Composition-weighted kij of a pair from the mole numbers of its two components.
     *
     * @param ni moles of component i in the phase
     * @param nj moles of component j in the phase
     * @param temperature temperature in Kelvin
     * @param i first component
     * @param j second component, different from i
     * @return binary interaction coefficient
     */
    private double mixedKij(double ni, double nj, double temperature, int i, int j) {
      double tot = ni + nj;
      if (tot < 1e-100) {
        return 0.0;
      }
      final double kij = intparamij[i][j];
      final double kji = intparamji[i][j];
      final double kT;
      if (intparamijT == null && intparamjiT == null) {
        kT = intparamT[i][j];
      } else {
        final double kijT = kijTemperatureCoefficients()[i][j];
        final double kjiT = kjiTemperatureCoefficients()[i][j];
        if (kijT != kjiT) {
          // Four-parameter pair: each limit at the temperature, then one mole-weighted mean.
          final double law = temperatureLaw(temperature, i, j);
          return (ni * (kij + kijT * law) + nj * (kji + kjiT * law)) / tot;
        }
        kT = kijT;
      }
      // Most pairs are symmetric; their mole-weighted mean is the parameter itself.
      double intkijMix = kij == kji ? kij : (ni * kij + nj * kji) / tot;

      if (intparamTType[i][j] == 1) {
        return intkijMix + kT / temperature;
      }
      return intkijMix + kT * temperature;
    }

    /**
     * Temperature function that multiplies the temperature coefficient of a pair.
     *
     * @param temperature temperature in Kelvin
     * @param i first component
     * @param j second component
     * @return 1/T for temperature type 1, otherwise T
     */
    private double temperatureLaw(double temperature, int i, int j) {
      return intparamTType[i][j] == 1 ? 1.0 / temperature : temperature;
    }

    /**
     * Mole-weighted temperature coefficient of a pair.
     *
     * @param phase phase providing the component amounts
     * @param i first component
     * @param j second component, different from i
     * @return temperature coefficient at the composition of the phase
     */
    private double mixedTemperatureCoefficient(PhaseInterface phase, int i, int j) {
      if (intparamijT == null && intparamjiT == null) {
        return intparamT[i][j];
      }
      final double kijT = kijTemperatureCoefficients()[i][j];
      final double kjiT = kjiTemperatureCoefficients()[i][j];
      if (kijT == kjiT) {
        return kijT;
      }
      neqsim.thermo.component.ComponentInterface[] comp = phase.getcomponentArray();
      final double ni = comp[i].getNumberOfMolesInPhase();
      final double nj = comp[j].getNumberOfMolesInPhase();
      final double tot = ni + nj;
      if (tot < 1e-100) {
        return 0.0;
      }
      return (ni * kijT + nj * kjiT) / tot;
    }

    /** {@inheritDoc} */
    @Override
    protected double getkijdT(PhaseInterface phase, double temperature, int i, int j) {
      if (i == j) {
        return 0.0;
      }
      final double kTMix = mixedTemperatureCoefficient(phase, i, j);
      if (intparamTType[i][j] == 1) {
        return -kTMix / (temperature * temperature);
      }
      return kTMix;
    }

    /** {@inheritDoc} */
    @Override
    protected double getkijdTdT(PhaseInterface phase, double temperature, int i, int j) {
      if (i == j || intparamTType[i][j] != 1) {
        return 0.0;
      }
      return 2.0 * mixedTemperatureCoefficient(phase, i, j) / (temperature * temperature * temperature);
    }

    /**
     * Derivative of kij of a pair with respect to the moles of one component. It is zero unless the component belongs
     * to the pair and the two limits of the pair differ in value or in temperature coefficient.
     *
     * @param k differentiation component
     * @param phase phase providing the component amounts
     * @param temperature temperature in Kelvin
     * @param i first component of the pair
     * @param j second component of the pair
     * @return derivative in 1/mol
     */
    public double getkijdn(int k, PhaseInterface phase, double temperature, int i, int j) {
      if (i == j || !((i == k) || (j == k))) {
        return 0.0;
      }
      double kij = intparamij[i][j];
      double kji = intparamji[i][j];
      boolean weightedTemperatureCoefficient = false;
      if (intparamijT != null || intparamjiT != null) {
        final double kijT = kijTemperatureCoefficients()[i][j];
        final double kjiT = kjiTemperatureCoefficients()[i][j];
        if (kijT != kjiT) {
          // Four-parameter pair: differentiate the mean of the two limits at the temperature.
          weightedTemperatureCoefficient = true;
          final double law = temperatureLaw(temperature, i, j);
          kij += kijT * law;
          kji += kjiT * law;
        }
      }
      if (!weightedTemperatureCoefficient && Math.abs(kij - kji) < 1e-10) {
        return 0.0;
      }
      final double ni = phase.getComponent(i).getNumberOfMolesInPhase();
      final double nj = phase.getComponent(j).getNumberOfMolesInPhase();
      double tot = ni + nj;
      if (tot < 1e-100) {
        return 0.0;
      }
      double intkijMix = (ni * kij + nj * kji) / tot;

      double temp = 0;
      if (i == k) {
        temp = kij;
      } else {
        temp = kji;
      }
      intkijMix = (temp - intkijMix) / tot;

      return intkijMix;
    }

    /**
     * Derivative of kij of a pair with respect to temperature and the moles of one component. It is zero unless the two
     * limits of the pair have different temperature coefficients.
     *
     * @param k differentiation component
     * @param phase phase providing the component amounts
     * @param temperature temperature in Kelvin
     * @param i first component of the pair
     * @param j second component of the pair
     * @return mixed derivative in 1/(mol K)
     */
    public double getkijdndT(int k, PhaseInterface phase, double temperature, int i, int j) {
      if (i == j || !((i == k) || (j == k)) || (intparamijT == null && intparamjiT == null)) {
        return 0.0;
      }
      final double kijT = kijTemperatureCoefficients()[i][j];
      final double kjiT = kjiTemperatureCoefficients()[i][j];
      if (kijT == kjiT) {
        return 0.0;
      }
      final double ni = phase.getComponent(i).getNumberOfMolesInPhase();
      final double nj = phase.getComponent(j).getNumberOfMolesInPhase();
      final double tot = ni + nj;
      if (tot < 1e-100) {
        return 0.0;
      }
      final double kTdn = ((i == k ? kijT : kjiT) - (ni * kijT + nj * kjiT) / tot) / tot;
      if (intparamTType[i][j] == 1) {
        return -kTdn / (temperature * temperature);
      }
      return kTdn;
    }

    /**
     * Second derivative of kij of a pair with respect to the moles of two components. It is zero unless both components
     * belong to the pair.
     *
     * @param k first differentiation component
     * @param l second differentiation component
     * @param phase phase providing the component amounts
     * @param temperature temperature in Kelvin
     * @param i first component of the pair
     * @param j second component of the pair
     * @return second derivative in 1/mol2
     */
    public double getkijdndn(int k, int l, PhaseInterface phase, double temperature, int i, int j) {
      if (i == j) {
        return 0.0;
      }
      if (!((i == k || j == k) && (i == l || j == l))) {
        return 0.0;
      }
      final double ni = phase.getComponent(i).getNumberOfMolesInPhase();
      final double nj = phase.getComponent(j).getNumberOfMolesInPhase();
      double tot = ni + nj;
      if (tot < 1e-100) {
        return 0.0;
      }
      double kij = intparamij[i][j];
      double kji = intparamji[i][j];
      if (intparamijT != null || intparamjiT != null) {
        final double kijT = kijTemperatureCoefficients()[i][j];
        final double kjiT = kjiTemperatureCoefficients()[i][j];
        if (kijT != kjiT) {
          final double law = temperatureLaw(temperature, i, j);
          kij += kijT * law;
          kji += kjiT * law;
        }
      }
      return meanSecondMoleDerivative(k == i, l == i, ni, nj, tot, kij, kji);
    }

    /**
     * Second mole derivative of the mole-weighted mean {@code (ni * first + nj * second) / (ni + nj)} of a pair.
     *
     * @param kIsI true if the first differentiation component is i, false if it is j
     * @param lIsI true if the second differentiation component is i, false if it is j
     * @param ni moles of component i in the phase
     * @param nj moles of component j in the phase
     * @param tot sum of ni and nj
     * @param first value weighted by ni
     * @param second value weighted by nj
     * @return second derivative of the mean
     */
    private double meanSecondMoleDerivative(boolean kIsI, boolean lIsI, double ni, double nj, double tot, double first,
        double second) {
      if (kIsI && lIsI) {
        return -2.0 * first / (tot * tot) + 2.0 * ni / (tot * tot * tot) * first
            + 2.0 * nj / (tot * tot * tot) * second;
      } else if (kIsI) {
        return -first / (tot * tot) + 2.0 * ni / (tot * tot * tot) * first - 1.0 / (tot * tot) * second
            + 2.0 * nj / (tot * tot * tot) * second;
      } else if (lIsI) {
        return -second / (tot * tot) + 2.0 * nj / (tot * tot * tot) * second - 1.0 / (tot * tot) * first
            + 2.0 * ni / (tot * tot * tot) * first;
      }
      return -2.0 * second / (tot * tot) + 2.0 * nj / (tot * tot * tot) * second + 2.0 * ni / (tot * tot * tot) * first;
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double[] sqrtai = new double[numbcomp];
      double[] moles = new double[numbcomp];
      for (int j = 0; j < numbcomp; j++) {
        moles[j] = compArray[j].getNumberOfMolesInPhase();
        if (moles[j] > 1e-100) {
          sqrtai[j] = ((neqsim.thermo.component.ComponentEos) compArray[j]).sqrtAT;
        }
      }
      double calculatedA = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        if (moles[i] < 1e-100) {
          continue;
        }
        for (int j = 0; j < numbcomp; j++) {
          if (moles[j] > 1e-100) {
            // Through the overridable accessor, so subclasses that refine kij are honoured.
            double kij = getkij(phase, temperature, i, j);
            aij = sqrtai[i] * sqrtai[j] * (1.0 - kij);
            calculatedA += moles[i] * moles[j] * aij;
          }
        }
      }
      A = calculatedA;
      Atot = calculatedA;
      return calculatedA;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      final double molesComp = compArray[compNumb].getNumberOfMolesInPhase();
      if (molesComp < 1e-100) {
        // A component absent from the phase has no attractive-term derivative in this mixing rule.
        return 0.0;
      }
      final double sqrtaComp = molesComp > 1e-100 ? ((neqsim.thermo.component.ComponentEos) compArray[compNumb]).sqrtAT
          : 0.0;
      final double[] kijRow = intparamij[compNumb];
      final double[] kjiRow = intparamji[compNumb];
      double A1 = 0.0;
      // kij(i,j) depends only on n_i and n_j, so only pairs that contain compNumb and have different
      // kij and kji contribute to the composition derivative of kij (A2).
      double A2 = 0.0;
      for (int j = 0; j < numbcomp; j++) {
        final double molesj = compArray[j].getNumberOfMolesInPhase();
        if (molesj > 1e-100) {
          final double sqrtaj = ((neqsim.thermo.component.ComponentEos) compArray[j]).sqrtAT;
          final double kij = getkij(phase, temperature, compNumb, j);
          A1 += molesj * (sqrtaComp * sqrtaj * (1.0 - kij));
          if (j != compNumb
              && (Math.abs(kijRow[j] - kjiRow[j]) >= 1e-10 || hasWeightedTemperatureCoefficient(compNumb, j))) {
            // Pair (compNumb, j) and its mirror (j, compNumb) of the full double sum.
            double aij = -sqrtaComp * sqrtaj * getkijdn(compNumb, phase, temperature, compNumb, j);
            A2 += molesComp * molesj * aij;
            aij = -sqrtaj * sqrtaComp * getkijdn(compNumb, phase, temperature, j, compNumb);
            A2 += molesj * molesComp * aij;
          }
        }
      }
      return 2.0 * A1 + A2;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      // kij(i,j) depends only on n_i and n_j. Its first derivative with respect to n_k is therefore
      // zero unless k is i or j, and its second derivative with respect to n_k, n_l is zero unless
      // both k and l are in {i,j}. Off-diagonal elements (compNumb != compNumbj) need O(1) work and
      // diagonal elements O(n), instead of O(n^2) for every element. Terms are visited in the same
      // order as the full loops, so the result is unchanged.
      final boolean diagonal = compNumb == compNumbj;
      final int jFirst = diagonal ? 0 : compNumbj;
      final int jEnd = diagonal ? numbcomp : compNumbj + 1;
      // A pair without composition dependence adds an exact zero to A1 and to the sums of A4 below, so it is
      // skipped before its square root and derivative are evaluated.
      double A1 = 0;
      for (int j = jFirst; j < jEnd; j++) {
        if (!isCompositionDependent(compNumb, j)) {
          continue;
        }
        aij = -Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT())
            * getkijdn(compNumbj, phase, temperature, compNumb, j);
        A1 += compArray[j].getNumberOfMolesInPhase() * aij;
      }
      for (int j = jFirst; j < jEnd; j++) {
        if (!isCompositionDependent(j, compNumb)) {
          continue;
        }
        aij = -Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT())
            * getkijdn(compNumbj, phase, temperature, j, compNumb);
        A1 += compArray[j].getNumberOfMolesInPhase() * aij;
      }

      double A2 = 0;
      if (diagonal) {
        for (int i = 0; i < numbcomp; i++) {
          if (i == compNumb) {
            for (int j = 0; j < numbcomp; j++) {
              A2 += secondOrderKijTerm(compArray, compNumb, compNumbj, phase, temperature, i, j);
            }
          } else {
            A2 += secondOrderKijTerm(compArray, compNumb, compNumbj, phase, temperature, i, compNumb);
          }
        }
      } else {
        final int lo = Math.min(compNumb, compNumbj);
        final int hi = Math.max(compNumb, compNumbj);
        A2 += secondOrderKijTerm(compArray, compNumb, compNumbj, phase, temperature, lo, hi);
        A2 += secondOrderKijTerm(compArray, compNumb, compNumbj, phase, temperature, hi, lo);
      }

      double A4 = 0;

      A4 = 2.0 * Math.sqrt(compArray[compNumb].getaT() * compArray[compNumbj].getaT())
          * (1.0 - getkij(phase, temperature, compNumbj, compNumb));

      final int iFirst = diagonal ? 0 : compNumb;
      final int iEnd = diagonal ? numbcomp : compNumb + 1;
      for (int i = iFirst; i < iEnd; i++) {
        if (!isCompositionDependent(compNumbj, i)) {
          continue;
        }
        A4 += -compArray[i].getNumberOfMolesInPhase() * Math.sqrt(compArray[compNumbj].getaT() * compArray[i].getaT())
            * getkijdn(compNumb, phase, temperature, compNumbj, i);
      }
      for (int i = iFirst; i < iEnd; i++) {
        if (!isCompositionDependent(i, compNumbj)) {
          continue;
        }
        A4 += -compArray[i].getNumberOfMolesInPhase() * Math.sqrt(compArray[compNumbj].getaT() * compArray[i].getaT())
            * getkijdn(compNumb, phase, temperature, i, compNumbj);
      }

      return A1 + A2 + A4;
    }

    /**
     * One term of the double sum over the second composition derivative of kij in calcAij.
     *
     * @param compArray components of the phase
     * @param k first differentiation component
     * @param l second differentiation component
     * @param phase phase being evaluated
     * @param temperature temperature in Kelvin
     * @param i first component of the pair
     * @param j second component of the pair
     * @return n_i n_j times the derivative of a_ij with respect to n_k and n_l through kij
     */
    private double secondOrderKijTerm(ComponentEosInterface[] compArray, int k, int l, PhaseInterface phase,
        double temperature, int i, int j) {
      double aij = -Math.sqrt(compArray[i].getaT() * compArray[j].getaT()) * getkijdndn(k, l, phase, temperature, i, j);
      return compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * aij;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      double aij = 0.0;
      double aij2 = 0.0;
      double aij3 = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double[] asqrt = new double[numbcomp];
      for (int j = 0; j < numbcomp; j++) {
        asqrt[j] = Math.sqrt(compArray[j].getaT());
      }

      for (int j = 0; j < numbcomp; j++) {
        if (compArray[j].getNumberOfMolesInPhase() < 1e-100) {
          continue;
        }
        aij = 0.5 / asqrt[compNumb] / asqrt[j]
            * (compArray[compNumb].getaT() * compArray[j].getaDiffT()
                + compArray[j].getaT() * compArray[compNumb].getaDiffT())
            * (1.0 - getkij(phase, temperature, compNumb, j));
        aij2 = asqrt[compNumb] * asqrt[j] * (-getkijdT(phase, temperature, compNumb, j));
        A += compArray[j].getNumberOfMolesInPhase() * (aij + aij2);
      }

      double A2 = 0;
      for (int i = 0; i < numbcomp; i++) {
        if (compArray[i].getNumberOfMolesInPhase() < 1e-100) {
          continue;
        }
        final int jFirst = i == compNumb ? 0 : compNumb;
        final int jEnd = i == compNumb ? numbcomp : compNumb + 1;
        for (int j = jFirst; j < jEnd; j++) {
          // A pair without composition dependence contributes an exact zero.
          if (compArray[j].getNumberOfMolesInPhase() > 1e-100 && isCompositionDependent(i, j)) {
            aij3 = -0.5 / asqrt[i] / asqrt[j]
                * (compArray[i].getaT() * compArray[j].getaDiffT() + compArray[j].getaT() * compArray[i].getaDiffT())
                * getkijdn(compNumb, phase, temperature, i, j);
            A2 += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * aij3;
            // Only a pair whose two limits have different temperature coefficients has this term.
            final double kijdndT = getkijdndT(compNumb, phase, temperature, i, j);
            if (kijdndT != 0.0) {
              A2 -= compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * asqrt[i]
                  * asqrt[j] * kijdndT;
            }
          }
        }
      }

      // System.out.println("Ait SRK : " + (2*A));
      return 2.0 * A + A2;
    }
  }

  public class ClassicSRKT2 extends ClassicSRKT {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** {@inheritDoc} */
    @Override
    public double getkij(double temperature, int i, int j) {
      if (intparamTType[i][j] == 0) {
        return intparam[i][j] + intparamT[i][j] * temperature;
      } else if (intparamTType[i][j] == 1) {
        return intparam[i][j] + intparamT[i][j] / temperature;
      } else {
        return intparam[i][j] + intparamT[i][j] * temperature;
      }
    }

    /** {@inheritDoc} */
    @Override
    public double getkijdT(double temperature, int i, int j) {
      if (intparamTType[i][j] == 0) {
        return intparamT[i][j];
      } else if (intparamTType[i][j] == 1) {
        return -intparamT[i][j] / (temperature * temperature);
      } else {
        return intparamT[i][j];
      }
    }

    /** {@inheritDoc} */
    @Override
    public double getkijdTdT(double temperature, int i, int j) {
      if (intparamTType[i][j] == 0) {
        return 0;
      } else if (intparamTType[i][j] == 1) {
        return 2.0 * intparamT[i][j] / (temperature * temperature * temperature);
      } else {
        return 0;
      }
    }

    /** {@inheritDoc} */
    @Override
    public ClassicSRKT clone() {
      ClassicSRKT clonedSystem = null;
      try {
        clonedSystem = super.clone();
      } catch (Exception ex) {
        logger.error("Cloning failed.", ex);
      }

      return clonedSystem;
    }
  }

  public class WhitsonSoreideMixingRule extends ClassicSRK {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** Critical temperature of CO2 used by the Chabab et al. (2019) correlation, in K. */
    private static final double CHABAB_CO2_CRITICAL_TEMPERATURE = 304.13;

    /**
     * Calculate the aqueous binary-interaction parameter using the legacy correlation.
     *
     * <p>
     * This overload preserves the historical public behavior. Phase calculations use the overload with an explicit
     * parameterization.
     *
     * @param compArray phase component array
     * @param salinityConcentration equivalent NaCl molality in mol/kg water
     * @param temperature temperature in K
     * @param i first component index
     * @param j second component index
     * @return aqueous binary-interaction parameter
     */
    public double getkijWhitsonSoreideAqueous(ComponentEosInterface[] compArray, double salinityConcentration,
        double temperature, int i, int j) {
      return getkijWhitsonSoreideAqueous(compArray, salinityConcentration, temperature, i, j,
          SoreideWhitsonParameterization.LEGACY);
    }

    /**
     * Calculate an aqueous binary-interaction parameter for the selected parameterization.
     *
     * @param compArray phase component array
     * @param salinityConcentration equivalent NaCl molality in mol/kg water
     * @param temperature temperature in K
     * @param i first component index
     * @param j second component index
     * @param parameterization aqueous CO2-water parameterization
     * @return aqueous binary-interaction parameter
     */
    public double getkijWhitsonSoreideAqueous(ComponentEosInterface[] compArray, double salinityConcentration,
        double temperature, int i, int j, SoreideWhitsonParameterization parameterization) {
      String componenti = (compArray[i]).getComponentName();
      String componentj = compArray[j].getComponentName();
      double acentricFactori = compArray[i].getAcentricFactor();
      double reducedTemperaturei = ((ComponentEos) compArray[i]).reducedTemperature(temperature);

      if (parameterization == SoreideWhitsonParameterization.CHABAB_2019 && isCO2WaterPair(componenti, componentj)) {
        return calculateChabab2019AqueousCO2Kij(temperature, salinityConcentration);
      }
      if (parameterization == SoreideWhitsonParameterization.BURGOYNE_NIELSEN_2026
          && SoreideWhitson2026ParameterSet.supportsWaterGasPair(componenti, componentj)) {
        return SoreideWhitson2026ParameterSet.aqueousKij(componenti, componentj, temperature, salinityConcentration);
      }

      double kij = intparam[i][j];

      if (componentj.equalsIgnoreCase("water") || componentj.equalsIgnoreCase("H2O")) {
        if (componenti.equalsIgnoreCase("N2") || componenti.equalsIgnoreCase("nitrogen")) {
          kij = 0.997 * (-1.70235 * (1 + 0.025587 * Math.pow(salinityConcentration, 0.75))
              + 0.44338 * (1 + 0.08126 * Math.pow(salinityConcentration, 0.75)) * reducedTemperaturei);
        } else if (componenti.equalsIgnoreCase("CO2")) {
          double multipK = 1.0;
          if (salinityConcentration > 2.0) {
            multipK = 0.9;
          } else if (salinityConcentration > 3.5) {
            multipK = 0.8;
          }
          kij = multipK * 0.989
              * (-0.31092 * (1 + 0.15587 * Math.pow(salinityConcentration, 0.75))
                  + 0.2358 * (1 + 0.17837 * Math.pow(salinityConcentration, 0.98)) * reducedTemperaturei
                  - 21.2566 * Math.exp(-Math.pow(6.7222, reducedTemperaturei) - salinityConcentration));
        } else if (componenti.equalsIgnoreCase("water") || componenti.equalsIgnoreCase("H2O")) {
          kij = 0.0;
        } else {
          double a0 = 0.017407;
          double a1 = 0.033516;
          double a2 = 0.011478;
          double A0 = 1.112 - 1.7369 * Math.pow(acentricFactori, -0.1);
          double A1 = 1.1001 + 0.83 * acentricFactori;
          double A2 = -0.15742 - 1.0988 * acentricFactori;
          // The factor 0.777 is not in Soreide and Whitson (1992). It is kept in the LEGACY set.
          kij = 0.777
              * (((1 + a0 * salinityConcentration) * A0 + (1 + a1 * salinityConcentration) * A1 * reducedTemperaturei
                  + (1 + a2 * salinityConcentration) * A2 * Math.pow(reducedTemperaturei, 2)));
        }
      }

      return kij;
    }

    /**
     * Calculate the modified aqueous CO2-water interaction parameter from Chabab et al. (2019), Eq. (6).
     *
     * @param temperature temperature in K
     * @param salinityConcentration NaCl molality in mol/kg water
     * @return aqueous CO2-water binary-interaction parameter
     */
    public double calculateChabab2019AqueousCO2Kij(double temperature, double salinityConcentration) {
      double reducedCO2Temperature = temperature / CHABAB_CO2_CRITICAL_TEMPERATURE;
      double a = 0.43575155;
      double b = -5.766906744e-2;
      double c = 8.26464849e-3;
      double d = 1.29539193e-3;
      double e = -1.6698848e-3;
      double f = -0.47866096;
      return reducedCO2Temperature * (a + b * reducedCO2Temperature + c * reducedCO2Temperature * salinityConcentration)
          + salinityConcentration * salinityConcentration * (d + e * reducedCO2Temperature) + f;
    }

    /**
     * Calculate the temperature derivative of the Chabab et al. (2019) aqueous CO2-water interaction parameter.
     *
     * @param temperature temperature in K
     * @param salinityConcentration NaCl molality in mol/kg water
     * @return derivative of the binary-interaction parameter with respect to temperature, in 1/K
     */
    public double calculateChabab2019AqueousCO2KijdT(double temperature, double salinityConcentration) {
      double reducedCO2Temperature = temperature / CHABAB_CO2_CRITICAL_TEMPERATURE;
      double a = 0.43575155;
      double b = -5.766906744e-2;
      double c = 8.26464849e-3;
      double e = -1.6698848e-3;
      return (a + 2.0 * b * reducedCO2Temperature + 2.0 * c * reducedCO2Temperature * salinityConcentration
          + e * salinityConcentration * salinityConcentration) / CHABAB_CO2_CRITICAL_TEMPERATURE;
    }

    /**
     * Calculate the second temperature derivative of the Chabab et al. (2019) aqueous CO2-water interaction parameter.
     *
     * @param salinityConcentration NaCl molality in mol/kg water
     * @return second derivative of the binary-interaction parameter with respect to temperature, in 1/K2
     */
    public double calculateChabab2019AqueousCO2KijdTdT(double salinityConcentration) {
      double b = -5.766906744e-2;
      double c = 8.26464849e-3;
      return 2.0 * (b + c * salinityConcentration)
          / (CHABAB_CO2_CRITICAL_TEMPERATURE * CHABAB_CO2_CRITICAL_TEMPERATURE);
    }

    /**
     * Check whether two component names identify the CO2-water pair in either order.
     *
     * @param firstComponent first component name
     * @param secondComponent second component name
     * @return {@code true} for a CO2-water pair
     */
    private boolean isCO2WaterPair(String firstComponent, String secondComponent) {
      return (firstComponent.equalsIgnoreCase("CO2") && isWater(secondComponent))
          || (secondComponent.equalsIgnoreCase("CO2") && isWater(firstComponent));
    }

    /**
     * Check whether a component name identifies water.
     *
     * @param componentName component name
     * @return {@code true} for water or H2O
     */
    private boolean isWater(String componentName) {
      return componentName.equalsIgnoreCase("water") || componentName.equalsIgnoreCase("H2O");
    }

    /**
     * Determine whether the selected parameterization supplies a temperature-dependent aqueous BIP for a pair.
     *
     * @param parameterization selected parameterization
     * @param firstComponent first component name
     * @param secondComponent second component name
     * @return {@code true} when the pair has an explicit derivative
     */
    private boolean hasParameterizedAqueousKij(SoreideWhitsonParameterization parameterization, String firstComponent,
        String secondComponent) {
      return (parameterization == SoreideWhitsonParameterization.CHABAB_2019
          && isCO2WaterPair(firstComponent, secondComponent))
          || (parameterization == SoreideWhitsonParameterization.BURGOYNE_NIELSEN_2026
              && SoreideWhitson2026ParameterSet.supportsWaterGasPair(firstComponent, secondComponent));
    }

    /** Calculate the first temperature derivative of a selected aqueous BIP. */
    private double getParameterizedAqueousKijdT(SoreideWhitsonParameterization parameterization, String firstComponent,
        String secondComponent, double temperature, double salinityConcentration) {
      if (parameterization == SoreideWhitsonParameterization.CHABAB_2019) {
        return calculateChabab2019AqueousCO2KijdT(temperature, salinityConcentration);
      }
      return SoreideWhitson2026ParameterSet.aqueousKijdT(firstComponent, secondComponent, temperature,
          salinityConcentration);
    }

    /** Calculate the second temperature derivative of a selected aqueous BIP. */
    private double getParameterizedAqueousKijdTdT(SoreideWhitsonParameterization parameterization,
        String firstComponent, String secondComponent, double temperature, double salinityConcentration) {
      if (parameterization == SoreideWhitsonParameterization.CHABAB_2019) {
        return calculateChabab2019AqueousCO2KijdTdT(salinityConcentration);
      }
      return SoreideWhitson2026ParameterSet.aqueousKijdTdT(firstComponent, secondComponent, temperature,
          salinityConcentration);
    }

    /**
     * Get the non-aqueous BIP, applying the Burgoyne-Nielsen constant only to its supported water-gas pairs.
     */
    double getkijWhitsonSoreideNonAqueous(ComponentEosInterface[] compArray, double temperature, int i, int j,
        SoreideWhitsonParameterization parameterization) {
      String componenti = compArray[i].getComponentName();
      String componentj = compArray[j].getComponentName();
      if (parameterization == SoreideWhitsonParameterization.BURGOYNE_NIELSEN_2026
          && SoreideWhitson2026ParameterSet.supportsWaterGasPair(componenti, componentj)) {
        return SoreideWhitson2026ParameterSet.nonAqueousKij(componenti, componentj);
      }
      return getkij(temperature, i, j);
    }

    /**
     * Get the aqueous CO2-water parameterization stored on a Soreide-Whitson phase.
     *
     * @param phase Soreide-Whitson phase
     * @return selected aqueous CO2-water parameterization
     */
    private SoreideWhitsonParameterization getSoreideWhitsonParameterization(PhaseInterface phase) {
      return ((PhaseSoreideWhitson) phase).getSoreideWhitsonParameterization();
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      if (!phase.hasComponent("water")) {
        return super.calcA(phase, temperature, pressure, numbcomp);
      }
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      boolean isAqueous = phase.getComponent("water").getx() > 0.8;
      double salinityConcentration = 0.0;
      if (isAqueous) {
        salinityConcentration = ((PhaseSoreideWhitson) phase).getSalinityConcentration();
      }
      A = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          aij = Math.sqrt(compArray[i].getaT() * compArray[j].getaT());
          if (isAqueous) {
            aij *= (1.0 - getkijWhitsonSoreideAqueous(compArray, salinityConcentration, temperature, i, j,
                getSoreideWhitsonParameterization(phase)));
          } else {
            aij *= (1.0 - getkijWhitsonSoreideNonAqueous(compArray, temperature, i, j,
                getSoreideWhitsonParameterization(phase)));
          }
          A += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * aij;
        }
      }
      Atot = A;
      return A;
    }

    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      if (!phase.hasComponent("water")) {
        return super.calcAi(compNumb, phase, temperature, pressure, numbcomp);
      }
      double aij = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      A = 0.0;
      boolean isAqueous = phase.getComponent("water").getx() > 0.8;
      double salinityConcentration = 0.0;
      if (isAqueous) {
        salinityConcentration = ((PhaseSoreideWhitson) phase).getSalinityConcentration();
      }
      for (int j = 0; j < numbcomp; j++) {
        aij = Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT());
        if (isAqueous) {
          aij *= (1.0 - getkijWhitsonSoreideAqueous(compArray, salinityConcentration, temperature, compNumb, j,
              getSoreideWhitsonParameterization(phase)));
        } else {
          aij *= (1.0 - getkijWhitsonSoreideNonAqueous(compArray, temperature, compNumb, j,
              getSoreideWhitsonParameterization(phase)));
        }
        A += compArray[j].getNumberOfMolesInPhase() * aij;
      }
      return 2.0 * A;
    }

    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      if (!phase.hasComponent("water")) {
        return super.calcAiT(compNumb, phase, temperature, pressure, numbcomp);
      }
      double A = 0.0;
      double aij = 0;
      boolean isAqueous = phase.getComponent("water").getx() > 0.8;
      double salinityConcentration = 0.0;
      if (isAqueous) {
        salinityConcentration = ((PhaseSoreideWhitson) phase).getSalinityConcentration();
      }
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int j = 0; j < numbcomp; j++) {
        double sqrtAij = Math.sqrt(compArray[compNumb].getaT() * compArray[j].getaT());
        aij = 0.5 / sqrtAij * (compArray[compNumb].getaT() * compArray[j].getaDiffT()
            + compArray[j].getaT() * compArray[compNumb].getaDiffT());
        if (isAqueous) {
          SoreideWhitsonParameterization parameterization = getSoreideWhitsonParameterization(phase);
          double kij = getkijWhitsonSoreideAqueous(compArray, salinityConcentration, temperature, compNumb, j,
              parameterization);
          aij *= (1.0 - kij);
          if (hasParameterizedAqueousKij(parameterization, compArray[compNumb].getComponentName(),
              compArray[j].getComponentName())) {
            aij -= sqrtAij * getParameterizedAqueousKijdT(parameterization, compArray[compNumb].getComponentName(),
                compArray[j].getComponentName(), temperature, salinityConcentration);
          }
        } else {
          aij *= (1.0 - getkijWhitsonSoreideNonAqueous(compArray, temperature, compNumb, j,
              getSoreideWhitsonParameterization(phase)));
        }
        A += compArray[j].getNumberOfMolesInPhase() * aij;
      }
      // System.out.println("Ait SRK : " + (2*A));
      return 2.0 * A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      if (!phase.hasComponent("water")) {
        return super.calcAij(compNumb, compNumbj, phase, temperature, pressure, numbcomp);
      }
      double aij = 0;
      boolean isAqueous = phase.getComponent("water").getx() > 0.8;
      double salinityConcentration = 0.0;
      if (isAqueous) {
        salinityConcentration = ((PhaseSoreideWhitson) phase).getSalinityConcentration();
      }
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      aij = Math.sqrt(compArray[compNumb].getaT() * compArray[compNumbj].getaT());
      if (isAqueous) {
        aij *= (1.0 - getkijWhitsonSoreideAqueous(compArray, salinityConcentration, temperature, compNumb, compNumbj,
            getSoreideWhitsonParameterization(phase)));
      } else {
        aij *= (1.0 - getkijWhitsonSoreideNonAqueous(compArray, temperature, compNumb, compNumbj,
            getSoreideWhitsonParameterization(phase)));
      }
      return 2.0 * aij;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      if (!phase.hasComponent("water")) {
        return super.calcAT(phase, temperature, pressure, numbcomp);
      }
      double A = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      for (int i = 0; i < numbcomp; i++) {
        A += compArray[i].getNumberOfMolesInPhase() * ((ComponentEosInterface) phase.getComponent(i)).getAiT();
        // phase.calcAiT(i, phase, temperature, pressure, numbcomp);
      }
      // System.out.println("AT SRK: " + (0.5*A));
      return 0.5 * A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      if (!phase.hasComponent("water")) {
        return super.calcATT(phase, temperature, pressure, numbcomp);
      }
      double[] sqrtai = new double[numbcomp];
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      boolean isAqueous = phase.getComponent("water").getx() > 0.8;
      double salinityConcentration = 0.0;
      if (isAqueous) {
        salinityConcentration = ((PhaseSoreideWhitson) phase).getSalinityConcentration();
      }
      for (int i = 0; i < numbcomp; i++) {
        sqrtai[i] = Math.sqrt(compArray[i].getaT());
      }

      A = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        if (compArray[i].getNumberOfmoles() < 1e-100) {
          continue;
        }
        for (int j = 0; j < numbcomp; j++) {
          if (compArray[j].getNumberOfmoles() < 1e-100) {
            continue;
          }
          double temp1 = compArray[i].getaT() * compArray[j].getaDiffT()
              + compArray[j].getaT() * compArray[i].getaDiffT();
          double aij = 0.5 * ((2.0 * compArray[i].getaDiffT() * compArray[j].getaDiffT()
              + compArray[i].getaT() * compArray[j].getaDiffDiffT()
              + compArray[j].getaT() * compArray[i].getaDiffDiffT()) / sqrtai[i] / sqrtai[j]
              - temp1 * temp1 / (2.0 * sqrtai[i] * sqrtai[j] * compArray[i].getaT() * compArray[j].getaT()));
          if (isAqueous) {
            SoreideWhitsonParameterization parameterization = getSoreideWhitsonParameterization(phase);
            double kij = getkijWhitsonSoreideAqueous(compArray, salinityConcentration, temperature, i, j,
                parameterization);
            aij *= (1.0 - kij);
            if (hasParameterizedAqueousKij(parameterization, compArray[i].getComponentName(),
                compArray[j].getComponentName())) {
              double sqrtAijFirstDerivative = 0.5 * temp1 / (sqrtai[i] * sqrtai[j]);
              aij -= 2.0 * sqrtAijFirstDerivative * getParameterizedAqueousKijdT(parameterization,
                  compArray[i].getComponentName(), compArray[j].getComponentName(), temperature, salinityConcentration);
              aij -= sqrtai[i] * sqrtai[j] * getParameterizedAqueousKijdTdT(parameterization,
                  compArray[i].getComponentName(), compArray[j].getComponentName(), temperature, salinityConcentration);
            }
          } else {
            aij *= (1.0 - getkijWhitsonSoreideNonAqueous(compArray, temperature, i, j,
                getSoreideWhitsonParameterization(phase)));
          }
          A += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase() * aij;
        }
      }
      return A;
    }
  }

  public class SRKHuronVidal extends ClassicSRK implements HVMixingRulesInterface {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    PhaseInterface orgPhase;
    PhaseGENRTLmodifiedHV gePhase;
    double hwfc = 0;
    // double[][] HValpha, HVgij;

    public SRKHuronVidal(PhaseInterface phase, double[][] HValpha, double[][] HVDij, String[][] mixRule) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      this.orgPhase = phase;
      hwfc = 1.0 / (compArray[0].getDeltaEosParameters()[1] - compArray[0].getDeltaEosParameters()[0])
          * Math.log((1.0 + compArray[0].getDeltaEosParameters()[1]) / (1.0 + compArray[0].getDeltaEosParameters()[0]));
      gePhase = new PhaseGENRTLmodifiedHV(orgPhase, HValpha, HVDij, mixRule, intparam);
      gePhase.getExcessGibbsEnergy(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure(),
          PhaseType.GAS);
      gePhase.setProperties(phase);
    }

    public SRKHuronVidal(PhaseInterface phase, double[][] HValpha, double[][] HVDij, double[][] HVDijT,
        String[][] mixRule) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      this.orgPhase = phase;
      hwfc = 1.0 / (compArray[0].getDeltaEosParameters()[1] - compArray[0].getDeltaEosParameters()[0])
          * Math.log((1.0 + compArray[0].getDeltaEosParameters()[1]) / (1.0 + compArray[0].getDeltaEosParameters()[0]));
      gePhase = new PhaseGENRTLmodifiedHV(orgPhase, HValpha, HVDij, HVDijT, mixRule, intparam);
      gePhase.getExcessGibbsEnergy(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure(),
          PhaseType.GAS);
      gePhase.setProperties(phase);
    }

    /** {@inheritDoc} */
    @Override
    public void setHVDijParameter(int i, int j, double value) {
      HVDij[i][j] = value;
      // System.out.println("hv " + value);
      // HVDij[j][i] = value;
      gePhase.setDij(HVDij);
    }

    /** {@inheritDoc} */
    @Override
    public double getHVDijParameter(int i, int j) {
      return HVDij[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setHVDijTParameter(int i, int j, double value) {
      HVDijT[i][j] = value;
      // HVDijT[j][i] = value;
      gePhase.setDijT(HVDijT);
    }

    /** {@inheritDoc} */
    @Override
    public double getHVDijTParameter(int i, int j) {
      return HVDijT[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setHValphaParameter(int i, int j, double value) {
      HValpha[i][j] = value;
      HValpha[j][i] = value;
      gePhase.setAlpha(HValpha);
    }

    /** {@inheritDoc} */
    @Override
    public double getHValphaParameter(int i, int j) {
      return HValpha[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setClassicOrHV(int i, int j, String type) {
      classicOrHV[i][j] = type;
    }

    /** {@inheritDoc} */
    @Override
    public double getKijWongSandler(int i, int j) {
      return WSintparam[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setKijWongSandler(int i, int j, double value) {
      WSintparam[i][j] = value;
      WSintparam[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      double aij = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      gePhase.setProperties(phase);

      for (int i = 0; i < numbcomp; i++) {
        aij = compArray[i].getaT() / compArray[i].getb();
        A += compArray[i].getNumberOfMolesInPhase() * aij;
      }
      A = calcB(phase, temperature, pressure, numbcomp)
          * (A - phase.getNumberOfMolesInPhase() * gePhase.getExcessGibbsEnergy(phase, phase.getNumberOfComponents(),
              phase.getTemperature(), phase.getPressure(), PhaseType.LIQUID) / gePhase.getNumberOfMolesInPhase()
              / hwfc);
      Atot = A;
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      double aij = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      aij = compArray[compNumb].getaT() / compArray[compNumb].getb();
      A = getB() * (aij - R * temperature * logActivityCoefficient(gePhase, compNumb) / hwfc);

      A += getA() * calcBi(compNumb, phase, temperature, pressure, numbcomp) / getB();
      // System.out.println("Ai HV : " + A);
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0;

      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      A = getB()
          * (compArray[compNumb].getaDiffT() / compArray[compNumb].getb()
              - R * logActivityCoefficient(gePhase, compNumb) / hwfc
              - R * temperature * ((ComponentGEInterface) gePhase.getComponent(compNumb)).getLnGammadt() / hwfc)
          + compArray[compNumb].getb() * calcAT(phase, temperature, pressure, numbcomp) / getB();
      // 0.5/Math.sqrt(compArray[compNumb].getaT()*compArray[j].getaT())*(compArray[compNumb].getaT()
      // * compArray[j].getaDiffT() +compArray[j].getaT() *
      // compArray[compNumb].getaDiffT())*(1-intparam[compNumb][j]);

      // System.out.println("Ait HV: " + A);

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      for (int i = 0; i < numbcomp; i++) {
        A += compArray[i].getNumberOfMolesInPhase()
            * (compArray[i].getaDiffT() / compArray[i].getb() - R * logActivityCoefficient(gePhase, i) / hwfc
                - R * temperature * ((ComponentGEInterface) gePhase.getComponent(i)).getLnGammadt() / Math.log(2.0));
        // ....);
        // 0.5/Math.sqrt(compArray[compNumb].getaT()*compArray[j].getaT())*(compArray[compNumb].getaT()
        // * compArray[j].getaDiffT() +compArray[j].getaT() *
        // compArray[compNumb].getaDiffT())*(1-intparam[compNumb][j]);
      }

      A *= getB();
      // System.out.println("AT HV: " + A);
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double aij = compArray[compNumbj].getb()
          * (compArray[compNumb].getaT() / compArray[compNumb].getb()
              - R * temperature * logActivityCoefficient(gePhase, compNumb) / hwfc)
          - getB() * R * temperature / hwfc
              * ((ComponentGEInterface) gePhase.getComponent(compNumb)).getLnGammadn(compNumbj)
          + compArray[compNumb].getb() * (compArray[compNumbj].getaT() / compArray[compNumbj].getb()
              - R * temperature * logActivityCoefficient(gePhase, compNumbj) / hwfc);
      return aij;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (obj == null || getClass() != obj.getClass()) {
        return false;
      }
      SRKHuronVidal other = (SRKHuronVidal) obj;
      if (Double.compare(hwfc, other.hwfc) != 0) {
        return false;
      }
      return super.equals(obj);
    }
  }

  public class SRKHuronVidal2 extends ClassicSRK implements HVMixingRulesInterface {
    /**
     * Copies an HV evaluation without recomputing it or retaining the original owner.
     *
     * @param source retained work state
     * @param phase copied EOS phase
     */
    private SRKHuronVidal2(SRKHuronVidal2 source, PhaseInterface phase) {
      orgPhase = phase;
      if (source.gePhase instanceof PhaseGEUnifac) {
        // UNIFAC takes its parameters from the groups, so it needs no binding to the HV matrices of this handler.
        gePhase = ((PhaseGEUnifac) source.gePhase).clone();
      } else {
        gePhase = ((PhaseGENRTLmodifiedHV) source.gePhase).copyForHuronVidal(phase, HValpha, HVDij, HVDijT, classicOrHV,
            intparam);
      }
      Q = source.Q;
      QT = source.QT;
      DDE2 = source.DDE2;
      alpha_mix = source.alpha_mix;
      dadt = source.dadt;
      b_mix = source.b_mix;
      dbdt = source.dbdt;
      bdert = source.bdert;
      d2adt2 = source.d2adt2;
      d2bdt2 = source.d2bdt2;
      hwfc = source.hwfc;
      gex = source.gex;
      ader = copyHvVector(source.ader);
      adert = copyHvVector(source.adert);
      qf1 = copyHvVector(source.qf1);
      d2qp = copyHvVector(source.d2qp);
      qPure = copyHvVector(source.qPure);
      qPuredT = copyHvVector(source.qPuredT);
      qPuredTdT = copyHvVector(source.qPuredTdT);
      oneSubAlf = copyHvVector(source.oneSubAlf);
      abf = copyHvVector(source.abf);
      bc = copyHvVector(source.bc);
      abft2 = copyHvVector(source.abft2);
      abft = copyHvVector(source.abft);
      QFTD = copyHvVector(source.QFTD);
      BDER = copyHvVector(source.BDER);
      BDERT = copyHvVector(source.BDERT);
      ad2 = copyHvMatrix(source.ad2);
      qf2 = copyHvMatrix(source.qf2);
      qft = copyHvMatrix(source.qft);
      bd2 = copyHvMatrix(source.bd2);
    }

    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    PhaseInterface orgPhase;
    PhaseGE gePhase;
    double Q = 0;

    double QT = 0;

    double DDE2;

    double alpha_mix = 0;

    double dadt = 0;

    double b_mix = 0;

    double dbdt = 0;

    double bdert = 0;

    double d2adt2 = 0;

    double d2bdt2 = 0;

    double[] ader;

    double[] adert;

    double[] qf1;

    double[] d2qp;

    double[] qPure;

    double[] qPuredT;

    double[] qPuredTdT;

    double[][] ad2;

    double[][] qf2;

    double[][] qft;

    double[][] bd2;

    double hwfc = 0;

    double gex = 0;

    double[] oneSubAlf;

    double[] abf;

    double[] bc;

    double[] abft2;

    double[] abft;

    double[] QFTD;

    double[] BDER;

    double[] BDERT;

    /**
     * Constructor for SRKHuronVidal2.
     *
     * @param phase the phase interface
     * @param HValpha the HV alpha parameter matrix
     * @param HVDij the HV Dij parameter matrix
     * @param mixRule the mixing rule matrix
     */
    public SRKHuronVidal2(PhaseInterface phase, double[][] HValpha, double[][] HVDij, String[][] mixRule) {
      this.orgPhase = phase;

      if (mixingRuleGEModel.equals("NRTL")) {
        gePhase = new PhaseGENRTLmodifiedHV(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equals("NRTL_HV")) {
        gePhase = new PhaseGENRTLmodifiedHV(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equalsIgnoreCase("UNIQUAQ") || mixingRuleGEModel.equalsIgnoreCase("UNIQUAC")) {
        throw new UnsupportedOperationException("UNIQUAC is not supported. Select NRTL or UNIFAC explicitly.");
      } else if (mixingRuleGEModel.equals("UNIFAC")) {
        gePhase = new PhaseGEUnifac(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equals("UNIFAC_PSRK")) {
        gePhase = new PhaseGEUnifacPSRK(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equals("UNIFAC_UMRPRU")) {
        gePhase = new PhaseGEUnifacUMRPRU(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else {
        gePhase = new PhaseGEUnifac(orgPhase, HValpha, HVDij, mixRule, intparam);
      }
      gePhase.init(phase.getNumberOfMolesInPhase(), phase.getNumberOfComponents(), 0, phase.getType(), phase.getBeta());
      gePhase.setProperties(phase);
    }

    public SRKHuronVidal2(PhaseInterface phase, double[][] HValpha, double[][] HVDij, double[][] HVDijT,
        String[][] mixRule) {
      this.orgPhase = phase;

      if (mixingRuleGEModel.equals("NRTL")) {
        gePhase = new PhaseGENRTLmodifiedHV(orgPhase, HValpha, HVDij, HVDijT, mixRule, intparam);
      } else if (mixingRuleGEModel.equals("NRTL_HV")) {
        gePhase = new PhaseGENRTLmodifiedHV(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equalsIgnoreCase("UNIQUAQ") || mixingRuleGEModel.equalsIgnoreCase("UNIQUAC")) {
        throw new UnsupportedOperationException("UNIQUAC is not supported. Select NRTL or UNIFAC explicitly.");
      } else if (mixingRuleGEModel.equals("UNIFAC")) {
        gePhase = new PhaseGEUnifac(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equals("UNIFAC_PSRK")) {
        gePhase = new PhaseGEUnifacPSRK(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else if (mixingRuleGEModel.equals("UNIFAC_UMRPRU")) {
        gePhase = new PhaseGEUnifacUMRPRU(orgPhase, HValpha, HVDij, mixRule, intparam);
      } else {
        gePhase = new PhaseGEUnifac(orgPhase, HValpha, HVDij, mixRule, intparam);
      }
      gePhase.setProperties(phase);
      // gePhase.init(phase.getNumberOfMolesInPhase() ,
      // phase.getNumberOfComponents(),0,phase.getType(),phase.getBeta());
    }

    /**
     * init.
     *
     * @param phase Phase to initialize for.
     * @param temperature Temperature to initialize at.
     * @param pressure Pressure to initialize at.
     * @param numbcomp Number of components.
     */
    public void init(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      gePhase.setProperties(phase);
      gePhase.setParams(phase, HValpha, HVDij, HVDijT, classicOrHV, intparam);

      if (mixingRuleGEModel.equals("NRTL")) {
        gePhase.getExcessGibbsEnergy(phase, numbcomp, temperature, pressure, phase.getType());
      } else {
        gePhase.init((phase.getNumberOfMolesInPhase() / phase.getBeta()), phase.getNumberOfComponents(),
            phase.getInitType(), phase.getType(), phase.getBeta());
      }

      hwfc = -1.0 / (1.0 / (compArray[0].getDeltaEosParameters()[1] - compArray[0].getDeltaEosParameters()[0]) * Math
          .log((1.0 + compArray[0].getDeltaEosParameters()[1]) / (1.0 + compArray[0].getDeltaEosParameters()[0])));
      if (mixingRuleGEModel.equals("UNIFAC_PSRK")) {
        hwfc = -1.0 / 0.64663;
      }
      if (mixingRuleGEModel.equals("UNIFAC_UMRPRU")) {
        // hwfc = -1.0 / 0.64663;
        hwfc = -1.0 / 0.53;
      }

      if (qPure == null) {
        qPure = new double[numbcomp];
        qPuredT = new double[numbcomp];
        qPuredTdT = new double[numbcomp];
        ader = new double[numbcomp];
        adert = new double[numbcomp];
        ad2 = new double[numbcomp][numbcomp];
        qf2 = new double[numbcomp][numbcomp];
        bd2 = new double[numbcomp][numbcomp];
        qft = new double[numbcomp][numbcomp];
        qf1 = new double[numbcomp];
        oneSubAlf = new double[numbcomp];
        abf = new double[numbcomp];
        bc = new double[numbcomp];
        QFTD = new double[numbcomp];
      }
      for (int i = 0; i < numbcomp; i++) {
        qPure[i] = compArray[i].getaT() / (compArray[i].getb() * R * temperature);
        if (phase.getInitType() > 1) {
          qPuredT[i] = -compArray[i].getaT() / (compArray[i].getb() * R * temperature * temperature)
              + compArray[i].diffaT(temperature) / (compArray[i].getb() * R * temperature);
          qPuredTdT[i] = 2.0 * compArray[i].getaT() / (compArray[i].getb() * R * Math.pow(temperature, 3.0))
              - compArray[i].getaDiffT() / (compArray[i].getb() * R * temperature * temperature)
              + compArray[i].getaDiffDiffT() / (compArray[i].getb() * R * temperature)
              - compArray[i].getaDiffT() / (compArray[i].getb() * R * temperature * temperature);
        }
      }

      alpha_mix = 0.0;
      dadt = 0.0;

      double term = 0.0;
      double dubdert = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        term = qPure[i] + hwfc * logActivityCoefficient(gePhase, i);
        alpha_mix += phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase() * term;
        ader[i] = term;
        compArray[i].setAder(ader[i]);

        if (phase.getInitType() > 1) {
          term = qPuredT[i] + hwfc * ((ComponentGEInterface) gePhase.getComponent(i)).getLnGammadt();
          dubdert += (qPuredTdT[i] + hwfc * ((ComponentGEInterface) gePhase.getComponent(i)).getLnGammadtdt())
              * phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase();
          dadt += term * phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase();
          adert[i] = term;
          compArray[i].setdAdTdn(adert[i]);
        }
      }

      d2adt2 = dubdert;

      if (phase.getInitType() > 2) {
        for (int i = 0; i < numbcomp; i++) {
          for (int j = 0; j < numbcomp; j++) {
            ad2[i][j] = hwfc * ((ComponentGEInterface) gePhase.getComponent(i)).getLnGammadn(j);
            compArray[i].setdAdndn(j, ad2[i][j]);
          }
        }
      }
    }

    /** {@inheritDoc} */
    @Override
    public PhaseInterface getGEPhase() {
      return gePhase;
    }

    /** {@inheritDoc} */
    @Override
    public void setHVDijParameter(int i, int j, double value) {
      HVDij[i][j] = value;
      gePhase.setDij(HVDij);
    }

    /** {@inheritDoc} */
    @Override
    public double getHVDijParameter(int i, int j) {
      return HVDij[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setHVDijTParameter(int i, int j, double value) {
      HVDijT[i][j] = value;
      gePhase.setDijT(HVDijT);
    }

    /** {@inheritDoc} */
    @Override
    public double getHVDijTParameter(int i, int j) {
      return HVDijT[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setHValphaParameter(int i, int j, double value) {
      HValpha[i][j] = value;
      HValpha[j][i] = value;
      gePhase.setAlpha(HValpha);
    }

    /** {@inheritDoc} */
    @Override
    public double getHValphaParameter(int i, int j) {
      return HValpha[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setClassicOrHV(int i, int j, String type) {
      classicOrHV[i][j] = type;
    }

    /** {@inheritDoc} */
    @Override
    public double getKijWongSandler(int i, int j) {
      return WSintparam[i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setKijWongSandler(int i, int j, double value) {
      WSintparam[i][j] = value;
      WSintparam[j][i] = value;
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      this.init(phase, temperature, pressure, numbcomp);
      // A = phase.getNumberOfMolesInPhase() * calcB(phase, temperature, pressure,
      // numbcomp) * R * temperature * alpha_mix;
      A = phase.getNumberOfMolesInPhase() * phase.getB() * R * temperature * alpha_mix;

      // System.out.println("A: " + A);
      Atot = A;
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      // A = getB() * R * temperature * compArray[compNumb].getAder() +
      // phase.getNumberOfMolesInPhase() * calcBi(compNumb, phase, temperature,
      // pressure, numbcomp) * R * temperature * alpha_mix;
      A = getB() * R * temperature * compArray[compNumb].getAder()
          + phase.getNumberOfMolesInPhase() * compArray[compNumb].getBi() * R * temperature * alpha_mix;
      // calcBi(compNumb, phase, temperature, pressure, numbcomp) * R * temperature *
      // alpha_mix;

      // System.out.println("Ai: " + A);
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      double A = 0.0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      A = calcBi(compNumbj, phase, temperature, pressure, numbcomp) * R * temperature * compArray[compNumb].getAder()
          + getB() * R * temperature * compArray[compNumb].getdAdndn(compNumbj)
          + calcBi(compNumb, phase, temperature, pressure, numbcomp) * R * temperature * compArray[compNumbj].getAder()
          + calcBij(compNumb, compNumbj, phase, temperature, pressure, numbcomp) * phase.getNumberOfMolesInPhase() * R
              * temperature * alpha_mix;

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      // ComponentEosInterface[] compArray = (ComponentEosInterface[])
      // phase.getcomponentArray();

      A = phase.getNumberOfMolesInPhase() * getB() * R * temperature * dadt
          + phase.getNumberOfMolesInPhase() * getB() * R * alpha_mix;

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0.0;
      // A = Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * temperature
      // * d2adt2 + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * dadt
      // + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * dadt;
      A = phase.getNumberOfMolesInPhase() * getB() * R * temperature * d2adt2
          + 2.0 * phase.getNumberOfMolesInPhase() * getB() * R * dadt;
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      double A = getB() * R * compArray[compNumb].getAder() + getB() * R * temperature * compArray[compNumb].getdAdTdn()
          + phase.getNumberOfMolesInPhase() * calcBi(compNumb, phase, temperature, pressure, numbcomp) * R * temperature
              * dadt
          + phase.getNumberOfMolesInPhase() * calcBi(compNumb, phase, temperature, pressure, numbcomp) * R * alpha_mix;

      return A;
    }
  }

  public class WongSandlerMixingRule extends SRKHuronVidal2 {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    double Q = 0;

    double QT = 0;

    double DDE2;

    double alpha_mix = 0;

    double dadt = 0;

    double b_mix = 0;

    double dbdt = 0;

    double bdert = 0;

    double d2adt2 = 0;

    double d2bdt2 = 0;

    double[] ader;

    double[] adert;

    double[] qf1;

    double[] d2qp;

    double[] qPure;

    double[] qPuredT;

    double[] qPuredTdT;

    double[][] ad2;

    double[][] qf2;

    double[][] qft;

    double[][] bd2;

    double hwfc = 0;

    double gex = 0;

    double hex = 0;

    double cpex = 0;

    double[] oneSubAlf;

    double[] abf;

    double[] bc;

    double[] abft2;

    double[] abft;

    double[] QFTD;

    double[] BDER;

    double[] BDERT;

    public WongSandlerMixingRule(PhaseInterface phase, double[][] WSalpha, double[][] WSDij, String[][] mixRule) {
      super(phase, WSalpha, WSDij, mixRule);
    }

    public WongSandlerMixingRule(PhaseInterface phase, double[][] WSalpha, double[][] WSDij, double[][] WSDijT,
        String[][] mixRule) {
      super(phase, WSalpha, WSDij, WSDijT, mixRule);
    }

    /** {@inheritDoc} */
    @Override
    public void init(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      gePhase.setProperties(phase);

      if (mixingRuleGEModel.equals("NRTL")) {
        gePhase.getExcessGibbsEnergy(phase, numbcomp, temperature, pressure, phase.getType());
      } else {
        gePhase.init(phase.getNumberOfMolesInPhase(), phase.getNumberOfComponents(), 3, phase.getType(),
            phase.getBeta());
      }

      hwfc = -1.0 / (1.0 / (compArray[0].getDeltaEosParameters()[1] - compArray[0].getDeltaEosParameters()[0]) * Math
          .log((1.0 + compArray[0].getDeltaEosParameters()[1]) / (1.0 + compArray[0].getDeltaEosParameters()[0])));

      qPure = new double[numbcomp];
      qPuredT = new double[numbcomp];
      qPuredTdT = new double[numbcomp];
      ader = new double[numbcomp];
      adert = new double[numbcomp];
      ad2 = new double[numbcomp][numbcomp];
      qf2 = new double[numbcomp][numbcomp];
      bd2 = new double[numbcomp][numbcomp];
      qft = new double[numbcomp][numbcomp];
      qf1 = new double[numbcomp];
      oneSubAlf = new double[numbcomp];
      abf = new double[numbcomp];
      bc = new double[numbcomp];
      abft2 = new double[numbcomp];
      abft = new double[numbcomp];
      QFTD = new double[numbcomp];
      BDER = new double[numbcomp];
      BDERT = new double[numbcomp];
      // first part
      hex = phase.getHresTP() / phase.getNumberOfMolesInPhase();
      cpex = phase.getCpres() / phase.getNumberOfMolesInPhase();

      for (int i = 0; i < numbcomp; i++) {
        qPure[i] = compArray[i].getaT() / (compArray[i].getb() * R * temperature);
        qPuredT[i] = -compArray[i].getaT() / (compArray[i].getb() * R * temperature * temperature)
            + compArray[i].diffaT(temperature) / (compArray[i].getb() * R * temperature);
        qPuredTdT[i] = 2.0 * compArray[i].getaT() / (compArray[i].getb() * R * Math.pow(temperature, 3.0))
            - compArray[i].getaDiffT() / (compArray[i].getb() * R * Math.pow(temperature, 2.0))
            + compArray[i].getaDiffDiffT() / (compArray[i].getb() * R * temperature)
            - compArray[i].getaDiffT() / (compArray[i].getb() * R * Math.pow(temperature, 2.0));
      }

      double sd2 = (2 * hex - cpex * temperature) / Math.pow(temperature, 3.0);
      double cnt2 = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        cnt2 += phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase() * qPuredTdT[i];
        // second part
      }
      alpha_mix = 0.0;
      dadt = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        double term = qPure[i] + hwfc * logActivityCoefficient(gePhase, i);
        alpha_mix += phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase() * term;
        ader[i] = term;
        compArray[i].setAder(ader[i]);

        term = qPuredT[i] + hwfc * ((ComponentGEInterface) gePhase.getComponent(i)).getLnGammadt();
        dadt += term * phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase();
        adert[i] = term;
        compArray[i].setdAdTdn(adert[i]);
      }
      d2adt2 = cnt2 + hwfc * sd2;
      // TODO implment hex and Cpex and set dAdTdT
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          ad2[i][j] = hwfc * ((ComponentGEInterface) gePhase.getComponent(i)).getLnGammadn(j);
          compArray[i].setdAdndn(j, ad2[i][j]);
        }
      }

      // double rhs = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        oneSubAlf[i] = 1.0 - qPure[i];
        abf[i] = compArray[i].getb() * oneSubAlf[i];
        abft[i] = -compArray[i].getb() * qPuredT[i];
        abft2[i] = -compArray[i].getb() * qPuredTdT[i];
      }

      double dd2 = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        double ssi = 0.0;
        for (int j = 0; j < numbcomp; j++) {
          ssi += (1.0 - WSintparam[i][j]) * (abft2[i] + abft2[j]) * phase.getComponent(j).getNumberOfMolesInPhase()
              / phase.getNumberOfMolesInPhase();
        }
        dd2 += phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase() * ssi;
      }
      dd2 = 0.5 * dd2;

      for (int i = 0; i < numbcomp; i++) {
        for (int j = i; j < numbcomp; j++) {
          double ee = 1.0 - WSintparam[i][j];
          qf2[i][j] = ee * (abf[i] + abf[j]);
          qf2[j][i] = qf2[i][j];

          qft[i][j] = ee * (abft[i] + abft[j]);
          qft[j][i] = qft[i][j];
        }
      }
      Q = 0.0;
      QT = 0.0;

      for (int i = 0; i < numbcomp; i++) {
        double ss = 0.0;
        for (int j = 0; j < numbcomp; j++) {
          ss += qf2[j][i] * phase.getComponent(j).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase();
        }
        qf1[i] = ss;
        Q += phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase() * ss;
        double sst = 0.0;
        for (int j = 0; j < numbcomp; j++) {
          sst += qft[j][i] * phase.getComponent(j).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase();
        }
        QFTD[i] = sst;
        QT += phase.getComponent(i).getNumberOfMolesInPhase() / phase.getNumberOfMolesInPhase() * sst;
      }
      double d_mix = 0.5 * Q;
      double d_mixt = 0.5 * QT;

      double enum1 = 1.0 - alpha_mix;
      double enumr = 1.0 / enum1;
      b_mix = d_mix * enumr;
      dbdt = (d_mixt + b_mix * dadt) * enumr;

      for (int i = 0; i < numbcomp; i++) {
        BDER[i] = (qf1[i] - b_mix * (1.0 - ader[i])) * enumr;
        compArray[i].setBder(BDER[i]);
        double ss = QFTD[i] + b_mix * adert[i] + BDER[i] * dadt + dbdt * (ader[i] - 1.0);
        BDERT[i] = ss * enumr;
        compArray[i].setdBdndT(BDERT[i]);
      }

      double DD2E = dd2 + b_mix * d2adt2 + 2.0 * dbdt * dadt;
      d2bdt2 = DD2E / (1.0 - alpha_mix);

      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          bd2[i][j] = (qf2[i][j] + b_mix * ad2[i][j] + BDER[j] * ader[i] + BDER[i] * ader[j]) * enumr;
          compArray[i].setdBdndn(j, ad2[i][j]);
        }
      }
    }

    /** {@inheritDoc} */
    @Override
    public double calcA(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0;
      // super.calcA(phase, temperature, pressure, numbcomp);
      this.init(phase, temperature, pressure, numbcomp);
      A = Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcB(phase, temperature, pressure, numbcomp) * R
          * temperature * alpha_mix;
      Atot = A;
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      A = getB() * R * temperature * compArray[compNumb].getAder() + Math.pow(phase.getNumberOfMolesInPhase(), 1.0)
          * calcBi(compNumb, phase, temperature, pressure, numbcomp) * R * temperature * alpha_mix;

      // System.out.println("Ai: " + A);
      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0;
      // ComponentEosInterface[] compArray = (ComponentEosInterface[])
      // phase.getcomponentArray();

      A = Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * temperature * dadt
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * alpha_mix
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBT(phase, temperature, pressure, numbcomp) * R
              * temperature * alpha_mix;

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcATT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double A = 0;

      A = Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * temperature * d2adt2
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * dadt
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * getB() * R * dadt
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBTT(phase, temperature, pressure, numbcomp) * R
              * temperature * alpha_mix
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBT(phase, temperature, pressure, numbcomp) * R
              * alpha_mix
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBT(phase, temperature, pressure, numbcomp) * R
              * temperature * dadt;

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double A = getB() * R * compArray[compNumb].getAder() + getB() * R * temperature * compArray[compNumb].getdAdTdn()
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBi(compNumb, phase, temperature, pressure, numbcomp)
              * R * temperature * dadt
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBi(compNumb, phase, temperature, pressure, numbcomp)
              * R * alpha_mix
          + calcBT(phase, temperature, pressure, numbcomp) * R * temperature * compArray[compNumb].getAder()
          + Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * calcBiT(compNumb, phase, temperature, pressure, numbcomp)
              * R * temperature * alpha_mix;

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcAij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      double A = 0;
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      A = Math.pow(phase.getNumberOfMolesInPhase(), 0.0) * calcBi(compNumbj, phase, temperature, pressure, numbcomp) * R
          * temperature * compArray[compNumb].getAder()
          + Math.pow(phase.getNumberOfMolesInPhase(), 0.0) * calcB(phase, temperature, pressure, numbcomp) * R
              * temperature * compArray[compNumb].getdAdndn(compNumbj)
          + Math.pow(phase.getNumberOfMolesInPhase(), 0.0) * calcBi(compNumb, phase, temperature, pressure, numbcomp)
              * R * temperature * compArray[compNumbj].getAder()
          + Math.pow(phase.getNumberOfMolesInPhase(), 0.0)
              * calcBij(compNumb, compNumbj, phase, temperature, pressure, numbcomp) * R * temperature * alpha_mix;

      return A;
    }

    /** {@inheritDoc} */
    @Override
    public double calcB(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double B = b_mix * phase.getNumberOfMolesInPhase();
      Btot = B;
      return B;
    }

    /** {@inheritDoc} */
    @Override
    public double calcBi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      return compArray[compNumb].getBder();
    }

    public double calcBT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      return dbdt * phase.getNumberOfMolesInPhase();
    }

    public double calcBTT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      return d2bdt2 * phase.getNumberOfMolesInPhase();
    }

    public double calcBiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double bit = compArray[compNumb].getdBdndT();
      return bit;
    }

    /** {@inheritDoc} */
    @Override
    public double calcBij(int compNumb, int compNumbj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      return compArray[compNumb].getdBdndn(compNumbj);
    }
  }

  public class ElectrolyteMixRule implements ElectrolyteMixingRulesInterface {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /**
     * Flag to enable predictive descriptor-based Wij model. When true, uses solvent dielectric constant to compute Wij
     * parameters universally. When false (default), uses solvent-specific fitted parameter tables.
     */
    private boolean usePredictiveModel = false;

    /** {@inheritDoc} */
    @Override
    public String getName() {
      return mixingRuleName;
    }

    public ElectrolyteMixRule(PhaseInterface phase) {
      calcWij(phase);
    }

    /**
     * Enable or disable the predictive descriptor-based Wij model.
     *
     * @param usePredictive true to use predictive model based on dielectric constant, false to use solvent-specific
     * fitted parameters
     */
    public void setUsePredictiveModel(boolean usePredictive) {
      this.usePredictiveModel = usePredictive;
    }

    /**
     * Check if predictive model is enabled.
     *
     * @return true if using predictive model
     */
    public boolean isUsePredictiveModel() {
      return usePredictiveModel;
    }

    /**
     * Returns the measured-brine fit for gases otherwise handled by the solvent correlation.
     *
     * @param gas canonical component name
     * @return effective sodium interaction in m3/mol, or NaN if the generic correlation applies
     */
    private double sodiumGasCoefficient(String gas) {
      switch (gas) {
      case "oxygen":
        return -4.6513e-5;
      case "argon":
        return 6.7027e-5;
      case "helium":
        return 1.5883e-5;
      default:
        return Double.NaN;
      }
    }

    /**
     * Selects the short-range coefficient for a gas and cation whose pair has no explicit fit.
     *
     * @param phase phase selecting the electrolyte model
     * @param gas gas component index
     * @param cation cation component index
     * @param cationParam gas-specific cation parameter index
     * @param anionParam gas-specific anion parameter index
     */
    private void setGasCationInteraction(PhaseInterface phase, int gas, int cation, int cationParam, int anionParam) {
      wij[0][gas][cation] = FurstElectrolyteConstants.getFurstParamGasIon(cationParam);
      if (!(phase instanceof PhaseElectrolyteCPAstatoil)
          || !FurstElectrolyteConstants.isDefaultGasIonParameter(cationParam)
          || !FurstElectrolyteConstants.isDefaultGasIonParameter(anionParam)) {
        return;
      }
      String ion = phase.getComponent(cation).getComponentName();
      if (cationParam == 0 && "K+".equalsIgnoreCase(ion)) {
        // CO2/KCl: Onda et al. (1970), Table 3, 0.0777 L/mol at 298.15 K.
        wij[0][gas][cation] = -2.2981e-4;
      } else if (cationParam == 12 && "Na+".equalsIgnoreCase(ion)) {
        // N2/NaCl: Morrison and Billett (1952), 0.121 kg/mol at 303.15 K, with the chloride coefficient fixed.
        wij[0][gas][cation] = -7.355e-5;
      } else if (cationParam == 16 && "Na+".equalsIgnoreCase(ion)) {
        // H2/NaCl: Morrison and Billett (1952), 0.092 kg/mol at 303.15 K.
        wij[0][gas][cation] = -1.11276e-4;
      } else {
        return;
      }
      wij[1][gas][cation] = 0.0;
      wij[2][gas][cation] = 0.0;
    }

    /**
     * Recalculates unfitted ionic interactions. Reference water and ordinary cation-anion coefficients follow the phase
     * EOS family: ScRK uses its six-parameter table for both valences, while CPA retains its separate
     * monovalent/divalent fits. Named-solvent overrides and the shared temperature correction are unchanged.
     *
     * @param phase phase whose model and components select the interaction coefficients
     */
    @Override
    public void calcWij(PhaseInterface phase) {
      requireCurrentComponentCount(phase);
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      int numbcomp = phase.getNumberOfComponents();
      boolean useCpaParameters = phase instanceof PhaseCPAInterface;

      for (int i = 0; i < numbcomp; i++) {
        // Handle cations
        if (compArray[i].getIonicCharge() > 0) {
          double stokesDiam = compArray[i].getStokesCationicDiameter();
          int ionicCharge = (int) Math.round(compArray[i].getIonicCharge());
          boolean isDivalent = (ionicCharge >= 2);
          boolean fitSodiumGas = phase instanceof PhaseElectrolyteCPAstatoil
              && "Na+".equals(compArray[i].getComponentName());

          for (int j = 0; j < numbcomp; j++) {
            if (wijCalcOrFitted[i][j] == 0) {
              String solventName = compArray[j].getComponentName();

              // Cation-solvent interaction - select parameters based on
              // solvent type
              if (solventName.equals("water")) {
                if (!useCpaParameters) {
                  // The ScRK table has one correlation for both monovalent and divalent cations.
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParam(2) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParam(3);
                } else if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(6) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(2) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(3);
                }
              } else if (solventName.equals("MDEA")) {
                // MDEA: use MDEA-specific parameters
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMDEA(6)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMDEA(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMDEA(2)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMDEA(3);
                }
              } else if (solventName.equals("Piperazine")) {
                // Piperazine: use water parameters as approximation (no
                // specific data)
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(6) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(2) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(3);
                }
              } else if (solventName.equals("MEG") || solventName.equals("ethylene glycol")) {
                // MEG: use MEG-specific parameters
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEG(6) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEG(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEG(2) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEG(3);
                }
              } else if (solventName.equals("methanol")) {
                // Methanol: use methanol-specific parameters
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMeOH(6)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMeOH(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMeOH(2)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMeOH(3);
                }
              } else if (solventName.equals("TEG") || solventName.equals("triethylene glycol")) {
                // TEG: use its own initial estimates, not the MEG parameter set.
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTEG(6) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTEG(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTEG(2) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTEG(3);
                }
              } else if (solventName.equals("ethanol")) {
                // Ethanol: use ethanol-specific parameters
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamEtOH(6)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamEtOH(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamEtOH(2)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamEtOH(3);
                }
              } else if (solventName.equals("MEA")) {
                // MEA (monoethanolamine): use MEA-specific parameters
                if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEA(6) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEA(7);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEA(2) * stokesDiam
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMEA(3);
                }
              } else if (compArray[j].getIonicCharge() == 0) {
                // Unknown neutral solvent: use predictive model based
                // on dielectric constant
                // Get solvent dielectric constant at 298.15 K
                // (reference temperature)
                double solventEpsilon = compArray[j].getDielectricConstant(298.15);
                if (solventEpsilon < 1.0) {
                  // Fallback for components without dielectric
                  // data: use water parameters
                  solventEpsilon = neqsim.thermo.util.constants.FurstElectrolyteConstants.EPSILON_WATER_REF;
                }
                wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getPredictiveWij(solventEpsilon,
                    stokesDiam, isDivalent);
              }

              // Cation-anion interaction: select the reference table by EOS family while preserving the
              // explicit MDEA+ override and the existing temperature-dependent correlation.
              if (compArray[j].getIonicCharge() < -0.01) {
                double paulingDiam = compArray[j].getPaulingAnionicDiameter();
                double diamSum4 = Math.pow(stokesDiam + paulingDiam, 4.0);

                if (!useCpaParameters && !compArray[i].getComponentName().equals("MDEA+")) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParam(4) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParam(5);
                } else if (isDivalent) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(8) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(9);
                } else if (compArray[i].getComponentName().equals("MDEA+")) {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMDEA(4) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamMDEA(5);
                } else {
                  wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(4) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamCPA(5);
                }
                if (isDivalent) {
                  // Temperature-dependent terms for divalent
                  // cation-anion
                  wij[1][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(12) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(13);
                  wij[2][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(14) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(15);
                } else {
                  // Temperature-dependent terms for monovalent
                  // cation-anion
                  wij[1][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(4) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(5);
                  wij[2][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(6) * diamSum4
                      + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(7);
                }
              } else if (compArray[j].getIonicCharge() == 0) {
                // Cation-solvent: add temperature-dependent terms
                if (compArray[i].getComponentName().equals("MDEA+")) {
                  wij[1][i][j] = 0.0;
                  wij[2][i][j] = 0.0;
                } else if (isDivalent) {
                  wij[1][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(8)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(9);
                  wij[2][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(10)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(11);
                } else {
                  wij[1][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(0)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(1);
                  wij[2][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(2)
                      * stokesDiam + neqsim.thermo.util.constants.FurstElectrolyteConstants.getFurstParamTDep(3);
                }
              }
              // These gases have no legacy gas-ion coefficients. Retain the chloride term as the fixed reference.
              if (fitSodiumGas) {
                double coefficient = sodiumGasCoefficient(solventName);
                if (Double.isFinite(coefficient)) {
                  wij[0][i][j] = coefficient;
                  wij[1][i][j] = 0.0;
                  wij[2][i][j] = 0.0;
                }
              }
              wij[0][j][i] = wij[0][i][j];
              wij[1][j][i] = wij[1][i][j];
              wij[2][j][i] = wij[2][i][j];
            }
          }
        }
      }

      // Handle gas-ion interactions for salting out effect
      // CO2, CH4, and other hydrocarbons have specific interaction parameters with
      // ions
      // The Wij compensates for implicit salting effect from FSR2eps*epsi term
      //
      // The implicit salting effect from FSR2eps*epsi varies significantly across
      // different ion types in complex ways that depend on ion size, charge, and
      // ion-solvent interactions. Simple correlations cannot capture this complexity.
      //
      // Current approach: Use fixed parameters calibrated for Na+/Cl- (the most
      // common
      // electrolyte in process simulations). This gives ~10% salting out at 1 mol/kg,
      // matching the experimental Setchenow coefficient k_s ~ 0.1 L/mol.
      //
      // Heavier hydrocarbons (ethane, propane, butane, pentane) also need proper
      // gas-ion interaction parameters to exhibit correct salting-out behavior.
      // Without these, adding hydrocarbons can cause incorrect salting-in effects.
      //
      // Limitations: Other ion pairs (K+, MDEA+, HCO3-, Ca++, etc.) may show
      // different
      // salting behavior. For accurate predictions with specific ion pairs,
      // ion-specific
      // parameters should be fitted and stored in the database.
      //
      // Reference: Na+/Cl- validation at 298 K:
      // 0.5 mol/kg: ~5% salting out
      // 1.0 mol/kg: ~10% salting out
      // 2.0 mol/kg: ~18% salting out

      for (int i = 0; i < numbcomp; i++) {
        String nameI = compArray[i].getComponentName().toLowerCase();
        boolean isCO2 = nameI.equals("co2") || nameI.equals("carbon dioxide");
        boolean isCH4 = nameI.equals("methane") || nameI.equals("ch4");
        boolean isC2H6 = nameI.equals("ethane") || nameI.equals("c2h6");
        boolean isC3H8 = nameI.equals("propane") || nameI.equals("c3h8");
        boolean isC4 = nameI.equals("n-butane") || nameI.equals("i-butane") || nameI.equals("n-c4")
            || nameI.equals("i-c4") || nameI.equals("butane");
        boolean isC5plus = nameI.equals("n-pentane") || nameI.equals("i-pentane") || nameI.equals("n-c5")
            || nameI.equals("i-c5") || nameI.equals("pentane") || nameI.equals("n-hexane") || nameI.equals("hexane")
            || nameI.equals("n-c6") || nameI.equals("n-heptane") || nameI.equals("heptane") || nameI.equals("n-c7")
            || nameI.equals("n-octane") || nameI.equals("octane") || nameI.equals("n-c8") || nameI.equals("n-nonane")
            || nameI.equals("nonane") || nameI.equals("n-c9") || nameI.equals("n-decane") || nameI.equals("decane")
            || nameI.equals("n-c10");
        // Inert gases
        boolean isN2 = nameI.equals("nitrogen") || nameI.equals("n2");
        boolean isH2S = nameI.equals("h2s") || nameI.equals("hydrogen sulfide") || nameI.equals("hydrogensulfide");
        boolean isH2 = nameI.equals("hydrogen") || nameI.equals("h2") || (phase instanceof PhaseElectrolyteCPAstatoil
            && (nameI.equals("para-hydrogen") || nameI.equals("ortho-hydrogen")));

        // Check if this is a non-polar gas/hydrocarbon that needs gas-ion parameters
        boolean isNonPolarGas = isCO2 || isCH4 || isC2H6 || isC3H8 || isC4 || isC5plus || isN2 || isH2S || isH2;

        if (isNonPolarGas) {
          for (int j = 0; j < numbcomp; j++) {
            if (wijCalcOrFitted[i][j] == 0) {
              double ionCharge = compArray[j].getIonicCharge();

              // Determine parameter indices based on component type
              int cationParamIndex;
              int anionParamIndex;
              if (isCO2) {
                cationParamIndex = 0;
                anionParamIndex = 1;
              } else if (isCH4) {
                cationParamIndex = 2;
                anionParamIndex = 3;
              } else if (isC2H6) {
                cationParamIndex = 4;
                anionParamIndex = 5;
              } else if (isC3H8) {
                cationParamIndex = 6;
                anionParamIndex = 7;
              } else if (isC4) {
                cationParamIndex = 8;
                anionParamIndex = 9;
              } else if (isN2) {
                cationParamIndex = 12;
                anionParamIndex = 13;
              } else if (isH2S) {
                cationParamIndex = 14;
                anionParamIndex = 15;
              } else if (isH2) {
                cationParamIndex = 16;
                anionParamIndex = 17;
              } else { // isC5plus
                cationParamIndex = 10;
                anionParamIndex = 11;
              }

              if (ionCharge > 0.01) {
                setGasCationInteraction(phase, i, j, cationParamIndex, anionParamIndex);
                wij[0][j][i] = wij[0][i][j];
                wij[1][j][i] = wij[1][i][j];
                wij[2][j][i] = wij[2][i][j];
              } else if (ionCharge < -0.01) {
                // Gas-anion interaction
                wij[0][i][j] = neqsim.thermo.util.constants.FurstElectrolyteConstants
                    .getFurstParamGasIon(anionParamIndex);
                wij[0][j][i] = wij[0][i][j];
              }
            }
          }
        }
      }

      // Handle organic inhibitor-ion (OI-ion) interactions for additive hydrate
      // inhibition
      // Per Hu-Lee-Sum correlation (AIChE Journal, 2017-2018), the water activity
      // effects
      // from salts and organic inhibitors should be ADDITIVE:
      // ln(a_w) = ln(a_w^salt) + ln(a_w^OI)
      //
      // These parameters ensure that combined methanol+salt or MEG+salt gives MORE
      // hydrate inhibition than the inhibitor alone, not less.
      for (int i = 0; i < numbcomp; i++) {
        String nameI = compArray[i].getComponentName().toLowerCase();
        boolean isMeOH = nameI.equals("methanol") || nameI.equals("meoh");
        boolean isMEG = nameI.equals("meg") || nameI.equals("ethylene glycol");
        boolean isEtOH = nameI.equals("ethanol") || nameI.equals("etoh");

        boolean isOI = isMeOH || isMEG || isEtOH;

        if (isOI) {
          for (int j = 0; j < numbcomp; j++) {
            if (wijCalcOrFitted[i][j] == 0) {
              double ionCharge = compArray[j].getIonicCharge();

              // Determine parameter indices based on organic inhibitor type
              int cationParamIndex;
              int anionParamIndex;
              if (isMeOH) {
                cationParamIndex = 0;
                anionParamIndex = 1;
              } else if (isMEG) {
                cationParamIndex = 2;
                anionParamIndex = 3;
              } else { // isEtOH
                cationParamIndex = 4;
                anionParamIndex = 5;
              }

              // OI-cation interaction - only apply if parameter is non-zero
              if (ionCharge > 0.01) {
                double oiCationParam = neqsim.thermo.util.constants.FurstElectrolyteConstants
                    .getFurstParamOIIon(cationParamIndex);
                if (Math.abs(oiCationParam) > 1e-20) {
                  wij[0][i][j] = oiCationParam;
                  wij[0][j][i] = wij[0][i][j];
                }
              } else if (ionCharge < -0.01) {
                // OI-anion interaction - only apply if parameter is
                // non-zero
                double oiAnionParam = neqsim.thermo.util.constants.FurstElectrolyteConstants
                    .getFurstParamOIIon(anionParamIndex);
                if (Math.abs(oiAnionParam) > 1e-20) {
                  wij[0][i][j] = oiAnionParam;
                  wij[0][j][i] = wij[0][i][j];
                }
              }
            }
          }
        }
      }
    }

    /** {@inheritDoc} */
    @Override
    public double calcWij(int compNumbi, int compNumj, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      return -2.0 * getWij(compNumbi, compNumj, temperature); // iwij[0][compNumbi][compNumj];
    }

    /** {@inheritDoc} */
    @Override
    public void setWijParameter(int i, int j, double value) {
      wij[0][i][j] = value;
      wij[0][j][i] = value;
      wijCalcOrFitted[i][j] = 1;
      wijCalcOrFitted[j][i] = 1;
    }

    /** {@inheritDoc} */
    @Override
    public double getWijParameter(int i, int j) {
      return wij[0][i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setWijT1Parameter(int i, int j, double value) {
      wij[1][i][j] = value;
      wij[1][j][i] = value;
      wijCalcOrFitted[i][j] = 1;
      wijCalcOrFitted[j][i] = 1;
    }

    /** {@inheritDoc} */
    @Override
    public double gettWijT1Parameter(int i, int j) {
      return wij[1][i][j];
    }

    /** {@inheritDoc} */
    @Override
    public void setWijT2Parameter(int i, int j, double value) {
      wij[2][i][j] = value;
      wij[2][j][i] = value;
      wijCalcOrFitted[i][j] = 1;
      wijCalcOrFitted[j][i] = 1;
    }

    /** {@inheritDoc} */
    @Override
    public double gettWijT2Parameter(int i, int j) {
      return wij[2][i][j];
    }

    /** {@inheritDoc} */
    @Override
    public double getWij(int i, int j, double temperature) {
      return wij[0][i][j] + wij[1][i][j] * (1.0 / temperature - 1.0 / 298.15)
          + wij[2][i][j] * ((298.15 - temperature) / temperature + Math.log(temperature / 298.15));
    }

    /** {@inheritDoc} */
    @Override
    public double getWijT(int i, int j, double temperature) {
      return (-wij[1][i][j] / (temperature * temperature)
          - wij[2][i][j] * (298.15 - temperature) / (temperature * temperature));
    }

    /** {@inheritDoc} */
    @Override
    public double getWijTT(int i, int j, double temperature) {
      return (2.0 * wij[1][i][j] / (temperature * temperature * temperature)
          + wij[2][i][j] / (temperature * temperature)
          + 2.0 * wij[2][i][j] * (298.15 - temperature) / (temperature * temperature * temperature));
    }

    /** {@inheritDoc} */
    @Override
    public double calcW(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double W = 0.0;
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          W += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase()
              * getWij(i, j, temperature); // wij[0][i][j];
        }
      }
      return -W;
    }

    /** {@inheritDoc} */
    @Override
    public double calcWi(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      double Wi = 0.0;
      for (int j = 0; j < numbcomp; j++) {
        Wi += compArray[j].getNumberOfMolesInPhase() * getWij(compNumb, j, temperature);
      }
      return -2.0 * Wi;
    }

    /** {@inheritDoc} */
    @Override
    public double calcWiT(int compNumb, PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();
      double WiT = 0;
      for (int j = 0; j < numbcomp; j++) {
        WiT += compArray[j].getNumberOfMolesInPhase() * getWijT(compNumb, j, temperature);
      }
      return -2.0 * WiT;
    }

    /** {@inheritDoc} */
    @Override
    public double calcWT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      double WT = 0;
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          WT += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase()
              * getWijT(i, j, temperature); // wij[0][i][j];
        }
      }
      return -WT;
    }

    /** {@inheritDoc} */
    @Override
    public double calcWTT(PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      ComponentEosInterface[] compArray = (ComponentEosInterface[]) phase.getcomponentArray();

      double WTT = 0;
      for (int i = 0; i < numbcomp; i++) {
        for (int j = 0; j < numbcomp; j++) {
          WTT += compArray[i].getNumberOfMolesInPhase() * compArray[j].getNumberOfMolesInPhase()
              * getWijTT(i, j, temperature); // wij[0][i][j];
        }
      }
      return -WTT;
    }
  }

  /**
   * getElectrolyteMixingRule.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a {@link neqsim.thermo.mixingrule.ElectrolyteMixingRulesInterface} object
   */
  public ElectrolyteMixingRulesInterface getElectrolyteMixingRule(PhaseInterface phase) {
    return new ElectrolyteMixRule(phase);
  }

  /**
   * Getter for property CalcEOSInteractionParameters.
   *
   * @return Value of property CalcEOSInteractionParameters.
   */
  public boolean isCalcEOSInteractionParameters() {
    return calcEOSInteractionParameters;
  }

  /**
   * Setter for the field <code>calcEOSInteractionParameters</code>.
   *
   * @param CalcEOSInteractionParameters2 a boolean
   */
  public void setCalcEOSInteractionParameters(boolean CalcEOSInteractionParameters2) {
    calcEOSInteractionParameters = CalcEOSInteractionParameters2;
  }

  /**
   * Getter for property mixingRuleName.
   *
   * @return Value of property mixingRuleName.
   */
  public java.lang.String getMixingRuleName() {
    return mixingRuleName;
  }

  /**
   * Setter for property mixingRuleName.
   *
   * @param mixingRuleName New value of property mixingRuleName.
   */
  public void setMixingRuleName(java.lang.String mixingRuleName) {
    this.mixingRuleName = mixingRuleName;
  }

  /**
   * Setter for the field <code>mixingRuleGEModel</code>.
   *
   * @param GEmodel a {@link java.lang.String} object
   */
  public void setMixingRuleGEModel(java.lang.String GEmodel) {
    this.mixingRuleGEModel = GEmodel;
  }

  /**
   * getSRKbinaryInteractionParameters.
   *
   * @return an array of type double
   */
  public double[][] getSRKbinaryInteractionParameters() {
    return intparam;
  }

  /**
   * Getter for property HVDij.
   *
   * @return Value of property HVDij.
   */
  public double[][] getHVDij() {
    return this.HVDij;
  }

  /**
   * Getter for property HValpha.
   *
   * @return Value of property HValpha.
   */
  public double[][] getHValpha() {
    return this.HValpha;
  }

  /**
   * Getter for property HVDijT.
   *
   * @return Value of property HVDijT.
   */
  public double[][] getHVDijT() {
    return this.HVDijT;
  }

  /**
   * Getter for property NRTLDij.
   *
   * @return Value of property NRTLDij.
   */
  public double[][] getNRTLDij() {
    return this.NRTLDij;
  }

  /**
   * Getter for property NRTLalpha.
   *
   * @return Value of property NRTLalpha.
   */
  public double[][] getNRTLalpha() {
    return this.NRTLalpha;
  }

  /**
   * Getter for property NRTLDijT.
   *
   * @return Value of property NRTLDijT.
   */
  public double[][] getNRTLDijT() {
    return this.NRTLDijT;
  }

  /**
   * Getter for property WSintparam.
   *
   * @return Value of property WSintparam.
   */
  public double[][] getWSintparam() {
    return this.WSintparam;
  }

  /**
   * Getter for property classicOrHV.
   *
   * @return Value of property classicOrHV.
   */
  public java.lang.String[][] getClassicOrHV() {
    return this.classicOrHV;
  }

  /**
   * Getter for property classicOrWS.
   *
   * @return Value of property classicOrWS.
   */
  public java.lang.String[][] getClassicOrWS() {
    return this.classicOrWS;
  }

  /**
   * displayInteractionCoefficients.
   *
   * @param intType a {@link java.lang.String} object
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  @ExcludeFromJacocoGeneratedReport
  public void displayInteractionCoefficients(String intType, PhaseInterface phase) {
    java.text.DecimalFormat nf = new java.text.DecimalFormat();

    java.text.DecimalFormatSymbols symbols = new java.text.DecimalFormatSymbols();
    symbols.setDecimalSeparator('.');
    nf.setDecimalFormatSymbols(symbols);

    nf.setMaximumFractionDigits(5);
    nf.applyPattern("#.#####E0");

    // String[][] table = new String[getPhases()[0].getNumberOfComponents() +
    // 30][7];
    String[][] interactTable = new String[phase.getNumberOfComponents() + 1][phase.getNumberOfComponents() + 1];
    String[] names = new String[phase.getNumberOfComponents() + 1];
    names[0] = "";
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      interactTable[i + 1][0] = phase.getComponent(i).getComponentName();
      interactTable[0][i + 1] = phase.getComponent(i).getComponentName();
      names[i + 1] = "";
      for (int j = 0; j < phase.getNumberOfComponents(); j++) {
        interactTable[i + 1][j + 1] = Double.toString(intparam[i][j]);
      }
    }

    JFrame dialog = new JFrame("Interaction coefficients");
    Container dialogContentPane = dialog.getContentPane();
    dialogContentPane.setLayout(new BorderLayout());

    JTable Jtab = new JTable(interactTable, names);
    JScrollPane scrollpane = new JScrollPane(Jtab);
    dialogContentPane.add(scrollpane);
    dialog.setSize(800, 600); // pack();
    // \\dialog.pack();
    dialog.setVisible(true);
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null || getClass() != obj.getClass()) {
      return false;
    }
    EosMixingRuleHandler other = (EosMixingRuleHandler) obj;
    if (bmixType != other.bmixType) {
      return false;
    }
    if (Double.compare(nEOSkij, other.nEOSkij) != 0) {
      return false;
    }

    if (mixingRuleGEModel == null) {
      if (other.mixingRuleGEModel != null) {
        return false;
      }
    } else if (!mixingRuleGEModel.equals(other.mixingRuleGEModel)) {
      return false;
    }
    if (mixingRuleName == null) {
      if (other.mixingRuleName != null) {
        return false;
      }
    } else if (!mixingRuleName.equals(other.mixingRuleName)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparam, other.intparam)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparamT, other.intparamT)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(WSintparam, other.WSintparam)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparamij, other.intparamij)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparamji, other.intparamji)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparamijT, other.intparamijT)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparamjiT, other.intparamjiT)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(HVDij, other.HVDij)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(HVDijT, other.HVDijT)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(HValpha, other.HValpha)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(NRTLDij, other.NRTLDij)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(NRTLDijT, other.NRTLDijT)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(NRTLalpha, other.NRTLalpha)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(wij, other.wij)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(wijCalcOrFitted, other.wijCalcOrFitted)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(classicOrHV, other.classicOrHV)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(classicOrWS, other.classicOrWS)) {
      return false;
    }
    if (!java.util.Arrays.deepEquals(intparamTType, other.intparamTType)) {
      return false;
    }
    return true;
  }
}
