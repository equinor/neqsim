package neqsim.process.safety.depressurization;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.util.heattransfer.VesselHeatTransferCorrelations;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Transient filling (charging) simulator for pressurized vessels.
 *
 * <p>
 * Solves the coupled mass and energy balance for a vessel being charged with gas or liquid through an inlet nozzle. The
 * control-volume energy balance for a vessel with inflow only is
 *
 * <p>
 * {@code dU = h_in * dm_in + Q_wall * dt}
 *
 * <p>
 * where {@code h_in} is the specific stagnation enthalpy of the supply gas. Because enthalpy (not internal energy)
 * crosses the boundary, the flow work {@code p*v} of the incoming stream is captured automatically, which reproduces
 * the characteristic gas-temperature rise during fast filling (the classic charging problem).
 *
 * <p>
 * The inflow is constant until the vessel reaches the target pressure or the supply pressure, whichever is lower. No
 * fluid can flow in above the supply pressure, so the filling stops there. The last time step is shortened to end at
 * that pressure. {@link VesselFillingResult#stopReason} says why the filling ended.
 *
 * <p>
 * The vessel may hold gas, liquid or both. The inventory is the amount of fluid that has the vessel volume according to
 * the equation of state, which is also the volume used by the constant-volume flash of every step. A density with
 * volume correction would give another amount for a liquid, and the first step would then jump to a wrong pressure. The
 * reported mass of a liquid is therefore less exact than volume times corrected density (3 % lower with Peng-Robinson
 * and 16 % lower with SRK for a light oil).
 *
 * <p>
 * An optional lumped wall model tracks the metal temperature, and the internal gas-to-wall film coefficient may either
 * be a fixed value or computed each step from the Woodfield mixed-convection correlation for charging (see
 * {@link VesselHeatTransferCorrelations}). Liner temperature limits (relevant for Type III / Type IV composite hydrogen
 * cylinders) are checked against configurable minimum and maximum temperatures.
 *
 * <p>
 * <b>References:</b> Woodfield, Monde and Mitsutake (2007), J. Therm. Sci. Tech. 2(2), 180; SAE J2601; ISO 19880-1.
 *
 * @author ESOL
 * @version 1.0
 */
public class VesselFillingSimulator implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(VesselFillingSimulator.class);
  /** Largest accepted relative difference between the fluid volume and the vessel volume at the start. */
  private static final double INITIAL_VOLUME_TOLERANCE = 1.0e-9;
  /** Largest accepted relative error in volume and energy after a constant-volume flash. */
  private static final double STATE_TOLERANCE = 2.0e-3;
  /** A time step is halved at most this many times when its state can not be solved. */
  private static final int MAX_STEP_HALVINGS = 6;
  /** Relative accuracy of the pressure at which the filling stops. */
  private static final double STOP_PRESSURE_TOLERANCE = 1.0e-5;
  /** Largest number of trial steps used to find the time at which the stop pressure is reached. */
  private static final int MAX_STOP_ITERATIONS = 60;
  /** Relative pressure change in one time step that gives a warning. */
  private static final double LARGE_PRESSURE_STEP = 0.2;
  /** A phase that is heavier than this is counted as liquid (same limit as in the blowdown simulator). */
  private static final double VAPOUR_PHASE_MAX_DENSITY_KGM3 = 300.0;

  /** Why the filling ended. */
  public enum StopReason {
    /** The vessel reached the target pressure. */
    TARGET_PRESSURE,
    /** The vessel reached the supply pressure, so the inflow stops. */
    SUPPLY_PRESSURE,
    /** The maximum time was reached first. */
    MAX_TIME,
    /** No fluid state was found for the next step. The result is only valid up to the last recorded time. */
    NOT_SOLVED
  }

  private final SystemInterface fluid;
  private final double vesselVolume; // m3
  private double inletTemperatureK = 288.15; // supply gas stagnation temperature
  private double supplyPressureBara = Double.NaN; // supply pressure for inlet enthalpy
  private double inletMassFlow = 0.0; // kg/s charged into the vessel
  private double targetPressurePa = Double.POSITIVE_INFINITY; // stop pressure
  private double inletNozzleDiameter = 0.0; // m (for Woodfield HTC)
  private double vesselHeight = 0.0; // m (for Woodfield Rayleigh number)
  private boolean useWoodfieldHtc = false;

  private double wallMass = 0.0; // kg of metal (0 = ignore wall thermal mass)
  private double wallCp = 470.0; // J/(kg.K) carbon steel default
  private double wallHeatTransferCoeff = 50.0; // W/(m2.K) inside film (fixed fallback)
  private double wallArea = 0.0; // m2 internal heat transfer area

  private double linerMinTemperatureK = Double.NEGATIVE_INFINITY;
  private double linerMaxTemperatureK = Double.POSITIVE_INFINITY;

  private double timeStep = 1.0; // s
  private double maxTime = 600.0; // s

  /**
   * Construct a vessel filling simulator.
   *
   * @param fluid initial fluid in the vessel, gas or liquid (same composition as the supply); must already have its
   * mixing rule set. It is not changed by {@link #run()}.
   * @param vesselVolume internal vessel volume in m³; must be positive
   * @throws IllegalArgumentException if {@code fluid} is null or {@code vesselVolume} is not positive
   */
  public VesselFillingSimulator(SystemInterface fluid, double vesselVolume) {
    if (fluid == null) {
      throw new IllegalArgumentException("fluid must not be null");
    }
    if (!Double.isFinite(vesselVolume) || vesselVolume <= 0.0) {
      throw new IllegalArgumentException("vesselVolume must be positive");
    }
    this.fluid = fluid;
    this.vesselVolume = vesselVolume;
  }

  /**
   * Set the supply gas inlet conditions and charging mass flow.
   *
   * @param inletTemperatureK supply gas stagnation temperature in K; must be positive
   * @param supplyPressureBara supply pressure in bara; must be positive. It gives the inlet enthalpy, and the filling
   * stops when the vessel reaches it.
   * @param massFlowKgPerS charging mass flow into the vessel in kg/s, constant until the filling stops; must be
   * positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if any argument is not positive
   */
  public VesselFillingSimulator setInletConditions(double inletTemperatureK, double supplyPressureBara,
      double massFlowKgPerS) {
    if (inletTemperatureK <= 0.0 || supplyPressureBara <= 0.0 || massFlowKgPerS <= 0.0) {
      throw new IllegalArgumentException("inletTemperatureK, supplyPressureBara and massFlowKgPerS must be positive");
    }
    this.inletTemperatureK = inletTemperatureK;
    this.supplyPressureBara = supplyPressureBara;
    this.inletMassFlow = massFlowKgPerS;
    return this;
  }

  /**
   * Set the target final absolute pressure at which to stop charging.
   *
   * @param targetBara target absolute pressure in bara; must be positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if {@code targetBara} is not positive
   */
  public VesselFillingSimulator setTargetPressure(double targetBara) {
    if (!Double.isFinite(targetBara) || targetBara <= 0.0) {
      throw new IllegalArgumentException("targetBara must be positive");
    }
    this.targetPressurePa = targetBara * 1.0e5;
    return this;
  }

  /**
   * Enable lumped-wall thermal modelling for metal temperature tracking.
   *
   * @param wallMass total wall metal mass in kg
   * @param wallArea internal heat transfer area in m²
   * @param wallSpecificHeat metal specific heat in J/(kg·K)
   * @param insideHTC fixed inside film heat transfer coefficient in W/(m²·K) used unless the Woodfield correlation is
   * enabled
   * @return this simulator for chaining
   */
  public VesselFillingSimulator setWall(double wallMass, double wallArea, double wallSpecificHeat, double insideHTC) {
    this.wallMass = wallMass;
    this.wallArea = wallArea;
    this.wallCp = wallSpecificHeat;
    this.wallHeatTransferCoeff = insideHTC;
    return this;
  }

  /**
   * Enable the Woodfield mixed-convection correlation for the internal film coefficient during filling. The coefficient
   * is recomputed each timestep from the inlet-jet Reynolds number and the vessel-height Rayleigh number.
   *
   * @param inletNozzleDiameterM inlet nozzle diameter in m; must be positive
   * @param vesselHeightM internal vessel height in m; must be positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if either dimension is not positive
   */
  public VesselFillingSimulator setWoodfieldHeatTransfer(double inletNozzleDiameterM, double vesselHeightM) {
    if (inletNozzleDiameterM <= 0.0 || vesselHeightM <= 0.0) {
      throw new IllegalArgumentException("inletNozzleDiameterM and vesselHeightM must be positive");
    }
    this.inletNozzleDiameter = inletNozzleDiameterM;
    this.vesselHeight = vesselHeightM;
    this.useWoodfieldHtc = true;
    return this;
  }

  /**
   * Set the liner (or metal) temperature limits used for acceptance checking during filling. For a Type IV composite
   * hydrogen cylinder the liner limits are typically −40 °C to +85 °C.
   *
   * @param minTemperatureK minimum allowable gas temperature in K
   * @param maxTemperatureK maximum allowable gas temperature in K
   * @return this simulator for chaining
   * @throws IllegalArgumentException if {@code maxTemperatureK} is not greater than {@code minTemperatureK}
   */
  public VesselFillingSimulator setLinerTemperatureLimits(double minTemperatureK, double maxTemperatureK) {
    if (maxTemperatureK <= minTemperatureK) {
      throw new IllegalArgumentException("maxTemperatureK must be greater than minTemperatureK");
    }
    this.linerMinTemperatureK = minTemperatureK;
    this.linerMaxTemperatureK = maxTemperatureK;
    return this;
  }

  /**
   * Set the integration timestep (default 1 s).
   *
   * @param dt timestep in s; must be positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if {@code dt} is not positive
   */
  public VesselFillingSimulator setTimeStep(double dt) {
    if (!Double.isFinite(dt) || dt <= 0.0) {
      throw new IllegalArgumentException("dt must be positive");
    }
    this.timeStep = dt;
    return this;
  }

  /**
   * Set the maximum simulation time (default 600 s).
   *
   * @param tMax maximum time in s; must be positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if {@code tMax} is not positive
   */
  public VesselFillingSimulator setMaxTime(double tMax) {
    if (!Double.isFinite(tMax) || tMax <= 0.0) {
      throw new IllegalArgumentException("tMax must be positive");
    }
    this.maxTime = tMax;
    return this;
  }

  /**
   * Run the transient filling simulation and return the time-series result.
   *
   * @return result containing time, pressure, temperature, mass and metal-temperature trajectories
   * @throws IllegalStateException if the inlet conditions have not been configured, or if the fluid can not be brought
   * to the vessel volume at its start temperature and pressure
   */
  public VesselFillingResult run() {
    if (inletMassFlow <= 0.0 || Double.isNaN(supplyPressureBara)) {
      throw new IllegalStateException("inlet conditions must be configured via setInletConditions(...)");
    }
    VesselState state = createInitialState();
    // The supply enthalpy (J/kg) is evaluated once, on a separate copy of the fluid.
    double inletEnthalpy = computeInletSpecificEnthalpy(state.fluid);

    VesselFillingResult res = new VesselFillingResult();
    res.inletTemperatureK = inletTemperatureK;
    res.inletMassFlowKgPerS = inletMassFlow;
    res.initialLiquidVolumeFraction = liquidVolumeFraction(state.fluid);
    double t = 0.0;
    res.append(t, state.pressurePa / 1.0e5, state.temperatureK, state.mass, state.wallTemperatureK);

    boolean targetIsLowest = targetPressurePa <= supplyPressureBara * 1.0e5;
    double stopPressurePa = targetIsLowest ? targetPressurePa : supplyPressureBara * 1.0e5;
    StopReason stopAtPressure = targetIsLowest ? StopReason.TARGET_PRESSURE : StopReason.SUPPLY_PRESSURE;
    res.stopReason = state.pressurePa >= stopPressurePa ? stopAtPressure : StopReason.MAX_TIME;

    while (t < maxTime && res.stopReason == StopReason.MAX_TIME) {
      double dt = Math.min(timeStep, maxTime - t);
      VesselState next = advance(state, dt, inletEnthalpy, MAX_STEP_HALVINGS, res);
      if (next != null && next.pressurePa >= stopPressurePa) {
        StepEnd end = findStopPressure(state, new StepEnd(dt, next), stopPressurePa, targetIsLowest, inletEnthalpy,
            res);
        dt = end.duration;
        next = end.state;
        res.stopReason = stopAtPressure;
      }
      if (next == null) {
        res.stopReason = StopReason.NOT_SOLVED;
        res.addWarning(String.format(Locale.ROOT,
            "Stopped after %.1f s at %.2f bara and %.1f K: no fluid state with the vessel volume and energy was found "
                + "for the next step.",
            t, state.pressurePa / 1.0e5, state.temperatureK));
        break;
      }
      warnAboutLargePressureStep(t, dt, state, next, res);
      t += dt;
      state = next;
      res.append(t, state.pressurePa / 1.0e5, state.temperatureK, state.mass, state.wallTemperatureK);
    }

    res.finalLiquidVolumeFraction = liquidVolumeFraction(state.fluid);
    res.evaluateLinerLimits(linerMinTemperatureK, linerMaxTemperatureK);
    return res;
  }

  /**
   * Flash the start fluid and scale its amount until it fills the vessel.
   *
   * <p>
   * The scaling uses the equation of state volume, because the constant-volume flash of every step uses that volume.
   * Volume is proportional to the amount at constant temperature and pressure, so one correction is normally enough.
   *
   * @return the vessel state at time zero
   * @throws IllegalStateException if the fluid can not be brought to the vessel volume
   */
  private VesselState createInitialState() {
    SystemInterface contents = fluid.clone();
    ThermodynamicOperations ops = new ThermodynamicOperations(contents);
    ops.TPflash();
    contents.initProperties();
    double fluidVolume = contents.getVolume("m3");
    for (int attempt = 0; attempt < 3 && fluidVolume > 0.0
        && Math.abs(fluidVolume / vesselVolume - 1.0) > INITIAL_VOLUME_TOLERANCE; attempt++) {
      scaleMoles(contents, vesselVolume / fluidVolume);
      ops.TPflash();
      contents.initProperties();
      fluidVolume = contents.getVolume("m3");
    }
    if (!(Math.abs(fluidVolume / vesselVolume - 1.0) <= STATE_TOLERANCE)) {
      throw new IllegalStateException("The start fluid could not be scaled to the vessel volume of " + vesselVolume
          + " m3; its volume is " + fluidVolume + " m3");
    }
    double mass = contents.getMolarMass() * contents.getNumberOfMoles();
    return new VesselState(contents, mass, contents.getTemperature());
  }

  /**
   * Advance the vessel, with two half steps when the state after the full step can not be solved.
   *
   * <p>
   * A shorter step ends closer to the old state, which is the starting point of the flash. No approximate state is used
   * instead, since one wrong pressure is enough to change the answer about overpressure.
   *
   * @param start vessel state at the start of the step; not changed
   * @param dt step in s
   * @param inletEnthalpy specific enthalpy of the supply in J/kg
   * @param halvingsLeft how many more times the step can be halved
   * @param res result that counts the failed flashes
   * @return the state after the step, or {@code null} when it was not found
   */
  private VesselState advance(VesselState start, double dt, double inletEnthalpy, int halvingsLeft,
      VesselFillingResult res) {
    VesselState end = tryStep(start, dt, inletEnthalpy);
    if (end != null) {
      return end;
    }
    res.vuFlashFallbackCount++;
    if (halvingsLeft == 0) {
      return null;
    }
    VesselState middle = advance(start, 0.5 * dt, inletEnthalpy, halvingsLeft - 1, res);
    return middle == null ? null : advance(middle, 0.5 * dt, inletEnthalpy, halvingsLeft - 1, res);
  }

  /**
   * Take one explicit step of the mass and energy balance.
   *
   * @param start vessel state at the start of the step; not changed
   * @param dt step in s
   * @param inletEnthalpy specific enthalpy of the supply in J/kg
   * @return the state after the step, or {@code null} when the flash did not find it
   */
  private VesselState tryStep(VesselState start, double dt, double inletEnthalpy) {
    double addedMass = inletMassFlow * dt;
    double heatFromWall = 0.0; // W
    double wallTemperature = start.wallTemperatureK;
    if (wallMass > 0.0) {
      heatFromWall = currentInsideHtc(start) * wallArea * (start.wallTemperatureK - start.temperatureK);
      // The wall gains the heat that the fluid loses to it.
      wallTemperature -= heatFromWall * dt / (wallMass * wallCp);
    }
    double newEnergy = start.fluid.getInternalEnergy() + inletEnthalpy * addedMass + heatFromWall * dt;
    double newMass = start.mass + addedMass;

    SystemInterface contents = start.fluid.clone();
    scaleMoles(contents, newMass / start.mass);
    return flashToVolumeAndEnergy(contents, newEnergy) ? new VesselState(contents, newMass, wallTemperature) : null;
  }

  /**
   * Bring the fluid to the vessel volume at a given internal energy, and check that it got there.
   *
   * @param contents fluid to flash; changed by this method
   * @param internalEnergy total internal energy in J
   * @return {@code true} when the fluid has the vessel volume and the energy, {@code false} when the flash failed
   */
  private boolean flashToVolumeAndEnergy(SystemInterface contents, double internalEnergy) {
    try {
      new ThermodynamicOperations(contents).VUflash(vesselVolume, internalEnergy, "m3", "J");
      contents.initProperties();
      double energyScale = Math.max(Math.abs(internalEnergy),
          contents.getNumberOfMoles() * ThermodynamicConstantsInterface.R * contents.getTemperature());
      double volumeError = Math.abs(contents.getVolume("m3") / vesselVolume - 1.0);
      double energyError = Math.abs(contents.getInternalEnergy() - internalEnergy) / energyScale;
      return contents.getPressure() > 0.0 && contents.getTemperature() > 0.0 && volumeError <= STATE_TOLERANCE
          && energyError <= STATE_TOLERANCE;
    } catch (RuntimeException ex) {
      logger.debug("Filling step could not be flashed", ex);
      return false;
    }
  }

  /**
   * Shorten the last step so that it ends at the stop pressure.
   *
   * <p>
   * The pressure is below the stop pressure at the start of the step and above it at the end. Trial steps, always from
   * the start of the step, make this interval smaller. The trial length comes from a straight line between the two ends
   * (regula falsi). Every second trial is the midpoint, because the straight line alone is slow when the pressure rises
   * sharply, as when the last gas in a vessel is compressed away and only liquid is left.
   *
   * @param start vessel state at the start of the step, below the stop pressure
   * @param fullStep end of the full step, at or above the stop pressure
   * @param stopPressurePa pressure to find in Pa
   * @param endAtOrAbove {@code true} to return the end at or above the stop pressure, so that a target counts as
   * reached; {@code false} to return the end below it, so that the supply pressure is not exceeded
   * @param inletEnthalpy specific enthalpy of the supply in J/kg
   * @param res result that gets a warning when the pressure is not found within the tolerance
   * @return length and end state of the shortened step
   */
  private StepEnd findStopPressure(VesselState start, StepEnd fullStep, double stopPressurePa, boolean endAtOrAbove,
      double inletEnthalpy, VesselFillingResult res) {
    StepEnd low = new StepEnd(0.0, start);
    StepEnd high = fullStep;
    for (int i = 0; i < MAX_STOP_ITERATIONS; i++) {
      StepEnd wanted = endAtOrAbove ? high : low;
      if (Math.abs(wanted.state.pressurePa / stopPressurePa - 1.0) <= STOP_PRESSURE_TOLERANCE) {
        return wanted;
      }
      double fraction = 0.5;
      if (i % 2 == 0) {
        // Aim slightly to the wanted side, so that this side is the one that comes within the tolerance.
        double aimedPressure = stopPressurePa * (1.0 + (endAtOrAbove ? 0.5 : -0.5) * STOP_PRESSURE_TOLERANCE);
        fraction = (aimedPressure - low.state.pressurePa) / (high.state.pressurePa - low.state.pressurePa);
        fraction = Math.min(0.999, Math.max(0.001, fraction));
      }
      double duration = low.duration + fraction * (high.duration - low.duration);
      VesselState trial = tryStep(start, duration, inletEnthalpy);
      if (trial == null) {
        res.vuFlashFallbackCount++;
        break;
      }
      if (trial.pressurePa >= stopPressurePa) {
        high = new StepEnd(duration, trial);
      } else {
        low = new StepEnd(duration, trial);
      }
    }
    StepEnd best = endAtOrAbove ? high : low;
    res.addWarning(
        String.format(Locale.ROOT, "The filling should stop at %.2f bara, but the last solved state is at %.2f bara.",
            stopPressurePa / 1.0e5, best.state.pressurePa / 1.0e5));
    return best;
  }

  /**
   * Add a warning, once for each run, when the pressure changes much in one time step.
   *
   * @param time time at the start of the step in s
   * @param dt step in s
   * @param before state before the step
   * @param after state after the step
   * @param res result that gets the warning
   */
  private void warnAboutLargePressureStep(double time, double dt, VesselState before, VesselState after,
      VesselFillingResult res) {
    double change = Math.abs(after.pressurePa / before.pressurePa - 1.0);
    if (change > LARGE_PRESSURE_STEP && !res.largePressureStep) {
      res.largePressureStep = true;
      res.addWarning(String.format(Locale.ROOT,
          "The pressure changed from %.2f to %.2f bara in one time step of %.3g s, %.1f s after the start. Use a "
              + "shorter time step to see the pressure rise.",
          before.pressurePa / 1.0e5, after.pressurePa / 1.0e5, dt, time));
    }
  }

  /**
   * Volume of the liquid phases as a fraction of the fluid volume. Phases are judged on density, because the phase type
   * of a single dense phase is not reliable. A dense supercritical fluid therefore counts as liquid.
   *
   * @param contents flashed fluid with physical properties
   * @return liquid volume fraction, 0 to 1
   */
  private static double liquidVolumeFraction(SystemInterface contents) {
    double liquidVolume = 0.0;
    double totalVolume = 0.0;
    for (int i = 0; i < contents.getNumberOfPhases(); i++) {
      PhaseInterface phase = contents.getPhase(i);
      double volume = phase.getVolume("m3");
      totalVolume += volume;
      if (phase.getDensity("kg/m3") > VAPOUR_PHASE_MAX_DENSITY_KGM3) {
        liquidVolume += volume;
      }
    }
    return totalVolume > 0.0 ? liquidVolume / totalVolume : 0.0;
  }

  /**
   * Computes the specific stagnation enthalpy of the supply gas at the configured inlet conditions.
   *
   * @param contents flashed vessel fluid, which has the same composition as the supply; not changed
   * @return inlet specific enthalpy in J/kg
   */
  private double computeInletSpecificEnthalpy(SystemInterface contents) {
    SystemInterface inlet = contents.clone();
    inlet.setTemperature(inletTemperatureK);
    inlet.setPressure(supplyPressureBara);
    ThermodynamicOperations inletOps = new ThermodynamicOperations(inlet);
    inletOps.TPflash();
    inlet.initProperties();
    double moles = inlet.getNumberOfMoles();
    double mw = inlet.getMolarMass();
    double massInlet = moles * mw;
    return massInlet > 0.0 ? inlet.getEnthalpy() / massInlet : 0.0;
  }

  /**
   * Determines the internal gas-to-wall film coefficient for the current step, using either the Woodfield correlation
   * or the fixed configured value.
   *
   * @param state current vessel state
   * @return inside film heat-transfer coefficient in W/(m²·K)
   */
  private double currentInsideHtc(VesselState state) {
    if (!useWoodfieldHtc) {
      return wallHeatTransferCoeff;
    }
    double tempK = state.temperatureK;
    try {
      double density = state.fluid.getDensity("kg/m3");
      double mu = state.fluid.getViscosity("kg/msec");
      double k = state.fluid.getThermalConductivity("W/mK");
      double cpMolar = state.fluid.getCp("J/molK");
      double mw = state.fluid.getMolarMass();
      if (mu <= 0.0 || k <= 0.0 || cpMolar <= 0.0 || mw <= 0.0 || density <= 0.0) {
        return wallHeatTransferCoeff;
      }
      double cpMass = cpMolar / mw; // J/(kg.K)
      double alpha = k / (density * cpMass); // thermal diffusivity
      double nu = mu / density; // kinematic viscosity
      double beta = 1.0 / tempK; // ideal-gas expansion coefficient
      double nozzleArea = Math.PI * 0.25 * inletNozzleDiameter * inletNozzleDiameter;
      double inletVelocity = inletMassFlow / (density * nozzleArea);
      double reD = VesselHeatTransferCorrelations.reynolds(density, inletVelocity, inletNozzleDiameter, mu);
      double raH = VesselHeatTransferCorrelations.rayleigh(beta, Math.abs(inletTemperatureK - tempK), vesselHeight, nu,
          alpha);
      double nuFilling = VesselHeatTransferCorrelations.woodfieldFillingNusselt(reD, raH);
      double htc = VesselHeatTransferCorrelations.heatTransferCoefficient(nuFilling, k, vesselHeight);
      return htc > 0.0 ? htc : wallHeatTransferCoeff;
    } catch (Exception ex) {
      return wallHeatTransferCoeff;
    }
  }

  /**
   * Scale the total mole inventory of the fluid by the given factor while preserving composition. See
   * {@code DepressurizationSimulator#scaleMoles(double)} for the rationale.
   *
   * @param contents fluid to scale
   * @param factor multiplicative scaling factor; values ≤ 0, NaN or equal to 1 are ignored
   */
  private static void scaleMoles(SystemInterface contents, double factor) {
    if (factor <= 0.0 || Double.isNaN(factor) || Math.abs(factor - 1.0) < 1.0e-12) {
      return;
    }
    int nc = contents.getNumberOfComponents();
    for (int i = 0; i < nc; i++) {
      double cur = contents.getComponent(i).getNumberOfmoles();
      contents.addComponent(i, cur * (factor - 1.0));
    }
    contents.init(0);
  }

  /** Fluid, mass and wall temperature of the vessel at one time. A step makes a new state and keeps the old one. */
  private static final class VesselState {
    private final SystemInterface fluid;
    private final double pressurePa;
    private final double temperatureK;
    private final double mass; // kg
    private final double wallTemperatureK;

    /**
     * Create a state from a flashed fluid.
     *
     * @param fluid flashed fluid that fills the vessel
     * @param mass mass in the vessel in kg
     * @param wallTemperatureK wall temperature in K
     */
    private VesselState(SystemInterface fluid, double mass, double wallTemperatureK) {
      this.fluid = fluid;
      this.pressurePa = fluid.getPressure() * 1.0e5;
      this.temperatureK = fluid.getTemperature();
      this.mass = mass;
      this.wallTemperatureK = wallTemperatureK;
    }
  }

  /** Length of a trial step and the vessel state at its end. */
  private static final class StepEnd {
    private final double duration; // s
    private final VesselState state;

    /**
     * Create the end of a step.
     *
     * @param duration length of the step in s
     * @param state vessel state after the step
     */
    private StepEnd(double duration, VesselState state) {
      this.duration = duration;
      this.state = state;
    }
  }

  // ----------------------------------------------------------------------
  // Result holder
  // ----------------------------------------------------------------------

  /**
   * Time-series result of a vessel filling run with liner temperature-limit flags.
   */
  public static class VesselFillingResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Supply gas stagnation temperature in K. */
    public double inletTemperatureK;
    /** Charging mass flow in kg/s. */
    public double inletMassFlowKgPerS;
    /**
     * Number of constant-volume flashes that failed. Each of them was repeated with shorter steps. No approximate state
     * is recorded.
     */
    public int vuFlashFallbackCount;
    /** Why the filling ended. */
    public StopReason stopReason;
    /** True when the pressure changed by more than 20 % in one time step. */
    public boolean largePressureStep;
    /** Liquid volume as a fraction of the vessel volume at the start. A dense supercritical fluid counts as liquid. */
    public double initialLiquidVolumeFraction;
    /** Liquid volume as a fraction of the vessel volume at the end. */
    public double finalLiquidVolumeFraction;
    /** Messages about large pressure steps and unsolved states. Empty when there is nothing to report. */
    public final List<String> warnings = new ArrayList<>();

    /** Time stamps in seconds. */
    public final List<Double> time = new ArrayList<>();
    /** Pressure trajectory in bara. */
    public final List<Double> pressureBara = new ArrayList<>();
    /** Fluid temperature trajectory in K. */
    public final List<Double> temperatureK = new ArrayList<>();
    /** Mass inventory trajectory in kg. */
    public final List<Double> massKg = new ArrayList<>();
    /** Wall metal temperature trajectory in K (= fluid T if no wall modelled). */
    public final List<Double> wallTempK = new ArrayList<>();

    /** Maximum gas temperature seen during filling (K). */
    public double maxFluidTemperatureK = Double.NEGATIVE_INFINITY;
    /** Minimum gas temperature seen during filling (K). */
    public double minFluidTemperatureK = Double.POSITIVE_INFINITY;
    /** Maximum absolute pressure reached (bara). */
    public double maxPressureBara = Double.NEGATIVE_INFINITY;
    /** Final absolute pressure (bara). */
    public double finalPressureBara;
    /** Final inventory mass (kg). */
    public double finalMassKg;

    /** True if the gas temperature exceeded the upper liner limit at any point. */
    public boolean linerOverTemperature;
    /** True if the gas temperature fell below the lower liner limit at any point. */
    public boolean linerUnderTemperature;
    /** True if the gas temperature stayed within the configured liner limits. */
    public boolean linerLimitsMet = true;

    /**
     * Record a warning and write it to the log.
     *
     * @param message warning text
     */
    void addWarning(String message) {
      warnings.add(message);
      logger.warn("{}", message);
    }

    /**
     * Tell if the filling was calculated to its end.
     *
     * @return {@code false} when it stopped because no fluid state was found
     */
    public boolean isCompleted() {
      return stopReason != StopReason.NOT_SOLVED;
    }

    void append(double t, double pBara, double tempK, double mass, double wallTempK) {
      time.add(t);
      pressureBara.add(pBara);
      temperatureK.add(tempK);
      massKg.add(mass);
      this.wallTempK.add(wallTempK);
      if (tempK > maxFluidTemperatureK) {
        maxFluidTemperatureK = tempK;
      }
      if (tempK < minFluidTemperatureK) {
        minFluidTemperatureK = tempK;
      }
      if (pBara > maxPressureBara) {
        maxPressureBara = pBara;
      }
      finalPressureBara = pBara;
      finalMassKg = mass;
    }

    /**
     * Evaluate the recorded gas-temperature trajectory against the liner temperature limits.
     *
     * @param minK minimum allowable temperature in K
     * @param maxK maximum allowable temperature in K
     */
    void evaluateLinerLimits(double minK, double maxK) {
      for (int i = 0; i < temperatureK.size(); i++) {
        double tK = temperatureK.get(i);
        if (tK > maxK) {
          linerOverTemperature = true;
        }
        if (tK < minK) {
          linerUnderTemperature = true;
        }
      }
      linerLimitsMet = !linerOverTemperature && !linerUnderTemperature;
    }

    /**
     * Human-readable one-line summary of the filling result.
     *
     * @return summary string
     */
    public String summary() {
      return String.format("Filling: P %.1f->%.1f bara, mass %.2f kg, Tmax %.1f K, Tmin %.1f K, liner OK=%b, stop=%s",
          pressureBara.isEmpty() ? Double.NaN : pressureBara.get(0), finalPressureBara, finalMassKg,
          maxFluidTemperatureK, minFluidTemperatureK, linerLimitsMet, stopReason);
    }
  }
}
