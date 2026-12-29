package neqsim.process.safety.depressurization;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.util.fire.FireHeatLoadCalculator;
import neqsim.process.util.fire.VesselHeatTransferCalculator;
import neqsim.process.util.heattransfer.VesselHeatTransferCorrelations;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Non-equilibrium (two-temperature) blowdown model for a fire-exposed pressurized vessel.
 *
 * <p>
 * Conventional blowdown models assume a single fluid temperature. Experiments and rigorous simulations (Haque,
 * Richardson and Saville's BLOWDOWN; the partial-pressure / non-equilibrium method, NEM) show that during
 * depressurizing fire exposure the gas (vapour) space and the liquid space evolve at markedly different temperatures:
 * the vapour can superheat by several hundred kelvin while the boiling liquid stays pinned near its saturation
 * temperature. This gas–liquid temperature bifurcation is missed by single-temperature models and is the governing
 * input for low-metal- temperature and wall-rupture assessments.
 * </p>
 *
 * <p>
 * The model carries two temperature zones (vapour and liquid) at a shared, vapour-controlled pressure. Each zone is a
 * child {@link SystemInterface} (extracted with {@code phaseToSystem}) flashed independently each step for its
 * properties. The wall has a dry zone behind the vapour and a wetted zone behind the liquid. The wetted wall drives
 * nucleate boiling (Rohsenow,
 * {@link VesselHeatTransferCorrelations#rohsenowNucleateBoilingHeatFlux(double, double, double, double, double, double, double, double, double, double)}),
 * and a series-resistance interfacial term couples the two zones. Boil-off transfers moles from the liquid zone to the
 * vapour zone, and the vapour discharges through a choked / subsonic orifice.
 * </p>
 *
 * <p>
 * <b>Wall model.</b> Each wall zone is a flat metal slab with one-dimensional conduction through its thickness, one
 * temperature along its height and constant properties. The vapour-side film coefficient follows from natural
 * convection at the vapour state of each step. Metal moves from the wetted to the dry zone as the liquid level falls.
 * The outside is heated by the fire or is adiabatic. The model has no heat leak from the surroundings, no conduction
 * along the wall between the zones, no insulation, and no local effects at nozzles, supports or the blowdown line.
 * Those can be colder than {@link NemResult#minimumMetalTemperatureK}, so the result is a screening value and not a
 * qualified minimum design metal temperature.
 * </p>
 *
 * <p>
 * This is a screening-grade NEM: it captures the qualitative gas–liquid bifurcation and depressurization trend rather
 * than a rigorous coupled VLE march, and all flashes are guarded so a transient property failure degrades a single step
 * instead of aborting the run.
 * </p>
 *
 * <p>
 * <b>References:</b> Haque, Richardson, Saville et al. (1992), Trans. IChemE 70(B); Mahgerefteh et al. blowdown
 * studies; API STD 521 §4.3.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public class NonEquilibriumBlowdownModel implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(NonEquilibriumBlowdownModel.class);
  private static final double GAS_CONSTANT = 8.314;

  /**
   * Lower physical floor for any zone temperature in K. The explicit integration is stiff for the wetted-wall boiling
   * coupling; this floor keeps a divergent step from producing an unphysical (negative absolute) temperature in a
   * screening run.
   */
  private static final double MIN_ZONE_TEMPERATURE_K = 100.0;

  /** Film coefficient in W/(m²·K) used only until the first one can be calculated from vapour properties. */
  private static final double FALLBACK_GAS_COEFFICIENT = 30.0;

  private final SystemInterface fluid;
  private final double vesselVolume;
  private final double orificeDiameter;
  private final double dischargeCoefficient;
  private final double backPressure;

  private double fireEmissivity = 0.9;
  private double fireFlameTempK = 1100.0;
  private double fireConvCoeff = 30.0;
  private double fireExposedArea = 0.0;
  private boolean fireEnabled = true;
  private boolean flashBoilOffEnabled = true;

  private double wallMass = 0.0;
  private double wallCp = 470.0;
  private double wallConductivity = 45.0;
  private double wallDensity = 7850.0;
  /** User-supplied vapour-side film coefficient in W/(m²·K); NaN means that it is calculated in every step. */
  private double insideGasCoefficient = Double.NaN;
  private double interfacialCoefficient = 200.0;
  private double interfaceArea = 0.0;

  private double latentHeat = 350000.0;
  private double surfaceTension = 0.015;
  private double surfaceFluidConstant = 0.011;
  private double criticalHeatFlux = 1.0e6;
  private double effectiveBoilingCoefficient = 5000.0;

  private double timeStep = 1.0;
  private double maxTime = 900.0;
  private double minPressure = 1.5e5;

  /**
   * Constructs a non-equilibrium blowdown model.
   *
   * @param fluid initial two-phase fluid in the vessel; mixing rule must already be set
   * @param vesselVolume internal vessel volume in m³; must be positive
   * @param orificeDiameter blowdown orifice diameter in m; must be positive
   * @param dischargeCoefficient orifice discharge coefficient (typically 0.61 to 0.85)
   * @param backPressure downstream absolute pressure in Pa
   * @throws IllegalArgumentException if {@code fluid} is null or a dimension is not positive
   */
  public NonEquilibriumBlowdownModel(SystemInterface fluid, double vesselVolume, double orificeDiameter,
      double dischargeCoefficient, double backPressure) {
    if (fluid == null) {
      throw new IllegalArgumentException("fluid must not be null");
    }
    if (vesselVolume <= 0.0 || orificeDiameter <= 0.0) {
      throw new IllegalArgumentException("vesselVolume and orificeDiameter must be positive");
    }
    this.fluid = fluid;
    this.vesselVolume = vesselVolume;
    this.orificeDiameter = orificeDiameter;
    this.dischargeCoefficient = dischargeCoefficient;
    this.backPressure = backPressure;
  }

  /**
   * Switches the fire boundary condition on or off.
   *
   * <p>
   * The model applies a fire to the wall by default, also when {@link #setFireExposure(double, double, double, double)}
   * has not been called (default flame 1100 K on an area of 4 V^(2/3)). For a cold (no-fire) blowdown, for example a
   * minimum design metal temperature check, call {@code setFireEnabled(false)}: the wall then exchanges heat only with
   * the vessel contents and the outside is adiabatic. Compare {@link NemResult#minimumMetalTemperatureK}, the coldest
   * inner surface, with the design temperature. It is a screening value: nozzles, supports and local jets are not
   * modelled.
   * </p>
   *
   * @param enabled true to heat the wall with the configured fire (default), false for no external heat input
   * @return this model for chaining
   */
  public NonEquilibriumBlowdownModel setFireEnabled(boolean enabled) {
    this.fireEnabled = enabled;
    return this;
  }

  /**
   * Switches isenthalpic flash boil-off of the liquid zone on or off.
   *
   * <p>
   * When enabled (default), the liquid zone is flashed isenthalpically to the new vapour pressure every step and the
   * vapour it forms is moved to the vapour zone, cooling the liquid. Disable it only to reproduce results made before
   * this step existed, when the liquid boiled from wall heat alone.
   * </p>
   *
   * @param enabled true to flash the liquid zone at each new pressure (default)
   * @return this model for chaining
   */
  public NonEquilibriumBlowdownModel setFlashBoilOffEnabled(boolean enabled) {
    this.flashBoilOffEnabled = enabled;
    return this;
  }

  /**
   * Configures the radiative-convective fire boundary condition acting on the wall.
   *
   * @param emissivity effective flame emissivity from 0 to 1
   * @param flameTempK effective radiating flame temperature in K; must be positive
   * @param convCoeff flame-to-wall convective film coefficient in W/(m²·K)
   * @param exposedAreaM2 fire-exposed external area in m²; must be positive
   * @return this model for chaining
   * @throws IllegalArgumentException if {@code flameTempK} or {@code exposedAreaM2} is not positive
   */
  public NonEquilibriumBlowdownModel setFireExposure(double emissivity, double flameTempK, double convCoeff,
      double exposedAreaM2) {
    if (flameTempK <= 0.0 || exposedAreaM2 <= 0.0) {
      throw new IllegalArgumentException("flameTempK and exposedAreaM2 must be positive");
    }
    this.fireEmissivity = emissivity;
    this.fireFlameTempK = flameTempK;
    this.fireConvCoeff = convCoeff;
    this.fireExposedArea = exposedAreaM2;
    return this;
  }

  /**
   * Configures the wall thermal mass. Both fire-exposed and cold runs require this input.
   *
   * @param wallMass total wall metal mass in kg; must be finite and positive
   * @param wallSpecificHeat metal specific heat in J/(kg·K); must be finite and positive
   * @return this model for chaining
   * @throws IllegalArgumentException if either input or their product is not finite and positive
   */
  public NonEquilibriumBlowdownModel setWall(double wallMass, double wallSpecificHeat) {
    if (!(wallMass > 0.0) || !Double.isFinite(wallMass)) {
      throw new IllegalArgumentException("wallMass must be finite and positive");
    }
    if (!(wallSpecificHeat > 0.0) || !Double.isFinite(wallSpecificHeat)) {
      throw new IllegalArgumentException("wallSpecificHeat must be finite and positive");
    }
    double wallHeatCapacity = wallMass * wallSpecificHeat;
    if (!(wallHeatCapacity > 0.0) || !Double.isFinite(wallHeatCapacity)) {
      throw new IllegalArgumentException("wall heat capacity must be finite and positive");
    }
    this.wallMass = wallMass;
    this.wallCp = wallSpecificHeat;
    return this;
  }

  /**
   * Sets the metal properties that give the wall thickness and the temperature difference through the wall.
   *
   * <p>
   * The thickness is the wall mass divided by the density and the wall area. The defaults, 45 W/(m·K) and 7850 kg/m³,
   * are typical for carbon steel. Use about 15 W/(m·K) and 7900 kg/m³ for austenitic stainless steel.
   * </p>
   *
   * @param conductivity metal thermal conductivity in W/(m·K); must be finite and positive
   * @param density metal density in kg/m³; must be finite and positive
   * @return this model for chaining
   * @throws IllegalArgumentException if an argument is not finite and positive
   */
  public NonEquilibriumBlowdownModel setWallMaterial(double conductivity, double density) {
    if (!(conductivity > 0.0) || !Double.isFinite(conductivity) || !(density > 0.0) || !Double.isFinite(density)) {
      throw new IllegalArgumentException("wall conductivity and density must be finite and positive");
    }
    this.wallConductivity = conductivity;
    this.wallDensity = density;
    return this;
  }

  /**
   * Overrides the calculated vapour-side wall film coefficient with a constant.
   *
   * <p>
   * Without this call the coefficient is calculated in every step from natural convection of the vapour, see
   * {@link NemResult#insideGasCoefficient}. It is several hundred W/(m²·K) at high pressure and about 10 to 20 W/(m²·K)
   * near atmospheric pressure, so one constant does not fit a whole blowdown.
   * </p>
   *
   * @param insideGasCoefficient vapour-side film coefficient in W/(m²·K); must be finite and positive
   * @return this model for chaining
   * @throws IllegalArgumentException if {@code insideGasCoefficient} is not finite and positive
   */
  public NonEquilibriumBlowdownModel setInsideGasCoefficient(double insideGasCoefficient) {
    if (!(insideGasCoefficient > 0.0) || !Double.isFinite(insideGasCoefficient)) {
      throw new IllegalArgumentException("insideGasCoefficient must be finite and positive");
    }
    this.insideGasCoefficient = insideGasCoefficient;
    return this;
  }

  /**
   * Sets the gas–liquid interfacial heat-transfer coefficient and interface area.
   *
   * @param coefficient interfacial heat-transfer coefficient in W/(m²·K); must be positive
   * @param areaM2 interface area in m²; must be positive
   * @return this model for chaining
   * @throws IllegalArgumentException if an argument is not positive
   */
  public NonEquilibriumBlowdownModel setInterfacial(double coefficient, double areaM2) {
    if (coefficient <= 0.0 || areaM2 <= 0.0) {
      throw new IllegalArgumentException("interfacial coefficient and area must be positive");
    }
    this.interfacialCoefficient = coefficient;
    this.interfaceArea = areaM2;
    return this;
  }

  /**
   * Sets the latent heat of vaporization used for the boil-off mass transfer.
   *
   * @param latentHeat latent heat in J/kg; must be positive
   * @return this model for chaining
   * @throws IllegalArgumentException if {@code latentHeat} is not positive
   */
  public NonEquilibriumBlowdownModel setLatentHeat(double latentHeat) {
    if (latentHeat <= 0.0) {
      throw new IllegalArgumentException("latentHeat must be positive");
    }
    this.latentHeat = latentHeat;
    return this;
  }

  /**
   * Sets the integration time step.
   *
   * @param dt time step in s; must be positive
   * @return this model for chaining
   * @throws IllegalArgumentException if {@code dt} is not positive
   */
  public NonEquilibriumBlowdownModel setTimeStep(double dt) {
    if (dt <= 0.0) {
      throw new IllegalArgumentException("dt must be positive");
    }
    this.timeStep = dt;
    return this;
  }

  /**
   * Sets the maximum simulation time.
   *
   * @param tMax maximum time in s; must be positive
   * @return this model for chaining
   * @throws IllegalArgumentException if {@code tMax} is not positive
   */
  public NonEquilibriumBlowdownModel setMaxTime(double tMax) {
    if (tMax <= 0.0) {
      throw new IllegalArgumentException("tMax must be positive");
    }
    this.maxTime = tMax;
    return this;
  }

  /**
   * Sets the stop pressure.
   *
   * @param pMin stop pressure in Pa absolute; must be positive
   * @return this model for chaining
   * @throws IllegalArgumentException if {@code pMin} is not positive
   */
  public NonEquilibriumBlowdownModel setStopPressure(double pMin) {
    if (pMin <= 0.0) {
      throw new IllegalArgumentException("pMin must be positive");
    }
    this.minPressure = pMin;
    return this;
  }

  /**
   * Runs the non-equilibrium blowdown transient.
   *
   * @return a {@link NemResult} with the vapour-zone and liquid-zone temperature, pressure and mass trajectories
   * @throws IllegalStateException if the wall heat capacity is missing or invalid, or the initial fluid does not flash
   * into coexisting vapour and liquid zones
   */
  public NemResult run() {
    double wallHeatCapacity = wallMass * wallCp;
    if (!(wallHeatCapacity > 0.0) || !Double.isFinite(wallHeatCapacity)) {
      throw new IllegalStateException("Call setWall(mass, specificHeat) with explicit wall inputs before run()");
    }
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    ops.TPflash();
    fluid.initProperties();
    if (fluid.getNumberOfPhases() < 2 || !fluid.hasPhaseType("gas")
        || !(fluid.hasPhaseType("oil") || fluid.hasPhaseType("aqueous"))) {
      throw new IllegalStateException(
          "NonEquilibriumBlowdownModel requires an initial coexisting vapour and liquid phase");
    }
    // Charge the fluid so its volume fills the vessel at the initial pressure and temperature.
    // A composition supplied as mole fractions carries only about one mole in total, which would
    // leave the vessel near-empty and collapse the pressure to back-pressure in the first step.
    double initialFluidVolume = fluid.getVolume("m3");
    if (initialFluidVolume > 0.0) {
      double chargeScale = vesselVolume / initialFluidVolume;
      // Scale each component's moles so the composition and molar mass are preserved.
      scaleMoles(fluid, chargeScale);
      ops.TPflash();
      fluid.initProperties();
    }
    SystemInterface gas = fluid.phaseToSystem("gas");
    SystemInterface liquid = fluid.hasPhaseType("oil") ? fluid.phaseToSystem("oil") : fluid.phaseToSystem("aqueous");
    // The extracted liquid has no density before its first flash, so the volume comes from the flashed vessel fluid.
    double initialLiquidVolume = fluid.getPhase(fluid.hasPhaseType("oil") ? "oil" : "aqueous").getVolume("m3");
    ThermodynamicOperations gasOps = new ThermodynamicOperations(gas);
    ThermodynamicOperations liqOps = new ThermodynamicOperations(liquid);

    double pPa = fluid.getPressure() * 1.0e5;
    double tGas = fluid.getTemperature();
    double tLiq = fluid.getTemperature();
    double effInterfaceArea = interfaceArea > 0.0 ? interfaceArea : Math.pow(vesselVolume, 2.0 / 3.0);
    double effExternalArea = fireExposedArea > 0.0 ? fireExposedArea : 4.0 * Math.pow(vesselVolume, 2.0 / 3.0);
    final double orificeArea = Math.PI * 0.25 * orificeDiameter * orificeDiameter;

    // The metal behind the vapour and the metal behind the liquid are separate zones: a boiling liquid cools its wall
    // many times faster than the vapour does, and one common wall would hide the coldest metal in an average.
    double wallThickness = wallMass / (wallDensity * effExternalArea);
    double initialWettedArea = effExternalArea * wettedFraction(initialLiquidVolume);
    double heatCapacityPerArea = wallHeatCapacity / effExternalArea;
    BlowdownWallZone dryWall = new BlowdownWallZone(wallThickness, wallConductivity, heatCapacityPerArea,
        effExternalArea - initialWettedArea, tGas);
    BlowdownWallZone wettedWall = new BlowdownWallZone(wallThickness, wallConductivity, heatCapacityPerArea,
        initialWettedArea, tLiq);

    NemResult res = new NemResult();
    res.initialPressureBara = pPa / 1.0e5;
    res.wallThicknessM = wallThickness;
    res.insideGasCoefficientCalculated = Double.isNaN(insideGasCoefficient);

    double t = 0.0;
    double gasFilm = res.insideGasCoefficientCalculated ? FALLBACK_GAS_COEFFICIENT : insideGasCoefficient;
    res.append(t, pPa / 1.0e5, tGas, tLiq, massOf(gas), massOf(liquid));
    res.appendWall(dryWall, wettedWall);

    while (t < maxTime && pPa > minPressure && massOf(gas) > 1.0e-6) {
      // --- Vapour-zone properties ---
      double rhoGas;
      double mwGas;
      double cpGasMass;
      double gamma;
      double z;
      try {
        gas.setTemperature(tGas);
        gas.setPressure(pPa / 1.0e5);
        gasOps.TPflash();
        gas.initProperties();
        rhoGas = gas.getDensity("kg/m3");
        mwGas = gas.getMolarMass();
        double cpMol = gas.getCp("J/molK");
        double cvMol = gas.getCv("J/molK");
        gamma = cvMol > 0.0 ? cpMol / cvMol : 1.3;
        cpGasMass = mwGas > 0.0 ? cpMol / mwGas : 2000.0;
        z = (rhoGas > 0.0 && mwGas > 0.0) ? pPa * mwGas / (rhoGas * GAS_CONSTANT * tGas) : 1.0;
        if (z <= 0.0 || Double.isNaN(z)) {
          z = 1.0;
        }
      } catch (Exception ex) {
        logger.debug("vapour-zone flash fallback at t={}: {}", t, ex.getMessage());
        res.flashFallbackCount++;
        break;
      }

      // --- Liquid-zone properties ---
      double rhoLiq;
      double mwLiq;
      double cpLiqMass;
      double liquidEnthalpy;
      double pressureBeforeStep = pPa;
      try {
        liquid.setTemperature(tLiq);
        liquid.setPressure(pPa / 1.0e5);
        liqOps.TPflash();
        liquid.initProperties();
        rhoLiq = liquid.getDensity("kg/m3");
        mwLiq = liquid.getMolarMass();
        double cpMolLiq = liquid.getCp("J/molK");
        cpLiqMass = mwLiq > 0.0 ? cpMolLiq / mwLiq : 2500.0;
        liquidEnthalpy = liquid.getEnthalpy();
      } catch (Exception ex) {
        logger.debug("liquid-zone flash fallback at t={}: {}", t, ex.getMessage());
        res.flashFallbackCount++;
        break;
      }

      double massGas = massOf(gas);
      double massLiq = massOf(liquid);
      double vLiq = rhoLiq > 0.0 ? massLiq / rhoLiq : 0.0;
      double vGas = Math.max(vesselVolume - vLiq, 1.0e-6);

      // --- Film coefficients, before the volume flash below changes the phases ---
      // A cold vapour zone can hold condensate, and a boiling liquid can hold a trace of vapour. The wall is in contact
      // with the vapour in the first and with the liquid in the second.
      PhaseInterface vapour = gas.hasPhaseType("gas") ? gas.getPhase("gas") : gas.getPhase(0);
      PhaseInterface wallLiquid = liquid.getPhase(liquid.getNumberOfPhases() - 1);
      if (res.insideGasCoefficientCalculated) {
        double calculated = naturalConvectionCoefficient(vapour, tGas, dryWall.getInnerTemperature());
        if (calculated > 0.0 && Double.isFinite(calculated)) {
          gasFilm = calculated;
        } else {
          res.filmCoefficientFallbackCount++;
        }
      }
      double convectionFilm = naturalConvectionCoefficient(wallLiquid, tLiq, wettedWall.getInnerTemperature());

      // --- Vapour-controlled pressure (EOS-consistent) ---
      // A constant-temperature, constant-volume flash of the vapour zone returns the real-gas
      // pressure for the current mole inventory. This avoids the multiplicative compressibility
      // feedback of the analytic ideal-gas form, which compounds small inventory errors into
      // non-physical pressure spikes over many steps.
      try {
        gas.setTemperature(tGas);
        gasOps.TVflash(vGas, "m3");
        pPa = gas.getPressure() * 1.0e5;
      } catch (Exception ex) {
        logger.debug("vapour-zone TVflash fallback at t={}: {}", t, ex.getMessage());
        res.flashFallbackCount++;
        break;
      }
      if (pPa < backPressure) {
        pPa = backPressure;
      }

      // --- Orifice discharge of vapour ---
      double critRatio = Math.pow(2.0 / (gamma + 1.0), gamma / (gamma - 1.0));
      double pRatio = backPressure / pPa;
      double mDot;
      if (pRatio <= critRatio) {
        mDot = dischargeCoefficient * orificeArea * pPa * Math.sqrt(gamma * mwGas / (z * GAS_CONSTANT * tGas))
            * Math.pow(2.0 / (gamma + 1.0), (gamma + 1.0) / (2.0 * (gamma - 1.0)));
      } else {
        double term = (2.0 * gamma / (gamma - 1.0))
            * (Math.pow(pRatio, 2.0 / gamma) - Math.pow(pRatio, (gamma + 1.0) / gamma));
        if (term < 0.0) {
          term = 0.0;
        }
        mDot = dischargeCoefficient * orificeArea * pPa * Math.sqrt(mwGas / (z * GAS_CONSTANT * tGas))
            * Math.sqrt(term);
      }
      if (mDot < 0.0 || Double.isNaN(mDot)) {
        mDot = 0.0;
      }
      double dmOut = Math.min(mDot * timeStep, massGas);

      // --- Wall area split between unwetted (vapour) and wetted (liquid) ---
      BlowdownWallZone.moveLevel(dryWall, wettedWall, effExternalArea * wettedFraction(vLiq));

      res.insideGasCoefficient.add(gasFilm);

      // --- Wetted-wall nucleate boiling (Rohsenow with effective-HTC fallback) ---
      double superheat = wettedWall.getInnerTemperature() - tLiq;
      double boilFlux;
      try {
        double muLiq = wallLiquid.getViscosity("kg/msec");
        double kLiq = wallLiquid.getThermalConductivity("W/mK");
        double prLiq = (kLiq > 0.0 && muLiq > 0.0) ? muLiq * cpLiqMass / kLiq : 5.0;
        if (muLiq > 0.0 && rhoLiq > 0.0 && superheat > 0.0) {
          boilFlux = VesselHeatTransferCorrelations.rohsenowNucleateBoilingHeatFlux(muLiq, latentHeat, rhoLiq, rhoGas,
              surfaceTension, cpLiqMass, superheat, prLiq, surfaceFluidConstant, 1.7);
        } else {
          boilFlux = effectiveBoilingCoefficient * Math.max(superheat, 0.0);
        }
      } catch (Exception ex) {
        logger.debug("Rohsenow fallback at t={}: {}", t, ex.getMessage());
        boilFlux = effectiveBoilingCoefficient * Math.max(superheat, 0.0);
      }
      boilFlux = Math.min(boilFlux, criticalHeatFlux);

      // --- Wall energy balance: conduction through the metal, fire outside, vessel contents inside ---
      // The vapour warms up while it takes heat from the wall. With a fixed wall temperature the heat taken in one step
      // is C (1 - exp(-h A dt / C)) (Twall - Tgas), which becomes h A dt (Twall - Tgas) for a short step. Used as a
      // reduced film coefficient, it keeps a small vapour mass from overshooting the wall temperature.
      double gasHeatCapacity = massGas * cpGasMass / Math.max(gamma, 1.0);
      double transferUnits = gasFilm * dryWall.getArea() * timeStep / gasHeatCapacity;
      double stepGasFilm = transferUnits > 1.0e-6 ? gasFilm * -Math.expm1(-transferUnits) / transferUnits : gasFilm;
      double qWallToGas = dryWall.advance(timeStep, tGas, stepGasFilm, fireFlux(dryWall.getOuterTemperature()));
      // The boiling flux is used as a coefficient, so the wall can approach but not pass the liquid temperature. At a
      // low superheat, or when the wall is colder than the liquid, natural convection of the liquid takes over.
      double boilingFilm = superheat > 0.0 ? boilFlux / superheat : 0.0;
      double liquidFilm = convectionFilm > boilingFilm ? convectionFilm : boilingFilm;
      double qWallToLiq = wettedWall.advance(timeStep, tLiq, liquidFilm, fireFlux(wettedWall.getOuterTemperature()));
      double qBoiling = liquidFilm > 0.0 ? qWallToLiq * boilingFilm / liquidFilm : 0.0;

      // The wall cannot exceed the flame temperature that heats it, nor fall below the floor.
      boolean floorApplied = Math.min(dryWall.getInnerTemperature(),
          wettedWall.getInnerTemperature()) < MIN_ZONE_TEMPERATURE_K;
      if (Math.max(dryWall.getOuterTemperature(), wettedWall.getOuterTemperature()) > fireFlameTempK) {
        res.wallUpperLimitStepCount++;
      }
      dryWall.limitTemperature(MIN_ZONE_TEMPERATURE_K, fireFlameTempK);
      wettedWall.limitTemperature(MIN_ZONE_TEMPERATURE_K, fireFlameTempK);

      // --- Series-resistance interfacial coupling (vapour to liquid when vapour is hotter) ---
      double qInterface = interfacialCoefficient * effInterfaceArea * (tGas - tLiq);

      // --- Boil-off mass transfer (boiling heat from the wall drives vaporization) ---
      double dmVap = Math.min(Math.max(qBoiling, 0.0) * timeStep / latentHeat, 0.5 * massLiq);

      // --- Vapour energy balance (fire via unwetted wall, minus interfacial, plus mixing of cold
      // boil-off, minus the flow work done by the remaining vapour on the discharged mass) ---
      // The vapour zone is a fixed-volume open system: m cv dT = Q - (h - u) dm_out, with h - u = Z R T / M.
      // Without the flow-work term the vapour did not cool on depressurization at all.
      // Approximations: real-gas expansion cools more than Z R T / M, and condensation in the cold vapour releases heat
      // that is not counted. The two partly cancel.
      double warmestGasContact = Math.max(tGas, Math.max(dryWall.getInnerTemperature(), tLiq));
      double warmestLiquidContact = Math.max(tLiq, Math.max(wettedWall.getInnerTemperature(), tGas));
      if (massGas > 1.0e-9 && cpGasMass > 0.0) {
        double cvGasMass = cpGasMass / Math.max(gamma, 1.0);
        double flowWork = z * GAS_CONSTANT * tGas / mwGas * dmOut;
        double dUgas = (qWallToGas - qInterface) * timeStep + dmVap * cvGasMass * (tLiq - tGas) - flowWork;
        tGas += dUgas / (massGas * cvGasMass);
      }
      // Heat exchange cannot make the vapour warmer than the warmest of itself, its wall and the liquid.
      floorApplied |= tGas < MIN_ZONE_TEMPERATURE_K;
      tGas = Math.max(MIN_ZONE_TEMPERATURE_K, Math.min(tGas, warmestGasContact));

      // --- Liquid energy balance (interfacial gain, wall heat consumed by latent vaporization) ---
      if (massLiq > 1.0e-9 && cpLiqMass > 0.0) {
        double dUliq = (qInterface + qWallToLiq) * timeStep - dmVap * latentHeat;
        tLiq += dUliq / (massLiq * cpLiqMass);
      }
      // The same limit for the liquid. A wall or vapour that is colder than the liquid must not pull it down here:
      // that would remove heat without a heat flow.
      if (floorApplied || tLiq < MIN_ZONE_TEMPERATURE_K) {
        res.temperatureFloorStepCount++;
      }
      tLiq = Math.max(MIN_ZONE_TEMPERATURE_K, Math.min(tLiq, warmestLiquidContact));

      // --- Mole bookkeeping: discharge from vapour, transfer boil-off liquid -> vapour ---
      if (massGas > 0.0) {
        scaleMoles(gas, (massGas - dmOut) / massGas);
      }
      transferMoles(liquid, gas, dmVap, mwLiq);

      // --- Flash boil-off: liquid left superheated by the pressure drop evaporates and cools itself ---
      // Without this step the liquid zone only boiled from wall heat, so a cold blowdown emptied the vapour zone
      // while the liquid stayed at its initial pressure-equilibrium state.
      if (flashBoilOffEnabled && massOf(liquid) > 1.0e-6) {
        try {
          // First law for the liquid zone, dH = dQ + V dP, with the enthalpy from before the pressure drop. Taking the
          // enthalpy after a flash at the new pressure would supply the latent heat for free and keep the liquid warm.
          double remainingShare = (massLiq - dmVap) / massLiq;
          double heat = (qInterface + qWallToLiq) * timeStep - dmVap * latentHeat;
          double expansionWork = vLiq * (pPa - pressureBeforeStep);
          liquid.setTemperature(tLiq);
          liquid.setPressure(pPa / 1.0e5);
          liqOps.PHflash(remainingShare * (liquidEnthalpy + expansionWork) + heat);
          double gasMassBefore = massOf(gas);
          double dmFlash = moveVapourPhase(liquid, gas);
          tLiq = liquid.getTemperature();
          if (dmFlash > 0.0) {
            double mixed = gasMassBefore + dmFlash;
            tGas = (gasMassBefore * tGas + dmFlash * tLiq) / mixed;
          }
        } catch (Exception ex) {
          logger.debug("liquid-zone flash boil-off fallback at t={}: {}", t, ex.getMessage());
          res.flashFallbackCount++;
        }
      }

      t += timeStep;
      res.append(t, pPa / 1.0e5, tGas, tLiq, massOf(gas), massOf(liquid));
      res.appendWall(dryWall, wettedWall);
    }

    res.recordFinal(tGas, tLiq);
    if (res.temperatureFloorStepCount > 0 || res.wallUpperLimitStepCount > 0) {
      logger.warn("Blowdown temperature limits applied: floor in {} steps, wall upper limit in {} steps",
          res.temperatureFloorStepCount, res.wallUpperLimitStepCount);
    }
    if (res.filmCoefficientFallbackCount > 0) {
      logger.warn("The vapour film coefficient could not be calculated in {} steps; the last valid value was used",
          res.filmCoefficientFallbackCount);
    }
    return res;
  }

  /**
   * Gets the share of the wall that touches liquid, taken as the liquid share of the vessel volume.
   *
   * @param liquidVolume liquid volume in m³
   * @return wetted share of the wall area from 0 to 1
   */
  private double wettedFraction(double liquidVolume) {
    return Math.max(0.0, Math.min(1.0, liquidVolume / vesselVolume));
  }

  /**
   * Calculates the radiative and convective heat flux from the fire to the outer wall surface.
   *
   * @param outerTemperature outer wall surface temperature in K
   * @return heat flux into the wall in W/m²; 0 when the fire is off
   */
  private double fireFlux(double outerTemperature) {
    if (!fireEnabled) {
      return 0.0;
    }
    double radiation = FireHeatLoadCalculator.generalizedStefanBoltzmannHeatFlux(fireEmissivity, 1.0, fireFlameTempK,
        outerTemperature);
    double convection = fireConvCoeff * (fireFlameTempK - outerTemperature);
    return Math.max(radiation + convection, 0.0);
  }

  /**
   * Calculates the film coefficient for natural convection of a phase along the vessel wall.
   *
   * <p>
   * Uses the Churchill-Chu correlation for a vertical surface with the real-gas thermal expansion coefficient. The
   * height is V^(1/3), which matches the default wall area of 4 V^(2/3), the four sides of a cube. It matters little:
   * the flow is turbulent, and a height of 1 m instead of 3.7 m changes the coefficient by 1 to 4 %.
   * </p>
   *
   * @param phase phase at the wall with initialized physical properties
   * @param fluidTemperature phase temperature in K
   * @param surfaceTemperature inner surface temperature of the wall in K
   * @return film coefficient in W/(m²·K), or NaN when a property of the phase is missing
   */
  private double naturalConvectionCoefficient(PhaseInterface phase, double fluidTemperature,
      double surfaceTemperature) {
    try {
      double density = phase.getDensity("kg/m3");
      double expansion = thermalExpansion(phase, fluidTemperature);
      return VesselHeatTransferCalculator.calculateInternalFilmCoefficient(Math.cbrt(vesselVolume), surfaceTemperature,
          fluidTemperature, phase.getThermalConductivity("W/mK"), phase.getCp("J/kgK"), phase.getViscosity("kg/msec"),
          density, true, expansion);
    } catch (RuntimeException ex) {
      logger.debug("natural convection coefficient not available: {}", ex.getMessage());
      return Double.NaN;
    }
  }

  /**
   * Gets the thermal expansion coefficient of a phase at constant pressure.
   *
   * @param phase phase with initialized properties
   * @param temperature phase temperature in K
   * @return real-gas coefficient in 1/K, or the ideal-gas value 1/T for models without this derivative
   */
  private static double thermalExpansion(PhaseInterface phase, double temperature) {
    double expansion = -phase.getdrhodT() / phase.getDensity("kg/m3");
    return expansion > 0.0 && Double.isFinite(expansion) ? expansion : 1.0 / temperature;
  }

  /**
   * Moves the vapour phase that a flash created in the liquid-zone fluid to the vapour-zone fluid.
   *
   * @param liquid the liquid-zone fluid after a flash; its vapour phase, if any, is removed
   * @param gas the vapour-zone fluid that receives the moles; it must have the same component list
   * @return mass moved in kg (0 when the flash left a single liquid phase)
   */
  private static double moveVapourPhase(SystemInterface liquid, SystemInterface gas) {
    if (liquid.getNumberOfPhases() < 2 || !liquid.hasPhaseType("gas")) {
      return 0.0;
    }
    PhaseInterface vapour = liquid.getPhase("gas");
    double mass = vapour.getNumberOfMolesInPhase() * vapour.getMolarMass();
    int nc = liquid.getNumberOfComponents();
    double[] moles = new double[nc];
    for (int i = 0; i < nc; i++) {
      moles[i] = vapour.getComponent(i).getNumberOfMolesInPhase();
    }
    for (int i = 0; i < nc; i++) {
      if (moles[i] > 0.0) {
        liquid.addComponent(i, -moles[i]);
        gas.addComponent(i, moles[i]);
      }
    }
    liquid.init(0);
    gas.init(0);
    return mass;
  }

  /**
   * Computes the total mass of a fluid in kg from its mole inventory and molar mass.
   *
   * @param system the fluid system
   * @return total mass in kg
   */
  private static double massOf(SystemInterface system) {
    return system.getNumberOfMoles() * system.getMolarMass();
  }

  /**
   * Scales the total mole inventory of a fluid by a factor while preserving composition.
   *
   * @param system the fluid system to scale
   * @param factor multiplicative scaling factor; values not greater than zero, NaN or equal to one are ignored
   */
  private static void scaleMoles(SystemInterface system, double factor) {
    if (factor <= 0.0 || Double.isNaN(factor) || Math.abs(factor - 1.0) < 1.0e-12) {
      return;
    }
    int nc = system.getNumberOfComponents();
    for (int i = 0; i < nc; i++) {
      double cur = system.getComponent(i).getNumberOfmoles();
      system.addComponent(i, cur * (factor - 1.0));
    }
    system.init(0);
  }

  /**
   * Transfers a mass of fluid from a source system to a target system using the source composition.
   *
   * @param source the donor fluid (liquid zone)
   * @param target the receiving fluid (vapour zone)
   * @param massKg mass to transfer in kg; non-positive values are ignored
   * @param sourceMolarMass source molar mass in kg/mol
   */
  private static void transferMoles(SystemInterface source, SystemInterface target, double massKg,
      double sourceMolarMass) {
    if (massKg <= 0.0 || sourceMolarMass <= 0.0) {
      return;
    }
    double sourceTotalMoles = source.getNumberOfMoles();
    if (sourceTotalMoles <= 0.0) {
      return;
    }
    double molesToMove = massKg / sourceMolarMass;
    int nc = source.getNumberOfComponents();
    for (int i = 0; i < nc; i++) {
      double frac = source.getComponent(i).getNumberOfmoles() / sourceTotalMoles;
      double delta = molesToMove * frac;
      if (delta <= 0.0) {
        continue;
      }
      source.addComponent(i, -delta);
      target.addComponent(i, delta);
    }
    source.init(0);
    target.init(0);
  }

  /**
   * Time-series result of a non-equilibrium blowdown run.
   *
   * @author ESOL
   * @version 1.0
   */
  public static class NemResult implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Time stamps in s. */
    public final List<Double> timeS = new ArrayList<Double>();
    /** Pressure history in bara. */
    public final List<Double> pressureBara = new ArrayList<Double>();
    /** Vapour-zone temperature history in K. */
    public final List<Double> gasTemperatureK = new ArrayList<Double>();
    /** Liquid-zone temperature history in K. */
    public final List<Double> liquidTemperatureK = new ArrayList<Double>();
    /**
     * Mean wall metal temperature history in K, averaged over the thickness and over the dry and wetted zones. Do not
     * use it for a minimum design metal temperature check; use {@link #minimumMetalTemperatureK}.
     */
    public final List<Double> wallTemperatureK = new ArrayList<Double>();
    /** Inner surface temperature history of the wall behind the vapour in K. */
    public final List<Double> dryWallInnerTemperatureK = new ArrayList<Double>();
    /** Inner surface temperature history of the wall behind the liquid in K; NaN when there is no liquid. */
    public final List<Double> wettedWallInnerTemperatureK = new ArrayList<Double>();
    /** Vapour-side film coefficient in W/(m²·K) used in each step; one value less than {@link #timeS}. */
    public final List<Double> insideGasCoefficient = new ArrayList<Double>();
    /** True when the vapour-side film coefficient was calculated, false when the user gave a constant. */
    public boolean insideGasCoefficientCalculated;
    /** Number of steps that kept the last film coefficient because a vapour property was missing. */
    public int filmCoefficientFallbackCount = 0;
    /** Wall thickness in m that follows from the wall mass, the density and the wall area. */
    public double wallThicknessM;
    /** Lowest inner surface temperature of the dry or wetted wall during the run in K. */
    public double minimumMetalTemperatureK = Double.POSITIVE_INFINITY;
    /** Vapour-zone mass history in kg. */
    public final List<Double> gasMassKg = new ArrayList<Double>();
    /** Liquid-zone mass history in kg. */
    public final List<Double> liquidMassKg = new ArrayList<Double>();
    /** Initial absolute pressure in bara. */
    public double initialPressureBara;
    /** Number of steps that hit the guarded flash fallback. */
    public int flashFallbackCount = 0;
    /** Number of integration steps requiring the numerical temperature floor in any zone. */
    public int temperatureFloorStepCount = 0;
    /** Number of integration steps requiring the upper wall temperature limit. */
    public int wallUpperLimitStepCount = 0;
    /** Final vapour-zone temperature in K. */
    public double finalGasTemperatureK;
    /** Final liquid-zone temperature in K. */
    public double finalLiquidTemperatureK;
    /** Maximum vapour-minus-liquid temperature bifurcation reached in K. */
    public double maxTemperatureBifurcationK = 0.0;

    /**
     * Appends a state to the trajectory.
     *
     * @param t time in s
     * @param pBara pressure in bara
     * @param tGas vapour-zone temperature in K
     * @param tLiq liquid-zone temperature in K
     * @param mGas vapour-zone mass in kg
     * @param mLiq liquid-zone mass in kg
     */
    void append(double t, double pBara, double tGas, double tLiq, double mGas, double mLiq) {
      timeS.add(t);
      pressureBara.add(pBara);
      gasTemperatureK.add(tGas);
      liquidTemperatureK.add(tLiq);
      gasMassKg.add(mGas);
      liquidMassKg.add(mLiq);
      double bif = tGas - tLiq;
      if (bif > maxTemperatureBifurcationK) {
        maxTemperatureBifurcationK = bif;
      }
    }

    /**
     * Appends the wall temperatures that belong to the last appended state.
     *
     * @param dryWall wall zone behind the vapour
     * @param wettedWall wall zone behind the liquid
     */
    void appendWall(BlowdownWallZone dryWall, BlowdownWallZone wettedWall) {
      double totalArea = dryWall.getArea() + wettedWall.getArea();
      wallTemperatureK.add(
          (dryWall.getMeanTemperature() * dryWall.getArea() + wettedWall.getMeanTemperature() * wettedWall.getArea())
              / totalArea);
      dryWallInnerTemperatureK.add(dryWall.getArea() > 0.0 ? dryWall.getInnerTemperature() : Double.NaN);
      wettedWallInnerTemperatureK.add(wettedWall.getArea() > 0.0 ? wettedWall.getInnerTemperature() : Double.NaN);
      if (dryWall.getArea() > 0.0) {
        minimumMetalTemperatureK = Math.min(minimumMetalTemperatureK, dryWall.getInnerTemperature());
      }
      if (wettedWall.getArea() > 0.0) {
        minimumMetalTemperatureK = Math.min(minimumMetalTemperatureK, wettedWall.getInnerTemperature());
      }
    }

    /**
     * Records the final zone temperatures.
     *
     * @param tGas final vapour-zone temperature in K
     * @param tLiq final liquid-zone temperature in K
     */
    void recordFinal(double tGas, double tLiq) {
      this.finalGasTemperatureK = tGas;
      this.finalLiquidTemperatureK = tLiq;
    }
  }
}
