package neqsim.process.equipment.reactor;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.ejml.simple.SimpleMatrix;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.reactor.ReactorMechanicalDesign;
import neqsim.thermo.system.SystemInterface;

/**
 * Gibbs reactor for chemical equilibrium calculations using Gibbs free energy minimization.
 *
 * <p>
 * This reactor computes chemical equilibrium compositions by minimizing the total Gibbs free energy of the system
 * subject to elemental mass balance constraints. The implementation uses the Newton-Raphson method with Lagrange
 * multipliers to solve the constrained optimization problem.
 * </p>
 *
 * <h2>Key Features</h2>
 * <ul>
 * <li>Supports both isothermal and adiabatic operation modes</li>
 * <li>Handles multi-component systems with element and net-charge balance constraints</li>
 * <li>Allows marking specific components as inert (excluded from reactions)</li>
 * <li>Provides detailed convergence diagnostics and mass balance verification</li>
 * </ul>
 *
 * <p>
 * All inlet phases contribute to the feed inventory. Reaction equilibrium is homogeneous in one working phase, followed
 * by the outlet flash; this is not simultaneous multiphase reactive equilibrium. Charge conservation alone does not
 * qualify the database or EOS for aqueous electrolyte equilibrium.
 * </p>
 *
 * <h2>Algorithm</h2>
 * <p>
 * The reactor minimizes the objective function:
 * </p>
 *
 * <pre>
 * G = Σ nᵢ(μᵢ⁰ + RT ln(φᵢyᵢP)) - Σ λⱼ(Σ aᵢⱼnᵢ - bⱼ)
 * </pre>
 * <p>
 * where nᵢ are molar amounts, μᵢ⁰ is standard chemical potential, φᵢ is fugacity coefficient, yᵢ is mole fraction, λⱼ
 * are Lagrange multipliers, aᵢⱼ are stoichiometric coefficients, and bⱼ are element totals.
 * </p>
 *
 * <h2>Usage Example</h2>
 *
 * <pre>
 * GibbsReactor reactor = new GibbsReactor("reactor", inletStream);
 * reactor.setEnergyMode(EnergyMode.ISOTHERMAL);
 * reactor.setMaxIterations(5000);
 * reactor.setConvergenceTolerance(1e-6);
 * reactor.setDampingComposition(0.01);
 * reactor.run();
 *
 * if (reactor.hasConverged()) {
 *   Stream outlet = reactor.getOutletStream();
 *   double enthalpyChange = reactor.getEnthalpyOfReactions();
 * }
 * </pre>
 *
 * @author Sviatoslav Eroshkin
 * @version $Id: $Id
 * @see GibbsReactorCO2
 */
public class GibbsReactor extends TwoPortEquipment {
  /**
   * Get the relative mass balance error as a percentage. Computed as {@code 100 * |massIn - massOut| / massIn}.
   *
   * @return relative mass balance error in percent (e.g., 0.001 means 0.001%)
   */
  public double getMassBalanceError() {
    try {
      double inletMass = getInletStream().getThermoSystem().getFlowRate("kg/sec");
      double outletMass = getOutletStream().getThermoSystem().getFlowRate("kg/sec");
      return 100 * Math.abs(inletMass - outletMass) / inletMass;
    } catch (Exception e) {
      logger.debug("WARNING: Could not calculate mass balance error: {}", e.getMessage());
      return Double.NaN;
    }
  }

  /**
   * Returns true if the stream mass error is less than 0.001%. Independently rounded species molar masses can cause
   * apparent discrepancies. Compare with {@link #getElementMassBalanceConverged()} and the individual element balances.
   *
   * @return true if mass balance is converged, false otherwise
   */
  public boolean getMassBalanceConverged() {
    double error = getMassBalanceError();
    return !Double.isNaN(error) && error < 1e-3;
  }

  /**
   * Get the element-derived relative mass balance error as a percentage.
   *
   * <p>
   * This diagnostic converts the inlet and outlet C/H/O/N/S/Ar/Na element inventories to mass using one internally
   * consistent set of atomic molar masses. It is useful for reacting systems because independently rounded component
   * molar masses can create a small apparent imbalance in {@link #getMassBalanceError()} even when every element is
   * conserved exactly.
   * </p>
   *
   * @return element-derived relative mass balance error in percent, or {@link Double#NaN} when no supported element
   * inventory is available
   */
  public double getElementMassBalanceError() {
    double elementalMassIn = 0.0;
    double elementalMassOut = 0.0;
    for (int i = 0; i < ELEMENT_MOLAR_MASSES.length; i++) {
      elementalMassIn += elementMoleBalanceIn[i] * ELEMENT_MOLAR_MASSES[i];
      elementalMassOut += elementMoleBalanceOut[i] * ELEMENT_MOLAR_MASSES[i];
    }
    if (elementalMassIn <= 0.0) {
      return Double.NaN;
    }
    return 100.0 * Math.abs(elementalMassIn - elementalMassOut) / elementalMassIn;
  }

  /**
   * Check whether the element-derived relative mass balance error is less than 0.001%.
   *
   * @return true if the element-derived mass balance is converged, false otherwise
   */
  public boolean getElementMassBalanceConverged() {
    double error = getElementMassBalanceError();
    return !Double.isNaN(error) && error < 1e-3;
  }

  // Thread-local reusable system for fugacity calculations to minimize cloning
  private transient ThreadLocal<neqsim.thermo.system.SystemInterface> tempFugacitySystem = new ThreadLocal<>();

  /**
   * Ensures tempFugacitySystem is initialized (handles deserialization case).
   */
  private void ensureTempFugacitySystemInitialized() {
    if (tempFugacitySystem == null) {
      tempFugacitySystem = new ThreadLocal<>();
    }
  }

  /**
   * For isothermal operation, return outlet minus feed enthalpy on the ideal-gas formation basis. Positive values
   * require heat input. Legacy adiabatic operation retains its reaction-enthalpy diagnostic. Formation-balanced
   * adiabatic operation reports zero external heat on convergence and NaN otherwise.
   *
   * @return enthalpy rate in kW, or NaN when the requested formation balance is unavailable
   */
  public double getEnthalpyOfReactions() {
    return enthalpyOfReactions;
  }

  /**
   * Get the cumulative temperature change during the reaction (sum of dT for all iterations).
   *
   * @return temperatureChange in K
   */
  public double getTemperatureChange() {
    return temperatureChange;
  }

  /**
   * Get power in W, positive for heat released and negative for heat supplied in isothermal operation.
   *
   * @return Power in Watts (W)
   */
  public double getPower() {
    return -enthalpyOfReactions * 1000.0;
  }

  /**
   * Get the reactor power in the specified unit ("W", "kW", or "MW").
   *
   * @param unit Power unit: "W", "kW", or "MW" (case-insensitive, default is W)
   * @return Power in the specified unit
   */
  public double getPower(String unit) {
    if (unit == null) {
      return getPower();
    }
    switch (unit.trim().toLowerCase()) {
    case "kw":
      return -enthalpyOfReactions;
    case "mw":
      return -enthalpyOfReactions / 1000.0;
    case "w":
    default:
      return -enthalpyOfReactions * 1000.0;
    }
  }

  /**
   * Calculate the total enthalpy of a mixture: sum_i n_i * enthalpy_i(T).
   *
   * @param componentNames List of component names (order matches n_i)
   * @param n List of moles for each component
   * @param T Temperature in K
   * @param componentMap Map from component name (lowercase) to GibbsComponent
   * @return Total enthalpy (kJ)
   */
  public double calculateMixtureEnthalpy(List<String> componentNames, List<Double> n, double T,
      Map<String, GibbsComponent> componentMap) {
    double totalH = 0.0;
    for (int i = 0; i < componentNames.size(); i++) {
      String compName = componentNames.get(i);
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        logger.warn(
            "Component '" + compName + "' not found in gibbsReactDatabase. Neglecting from enthalpy calculation.");
        continue;
      }
      totalH += n.get(i) * comp.calculateEnthalpy(T, i);
    }
    logger.info("Mixture enthalpy at T=" + T + " K: " + totalH + " kJ");
    return totalH;
  }

  /**
   * Calculate the total Gibbs energy of a mixture: sum_i n_i * gibbs_i(T).
   *
   * @param componentNames List of component names (order matches n_i)
   * @param n List of moles for each component
   * @param T Temperature in K
   * @param componentMap Map from component name (lowercase) to GibbsComponent
   * @return Total Gibbs energy (kJ)
   */
  public double calculateMixtureGibbsEnergy(List<String> componentNames, List<Double> n,
      Map<String, GibbsComponent> componentMap, double T) {
    double totalG = 0.0;
    for (int i = 0; i < componentNames.size(); i++) {
      String compName = componentNames.get(i);
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        logger.warn(
            "Component '" + compName + "' not found in gibbsReactDatabase. Neglecting from Gibbs energy calculation.");
        continue;
      }
      totalG += n.get(i) * comp.calculateGibbsEnergy(T, i);
    }
    logger.info("Mixture Gibbs energy at T=" + T + " K: " + totalG + " kJ");
    return totalG;
  }

  /**
   * Get the last calculated mixture enthalpy (kJ).
   *
   * @return a double
   */
  public double getMixtureEnthalpy() {
    double T = system != null ? system.getTemperature() : REFERENCE_TEMPERATURE;
    return calculateMixtureEnthalpy(processedComponents, inlet_mole, T, componentMap);
  }

  /**
   * Get the last calculated mixture Gibbs energy (kJ).
   *
   * @return a double
   */
  public double getMixtureGibbsEnergy() {
    double T = system != null ? system.getTemperature() : REFERENCE_TEMPERATURE;
    return calculateMixtureGibbsEnergy(processedComponents, inlet_mole, componentMap, T);
  }

  /**
   * Calculate the total standard enthalpy of a mixture: sum_i n_i * enthalpy_i(T).
   *
   * @param componentNames List of component names (order matches n_i)
   * @param n List of moles for each component
   * @param componentMap Map from component name (lowercase) to GibbsComponent
   * @return Total enthalpy (kJ)
   */
  public double calculateMixtureEnthalpyStandard(List<String> componentNames, List<Double> n,
      Map<String, GibbsComponent> componentMap) {
    double totalH = 0.0;
    for (int i = 0; i < componentNames.size(); i++) {
      String compName = componentNames.get(i);
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        logger.warn("Component '" + compName
            + "' not found in gibbsReactDatabase. Neglecting from standard enthalpy calculation.");
        continue;
      }
      totalH += n.get(i) * comp.calculateEnthalpy(REFERENCE_TEMPERATURE, i); // Use reference
      // temperature for
      // standard enthalpy
    }
    return totalH;
  }

  /**
   * Calculate the total standard enthalpy of a mixture: sum_i n_i * enthalpy_i(T).
   *
   * @param componentNames List of component names (order matches n_i)
   * @param n List of moles for each component
   * @param componentMap Map from component name (lowercase) to GibbsComponent
   * @return Total enthalpy (kJ)
   * @param T a double
   */
  public double calculateMixtureEnthalpy(List<String> componentNames, List<Double> n,
      Map<String, GibbsComponent> componentMap, double T) {
    double totalH = 0.0;
    for (int i = 0; i < componentNames.size(); i++) {
      String compName = componentNames.get(i);
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        logger.warn(
            "Component '" + compName + "' not found in gibbsReactDatabase. Neglecting from enthalpy calculation.");
        continue;
      }
      totalH += n.get(i) * comp.calculateEnthalpy(T, i); // Use 298.15K for standard enthalpy
    }
    return totalH;
  }

  /**
   * Reactor energy mode: isothermal (constant temperature) or adiabatic (no heat exchange).
   */
  public enum EnergyMode {
    /** Isothermal mode: temperature remains constant during reaction. */
    ISOTHERMAL,
    /** Adiabatic mode: no heat exchange, temperature changes with reaction enthalpy. */
    ADIABATIC
  }

  // ==================== Constants ====================

  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Reference temperature in Kelvin for thermodynamic calculations (298.15 K = 25°C). */
  private static final double REFERENCE_TEMPERATURE = 298.15;

  /** Universal gas constant in kJ/(mol·K). */
  private static final double R_KJ = 8.314462618e-3;

  /** Minimum mole amount to prevent numerical issues with log(0). */
  private static final double MIN_MOLES = 1e-6;

  /** Norm at which the ordinary Newton solve meets its default convergence requirement. */
  private static final double DEFAULT_CONVERGENCE_TOLERANCE = 1.0e-3;

  /** Positive lower bound on species amounts after a composition update and during final refinement. */
  private static final double MIN_UPDATED_MOLES = 1.0e-15;

  /** Minimum amount in the initial Jacobian, allowing trace products to grow from their initial guesses. */
  private static final double MIN_JACOBIAN_MOLES = 1e-6;

  /** Small threshold for detecting zero element coefficients. */
  private static final double ELEMENT_ZERO_THRESHOLD = 1e-6;

  /**
   * Element molar masses in kg/mol, ordered as O, N, C, H, S, Ar, charge, and Na. The charge entry has zero mass.
   */
  private static final double[] ELEMENT_MOLAR_MASSES = {0.015999, 0.014007, 0.012011, 0.001008, 0.03206, 0.039948, 0.0,
      0.02298976928};

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(GibbsReactor.class);

  /** Mechanical design for reactor vessel sizing and screening cost estimation. */
  private ReactorMechanicalDesign mechanicalDesign;

  // ==================== Configuration Fields ====================

  private EnergyMode energyMode = EnergyMode.ISOTHERMAL;
  /** Maximum temperature-equivalent energy residual for a formation-balanced solve, in K. */
  private static final double ENERGY_TOLERANCE_K = 1.0e-6;
  private volatile boolean useFormationEnthalpyBalance;
  private volatile double adiabaticEnergyResidual = Double.NaN;

  /**
   * Select a fixed inlet enthalpy target for adiabatic operation. The default retains the legacy incremental
   * temperature update. The opt-in calculation uses EOS stream enthalpies with a common ideal-gas formation reference,
   * requires formation data for all selected species and checks the actual flashed outlet. Isothermal operation is
   * unaffected.
   *
   * @param enabled true to close the adiabatic formation-basis balance
   */
  public void setUseFormationEnthalpyBalance(boolean enabled) {
    useFormationEnthalpyBalance = enabled;
  }

  /**
   * Return the last formation-basis outlet minus inlet enthalpy rate after the outlet flash.
   *
   * @return signed residual in W, or NaN if the formation-based adiabatic calculation was not completed
   */
  public double getAdiabaticEnergyResidual() {
    return adiabaticEnergyResidual;
  }

  /**
   * Calculate a Newton temperature correction for a fixed trial composition.
   *
   * @param trial independent homogeneous EOS fluid with the formation reference enabled
   * @param rates reusable trial component flow rates in mol/s, in system order
   * @param target feed enthalpy rate in W before any species are seeded
   * @return signed temperature correction in K
   */
  private double formationTemperatureStep(SystemInterface trial, double[] rates, double target) {
    // The Gibbs vector holds absolute amounts in system order. A phase on the working
    // stream can still carry the previous mole fractions during a Newton step.
    for (int i = 0; i < rates.length; i++) {
      rates[i] = outlet_mole.get(i);
    }
    trial.setMolarFlowRates(rates);
    trial.setTemperature(system.getTemperature());
    trial.init(2);
    // Steady, adiabatic first law without shaft work: H(T,n) - H_feed = 0.
    // At fixed pressure and trial amounts dH/dT = Cp, including EOS departures.
    double heatCapacity = trial.getCp("J/K");
    double correction = (target - trial.getEnthalpy()) / heatCapacity;
    if (!Double.isFinite(heatCapacity) || heatCapacity <= 0.0 || !Double.isFinite(correction)
        || Math.abs(correction) > 1000.0 || system.getTemperature() + correction <= 0.0) {
      throw new IllegalStateException("Invalid adiabatic temperature step. Check the feed and composition damping.");
    }
    return correction;
  }

  /**
   * Set the energy mode of the reactor (isothermal or adiabatic).
   *
   * @param mode EnergyMode.ISOTHERMAL or EnergyMode.ADIABATIC
   */
  public void setEnergyMode(EnergyMode mode) {
    this.energyMode = mode;
  }

  /**
   * Set the energy mode of the reactor using a string (case-insensitive). Accepts "adiabatic" or "isothermal"
   * (case-insensitive).
   *
   * @param mode String representing the energy mode
   * @throws java.lang.IllegalArgumentException if the mode is not recognized
   */
  public void setEnergyMode(String mode) {
    if (mode == null) {
      throw new IllegalArgumentException("Energy mode string cannot be null");
    }
    switch (mode.trim().toLowerCase()) {
    case "adiabatic":
      setEnergyMode(EnergyMode.ADIABATIC);
      break;
    case "isothermal":
      setEnergyMode(EnergyMode.ISOTHERMAL);
      break;
    default:
      throw new IllegalArgumentException("Unknown energy mode: " + mode);
    }
  }

  /**
   * Gets the current energy mode of the reactor.
   *
   * @return the current EnergyMode (ISOTHERMAL or ADIABATIC)
   */
  public EnergyMode getEnergyMode() {
    return energyMode;
  }

  // ==================== Method Selection ====================

  private static final Map<String, String> componentAliases = new HashMap<>();

  static {
    componentAliases.put("ic4", "i-butane");
    componentAliases.put("nc4", "n-butane");
    componentAliases.put("ic5", "i-pentane");
    componentAliases.put("nc5", "n-pentane");
    componentAliases.put("c1", "methane");
    componentAliases.put("c2", "ethane");
    componentAliases.put("c3", "propane");
  }

  private String method = "DirectGibbsMinimization";
  private boolean useAllDatabaseSpecies = false;
  private transient List<GibbsComponent> gibbsDatabase = new ArrayList<>();
  private transient Map<String, GibbsComponent> componentMap = new HashMap<>();

  // Results from the last calculation
  private double[] lambda = new double[8]; // O, N, C, H, S, Ar, Z, Na
  private Map<String, Double> lagrangeContributions = new HashMap<>();
  private String[] elementNames = {"O", "N", "C", "H", "S", "Ar", "Z", "Na"};
  private List<String> processedComponents = new ArrayList<>();
  private Map<String, Double> objectiveFunctionValues = new HashMap<>();
  // Set of inert components (names in lowercase). Inert components are present in the
  // system and contribute to total moles but are excluded from Jacobian and optimization
  // variables.
  private final java.util.Set<String> inertComponents = new java.util.HashSet<>();

  // Set of components (names in lowercase) automatically excluded from the optimization
  // matrix for the current run because at least one of their constituent elements is not
  // available in the feed (zero element mole balance in). Such species cannot physically
  // form, so they are frozen at their feed amount and removed as optimization variables.
  // This set is recomputed on every run() and is not user-controlled.
  private final java.util.Set<String> feedExcludedComponents = new java.util.HashSet<>();

  // Mole balance calculations
  private Map<String, Double> initialMoles = new HashMap<>();
  private Map<String, Double> finalMoles = new HashMap<>();
  private double[] elementMoleBalanceIn = new double[8]; // Total moles of each element in
  private double[] elementMoleBalanceOut = new double[8]; // Total moles of each element out
  private double[] elementMoleBalanceDiff = new double[8]; // Difference (out - in) for each element

  // Mole lists for calculations
  private List<Double> inlet_mole = new ArrayList<>();
  private List<Double> outlet_mole = new ArrayList<>();

  // Precomputed index map for processedComponents
  private Map<String, Integer> processedComponentIndexMap = new HashMap<>();

  // Objective minimization vector
  private double[] objectiveMinimizationVector;
  private List<String> objectiveMinimizationVectorLabels = new ArrayList<>();

  // Jacobian matrix for Newton-Raphson method
  private double[][] jacobianMatrix;
  private double[][] jacobianInverse;
  private List<String> jacobianRowLabels = new ArrayList<>();
  private List<String> jacobianColLabels = new ArrayList<>();

  // Components used as optimization variables (processedComponents minus inert ones)
  private List<String> variableComponents = new ArrayList<>();

  /**
   * Mark a component as inert by name.
   *
   * @param componentName component name as in the thermo system
   */
  public void setComponentAsInert(String componentName) {
    if (componentName != null) {
      inertComponents.add(componentName.toLowerCase());
    }
  }

  /**
   * Mark a component as inert by index in inlet system.
   *
   * @param index component index in inlet system
   */
  public void setComponentAsInert(int index) {
    try {
      String name = getInletStream().getThermoSystem().getComponent(index).getComponentName();
      setComponentAsInert(name);
    } catch (Exception e) {
      // ignore invalid index
    }
  }

  /**
   * Check if a component is inert.
   *
   * @param componentName the name of the component to check
   * @return true if the component is inert, false otherwise
   */
  public boolean isComponentInert(String componentName) {
    return componentName != null && inertComponents.contains(componentName.toLowerCase());
  }

  /**
   * Check whether a component has been automatically excluded from the optimization matrix because one or more of its
   * constituent elements is not available in the feed.
   *
   * <p>
   * A species can only form if every element it contains is present in the feed. When an element has zero total feed
   * availability, the corresponding element mass-balance constraint row is degenerate (its "determinator" is zero) and
   * every species requiring that element is frozen at its feed amount and removed as an optimization variable. This
   * prevents the solver from creating spurious trace amounts of species (for example sulfuric acid when no sulfur is
   * fed).
   * </p>
   *
   * @param componentName the name of the component to check
   * @return true if the component was excluded for the current run, false otherwise
   */
  public boolean isComponentExcludedByFeed(String componentName) {
    return componentName != null && feedExcludedComponents.contains(componentName.toLowerCase());
  }

  /**
   * Determine which components must be excluded from the optimization matrix for the current run because at least one
   * of their constituent elements is not available in the feed.
   *
   * <p>
   * Uses the already-computed inlet element mole balance ({@link #elementMoleBalanceIn}). For each component, if it has
   * a non-zero coefficient for an element whose total feed availability is at or below {@link #ELEMENT_ZERO_THRESHOLD},
   * the component is added to {@link #feedExcludedComponents}. The result is recomputed on every run.
   * </p>
   *
   * @param system the thermodynamic system whose components are checked
   */
  private void determineFeedExcludedComponents(SystemInterface system) {
    feedExcludedComponents.clear();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        continue;
      }
      double[] elements = comp.getElements();
      for (int j = 0; j < elementNames.length; j++) {
        // Net charge can be zero even when charged species can form.
        if ("Z".equals(elementNames[j])) {
          continue;
        }
        if (Math.abs(elements[j]) > ELEMENT_ZERO_THRESHOLD
            && Math.abs(elementMoleBalanceIn[j]) <= ELEMENT_ZERO_THRESHOLD) {
          feedExcludedComponents.add(compName.toLowerCase());
          logger.debug("Excluding component '" + compName + "' from Gibbs matrix: element '" + elementNames[j]
              + "' not available in feed.");
          break;
        }
      }
    }
  }

  // Newton-Raphson iteration control
  private int maxIterations = 5000;

  /** Requested limit on the full Newton step. */
  private double convergenceTolerance = DEFAULT_CONVERGENCE_TOLERANCE;
  private double dampingComposition = 0.05; // Default damping factor for composition updates
  private volatile boolean reconcileCompositionBeforeFugacity = false;
  private int actualIterations = 0;
  private volatile boolean converged = false;
  private double finalConvergenceError = 0.0;
  private int minIterations = 100;
  private boolean useAdaptiveStepSize = false;

  // --- Algorithmic enhancement flags ---

  /**
   * Enable Armijo backtracking line search for guaranteed Gibbs energy decrease.
   *
   * <p>
   * When enabled, the Newton step is scaled by alpha in (0, 1] such that the Armijo sufficient decrease condition is
   * satisfied: G(n + alpha * dn) &lt;= G(n) + c1 * alpha * grad^T * dn. This replaces fixed damping with an adaptive,
   * globally convergent strategy.
   * </p>
   *
   * <p>
   * Reference: Nocedal &amp; Wright, Numerical Optimization (2006), Algorithm 3.1.
   * </p>
   */
  private boolean useArmijoLineSearch = false;

  /**
   * Armijo sufficient decrease parameter c1 in (0, 1). Typical value 1e-4.
   */
  private double armijoC1 = 1e-4;

  /**
   * Backtracking contraction factor rho in (0, 1). Step is multiplied by rho each backtrack.
   */
  private double armijoRho = 0.5;

  /**
   * Maximum number of backtracking steps in Armijo line search.
   */
  private int armijoMaxBacktracks = 20;

  /**
   * Enable Tikhonov regularization for ill-conditioned Jacobians.
   *
   * <p>
   * When the condition number of the Jacobian exceeds {@code regularizationThreshold}, a regularization term tau * I is
   * added to the Hessian block: H_reg = H + tau * I. This prevents divergence near phase boundaries where the Hessian
   * becomes singular.
   * </p>
   *
   * <p>
   * Reference: Tikhonov, A. N. (1963). Dokl. Akad. Nauk SSSR, 151, 501-504.
   * </p>
   */
  private boolean useRegularization = false;

  /**
   * Condition number threshold above which regularization is applied.
   */
  private double regularizationThreshold = 1e10;

  /**
   * Tikhonov regularization parameter tau. Added to Hessian diagonal.
   */
  private double regularizationTau = 1e-6;

  /**
   * Record of condition numbers during iterations for diagnostics.
   */
  private transient List<Double> conditionNumberHistory = new ArrayList<>();

  /**
   * Record of Gibbs energy values during iterations for diagnostics.
   */
  private transient List<Double> gibbsEnergyHistory = new ArrayList<>();

  /**
   * Record of step sizes used during iterations for diagnostics.
   */
  private transient List<Double> stepSizeHistory = new ArrayList<>();

  /**
   * Record of element balance errors during iterations for diagnostics.
   */
  private transient List<Double> elementBalanceErrorHistory = new ArrayList<>();

  /**
   * Column scaling factors from the NASA CEA log-mole transformation applied to the Jacobian. Each entry j stores the
   * factor by which Jacobian column j was multiplied. The Newton step deltaX_scaled must be multiplied by these factors
   * to obtain the true deltaX in mole units.
   */
  private transient double[] columnScaleFactors = null;

  /**
   * Maximum relative change per step in moles, following NASA CEA step limiting (Gordon &amp; McBride, 1994, NASA
   * RP-1311). Prevents overshooting in Newton-Raphson iterations:
   * {@code max |alpha * deltaX[i]| / n_i &lt; MAX_STEP_LIMIT}.
   */
  private static final double MAX_STEP_LIMIT = Math.log(5.0);

  private SystemInterface system;
  private double inletEnthalpy;
  private double outletEnthalpy;
  private double dT = 0.0;
  private int tempUpdateIter = 0;
  double enthalpyOld = 0.0;
  private volatile double enthalpyOfReactions = 0.0;
  private volatile double temperatureChange = 0.0;
  private double deltaNorm = 0.0;

  private double GOLD = 0.0;
  private double G = 0.0;
  private double dG = 0.0;

  /**
   * Sensible stream entropies omit the reaction reference term. Nonadiabatic operation also requires a heat boundary
   * temperature. Propagate an unknown contribution to plant totals.
   *
   * @param unit entropy unit
   * @return NaN until a complete reacting entropy balance is available
   */
  @Override
  public double getEntropyProduction(String unit) {
    return Double.NaN;
  }

  /**
   * A change of chemical composition requires chemical exergies on a common reference basis.
   *
   * @param unit energy unit
   * @param surroundingTemperature dead-state temperature in K
   * @return NaN because physical stream exergy alone is incomplete
   */
  @Override
  public double getExergyChange(String unit, double surroundingTemperature) {
    return Double.NaN;
  }

  /**
   * Constructor for GibbsReactor.
   *
   * @param name Name of GibbsReactor
   */
  public GibbsReactor(String name) {
    super(name);
    loadGibbsDatabase();
    initMechanicalDesign();
  }

  /**
   * Constructor for GibbsReactor.
   *
   * @param name Name of GibbsReactor
   * @param stream Stream to set as inlet Stream. A clone of stream is set as outlet stream.
   */
  public GibbsReactor(String name, StreamInterface stream) {
    super(name, stream);
    loadGibbsDatabase();
    initMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public ReactorMechanicalDesign getMechanicalDesign() {
    initMechanicalDesign();
    return mechanicalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    if (mechanicalDesign == null) {
      mechanicalDesign = new ReactorMechanicalDesign(this);
    }
  }

  /**
   * Inner class representing a component in the Gibbs reaction database.
   *
   * <p>
   * Each GibbsComponent stores thermodynamic properties needed for Gibbs energy calculations:
   * </p>
   * <ul>
   * <li>Elemental composition (O, N, C, H, S, Ar, Z, Na)</li>
   * <li>Heat capacity polynomial coefficients (A, B, C, D)</li>
   * <li>Standard formation properties at 298.15 K (ΔHf°, ΔGf°, ΔSf°)</li>
   * <li>Optional polynomial coefficients for direct Gibbs/enthalpy calculations</li>
   * </ul>
   */
  public class GibbsComponent {
    private String molecule;
    private double[] elements = new double[8]; // O, N, C, H, S, Ar, Z, Na
    private double[] heatCapacityCoeffs = new double[4]; // A, B, C, D
    private double deltaHf298; // Enthalpy of formation at 298K
    private double deltaGf298; // Gibbs energy of formation at 298K
    private double deltaSf298; // Entropy of formation at 298K
    // Extra coefficients for advanced Gibbs calculations
    private double coeffAg;
    private double coeffBg;
    private double coeffCg;
    private double coeffDg;
    private double coeffEg;
    private double coeffFg;
    private double coeffAh;
    private double coeffBh;
    private double coeffCh;
    private double coeffDh;
    private double coeffEh;
    private double coeffGh;

    /**
     * Constructs a GibbsComponent.
     *
     * @param molecule the molecule name
     * @param elements array of element counts
     * @param heatCapacityCoeffs array of heat capacity coefficients
     * @param deltaHf298 standard enthalpy of formation at 298 K
     * @param deltaGf298 standard Gibbs energy of formation at 298 K
     * @param deltaSf298 standard entropy at 298 K
     * @param coeffAg coefficient Ag for Gibbs calculations
     * @param coeffBg coefficient Bg for Gibbs calculations
     * @param coeffCg coefficient Cg for Gibbs calculations
     * @param coeffDg coefficient Dg for Gibbs calculations
     * @param coeffEg coefficient Eg for Gibbs calculations
     * @param coeffFg coefficient Fg for Gibbs calculations
     * @param coeffAh coefficient Ah for Gibbs calculations
     * @param coeffBh coefficient Bh for Gibbs calculations
     * @param coeffCh coefficient Ch for Gibbs calculations
     * @param coeffDh coefficient Dh for Gibbs calculations
     * @param coeffEh coefficient Eh for Gibbs calculations
     * @param coeffGh coefficient Gh for Gibbs calculations
     */
    public GibbsComponent(String molecule, double[] elements, double[] heatCapacityCoeffs, double deltaHf298,
        double deltaGf298, double deltaSf298, double coeffAg, double coeffBg, double coeffCg, double coeffDg,
        double coeffEg, double coeffFg, double coeffAh, double coeffBh, double coeffCh, double coeffDh, double coeffEh,
        double coeffGh) {
      this.molecule = molecule;
      this.elements = java.util.Arrays.copyOf(elements, elementNames.length);
      this.heatCapacityCoeffs = heatCapacityCoeffs.clone();
      this.deltaHf298 = deltaHf298;
      this.deltaGf298 = deltaGf298;
      this.deltaSf298 = deltaSf298;
      // Extra coefficients for advanced Gibbs calculations
      this.coeffAg = coeffAg;
      this.coeffBg = coeffBg;
      this.coeffCg = coeffCg;
      this.coeffDg = coeffDg;
      this.coeffEg = coeffEg;
      this.coeffFg = coeffFg;
      this.coeffAh = coeffAh;
      this.coeffBh = coeffBh;
      this.coeffCh = coeffCh;
      this.coeffDh = coeffDh;
      this.coeffEh = coeffEh;
      this.coeffGh = coeffGh;
    }

    /**
     * Get the entropy of formation at 298K (deltaSf298) in J/(mol·K).
     *
     * @return Entropy of formation at 298K
     */
    public double getDeltaSf298() {
      return deltaSf298;
    }

    public String getMolecule() {
      return molecule;
    }

    public double[] getElements() {
      return elements.clone();
    }

    /**
     * Returns legacy Cp coefficients stored in the Gibbs CSV. The fallback calculation uses the thermodynamic component
     * database through calculateCorrectedHeatCapacityCoeffs.
     *
     * @return the four stored coefficients; these do not select the fallback Cp model
     */
    public double[] getHeatCapacityCoeffs() {
      return heatCapacityCoeffs.clone();
    }

    public double getDeltaHf298() {
      return deltaHf298;
    }

    public double getDeltaGf298() {
      return deltaGf298;
    }

    /**
     * Calculates Gibbs energy for a component.
     *
     * @param temperature temperature in K
     * @param compNumber component index
     * @return Gibbs energy
     */
    public double calculateGibbsEnergy(double temperature, int compNumber) {
      double T = temperature;
      // If any Gibbs coefficients are not NaN, use polynomial formula
      if (!Double.isNaN(coeffAg) || !Double.isNaN(coeffBg) || !Double.isNaN(coeffCg) || !Double.isNaN(coeffDg)
          || !Double.isNaN(coeffEg) || !Double.isNaN(coeffFg)) {
        double gibbsPoly = (Double.isNaN(coeffAg) ? 0.0 : coeffAg) * Math.pow(T, 5)
            + (Double.isNaN(coeffBg) ? 0.0 : coeffBg) * Math.pow(T, 4)
            + (Double.isNaN(coeffCg) ? 0.0 : coeffCg) * Math.pow(T, 3)
            + (Double.isNaN(coeffDg) ? 0.0 : coeffDg) * Math.pow(T, 2) + (Double.isNaN(coeffEg) ? 0.0 : coeffEg) * T
            + (Double.isNaN(coeffFg) ? 0.0 : coeffFg);
        return gibbsPoly;
      }
      // Otherwise, use standard calculation with I and J functions
      // ΔG°f/RT = ΔG°f/RTR + (1/R)[J/T - ΔA×ln(T) - ΔB/2×T - ΔC/6×T² - ΔD/12×T³]
      double R = 8.314462618e-3; // kJ/(mol·K)

      // Reference term: ΔG°f/RTR
      double deltaGf_RT_ref = deltaGf298 / (R * REFERENCE_TEMPERATURE);

      // Calculate I at current temperature and reference temperature
      double I = calculateI(compNumber); // I calculated with current temperature coefficients
      double J = calculateJ(compNumber);

      // Get corrected coefficients for current temperature calculation
      double[] correctedCoeffs = calculateCorrectedHeatCapacityCoeffs(compNumber);
      double dA = correctedCoeffs[0];
      double dB = correctedCoeffs[1];
      double dC = correctedCoeffs[2];
      double dD = correctedCoeffs[3];

      double deltaGf_RT = deltaGf_RT_ref + I + (1 / R) * (J / T
          + (-dA * Math.log(T) - dB / 2.0 * T - dC / 6.0 * Math.pow(T, 2) - dD / 12.0 * Math.pow(T, 3)) / 1000);
      double deltaGf = deltaGf_RT * R * T;

      return deltaGf;
    }

    /**
     * Calculate corrected heat capacity coefficients dA, dB, dC, dD by subtracting elemental contributions. dA = A -
     * nO*AO - nN*AN - nC*AC - nH*AH - nS*AS
     *
     * @param compNumber component index
     * @return array of corrected coefficients [dA, dB, dC, dD]
     */
    public double[] calculateCorrectedHeatCapacityCoeffs(int compNumber) {
      // Calculate corrected heat capacity coefficients using separate function
      double A = system.getComponent(compNumber).getCpA();
      double B = system.getComponent(compNumber).getCpB();
      double C = system.getComponent(compNumber).getCpC();
      double D = system.getComponent(compNumber).getCpD();

      // Element heat capacity coefficients [A, B, C, D]
      double[] cpO = {12.73, 7.60E-03, -3.58E-06, 6.56E-10};
      double[] cpN = {14.4415, -7.85E-04, 4.04E-06, -1.44E-09};
      double[] cpC = {8.43, 0.00E+00, 0.00E+00, 0.00E+00};
      double[] cpH = {14.544, -9.60E-04, 2.00E-06, -4.35E-10};
      double[] cpS = {17.815, 0.001, 0.000, 0.000};

      // Calculate dA, dB, dC, dD by subtracting elemental contributions
      // dA = A - nO*AO - nN*AN - nC*AC - nH*AH - nS*AS
      double dA = A - (elements[0] * cpO[0]) - (elements[1] * cpN[0]) - (elements[2] * cpC[0]) - (elements[3] * cpH[0])
          - (elements[4] * cpS[0]);

      double dB = B - (elements[0] * cpO[1]) - (elements[1] * cpN[1]) - (elements[2] * cpC[1]) - (elements[3] * cpH[1])
          - (elements[4] * cpS[1]);

      double dC = C - (elements[0] * cpO[2]) - (elements[1] * cpN[2]) - (elements[2] * cpC[2]) - (elements[3] * cpH[2])
          - (elements[4] * cpS[2]);

      double dD = D - (elements[0] * cpO[3]) - (elements[1] * cpN[3]) - (elements[2] * cpC[3]) - (elements[3] * cpH[3])
          - (elements[4] * cpS[3]);

      return new double[] {dA, dB, dC, dD};
    }

    /**
     * Calculate the corrected formation enthalpy term J. J = ΔH°f - ΔA*TR - ΔB/2*TR² - ΔC/3*TR³ - ΔD/4*TR⁴ where TR is
     * the reference temperature and ΔA, ΔB, ΔC, ΔD are corrected heat capacity coefficients. The integrated heat
     * capacity terms are converted from J/mol to kJ/mol.
     *
     * @param compNumber component index
     * @return corrected formation enthalpy term J
     */
    public double calculateJ(int compNumber) {
      // Get corrected heat capacity coefficients
      double[] correctedCoeffs = calculateCorrectedHeatCapacityCoeffs(compNumber);
      double dA = correctedCoeffs[0];
      double dB = correctedCoeffs[1];
      double dC = correctedCoeffs[2];
      double dD = correctedCoeffs[3];

      // Calculate J = ΔH°f - ΔA*TR - ΔB/2*TR² - ΔC/3*TR³ - ΔD/4*TR⁴
      double J = deltaHf298 - (dA * REFERENCE_TEMPERATURE + dB / 2.0 * Math.pow(REFERENCE_TEMPERATURE, 2)
          + dC / 3.0 * Math.pow(REFERENCE_TEMPERATURE, 3) + dD / 4.0 * Math.pow(REFERENCE_TEMPERATURE, 4)) / 1000;

      return J;
    }

    /**
     * Calculate the I term for thermodynamic calculations. I = (1/R) × [-J/TR + ΔA×ln(TR) + ΔB/2×TR + ΔC/6×TR² +
     * ΔD/12×TR³] where R is the gas constant, TR is the reference temperature, and J is the corrected formation
     * enthalpy term.
     *
     * @param compNumber component index
     * @return the I term
     */
    public double calculateI(int compNumber) {
      // Gas constant in kJ/(mol·K)
      double R = 8.314462618e-3;

      // Get corrected heat capacity coefficients
      double[] correctedCoeffs = calculateCorrectedHeatCapacityCoeffs(compNumber);
      double dA = correctedCoeffs[0];
      double dB = correctedCoeffs[1];
      double dC = correctedCoeffs[2];
      double dD = correctedCoeffs[3];

      // Calculate J term
      double J = calculateJ(compNumber);

      // Calculate I = (1/R) × [-J/TR + ΔA×ln(TR) + ΔB/2×TR + ΔC/6×TR² + ΔD/12×TR³]
      double I = (1.0 / R)
          * (-(J / REFERENCE_TEMPERATURE) + (dA * Math.log(REFERENCE_TEMPERATURE) + dB / 2.0 * REFERENCE_TEMPERATURE
              + dC / 6.0 * Math.pow(REFERENCE_TEMPERATURE, 2) + dD / 12.0 * Math.pow(REFERENCE_TEMPERATURE, 3)) / 1000);

      return I;
    }

    /**
     * Calculates enthalpy for a component.
     *
     * @param temperature temperature in K
     * @param compNumber component index
     * @return enthalpy
     */
    public double calculateEnthalpy(double temperature, int compNumber) {
      double T = temperature;
      // If any enthalpy coefficients are not NaN, use polynomial formula
      if (!Double.isNaN(coeffAh) || !Double.isNaN(coeffBh) || !Double.isNaN(coeffCh) || !Double.isNaN(coeffDh)
          || !Double.isNaN(coeffEh) || !Double.isNaN(coeffGh)) {
        double enthalpyPoly = (Double.isNaN(coeffAh) ? 0.0 : coeffAh) * Math.pow(T, 5)
            + (Double.isNaN(coeffBh) ? 0.0 : coeffBh) * Math.pow(T, 4)
            + (Double.isNaN(coeffCh) ? 0.0 : coeffCh) * Math.pow(T, 3)
            + (Double.isNaN(coeffDh) ? 0.0 : coeffDh) * Math.pow(T, 2)
            + (Double.isNaN(coeffEh) ? 0.0 : coeffEh) * Math.pow(T, 1) + (Double.isNaN(coeffGh) ? 0.0 : coeffGh);
        return enthalpyPoly;
      }
      // Otherwise, use standard calculation

      // Calculate enthalpy using corrected heat capacity coefficients
      // ΔH = ΔHf + ΔA(T - T0) + ΔB/2(T² - T0²) + ΔC/3(T³ - T0³) + ΔD/4(T⁴ - T0⁴)
      double[] correctedCoeffs = calculateCorrectedHeatCapacityCoeffs(compNumber);
      double dA = correctedCoeffs[0];
      double dB = correctedCoeffs[1];
      double dC = correctedCoeffs[2];
      double dD = correctedCoeffs[3];

      double deltaH = deltaHf298
          + (dA * (T - REFERENCE_TEMPERATURE) + dB / 2.0 * (Math.pow(T, 2) - Math.pow(REFERENCE_TEMPERATURE, 2))
              + dC / 3.0 * (Math.pow(T, 3) - Math.pow(REFERENCE_TEMPERATURE, 3))
              + dD / 4.0 * (Math.pow(T, 4) - Math.pow(REFERENCE_TEMPERATURE, 4))) / 1000;

      return deltaH;
    }

    /**
     * Calculates entropy for a component.
     *
     * @param temperature temperature in K
     * @param compNumber component index
     * @return entropy in kJ/(mol·K)
     */
    public double calculateEntropy(double temperature, int compNumber) {
      // Fallback to manual calculation if NeqSim method fails
      double T = temperature;

      // Calculate heat capacity
      double Cp = calculateHeatCapacity(T, compNumber);

      // S(T) = Sref + Cp*ln(T/Tref)
      return (deltaSf298 + Cp * Math.log(T / REFERENCE_TEMPERATURE)) / 1000;
    }

    /**
     * Calculates heat capacity for a component.
     *
     * @param temperature temperature in K
     * @param compNumber component index
     * @return heat capacity in J/(mol·K)
     */
    public double calculateHeatCapacity(double temperature, int compNumber) {
      // Get heat capacity from NeqSim's component
      double cp0 = system.getComponent(compNumber).getCp0(temperature);

      return cp0; // NeqSim returns Cp0 in J/(mol·K)
    }
  }

  /**
   * Load the Gibbs reaction database from resources.
   */
  private void loadGibbsDatabase() {
    try {
      // Load main Gibbs database
      InputStream inputStream = getClass().getResourceAsStream("/data/GibbsReactDatabase/GibbsReactDatabase.csv");
      if (inputStream == null) {
        inputStream = getClass().getResourceAsStream("/neqsim/data/GibbsReactDatabase/GibbsReactDatabase.csv");
      }
      if (inputStream == null) {
        inputStream = getClass().getResourceAsStream("/neqsim/data/GibbsReactDatabase.csv");
      }
      if (inputStream == null) {
        logger.warn("Could not find GibbsReactDatabase.csv in resources");
        return;
      }

      // Load extra coefficients from DatabaseGibbsFreeEnergyCoeff.csv
      Map<String, double[]> extraCoeffMap = new HashMap<>();
      try {
        InputStream coeffStream = getClass()
            .getResourceAsStream("/data/GibbsReactDatabase/DatabaseGibbsFreeEnergyCoeff.csv");
        if (coeffStream != null) {
          Scanner coeffScanner = new Scanner(coeffStream);
          if (coeffScanner.hasNextLine()) {
            coeffScanner.nextLine(); // skip header
          }
          while (coeffScanner.hasNextLine()) {
            String line = coeffScanner.nextLine().trim();
            if (line.isEmpty() || line.startsWith("#")) {
              continue;
            }
            String[] parts = line.split(";");
            if (parts.length == 13) {
              String compName = parts[0].trim().toLowerCase();
              double[] coeffs = new double[12];
              // Initialize all coefficients with NaN
              for (int j = 0; j < 12; j++) {
                coeffs[j] = Double.NaN;
              }
              for (int i = 0; i < 12; i++) {
                coeffs[i] = Double.parseDouble(parts[i + 1].replace(",", "."));
              }
              extraCoeffMap.put(compName, coeffs);
            }
          }
          coeffScanner.close();
        }
      } catch (Exception e) {
        logger.warn("Could not load extra Gibbs coefficients: " + e.getMessage());
      }

      Scanner scanner = new Scanner(inputStream);
      String[] header = scanner.nextLine().split(";");
      int[] elementColumns = new int[elementNames.length];
      for (int i = 0; i < elementNames.length; i++) {
        elementColumns[i] = -1;
        for (int column = 1; column <= 8; column++) {
          if (elementNames[i].equals(header[column].trim())) {
            elementColumns[i] = column;
            break;
          }
        }
        if (elementColumns[i] < 0) {
          scanner.close();
          throw new IllegalArgumentException("Missing Gibbs element column: " + elementNames[i]);
        }
      }
      while (scanner.hasNextLine()) {
        String line = scanner.nextLine().trim();
        if (line.isEmpty() || line.startsWith("#")) {
          continue;
        }
        String[] parts = line.split(";");
        // Handle actual format: molecule + 8 elements + 4 Cp + 3 thermo = 16 columns
        if (parts.length >= 16) {
          try {
            final String molecule = parts[0].trim();
            double[] elements = new double[elementNames.length];
            for (int i = 0; i < elementNames.length; i++) {
              elements[i] = Double.parseDouble(parts[elementColumns[i]].trim().replace(",", "."));
            }
            double[] heatCapCoeffs = new double[4];
            int heatCapStartIndex = 9; // after 8 elements
            for (int i = 0; i < 4; i++) {
              heatCapCoeffs[i] = Double.parseDouble(parts[i + heatCapStartIndex].trim().replace(",", "."));
            }
            int thermoStartIndex = heatCapStartIndex + 4; // 13
            String deltaHf298Str = parts[thermoStartIndex].trim().replace(",", ".");
            String deltaGf298Str = parts[thermoStartIndex + 1].trim().replace(",", ".");
            String deltaSf298Str = parts[thermoStartIndex + 2].trim().replace(",", ".");
            double deltaHf298 = Double.parseDouble(deltaHf298Str);
            double deltaGf298 = Double.parseDouble(deltaGf298Str);
            double deltaSf298 = Double.parseDouble(deltaSf298Str);
            // Get extra coefficients if available, default to NaN array if not
            // found
            double[] defaultCoeffs = new double[12];
            for (int k = 0; k < 12; k++) {
              defaultCoeffs[k] = Double.NaN;
            }
            double[] coeffs = extraCoeffMap.getOrDefault(molecule.toLowerCase(), defaultCoeffs);
            GibbsComponent component = new GibbsComponent(molecule, elements, heatCapCoeffs, deltaHf298, deltaGf298,
                deltaSf298, coeffs.length > 0 ? coeffs[0] : Double.NaN, coeffs.length > 1 ? coeffs[1] : Double.NaN,
                coeffs.length > 2 ? coeffs[2] : Double.NaN, coeffs.length > 3 ? coeffs[3] : Double.NaN,
                coeffs.length > 4 ? coeffs[4] : Double.NaN, coeffs.length > 5 ? coeffs[5] : Double.NaN,
                coeffs.length > 6 ? coeffs[6] : Double.NaN, coeffs.length > 7 ? coeffs[7] : Double.NaN,
                coeffs.length > 8 ? coeffs[8] : Double.NaN, coeffs.length > 9 ? coeffs[9] : Double.NaN,
                coeffs.length > 10 ? coeffs[10] : Double.NaN, coeffs.length > 11 ? coeffs[11] : Double.NaN);
            gibbsDatabase.add(component);
            componentMap.put(molecule.toLowerCase(), component);
            componentMap.put(molecule.trim().toLowerCase(), component);
            logger.debug("Loaded component: " + molecule);
          } catch (NumberFormatException e) {
            logger.warn("Error parsing line: " + line + " - " + e.getMessage());
          }
        }
      }
      scanner.close();

      // Add aliases to componentMap
      for (Map.Entry<String, String> entry : componentAliases.entrySet()) {
        String alias = entry.getKey();
        String target = entry.getValue();
        if (componentMap.containsKey(target)) {
          componentMap.put(alias, componentMap.get(target));
        }
      }

      logger.info("Loaded " + gibbsDatabase.size() + " components from Gibbs database");
    } catch (Exception e) {
      logger.error("Error loading Gibbs database: " + e.getMessage());
    }
  }

  /**
   * Set whether to use all database species or only species in the system.
   *
   * @param useAllDatabaseSpecies true to use all database species, false to use only system species
   */
  public void setUseAllDatabaseSpecies(boolean useAllDatabaseSpecies) {
    this.useAllDatabaseSpecies = useAllDatabaseSpecies;
  }

  /**
   * Get whether using all database species or only species in the system.
   *
   * @return true if using all database species, false if using only system species
   */
  public boolean getUseAllDatabaseSpecies() {
    return useAllDatabaseSpecies;
  }

  /**
   * Get the method used for Gibbs minimization.
   *
   * @return The method name
   */
  public String getMethod() {
    return method;
  }

  /**
   * Set the method used for Gibbs minimization.
   *
   * @param method The method name
   */
  public void setMethod(String method) {
    this.method = method;
  }

  /**
   * Get the Lagrange contributions (legacy method).
   *
   * @return Map of Lagrange contributions
   */
  public Map<String, Double> getLagrangeContributions() {
    return new HashMap<>(lagrangeContributions);
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    converged = false;
    adiabaticEnergyResidual = Double.NaN;
    enthalpyOfReactions = useFormationEnthalpyBalance && energyMode == EnergyMode.ADIABATIC ? Double.NaN : 0.0;
    // Ensure thread-local is initialized (handles deserialization case)
    ensureTempFugacitySystemInitialized();
    // Clear thread-local temp system to avoid cross-test contamination
    tempFugacitySystem.remove();
    system = getInletStream().getThermoSystem().clone();

    // The homogeneous reaction calculation uses the complete feed inventory.
    // Consolidate all feed phases in the cloned working phase before seeding species.
    double[] feedComposition = new double[system.getNumberOfComponents()];
    for (int i = 0; i < feedComposition.length; i++) {
      feedComposition[i] = system.getComponent(i).getNumberOfmoles() / system.getTotalNumberOfMoles();
    }
    system.setNumberOfPhases(1);
    system.setBeta(1.0);
    system.setMolarComposition(feedComposition);
    system.init(1);
    getOutletStream().setThermoSystem(system);

    // Store initial moles for each component
    initialMoles.clear();
    inlet_mole.clear();
    outlet_mole.clear();

    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();
      double moles = system.getComponent(i).getNumberOfmoles();
      initialMoles.put(compName, moles);
      inlet_mole.add(moles);
    }

    // Calculate initial element mole balance
    calculateElementMoleBalance(system, elementMoleBalanceIn, inlet_mole);

    // Prepare candidate species before minimizing Gibbs energy.
    if (useAllDatabaseSpecies) {
      // Add all database species to system
      for (GibbsComponent component : gibbsDatabase) {
        try {
          if (!system.hasComponent(component.getMolecule())) {
            system.addComponent(component.getMolecule(), 0.0);
            inlet_mole.add(0.0);
          }
        } catch (Exception e) {
          logger.debug("Could not add component " + component.getMolecule() + ": " + e.getMessage());
        }
      }
    }

    // Exclude unavailable atoms after expanding the candidate set, without adding feed inventory.
    determineFeedExcludedComponents(system);

    // Seed candidate species with a positive initial guess.
    seedMinimumComponentMoles(system);

    // Enforce minimum concentrations
    enforceMinimumConcentrations(system);

    // Store final moles for each component
    finalMoles.clear();
    processedComponents.clear();
    outlet_mole.clear(); // Clear and repopulate with actual final values

    processedComponentIndexMap.clear();
    variableComponents.clear();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();
      double moles = system.getComponent(i).getNumberOfmoles();
      finalMoles.put(compName, moles);
      processedComponents.add(compName);
      processedComponentIndexMap.put(compName, i);

      boolean excludedByFeed = feedExcludedComponents.contains(compName.toLowerCase());

      // Update outlet_mole with actual final values. Feed-excluded species keep their feed
      // amount exactly (no minimum-concentration floor) so they are not reported as trace noise.
      double outletMoles = excludedByFeed || isComponentInert(compName) ? moles : Math.max(moles, 1E-6);
      outlet_mole.add(outletMoles);

      // Only add to variableComponents if not inert and not excluded because of a missing element
      if (!inertComponents.contains(compName.toLowerCase()) && !excludedByFeed) {
        variableComponents.add(compName);
      }
    }

    // Calculate final element mole balance
    calculateElementMoleBalance(system, elementMoleBalanceOut, outlet_mole);

    // Calculate difference (outlet - inlet)
    for (int i = 0; i < elementNames.length; i++) {
      elementMoleBalanceDiff[i] = elementMoleBalanceOut[i] - elementMoleBalanceIn[i];
    }

    // Debug logging for element balance
    logger.debug("=== Element Balance (mol/sec) ===");
    for (int i = 0; i < elementNames.length; i++) {
      logger.debug(String.format("%s: IN=%.6e, OUT=%.6e, DIFF=%.6e", elementNames[i], elementMoleBalanceIn[i],
          elementMoleBalanceOut[i], elementMoleBalanceDiff[i]));
    }

    // Calculate objective function values
    if (reconcileCompositionBeforeFugacity) {
      system.init_x_y();
      system.init(1);
    }
    calculateObjectiveFunctionValues(system);

    boolean solved = solveGibbsEquilibrium();

    // A TP flash can make a previously inactive phase the first phase. Share the accepted bulk
    // inventory before Stream.run clones it, then audit what downstream equipment actually sees.
    system.init_x_y();
    synchronizeOutletSlots();
    double[] accepted = new double[system.getNumberOfComponents()];
    for (int i = 0; i < accepted.length; i++) {
      accepted[i] = system.getComponent(i).getNumberOfmoles();
    }
    getOutletStream().run(id);
    boolean inventoryClosed = checkPublishedInventory(accepted);
    solved = solved && inventoryClosed;
    converged = solved;

    if (energyMode == EnergyMode.ISOTHERMAL) {
      // Steady flow without shaft work: Q_in = H_out - H_in. Both streams need the same
      // formation reference, including the sensible and residual contributions from their EOS.
      // NeqSim streams carry mol/s, so getEnthalpy() is J/s and the stored difference is kW.
      enthalpyOfReactions = solved
          ? (formationEnthalpy(getOutletStream().getThermoSystem())
              - formationEnthalpy(getInletStream().getThermoSystem())) / 1000.0
          : Double.NaN;
    } else if (useFormationEnthalpyBalance && solved) {
      // Phase redistribution in the outlet flash can change the homogeneous solution's enthalpy.
      // Refuse convergence when the published streams no longer close the same balance.
      SystemInterface outlet = getOutletStream().getThermoSystem();
      adiabaticEnergyResidual = formationEnthalpy(outlet) - formationEnthalpy(getInletStream().getThermoSystem());
      double cp = outlet.getCp("J/K");
      converged = Double.isFinite(cp) && cp > 0.0 && Double.isFinite(adiabaticEnergyResidual)
          && Math.abs(adiabaticEnergyResidual) <= cp * ENERGY_TOLERANCE_K;
      if (converged) {
        enthalpyOfReactions = 0.0;
      }
    }

    // Mass balance check at the end
    if (!getMassBalanceConverged()) {
      logger.debug(
          "GibbsReactor stream mass error {}%, element-derived mass error {}%. Check species molar masses "
              + "and individual element balances before changing damping.",
          getMassBalanceError(), getElementMassBalanceError());
    }
  }

  /**
   * Copy overall amounts and fractions from the homogeneous reactor to inactive phase slots. The legacy solver updates
   * phase zero incrementally, so an unused slot may retain a trial inventory many times larger than the accepted
   * solution. Phase splits belong to the outlet flash.
   */
  private void synchronizeOutletSlots() {
    neqsim.thermo.phase.PhaseInterface active = system.getPhase(0);
    for (neqsim.thermo.phase.PhaseInterface phase : system.getPhases()) {
      if (phase == null || phase == active) {
        continue;
      }
      for (int i = 0; i < system.getNumberOfComponents(); i++) {
        phase.getComponent(i).setNumberOfmoles(active.getComponent(i).getNumberOfmoles());
        phase.getComponent(i).setz(active.getComponent(i).getz());
      }
    }
  }

  /**
   * Recompute diagnostics from the flashed outlet. A small Newton step alone cannot certify conservation, and an inert
   * has no independent row in the Newton system.
   *
   * @param accepted component amounts in mol/s before the outlet flash
   * @return true if the TP flash preserved each amount and inerts retained their feed rates
   */
  private boolean checkPublishedInventory(double[] accepted) {
    SystemInterface outlet = getOutletStream().getThermoSystem();
    List<Double> published = new ArrayList<>(outlet.getNumberOfComponents());
    boolean balanced = outlet.getNumberOfComponents() == accepted.length;
    for (int i = 0; i < outlet.getNumberOfComponents(); i++) {
      String name = outlet.getComponent(i).getComponentName();
      double amount = outlet.getComponent(i).getNumberOfmoles();
      published.add(amount);
      Integer index = processedComponentIndexMap.get(name);
      if (index == null) {
        balanced = false;
        continue;
      }
      double expected = isComponentInert(name) ? initialMoles.getOrDefault(name, 0.0) : accepted[index];
      // A nonreactive phase redistribution conserves each species, even if two elemental errors
      // would cancel in the combined mass. Allow roundoff in the inventory reconstruction.
      balanced &= Double.isFinite(amount) && Math.abs(amount - expected) <= 1e-12 + 1e-9 * expected;
    }
    calculateElementMoleBalance(outlet, elementMoleBalanceOut, published);
    for (int i = 0; i < elementNames.length; i++) {
      elementMoleBalanceDiff[i] = elementMoleBalanceOut[i] - elementMoleBalanceIn[i];
    }
    return balanced;
  }

  /**
   * Compute stream enthalpy on a formation basis without modifying the connected stream or double counting the
   * reference term if the caller already enabled it.
   *
   * @param streamFluid feed or final outlet fluid
   * @return enthalpy rate in W, or NaN when the model cannot supply formation enthalpies
   */
  private double formationEnthalpy(SystemInterface streamFluid) {
    SystemInterface reference = streamFluid.clone();
    try {
      reference.setUseIdealGasEnthalpyOfFormation(true);
    } catch (IllegalStateException unavailable) {
      logger.warn("Cannot report Gibbs reactor heat duty: {}", unavailable.getMessage());
      return Double.NaN;
    }
    reference.init(2);
    return reference.getEnthalpy();
  }

  /**
   * Seed eligible component amounts for the later Gibbs equilibrium solve.
   *
   * @param system The thermodynamic system
   */
  private void seedMinimumComponentMoles(SystemInterface system) {
    // Create initial guess for moles
    final Map<String, Double> initialGuess = new HashMap<>();
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();
      initialGuess.put(compName, system.getComponent(i).getNumberOfMolesInPhase());
    }

    // Check if component is in system
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();

      // Do not seed a minimum amount for species that cannot form (a required element is absent
      // from the feed). They must stay at their feed amount.
      if (isComponentInert(compName) || feedExcludedComponents.contains(compName.toLowerCase())) {
        continue;
      }

      if (initialGuess.containsKey(compName)) {
        double currentMoles = system.getComponent(i).getNumberOfMolesInPhase();
        if (currentMoles < 1E-6) {
          system.addComponent(i, 1E-6 - currentMoles, 0);
        }
      }
    }

    logger.debug("Seeded eligible Gibbs species before equilibrium minimization");
  }

  /**
   * Calculate element mole balance for a system.
   *
   * @param system The thermodynamic system
   * @param elementBalance Array to store the element balance
   * @param inventory amounts in system component order, in mol/s
   */
  private void calculateElementMoleBalance(SystemInterface system, double[] elementBalance, List<Double> inventory) {
    // Reset balance
    for (int i = 0; i < elementBalance.length; i++) {
      elementBalance[i] = 0.0;
    }

    // Process each component using appropriate mole list
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();

      double moles = inventory.get(i);

      // Get element composition from database
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        logger.debug("WARNING: Component '" + compName
            + "' not found in gibbsReactDatabase. Skipping element balance for this component.");
        continue;
      }
      double[] elements = comp.getElements();
      logger.debug("Component " + compName + " elements: O=" + elements[0] + ", N=" + elements[1] + ", C=" + elements[2]
          + ", H=" + elements[3] + ", S=" + elements[4] + ", Ar=" + elements[5] + ", Z=" + elements[6] + ", Na="
          + elements[7]);
      for (int j = 0; j < elementNames.length; j++) {
        elementBalance[j] += elements[j] * moles;
      }
    }
  }

  /**
   * Calculate objective function values for each component.
   *
   * @param system The thermodynamic system
   */
  private void calculateObjectiveFunctionValues(SystemInterface system) {
    objectiveFunctionValues.clear();

    double T = system.getTemperature();
    double RT = R_KJ * T;

    // Calculate total moles from outlet_mole list
    double totalMoles = 0.0;
    for (Double moles : outlet_mole) {
      totalMoles += moles;
    }

    // Calculate for each component
    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();

      // Use outlet_mole for formulas
      double moles = (i < outlet_mole.size()) ? outlet_mole.get(i) : MIN_MOLES;

      // Get Gibbs component
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        // System.err.println("WARNING: Component '" + compName
        // + "' not found in gibbsReactDatabase. Skipping objective function value for this
        // component.");
        continue;
      }
      // Calculate Gibbs energy of formation
      double Gf0 = comp.calculateGibbsEnergy(T, i);

      // Use the same thermodynamic state as the objective temperature and pressure.
      double[] phi = getFugacityCoefficient(system, 0);

      // Calculate mole fraction
      double yi = moles / totalMoles;

      // Calculate Lagrange multiplier contribution
      double lagrangeSum = 0.0;
      double[] elements = comp.getElements();
      for (int j = 0; j < lambda.length; j++) {
        lagrangeSum += lambda[j] * elements[j];
      }

      // Calculate objective function: F = Gf0 + RT*ln(phi) + RT*ln(yi) + RT*ln(P/Pref) -
      // lagrangeSum
      double F = Gf0 + RT * Math.log(phi[i]) + RT * Math.log(yi) + RT * Math.log(system.getPressure("bara") / 1.0)
          - lagrangeSum;
      objectiveFunctionValues.put(compName, F);
    }
  }

  /**
   * Set a Lagrange multiplier value.
   *
   * @param index The element index (0=O, 1=N, 2=C, 3=H, 4=S, 5=Ar, 6=Z, 7=Na)
   * @param value The Lagrange multiplier value
   */
  public void setLagrangeMultiplier(int index, double value) {
    if (index >= 0 && index < lambda.length) {
      lambda[index] = value;
    }
  }

  /**
   * Get the Lagrange multiplier values.
   *
   * @return Array of Lagrange multiplier values [O, N, C, H, S, Ar]
   */
  public double[] getLagrangianMultipliers() {
    return lambda.clone();
  }

  /**
   * Get the element names.
   *
   * @return Array of element names
   */
  public String[] getElementNames() {
    return elementNames.clone();
  }

  /**
   * Get the Lagrange multiplier contributions for each component.
   *
   * @return Map with component names and their Lagrange multiplier contributions
   */
  public Map<String, Map<String, Double>> getLagrangeMultiplierContributions() {
    Map<String, Map<String, Double>> contributions = new HashMap<>();

    // Use the components that were actually processed in the last run
    List<String> componentsToProcess = processedComponents.isEmpty() ? new ArrayList<>(finalMoles.keySet())
        : processedComponents;

    for (String compName : componentsToProcess) {
      Map<String, Double> compContributions = new HashMap<>();

      // Get element composition from database
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        // System.err.println("WARNING: Component '" + compName
        // + "' not found in gibbsReactDatabase. Skipping Lagrange multiplier contributions for
        // this
        // component.");
        continue;
      }
      double[] elements = comp.getElements();
      double totalContribution = 0.0;

      for (int i = 0; i < elementNames.length; i++) {
        double contribution = lambda[i] * elements[i];
        compContributions.put(elementNames[i], contribution);
        totalContribution += contribution;
      }

      compContributions.put("TOTAL", totalContribution);
      contributions.put(compName, compContributions);
    }

    return contributions;
  }

  /**
   * Get the objective function values for each component.
   *
   * @return Map with component names and their objective function values
   */
  public Map<String, Double> getObjectiveFunctionValues() {
    return new HashMap<>(objectiveFunctionValues);
  }

  /**
   * Get the element mole balance for input streams.
   *
   * @return Array of total moles for each element in input [O, N, C, H, S, Ar]
   */
  public double[] getElementMoleBalanceIn() {
    return elementMoleBalanceIn.clone();
  }

  /**
   * Get the element mole balance for output streams.
   *
   * @return Array of total moles for each element in output [O, N, C, H, S, Ar]
   */
  public double[] getElementMoleBalanceOut() {
    return elementMoleBalanceOut.clone();
  }

  /**
   * Get the element mole balance difference (in - out).
   *
   * @return Array of mole differences for each element [O, N, C, H, S, Ar]
   */
  public double[] getElementMoleBalanceDiff() {
    return elementMoleBalanceDiff.clone();
  }

  /**
   * Get detailed mole balance information for each component.
   *
   * @return Map with component names and their element contributions to mole balance
   */
  public Map<String, Map<String, Double>> getDetailedMoleBalance() {
    Map<String, Map<String, Double>> detailedBalance = new HashMap<>();

    for (int i = 0; i < processedComponents.size(); i++) {
      String compName = processedComponents.get(i);
      GibbsComponent comp = componentMap.get(compName.toLowerCase());

      // Use inlet_mole and outlet_mole lists
      Double molesIn = (i < inlet_mole.size()) ? inlet_mole.get(i) : 0.0;
      Double molesOut = (i < outlet_mole.size()) ? outlet_mole.get(i) : 1E-6;

      if (comp == null) {
        // System.err.println("WARNING: Component '" + compName
        // + "' not found in gibbsReactDatabase. Skipping detailed mole balance for this
        // component.");
        continue;
      }
      Map<String, Double> componentBalance = new HashMap<>();
      final double[] elements = comp.getElements(); // [O, N, C, H, S, Ar]

      // Store initial and final moles
      componentBalance.put("MOLES_IN", molesIn);
      componentBalance.put("MOLES_OUT", molesOut);
      componentBalance.put("MOLES_DIFF", molesOut - molesIn); // outlet - inlet for mass balance

      // Calculate element contributions using outlet - inlet difference
      for (int j = 0; j < elementNames.length; j++) {
        double elementIn = elements[j] * molesIn;
        double elementOut = elements[j] * molesOut;
        double elementDiff = elementOut - elementIn; // outlet - inlet

        componentBalance.put(elementNames[j] + "_IN", elementIn);
        componentBalance.put(elementNames[j] + "_OUT", elementOut);
        componentBalance.put(elementNames[j] + "_DIFF", elementDiff);
      }

      detailedBalance.put(compName, componentBalance);
    }

    return detailedBalance;
  }

  /**
   * Calculate the objective minimization vector. This vector contains the F values for each component and the mass
   * balance constraints. The system is in equilibrium when this vector is zero. Only includes elements that are
   * actually present in the system.
   */
  private void calculateObjectiveMinimizationVector() {
    // Find which elements are actually present in the system
    List<Integer> activeElements = findActiveElements();
    int numComponents = variableComponents.size();
    int numActiveElements = activeElements.size();

    // Create vector: [F_values, mass_balance_constraints]
    objectiveMinimizationVector = new double[numComponents + numActiveElements];
    objectiveMinimizationVectorLabels.clear();

    // First part: F values for each optimization variable (exclude inert components)
    for (int i = 0; i < numComponents; i++) {
      String compName = variableComponents.get(i);
      Double fValue = objectiveFunctionValues.get(compName);
      objectiveMinimizationVector[i] = (fValue != null) ? fValue : 0.0;
      objectiveMinimizationVectorLabels.add("F_" + compName);
    }

    // Second part: Mass balance constraints (only for active elements)
    for (int i = 0; i < numActiveElements; i++) {
      int elementIndex = activeElements.get(i);
      objectiveMinimizationVector[numComponents + i] = elementMoleBalanceDiff[elementIndex];
      objectiveMinimizationVectorLabels.add("Balance_" + elementNames[elementIndex]);
    }
  }

  /**
   * Get the objective minimization vector.
   *
   * @return The objective minimization vector
   */
  public double[] getObjectiveMinimizationVector() {
    calculateObjectiveMinimizationVector();
    return objectiveMinimizationVector.clone();
  }

  /**
   * Build objective vector matching the optimization variables (variableComponents) and active element balances. This
   * excludes inert components from the variable part but keeps balances.
   *
   * @return the objective vector for optimization variables
   */
  private double[] getObjectiveVectorForVariables() {
    List<Integer> activeElements = findActiveElements();
    int numVars = variableComponents.size();
    int numActiveElements = activeElements.size();
    double[] vec = new double[numVars + numActiveElements];

    for (int i = 0; i < numVars; i++) {
      String compName = variableComponents.get(i);
      Double fVal = objectiveFunctionValues.get(compName);
      vec[i] = (fVal != null) ? fVal : 0.0;
    }

    for (int i = 0; i < numActiveElements; i++) {
      int elementIndex = activeElements.get(i);
      vec[numVars + i] = elementMoleBalanceDiff[elementIndex];
    }
    return vec;
  }

  /**
   * Get the labels for the objective minimization vector.
   *
   * @return List of labels for each element in the objective minimization vector
   */
  public List<String> getObjectiveMinimizationVectorLabels() {
    return new ArrayList<>(objectiveMinimizationVectorLabels);
  }

  /**
   * Calculate the Jacobian matrix for the Newton-Raphson method. The Jacobian represents the derivatives of the
   * objective function with respect to the variables. Only includes elements that are actually present in the system to
   * avoid singular matrices.
   */
  private void calculateJacobian() {
    calculateJacobian(false);
  }

  /**
   * Build the Jacobian, optionally using the true logarithmic derivative for trace species.
   *
   * @param refineTrace true for the final fixed-step isothermal refinement
   */
  private void calculateJacobian(boolean refineTrace) {
    // If there are no optimization variables (all components inert or none present), nothing to do
    if (variableComponents.isEmpty()) {
      return;
    }

    // Find which elements are actually present in the system
    List<Integer> activeElements = findActiveElements();

    int numComponents = variableComponents.size();
    int numActiveElements = activeElements.size();
    int totalVars = numComponents + numActiveElements; // variables + active Lagrange multipliers

    jacobianMatrix = new double[totalVars][totalVars];
    columnScaleFactors = new double[totalVars];
    java.util.Arrays.fill(columnScaleFactors, 1.0);
    jacobianRowLabels.clear();
    jacobianColLabels.clear();

    // Set up labels for variables (only variableComponents are optimization variables)
    for (int i = 0; i < numComponents; i++) {
      jacobianRowLabels.add("F_" + variableComponents.get(i));
      jacobianColLabels.add("n_" + variableComponents.get(i));
    }
    for (int i = 0; i < numActiveElements; i++) {
      int elementIndex = activeElements.get(i);
      jacobianRowLabels.add("Balance_" + elementNames[elementIndex]);
      jacobianColLabels.add("lambda_" + elementNames[elementIndex]);
    }

    SystemInterface system = getOutletStream().getThermoSystem();
    double T = system.getTemperature();
    double RT = R_KJ * T;

    // Calculate total moles for mole fraction derivatives using outlet_mole
    double totalMoles = 0.0;
    for (Double moles : outlet_mole) {
      totalMoles += moles;
    }

    // Initialize thermodynamic properties (fugacity coefficient derivatives)
    system.init(3);

    // Fill Jacobian matrix
    for (int i = 0; i < numComponents; i++) {
      String compI = variableComponents.get(i);

      // Use outlet_mole for calculations, but with a minimum value to avoid numerical issues
      // Find outlet mole corresponding to this variable component (use processedComponentIndexMap)
      int globalIdx = processedComponentIndexMap.getOrDefault(compI, -1);
      double ni = (globalIdx >= 0 && globalIdx < outlet_mole.size()) ? outlet_mole.get(globalIdx) : MIN_MOLES;
      double niForJacobian = Math.max(ni, refineTrace ? MIN_UPDATED_MOLES : MIN_JACOBIAN_MOLES);
      if (refineTrace && ni < MIN_JACOBIAN_MOLES) {
        columnScaleFactors[i] = niForJacobian;
      }
      for (int j = 0; j < numComponents; j++) {
        String compJ = variableComponents.get(j);
        int globalJ = processedComponentIndexMap.getOrDefault(compJ, -1);
        double dfugdn = (globalIdx >= 0 && globalJ >= 0) ? system.getPhase(0).getComponent(globalIdx).getdfugdn(globalJ)
            : 0.0;
        if (i == j) {
          // Diagonal: ∂F_i/∂n_i = RT * (1/n_i - 1/N + ∂ln(φ_i)/∂n_i)
          jacobianMatrix[i][j] = RT * (1.0 / niForJacobian - 1.0 / totalMoles + dfugdn);
        } else {
          // Off-diagonal: ∂F_i/∂n_j = RT * (-1/N + ∂ln(φ_i)/∂n_j)
          jacobianMatrix[i][j] = RT * (-1.0 / totalMoles + dfugdn);
        }
      }

      // Derivatives with respect to Lagrange multipliers (only active elements)
      GibbsComponent gibbsComp = componentMap.get(compI.toLowerCase());
      if (gibbsComp != null) {
        double[] elements = gibbsComp.getElements();
        for (int k = 0; k < numActiveElements; k++) {
          int elementIndex = activeElements.get(k);
          jacobianMatrix[i][numComponents + k] = -elements[elementIndex];
        }
      }
    }

    // Mass balance constraint derivatives (only for active elements)
    for (int i = 0; i < numActiveElements; i++) {
      int elementIndex = activeElements.get(i);
      for (int j = 0; j < numComponents; j++) {
        String compName = variableComponents.get(j);
        GibbsComponent gibbsComp = componentMap.get(compName.toLowerCase());
        if (gibbsComp != null) {
          double[] elements = gibbsComp.getElements();
          jacobianMatrix[numComponents + i][j] = elements[elementIndex];
        }
      }

      // Derivatives with respect to Lagrange multipliers are zero
      for (int k = 0; k < numActiveElements; k++) {
        jacobianMatrix[numComponents + i][numComponents + k] = 0.0;
      }
    }

    // Gordon & McBride, NASA RP-1311, Part I (1994): d(n) = n d(ln n). Scale the entire
    // trace column, including the element balances. This keeps RT/n from dominating the matrix.
    // unscaleNewtonStep restores mole units before the convergence test and composition update.
    if (refineTrace) {
      for (int j = 0; j < numComponents; j++) {
        if (columnScaleFactors[j] != 1.0) {
          for (int i = 0; i < totalVars; i++) {
            jacobianMatrix[i][j] *= columnScaleFactors[j];
          }
        }
      }
    }

    // Inverse is calculated lazily by getJacobianInverse() for diagnostics only.
    jacobianInverse = null;
  }

  /**
   * Get the Jacobian matrix.
   *
   * @return The Jacobian matrix
   */
  public double[][] getJacobianMatrix() {
    calculateJacobian();

    if (jacobianMatrix == null) {
      return null;
    }

    // Return a deep copy to prevent external modification
    double[][] copy = new double[jacobianMatrix.length][];
    for (int i = 0; i < jacobianMatrix.length; i++) {
      copy[i] = jacobianMatrix[i].clone();
    }
    return copy;
  }

  /**
   * Get the Jacobian row labels.
   *
   * @return List of row labels for the Jacobian matrix
   */
  public List<String> getJacobianRowLabels() {
    return new ArrayList<>(jacobianRowLabels);
  }

  /**
   * Get the Jacobian column labels.
   *
   * @return List of column labels for the Jacobian matrix
   */
  public List<String> getJacobianColLabels() {
    return new ArrayList<>(jacobianColLabels);
  }

  /**
   * Get the Jacobian inverse matrix.
   *
   * @return The Jacobian inverse matrix, or null if it couldn't be calculated
   */
  public double[][] getJacobianInverse() {
    if (jacobianMatrix == null) {
      calculateJacobian();
    }
    if (jacobianMatrix == null) {
      return null;
    }
    if (jacobianInverse == null) {
      jacobianInverse = calculateJacobianInverse();
    }
    if (jacobianInverse == null) {
      return null;
    }

    // Return a deep copy to prevent external modification
    double[][] copy = new double[jacobianInverse.length][];
    for (int i = 0; i < jacobianInverse.length; i++) {
      copy[i] = jacobianInverse[i].clone();
    }
    return copy;
  }

  /**
   * Calculate the inverse of the Jacobian matrix using EJML.
   *
   * @return Inverse matrix, or null if matrix is singular
   */
  private double[][] calculateJacobianInverse() {
    if (jacobianMatrix == null) {
      return null;
    }
    try {
      // First try standard inversion
      SimpleMatrix ejmlMatrix = new SimpleMatrix(jacobianMatrix);

      // Standard inversion for well-conditioned matrices
      SimpleMatrix inverseMatrix = ejmlMatrix.invert();
      int nRows = inverseMatrix.getDDRM().getNumRows();
      int nCols = inverseMatrix.getDDRM().getNumCols();
      double[][] result = new double[nRows][nCols];
      double[] data = inverseMatrix.getDDRM().getData();
      for (int i = 0; i < nRows; i++) {
        for (int j = 0; j < nCols; j++) {
          result[i][j] = data[i * nCols + j];
        }
      }
      return result;
    } catch (RuntimeException e) {
      logger.warn("Jacobian matrix inversion failed: " + e.getMessage() + ". Trying pseudo-inverse...");
      // Fallback to pseudo-inverse
      try {
        SimpleMatrix ejmlMatrix = new SimpleMatrix(jacobianMatrix);
        SimpleMatrix inverseMatrix = ejmlMatrix.pseudoInverse();
        int nRows = inverseMatrix.getDDRM().getNumRows();
        int nCols = inverseMatrix.getDDRM().getNumCols();
        double[][] result = new double[nRows][nCols];
        double[] data = inverseMatrix.getDDRM().getData();
        for (int i = 0; i < nRows; i++) {
          for (int j = 0; j < nCols; j++) {
            result[i][j] = data[i * nCols + j];
          }
        }
        logger.info("Successfully computed pseudo-inverse");
        return result;
      } catch (RuntimeException e2) {
        logger.error("Pseudo-inverse also failed: " + e2.getMessage());
        return null;
      }
    }
  }

  /**
   * Solve the Newton-Raphson linear system J_scaled * deltaX_scaled = -F using LU decomposition, then unscale using the
   * column scaling factors from the NASA CEA log-mole transformation.
   *
   * <p>
   * The Jacobian was column-scaled: J_scaled[:,j] = J[:,j] * n_j. Solving gives deltaX_scaled, and the true step is
   * deltaX[j] = deltaX_scaled[j] * n_j. Falls back to pseudo-inverse if LU solve fails (e.g., singular matrix).
   * </p>
   *
   * @param objectiveVector the right-hand side vector F
   * @return the Newton step deltaX = -J^{-1} F (unscaled), or null if solve fails
   */
  private double[] solveNewtonSystem(double[] objectiveVector) {
    if (jacobianMatrix == null || objectiveVector == null) {
      return null;
    }
    try {
      SimpleMatrix jMatrix = new SimpleMatrix(jacobianMatrix);
      SimpleMatrix fVector = new SimpleMatrix(objectiveVector.length, 1, true, objectiveVector).scale(-1.0);

      // Use EJML's solve() which internally uses LU decomposition — O(n^3/3) vs O(n^3) for
      // explicit inverse. See Nocedal & Wright, Numerical Optimization (2000), Ch. 3.
      SimpleMatrix deltaX = jMatrix.solve(fVector);

      int nRows = deltaX.getDDRM().getNumRows();
      double[] result = new double[nRows];
      double[] data = deltaX.getDDRM().getData();
      for (int i = 0; i < nRows; i++) {
        result[i] = data[i];
      }
      // Recover the mole increments by multiplying by the column scales.
      unscaleNewtonStep(result);
      return result;
    } catch (RuntimeException e) {
      logger.warn("LU solve failed: " + e.getMessage() + ". Trying pseudo-inverse fallback...");
      try {
        SimpleMatrix jMatrix = new SimpleMatrix(jacobianMatrix);
        SimpleMatrix fVector = new SimpleMatrix(objectiveVector.length, 1, true, objectiveVector);
        SimpleMatrix jInv = jMatrix.pseudoInverse();
        SimpleMatrix deltaX = jInv.mult(fVector).scale(-1.0);
        int nRows = deltaX.getDDRM().getNumRows();
        double[] result = new double[nRows];
        double[] data = deltaX.getDDRM().getData();
        for (int i = 0; i < nRows; i++) {
          result[i] = data[i];
        }
        unscaleNewtonStep(result);
        return result;
      } catch (RuntimeException e2) {
        logger.error("Pseudo-inverse fallback also failed: " + e2.getMessage());
        return null;
      }
    }
  }

  /**
   * Unscale a Newton step vector using the column scaling factors from the log-mole transformation. The scaled system
   * solves J_s * Δξ = -F where J_s = J * D (D = diag(n_j)). Recovering the original step: Δn = D * Δξ, so Δn_j = n_j *
   * Δξ_j. Lagrange multiplier entries have scale factor 1.0 (no change).
   *
   * @param deltaX the Newton step vector to unscale in place
   */
  private void unscaleNewtonStep(double[] deltaX) {
    if (columnScaleFactors == null || deltaX == null) {
      return;
    }
    for (int j = 0; j < deltaX.length && j < columnScaleFactors.length; j++) {
      deltaX[j] *= columnScaleFactors[j];
    }
  }

  /**
   * Enforce minimum concentration threshold to prevent numerical issues. If any component has moles less than
   * MIN_MOLES, it will be set to MIN_MOLES.
   *
   * @param system The thermodynamic system to check and modify
   */
  private void enforceMinimumConcentrations(SystemInterface system) {
    boolean modified = false;

    for (int i = 0; i < system.getNumberOfComponents(); i++) {
      String compName = system.getComponent(i).getComponentName();
      // Only enforce minimum if component is in the Gibbs database
      if (componentMap.get(compName.toLowerCase()) == null) {
        continue;
      }
      // Do not enforce a minimum for species that cannot form (a required element is absent from
      // the feed); they must stay at their feed amount (typically zero).
      if (isComponentInert(compName) || feedExcludedComponents.contains(compName.toLowerCase())) {
        continue;
      }
      double currentMoles = system.getComponent(i).getNumberOfMolesInPhase();

      if (currentMoles < MIN_MOLES) {
        logger.info("Component {} has very low concentration ({}), setting to minimum: {}", compName, currentMoles,
            MIN_MOLES);
        system.addComponent(i, MIN_MOLES - currentMoles, 0);
        modified = true;
      }
    }

    if (modified) {
      // Reinitialize the system after modifying concentrations
      logger.info("System reinitialized after enforcing minimum concentrations");
    }
  }

  /**
   * Get the inlet mole list.
   *
   * @return List of inlet moles for each component
   */
  public List<Double> getInletMole() {
    return Collections.unmodifiableList(inlet_mole);
  }

  /**
   * Get the outlet mole list.
   *
   * @return List of outlet moles for each component (with 0 values replaced by 1E-6)
   */
  public List<Double> getOutletMole() {
    return Collections.unmodifiableList(outlet_mole);
  }

  /**
   * Get the inlet mole list for debugging.
   *
   * @return List of inlet moles
   */
  public List<Double> getInletMoles() {
    return Collections.unmodifiableList(inlet_mole);
  }

  /**
   * Get the outlet mole list for debugging.
   *
   * @return List of outlet moles
   */
  public List<Double> getOutletMoles() {
    return Collections.unmodifiableList(outlet_mole);
  }

  /**
   * Print loaded database components for debugging.
   */
  public void printDatabaseComponents() {
    logger.debug("=== Loaded Database Components ===");
    logger.debug("Total components in database: {}", gibbsDatabase.size());

    for (GibbsComponent comp : gibbsDatabase) {
      String molecule = comp.getMolecule();
      double[] elements = comp.getElements();
      logger.debug(" {}: O={}, N={}, C={}, H={}, S={}, Ar={}", molecule, elements[0], elements[1], elements[2],
          elements[3], elements[4], elements[5]);
    }

    logger.debug("Component map keys:");
    for (String key : componentMap.keySet()) {
      logger.debug(" '{}'", key);
    }
  }

  /**
   * Find which elements are actually present in the system (have non-zero coefficients).
   *
   * @return List of indices of active elements
   */
  private List<Integer> findActiveElements() {
    List<Integer> activeElements = new ArrayList<>();
    List<double[]> basis = new ArrayList<>();
    for (int elementIndex = 0; elementIndex < elementNames.length; elementIndex++) {
      // Zero net charge is a constraint, not an absence of charged species.
      if (!"Z".equals(elementNames[elementIndex])
          && Math.abs(elementMoleBalanceIn[elementIndex]) <= ELEMENT_ZERO_THRESHOLD) {
        continue;
      }
      double[] row = new double[variableComponents.size()];
      for (int i = 0; i < variableComponents.size(); i++) {
        GibbsComponent comp = componentMap.get(variableComponents.get(i).toLowerCase());
        if (comp != null) {
          row[i] = comp.getElements()[elementIndex];
        }
      }
      // Keep independent balance rows. For example H/O/charge are dependent for
      // a water/H+/OH- species set; enforcing all three makes the KKT matrix singular.
      for (double[] vector : basis) {
        double projection = 0.0;
        for (int i = 0; i < row.length; i++) {
          projection += row[i] * vector[i];
        }
        for (int i = 0; i < row.length; i++) {
          row[i] -= projection * vector[i];
        }
      }
      double norm = 0.0;
      for (double value : row) {
        norm += value * value;
      }
      norm = Math.sqrt(norm);
      if (norm > ELEMENT_ZERO_THRESHOLD) {
        for (int i = 0; i < row.length; i++) {
          row[i] /= norm;
        }
        basis.add(row);
        activeElements.add(elementIndex);
      }
    }
    return activeElements;
  }

  /**
   * Uses the same independent constraints for the Jacobian and multiplier update.
   *
   * @return active element indices
   */
  private List<Integer> getActiveElementIndices() {
    return findActiveElements();
  }

  /**
   * Verify that the Jacobian inverse is correct by multiplying J * J^-1. Should return the identity matrix if the
   * inverse is correct.
   *
   * @return True if the inverse is correct (within tolerance)
   */
  public boolean verifyJacobianInverse() {
    if (jacobianMatrix == null) {
      calculateJacobian();
    }
    if (jacobianMatrix == null) {
      return false;
    }
    if (jacobianInverse == null) {
      jacobianInverse = calculateJacobianInverse();
    }
    if (jacobianInverse == null) {
      return false;
    }

    try {
      // Only create SimpleMatrix objects once per call, not in a loop
      SimpleMatrix jacobianMatrixEJML = new SimpleMatrix(jacobianMatrix);
      SimpleMatrix jacobianInverseEJML = new SimpleMatrix(jacobianInverse);
      SimpleMatrix resultMatrix = jacobianMatrixEJML.mult(jacobianInverseEJML);
      double[] resultData = resultMatrix.getDDRM().getData();
      double tolerance = 1e-10;
      int n = jacobianMatrix.length;
      for (int i = 0; i < n; i++) {
        for (int j = 0; j < n; j++) {
          double value = resultData[i * n + j];
          double expected = (i == j) ? 1.0 : 0.0;
          if (Math.abs(value - expected) > tolerance) {
            logger.warn("Jacobian inverse verification failed at [" + i + "," + j + "]: " + "expected " + expected
                + ", got " + value);
            return false;
          }
        }
      }
      return true;
    } catch (RuntimeException e) {
      logger.warn("Error during Jacobian inverse verification: " + e.getMessage());
      return false;
    }
  }

  /**
   * Perform one Newton-Raphson iteration step to calculate the delta vector (dX). Uses LU decomposition to solve J * dX
   * = -F directly (Nocedal &amp; Wright, 2000), falling back to J^{-1} * F if LU solve is not available. The LU
   * approach is ~3x faster and more numerically stable than explicit matrix inversion.
   *
   * @return The delta vector (dX) for updating variables, or null if calculation fails
   */
  public double[] performNewtonRaphsonIteration() {
    return performNewtonRaphsonIteration(false);
  }

  /**
   * Solve the current Newton equations using the selected trace treatment.
   *
   * @param refineTrace true to use log-mole scaling for trace species
   * @return unscaled mole and multiplier increments or null if the solve failed
   */
  private double[] performNewtonRaphsonIteration(boolean refineTrace) {
    calculateJacobian(refineTrace);

    if (jacobianMatrix == null) {
      logger.warn("Cannot perform Newton-Raphson iteration: Jacobian is null");
      return null;
    }

    // Regularize before the only solve, even when the unregularized matrix is singular
    // or the regularized condition number remains above the trigger threshold.
    if (conditionNumberHistory == null) {
      conditionNumberHistory = new ArrayList<>();
    }
    conditionNumberHistory.add(applyRegularization());

    // Get the objective function vector F matching variableComponents
    double[] objectiveVector = getObjectiveVectorForVariables();
    if (objectiveVector == null || objectiveVector.length != jacobianMatrix.length) {
      logger.warn("Objective vector size mismatch with Jacobian matrix");
      return null;
    }

    // Use direct LU solve: J * deltaX = -F (preferred — faster and more stable)
    double[] result = solveNewtonSystem(objectiveVector);
    if (result != null) {
      return result;
    }

    // Fallback to explicit inverse multiplication if LU solve failed
    if (jacobianInverse != null) {
      try {
        SimpleMatrix jacobianInverseEJML = new SimpleMatrix(jacobianInverse);
        SimpleMatrix objectiveVectorEJML = new SimpleMatrix(objectiveVector.length, 1, true, objectiveVector);
        SimpleMatrix deltaXMatrix = jacobianInverseEJML.mult(objectiveVectorEJML).scale(-1.0);
        int nRows = deltaXMatrix.getDDRM().getNumRows();
        double[] fallbackResult = new double[nRows];
        double[] data = deltaXMatrix.getDDRM().getData();
        for (int i = 0; i < nRows; i++) {
          fallbackResult[i] = data[i];
        }
        return fallbackResult;
      } catch (RuntimeException e) {
        logger.warn("Error during Newton-Raphson iteration calculation: " + e.getMessage());
        return null;
      }
    }

    logger.warn("Both LU solve and inverse fallback failed");
    return null;
  }

  /**
   * Perform a Newton-Raphson iteration update. Updates outlet compositions with damping factor and Lagrange multipliers
   * directly.
   *
   * @param deltaX The delta vector from Newton-Raphson iteration
   * @param alphaComposition Damping factor for composition updates (e.g., 0.0001)
   * @return True if update was successful, false otherwise
   */
  public boolean performIterationUpdate(double[] deltaX, double alphaComposition) {
    if (deltaX == null || outlet_mole.isEmpty()) {
      logger.warn("Cannot perform iteration update: deltaX or outlet_mole is null/empty");
      return false;
    }

    int numComponents = variableComponents.size();
    List<Integer> activeElementIndices = getActiveElementIndices();
    int numActiveElements = activeElementIndices.size();

    if (deltaX.length != numComponents + numActiveElements) {
      logger.warn(
          "Delta vector size mismatch: expected " + (numComponents + numActiveElements) + ", got " + deltaX.length);
      return false;
    }

    // Update outlet compositions with damping factor
    deltaNorm = 0.0;
    for (int i = 0; i < numComponents; i++) {
      String compName = variableComponents.get(i);
      // Only update if component is in the Gibbs database
      if (componentMap.get(compName.toLowerCase()) == null) {
        continue;
      }
      // Find global index in processedComponents/outlet_mole
      int globalIdx = processedComponentIndexMap.getOrDefault(compName, -1);
      if (globalIdx < 0 || globalIdx >= outlet_mole.size()) {
        continue;
      }
      double oldValue = outlet_mole.get(globalIdx);
      double deltaComposition = deltaX[i];
      double newValue = oldValue + deltaComposition * alphaComposition;

      // Ensure non-negative values and minimum concentration
      newValue = Math.max(newValue, MIN_UPDATED_MOLES);

      outlet_mole.set(globalIdx, newValue);

      deltaNorm += Math.pow(deltaComposition * alphaComposition, 2);
    }
    deltaNorm = Math.sqrt(deltaNorm);

    // Update Lagrange multipliers with full Newton step.
    for (int i = 0; i < numActiveElements; i++) {
      int elementIndex = activeElementIndices.get(i);
      double oldValue = lambda[elementIndex];
      double deltaLambda = deltaX[numComponents + i];
      double newValue = oldValue + deltaLambda;

      lambda[elementIndex] = newValue;
    }
    deltaNorm = Math.sqrt(deltaNorm);
    // System.out.printf(" %s: %12.6e\n", elementNames[i], elementMoleBalanceDiff[i]);
    // }

    // Show total norm of delta vector
    // System.out.printf("\n=== Total Norm of Δ (composition): %12.6e ===\n", deltaNorm);

    // System.out.printf("\n=== Current Temperature: %.4f K ===\n", system.getTemperature());

    // Print enthalpy of reaction after temperature
    // System.out.printf("\n=== Enthalpy of Reaction: %.6f kJ ===\n", enthalpyOfReactions);

    // Update the system with new compositions
    return updateSystemWithNewCompositions();
  }

  /**
   * Update the thermodynamic system with the new outlet compositions.
   *
   * @return True if update was successful, false otherwise
   */
  private boolean updateSystemWithNewCompositions() {
    try {
      // SystemInterface system = getInletStream().getThermoSystem();

      if (reconcileCompositionBeforeFugacity) {
        synchronizeWorkingComposition();
        getOutletStream().setThermoSystem(system);
      } else {
        // Update component moles in the system
        for (int i = 0; i < processedComponents.size(); i++) {
          String compName = processedComponents.get(i);
          // Only update if component is in the Gibbs database
          if (componentMap.get(compName.toLowerCase()) == null) {
            // Not in database, skip update to keep moles unchanged
            continue;
          }
          double newMoles = outlet_mole.get(i);

          // Find component index in system
          int compIndex = -1;
          for (int j = 0; j < system.getNumberOfComponents(); j++) {
            if (compName.equals(system.getComponent(j).getComponentName())) {
              compIndex = j;
              break;
            }
          }

          if (compIndex >= 0) {
            // Set new moles
            double currentMoles = system.getComponent(compIndex).getNumberOfMolesInPhase();
            double molesToAdd = newMoles - currentMoles;
            if (!isComponentInert(compName) && molesToAdd < 0.0
                && Math.abs(Math.abs(molesToAdd) - currentMoles) < 1e-6) {
              // Prevent removing more moles than present
              molesToAdd = -currentMoles + 1e-6; // leave a tiny amount to avoid zero
            }
            if (Math.abs(molesToAdd) > 1e-15) {
              system.addComponent(compIndex, molesToAdd, 0);
            }
          }
          getOutletStream().setThermoSystem(system);
        }
      }

      if (reconcileCompositionBeforeFugacity) {
        system.init_x_y();
        system.init(1);
      }

      // Recalculate objective function values with new compositions and Lagrange multipliers
      calculateObjectiveFunctionValues(system);

      // Recalculate element mole balances
      calculateElementMoleBalance(system, elementMoleBalanceOut, outlet_mole);
      for (int i = 0; i < elementNames.length; i++) {
        elementMoleBalanceDiff[i] = elementMoleBalanceOut[i] - elementMoleBalanceIn[i];
      }

      // Debug logging for element balance during iterations
      logger.debug("--- Element Balance During Iteration ---");
      for (int i = 0; i < elementNames.length; i++) {
        // Always show Z element, and others only if significant differences
        if (elementNames[i].equals("Z") || Math.abs(elementMoleBalanceDiff[i]) > 1e-10) {
          logger.debug(String.format("%s: IN=%.6e, OUT=%.6e, DIFF=%.6e", elementNames[i], elementMoleBalanceIn[i],
              elementMoleBalanceOut[i], elementMoleBalanceDiff[i]));
        }
      }

      return true;
    } catch (Exception e) {
      logger.error("Error updating system with new compositions: " + e.getMessage());
      return false;
    }
  }

  /**
   * Synchronizes the homogeneous working inventory before evaluating fugacities.
   *
   * <p>
   * The Newton vector contains absolute component amounts. Repeated difference updates against phase amounts can
   * accumulate rounding error next to a large inert inventory. Inactive phase slots must carry the same overall amounts
   * and fractions because the final outlet flash can reactivate any of them.
   * </p>
   *
   * @throws IllegalStateException if a component amount is invalid or the total is not finite and positive
   */
  private void synchronizeWorkingComposition() {
    double[] componentMoles = new double[system.getNumberOfComponents()];
    double totalInventory = 0.0;
    for (int componentIndex = 0; componentIndex < componentMoles.length; componentIndex++) {
      String componentName = system.getComponent(componentIndex).getComponentName();
      Integer processedIndex = processedComponentIndexMap.get(componentName);
      componentMoles[componentIndex] = componentMap.containsKey(componentName.toLowerCase()) && processedIndex != null
          ? outlet_mole.get(processedIndex)
          : system.getComponent(componentIndex).getNumberOfmoles();
      if (!Double.isFinite(componentMoles[componentIndex]) || componentMoles[componentIndex] < 0.0) {
        throw new IllegalStateException(
            "Reaction component inventory must be finite and non-negative: " + componentName);
      }
      totalInventory += componentMoles[componentIndex];
    }
    if (!Double.isFinite(totalInventory) || totalInventory <= 0.0) {
      throw new IllegalStateException("Reaction total inventory must be finite and positive");
    }
    system.setTotalNumberOfMolesRaw(totalInventory);
    for (neqsim.thermo.phase.PhaseInterface phase : system.getPhases()) {
      if (phase == null) {
        continue;
      }
      for (int componentIndex = 0; componentIndex < componentMoles.length; componentIndex++) {
        phase.getComponent(componentIndex).setNumberOfmoles(componentMoles[componentIndex]);
        phase.getComponent(componentIndex).setz(componentMoles[componentIndex] / totalInventory);
      }
    }
    // Component.setNumberOfMolesInPhase multiplies its argument by x. Supplying the
    // component amount here would weight each update by the preceding iterate's fraction.
    for (int componentIndex = 0; componentIndex < componentMoles.length; componentIndex++) {
      system.getPhase(0).getComponent(componentIndex).setx(componentMoles[componentIndex] / totalInventory);
      system.getPhase(0).getComponent(componentIndex).setNumberOfMolesInPhase(totalInventory);
    }
  }

  /**
   * Read the homogeneous reaction state's fugacity coefficients in component order. The default isothermal iteration
   * retains the initial coefficients. With composition reconciliation enabled these are evaluated at the last reaction
   * composition, before the outlet stream's separate TP flash. For a flashed phase use the corresponding outlet phase
   * directly.
   *
   * @param phaseNameOrIndex phase name or index, with unrecognized names falling back to phase zero
   * @return fugacity coefficients for all components of the selected phase
   */
  public double[] getFugacityCoefficient(Object phaseNameOrIndex) {
    return getFugacityCoefficient(system, phaseNameOrIndex);
  }

  /**
   * Reads fugacity coefficients from the state being evaluated.
   *
   * @param state thermodynamic state
   * @param phaseNameOrIndex phase name or index
   * @return fugacity coefficients in component order
   */
  private double[] getFugacityCoefficient(SystemInterface state, Object phaseNameOrIndex) {
    int phaseIndex = 0;
    if (phaseNameOrIndex instanceof Integer) {
      phaseIndex = (Integer) phaseNameOrIndex;
    } else if (phaseNameOrIndex instanceof String) {
      String phaseName = ((String) phaseNameOrIndex).toLowerCase();
      for (int i = 0; i < state.getNumberOfPhases(); i++) {
        String name = state.getPhase(i).getPhaseTypeName().toLowerCase();
        if (name.contains(phaseName)) {
          phaseIndex = i;
          break;
        }
      }
    }

    // Get fugacity coefficients for all components in the selected phase
    int numComponents = state.getNumberOfComponents();
    double[] phiArray = new double[numComponents];
    for (int i = 0; i < numComponents; i++) {
      phiArray[i] = state.getPhase(phaseIndex).getComponent(i).getFugacityCoefficient();
    }
    return phiArray;
  }

  /**
   * Set maximum number of Newton-Raphson iterations.
   *
   * @param maxIterations Maximum number of iterations
   */
  public void setMaxIterations(int maxIterations) {
    this.maxIterations = maxIterations;
  }

  /**
   * Get maximum number of Newton-Raphson iterations.
   *
   * @return Maximum number of iterations
   */
  public int getMaxIterations() {
    return maxIterations;
  }

  /**
   * Set convergence tolerance for Newton-Raphson iterations.
   *
   * @param convergenceTolerance Convergence tolerance
   */
  public void setConvergenceTolerance(double convergenceTolerance) {
    this.convergenceTolerance = convergenceTolerance;
  }

  /**
   * Get convergence tolerance for Newton-Raphson iterations.
   *
   * @return Convergence tolerance
   */
  public double getConvergenceTolerance() {
    return convergenceTolerance;
  }

  /**
   * Set damping factor for composition updates in Newton-Raphson iterations.
   *
   * @param dampingComposition Damping factor (typically 0.0001 to 0.01)
   */
  public void setDampingComposition(double dampingComposition) {
    this.dampingComposition = dampingComposition;
  }

  /**
   * Refresh composition and fugacity properties after each iteration. The acid-gas wrapper uses this mode; the generic
   * reactor retains its historical iteration behavior until its broader numerical baselines are independently
   * qualified.
   *
   * @param reconcile whether to refresh the working state before objective evaluation
   */
  public void setReconcileCompositionBeforeFugacity(boolean reconcile) {
    this.reconcileCompositionBeforeFugacity = reconcile;
  }

  /**
   * Get damping factor for composition updates.
   *
   * @return Damping factor for composition updates
   */
  public double getDampingComposition() {
    return dampingComposition;
  }

  /**
   * Enable the mathematically consistent off-diagonal Jacobian formulation. This is now always enabled (the
   * RT-corrected formulation is the only implementation). This method is retained for backward compatibility but has no
   * effect.
   *
   * @param useConsistent ignored — consistent formulation is always active
   * @deprecated The consistent off-diagonal formulation is now always enabled. This setter is a no-op.
   */
  @Deprecated
  public void setUseConsistentOffDiagonal(boolean useConsistent) {
    // No-op: consistent formulation is now always enabled
  }

  /**
   * Check if the consistent off-diagonal Jacobian formulation is enabled. Always returns true.
   *
   * @return always true
   * @deprecated The consistent off-diagonal formulation is now always enabled.
   */
  @Deprecated
  public boolean isUseConsistentOffDiagonal() {
    return true;
  }

  /**
   * Get actual number of iterations performed.
   *
   * @return Actual iterations performed
   */
  public int getActualIterations() {
    return actualIterations;
  }

  /**
   * Check whether the iterations converged and the outlet flash preserved the accepted inventory. Check
   * {@link #getElementMassBalanceConverged()} separately for the 0.001% elemental mass criterion.
   *
   * @return true if converged, false otherwise
   */
  public boolean hasConverged() {
    return converged;
  }

  /**
   * Get final convergence error.
   *
   * @return Final convergence error
   */
  public double getFinalConvergenceError() {
    return finalConvergenceError;
  }

  /**
   * Set minimum number of iterations before convergence is checked. Default is 100. The solver will not declare
   * convergence before completing this many iterations, even if the convergence criterion is satisfied. Setting this
   * too high wastes iterations; too low may cause premature termination.
   *
   * @param minIterations Minimum iterations before convergence check (must be at least 1)
   */
  public void setMinIterations(int minIterations) {
    this.minIterations = Math.max(1, minIterations);
  }

  /**
   * Get minimum number of iterations before convergence is checked.
   *
   * @return Minimum iterations before convergence check
   */
  public int getMinIterations() {
    return minIterations;
  }

  /**
   * Enable or disable NASA CEA-style adaptive step sizing (Gordon &amp; McBride, 1994, NASA RP-1311). When enabled, the
   * step size is automatically computed each iteration to limit the maximum relative change in component moles,
   * allowing larger steps when safe and smaller steps near steep gradients. When disabled, the fixed
   * {@code dampingComposition} factor is used for all iterations.
   *
   * @param useAdaptive true to enable adaptive step sizing
   */
  public void setUseAdaptiveStepSize(boolean useAdaptive) {
    this.useAdaptiveStepSize = useAdaptive;
  }

  /**
   * Check if adaptive step sizing is enabled.
   *
   * @return true if adaptive step sizing is active
   */
  public boolean isUseAdaptiveStepSize() {
    return useAdaptiveStepSize;
  }

  /**
   * Enable or disable Armijo backtracking line search.
   *
   * <p>
   * When enabled, the Newton step is adaptively scaled to guarantee sufficient decrease in the total Gibbs free energy
   * at each iteration. This provides a globally convergent algorithm replacing fixed damping.
   * </p>
   *
   * @param useArmijo true to enable Armijo line search
   */
  public void setUseArmijoLineSearch(boolean useArmijo) {
    this.useArmijoLineSearch = useArmijo;
  }

  /**
   * Check if Armijo backtracking line search is enabled.
   *
   * @return true if Armijo line search is active
   */
  public boolean isUseArmijoLineSearch() {
    return useArmijoLineSearch;
  }

  /**
   * Set the Armijo sufficient decrease parameter c1.
   *
   * @param c1 value in (0, 1), typically 1e-4
   */
  public void setArmijoC1(double c1) {
    this.armijoC1 = c1;
  }

  /**
   * Set the Armijo backtracking contraction factor.
   *
   * @param rho value in (0, 1), typically 0.5
   */
  public void setArmijoRho(double rho) {
    this.armijoRho = rho;
  }

  /**
   * Set maximum number of backtracking steps.
   *
   * @param maxBacktracks maximum number of backtracks
   */
  public void setArmijoMaxBacktracks(int maxBacktracks) {
    this.armijoMaxBacktracks = maxBacktracks;
  }

  /**
   * Enable or disable Tikhonov regularization for ill-conditioned Jacobians.
   *
   * @param useReg true to enable regularization
   */
  public void setUseRegularization(boolean useReg) {
    this.useRegularization = useReg;
  }

  /**
   * Check if Tikhonov regularization is enabled.
   *
   * @return true if regularization is active
   */
  public boolean isUseRegularization() {
    return useRegularization;
  }

  /**
   * Set the condition number threshold above which regularization is applied.
   *
   * @param threshold condition number threshold
   */
  public void setRegularizationThreshold(double threshold) {
    this.regularizationThreshold = threshold;
  }

  /**
   * Set the Tikhonov regularization parameter tau.
   *
   * @param tau regularization parameter added to Hessian diagonal
   */
  public void setRegularizationTau(double tau) {
    this.regularizationTau = tau;
  }

  /**
   * Get the condition number history from the last solve (one entry per iteration).
   *
   * @return list of Jacobian condition numbers
   */
  public List<Double> getConditionNumberHistory() {
    if (conditionNumberHistory == null) {
      return new ArrayList<>();
    }
    return new ArrayList<>(conditionNumberHistory);
  }

  /**
   * Get the Gibbs energy history from the last solve (one entry per iteration).
   *
   * @return list of total Gibbs energy values (kJ)
   */
  public List<Double> getGibbsEnergyHistory() {
    if (gibbsEnergyHistory == null) {
      return new ArrayList<>();
    }
    return new ArrayList<>(gibbsEnergyHistory);
  }

  /**
   * Get the step size history from the last solve (one entry per iteration).
   *
   * @return list of effective step sizes used
   */
  public List<Double> getStepSizeHistory() {
    if (stepSizeHistory == null) {
      return new ArrayList<>();
    }
    return new ArrayList<>(stepSizeHistory);
  }

  /**
   * Get the element balance error history from the last solve.
   *
   * @return list of element balance error norms
   */
  public List<Double> getElementBalanceErrorHistory() {
    if (elementBalanceErrorHistory == null) {
      return new ArrayList<>();
    }
    return new ArrayList<>(elementBalanceErrorHistory);
  }

  /**
   * Compute the total Gibbs free energy including mixing terms for the current outlet composition.
   *
   * <p>
   * G_total = sum_i n_i * [Gf0_i(T) + RT*ln(phi_i) + RT*ln(y_i) + RT*ln(P/Pref)]
   * </p>
   *
   * <p>
   * This method evaluates the actual objective function for line search, distinct from
   * {@code calculateMixtureGibbsEnergy} which only uses standard Gibbs energies.
   * </p>
   *
   * @return total Gibbs free energy (kJ) including mixing and non-ideality contributions
   */
  private double evaluateTotalGibbsEnergy() {
    SystemInterface sys = getOutletStream().getThermoSystem();
    double T = sys.getTemperature();
    double RT = R_KJ * T;

    double totalMoles = 0.0;
    for (int i = 0; i < outlet_mole.size(); i++) {
      totalMoles += outlet_mole.get(i);
    }

    double[] phi = getFugacityCoefficient(0);
    double Gtotal = 0.0;

    for (int i = 0; i < processedComponents.size(); i++) {
      String compName = processedComponents.get(i);
      GibbsComponent comp = componentMap.get(compName.toLowerCase());
      if (comp == null) {
        continue;
      }
      double ni = outlet_mole.get(i);
      if (ni < 1e-30) {
        continue;
      }
      double yi = ni / totalMoles;
      double Gf0 = comp.calculateGibbsEnergy(T, i);
      int sysIdx = -1;
      for (int j = 0; j < sys.getNumberOfComponents(); j++) {
        if (compName.equals(sys.getComponent(j).getComponentName())) {
          sysIdx = j;
          break;
        }
      }
      double lnPhi = (sysIdx >= 0 && sysIdx < phi.length) ? Math.log(phi[sysIdx]) : 0.0;
      double lnP = Math.log(sys.getPressure("bara") / 1.0);
      Gtotal += ni * (Gf0 + RT * lnPhi + RT * Math.log(yi) + RT * lnP);
    }
    return Gtotal;
  }

  /**
   * Perform Armijo backtracking line search to find a step size that guarantees sufficient decrease in the total Gibbs
   * free energy.
   *
   * <p>
   * Starting from alpha = alpha_max, the step is contracted by factor rho until the Armijo condition is satisfied: G(n
   * + alpha*dn) &lt;= G(n) + c1*alpha*grad^T*dn.
   * </p>
   *
   * <p>
   * Reference: Nocedal &amp; Wright, Numerical Optimization (2006), Algorithm 3.1.
   * </p>
   *
   * @param deltaX the full Newton step vector (composition components only, not Lagrange portion)
   * @param alphaMax the maximum step size (from adaptive step or fixed damping)
   * @param currentG current total Gibbs energy
   * @return the accepted step size satisfying the Armijo condition
   */
  private double armijoLineSearch(double[] deltaX, double alphaMax, double currentG) {
    // Compute directional derivative: grad^T * dn (for composition variables only)
    int numComponents = variableComponents.size();
    double directionalDerivative = 0.0;
    Map<String, Double> fValues = getObjectiveFunctionValues();
    for (int i = 0; i < numComponents; i++) {
      String compName = variableComponents.get(i);
      Double fi = fValues.get(compName);
      if (fi != null) {
        directionalDerivative += fi * deltaX[i];
      }
    }

    // If directional derivative is non-negative, Newton direction is not a descent direction;
    // fall back to the max alpha (steepest descent would be needed, but we just use the step)
    if (directionalDerivative >= 0.0) {
      logger.debug("Armijo: directional derivative non-negative ({}), using alphaMax={}", directionalDerivative,
          alphaMax);
      return alphaMax;
    }

    // Save current state
    List<Double> savedMoles = new ArrayList<>(outlet_mole);
    double[] savedLambda = lambda.clone();

    double alpha = alphaMax;
    for (int k = 0; k < armijoMaxBacktracks; k++) {
      // Trial update: n_trial = n + alpha * dn (composition only)
      for (int i = 0; i < numComponents; i++) {
        String compName = variableComponents.get(i);
        int globalIdx = processedComponentIndexMap.getOrDefault(compName, -1);
        if (globalIdx >= 0 && globalIdx < outlet_mole.size()) {
          double trialValue = savedMoles.get(globalIdx) + alpha * deltaX[i];
          outlet_mole.set(globalIdx, Math.max(trialValue, MIN_UPDATED_MOLES));
        }
      }

      // Update system and evaluate Gibbs energy at trial point
      updateSystemWithNewCompositions();
      system.init(3);
      double trialG = evaluateTotalGibbsEnergy();

      // Armijo condition: G(trial) <= G(current) + c1 * alpha * grad^T * dn
      double sufficientDecrease = currentG + armijoC1 * alpha * directionalDerivative;
      if (trialG <= sufficientDecrease) {
        logger.debug("Armijo accepted: alpha={}, G={} -> {}, backtracks={}", alpha, currentG, trialG, k);
        // Restore moles (the actual update will happen in performIterationUpdate)
        for (int i = 0; i < outlet_mole.size(); i++) {
          outlet_mole.set(i, savedMoles.get(i));
        }
        System.arraycopy(savedLambda, 0, lambda, 0, lambda.length);
        updateSystemWithNewCompositions();
        return alpha;
      }

      // Contract step
      alpha *= armijoRho;
    }

    // Exhausted backtracks — restore and use minimum alpha
    logger.debug("Armijo: max backtracks reached, using alpha={}", alpha);
    for (int i = 0; i < outlet_mole.size(); i++) {
      outlet_mole.set(i, savedMoles.get(i));
    }
    System.arraycopy(savedLambda, 0, lambda, 0, lambda.length);
    updateSystemWithNewCompositions();
    return Math.max(alpha, 1e-6);
  }

  /**
   * Apply Tikhonov regularization to the Jacobian matrix if the condition number exceeds the threshold. Adds tau*I to
   * the Hessian (composition-composition) block of the Jacobian.
   *
   * <p>
   * The composition block is shifted; the full constrained system remains a saddle-point system. This does not
   * guarantee removal of every source of singularity.
   * </p>
   *
   * @return the condition number of the (possibly regularized) Jacobian
   */
  private double applyRegularization() {
    if (jacobianMatrix == null || jacobianMatrix.length == 0) {
      return Double.NaN;
    }

    SimpleMatrix jMat = new SimpleMatrix(jacobianMatrix);
    double condNum = jMat.conditionP2();

    if (useRegularization && condNum > regularizationThreshold) {
      int numComp = variableComponents.size();
      double tau = regularizationTau;
      // Scale tau to the magnitude of the diagonal
      double maxDiag = 0.0;
      for (int i = 0; i < numComp; i++) {
        maxDiag = Math.max(maxDiag, Math.abs(jacobianMatrix[i][i]));
      }
      if (maxDiag > 0.0) {
        tau = Math.max(tau, maxDiag * 1e-8);
      }

      logger.info("Applying Tikhonov regularization: condNum={}, tau={}", condNum, tau);
      for (int i = 0; i < numComp; i++) {
        jacobianMatrix[i][i] += tau;
      }

      // Recompute condition number after regularization
      jMat = new SimpleMatrix(jacobianMatrix);
      condNum = jMat.conditionP2();
      logger.info("After regularization: condNum={}", condNum);
    }

    return condNum;
  }

  /**
   * Calculate adaptive step size using NASA CEA-style step limiting (Gordon &amp; McBride, 1994). Limits the maximum
   * relative mole change so that no <em>major</em> component changes by more than a factor of {@code e^MAX_STEP_LIMIT}
   * (~5x) in a single step. Components with moles below a significance threshold are excluded from the limiting (they
   * are growing from near-zero and need large relative steps).
   *
   * @param deltaX The raw Newton step vector
   * @param requestedAlpha The starting step size (typically 1.0)
   * @return The step size bounded to prevent overshooting (clamped to [1e-4, requestedAlpha])
   */
  private double calculateAdaptiveAlpha(double[] deltaX, double requestedAlpha) {
    double alpha = requestedAlpha;
    int numComponents = variableComponents.size();

    // Find the total moles to define a significance threshold
    double totalMoles = 0.0;
    for (int i = 0; i < outlet_mole.size(); i++) {
      totalMoles += outlet_mole.get(i);
    }
    // Only limit based on components with > 0.1% of total moles
    double significanceThreshold = totalMoles * 1e-3;

    for (int i = 0; i < numComponents; i++) {
      String compName = variableComponents.get(i);
      int globalIdx = processedComponentIndexMap.getOrDefault(compName, -1);
      if (globalIdx < 0 || globalIdx >= outlet_mole.size()) {
        continue;
      }

      double currentMole = outlet_mole.get(globalIdx);
      // Skip near-zero components — they need large relative steps to grow
      if (currentMole < significanceThreshold) {
        continue;
      }

      double absDelta = Math.abs(deltaX[i]);
      if (absDelta < 1e-30) {
        continue;
      }

      // Limit: |alpha * deltaX[i]| / currentMole < MAX_STEP_LIMIT
      double maxAlphaForComp = MAX_STEP_LIMIT * currentMole / absDelta;
      alpha = Math.min(alpha, maxAlphaForComp);
    }

    // Also prevent any component from going negative
    for (int i = 0; i < numComponents; i++) {
      String compName = variableComponents.get(i);
      int globalIdx = processedComponentIndexMap.getOrDefault(compName, -1);
      if (globalIdx < 0 || globalIdx >= outlet_mole.size()) {
        continue;
      }
      double currentMole = outlet_mole.get(globalIdx);
      double delta = deltaX[i];
      // If step would make moles negative, limit alpha
      if (delta < 0 && currentMole > 1e-15) {
        double maxAlpha = 0.9 * currentMole / (-delta);
        alpha = Math.min(alpha, maxAlpha);
      }
    }

    // Floor to prevent vanishingly small steps
    return Math.max(alpha, 1e-4);
  }

  /**
   * Solve Gibbs equilibrium using Newton-Raphson iterations with specified step size.
   *
   * @param alphaComposition Step size for composition updates
   * @return true if converged, false otherwise
   */
  public boolean solveGibbsEquilibrium(double alphaComposition) {
    converged = false;
    actualIterations = 0;
    finalConvergenceError = Double.MAX_VALUE;

    // Initialize diagnostic histories
    if (conditionNumberHistory == null) {
      conditionNumberHistory = new ArrayList<>();
    }
    if (gibbsEnergyHistory == null) {
      gibbsEnergyHistory = new ArrayList<>();
    }
    if (stepSizeHistory == null) {
      stepSizeHistory = new ArrayList<>();
    }
    if (elementBalanceErrorHistory == null) {
      elementBalanceErrorHistory = new ArrayList<>();
    }
    conditionNumberHistory.clear();
    gibbsEnergyHistory.clear();
    stepSizeHistory.clear();
    elementBalanceErrorHistory.clear();

    logger.info("Starting Gibbs equilibrium solution with Newton-Raphson iterations");
    logger.info("Maximum iterations: " + maxIterations);
    logger.info("Convergence tolerance: " + convergenceTolerance);
    logger.info("Composition step size: " + alphaComposition);
    if (useArmijoLineSearch) {
      logger.info("Armijo line search enabled: c1={}, rho={}", armijoC1, armijoRho);
    }
    if (useRegularization) {
      logger.info("Tikhonov regularization enabled: threshold={}, tau={}", regularizationThreshold, regularizationTau);
    }

    double accumulatedTemperatureChange = 0.0;
    temperatureChange = 0.0;
    SystemInterface trial = null;
    double[] rates = null;
    double target = Double.NaN;
    if (energyMode == EnergyMode.ADIABATIC && useFormationEnthalpyBalance) {
      target = formationEnthalpy(getInletStream().getThermoSystem());
      if (!Double.isFinite(target)) {
        throw new IllegalStateException("A finite formation-basis inlet enthalpy is required");
      }
      trial = system.clone();
      trial.setUseIdealGasEnthalpyOfFormation(true);
      rates = new double[system.getNumberOfComponents()];
    }

    boolean refineTrace = false;
    // Accumulate locally so publishing the diagnostic is a single volatile write per iteration.
    double accumulatedReactionEnthalpy = 0.0;
    for (int iteration = 1; iteration <= maxIterations; iteration++) {
      actualIterations = iteration;

      // Calculate current objective function values
      SystemInterface outletSystem = getOutletStream().getThermoSystem();
      calculateObjectiveFunctionValues(outletSystem);

      if (logger.isDebugEnabled()) {
        // Debug log component, Gibbs energy, enthalpy, and entropy for every iteration
        logger.debug("Iteration {} component properties:", iteration);
        for (int i = 0; i < outletSystem.getNumberOfComponents(); i++) {
          String compName = outletSystem.getComponent(i).getComponentName();
          GibbsComponent comp = componentMap.get(compName.toLowerCase());
          if (comp != null) {
            double T = outletSystem.getTemperature();
            double gibbs = comp.calculateGibbsEnergy(T, i);
            double enthalpy = comp.calculateEnthalpy(T, i);
            double entropy = comp.calculateEntropy(T, i);
            logger.debug(String.format(
                "Component: %s, GibbsEnergy: %.2f kJ/mol, Enthalpy: %.2f kJ/mol, Entropy: %.2f kJ/(mol·K)", compName,
                gibbs, enthalpy, entropy));
          }
        }

      }

      // Calculate F vector norm for convergence check
      Map<String, Double> fValues = getObjectiveFunctionValues();
      double fNorm = 0.0;
      for (Double value : fValues.values()) {
        fNorm += value * value;
      }
      fNorm = Math.sqrt(fNorm);

      logger.debug("Iteration " + iteration + ": F vector norm = " + fNorm);

      // Perform Newton-Raphson iteration step (computes Jacobian internally)
      double[] deltaX = refineTrace ? performNewtonRaphsonIteration(true) : performNewtonRaphsonIteration();

      if (deltaX == null) {
        logger.warn("Newton-Raphson iteration failed at iteration " + iteration);
        finalConvergenceError = fNorm;
        return false;
      }

      // Calculate delta vector norm
      double deltaXNorm = 0.0;
      for (double value : deltaX) {
        deltaXNorm += value * value;
      }
      deltaXNorm = Math.sqrt(deltaXNorm);

      logger.debug("Iteration " + iteration + ": Delta vector norm = " + deltaXNorm);
      logger.debug("deltaXNorm (full update vector): {}", deltaXNorm);

      if (iteration == 1) {
        G = calculateMixtureGibbsEnergy(processedComponents, outlet_mole, componentMap, system.getTemperature());
        logger.debug("Initial Gibbs energy G = " + G);
        GOLD = G;
      } else {
        GOLD = G;
        G = calculateMixtureGibbsEnergy(processedComponents, outlet_mole, componentMap, system.getTemperature());
        dG = G - GOLD;
        logger.debug("Gibbs energy change dG = " + dG);
      }

      // Record Gibbs energy for diagnostics
      gibbsEnergyHistory.add(G);

      boolean energyClosed = true;
      if (trial != null) {
        double step = formationTemperatureStep(trial, rates, target);
        energyClosed = Math.abs(step) <= ENERGY_TOLERANCE_K;
        accumulatedTemperatureChange += Math.abs(step);
        temperatureChange = accumulatedTemperatureChange;
        system.setTemperature(system.getTemperature() + step);
        system.init(3);
      } else if (energyMode == EnergyMode.ADIABATIC) {
        if (iteration == 1) {
          inletEnthalpy = calculateMixtureEnthalpy(processedComponents, outlet_mole, componentMap,
              system.getTemperature());
          enthalpyOld = inletEnthalpy;
        } else {
          outletEnthalpy = calculateMixtureEnthalpy(processedComponents, outlet_mole, componentMap,
              system.getTemperature());
          double dH;
          dH = outletEnthalpy - enthalpyOld;
          accumulatedReactionEnthalpy += dH;
          enthalpyOfReactions = accumulatedReactionEnthalpy;
          enthalpyOld = outletEnthalpy;
          double T_out = system.getTemperature() - dH * 1000 / (system.getCp("J/K"));
          dT = Math.abs(T_out - system.getTemperature());
          if (dT > 1000) {
            throw new RuntimeException(
                "Temperature change per iteration (dT) exceeded 1000 K. Please reduce the step of iteration (alphaComposition or damping factor).");
          }
          accumulatedTemperatureChange += dT;
          temperatureChange = accumulatedTemperatureChange;
          system.setTemperature(T_out);
          system.init(3);
          this.getOutletStream().getThermoSystem().setTemperature(system.getTemperature());
        }
      }

      // Check convergence (require minimum iterations for stability)
      boolean ready = energyClosed && deltaXNorm < convergenceTolerance && iteration >= minIterations;
      if (ready || iteration == maxIterations) {
        logger.info((ready ? "Converged" : "Max iterations reached") + " at iteration " + iteration
            + " with delta norm = " + deltaXNorm);
        converged = ready;
        finalConvergenceError = deltaXNorm;
        updateSystemWithNewCompositions();
        this.getOutletStream().getThermoSystem().setTemperature(system.getTemperature());
        if (!converged) {
          logger.warn(
              "Maximum number of iterations reached without convergence. Please increase the maximum number of iterations (maxIterations) and try again.");
        }
        return converged;
      }

      // Switch only after the ordinary isothermal solve meets its default step tolerance.
      // The initial 1e-6 floor helps new products enter the active set, but retaining it near
      // equilibrium overstates Newton corrections for depleted species (Colab 485).
      if (energyMode == EnergyMode.ISOTHERMAL && !useArmijoLineSearch && !useRegularization && !useAdaptiveStepSize
          && iteration >= minIterations && deltaXNorm < DEFAULT_CONVERGENCE_TOLERANCE) {
        refineTrace = true;
      }

      // Determine step size: Armijo line search, adaptive (NASA CEA-style), or fixed damping
      double effectiveAlpha = alphaComposition;
      if (useAdaptiveStepSize) {
        effectiveAlpha = calculateAdaptiveAlpha(deltaX, 1.0);
        if (iteration <= 5 || iteration % 100 == 0) {
          logger.debug("Iteration " + iteration + ": adaptive alpha = " + effectiveAlpha);
        }
      }

      // Apply Armijo backtracking line search if enabled
      if (useArmijoLineSearch) {
        double currentG = evaluateTotalGibbsEnergy();
        effectiveAlpha = armijoLineSearch(deltaX, effectiveAlpha, currentG);
      }

      // Record step size for diagnostics
      stepSizeHistory.add(effectiveAlpha);

      // Perform iteration update
      boolean updateSuccess = performIterationUpdate(deltaX, effectiveAlpha);
      if (!updateSuccess) {
        // Set final convergence error for diagnostics and throw an exception to signal failure
        logger.warn("Iteration update failed at iteration " + iteration);
        finalConvergenceError = deltaXNorm;
        throw new RuntimeException("Iteration update failed at iteration " + iteration + ", deltaXNorm=" + deltaXNorm);
      }

      // Debug logging for element balance during iterations
      SystemInterface currentOutletSystem = getOutletStream().getThermoSystem();
      calculateElementMoleBalance(currentOutletSystem, elementMoleBalanceOut, outlet_mole);
      double elementErrorNorm = 0.0;
      logger.debug("Iteration " + iteration + " element balance:");
      for (int i = 0; i < elementNames.length; i++) {
        double diff = elementMoleBalanceOut[i] - elementMoleBalanceIn[i];
        elementErrorNorm += diff * diff;
        // Always show Z element, and others only if significant differences
        if (elementNames[i].equals("Z") || Math.abs(diff) > 1e-10) {
          logger.debug(String.format("  %s: IN=%.6e, OUT=%.6e, DIFF=%.6e", elementNames[i], elementMoleBalanceIn[i],
              elementMoleBalanceOut[i], diff));
        }
      }
      elementBalanceErrorHistory.add(Math.sqrt(elementErrorNorm));

      finalConvergenceError = deltaXNorm;
    }

    // Maximum iterations reached without convergence
    logger.warn("Maximum iterations (" + maxIterations + ") reached without convergence");
    logger.warn("Final convergence error: " + finalConvergenceError);

    return false;
  }

  /**
   * Solve Gibbs equilibrium using Newton-Raphson iterations with default damping factor.
   *
   * @return true if converged, false otherwise
   */
  public boolean solveGibbsEquilibrium() {
    return solveGibbsEquilibrium(dampingComposition); // Use configured damping factor
  }
}
