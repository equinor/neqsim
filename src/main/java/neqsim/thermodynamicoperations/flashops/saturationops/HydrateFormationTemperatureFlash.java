package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentSolid;
import neqsim.thermo.phase.PhaseHydrate;
import neqsim.thermo.phase.PhaseInterface;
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
  /** 0 for automatic selection, 1 for sI, 2 for sII. */
  private final int requestedStructure;
  /** Snapshot of the last calculation; null before the first run. */
  private HydrateEquilibriumDiagnostics diagnostics;
  /** Stability evidence from the latest CO2/brine fluid evaluation. */
  private double minimumCo2TrialDistance = Double.NaN;

  /** True when the last run reached the hydrate equilibrium condition. */
  private boolean converged = false;
  /** Water fugacity residual of the last run. */
  private double lastResidual = Double.NaN;
  /** Residual accepted when the converged root is re-checked from a clean phase split. */
  private static final double VERIFICATION_TOLERANCE = 1.0e-3;
  /**
   * Highest temperature in kelvin at which ice is evaluated as the water reference. Ice Ih melts at or below the triple
   * point (273.16 K) at every pressure above it, so above this bound ice can never be the stable water phase.
   */
  private static final double ICE_REFERENCE_MAX_TEMPERATURE = 273.2;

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
   * @param structure 0 for automatic selection, 1 for sI or 2 for sII
   */
  public HydrateFormationTemperatureFlash(SystemInterface system, int structure) {
    super(system);
    requestedStructure = structure;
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
    minimumCo2TrialDistance = Double.NaN;
    converged = false;
    lastResidual = Double.NaN;
    validateInput();
    if (system instanceof neqsim.thermo.system.SystemPitzer) {
      PitzerHydrateFlash flash = new PitzerHydrateFlash((neqsim.thermo.system.SystemPitzer) system, false);
      flash.setStructure(requestedStructure);
      flash.run();
      converged = flash.isConverged();
      lastResidual = -Math.expm1(flash.getResidual());
      diagnostics = new HydrateEquilibriumDiagnostics(system, converged, lastResidual, Double.NaN);
      return;
    }
    ensureHydratePhase(system);
    // Enable multi-phase check to properly handle systems with water+MEG+hydrocarbons+electrolytes
    // This ensures proper phase separation (gas, aqueous, hydrocarbon liquid)
    boolean originalMultiPhaseCheck = system.doMultiPhaseCheck();
    system.setMultiPhaseCheck(true);
    SystemInterface input = system.clone();
    try {
      ComponentHydrate host = (ComponentHydrate) system.getPhases()[4].getComponent("water");
      host.setHydrateStructure(0);
      host.setRequestedStructure(requestedStructure);
      runTemperatureIterations();
      if (!converged) {
        restoreComponentInventory(input);
      }
    } catch (RuntimeException ex) {
      converged = false;
      if (diagnostics == null) {
        diagnostics = new HydrateEquilibriumDiagnostics(system, false, lastResidual, minimumCo2TrialDistance);
      }
      restoreComponentInventory(input);
      system.setTemperature(Double.NaN);
      throw ex;
    } finally {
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
    if (requestedStructure < 0 || requestedStructure > 2) {
      throw new IllegalArgumentException("Hydrate structure must be 0 (automatic), 1 or 2");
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

  /** Iterates hydrate-water fugacity equality while checking the conserved electrolyte feed. */
  private void runTemperatureIterations() {
    double[] conservedMoles = null;
    if (!system.isChemicalSystem() && system.hasIons()) {
      conservedMoles = new double[system.getPhase(0).getNumberOfComponents()];
      for (int component = 0; component < conservedMoles.length; component++) {
        conservedMoles[component] = system.getPhase(0).getComponent(component).getNumberOfmoles();
      }
    }

    ThermodynamicOperations ops = new ThermodynamicOperations(system);
    SystemInterface verificationSystem = system.clone();
    system.getPhase(4).getComponent("water").setx(1.0);

    int iter = 0;
    int maxIterations = 50;
    // Iterate towards a tighter residual than the acceptance limit. Below the ice point the hydrate-ice residual
    // changes more slowly with temperature than the hydrate-liquid residual, so the acceptance limit alone leaves
    // start-dependent temperatures of order 1e-4 K; one extra secant step usually reaches the target.
    double targetTolerance = 1e-7;
    double tolerance = 1e-6;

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

    int waterPhaseIndex = findWaterPhaseIndex();
    diff = 1.0 - (system.getPhase(4).getFugacity("water") / waterReferenceFugacity(system, waterPhaseIndex));

    do {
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
      if (iter < 3) {
        // Initial steps: use simple proportional step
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

      // Once opposite signs have been evaluated, retain the root bracket. A periodic
      // bisection prevents a nearly flat secant from repeatedly selecting one endpoint.
      if (Double.isFinite(lowerTemperature) && Double.isFinite(upperTemperature)
          && lowerTemperature < upperTemperature) {
        double width = upperTemperature - lowerTemperature;
        double interpolated = lowerTemperature + width * lowerResidual / (lowerResidual - upperResidual);
        double margin = 0.1 * width;
        if (iter % 4 == 0 || !Double.isFinite(interpolated) || interpolated <= lowerTemperature + margin
            || interpolated >= upperTemperature - margin) {
          interpolated = lowerTemperature + 0.5 * width;
        }
        temp = interpolated;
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
      waterPhaseIndex = findWaterPhaseIndex();
      diff = 1.0 - (system.getPhase(4).getFugacity("water") / waterReferenceFugacity(system, waterPhaseIndex));

      // Check for oscillation and dampen if needed
      if (iter > 3 && Math.abs(diff) > Math.abs(oldDiff) * 1.1) {
        // Oscillating - take smaller step
        temp = (oldTemp + temp) / 2.0;
        system.setTemperature(temp);
        updateFluidAndHydrate(ops, conservedMoles);
        waterPhaseIndex = findWaterPhaseIndex();
        diff = 1.0 - (system.getPhase(4).getFugacity("water") / waterReferenceFugacity(system, waterPhaseIndex));
      }

      if (logger.isDebugEnabled()) {
        logger.debug("Hydrate T iter {}: T={} K, diff={}", iter, temp, diff);
      }

    } while (Math.abs(diff) > targetTolerance && iter < maxIterations);

    lastResidual = diff;
    converged = Double.isFinite(diff) && Math.abs(diff) <= tolerance;

    if (converged && !reproducesEquilibrium(verificationSystem, system.getTemperature(), system.getPressure())) {
      logger.error(
          "Hydrate equilibrium at {} bara could not be verified from an independent fluid flash at {} K. "
              + "The residual was satisfied by a degenerate phase split, not by a hydrate equilibrium.",
          system.getPressure(), system.getTemperature());
      converged = false;
    }

    boolean iceReference = converged && isIceControlled(system, findWaterPhaseIndex());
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
   * @return the final value of {@code 1 - f_hydrate(water) / f_reference(water)}, where the reference is the aqueous
   * water or, below its freezing point, ice
   */
  public double getLastResidual() {
    return lastResidual;
  }

  /**
   * Check whether ice, rather than the aqueous liquid, set the water fugacity at the last converged temperature.
   *
   * <p>
   * True means the result is an ice + hydrate + vapour (I-H-V) equilibrium: below the freezing point of the aqueous
   * phase, liquid water is metastable with respect to ice, so the water chemical potential is that of ice.
   * </p>
   *
   * @return true when the converged hydrate temperature is an ice-hydrate equilibrium
   */
  public boolean isIceReference() {
    return diagnostics != null && diagnostics.isIceReference();
  }

  /**
   * Returns the fugacity of water in the stable water phase used as the hydrate reference.
   *
   * <p>
   * This is the fugacity of water in the water-rich fluid phase, or the fugacity of pure ice Ih when that is lower. Ice
   * then has the lower chemical potential, so free water is ice and the hydrate equilibrium is ice + hydrate + vapour.
   * With an inhibitor or salt the aqueous water fugacity is lower, so ice takes over only below the depressed freezing
   * point. The ice fugacity uses the fluid model's pure liquid water and
   * {@link ComponentSolid#waterIceToLiquidFugacityRatio(double, double, double)}, the same ice description as the
   * freezing-point flash.
   * </p>
   *
   * @param target flashed fluid with the incipient hydrate phase
   * @param waterPhaseIndex index of the water-rich fluid phase, or of the gas phase when no aqueous phase exists
   * @return water reference fugacity in bara
   */
  static double waterReferenceFugacity(SystemInterface target, int waterPhaseIndex) {
    double fluidFugacity = target.getPhase(waterPhaseIndex).getFugacity("water");
    double iceFugacity = iceFugacity(target, waterPhaseIndex);
    return iceFugacity < fluidFugacity ? iceFugacity : fluidFugacity;
  }

  /**
   * Check whether ice has a lower water fugacity than the water-rich fluid phase.
   *
   * @param target flashed fluid
   * @param waterPhaseIndex index of the water-rich fluid phase
   * @return true when ice is the stable water phase
   */
  static boolean isIceControlled(SystemInterface target, int waterPhaseIndex) {
    return iceFugacity(target, waterPhaseIndex) < target.getPhase(waterPhaseIndex).getFugacity("water");
  }

  /**
   * Returns the fugacity of pure ice Ih at the fluid temperature and pressure.
   *
   * <p>
   * The ice fugacity is the fugacity of pure liquid water in the fluid model, evaluated on its liquid root, times
   * {@link ComponentSolid#waterIceToLiquidFugacityRatio(double, double, double)}. It is evaluated whether the water
   * reference is an aqueous liquid or, without free water, the gas: a gas below its frost point is supersaturated with
   * respect to ice. Ice is evaluated only below {@value #ICE_REFERENCE_MAX_TEMPERATURE} K. When the reference cannot be
   * evaluated the method returns NaN and the fluid water fugacity is used unchanged.
   * </p>
   *
   * @param target flashed fluid
   * @param waterPhaseIndex index of the water-rich fluid phase, or of the gas phase when no aqueous phase exists
   * @return ice fugacity in bara, or NaN when ice is not evaluated
   */
  static double iceFugacity(SystemInterface target, int waterPhaseIndex) {
    double temperature = target.getTemperature();
    PhaseInterface phase = target.getPhase(waterPhaseIndex);
    if (!(temperature < ICE_REFERENCE_MAX_TEMPERATURE) || !phase.hasComponent("water")) {
      return Double.NaN;
    }
    double heatOfFusion = phase.getComponent("water").getHeatOfFusion();
    if (!(heatOfFusion > 0.0)) {
      return Double.NaN;
    }
    try {
      double ice = pureLiquidWaterFugacity(phase, temperature, target.getPressure())
          * ComponentSolid.waterIceToLiquidFugacityRatio(temperature, target.getPressure(), heatOfFusion);
      return Double.isFinite(ice) && ice > 0.0 ? ice : Double.NaN;
    } catch (ReflectiveOperationException | RuntimeException ex) {
      logger.debug("Ice reference fugacity could not be evaluated; using the fluid water fugacity", ex);
      return Double.NaN;
    }
  }

  /**
   * Returns the fugacity of pure liquid water in the model of a fluid phase.
   *
   * <p>
   * A one-component phase of the same class as the template is evaluated on its liquid root, as the pure-liquid
   * reference of {@link ComponentSolid} is, so the result does not depend on whether the template phase is aqueous or
   * gas.
   * </p>
   *
   * @param template fluid phase whose thermodynamic model is used
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return fugacity of pure liquid water in bara
   * @throws ReflectiveOperationException if the phase class cannot be instantiated
   */
  static double pureLiquidWaterFugacity(PhaseInterface template, double temperature, double pressure)
      throws ReflectiveOperationException {
    PhaseInterface reference = template.getClass().getDeclaredConstructor().newInstance();
    reference.setTemperature(temperature);
    reference.setPressure(pressure);
    reference.addComponent("water", 10.0, 10.0, 0);
    reference.init(reference.getNumberOfMolesInPhase(), 1, 0, PhaseType.GAS, 1.0);
    reference.setMixingRule(null);
    reference.init(reference.getNumberOfMolesInPhase(), 1, 1, PhaseType.LIQUID, 1.0);
    return reference.getComponent(0).fugcoef(reference) * pressure;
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
    system.getPhase(4).getComponent("water").fugcoef(system.getPhase(4));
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
   * Find the gas phase index in the system.
   *
   * @return the index of the gas phase, or 0 if no gas phase found
   */
  private int findGasPhaseIndex() {
    return findGasPhaseIndex(system);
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
   * Find the aqueous phase index in the system (phase with highest water content).
   *
   * @return the index of the aqueous phase, or -1 if no aqueous phase found
   */
  private int findAqueousPhaseIndex() {
    return findAqueousPhaseIndex(system);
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
   * Find the best phase index for water fugacity comparison in hydrate equilibrium. Prefers aqueous phase if available,
   * otherwise uses gas phase.
   *
   * @return the phase index to use for water fugacity
   */
  private int findWaterPhaseIndex() {
    return findWaterPhaseIndex(system);
  }

  /**
   * Find the best phase index for water fugacity comparison in hydrate equilibrium of a system.
   *
   * @param target the system to inspect
   * @return the phase index to use for water fugacity
   */
  private static int findWaterPhaseIndex(SystemInterface target) {
    int aqueousIndex = findAqueousPhaseIndex(target);
    if (aqueousIndex >= 0) {
      return aqueousIndex;
    }
    // Fall back to gas phase if no aqueous phase
    return findGasPhaseIndex(target);
  }

  /**
   * run2.
   */
  public void run2() {
    double olfFug = 0.0;
    double oldTemp = 0.0;
    double oldOldTemp = 0.0;
    double oldDiff = 0.0;
    double oldOldDiff = 0.0;
    // system.setHydrateCheck(true);
    ThermodynamicOperations ops = new ThermodynamicOperations(system);

    // Enable multi-phase check to properly handle systems with water+MEG+hydrocarbons+electrolytes
    boolean originalMultiPhaseCheck = system.doMultiPhaseCheck();
    system.setMultiPhaseCheck(true);

    system.getPhase(4).getComponent("water").setx(1.0);
    int iter = 0;
    do {
      iter++;
      olfFug = system.getPhase(4).getFugacity("water");
      ops.TPflash();
      setFug();
      system.getPhase(4).getComponent("water").fugcoef(system.getPhase(4));
      system.getPhase(4).getComponent("water").setx(1.0);

      int waterPhaseIndex = findWaterPhaseIndex();
      if (iter % 4 == 0) {
        // logger.info("ny temp " +(system.getTemperature() -
        // oldDiff/((oldDiff-oldOldDiff)/(oldTemp-oldOldTemp))));
        double change = -oldDiff / ((oldDiff - oldOldDiff) / (oldTemp - oldOldTemp));
        if (Math.abs(change) > 5.0) {
          change = Math.abs(change) / change * 5.0;
        }
        system.setTemperature((system.getTemperature() + change));
      } else {
        double change = (1.0
            - system.getPhase(4).getFugacity("water") / system.getPhase(waterPhaseIndex).getFugacity("water"));
        if (Math.abs(change) > 5.0) {
          change = Math.abs(change) / change * 5.0;
        }
        system.setTemperature(system.getTemperature() + change);
      }

      double diff = 1.0
          - (system.getPhase(4).getFugacity("water") / system.getPhase(waterPhaseIndex).getFugacity("water"));
      // logger.info("iter " + iter + " diff " +
      // (system.getPhase(4).getFugacity("water") /
      // system.getPhase(gasPhaseIndex).getFugacity("water")));
      oldOldTemp = oldTemp;
      oldTemp = system.getTemperature();

      oldOldDiff = oldDiff;
      oldDiff = diff;

      // logger.info("temperature " + system.getTemperature());
      // logger.info("x water " + system.getPhase(4).getComponent("water").getx());
    } while (Math.abs((olfFug - system.getPhase(4).getFugacity("water")) / olfFug) > 1e-6 && iter < 100 || iter < 3);

    // Restore original multi-phase check setting
    system.setMultiPhaseCheck(originalMultiPhaseCheck);
  }

  /**
   * setFug.
   */
  public void setFug() {
    setFug(system);
  }

  /**
   * Set the hydrate phase reference fugacities from the gas phase of a system.
   *
   * @param target the system to operate on
   */
  private static void setFug(SystemInterface target) {
    target.getPhase(4).getComponent("water").setx(1.0);
    int gasPhaseIndex = findGasPhaseIndex(target);
    for (int i = 0; i < target.getPhase(0).getNumberOfComponents(); i++) {
      for (int j = 0; j < target.getPhase(0).getNumberOfComponents(); j++) {
        if (target.getPhase(4).getComponent(j).isHydrateFormer()
            || target.getPhase(4).getComponent(j).getName().equals("water")) {
          ((ComponentHydrate) target.getPhase(4).getComponent(i)).setRefFug(j,
              target.getPhase(gasPhaseIndex).getFugacity(j));
        } else {
          ((ComponentHydrate) target.getPhase(4).getComponent(i)).setRefFug(j, 0);
        }
      }
    }
    target.getPhase(4).getComponent("water").setx(1.0);
    target.getPhase(4).init();
    target.getPhase(4).getComponent("water").fugcoef(target.getPhase(4));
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
      double[] conservedMoles = null;
      if (!reference.isChemicalSystem() && reference.hasIons()) {
        conservedMoles = new double[reference.getNumberOfComponents()];
        for (int component = 0; component < conservedMoles.length; component++) {
          conservedMoles[component] = reference.getPhase(0).getComponent(component).getNumberOfmoles();
        }
      }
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
      reference.getPhase(4).getComponent("water").fugcoef(reference.getPhase(4));
      reference.getPhase(4).getComponent("water").setx(1.0);
      int waterPhase = findWaterPhaseIndex(reference);
      double residual = 1.0
          - (reference.getPhase(4).getFugacity("water") / waterReferenceFugacity(reference, waterPhase));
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
