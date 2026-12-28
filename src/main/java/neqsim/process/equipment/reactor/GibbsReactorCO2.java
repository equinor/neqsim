package neqsim.process.equipment.reactor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.TwoPortEquipment;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.reactor.ReactorMechanicalDesign;
import neqsim.thermo.system.SystemInterface;

/**
 * A specialized Gibbs reactor for CO2/acid gas equilibrium calculations.
 *
 * <p>
 * This two-port equipment encapsulates the reaction sequence commonly used for modeling acid gas systems containing
 * CO2, H2S, SO2, and NOx compounds. The reactor automatically selects the appropriate reaction pathway based on inlet
 * stream composition:
 * </p>
 *
 * <ul>
 * <li><b>NO2 + H2S present:</b> Single reactor handles both species</li>
 * <li><b>Oxygen present:</b> Two-stage reaction (H2S oxidation followed by SO2 processing)</li>
 * <li><b>Otherwise:</b> Single reactor with SO2 as inert</li>
 * </ul>
 *
 * <p>
 * <b>Important limitations:</b>
 * </p>
 * <ul>
 * <li>This model considers only bulk (homogeneous) phase reactions. Surface reactions, heterogeneous catalysis, and
 * interfacial phenomena are not included.</li>
 * <li>Reactions are disabled when CO2 density falls below 300 kg/m³.</li>
 * </ul>
 *
 * <p>
 * Usage example:
 * </p>
 *
 * <pre>
 * Stream feed = new Stream("feed", thermoSystem);
 * GibbsReactorCO2 reactor = new GibbsReactorCO2("acid gas reactor", feed);
 * reactor.run();
 * StreamInterface outlet = reactor.getOutletStream();
 * </pre>
 *
 * @author NeqSim Team
 * @version 1.0
 */
public class GibbsReactorCO2 extends TwoPortEquipment {

  private static final long serialVersionUID = 1L;
  /** Mechanical design basis and latest result. */
  private ReactorMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public ReactorMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new ReactorMechanicalDesign(this));
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /** Logger for this class. */
  private static final Logger logger = LogManager.getLogger(GibbsReactorCO2.class);

  /** Threshold in ppm for considering a component present in the mixture. */
  private static final double PPM_THRESHOLD = 0.01;

  /** Preserve the existing stage-two oxygen participation rule separately from the ppm routing threshold. */
  private static final double STAGE_TWO_OXYGEN_MOLE_FRACTION = 0.01;

  /** One ppm is 100 mol/s on this basis, well above the fixed Newton and species seed tolerances. */
  private static final double SOLVER_BASIS_MOL_PER_SECOND = 1.0e8;

  /** Maximum relative error in each inlet element inventory. */
  private static final double ELEMENT_TOLERANCE = 1.0e-3;

  private boolean converged;
  private boolean reactionSkipped;
  private boolean elementsBalanced;
  private Map<String, Double> elementBalanceErrors = Collections.emptyMap();

  /** Default damping factor for composition updates during iteration. */
  private static final double DEFAULT_DAMPING = 0.01;

  /** Default maximum number of iterations for convergence. */
  private static final int DEFAULT_MAX_ITERATIONS = 15000;

  /** Default convergence tolerance for the reactor. */
  private static final double DEFAULT_TOLERANCE = 1e-3;

  /** Default inert components for CO2/acid gas systems. */
  private static final String[] DEFAULT_INERT_COMPONENTS = {"CO", "COS", "CO2", "ammonia", "hydrogen", "N2O3",
      "nitrogen", "N2H4", "N2O"};

  /** Minimum CO2 density (kg/m³) required for bulk phase reactions to proceed. */
  private static final double MIN_CO2_DENSITY = 300.0;

  /**
   * Creates a new GibbsReactorCO2 with the specified name.
   *
   * @param name the equipment name
   */
  public GibbsReactorCO2(String name) {
    super(name);
  }

  /**
   * Creates a new GibbsReactorCO2 with the specified name and inlet stream.
   *
   * @param name the equipment name
   * @param inlet the inlet stream
   */
  public GibbsReactorCO2(String name, StreamInterface inlet) {
    super(name, inlet);
  }

  /**
   * Reports the last reaction solve separately from the low-density bypass.
   *
   * @return true only when all stages converged and the published outlet passed the element audit
   */
  public boolean hasConverged() {
    return converged;
  }

  /**
   * Check whether the latest feed bypassed the reaction calculation.
   *
   * @return true for a low-density or zero-flow bypass
   */
  public boolean isReactionSkipped() {
    return reactionSkipped;
  }

  /**
   * Check conservation independently of the Newton stopping criterion.
   *
   * @return true if each supported element balanced within 0.1 percent of its inlet amount
   */
  public boolean isElementBalanceSatisfied() {
    return elementsBalanced;
  }

  /**
   * Get signed outlet minus inlet rates after restoring the physical flow and flashing the outlet.
   *
   * @return residuals in mol/s by Gibbs database element, empty if no reaction result was audited
   */
  public Map<String, Double> getElementBalanceErrors() {
    return elementBalanceErrors == null ? Collections.emptyMap() : Collections.unmodifiableMap(elementBalanceErrors);
  }

  /**
   * Run the selected chemistry on a normalized feed copy, then audit the outlet on its physical basis.
   *
   * @param id calculation identifier
   * @throws IllegalArgumentException for a negative or non-finite inlet mass rate
   */
  @Override
  public void run(UUID id) {
    converged = false;
    reactionSkipped = false;
    elementsBalanced = false;
    elementBalanceErrors = Collections.emptyMap();
    StreamInterface inlet = getInletStream();
    if (inlet == null) {
      logger.warn("Cannot run GibbsReactorCO2 '{}': inlet stream is null", getName());
      return;
    }

    double massRate = inlet.getFlowRate("kg/hr");
    if (!Double.isFinite(massRate) || massRate < 0.0) {
      throw new IllegalArgumentException("GibbsReactorCO2 requires a finite, nonnegative inlet mass rate");
    }
    if (massRate == 0.0 || getCO2Density(inlet) < MIN_CO2_DENSITY) {
      reactionSkipped = true;
      getOutletStream().setThermoSystem(inlet.getThermoSystem().clone());
      getOutletStream().run(id);
      return;
    }

    // Fixed molar seeds and step tolerances in the homogeneous solver must not depend on pipeline throughput.
    SystemInterface working = inlet.getThermoSystem().clone();
    working.setTotalFlowRate(SOLVER_BASIS_MOL_PER_SECOND, "mole/sec");
    Stream normalized = new Stream("Normalized CO2 feed", working);
    normalized.run();
    double no2ppm = getComponentPpm(inlet, "NO2");
    boolean combined = hasSignificantConcentration(no2ppm)
        && hasSignificantConcentration(getComponentPpm(inlet, "H2S"));
    boolean firstStageConverged = true;
    GibbsReactor last;
    if (!combined && hasSignificantConcentration(getComponentPpm(inlet, "oxygen"))) {
      GibbsReactor first = createH2SReactor(normalized, no2ppm);
      first.run();
      firstStageConverged = first.hasConverged();
      last = createSO2Reactor(first.getOutletStream());
    } else {
      last = createConfiguredReactor("Primary Reactor", normalized);
      if (!combined) {
        last.setComponentAsInert("SO2");
      }
    }
    last.run();

    SystemInterface outlet = last.getOutletStream().getThermoSystem().clone();
    outlet.setTotalFlowRate(massRate, "kg/hr");
    getOutletStream().setThermoSystem(outlet);
    getOutletStream().run(id);
    elementsBalanced = checkElements(last, inlet.getThermoSystem(), getOutletStream().getThermoSystem());
    converged = firstStageConverged && last.hasConverged() && elementsBalanced;
    if (!converged) {
      logger.warn(
          "GibbsReactorCO2 '{}' returned a diagnostic outlet. Stages converged={}, elements balanced={}, "
              + "residuals (mol/s)={}",
          getName(), firstStageConverged && last.hasConverged(), elementsBalanced, elementBalanceErrors);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    run(UUID.randomUUID());
  }

  /**
   * Audit actual stream inventories using the same atom counts as the solver.
   *
   * @param reactor last reactor with the initialized Gibbs database
   * @param feed physical feed
   * @param outlet published physical outlet
   * @return whether every element satisfies the relative balance
   */
  private boolean checkElements(GibbsReactor reactor, SystemInterface feed, SystemInterface outlet) {
    String[] names = reactor.getElementNames();
    double[] before = new double[names.length];
    double[] after = new double[names.length];
    reactor.calculateElementMoleBalance(feed, before, inventory(feed));
    reactor.calculateElementMoleBalance(outlet, after, inventory(outlet));
    Map<String, Double> residuals = new LinkedHashMap<>();
    boolean balanced = true;
    for (int i = 0; i < names.length; i++) {
      double residual = after[i] - before[i];
      residuals.put(names[i], residual);
      balanced &= Double.isFinite(residual) && Math.abs(residual) <= ELEMENT_TOLERANCE * Math.abs(before[i]);
    }
    elementBalanceErrors = residuals;
    return balanced;
  }

  /**
   * Collect bulk component rates in stream order.
   *
   * @param fluid actual process fluid
   * @return component inventories in mol/s
   */
  private List<Double> inventory(SystemInterface fluid) {
    List<Double> rates = new ArrayList<>(fluid.getNumberOfComponents());
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      rates.add(fluid.getComponent(i).getNumberOfmoles());
    }
    return rates;
  }

  /**
   * Creates and configures a reactor for H2S oxidation (first stage).
   *
   * @param inlet the inlet stream
   * @param no2ppm NO2 concentration in ppm
   * @return configured H2S reactor
   */
  private GibbsReactor createH2SReactor(StreamInterface inlet, double no2ppm) {
    GibbsReactor reactor = createConfiguredReactor("H2S Oxidation Reactor", inlet);

    // Additional inerts for H2S oxidation stage
    reactor.setComponentAsInert("sulfuric acid");
    reactor.setComponentAsInert("NH4HSO4");
    reactor.setComponentAsInert("SO3");

    // SO2 is inert if no significant NO2 present
    if (!hasSignificantConcentration(no2ppm)) {
      reactor.setComponentAsInert("SO2");
    }

    // If SO2 is present, H2S reactions are suppressed
    double so2ppm = getComponentPpm(inlet, "SO2");
    if (hasSignificantConcentration(so2ppm)) {
      reactor.setComponentAsInert("H2S");
    }

    return reactor;
  }

  /**
   * Creates and configures a reactor for SO2 processing (second stage).
   *
   * @param h2sOutlet the outlet stream from the H2S reactor
   * @return configured SO2 reactor
   */
  private GibbsReactor createSO2Reactor(StreamInterface h2sOutlet) {
    GibbsReactor reactor = createConfiguredReactor("SO2 Processing Reactor", h2sOutlet);

    // Configure based on remaining oxygen content
    double outletOxygenFraction = getComponentMoleFraction(h2sOutlet, "oxygen");

    if (outletOxygenFraction > STAGE_TWO_OXYGEN_MOLE_FRACTION) {
      reactor.setComponentAsInert("SO2");
    } else {
      reactor.setComponentAsInert("oxygen");
      reactor.setComponentAsInert("SO2");
    }

    return reactor;
  }

  /**
   * Creates a GibbsReactor with standard configuration for acid gas systems.
   *
   * @param name the reactor name
   * @param inlet the inlet stream
   * @return configured reactor with default settings and inert components
   */
  private GibbsReactor createConfiguredReactor(String name, StreamInterface inlet) {
    GibbsReactor reactor = new GibbsReactor(name, inlet);
    reactor.setUseAllDatabaseSpecies(false);
    reactor.setReconcileCompositionBeforeFugacity(true);
    reactor.setDampingComposition(DEFAULT_DAMPING);
    reactor.setMaxIterations(DEFAULT_MAX_ITERATIONS);
    reactor.setConvergenceTolerance(DEFAULT_TOLERANCE);
    reactor.setEnergyMode(GibbsReactor.EnergyMode.ISOTHERMAL);
    setDefaultInertComponents(reactor);
    return reactor;
  }

  /**
   * Sets the default list of inert components on a reactor.
   *
   * @param reactor the reactor to configure
   */
  private void setDefaultInertComponents(GibbsReactor reactor) {
    for (String component : DEFAULT_INERT_COMPONENTS) {
      reactor.setComponentAsInert(component);
    }
  }

  /**
   * Gets the concentration of a component in ppm (parts per million).
   *
   * @param stream the stream to query
   * @param componentName the component name
   * @return concentration in ppm, or 0.0 if component not found
   */
  private double getComponentPpm(StreamInterface stream, String componentName) {
    return getComponentMoleFraction(stream, componentName) * 1e6;
  }

  /**
   * Gets the mole fraction of a component in a stream.
   *
   * @param stream the stream to query
   * @param componentName the component name
   * @return mole fraction, or 0.0 if component not found
   */
  private double getComponentMoleFraction(StreamInterface stream, String componentName) {
    try {
      return stream.getThermoSystem().getComponent(componentName).getz();
    } catch (Exception e) {
      return 0.0;
    }
  }

  /**
   * Checks if a concentration exceeds the significance threshold.
   *
   * @param ppm concentration in ppm
   * @return true if concentration is above threshold
   */
  private boolean hasSignificantConcentration(double ppm) {
    return ppm > PPM_THRESHOLD;
  }

  /**
   * Gets the density of CO2 in the stream.
   *
   * <p>
   * This method calculates the CO2 density by running a thermodynamic flash calculation on a cloned system. If CO2 is
   * not present or an error occurs, returns 0.0.
   * </p>
   *
   * @param stream the stream to query
   * @return CO2 density in kg/m³, or 0.0 if CO2 is not present or calculation fails
   */
  private double getCO2Density(StreamInterface stream) {
    try {
      SystemInterface system = stream.getThermoSystem();
      if (system.getComponent("CO2") == null) {
        return 0.0;
      }
      // Return the overall fluid density as a proxy for CO2-rich phase density
      return system.getDensity("kg/m3");
    } catch (Exception e) {
      logger.debug("Could not calculate CO2 density: {}", e.getMessage());
      return 0.0;
    }
  }
}
