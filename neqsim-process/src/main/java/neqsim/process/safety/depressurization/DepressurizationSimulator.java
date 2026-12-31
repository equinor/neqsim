package neqsim.process.safety.depressurization;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.util.fire.FireHeatLoadCalculator;
import neqsim.process.util.fire.FirePreset;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Transient depressurization (blowdown) simulator for pressurized vessels.
 *
 * <p>
 * Solves the coupled mass and energy balance for a vessel discharging through an orifice or blowdown valve. Tracks
 * fluid temperature, pressure, inventory, and (optionally) a lumped wall metal temperature. Reports compliance against
 * API 521 §5.20 / BS EN ISO 23251 acceptance criteria:
 * <ul>
 * <li>50% of initial absolute pressure within 15 minutes (depressurization rate criterion)</li>
 * <li>Reach 7 barg within 15 minutes (fire-case criterion)</li>
 * <li>Minimum metal temperature does not fall below MDMT (cold blowdown criterion)</li>
 * </ul>
 *
 * <p>
 * Mass flow uses isenthalpic compressible orifice relations (choked / subsonic). The internal energy balance uses
 * Q_fire (optional, from API 521) minus enthalpy of discharged fluid. When wall-first fire heating is enabled, the
 * external fire duty heats the lumped wall and the fluid receives heat through the configured internal heat-transfer
 * coefficient.
 *
 * <p>
 * <b>References:</b> API STD 521 (7th Ed), BS EN ISO 23251, NORSOK P-001.
 *
 * @author ESOL
 * @version 1.0
 */
public class DepressurizationSimulator implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(DepressurizationSimulator.class);
  private static final double PRESSURE_MONOTONIC_ABSOLUTE_TOLERANCE_BARA = 1.0e-3;
  private static final double PRESSURE_MONOTONIC_RELATIVE_TOLERANCE = 1.0e-4;
  private static final double MASS_MONOTONIC_RELATIVE_TOLERANCE = 1.0e-9;
  /**
   * Density ceiling for a phase to be treated as the vapour leaving the blowdown valve, in kg/m3. A phase denser than
   * this is a liquid even if the flash labelled it a gas.
   */
  private static final double VAPOUR_PHASE_MAX_DENSITY_KGM3 = 300.0;
  /**
   * Largest fraction of the vapour phase one step may remove. Emptying most of the vapour space in a single step makes
   * the constant-volume flash swing, because the liquid then flashes back to refill it. A time step that would remove
   * more is divided into shorter ones. The fraction is only a limit on the flow when the shortest step is reached, for
   * a vessel that is almost full of liquid.
   */
  private static final double MAX_VAPOUR_FRACTION_PER_STEP = 0.25;

  /**
   * Which inventory leaves through the blowdown valve.
   */
  public enum WithdrawalMode {
    /** Vapour when the inventory is multiphase, bulk when it is single phase. Default. */
    AUTO,
    /** Always discharge the bulk inventory composition. */
    BULK,
    /** Always discharge the vapour phase, as a top-mounted blowdown valve does. */
    VAPOUR
  }

  /** Largest number of times one time step is halved when a flash fails. */
  private static final int MAX_STEP_HALVINGS = 6;
  /** Largest relative error in vessel volume and internal energy of an accepted state. */
  private static final double STATE_TOLERANCE = 2.0e-3;

  private SystemInterface fluid;
  private final double vesselVolume; // m3
  private final double orificeDiameter; // m
  private final double dischargeCoefficient;
  private final double backPressure; // Pa absolute
  private double fireHeatInput; // W (constant; user can scale by API 521 §4.3 if needed)
  private double wallMass; // kg of metal (0 = ignore wall thermal mass)
  private double wallCp = 470.0; // J/(kg.K) carbon steel default
  private double wallHeatTransferCoeff = 50.0; // W/(m2.K) inside film
  private double wallArea = 0.0; // m2 (internal heat transfer area)
  private boolean fireHeatInputToWall = false; // true = external fire heats wall first
  private boolean temperatureDependentFire = false; // true = compute q_fire(T_surface) each step
  private double fireEmissivity = 0.9; // effective flame emissivity [-]
  private double fireFlameTempK = 1100.0; // effective radiating flame temperature [K]
  private double fireConvCoeff = 30.0; // flame-to-surface convective film coefficient [W/(m2.K)]
  private double fireExposedArea = 0.0; // fire-exposed surface area [m2]
  private double timeStep = 1.0; // s
  private double maxTime = 900.0; // s (15 min default)
  private double minPressure = 1.5e5; // Pa absolute - stop when reached
  private WithdrawalMode withdrawalMode = WithdrawalMode.AUTO;

  /**
   * Construct a depressurization simulator.
   *
   * @param fluid initial fluid in the vessel; must already have mixing rule set
   * @param vesselVolume internal vessel volume in m³
   * @param orificeDiameter blowdown orifice diameter in m
   * @param dischargeCoefficient orifice Cd (typical 0.61–0.85)
   * @param backPressure downstream absolute pressure in Pa (typically flare header)
   * @throws IllegalArgumentException if the fluid is missing, or if the volume, diameter or discharge coefficient is
   * not a finite positive number, or if the back pressure is negative or not finite
   */
  public DepressurizationSimulator(SystemInterface fluid, double vesselVolume, double orificeDiameter,
      double dischargeCoefficient, double backPressure) {
    if (fluid == null) {
      throw new IllegalArgumentException("fluid must not be null");
    }
    requirePositive(vesselVolume, "vesselVolume");
    requirePositive(orificeDiameter, "orificeDiameter");
    requirePositive(dischargeCoefficient, "dischargeCoefficient");
    if (!Double.isFinite(backPressure) || backPressure < 0.0) {
      throw new IllegalArgumentException("backPressure must be finite and not negative, got " + backPressure);
    }
    this.fluid = fluid;
    this.vesselVolume = vesselVolume;
    this.orificeDiameter = orificeDiameter;
    this.dischargeCoefficient = dischargeCoefficient;
    this.backPressure = backPressure;
  }

  private static void requirePositive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException(name + " must be a finite positive number, got " + value);
    }
  }

  /**
   * Set fire heat input per API 521 §4.3 (constant heat duty applied to the fluid unless wall-first heating is
   * enabled).
   *
   * @param qFire fire heat input in W (positive value)
   * @return this simulator for chaining
   */
  public DepressurizationSimulator setFireHeatInput(double qFire) {
    this.fireHeatInput = qFire;
    return this;
  }

  /**
   * Configure whether the fire heat input heats the wall before transferring to the fluid.
   *
   * <p>
   * If set to {@code true} and a wall model is configured, the external fire duty increases the lumped wall metal
   * temperature and the fluid receives heat through the internal film heat-transfer term. If no wall model is
   * configured, the heat duty is still applied directly to the fluid so fire heat is not silently discarded.
   *
   * @param fireHeatInputToWall true to route fire heat through the wall model
   * @return this simulator for chaining
   */
  public DepressurizationSimulator setFireHeatInputToWall(boolean fireHeatInputToWall) {
    this.fireHeatInputToWall = fireHeatInputToWall;
    return this;
  }

  /**
   * Configure a temperature-dependent fire boundary condition using a screening preset.
   *
   * <p>
   * Unlike {@link #setFireHeatInput(double)}, which applies a constant heat duty, this method recomputes the absorbed
   * fire heat each timestep from the flame radiation, convection and surface re-radiation. The absorbed flux therefore
   * decreases as the exposed surface (wall metal, or the fluid when no wall is modelled) heats up, which is the
   * physically correct behaviour for a fire boundary condition. The total fire duty is the absorbed flux multiplied by
   * the fire-exposed area.
   *
   * @param preset fire exposure preset (pool/jet, peak/background)
   * @param exposedAreaM2 fire-exposed surface area in m²; must be positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if {@code preset} is null or {@code exposedAreaM2} is not positive
   */
  public DepressurizationSimulator setFireExposure(FirePreset preset, double exposedAreaM2) {
    if (preset == null) {
      throw new IllegalArgumentException("preset must not be null");
    }
    if (exposedAreaM2 <= 0.0) {
      throw new IllegalArgumentException("exposedAreaM2 must be positive");
    }
    return setFireExposure(preset.getFlameEmissivity(), preset.getFlameTemperatureK(),
        preset.getConvectiveCoefficient(), exposedAreaM2);
  }

  /**
   * Configure a temperature-dependent fire boundary condition with explicit flame parameters.
   *
   * <p>
   * The absorbed heat flux toward an exposed surface at temperature {@code T_s} is
   * {@code q = epsilon_f * sigma * (T_rf^4 - T_s^4) + h_f * (T_rf - T_s)} and the fire duty is {@code q * exposedArea}.
   * The surface temperature is the lumped wall metal temperature when a wall model is configured, otherwise the fluid
   * temperature.
   *
   * @param emissivity effective flame emissivity from 0 to 1
   * @param flameTempK effective radiating flame temperature in K; must be positive
   * @param convCoeff flame-to-surface convective film coefficient in W/(m²·K)
   * @param exposedAreaM2 fire-exposed surface area in m²; must be positive
   * @return this simulator for chaining
   * @throws IllegalArgumentException if {@code flameTempK} or {@code exposedAreaM2} is not positive
   */
  public DepressurizationSimulator setFireExposure(double emissivity, double flameTempK, double convCoeff,
      double exposedAreaM2) {
    if (flameTempK <= 0.0) {
      throw new IllegalArgumentException("flameTempK must be positive");
    }
    if (exposedAreaM2 <= 0.0) {
      throw new IllegalArgumentException("exposedAreaM2 must be positive");
    }
    this.temperatureDependentFire = true;
    this.fireEmissivity = emissivity;
    this.fireFlameTempK = flameTempK;
    this.fireConvCoeff = convCoeff;
    this.fireExposedArea = exposedAreaM2;
    return this;
  }

  /**
   * Enable lumped-wall thermal modelling for metal temperature tracking (cold blowdown / MDMT).
   *
   * @param wallMass total wall metal mass in kg
   * @param wallArea internal heat transfer area in m²
   * @param wallSpecificHeat metal specific heat in J/(kg·K) (470 for carbon steel)
   * @param insideHTC inside film heat transfer coefficient in W/(m²·K)
   * @return this simulator for chaining
   */
  public DepressurizationSimulator setWall(double wallMass, double wallArea, double wallSpecificHeat,
      double insideHTC) {
    this.wallMass = wallMass;
    this.wallArea = wallArea;
    this.wallCp = wallSpecificHeat;
    this.wallHeatTransferCoeff = insideHTC;
    return this;
  }

  /**
   * Set the integration timestep (default 1 s).
   *
   * @param dt timestep in s
   * @return this simulator for chaining
   * @throws IllegalArgumentException if the timestep is not a finite positive number
   */
  public DepressurizationSimulator setTimeStep(double dt) {
    requirePositive(dt, "timeStep");
    this.timeStep = dt;
    return this;
  }

  /**
   * Set the maximum simulation time (default 900 s = 15 min).
   *
   * @param tMax maximum time in s
   * @return this simulator for chaining
   */
  public DepressurizationSimulator setMaxTime(double tMax) {
    this.maxTime = tMax;
    return this;
  }

  /**
   * Set the lower-bound stop pressure in Pa (default 1.5 bara = ~atmospheric).
   *
   * @param pMin stop pressure in Pa absolute
   * @return this simulator for chaining
   */
  public DepressurizationSimulator setStopPressure(double pMin) {
    this.minPressure = pMin;
    return this;
  }

  /**
   * Select which inventory leaves through the blowdown valve.
   *
   * <p>
   * A blowdown valve is mounted on top of the vessel, so for a separator, scrubber or knock-out drum that holds liquid
   * the discharged stream is vapour, and the liquid flashes as the pressure falls. Discharging the bulk composition
   * instead understates the flare load and overstates the cooling, and it does so without failing, because the mass
   * balance still closes. {@link WithdrawalMode#AUTO} (the default) uses vapour withdrawal whenever the inventory is
   * multiphase and is identical to {@link WithdrawalMode#BULK} for a single-phase inventory.
   *
   * @param mode the withdrawal mode to apply; null is ignored
   * @return this simulator for chaining
   */
  public DepressurizationSimulator setWithdrawalMode(WithdrawalMode mode) {
    if (mode != null) {
      this.withdrawalMode = mode;
    }
    return this;
  }

  /**
   * Current withdrawal mode.
   *
   * @return the configured withdrawal mode, never null
   */
  public WithdrawalMode getWithdrawalMode() {
    return withdrawalMode;
  }

  /**
   * Run the transient simulation and return the time-series result.
   *
   * @return result containing time, pressure, temperature, mass and metal-temperature trajectories
   */
  public DepressurizationResult run() {
    return run(null);
  }

  /**
   * Run the vessel balance, optionally retaining the material and enthalpy actually withdrawn in each interval.
   *
   * @param discharge optional discharge history in the vessel component order
   * @return vessel time-series result
   */
  DepressurizationResult run(BlowdownFlareLoad.Discharge discharge) {
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();

    double t = 0.0;
    double p0Pa = fluid.getPressure() * 1.0e5;

    // Align the fluid mole basis with the physical vessel inventory so the extensive
    // internal energy and enthalpy used in the energy balance below are consistent with
    // the discharged mass. Without this, a fluid supplied on a 1-mol (or phase-fraction)
    // basis produces an energy balance that drives the VU flash to a non-physical state
    // (instant pressure collapse, no cooling). Scale on VOLUME rather than on bulk density:
    // the two agree for a single phase, but for a multiphase inventory a density-based basis
    // leaves the fluid occupying more than the vessel, and the first constant-volume flash
    // then jumps the pressure above the stated operating point.
    double fluidVolume = fluid.getVolume("m3");
    for (int attempt = 0; attempt < 3 && fluidVolume > 0.0
        && Math.abs(fluidVolume - vesselVolume) / vesselVolume > 1.0e-9; attempt++) {
      scaleMoles(vesselVolume / fluidVolume);
      ops.TPflash();
      fluid.initProperties();
      fluidVolume = fluid.getVolume("m3");
    }
    VesselState state = new VesselState();
    state.readFrom(fluid);
    state.mass = fluid.getMolarMass() * fluid.getNumberOfMoles();
    state.wallTemp = state.tempK; // start at fluid temperature

    DepressurizationResult res = new DepressurizationResult();
    res.initialPressureBara = p0Pa / 1.0e5;
    res.fireHeatInputW = fireHeatInput;
    res.fireHeatInputRoutedToWall = fireHeatInputToWall && wallMass > 0.0 && wallArea > 0.0;
    res.append(t, state.pPa / 1.0e5, state.tempK, state.mass, state.wallTemp, 0.0);

    while (t < maxTime && state.pPa > minPressure && state.mass > 1.0e-6) {
      StepDischarge stepDischarge = new StepDischarge(fluid.getNumberOfComponents());
      if (!advance(timeStep, MAX_STEP_HALVINGS, state, stepDischarge, res)) {
        res.failureReason = String.format(Locale.ROOT,
            "Stopped after %.1f s: no fluid state with the vessel volume and energy was found "
                + "after %.2f bara and %.1f K",
            t, res.pressureBara.get(res.pressureBara.size() - 1), res.temperatureK.get(res.temperatureK.size() - 1));
        break;
      }
      if (discharge != null) {
        discharge.add(stepDischarge.componentRates, 1.0, stepDischarge.enthalpyRate);
      }
      t += timeStep;
      res.append(t, state.pPa / 1.0e5, state.tempK, state.mass, state.wallTemp, stepDischarge.massRate);
    }

    // Acceptance evaluation per API 521 §5.20
    res.evaluate(p0Pa);
    return res;
  }

  /**
   * Advance the vessel, with smaller steps when the fluid state can not be solved or when the step would empty too much
   * of the vapour space.
   *
   * <p>
   * A shorter step leaves the new state closer to the old one, which is the starting point of the flash. The step is
   * therefore halved until the flash succeeds. No approximate state is ever used instead, since one wrong pressure is
   * enough to change the answer to "is the pressure halved in time".
   * </p>
   *
   * @param dt step in s
   * @param halvingsLeft how many more times the step can be halved
   * @param state vessel state, updated when the step succeeds
   * @param stepDischarge collects what leaves the vessel during the full time step
   * @param res result that counts the failed flashes
   * @return {@code true} when the vessel has advanced by the full {@code dt}
   */
  private boolean advance(double dt, int halvingsLeft, VesselState state, StepDischarge stepDischarge,
      DepressurizationResult res) {
    StepOutcome outcome = tryStep(dt, halvingsLeft > 0, state, stepDischarge, res);
    if (outcome == StepOutcome.DONE) {
      return true;
    }
    if (outcome == StepOutcome.FLASH_FAILED) {
      res.vuFlashFallbackCount++;
    }
    return halvingsLeft > 0 && advance(0.5 * dt, halvingsLeft - 1, state, stepDischarge, res)
        && advance(0.5 * dt, halvingsLeft - 1, state, stepDischarge, res);
  }

  /**
   * Take one explicit step of the mass and energy balance.
   *
   * @param dt step in s
   * @param canBeDivided whether the caller can repeat the step with half the length
   * @param state vessel state, updated only when the step succeeds
   * @param stepDischarge collects what leaves the vessel, updated only when the step succeeds
   * @param res result that notes vapour withdrawal
   * @return the outcome. The fluid is back at its old state unless the step is done.
   */
  private StepOutcome tryStep(double dt, boolean canBeDivided, VesselState state, StepDischarge stepDischarge,
      DepressurizationResult res) {
    final double area = Math.PI * 0.25 * orificeDiameter * orificeDiameter;
    final double pPa = state.pPa;
    final double tempK = state.tempK;
    final double mass = state.mass;
    // Which inventory leaves the vessel. A top-mounted blowdown valve passes vapour, so for a
    // multiphase inventory the orifice, the discharged enthalpy and the removed composition must
    // all come from the vapour phase - taking bulk properties here understates the flare load and
    // overstates the cooling, without failing.
    int vapourIndex = -1;
    if (withdrawalMode != WithdrawalMode.BULK && fluid.getNumberOfPhases() > 1) {
      vapourIndex = vapourPhaseIndex(fluid);
    }
    boolean useVapour = vapourIndex >= 0;
    if (useVapour) {
      res.vapourWithdrawalUsed = true;
    }

    // Determine compressibility, gamma, MW from the discharged stream
    double mw;
    double cp;
    double cv;
    double dischargeDensity;
    if (useVapour) {
      neqsim.thermo.phase.PhaseInterface vapour = fluid.getPhase(vapourIndex);
      mw = vapour.getMolarMass(); // kg/mol
      cp = vapour.getCp("J/molK");
      cv = vapour.getCv("J/molK");
      dischargeDensity = vapour.getDensity("kg/m3");
    } else {
      mw = fluid.getMolarMass(); // kg/mol
      cp = fluid.getCp("J/molK");
      cv = fluid.getCv("J/molK");
      dischargeDensity = state.density;
    }
    double gamma = (cv > 0.0) ? cp / cv : 1.3;
    double R = 8.314;
    double z = pPa * mw / (dischargeDensity * R * tempK);
    if (z <= 0.0 || Double.isNaN(z)) {
      z = 1.0;
    }

    // Critical pressure ratio
    double critRatio = Math.pow(2.0 / (gamma + 1.0), gamma / (gamma - 1.0));
    double pRatio = backPressure / pPa;
    double mDot;
    if (pRatio <= critRatio) {
      // Choked
      mDot = dischargeCoefficient * area * pPa * Math.sqrt(gamma * mw / (z * R * tempK))
          * Math.pow(2.0 / (gamma + 1.0), (gamma + 1.0) / (2.0 * (gamma - 1.0)));
    } else {
      // Subsonic
      double term = (2.0 * gamma / (gamma - 1.0))
          * (Math.pow(pRatio, 2.0 / gamma) - Math.pow(pRatio, (gamma + 1.0) / gamma));
      if (term < 0.0) {
        term = 0.0;
      }
      mDot = dischargeCoefficient * area * pPa * Math.sqrt(mw / (z * R * tempK)) * Math.sqrt(term);
    }
    if (mDot < 0.0 || Double.isNaN(mDot)) {
      mDot = 0.0;
    }

    // Mass balance
    double dm = mDot * dt;
    if (dm > mass) {
      dm = mass;
    }
    if (useVapour && canBeDivided
        && dm / mw > MAX_VAPOUR_FRACTION_PER_STEP * fluid.getPhase(vapourIndex).getNumberOfMolesInPhase()) {
      return StepOutcome.TOO_LONG;
    }
    double newMass = mass - dm;

    // Specific enthalpy of the discharged stream (J/kg)
    double hSpec;
    if (useVapour) {
      neqsim.thermo.phase.PhaseInterface vapour = fluid.getPhase(vapourIndex);
      double vapourMass = vapour.getNumberOfMolesInPhase() * mw;
      hSpec = vapourMass > 0.0 ? vapour.getEnthalpy() / vapourMass : fluid.getEnthalpy() / mass;
    } else {
      hSpec = fluid.getEnthalpy() / mass;
    }

    // Energy balance: dU = -h*dm + Q_fire*dt + Q_wall*dt. External fire normally heats the
    // wall first when a wall model is configured; direct fluid heating remains the fallback.
    boolean fireThroughWall = fireHeatInputToWall && wallMass > 0.0 && wallArea > 0.0;
    // Effective fire duty. With a temperature-dependent fire boundary condition the absorbed
    // flux is recomputed from flame radiation + convection minus surface re-radiation, so the
    // duty falls as the exposed surface heats up. Otherwise the constant fireHeatInput is used.
    double effectiveFireHeat;
    if (temperatureDependentFire && fireExposedArea > 0.0) {
      double surfaceT = fireThroughWall ? state.wallTemp : tempK;
      double qRad = FireHeatLoadCalculator.generalizedStefanBoltzmannHeatFlux(fireEmissivity, 1.0, fireFlameTempK,
          surfaceT);
      double qConv = fireConvCoeff * (fireFlameTempK - surfaceT);
      double flux = qRad + qConv;
      if (flux < 0.0) {
        flux = 0.0;
      }
      effectiveFireHeat = flux * fireExposedArea;
    } else {
      effectiveFireHeat = fireHeatInput;
    }
    double directFireHeat = fireThroughWall ? 0.0 : effectiveFireHeat;
    double qWall = wallMass > 0.0 ? wallHeatTransferCoeff * wallArea * (state.wallTemp - tempK) : 0.0;
    double dU = (-hSpec * dm) + (directFireHeat * dt) + (qWall * dt);

    // Update wall temperature (if modelled)
    double newWallTemp = state.wallTemp;
    if (wallMass > 0.0) {
      // Simple lumped-wall: external fire heat minus heat transferred from wall to fluid
      double externalWallHeat = fireThroughWall ? effectiveFireHeat : 0.0;
      double dWallTemp = (externalWallHeat - qWall) * dt / (wallMass * wallCp);
      newWallTemp += dWallTemp;
    }

    SystemInterface previousFluid = fluid.clone();
    // New internal energy
    double uBefore = fluid.getInternalEnergy();
    double newU = uBefore + dU;
    // Update fluid state by VU flash (constant volume, new internal energy).
    // Vapour withdrawal removes the vapour composition; bulk withdrawal scales every component.
    double[] withdrawnFractions = useVapour ? fluid.getPhase(vapourIndex).getMolarComposition()
        : fluid.getMolarComposition();
    if (useVapour) {
      double removedMoles = removePhaseMoles(vapourIndex, dm / mw);
      if (removedMoles < dm / mw) {
        mDot = removedMoles * mw / dt;
      }
      dm = removedMoles * mw;
      newMass = mass - dm;
      // recompute against the pre-removal internal energy, since capping can change dm
      newU = uBefore + (-hSpec * dm) + (directFireHeat * dt) + (qWall * dt);
    } else if (mass > 0.0) {
      scaleMoles(newMass / mass);
    }
    if (!flashToVolumeAndEnergy(newU)) {
      fluid = previousFluid;
      return StepOutcome.FLASH_FAILED;
    }
    stepDischarge.add(withdrawnFractions, dm / (mw * timeStep), hSpec * dm / timeStep, mDot * (dt / timeStep));
    state.readFrom(fluid);
    // under vapour withdrawal the inventory left behind is whatever the flash resolved, so read it
    // back rather than carrying the estimate forward
    state.mass = useVapour ? fluid.getMolarMass() * fluid.getNumberOfMoles() : newMass;
    state.wallTemp = newWallTemp;
    return StepOutcome.DONE;
  }

  /**
   * Bring the fluid to the vessel volume at a given internal energy, and check that it got there.
   *
   * @param internalEnergy total internal energy in J
   * @return {@code true} when the fluid has the vessel volume and the energy, {@code false} when the flash failed
   */
  private boolean flashToVolumeAndEnergy(double internalEnergy) {
    try {
      new ThermodynamicOperations(fluid).VUflash(vesselVolume, internalEnergy, "m3", "J");
      fluid.initProperties();
      double energyScale = Math.max(Math.abs(internalEnergy),
          fluid.getNumberOfMoles() * ThermodynamicConstantsInterface.R * fluid.getTemperature());
      double volumeError = Math.abs(fluid.getVolume("m3") - vesselVolume) / vesselVolume;
      double energyError = Math.abs(fluid.getInternalEnergy() - internalEnergy) / energyScale;
      return fluid.getPressure() > 0.0 && fluid.getTemperature() > 0.0 && volumeError <= STATE_TOLERANCE
          && energyError <= STATE_TOLERANCE;
    } catch (RuntimeException ex) {
      logger.debug("Blowdown step could not be flashed", ex);
      return false;
    }
  }

  /**
   * Scale the total mole inventory of the fluid by the given factor while preserving the composition (mole fractions).
   * Each component's moles are adjusted by adding a delta of {@code currentMoles * (factor - 1)}.
   *
   * @param factor the multiplicative scaling factor for the total moles; values &lt;= 0, NaN or equal to 1 are ignored
   */
  private void scaleMoles(double factor) {
    if (factor <= 0.0 || Double.isNaN(factor) || Math.abs(factor - 1.0) < 1.0e-12) {
      return;
    }
    int nc = fluid.getNumberOfComponents();
    for (int i = 0; i < nc; i++) {
      double cur = fluid.getComponent(i).getNumberOfmoles();
      fluid.addComponent(i, cur * (factor - 1.0));
    }
    fluid.init(0);
  }

  /**
   * Index of the phase that leaves through a top-mounted blowdown valve.
   *
   * <p>
   * The phase is selected by <b>lowest density</b>, not by the phase type label. A flash of a rich hydrocarbon mixture
   * can report the oil phase as {@code GAS} at moderate pressure, and a type-based selection then discharges liquid
   * while the mass balance still closes, so the error is silent.
   *
   * @param system the flashed fluid to inspect; must not be null
   * @return the index of the lightest phase, or -1 when no phase is light enough to be the vapour
   */
  public static int vapourPhaseIndex(SystemInterface system) {
    if (system == null || system.getNumberOfPhases() < 1) {
      return -1;
    }
    int index = -1;
    double lowest = Double.MAX_VALUE;
    for (int i = 0; i < system.getNumberOfPhases(); i++) {
      double rho = system.getPhase(i).getDensity("kg/m3");
      if (!Double.isNaN(rho) && rho < lowest) {
        lowest = rho;
        index = i;
      }
    }
    return lowest > VAPOUR_PHASE_MAX_DENSITY_KGM3 ? -1 : index;
  }

  /**
   * Remove moles from the vessel using the composition of one phase.
   *
   * <p>
   * Component amounts are taken as {@code phaseMoles * x_i} because a component object reached through a phase does not
   * reliably report a phase-local mole count.
   *
   * @param phaseIndex index of the phase being discharged
   * @param molesToRemove total moles to remove; capped at a fraction of the phase inventory so the constant-volume
   * flash keeps a phase to work with and the pressure trajectory stays stable
   * @return the moles actually removed
   */
  private double removePhaseMoles(int phaseIndex, double molesToRemove) {
    if (molesToRemove <= 0.0 || Double.isNaN(molesToRemove)) {
      return 0.0;
    }
    neqsim.thermo.phase.PhaseInterface phase = fluid.getPhase(phaseIndex);
    double available = phase.getNumberOfMolesInPhase();
    double removed = Math.min(molesToRemove, available * MAX_VAPOUR_FRACTION_PER_STEP);
    if (removed <= 0.0) {
      return 0.0;
    }
    int nc = fluid.getNumberOfComponents();
    for (int i = 0; i < nc; i++) {
      double dn = removed * phase.getComponent(i).getx();
      if (dn > 0.0) {
        fluid.addComponent(i, -dn);
      }
    }
    fluid.init(0);
    return removed;
  }

  /** Outcome of one attempted step. */
  private enum StepOutcome {
    /** The vessel has advanced. */
    DONE,
    /** The step would remove too much of the vapour phase and must be divided. */
    TOO_LONG,
    /** No fluid state with the new volume and energy was found. */
    FLASH_FAILED
  }

  /** Conditions in the vessel between two steps. */
  private static final class VesselState {
    private double pPa;
    private double tempK;
    private double density; // kg/m3
    private double mass; // kg
    private double wallTemp; // K

    private void readFrom(SystemInterface fluid) {
      tempK = fluid.getTemperature();
      pPa = fluid.getPressure() * 1.0e5;
      density = fluid.getDensity("kg/m3");
    }
  }

  /** What leaves the vessel during one time step, as average rates over the whole time step. */
  private static final class StepDischarge {
    private final double[] componentRates; // mol/s
    private double enthalpyRate; // W
    private double massRate; // kg/s

    private StepDischarge(int numberOfComponents) {
      componentRates = new double[numberOfComponents];
    }

    private void add(double[] fractions, double molarRate, double addedEnthalpyRate, double addedMassRate) {
      for (int i = 0; i < componentRates.length; i++) {
        componentRates[i] += fractions[i] * molarRate;
      }
      enthalpyRate += addedEnthalpyRate;
      massRate += addedMassRate;
    }
  }

  // ----------------------------------------------------------------------
  // Result holder
  // ----------------------------------------------------------------------

  /**
   * Time-series result of a depressurization run with API 521 acceptance flags.
   */
  public static class DepressurizationResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Initial absolute pressure in bara. */
    public double initialPressureBara;
    /** Fire heat input in W used in the transient. */
    public double fireHeatInputW;
    /** True when the configured fire heat input is routed through the lumped wall model. */
    public boolean fireHeatInputRoutedToWall;
    /** Number of failed VU flashes. Each one was repeated with a time step of half the length. */
    public int vuFlashFallbackCount;
    /**
     * Why the simulation stopped before its end, or {@code null} when it was completed. All points in the time series
     * are solved states also when this is set, but the acceptance criteria are then not evaluated and stay
     * {@code false}.
     */
    public String failureReason;
    /** True when at least one time step discharged the vapour phase rather than the bulk inventory. */
    public boolean vapourWithdrawalUsed;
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
    /** Instantaneous discharge mass flow in kg/s. */
    public final List<Double> massFlowKgPerS = new ArrayList<>();

    /** Time to reach 50% of initial absolute pressure (s). NaN if not reached. */
    public double timeToHalfPressure = Double.NaN;
    /** Time to reach 7 barg (8 bara). NaN if not reached. */
    public double timeTo7BargS = Double.NaN;
    /** Minimum fluid temperature seen during blowdown (K). */
    public double minFluidTemperatureK = Double.POSITIVE_INFINITY;
    /** Minimum wall metal temperature seen during blowdown (K). */
    public double minWallTemperatureK = Double.POSITIVE_INFINITY;
    /** Maximum absolute pressure seen during blowdown (bara). */
    public double maxPressureBara = Double.NEGATIVE_INFINITY;
    /** Maximum fluid temperature seen during blowdown (K). */
    public double maxFluidTemperatureK = Double.NEGATIVE_INFINITY;
    /** Maximum wall metal temperature seen during blowdown (K). */
    public double maxWallTemperatureK = Double.NEGATIVE_INFINITY;

    /** True if fluid pressure halved within 15 minutes (API 521 §5.20.2). */
    public boolean halfPressureCriterionMet;
    /** True if reached 7 barg within 15 minutes (fire case). */
    public boolean sevenBargCriterionMet;
    /** True if pressure never increases beyond numerical tolerance. */
    public boolean pressureMonotonicNonIncreasing = true;
    /** True if inventory mass never increases beyond numerical tolerance. */
    public boolean massMonotonicNonIncreasing = true;

    void append(double t, double pBara, double tempK, double mass, double wallTempK, double mDot) {
      if (!pressureBara.isEmpty()) {
        double previousPressureBara = pressureBara.get(pressureBara.size() - 1);
        double pressureToleranceBara = Math.max(PRESSURE_MONOTONIC_ABSOLUTE_TOLERANCE_BARA,
            Math.abs(previousPressureBara) * PRESSURE_MONOTONIC_RELATIVE_TOLERANCE);
        if (pBara > previousPressureBara + pressureToleranceBara) {
          pressureMonotonicNonIncreasing = false;
        }
      }
      if (!massKg.isEmpty()) {
        double previousMassKg = massKg.get(massKg.size() - 1);
        double massToleranceKg = Math.max(1.0e-8, Math.abs(previousMassKg) * MASS_MONOTONIC_RELATIVE_TOLERANCE);
        if (mass > previousMassKg + massToleranceKg) {
          massMonotonicNonIncreasing = false;
        }
      }
      time.add(t);
      pressureBara.add(pBara);
      temperatureK.add(tempK);
      massKg.add(mass);
      this.wallTempK.add(wallTempK);
      massFlowKgPerS.add(mDot);
      if (tempK < minFluidTemperatureK) {
        minFluidTemperatureK = tempK;
      }
      if (wallTempK < minWallTemperatureK) {
        minWallTemperatureK = wallTempK;
      }
      if (pBara > maxPressureBara) {
        maxPressureBara = pBara;
      }
      if (tempK > maxFluidTemperatureK) {
        maxFluidTemperatureK = tempK;
      }
      if (wallTempK > maxWallTemperatureK) {
        maxWallTemperatureK = wallTempK;
      }
    }

    void evaluate(double p0Pa) {
      double halfP = 0.5 * p0Pa;
      double sevenBargPa = 8.0e5;
      for (int i = 0; i < time.size(); i++) {
        double pPa = pressureBara.get(i) * 1.0e5;
        if (Double.isNaN(timeToHalfPressure) && pPa <= halfP) {
          timeToHalfPressure = interpolatedCrossingTime(i, halfP);
        }
        if (Double.isNaN(timeTo7BargS) && pPa <= sevenBargPa) {
          timeTo7BargS = interpolatedCrossingTime(i, sevenBargPa);
        }
      }
      if (!isCompleted()) {
        return;
      }
      halfPressureCriterionMet = !Double.isNaN(timeToHalfPressure) && timeToHalfPressure <= 900.0;
      sevenBargCriterionMet = !Double.isNaN(timeTo7BargS) && timeTo7BargS <= 900.0;
    }

    /**
     * Tell whether the simulation reached its end time or stop pressure.
     *
     * @return {@code false} when it stopped because a fluid state could not be solved, see {@link #failureReason}
     */
    public boolean isCompleted() {
      return failureReason == null;
    }

    /**
     * Interpolates the time where pressure crosses a target pressure.
     *
     * @param index index of the first point at or below the target pressure
     * @param targetPressurePa target pressure in Pa absolute
     * @return linearly interpolated crossing time in seconds
     */
    private double interpolatedCrossingTime(int index, double targetPressurePa) {
      if (index <= 0) {
        return time.get(index);
      }
      double previousPressurePa = pressureBara.get(index - 1) * 1.0e5;
      double currentPressurePa = pressureBara.get(index) * 1.0e5;
      double previousTime = time.get(index - 1);
      double currentTime = time.get(index);
      double pressureDropPa = previousPressurePa - currentPressurePa;
      if (Math.abs(pressureDropPa) < 1.0e-12) {
        return currentTime;
      }
      double fraction = (previousPressurePa - targetPressurePa) / pressureDropPa;
      if (fraction < 0.0) {
        fraction = 0.0;
      } else if (fraction > 1.0) {
        fraction = 1.0;
      }
      return previousTime + fraction * (currentTime - previousTime);
    }

    /**
     * Check minimum metal temperature against an MDMT threshold.
     *
     * @param mdmtK the design MDMT in K
     * @return true if minimum wall temperature is greater than or equal to MDMT
     */
    public boolean meetsMDMT(double mdmtK) {
      return minWallTemperatureK >= mdmtK;
    }

    /**
     * Evaluate this depressurization result against STS0131 fire escalation acceptance criteria.
     *
     * @param criteria configured STS0131 acceptance criteria
     * @return acceptance result with pass or fail flags and interpolated values
     * @throws IllegalArgumentException if {@code criteria} is null
     */
    public STS0131AcceptanceResult evaluateSTS0131(STS0131AcceptanceCriteria criteria) {
      if (criteria == null) {
        throw new IllegalArgumentException("criteria must not be null");
      }
      return criteria.evaluate(this);
    }

    /**
     * Build a brief human-readable summary of the API 521 acceptance results.
     *
     * @return summary string
     */
    public String summary() {
      StringBuilder sb = new StringBuilder();
      sb.append("Depressurization summary (API 521 §5.20):\n");
      sb.append(String.format("  Initial pressure        : %.2f bara%n", initialPressureBara));
      sb.append(String.format("  Time to half pressure   : %.1f s%n", timeToHalfPressure));
      sb.append(String.format("  Time to 7 barg          : %.1f s%n", timeTo7BargS));
      sb.append(String.format("  Min fluid temperature   : %.2f K%n", minFluidTemperatureK));
      sb.append(String.format("  Min wall  temperature   : %.2f K%n", minWallTemperatureK));
      sb.append(String.format("  VU-flash fallbacks      : %d%n", vuFlashFallbackCount));
      if (isCompleted()) {
        sb.append("  Half-pressure criterion : ").append(halfPressureCriterionMet).append('\n');
        sb.append("  7 barg criterion        : ").append(sevenBargCriterionMet).append('\n');
      } else {
        sb.append("  Half-pressure criterion : not evaluated\n");
        sb.append("  7 barg criterion        : not evaluated\n");
        sb.append("  Reason                  : ").append(failureReason).append('\n');
      }
      return sb.toString();
    }
  }
}
