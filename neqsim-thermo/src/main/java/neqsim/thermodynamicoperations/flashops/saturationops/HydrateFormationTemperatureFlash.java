package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.commons.math3.analysis.solvers.BrentSolver;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.flashops.CO2BrinePhaseEquilibrium;
import neqsim.thermodynamicoperations.flashops.ReactiveCO2BrinePhaseEquilibrium;

/**
 * HydrateFormationTemperatureFlash class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class HydrateFormationTemperatureFlash extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(HydrateFormationTemperatureFlash.class);
  /** Maximum absolute mole-fraction error accepted for a non-reactive electrolyte fluid. */
  private static final double INVENTORY_TOLERANCE = 1.0e-9;
  /** 0 for automatic selection, 1 for sI, 2 for sII, 3 for sH. */
  private final int requestedStructure;
  /** Snapshot of the last calculation; null before the first run. */
  private volatile HydrateEquilibriumDiagnostics diagnostics;
  /** Stability evidence from the latest CO2/brine fluid evaluation. */
  private double minimumCo2TrialDistance = Double.NaN;

  /** Optional continuation of the supercooled fluid branch. */
  private volatile boolean fluidReferenceOnly;
  /** Per-search water chemical potential evaluator. */
  private transient HydrateWaterReference waterReference;
  /** Latest selection on the caller's system. */
  private volatile boolean iceReference;

  /**
   * Restricts the search to the fluid water reference, including metastable supercooled solutions. Configure this
   * option before starting the operation.
   *
   * @param enabled true to disable ice comparison, false for automatic selection (default)
   */
  public void setFluidReferenceOnly(boolean enabled) {
    fluidReferenceOnly = enabled;
  }

  /**
   * Indicates which coordinate the search varies.
   *
   * @return true for a pressure search at fixed temperature
   */
  protected boolean solvesPressure() {
    return false;
  }

  /** True when the last run reached the hydrate equilibrium condition. */
  private volatile boolean converged = false;
  /** Water fugacity residual of the last run. */
  private volatile double lastResidual = Double.NaN;
  /** Residual accepted when the converged root is re-checked from a clean phase split. */
  private static final double VERIFICATION_TOLERANCE = 1.0e-3;

  /**
   * Constructor for HydrateFormationTemperatureFlash.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   */
  public HydrateFormationTemperatureFlash(SystemInterface system) {
    this(system, 0);
  }

  /**
   * Creates a temperature solve restricted to the specified hydrate lattices.
   * 
   * @param system fluid system
   * @param structure 0 for automatic selection, 1 for sI, 2 for sII or 3 for sH
   * @throws IllegalArgumentException if the gas has more than 0.1 mol% of a component without own hydrate parameters
   */
  public HydrateFormationTemperatureFlash(SystemInterface system, int structure) {
    super(system);
    requestedStructure = structure;
    checkHydrateParameters(system);
  }

  /**
   * Refuses fluids with SF6, R12 or R134a. Their hydrate parameters in the component database are copies of those of
   * H2S, so a result would be for another gas.
   *
   * @param system fluid system
   * @throws IllegalArgumentException if the gas has more than 0.1 mol% of such a component
   */
  private static void checkHydrateParameters(SystemInterface system) {
    double dryMoles = 0.0;
    for (int i = 0; i < system.getPhase(0).getNumberOfComponents(); i++) {
      if (!"water".equals(system.getPhase(0).getComponent(i).getComponentName())) {
        dryMoles += system.getPhase(0).getComponent(i).getNumberOfmoles();
      }
    }
    for (String name : new String[] {"SF6", "R12", "R134a"}) {
      if (system.getPhase(0).hasComponent(name)
          && system.getPhase(0).getComponent(name).getNumberOfmoles() > 1.0e-3 * dryMoles) {
        throw new IllegalArgumentException("There are no hydrate parameters for " + name
            + ". A hydrate temperature or pressure cannot be calculated for this fluid");
      }
    }
  }

  /**
   * Initializes diagnostic defaults when an older pressure flash has no temperature-flash class data.
   */
  private void readObjectNoData() {
    minimumCo2TrialDistance = Double.NaN;
    lastResidual = Double.NaN;
  }

  /**
   * stop.
   */
  public void stop() {
    system = null;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalArgumentException if pressure, initial temperature or water inventory is not positive and finite
   * @throws IllegalStateException if a non-reactive electrolyte fluid evaluation fails conservation or phase checks
   */
  @Override
  public void run() {
    diagnostics = null;
    iceReference = false;
    minimumCo2TrialDistance = Double.NaN;
    converged = false;
    lastResidual = Double.NaN;
    validateInput();
    if (system instanceof neqsim.thermo.system.SystemPitzer) {
      PitzerHydrateFlash flash = new PitzerHydrateFlash((neqsim.thermo.system.SystemPitzer) system, solvesPressure());
      flash.setStructure(requestedStructure);
      flash.run();
      converged = flash.isConverged();
      lastResidual = -Math.expm1(flash.getResidual());
      diagnostics = new HydrateEquilibriumDiagnostics(system, converged, lastResidual, Double.NaN);
      return;
    }
    waterReference = new HydrateWaterReference();
    boolean originalMultiPhaseCheck = system.doMultiPhaseCheck();
    ensureHydratePhase(system);
    // Enable multi-phase check to properly handle systems with water+MEG+hydrocarbons+electrolytes
    // This ensures proper phase separation (gas, aqueous, hydrocarbon liquid)
    system.setMultiPhaseCheck(true);
    SystemInterface input = system.clone();
    try {
      ComponentHydrate host = (ComponentHydrate) system.getPhases()[4].getComponent("water");
      host.setHydrateStructure(0);
      host.setRequestedStructure(requestedStructure);
      if (solvesPressure()) {
        runPressureIterations(input);
      } else {
        runTemperatureIterations(input);
      }
      if (!converged) {
        restoreComponentInventory(input);
      }
    } catch (RuntimeException ex) {
      converged = false;
      if (diagnostics == null) {
        diagnostics = new HydrateEquilibriumDiagnostics(system, false, lastResidual, minimumCo2TrialDistance);
      }
      if (solvesPressure()) {
        system.setPressure(input.getPressure());
      }
      restoreComponentInventory(input);
      if (!solvesPressure()) {
        system.setTemperature(Double.NaN);
      }
      throw ex;
    } finally {
      waterReference = null;
      ((ComponentHydrate) system.getPhases()[4].getComponent("water")).setRequestedStructure(0);
      system.setMultiPhaseCheck(originalMultiPhaseCheck);
    }
  }

  /**
   * Adds the incipient hydrate phase when the caller has not called {@code setHydrateCheck(true)}.
   *
   * <p>
   * The hydrate operations read the hydrate phase in slot 4. Without it they failed with an unrelated "can not return
   * phase number 4" error, whereas the Pitzer route already prepared the phase itself.
   * </p>
   *
   * @param system fluid system to prepare
   */
  static void ensureHydratePhase(SystemInterface system) {
    neqsim.thermo.phase.PhaseInterface[] phases = system.getPhases();
    boolean hasHydratePhase = phases != null && phases.length >= 5 && phases[4] instanceof PhaseHydrate;
    if (!system.getHydrateCheck() || !hasHydratePhase) {
      system.setHydrateCheck(true);
    }
  }

  /**
   * Rejects an undefined hydrate-water equilibrium before changing the fluid or phase options.
   *
   * @throws IllegalArgumentException if pressure, initial temperature or the amount of water is invalid
   */
  private void validateInput() {
    if (requestedStructure < 0 || requestedStructure > 3) {
      throw new IllegalArgumentException("Hydrate structure must be 0 (automatic), 1 (sI), 2 (sII) or 3 (sH)");
    }
    if (!Double.isFinite(system.getPressure()) || !(system.getPressure() > 0.0)) {
      throw new IllegalArgumentException("Hydrate temperature requires positive finite absolute pressure");
    }
    if (!Double.isFinite(system.getTemperature()) || !(system.getTemperature() > 0.0)) {
      throw new IllegalArgumentException("Hydrate temperature requires a positive finite initial temperature");
    }
    if (!system.getPhase(0).hasComponent("water")) {
      throw new IllegalArgumentException("Hydrate temperature requires a positive finite water inventory");
    }
    double waterMoles = system.getPhase(0).getComponent("water").getNumberOfmoles();
    if (!Double.isFinite(waterMoles) || !(waterMoles > 0.0)) {
      throw new IllegalArgumentException("Hydrate temperature requires a positive finite water inventory");
    }
  }

  /**
   * Returns immutable convergence, phase identity, stability and conservation evidence.
   *
   * @return the most recent diagnostic snapshot, or null before a run
   */
  public HydrateEquilibriumDiagnostics getDiagnostics() {
    return diagnostics;
  }

  /**
   * Restore input species amounts after a failed search without retaining a corrupted phase split.
   *
   * @param reference input fluid before the search
   */
  private void restoreComponentInventory(SystemInterface reference) {
    double failedTemperature = system.getTemperature();
    system.setTemperature(reference.getTemperature());
    double[] componentMoles = new double[reference.getNumberOfComponents()];
    for (int component = 0; component < componentMoles.length; component++) {
      componentMoles[component] = reference.getPhase(0).getComponent(component).getNumberOfmoles();
    }
    system.setBeta(0.5);
    system.setMolarFlowRates(componentMoles);
    system.setTemperature(failedTemperature);
  }

  /**
   * Captures species amounts on the non-reactive electrolyte route.
   *
   * @param target input
   * @return conserved inventory or null
   */
  private static double[] inventory(SystemInterface target) {
    double[] conservedMoles = null;
    if (!target.isChemicalSystem() && target.hasIons()) {
      conservedMoles = new double[target.getPhase(0).getNumberOfComponents()];
      for (int component = 0; component < conservedMoles.length; component++) {
        conservedMoles[component] = target.getPhase(0).getComponent(component).getNumberOfmoles();
      }
    }

    return conservedMoles;
  }

  /**
   * Evaluates the same hydrate-water equality on a search or verification state.
   *
   * @param target flashed system
   * @return dimensionless fugacity residual
   */
  private double residual(SystemInterface target) {
    double water = target.getPhase(findWaterPhaseIndex(target)).getFugacity("water");
    double ice = fluidReferenceOnly ? Double.POSITIVE_INFINITY : waterReference.iceFugacity(target);
    double hydrate = target.getPhase(4).getFugacity("water");
    if (!(water > 0.0) || !Double.isFinite(water) || !(ice > 0.0) || !(hydrate > 0.0) || !Double.isFinite(hydrate)) {
      return Double.NaN;
    }
    if (target == system) {
      iceReference = ice < water;
    } else if (iceReference != (ice < water) && Math.abs(ice / water - 1.0) > 1.0e-6) {
      return Double.NaN;
    }
    return 1.0 - hydrate / Math.min(water, ice);
  }

  /** Checks the supported ice and hexagonal-hydrate ranges before publishing a boundary. */
  private void validateBoundaryDomain() {
    PhaseHydrate hydrate = (PhaseHydrate) system.getPhases()[4];
    if (converged && hydrate.getStableHydrateStructure() == 3) {
      hydrate.getStructureH().checkDomain(system.getTemperature(), system.getPressure());
    }
    if (converged && iceReference && (system.getTemperature() < 240.0 || system.getPressure() > 2000.0)) {
      converged = false;
      throw new IllegalStateException(
          "Hydrate ice Ih boundary outside the supported onset domain " + "(minimum 240 K, maximum 2000 bara)");
    }
  }

  /**
   * Runs a pressure search with a multiplicatively expanded bracket.
   *
   * @param input untouched feed for independent verification
   */
  private void runPressureIterations(SystemInterface input) {
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    double[] conservedMoles = inventory(system);
    double minimum = 0.01;
    double maximum = 5000.0;
    double seed = Math.max(minimum, Math.min(maximum, system.getPressure()));
    double initial = pressureResidual(seed, ops, conservedMoles);
    double root = seed;
    lastResidual = initial;
    if (Math.abs(initial) > 1e-9) {
      double trial = seed;
      double value = initial;
      double previous = seed;
      double previousValue = initial;
      while (Math.signum(initial) == Math.signum(value)) {
        double next = initial > 0.0 ? Math.max(minimum, trial / 1.6) : Math.min(maximum, trial * 1.6);
        if (next == trial) {
          throw new IllegalStateException("No bracket for hydrate pressure at " + system.getTemperature() + " K");
        }
        previous = trial;
        previousValue = value;
        trial = next;
        value = pressureResidual(trial, ops, conservedMoles);
      }
      final double first = previous;
      final double firstValue = previousValue;
      final double second = trial;
      final double secondValue = value;
      root = new BrentSolver(1e-9).solve(80, pressure -> {
        if (pressure == first) {
          return firstValue;
        }
        if (pressure == second) {
          return secondValue;
        }
        return pressureResidual(pressure, ops, conservedMoles);
      }, Math.min(first, second), Math.max(first, second));
      // Brent can return an earlier trial. Only reflash if the live fluid is at a different pressure.
      if (root != system.getPressure()) {
        pressureResidual(root, ops, conservedMoles);
      }
    }
    converged = Math.abs(lastResidual) <= 1e-6 && reproducesEquilibrium(input, system.getTemperature(), root);
    validateBoundaryDomain();
    diagnostics = new HydrateEquilibriumDiagnostics(system, converged, lastResidual, minimumCo2TrialDistance,
        iceReference);
    if (!converged) {
      throw new IllegalStateException("Unverified hydrate pressure at " + system.getTemperature() + " K");
    }
  }

  /**
   * Re-evaluates the fluid and guest fugacities at a trial pressure.
   *
   * @param pressure trial in bar absolute
   * @param ops fluid operations
   * @param conservedMoles optional inventory
   * @return finite dimensionless residual
   */
  private double pressureResidual(double pressure, ThermodynamicOperations ops, double[] conservedMoles) {
    system.setPressure(pressure);
    updateFluidAndHydrate(ops, conservedMoles);
    double value = residual(system);
    if (!Double.isFinite(value)) {
      throw new IllegalStateException("Invalid hydrate residual at " + pressure + " bara");
    }
    lastResidual = value;
    return value;
  }

  /**
   * Iterates hydrate-water fugacity equality while checking the conserved electrolyte feed.
   *
   * @param input untouched feed for independent verification
   */
  private void runTemperatureIterations(SystemInterface input) {
    double[] conservedMoles = inventory(system);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    system.getPhase(4).getComponent("water").setx(1.0);

    int iter = 0;
    int maxIterations = 50;
    double tolerance = 1e-6;
    // Ice-reference residuals can be flatter near the root. Refine them further to
    // retain temperature reproducibility without increasing the work of ordinary fluid-water solves.
    double iceIterationTolerance = 1e-7;

    double temp = system.getTemperature();
    temp = Math.max(150.0, Math.min(350.0, temp));
    system.setTemperature(temp);
    double oldTemp = temp;
    double oldOldTemp = temp;
    double diff = 0.0;
    double oldDiff = 0.0;
    double oldOldDiff = 0.0;
    double lowerTemperature = Double.NaN;
    double lowerResidual = Double.NaN;
    double upperTemperature = Double.NaN;
    double upperResidual = Double.NaN;

    // Initial flash to get starting fugacities
    updateFluidAndHydrate(ops, conservedMoles);

    diff = residual(system);

    do {
      if (Math.abs(diff) <= (iceReference ? iceIterationTolerance : tolerance)) {
        break;
      }
      iter++;
      if (diff > 0.0) {
        lowerTemperature = temp;
        lowerResidual = diff;
      } else if (diff < 0.0) {
        upperTemperature = temp;
        upperResidual = diff;
      }
      oldOldTemp = oldTemp;
      oldTemp = temp;
      oldOldDiff = oldDiff;
      oldDiff = diff;

      // Calculate temperature step using secant method when possible
      double dT;
      if (iter == 1) {
        // The first trial supplies the second residual required by the secant step.
        // Positive residual is below the hydrate boundary and must warm the trial.
        dT = -diff * 5.0;
        if (Math.abs(dT) > 10.0) {
          dT = Math.signum(dT) * 10.0;
        }
      } else {
        // Secant method for faster convergence
        double dDiffdT = (oldDiff - oldOldDiff) / (oldTemp - oldOldTemp);
        if (Double.isFinite(dDiffdT) && Math.abs(dDiffdT) > 1e-10) {
          dT = oldDiff / dDiffdT;
          // Limit step size
          if (Math.abs(dT) > 10.0) {
            dT = Math.signum(dT) * 10.0;
          }
        } else {
          dT = -diff * 3.0;
          if (Math.abs(dT) > 5.0) {
            dT = Math.signum(dT) * 5.0;
          }
        }
      }

      // Handle NaN
      if (!Double.isFinite(dT)) {
        dT = diff > 0.0 ? -5.0 : 5.0;
      }

      // Update temperature
      temp = system.getTemperature() - dT;

      // Once opposite signs have been evaluated, retain the root bracket.
      boolean bracketed = Double.isFinite(lowerTemperature) && Double.isFinite(upperTemperature)
          && lowerTemperature < upperTemperature;
      if (bracketed) {
        temp = nextBracketedTemperature(temp, lowerTemperature, lowerResidual, upperTemperature, upperResidual,
            iter > 2 && Math.abs(oldDiff) > 0.5 * Math.abs(oldOldDiff));
      }

      // Ensure temperature stays in reasonable range (150K to 350K)
      if (temp < 150.0) {
        temp = 150.0;
      }
      if (temp > 350.0) {
        temp = 350.0;
      }

      system.setTemperature(temp);

      // Perform flash and update fugacities
      updateFluidAndHydrate(ops, conservedMoles);

      // Calculate new difference
      diff = residual(system);

      // Check for oscillation and dampen if needed. A bracket already guards the search.
      if (!bracketed && iter > 3 && Math.abs(diff) > Math.abs(oldDiff) * 1.1) {
        // Oscillating - take smaller step
        temp = (oldTemp + temp) / 2.0;
        system.setTemperature(temp);
        updateFluidAndHydrate(ops, conservedMoles);
        diff = residual(system);
      }

      if (logger.isDebugEnabled()) {
        logger.debug("Hydrate T iter {}: T={} K, diff={}", iter, temp, diff);
      }

    } while (Math.abs(diff) > (iceReference ? iceIterationTolerance : tolerance) && iter < maxIterations);

    lastResidual = diff;
    converged = Double.isFinite(diff) && Math.abs(diff) <= tolerance;

    if (converged && !reproducesEquilibrium(input, system.getTemperature(), system.getPressure())) {
      logger.error(
          "Hydrate equilibrium at {} bara could not be verified from an independent fluid flash at {} K. "
              + "The residual was satisfied by a degenerate phase split, not by a hydrate equilibrium.",
          system.getPressure(), system.getTemperature());
      converged = false;
    }

    validateBoundaryDomain();
    diagnostics = new HydrateEquilibriumDiagnostics(system, converged, lastResidual, minimumCo2TrialDistance,
        iceReference);
    if (!converged) {
      // Leaving the system at whatever temperature the last step reached is worse than failing:
      // it is a plausible-looking number that can land on either side of the true boundary. NaN
      // makes the failure impossible to mistake for a result, and matches the check that
      // ThermodynamicOperations.hydrateFormationTemperature already performs.
      logger.error(
          "Hydrate formation temperature did not converge at {} bara after {} iterations "
              + "(residual {}). Reporting NaN instead of the last iterate {} K.",
          system.getPressure(), iter, diff, temp);
      system.setTemperature(Double.NaN);
      if (CO2BrinePhaseEquilibrium.isApplicable(system)) {
        throw new IllegalStateException("CO2/brine hydrate temperature did not converge: residual=" + diff);
      }
    }
  }

  /**
   * Selects the next trial temperature inside a bracket of the hydrate boundary.
   *
   * <p>
   * The secant step is kept wherever it falls inside the bracket, because it converges superlinearly near the root,
   * where it lies close to one end. The bracket is halved when the last step did not halve the residual, so that a flat
   * or discontinuous residual cannot hold the search at one end.
   * </p>
   *
   * @param secant temperature proposed by the secant step in kelvin
   * @param lower lower bracket temperature in kelvin
   * @param lowerResidual residual at the lower temperature
   * @param upper upper bracket temperature in kelvin
   * @param upperResidual residual at the upper temperature, of opposite sign
   * @param slowProgress whether the last step failed to halve the residual
   * @return temperature strictly inside the bracket in kelvin
   */
  static double nextBracketedTemperature(double secant, double lower, double lowerResidual, double upper,
      double upperResidual, boolean slowProgress) {
    double middle = lower + 0.5 * (upper - lower);
    if (slowProgress) {
      return middle;
    }
    if (secant > lower && secant < upper) {
      return secant;
    }
    double interpolated = lower + (upper - lower) * lowerResidual / (lowerResidual - upperResidual);
    return interpolated > lower && interpolated < upper ? interpolated : middle;
  }

  /**
   * Check whether the last {@link #run()} reached the hydrate equilibrium condition.
   *
   * @return true when the water fugacity residual converged within tolerance
   */
  public boolean isConverged() {
    return converged;
  }

  /**
   * Get the water fugacity residual of the last {@link #run()}.
   *
   * @return the final value of {@code 1 - f_hydrate(water) / f_reference(water)}
   */
  public double getLastResidual() {
    return lastResidual;
  }

  /**
   * Evaluates the fluid and hydrate reference and rejects an invalid electrolyte inventory.
   *
   * @param ops fluid flash operations
   * @param conservedMoles input component amounts, or null when this operation does not own species conservation
   */
  private void updateFluidAndHydrate(ThermodynamicOperations ops, double[] conservedMoles) {
    if (CO2BrinePhaseEquilibrium.isApplicable(system)) {
      CO2BrinePhaseEquilibrium fluidFlash = new CO2BrinePhaseEquilibrium(system);
      fluidFlash.run();
      minimumCo2TrialDistance = fluidFlash.getMinimumTrialDistance();
    } else if (ReactiveCO2BrinePhaseEquilibrium.isApplicable(system)) {
      ReactiveCO2BrinePhaseEquilibrium fluidFlash = new ReactiveCO2BrinePhaseEquilibrium(system);
      fluidFlash.run();
      minimumCo2TrialDistance = fluidFlash.getMinimumTrialDistance();
    } else {
      ops.TPflash();
    }
    setFug();
    system.getPhase(4).getComponent("water").setx(1.0);
    validateFluidInventory(system, conservedMoles);
  }

  /**
   * Validate the same conserved-fluid contract in an iteration or an independent verification flash.
   *
   * @param target flashed fluid
   * @param conservedMoles input species amounts, or null for a reactive or non-electrolyte fluid
   */
  private static void validateFluidInventory(SystemInterface target, double[] conservedMoles) {
    if (conservedMoles == null) {
      return;
    }
    double totalMoles = 0.0;
    for (double moles : conservedMoles) {
      if (!Double.isFinite(moles) || moles < 0.0) {
        throw new IllegalStateException("Hydrate fluid inventory has an invalid input component amount");
      }
      totalMoles += moles;
    }
    if (!(totalMoles > 0.0) || !Double.isFinite(totalMoles) || !Double.isFinite(target.getTotalNumberOfMoles())
        || Math.abs(target.getTotalNumberOfMoles() / totalMoles - 1.0) > INVENTORY_TOLERANCE) {
      throw new IllegalStateException("Hydrate fluid inventory failed total-mole conservation");
    }
    double betaSum = 0.0;
    for (int phase = 0; phase < target.getNumberOfPhases(); phase++) {
      double beta = target.getBeta(phase);
      if (!Double.isFinite(beta) || beta < 0.0 || beta > 1.0) {
        throw new IllegalStateException("Hydrate fluid inventory has an invalid phase fraction: " + beta);
      }
      betaSum += beta;
      double compositionSum = 0.0;
      for (int component = 0; component < conservedMoles.length; component++) {
        ComponentInterface species = target.getPhase(phase).getComponent(component);
        double x = species.getx();
        if (!Double.isFinite(x) || x < 0.0 || x > 1.0) {
          throw new IllegalStateException("Hydrate fluid inventory has an invalid composition for "
              + species.getComponentName() + " in phase " + phase);
        }
        compositionSum += x;
        if ((species.getIonicCharge() != 0 || species.isIsIon())
            && target.getPhase(phase).getType() != PhaseType.AQUEOUS && x > 1.0e-12) {
          throw new IllegalStateException(
              "Hydrate fluid inventory has an ion outside the aqueous phase: " + species.getComponentName());
        }
      }
      if (Math.abs(compositionSum - 1.0) > INVENTORY_TOLERANCE) {
        throw new IllegalStateException("Hydrate fluid inventory has an unnormalized composition in phase " + phase);
      }
    }
    if (Math.abs(betaSum - 1.0) > INVENTORY_TOLERANCE) {
      throw new IllegalStateException("Hydrate fluid inventory has unnormalized phase fractions: " + betaSum);
    }
    for (int component = 0; component < conservedMoles.length; component++) {
      double expected = conservedMoles[component] / totalMoles;
      double recovered = 0.0;
      for (int phase = 0; phase < target.getNumberOfPhases(); phase++) {
        recovered += target.getBeta(phase) * target.getPhase(phase).getComponent(component).getx();
      }
      double overall = target.getPhase(0).getComponent(component).getz();
      if (!Double.isFinite(overall) || Math.abs(overall - expected) > INVENTORY_TOLERANCE
          || Math.abs(recovered - expected) > INVENTORY_TOLERANCE) {
        throw new IllegalStateException(
            "Hydrate fluid inventory failed for " + target.getPhase(0).getComponent(component).getComponentName()
                + ": expected=" + expected + ", overall=" + overall + ", recovered=" + recovered);
      }
    }
  }

  /**
   * Find the gas phase index of a system.
   *
   * @param target the system to inspect
   * @return the index of the gas phase, or 0 if no gas phase found
   */
  private static int findGasPhaseIndex(SystemInterface target) {
    for (int i = 0; i < target.getNumberOfPhases(); i++) {
      if (target.getPhase(i).getType() == neqsim.thermo.phase.PhaseType.GAS) {
        return i;
      }
    }
    // Fallback to phase 0 if no gas phase found
    return 0;
  }

  /**
   * Find the aqueous phase index of a system (phase with highest water content).
   *
   * @param target the system to inspect
   * @return the index of the aqueous phase, or -1 if no aqueous phase found
   */
  private static int findAqueousPhaseIndex(SystemInterface target) {
    int aqueousIndex = -1;
    double maxWaterFraction = 0.0;

    for (int i = 0; i < target.getNumberOfPhases(); i++) {
      if (target.getPhase(i).hasComponent("water")) {
        double waterFraction = target.getPhase(i).getComponent("water").getx();
        if (waterFraction > maxWaterFraction && waterFraction > 0.3) {
          maxWaterFraction = waterFraction;
          aqueousIndex = i;
        }
      }
    }
    return aqueousIndex;
  }

  /**
   * Find the best phase index for water fugacity comparison in hydrate equilibrium of a system.
   *
   * @param target the system to inspect
   * @return the phase index to use for water fugacity
   */
  static int findWaterPhaseIndex(SystemInterface target) {
    int aqueousIndex = findAqueousPhaseIndex(target);
    if (aqueousIndex >= 0) {
      return aqueousIndex;
    }
    // Fall back to gas phase if no aqueous phase
    return findGasPhaseIndex(target);
  }

  /** Legacy entry point using the same verified equilibrium as run(). */
  public void run2() {
    run();
  }

  /**
   * Updates guest reference fugacities and evaluates the hydrate water fugacity coefficient at the current state.
   */
  public void setFug() {
    setFug(system);
  }

  /**
   * Set the hydrate phase reference fugacities from the gas phase of a system.
   *
   * @param target the system to operate on
   */
  private void setFug(SystemInterface target) {
    PhaseHydrate hydrate = (PhaseHydrate) target.getPhase(4);
    int gas = findGasPhaseIndex(target);
    hydrate.updateStructureH(target, gas, requestedStructure == 0 || requestedStructure == 3);
    int count = hydrate.getNumberOfComponents();
    for (int j = 0; j < count; j++) {
      ComponentInterface guest = hydrate.getComponent(j);
      double fugacity = guest.isHydrateFormer() || "water".equals(guest.getName()) ? target.getPhase(gas).getFugacity(j)
          : 0.0;
      for (int i = 0; i < count; i++) {
        ((ComponentHydrate) hydrate.getComponent(i)).setRefFug(j, fugacity);
      }
    }
    hydrate.getComponent("water").setx(1.0);
    hydrate.init();
    hydrate.getComponent("water").fugcoef(hydrate);
  }

  /**
   * Re-solve the hydrate equilibrium condition from a clean phase split at the converged temperature.
   *
   * <p>
   * The iteration re-uses the phase split of the previous step, so a flash that degenerates part way through the search
   * can leave the system in a state where the water fugacity equality is satisfied by an artefact rather than by a real
   * three phase equilibrium. Repeating the check on an untouched copy of the feed rejects such roots: a real
   * equilibrium temperature reproduces the residual, an artefact does not.
   * </p>
   *
   * @param reference an untouched copy of the feed
   * @param temperature the converged temperature in Kelvin
   * @param pressure the pressure in bara
   * @return true when the equilibrium condition is reproduced from a clean phase split
   */
  private boolean reproducesEquilibrium(SystemInterface reference, double temperature, double pressure) {
    try {
      reference = reference.clone();
      double[] conservedMoles = inventory(reference);
      reference.setTemperature(temperature);
      reference.setPressure(pressure);
      reference.setHydrateCheck(true);
      ComponentHydrate host = (ComponentHydrate) reference.getPhases()[4].getComponent("water");
      host.setHydrateStructure(0);
      host.setRequestedStructure(requestedStructure);
      reference.setMultiPhaseCheck(true);
      reference.getPhase(4).getComponent("water").setx(1.0);
      if (CO2BrinePhaseEquilibrium.isApplicable(reference)) {
        new CO2BrinePhaseEquilibrium(reference).run();
      } else if (ReactiveCO2BrinePhaseEquilibrium.isApplicable(reference)) {
        new ReactiveCO2BrinePhaseEquilibrium(reference).run();
      } else {
        new ThermodynamicOperations(reference).TPflash();
      }
      validateFluidInventory(reference, conservedMoles);
      if (hasIonsInAGasPhase(reference) || hasUnstableAqueousGuestPhase(reference)) {
        return false;
      }
      setFug(reference);
      reference.getPhase(4).getComponent("water").setx(1.0);
      int verified = ((PhaseHydrate) reference.getPhases()[4]).getStableHydrateStructure();
      int selected = ((PhaseHydrate) system.getPhases()[4]).getStableHydrateStructure();
      if (verified != selected && (verified == 3 || selected == 3)) {
        return false;
      }
      double residual = residual(reference);
      return Double.isFinite(residual) && Math.abs(residual) < VERIFICATION_TOLERANCE;
    } catch (java.util.concurrent.CancellationException ex) {
      throw ex;
    } catch (Exception ex) {
      logger.debug("Hydrate equilibrium verification flash failed", ex);
      return false;
    }
  }

  /**
   * Reject a single aqueous brine that can lower its Gibbs energy by releasing a hydrate-guest vapour.
   *
   * <p>
   * A failed stability search can leave all CO2 dissolved in an otherwise balanced aqueous phase. Its inflated guest
   * fugacity can satisfy the hydrate residual above the fresh-water boundary. A negative tangent-plane distance for a
   * guest-only gas trial proves that the aqueous state is unstable. A non-negative value is only a screening result,
   * not a complete stability certificate.
   * </p>
   *
   * @param target fluid after the verification TP flash
   * @return true when a guest vapour destabilizes the single aqueous brine or its fugacity cannot be evaluated
   */
  private static boolean hasUnstableAqueousGuestPhase(SystemInterface target) {
    if (target.isChemicalSystem() || !target.hasIons() || target.getNumberOfPhases() != 1
        || target.getPhase(0).getType() != PhaseType.AQUEOUS) {
      return false;
    }
    double[] guestMoles = new double[target.getNumberOfComponents()];
    double totalGuestMoles = 0.0;
    for (int component = 0; component < guestMoles.length; component++) {
      ComponentInterface species = target.getPhase(0).getComponent(component);
      if (species.isHydrateFormer() && !"water".equals(species.getComponentName()) && species.getIonicCharge() == 0
          && !species.isIsIon()) {
        guestMoles[component] = species.getNumberOfmoles();
        totalGuestMoles += guestMoles[component];
      }
    }
    if (!(totalGuestMoles > 0.0)) {
      return false;
    }
    SystemInterface vapour = target.clone();
    vapour.setNumberOfPhases(1);
    vapour.setPhaseType(0, PhaseType.GAS);
    vapour.setBeta(0, 1.0);
    vapour.setMolarFlowRates(guestMoles);
    vapour.init(1);
    double tangentPlaneDistance = 0.0;
    for (int component = 0; component < guestMoles.length; component++) {
      if (guestMoles[component] > 0.0) {
        double fugacityRatio = vapour.getPhase(0).getFugacity(component) / target.getPhase(0).getFugacity(component);
        if (!(fugacityRatio > 0.0) || !Double.isFinite(fugacityRatio)) {
          return true;
        }
        tangentPlaneDistance += guestMoles[component] / totalGuestMoles * Math.log(fugacityRatio);
      }
    }
    logger.debug("Single aqueous hydrate verification: guest-vapour tangent-plane distance={}", tangentPlaneDistance);
    return tangentPlaneDistance < -1.0e-6;
  }

  /**
   * Check whether a phase split has placed ions in a phase identified as gas.
   *
   * <p>
   * Ions are not volatile, so a gas phase carrying a material ion fraction means the phase identification has failed.
   * Densities, activities and fugacities of that phase are then evaluated on the wrong volume root, and any hydrate
   * temperature built on it is an artefact rather than an equilibrium.
   * </p>
   *
   * @param target the system to inspect
   * @return true when a gas phase carries a material amount of ions
   */
  private static boolean hasIonsInAGasPhase(SystemInterface target) {
    for (int phase = 0; phase < target.getNumberOfPhases(); phase++) {
      if (target.getPhase(phase).getType() != neqsim.thermo.phase.PhaseType.GAS) {
        continue;
      }
      for (int component = 0; component < target.getPhase(phase).getNumberOfComponents(); component++) {
        if (target.getPhase(phase).getComponent(component).getIonicCharge() != 0
            && target.getPhase(phase).getComponent(component).getx() > 1.0e-10) {
          logger.debug("Phase {} is identified as gas but carries ions, so the phase split is not trustworthy", phase);
          return true;
        }
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }
}
