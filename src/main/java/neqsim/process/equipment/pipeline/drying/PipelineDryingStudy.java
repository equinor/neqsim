package neqsim.process.equipment.pipeline.drying;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Time to dry a pipe whose wall carries a liquid film, with a gas flowing through it.
 *
 * <p>
 * After a dewatering pig train the pipe wall holds a film of water and conditioning liquid (monoethylene glycol, MEG).
 * Dry gas flows through the pipe, takes up water and a little glycol, and leaves wetter than it came in until the film
 * is gone or too rich in glycol to release more water. This class follows the film and the gas along the pipe in time
 * and reports the water content of the gas at the outlet.
 * </p>
 *
 * <p>
 * Model:
 * </p>
 * <ul>
 * <li>Each cell holds two liquid inventories: a film on the wall and a pool at the bottom of the pipe. The film drains
 * to the pool as a laminar film (Jeffreys) down to a retained thickness. With an elevation profile the pool runs
 * downhill to the next cell as a shallow layer and collects in the low points; without one the liquid does not move
 * along the pipe.</li>
 * <li>The gas is in plug flow and quasi-steady: at every time step it is marched from the inlet through the cells, and
 * in each cell it approaches the equilibrium composition over the liquid exponentially with the number of transfer
 * units.</li>
 * <li>Equilibrium at the liquid surface comes from a flash of the liquid with gas, with the equation of state of the
 * supplied fluid (use CPA for water and glycols). A glycol-rich film can therefore take water up from the gas.</li>
 * <li>Gas-side coefficients follow the Chilton-Colburn analogy on the wall friction factor (Haaland),
 * {@code Sh = (f / 8) Re Sc^(1/3)}, with {@code Sh = 3.66} in laminar flow. The liquid side adds the resistance of a
 * layer at rest, {@code 3.41 D_L / thickness}.</li>
 * <li>Optionally the liquid temperature follows from a heat balance between the gas, the surroundings and the heat of
 * evaporation. Without it the liquid is at the ambient temperature.</li>
 * </ul>
 *
 * <p>
 * Assumptions and limits. The water and glycol content of the gas is low, so the molar gas flow is constant. The liquid
 * of a film or pool is mixed. The gas does not push liquid along the pipe, and a pool does not level out over a flat
 * stretch or block the gas where it fills the pipe. Droplets, hydrates and ice are not modelled; a water dew point
 * below 0 C is that of subcooled liquid water. No measured drying curve is compared.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class PipelineDryingStudy implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final double GAS_CONSTANT = 8.314462618;
  private static final double GRAVITY = 9.80665;
  private static final int FILM = 0;
  private static final int POOL = 1;
  /** Coefficient of laminar film drainage on the pipe wall, see {@link #drainedFilmThickness}. */
  private static final double DRAINAGE_COEFFICIENT = 9.0 / (2.0 * Math.PI * Math.PI);
  /** Thinnest film that covers the wall completely, in m. */
  private static final double COVERING_FILM_THICKNESS = 1.0e-6;
  /** Inventory below which a component of a film or pool is taken as gone, in kg per m of pipe. */
  private static final double EMPTY_KG_PER_METRE = 1.0e-12;
  /** Gas moles per mole of liquid in the flash that gives the equilibrium at a liquid surface. */
  private static final double FLASH_GAS_RATIO = 0.5;
  /** Self-diffusion coefficient of water at 1 mPa s in m2/s, scaled with the inverse viscosity for other liquids. */
  private static final double LIQUID_DIFFUSIVITY_AT_ONE_MPAS = 1.2e-9;
  /** Share of the liquid a cell held at the start below which an inventory no longer limits the time step. */
  private static final double STEP_REFERENCE_SHARE = 1.0e-4;
  /** Share of the liquid a cell held at the start below which what is left of a film or pool is inert. */
  private static final double RESIDUE_SHARE = 1.0e-6;
  private static final double MAX_COMPOSITION_DRIFT = 0.005;
  /** Mole fraction below which a liquid component is a trace. */
  private static final double TRACE_FRACTION = 1.0e-4;
  private static final double MAX_TEMPERATURE_DRIFT = 2.0;

  private final SystemInterface inletGas;
  private final String[] liquidComponents;
  private final int[] componentIndex;
  private final double[] molarMass;
  private final int waterIndex;
  private final double lengthMetres;
  private final double diameterMetres;
  private final int cells;
  private double gasMassFlowKgPerSecond = Double.NaN;
  private double outletPressurePa;
  private double ambientTemperatureK;
  private double roughnessMetres = 4.5e-5;
  private double retainedFilmThicknessMetres = Double.NaN;
  private boolean drainage = true;
  private double ambientHeatTransferCoefficient = Double.NaN;
  private double pigVelocityMetresPerSecond = Double.NaN;
  private double dryWaterMoleFraction = Double.NaN;
  private double maximumTimeStepSeconds = 60.0;
  private double maximumChangePerStep = 0.1;
  private double[][] initialFilm;
  private double[][] initialPool;
  private double[] elevationMetres;
  private double[] exposureSeconds;

  /**
   * Create a drying calculation.
   *
   * @param inletGas the drying gas at the inlet: a fluid with its mixing rule set that holds the carrier gas and every
   * liquid component (in the amounts the dry gas carries, which may be very small). Its temperature and pressure are
   * the defaults for the ambient temperature and the outlet pressure.
   * @param liquidComponents names of the components of the liquid film, for example water and MEG
   * @param lengthMetres pipe length in m, positive
   * @param diameterMetres inner diameter in m, positive
   * @param cells number of cells along the pipe, at least one
   */
  public PipelineDryingStudy(SystemInterface inletGas, String[] liquidComponents, double lengthMetres,
      double diameterMetres, int cells) {
    if (inletGas == null || liquidComponents == null || liquidComponents.length == 0) {
      throw new IllegalArgumentException("Give the inlet gas and the liquid components");
    }
    if (!(lengthMetres > 0.0) || !(diameterMetres > 0.0) || cells < 1 || Double.isInfinite(lengthMetres)
        || Double.isInfinite(diameterMetres)) {
      throw new IllegalArgumentException("Pipe length, diameter and cell count must be positive and finite");
    }
    this.inletGas = inletGas.clone();
    this.inletGas.init(0);
    this.liquidComponents = liquidComponents.clone();
    this.lengthMetres = lengthMetres;
    this.diameterMetres = diameterMetres;
    this.cells = cells;
    componentIndex = new int[liquidComponents.length];
    molarMass = new double[liquidComponents.length];
    int water = -1;
    for (int component = 0; component < liquidComponents.length; component++) {
      if (!this.inletGas.getPhase(0).hasComponent(liquidComponents[component])) {
        throw new IllegalArgumentException(
            "The inlet gas must hold the liquid component " + liquidComponents[component]);
      }
      componentIndex[component] = this.inletGas.getPhase(0).getComponent(liquidComponents[component])
          .getComponentNumber();
      molarMass[component] = this.inletGas.getPhase(0).getComponent(componentIndex[component]).getMolarMass();
      if ("water".equalsIgnoreCase(liquidComponents[component])) {
        water = component;
      }
    }
    if (this.inletGas.getNumberOfComponents() <= liquidComponents.length) {
      throw new IllegalArgumentException("The inlet gas must hold a carrier gas besides the liquid components");
    }
    waterIndex = water;
    outletPressurePa = this.inletGas.getPressure() * 1.0e5;
    ambientTemperatureK = this.inletGas.getTemperature();
  }

  /**
   * Set the liquid on the wall at the start.
   *
   * @param kgPerMetre cell/component masses of the wall film in kg per m of pipe, in the order of the liquid components
   */
  public void setInitialFilm(double[][] kgPerMetre) {
    initialFilm = checked(kgPerMetre);
  }

  /**
   * Set a uniform film on the wall at the start.
   *
   * @param thicknessMetres film thickness in m, nonnegative
   * @param massFractions finite nonnegative mass weights of the liquid components, with positive sum
   * @param densityKgPerCubicMetre density of the film liquid in kg/m3, positive
   */
  public void setInitialFilm(double thicknessMetres, double[] massFractions, double densityKgPerCubicMetre) {
    if (!Double.isFinite(thicknessMetres) || thicknessMetres < 0.0 || !Double.isFinite(densityKgPerCubicMetre)
        || !(densityKgPerCubicMetre > 0.0) || massFractions == null
        || massFractions.length != liquidComponents.length) {
      throw new IllegalArgumentException("Give a nonnegative thickness, a positive density and one mass fraction each");
    }
    BigDecimal totalWeight = BigDecimal.ZERO;
    for (double fraction : massFractions) {
      if (!Double.isFinite(fraction) || fraction < 0.0) {
        throw new IllegalArgumentException("Film mass fractions must be nonnegative and finite");
      }
      totalWeight = totalWeight.add(BigDecimal.valueOf(fraction));
    }
    if (totalWeight.signum() == 0) {
      throw new IllegalArgumentException("Film mass weights must have a positive sum");
    }
    // This one-time conversion must also handle weights whose sum exceeds the floating-point range.
    BigDecimal massPerMetre = BigDecimal.valueOf(Math.PI).multiply(BigDecimal.valueOf(diameterMetres))
        .multiply(BigDecimal.valueOf(thicknessMetres)).multiply(BigDecimal.valueOf(densityKgPerCubicMetre));
    double massPerMetreKg = massPerMetre.doubleValue();
    double totalMassKg = massPerMetre.multiply(BigDecimal.valueOf(lengthMetres)).doubleValue();
    if (!Double.isFinite(massPerMetreKg) || !Double.isFinite(totalMassKg)
        || (thicknessMetres > 0.0 && (massPerMetreKg == 0.0 || totalMassKg == 0.0))) {
      throw new IllegalArgumentException("Film mass per metre and total film mass must be representable");
    }
    double[] uniform = new double[liquidComponents.length];
    for (int component = 0; component < uniform.length; component++) {
      uniform[component] = massPerMetre.multiply(BigDecimal.valueOf(massFractions[component]))
          .divide(totalWeight, MathContext.DECIMAL128).doubleValue();
    }
    double[][] film = new double[cells][];
    for (int cell = 0; cell < cells; cell++) {
      film[cell] = uniform.clone();
    }
    initialFilm = film;
  }

  /**
   * Set liquid lying at the bottom of the pipe at the start.
   *
   * @param kgPerMetre cell/component masses of the pool in kg per m of pipe, in the order of the liquid components
   */
  public void setInitialPool(double[][] kgPerMetre) {
    initialPool = checked(kgPerMetre);
  }

  /**
   * Set the flow of drying gas.
   *
   * @param kgPerSecond mass flow in kg/s, positive
   */
  public void setGasMassFlow(double kgPerSecond) {
    if (!(kgPerSecond > 0.0) || Double.isInfinite(kgPerSecond)) {
      throw new IllegalArgumentException("Gas mass flow must be positive and finite");
    }
    gasMassFlowKgPerSecond = kgPerSecond;
  }

  /**
   * Set the pressure at the pipe outlet. The pressure along the pipe follows from wall friction.
   *
   * @param pascal absolute pressure in Pa, positive
   */
  public void setOutletPressure(double pascal) {
    if (!(pascal > 0.0) || Double.isInfinite(pascal)) {
      throw new IllegalArgumentException("Outlet pressure must be positive and finite");
    }
    outletPressurePa = pascal;
  }

  /**
   * Set the temperature of the surroundings, which is the liquid temperature unless a heat balance is switched on.
   *
   * @param kelvin temperature in K, positive
   */
  public void setAmbientTemperature(double kelvin) {
    if (!(kelvin > 0.0) || Double.isInfinite(kelvin)) {
      throw new IllegalArgumentException("Ambient temperature must be positive and finite");
    }
    ambientTemperatureK = kelvin;
  }

  /**
   * Switch on the heat balance of the liquid.
   *
   * @param wattPerSquareMetreKelvin heat transfer coefficient between the liquid and the surroundings through the pipe
   * wall, in W/(m2 K), nonnegative; {@code NaN} (default) keeps the liquid at the ambient temperature
   */
  public void setAmbientHeatTransferCoefficient(double wattPerSquareMetreKelvin) {
    if (wattPerSquareMetreKelvin < 0.0 || Double.isInfinite(wattPerSquareMetreKelvin)) {
      throw new IllegalArgumentException("Heat transfer coefficient must be nonnegative and finite, or NaN");
    }
    ambientHeatTransferCoefficient = wattPerSquareMetreKelvin;
  }

  /**
   * Set the wall roughness.
   *
   * @param metres roughness in m, nonnegative
   */
  public void setRoughness(double metres) {
    if (metres < 0.0 || Double.isNaN(metres) || Double.isInfinite(metres)) {
      throw new IllegalArgumentException("Roughness must be nonnegative and finite");
    }
    roughnessMetres = metres;
  }

  /**
   * Set the thickness of the wall film that does not drain.
   *
   * @param metres thickness in m, nonnegative, or {@code NaN} (default) for half the wall roughness
   */
  public void setRetainedFilmThickness(double metres) {
    if (metres < 0.0 || Double.isInfinite(metres)) {
      throw new IllegalArgumentException("Retained film thickness must be nonnegative and finite, or NaN");
    }
    retainedFilmThicknessMetres = metres;
  }

  /**
   * Let the wall film drain to the bottom of the pipe.
   *
   * @param enabled true (default) to drain; false keeps all film liquid on the wall, which dries fastest
   */
  public void setDrainage(boolean enabled) {
    drainage = enabled;
  }

  /**
   * Let the drying start behind a pig that travels from the inlet at time zero.
   *
   * @param metresPerSecond pig speed in m/s, positive, or {@code NaN} (default) to expose the whole pipe at time zero
   */
  public void setPigVelocity(double metresPerSecond) {
    if (metresPerSecond <= 0.0 || Double.isInfinite(metresPerSecond)) {
      throw new IllegalArgumentException("Pig velocity must be positive and finite, or NaN");
    }
    pigVelocityMetresPerSecond = metresPerSecond;
  }

  /**
   * Set the time at which each cell is uncovered by the pig train, for a train whose speed varies.
   *
   * @param seconds time in s at which the last pig has passed each cell, not decreasing along the pipe; {@code null}
   * goes back to the pig velocity
   */
  public void setExposureTimes(double[] seconds) {
    if (seconds == null) {
      exposureSeconds = null;
      return;
    }
    if (seconds.length != cells) {
      throw new IllegalArgumentException("Give one exposure time for each of the " + cells + " cells");
    }
    for (int cell = 0; cell < cells; cell++) {
      if (!(seconds[cell] >= 0.0) || Double.isInfinite(seconds[cell])
          || cell > 0 && seconds[cell] < seconds[cell - 1]) {
        throw new IllegalArgumentException("Exposure times must be nonnegative, finite and not decreasing");
      }
    }
    exposureSeconds = seconds.clone();
  }

  /**
   * Set the elevation of the pipe, so that liquid at the bottom of the pipe runs downhill and collects in low points.
   *
   * @param metres elevation of the centre of each cell in m; {@code null} (default) for a pipe without slope
   */
  public void setElevationProfile(double[] metres) {
    if (metres == null) {
      elevationMetres = null;
      return;
    }
    if (metres.length != cells) {
      throw new IllegalArgumentException("Give one elevation for each of the " + cells + " cells");
    }
    for (double elevation : metres) {
      if (Double.isNaN(elevation) || Double.isInfinite(elevation)) {
        throw new IllegalArgumentException("Elevations must be finite");
      }
    }
    elevationMetres = metres.clone();
  }

  /**
   * Set the water content below which the gas at the outlet counts as dry.
   *
   * @param moleFraction mole fraction of water, positive
   */
  public void setDryWaterMoleFraction(double moleFraction) {
    if (!(moleFraction > 0.0) || Double.isInfinite(moleFraction)) {
      throw new IllegalArgumentException("Dry water content must be positive and finite");
    }
    dryWaterMoleFraction = moleFraction;
  }

  /**
   * Set the numerical step control.
   *
   * @param maximumTimeStepSeconds largest step in s, positive
   * @param maximumChangePerStep largest relative change of a liquid inventory in one step, between 0 and 0.5
   */
  public void setStepControl(double maximumTimeStepSeconds, double maximumChangePerStep) {
    if (!(maximumTimeStepSeconds > 0.0) || !(maximumChangePerStep > 0.0) || maximumChangePerStep > 0.5) {
      throw new IllegalArgumentException("Step must be positive and the change per step between 0 and 0.5");
    }
    this.maximumTimeStepSeconds = maximumTimeStepSeconds;
    this.maximumChangePerStep = maximumChangePerStep;
  }

  /**
   * Water content of this gas at saturation over liquid water.
   *
   * @param dewPointKelvin water dew point in K
   * @param pressurePa pressure in Pa
   * @return mole fraction of water in the gas; below 273.15 K it refers to subcooled liquid water, not ice
   */
  public double waterMoleFractionAtDewPoint(double dewPointKelvin, double pressurePa) {
    if (waterIndex < 0) {
      throw new IllegalStateException("The liquid components hold no water");
    }
    double[] moles = new double[liquidComponents.length];
    moles[waterIndex] = 1.0;
    return equilibrium(moles, dewPointKelvin, pressurePa).ratio[waterIndex];
  }

  /**
   * Thickness of a wall film after laminar drainage.
   *
   * <p>
   * The mean thickness of a film draining on a plate of height {@code L} is {@code (2/3) sqrt(mu L / (rho g t))}
   * (Jeffreys, 1930), which gives {@code d(delta)/dt = -k delta^3} with {@code k = (9/8) rho g / (mu L)}. The pipe wall
   * is taken as a plate of height {@code pi D / 2} with the mean gravity component {@code 2 g / pi}.
   * </p>
   *
   * @param thickness film thickness at the start in m
   * @param seconds drainage time in s
   * @param density liquid density in kg/m3
   * @param viscosity liquid viscosity in Pa s
   * @param diameter pipe inner diameter in m
   * @param retained thickness that does not drain in m
   * @return film thickness at the end in m
   */
  public static double drainedFilmThickness(double thickness, double seconds, double density, double viscosity,
      double diameter, double retained) {
    if (!(thickness > retained) || !(seconds > 0.0) || !(density > 0.0) || !(viscosity > 0.0) || !(diameter > 0.0)) {
      return Math.max(0.0, thickness);
    }
    double coefficient = DRAINAGE_COEFFICIENT * density * GRAVITY / (viscosity * diameter);
    return Math.max(retained, thickness / Math.sqrt(1.0 + 2.0 * coefficient * thickness * thickness * seconds));
  }

  /**
   * Run the drying.
   *
   * @param durationSeconds time to simulate in s, positive; with a pig, time zero is the launch of the pig
   * @param outputIntervalSeconds time between stored rows in s, positive
   * @return time series, profiles and the drying time
   */
  public Result run(double durationSeconds, double outputIntervalSeconds) {
    if (!(durationSeconds > 0.0) || !(outputIntervalSeconds > 0.0)) {
      throw new IllegalArgumentException("Duration and output interval must be positive");
    }
    if (Double.isNaN(gasMassFlowKgPerSecond)) {
      throw new IllegalStateException("Set the gas mass flow");
    }
    if (initialFilm == null && initialPool == null) {
      throw new IllegalStateException("Set the initial film or pool");
    }
    int count = liquidComponents.length;
    double cellLength = lengthMetres / cells;
    double pipeArea = Math.PI * diameterMetres * diameterMetres / 4.0;
    double[][][] liquid = new double[cells][2][count];
    double[] initialMass = new double[count];
    double[] reference = new double[cells];
    for (int cell = 0; cell < cells; cell++) {
      for (int component = 0; component < count; component++) {
        liquid[cell][FILM][component] = initialFilm == null ? 0.0 : initialFilm[cell][component];
        liquid[cell][POOL][component] = initialPool == null ? 0.0 : initialPool[cell][component];
        initialMass[component] += (liquid[cell][FILM][component] + liquid[cell][POOL][component]) * cellLength;
        reference[cell] += (liquid[cell][FILM][component] + liquid[cell][POOL][component]) * cellLength;
      }
    }

    // Gas properties at the ambient temperature and the mean pressure; two passes settle the pressure drop.
    GasState gas = gasState(outletPressurePa);
    double inletPressure = inletPressure(gas);
    gas = gasState(0.5 * (inletPressure + outletPressurePa));
    inletPressure = inletPressure(gas);
    double molarFlow = gasMassFlowKgPerSecond / gas.molarMass;
    double[] pressure = new double[cells];
    for (int cell = 0; cell < cells; cell++) {
      // Isothermal compressible flow: the square of the pressure falls linearly.
      double fraction = (cell + 0.5) / cells;
      pressure[cell] = Math.sqrt(inletPressure * inletPressure
          - fraction * (inletPressure * inletPressure - outletPressurePa * outletPressurePa));
    }
    double[] inletFraction = new double[count];
    for (int component = 0; component < count; component++) {
      inletFraction[component] = inletGas.getPhase(0).getComponent(componentIndex[component]).getz();
    }
    // Time at which the pig train has passed each cell.
    double[] exposure = new double[cells];
    for (int cell = 0; cell < cells; cell++) {
      if (exposureSeconds != null) {
        exposure[cell] = exposureSeconds[cell];
      } else if (!Double.isNaN(pigVelocityMetresPerSecond)) {
        exposure[cell] = (cell + 1) * cellLength / pigVelocityMetresPerSecond;
      }
    }
    double pigArrival = exposure[cells - 1];
    double retained = Double.isNaN(retainedFilmThicknessMetres) ? 0.5 * roughnessMetres : retainedFilmThicknessMetres;
    boolean heatBalance = !Double.isNaN(ambientHeatTransferCoefficient);

    Equilibrium[][] cached = new Equilibrium[cells][2];
    double[][] temperature = new double[cells][2];
    double[][] latentFlux = new double[cells][2];
    for (int cell = 0; cell < cells; cell++) {
      temperature[cell][FILM] = ambientTemperatureK;
      temperature[cell][POOL] = ambientTemperatureK;
    }
    double[] dewTemperatures = null;
    double[] dewLogFractions = null;
    if (waterIndex >= 0) {
      // Saturation water content against dew point at the outlet pressure, for the reported dew points.
      int points = 24;
      dewTemperatures = new double[points];
      dewLogFractions = new double[points];
      for (int point = 0; point < points; point++) {
        dewTemperatures[point] = 213.15 + 5.0 * point;
        dewLogFractions[point] = Math.log(waterMoleFractionAtDewPoint(dewTemperatures[point], outletPressurePa));
      }
    }

    List<double[]> rows = new ArrayList<double[]>();
    List<double[][]> profiles = new ArrayList<double[][]>();
    double[] carried = new double[count];
    double time = 0.0;
    double nextOutput = 0.0;
    long steps = 0;
    long flashes = 0;
    double[][][] transfer = new double[cells][2][count];
    double[][] gasFraction = new double[cells][count];
    while (true) {
      int active = 0;
      while (active < cells && exposure[active] <= time + 1.0e-9) {
        active++;
      }
      double[] fraction = inletFraction.clone();
      double temperatureGas = inletGas.getTemperature();
      double limitingStep = maximumTimeStepSeconds;
      double coldest = ambientTemperatureK;
      for (int cell = 0; cell < active; cell++) {
        double[] width = new double[2];
        double[] thickness = new double[2];
        double[][] equilibriumFraction = new double[2][count];
        double[][] units = new double[2][count];
        double[] unitsTotal = new double[count];
        double poolMass = sum(liquid[cell][POOL]);
        double filmMass = sum(liquid[cell][FILM]);
        double poolPerimeter = 0.0;
        for (int source = POOL; source >= FILM; source--) {
          double mass = source == POOL ? poolMass : filmMass;
          // A residue below a millionth of what the cell held at the start no longer exchanges with the gas.
          if (!(mass > Math.max(EMPTY_KG_PER_METRE, RESIDUE_SHARE * reference[cell] / cellLength))) {
            cached[cell][source] = null;
            continue;
          }
          if (heatBalance) {
            double heat = gas.heatTransferCoefficient;
            double balanced = (heat * temperatureGas + ambientHeatTransferCoefficient * ambientTemperatureK
                - latentFlux[cell][source]) / (heat + ambientHeatTransferCoefficient);
            balanced = Math.max(ambientTemperatureK - 60.0, Math.min(ambientTemperatureK + 60.0, balanced));
            temperature[cell][source] = 0.5 * temperature[cell][source] + 0.5 * balanced;
            coldest = Math.min(coldest, temperature[cell][source]);
          }
          double[] moles = new double[count];
          double totalMoles = 0.0;
          for (int component = 0; component < count; component++) {
            moles[component] = liquid[cell][source][component] / molarMass[component];
            totalMoles += moles[component];
          }
          Equilibrium state = cached[cell][source];
          if (state == null || state.drift(moles, totalMoles, temperature[cell][source])) {
            state = equilibrium(moles, temperature[cell][source], pressure[cell]);
            cached[cell][source] = state;
            flashes += 2;
          }
          double volume = mass / state.liquidDensity;
          if (source == POOL) {
            GeometryCalculator.StratifiedGeometry geometry = new GeometryCalculator()
                .calculateFromHoldup(volume / pipeArea, diameterMetres);
            width[POOL] = geometry.interfacialWidth;
            thickness[POOL] = geometry.interfacialWidth > 0.0 ? geometry.liquidArea / geometry.interfacialWidth : 0.0;
            poolPerimeter = geometry.liquidWettedPerimeter;
          } else {
            double perimeter = Math.max(0.0, Math.PI * diameterMetres - poolPerimeter);
            thickness[FILM] = perimeter > 0.0 ? volume / perimeter : 0.0;
            width[FILM] = perimeter * Math.min(1.0, thickness[FILM] / COVERING_FILM_THICKNESS);
          }
          double liquidConcentration = state.liquidDensity * totalMoles / mass;
          double liquidCoefficient = thickness[source] > 0.0
              ? 3.41 * LIQUID_DIFFUSIVITY_AT_ONE_MPAS * 1.0e-3 / state.liquidViscosity / thickness[source]
              : Double.POSITIVE_INFINITY;
          for (int component = 0; component < count; component++) {
            double ratio = state.ratio(component, temperature[cell][source], pressure[cell]);
            equilibriumFraction[source][component] = ratio * moles[component] / totalMoles;
            // Gas-side conductance k_G c_G does not depend on pressure: D ~ 1/P and c ~ P.
            double gasConductance = gas.massTransferCoefficient[component] * gas.molarConcentration;
            double resistance = 1.0 / gasConductance + ratio / (liquidConcentration * liquidCoefficient);
            units[source][component] = width[source] * cellLength / (resistance * molarFlow);
            unitsTotal[component] += units[source][component];
          }
        }
        // Plug flow through the cell: exponential approach to the mean equilibrium fraction of film and pool.
        for (int component = 0; component < count; component++) {
          double total = unitsTotal[component];
          double mean = fraction[component];
          double out = fraction[component];
          if (total > 0.0) {
            double target = (units[FILM][component] * equilibriumFraction[FILM][component]
                + units[POOL][component] * equilibriumFraction[POOL][component]) / total;
            double decay = Math.exp(-total);
            out = target + (fraction[component] - target) * decay;
            mean = target + (fraction[component] - target) * (total > 1.0e-8 ? (1.0 - decay) / total : 1.0);
          }
          for (int source = FILM; source <= POOL; source++) {
            // mol/s from this liquid to the gas; negative where the liquid takes the component up.
            transfer[cell][source][component] = molarFlow * units[source][component]
                * (equilibriumFraction[source][component] - mean);
            // A trace component, or the last of a film that is drying out, does not hold the step back.
            double inventory = Math.max(liquid[cell][source][component] * cellLength,
                STEP_REFERENCE_SHARE * reference[cell]);
            double rate = Math.abs(transfer[cell][source][component]) * molarMass[component];
            if (rate > 0.0 && inventory > 0.0) {
              limitingStep = Math.min(limitingStep, maximumChangePerStep * inventory / rate);
            }
          }
          gasFraction[cell][component] = out;
        }
        if (heatBalance) {
          double wetted = width[FILM] + width[POOL];
          double liquidTemperature = wetted > 0.0
              ? (width[FILM] * temperature[cell][FILM] + width[POOL] * temperature[cell][POOL]) / wetted
              : temperatureGas;
          double heatUnits = gas.heatTransferCoefficient * Math.PI * diameterMetres * cellLength
              / (molarFlow * gas.molarHeatCapacity);
          temperatureGas = liquidTemperature + (temperatureGas - liquidTemperature) * Math.exp(-heatUnits);
        }
        fraction = gasFraction[cell].clone();
      }

      if (time >= nextOutput - 1.0e-9 || time >= durationSeconds) {
        double[] row = new double[4 + 3 * count];
        row[0] = time;
        row[1] = coldest;
        row[2] = active;
        row[3] = Double.NaN;
        boolean arrived = active == cells && time >= pigArrival - 1.0e-9;
        for (int component = 0; component < count; component++) {
          double mass = 0.0;
          for (int cell = 0; cell < cells; cell++) {
            mass += (liquid[cell][FILM][component] + liquid[cell][POOL][component]) * cellLength;
          }
          row[4 + component] = arrived ? gasFraction[cells - 1][component] : Double.NaN;
          row[4 + count + component] = mass;
          row[4 + 2 * count + component] = carried[component];
        }
        if (arrived && waterIndex >= 0) {
          row[3] = interpolateDewPoint(dewTemperatures, dewLogFractions, row[4 + waterIndex]);
        }
        rows.add(row);
        double[][] profile = new double[cells][3 * count];
        for (int cell = 0; cell < cells; cell++) {
          for (int component = 0; component < count; component++) {
            profile[cell][component] = cell < active ? gasFraction[cell][component] : Double.NaN;
            profile[cell][count + component] = liquid[cell][FILM][component];
            profile[cell][2 * count + component] = liquid[cell][POOL][component];
          }
        }
        profiles.add(profile);
        nextOutput += outputIntervalSeconds;
      }
      if (time >= durationSeconds) {
        break;
      }

      double step = Math.min(limitingStep, Math.min(nextOutput, durationSeconds) - time);
      if (active < cells) {
        // Do not step past the time the pig uncovers the next cell.
        step = Math.min(step, Math.max(exposure[active] - time, 1.0e-6));
      }
      step = Math.max(step, 1.0e-6);
      for (int cell = 0; cell < active; cell++) {
        for (int source = FILM; source <= POOL; source++) {
          double latent = 0.0;
          for (int component = 0; component < count; component++) {
            double moved = transfer[cell][source][component] * molarMass[component] * step / cellLength;
            // A liquid cannot give more than it holds.
            moved = Math.min(moved, liquid[cell][source][component]);
            liquid[cell][source][component] -= moved;
            carried[component] += moved * cellLength;
            if (cached[cell][source] != null) {
              latent += moved / molarMass[component] / step * cached[cell][source].heatOfEvaporation[component];
            }
          }
          double wetted = source == FILM ? Math.PI * diameterMetres : diameterMetres;
          latentFlux[cell][source] = latent / wetted;
        }
        if (drainage && cached[cell][FILM] != null) {
          double filmMass = sum(liquid[cell][FILM]);
          double perimeter = Math.PI * diameterMetres;
          double thickness = filmMass / (cached[cell][FILM].liquidDensity * perimeter);
          double drained = drainedFilmThickness(thickness, step, cached[cell][FILM].liquidDensity,
              cached[cell][FILM].liquidViscosity, diameterMetres, retained);
          double share = thickness > 0.0 ? 1.0 - drained / thickness : 0.0;
          for (int component = 0; component < count; component++) {
            double moved = share * liquid[cell][FILM][component];
            liquid[cell][FILM][component] -= moved;
            liquid[cell][POOL][component] += moved;
          }
        }
      }
      if (elevationMetres != null) {
        runDownhill(liquid, cached, active, cellLength, step);
      }
      time += step;
      steps++;
    }
    return new Result(liquidComponents, waterIndex, rows, profiles, initialMass, pigArrival, dryWaterMoleFraction, gas,
        inletPressure, cellLength, steps, flashes);
  }

  /**
   * Move the liquid at the bottom of the pipe downhill between neighbouring cells.
   *
   * <p>
   * The pool of the higher cell flows as a shallow layer on the slope between the cell centres: the laminar mean speed
   * {@code rho g sin(beta) h^2 / (3 mu)}, not above the turbulent speed {@code sqrt(8 g sin(beta) R_h / f)} with
   * {@code f = 0.03}. No more than half of a pool leaves in one step.
   * </p>
   *
   * @param liquid cell/source/component masses in kg per m of pipe, changed in place
   * @param cached equilibrium states holding the liquid density and viscosity
   * @param active number of cells behind the pig train
   * @param cellLength cell length in m
   * @param step time step in s
   */
  private void runDownhill(double[][][] liquid, Equilibrium[][] cached, int active, double cellLength, double step) {
    int count = liquidComponents.length;
    double[][] change = new double[active][count];
    for (int cell = 0; cell + 1 < active; cell++) {
      double rise = elevationMetres[cell + 1] - elevationMetres[cell];
      if (rise == 0.0) {
        continue;
      }
      int donor = rise < 0.0 ? cell : cell + 1;
      int receiver = rise < 0.0 ? cell + 1 : cell;
      double mass = sum(liquid[donor][POOL]);
      if (!(mass > EMPTY_KG_PER_METRE) || cached[donor][POOL] == null) {
        continue;
      }
      double density = cached[donor][POOL].liquidDensity;
      double viscosity = cached[donor][POOL].liquidViscosity;
      double area = mass / density;
      // Depth of a shallow circular segment of this area.
      double depth = Math.min(diameterMetres, Math.pow(3.0 * area / (4.0 * Math.sqrt(diameterMetres)), 2.0 / 3.0));
      double slope = Math.abs(rise) / Math.sqrt(cellLength * cellLength + rise * rise);
      double laminar = density * GRAVITY * slope * depth * depth / (3.0 * viscosity);
      double turbulent = Math.sqrt(8.0 * GRAVITY * slope * (2.0 / 3.0) * depth / 0.03);
      double share = Math.min(0.5, Math.min(laminar, turbulent) * step / cellLength);
      for (int component = 0; component < count; component++) {
        double moved = share * liquid[donor][POOL][component];
        change[donor][component] -= moved;
        change[receiver][component] += moved;
      }
    }
    for (int cell = 0; cell < active; cell++) {
      for (int component = 0; component < count; component++) {
        liquid[cell][POOL][component] = Math.max(0.0, liquid[cell][POOL][component] + change[cell][component]);
      }
    }
  }

  /**
   * Gas properties and transfer coefficients at the ambient temperature and one pressure.
   *
   * @param pressurePa pressure in Pa
   * @return gas state
   */
  private GasState gasState(double pressurePa) {
    SystemInterface gas = inletGas.clone();
    gas.setTemperature(ambientTemperatureK);
    gas.setPressure(pressurePa / 1.0e5);
    new ThermodynamicOperations(gas).TPflash();
    if (gas.getNumberOfPhases() != 1 || gas.getPhase(0).getType() != PhaseType.GAS) {
      throw new IllegalStateException("The inlet gas must be a single gas phase at the ambient temperature");
    }
    gas.initProperties();
    GasState state = new GasState();
    state.pressure = pressurePa;
    state.molarMass = gas.getMolarMass();
    state.density = gas.getDensity("kg/m3");
    state.viscosity = gas.getViscosity("kg/msec");
    state.molarConcentration = state.density / state.molarMass;
    state.molarHeatCapacity = gas.getCp("J/molK");
    double conductivity = gas.getThermalConductivity("W/mK");
    double area = Math.PI * diameterMetres * diameterMetres / 4.0;
    state.velocity = gasMassFlowKgPerSecond / (state.density * area);
    state.reynolds = state.density * state.velocity * diameterMetres / state.viscosity;
    // Haaland friction factor (Darcy); laminar below Re 2300.
    double turbulent = Math.pow(
        -1.8 * Math.log10(Math.pow(roughnessMetres / diameterMetres / 3.7, 1.11) + 6.9 / Math.max(state.reynolds, 1.0)),
        -2.0);
    state.frictionFactor = state.reynolds < 2300.0 ? 64.0 / Math.max(state.reynolds, 1.0) : turbulent;
    state.massTransferCoefficient = new double[liquidComponents.length];
    state.sherwood = new double[liquidComponents.length];
    state.diffusivity = new double[liquidComponents.length];
    gas.getPhase(0).getPhysicalProperties().calcEffectiveDiffusionCoefficients();
    for (int component = 0; component < liquidComponents.length; component++) {
      double diffusivity = gas.getPhase(0).getPhysicalProperties()
          .getEffectiveDiffusionCoefficient(componentIndex[component]);
      if (!(diffusivity > 0.0) || Double.isInfinite(diffusivity)) {
        throw new IllegalStateException("No gas diffusion coefficient for " + liquidComponents[component]);
      }
      double schmidt = state.viscosity / (state.density * diffusivity);
      double sherwood = Math.max(3.66, turbulent / 8.0 * state.reynolds * Math.cbrt(schmidt));
      if (state.reynolds < 2300.0) {
        sherwood = 3.66;
      }
      state.diffusivity[component] = diffusivity;
      state.sherwood[component] = sherwood;
      state.massTransferCoefficient[component] = sherwood * diffusivity / diameterMetres;
    }
    double prandtl = gas.getCp("J/kgK") * state.viscosity / conductivity;
    double nusselt = state.reynolds < 2300.0 ? 3.66
        : Math.max(3.66, turbulent / 8.0 * state.reynolds * Math.cbrt(prandtl));
    state.heatTransferCoefficient = nusselt * conductivity / diameterMetres;
    return state;
  }

  /**
   * Inlet pressure that drives the gas flow against wall friction, for isothermal compressible flow.
   *
   * @param gas gas state
   * @return inlet pressure in Pa
   */
  private double inletPressure(GasState gas) {
    double area = Math.PI * diameterMetres * diameterMetres / 4.0;
    double massFlux = gasMassFlowKgPerSecond / area;
    // p dp/dx = -f G^2 (p / rho) / (2 D), with p / rho constant for an isothermal gas of constant Z.
    double squareDrop = gas.frictionFactor * massFlux * massFlux * (gas.pressure / gas.density) * lengthMetres
        / diameterMetres;
    return Math.sqrt(outletPressurePa * outletPressurePa + squareDrop);
  }

  /**
   * Equilibrium between a liquid and the gas at its surface.
   *
   * @param liquidMoles moles of each liquid component; only their ratio matters
   * @param temperatureK temperature in K
   * @param pressurePa pressure in Pa
   * @return equilibrium ratios, their temperature dependence and liquid properties
   */
  private Equilibrium equilibrium(double[] liquidMoles, double temperatureK, double pressurePa) {
    int count = liquidComponents.length;
    double total = 0.0;
    for (double moles : liquidMoles) {
      total += moles;
    }
    Equilibrium result = new Equilibrium();
    result.temperature = temperatureK;
    result.pressure = pressurePa;
    result.fraction = new double[count];
    result.ratio = new double[count];
    result.logRatioSlope = new double[count];
    result.heatOfEvaporation = new double[count];
    for (int component = 0; component < count; component++) {
      result.fraction[component] = liquidMoles[component] / total;
    }
    double[][] ratios = new double[2][];
    for (int pass = 0; pass < 2; pass++) {
      SystemInterface fluid = inletGas.clone();
      int all = fluid.getNumberOfComponents();
      double[] composition = new double[all];
      double carrier = 0.0;
      boolean[] isLiquid = new boolean[all];
      for (int component = 0; component < count; component++) {
        isLiquid[componentIndex[component]] = true;
      }
      for (int component = 0; component < all; component++) {
        if (!isLiquid[component]) {
          carrier += inletGas.getPhase(0).getComponent(component).getz();
        }
      }
      for (int component = 0; component < all; component++) {
        if (!isLiquid[component]) {
          composition[component] = FLASH_GAS_RATIO * inletGas.getPhase(0).getComponent(component).getz() / carrier;
        }
      }
      for (int component = 0; component < count; component++) {
        composition[componentIndex[component]] = Math.max(result.fraction[component], 1.0e-12);
      }
      // One mole of liquid with a little gas: the gas phase of the flash is the gas at the liquid surface.
      fluid.setEmptyFluid();
      for (int component = 0; component < all; component++) {
        fluid.addComponent(component, composition[component]);
      }
      fluid.setTemperature(temperatureK + pass);
      fluid.setPressure(pressurePa / 1.0e5);
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      PhaseInterface gasPhase = null;
      PhaseInterface liquidPhase = null;
      for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
        if (fluid.getPhase(phase).getType() == PhaseType.GAS) {
          gasPhase = fluid.getPhase(phase);
        } else if (liquidPhase == null
            || fluid.getPhase(phase).getNumberOfMolesInPhase() > liquidPhase.getNumberOfMolesInPhase()) {
          liquidPhase = fluid.getPhase(phase);
        }
      }
      if (gasPhase == null || liquidPhase == null) {
        throw new IllegalStateException(
            "No gas-liquid equilibrium for the film at " + temperatureK + " K and " + pressurePa + " Pa");
      }
      ratios[pass] = new double[count];
      for (int component = 0; component < count; component++) {
        double inLiquid = liquidPhase.getComponent(componentIndex[component]).getx();
        ratios[pass][component] = inLiquid > 0.0 ? gasPhase.getComponent(componentIndex[component]).getx() / inLiquid
            : 0.0;
      }
      if (pass == 0) {
        fluid.initProperties();
        result.liquidDensity = liquidPhase.getDensity("kg/m3");
        result.liquidViscosity = liquidPhase.getViscosity("kg/msec");
      }
    }
    for (int component = 0; component < count; component++) {
      result.ratio[component] = ratios[0][component];
      result.logRatioSlope[component] = ratios[0][component] > 0.0 && ratios[1][component] > 0.0
          ? Math.log(ratios[1][component] / ratios[0][component])
          : 0.0;
      // Clausius-Clapeyron: the heat of evaporation from the temperature dependence of the equilibrium ratio.
      result.heatOfEvaporation[component] = GAS_CONSTANT * temperatureK * temperatureK
          * result.logRatioSlope[component];
    }
    if (!(result.liquidDensity > 0.0) || !(result.liquidViscosity > 0.0)) {
      throw new IllegalStateException("No liquid density or viscosity for the film");
    }
    return result;
  }

  /**
   * Water dew point of a gas from its water content.
   *
   * @param temperatures dew points of the table in K
   * @param logFractions logarithm of the saturation water mole fraction at those dew points
   * @param fraction water mole fraction of the gas
   * @return dew point in K, limited to the range of the table
   */
  private static double interpolateDewPoint(double[] temperatures, double[] logFractions, double fraction) {
    if (!(fraction > 0.0)) {
      return temperatures[0];
    }
    double value = Math.log(fraction);
    if (value <= logFractions[0]) {
      return temperatures[0];
    }
    for (int point = 1; point < temperatures.length; point++) {
      if (value <= logFractions[point]) {
        double share = (value - logFractions[point - 1]) / (logFractions[point] - logFractions[point - 1]);
        return temperatures[point - 1] + share * (temperatures[point] - temperatures[point - 1]);
      }
    }
    return temperatures[temperatures.length - 1];
  }

  /**
   * Check a cell/component array.
   *
   * @param kgPerMetre cell/component masses in kg per m of pipe
   * @return a copy
   */
  private double[][] checked(double[][] kgPerMetre) {
    if (kgPerMetre == null || kgPerMetre.length != cells) {
      throw new IllegalArgumentException("Give one row for each of the " + cells + " cells");
    }
    double[][] copy = new double[cells][];
    for (int cell = 0; cell < cells; cell++) {
      if (kgPerMetre[cell] == null || kgPerMetre[cell].length != liquidComponents.length) {
        throw new IllegalArgumentException("Give one mass for each liquid component in every cell");
      }
      for (double mass : kgPerMetre[cell]) {
        if (mass < 0.0 || Double.isNaN(mass) || Double.isInfinite(mass)) {
          throw new IllegalArgumentException("Liquid masses must be nonnegative and finite");
        }
      }
      copy[cell] = kgPerMetre[cell].clone();
    }
    return copy;
  }

  private static double sum(double[] values) {
    double total = 0.0;
    for (double value : values) {
      total += value;
    }
    return total;
  }

  /** Gas properties and coefficients of a run. */
  private static final class GasState implements Serializable {
    private static final long serialVersionUID = 1L;
    private double pressure;
    private double molarMass;
    private double density;
    private double viscosity;
    private double molarConcentration;
    private double molarHeatCapacity;
    private double velocity;
    private double reynolds;
    private double frictionFactor;
    private double heatTransferCoefficient;
    private double[] massTransferCoefficient;
    private double[] sherwood;
    private double[] diffusivity;
  }

  /** Equilibrium at a liquid surface, held until the liquid has changed. */
  private static final class Equilibrium implements Serializable {
    private static final long serialVersionUID = 1L;
    private double temperature;
    private double pressure;
    private double[] fraction;
    private double[] ratio;
    private double[] logRatioSlope;
    private double[] heatOfEvaporation;
    private double liquidDensity;
    private double liquidViscosity;

    /**
     * Test whether the liquid has moved too far from the state of the flash.
     *
     * @param moles moles of each liquid component
     * @param total their sum
     * @param temperatureK liquid temperature in K
     * @return true when the equilibrium must be calculated again
     */
    private boolean drift(double[] moles, double total, double temperatureK) {
      if (Math.abs(temperatureK - temperature) > MAX_TEMPERATURE_DRIFT) {
        return true;
      }
      for (int component = 0; component < moles.length; component++) {
        double now = moles[component] / total;
        double change = Math.abs(now - fraction[component]);
        double larger = Math.max(now, fraction[component]);
        // A trace component has the same equilibrium ratio whatever its amount.
        if (change > MAX_COMPOSITION_DRIFT || larger > TRACE_FRACTION && change > 0.05 * larger) {
          return true;
        }
      }
      return false;
    }

    /**
     * Equilibrium ratio of a component at a temperature and pressure near those of the flash.
     *
     * @param component index of the liquid component
     * @param temperatureK temperature in K
     * @param pressurePa pressure in Pa
     * @return gas over liquid mole fraction ratio
     */
    private double ratio(int component, double temperatureK, double pressurePa) {
      return ratio[component] * Math.exp(logRatioSlope[component] * (temperatureK - temperature)) * pressure
          / pressurePa;
    }
  }

  /** Time series and profiles of a drying run. */
  public static final class Result implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String[] components;
    private final int waterIndex;
    private final List<double[]> rows;
    private final List<double[][]> profiles;
    private final double[] initialMass;
    private final double pigArrival;
    private final double dryFraction;
    private final GasState gas;
    private final double inletPressure;
    private final double cellLength;
    private final long steps;
    private final long flashes;

    private Result(String[] components, int waterIndex, List<double[]> rows, List<double[][]> profiles,
        double[] initialMass, double pigArrival, double dryFraction, GasState gas, double inletPressure,
        double cellLength, long steps, long flashes) {
      this.components = components;
      this.waterIndex = waterIndex;
      this.rows = rows;
      this.profiles = profiles;
      this.initialMass = initialMass;
      this.pigArrival = pigArrival;
      this.dryFraction = dryFraction;
      this.gas = gas;
      this.inletPressure = inletPressure;
      this.cellLength = cellLength;
      this.steps = steps;
      this.flashes = flashes;
    }

    /** @return number of stored rows */
    public int getRowCount() {
      return rows.size();
    }

    /** @return time of each stored row in s; with a pig, zero is the launch of the pig */
    public double[] getTimesSeconds() {
      return column(0);
    }

    /** @return lowest liquid temperature in the pipe at each stored row, in K */
    public double[] getColdestLiquidTemperaturesKelvin() {
      return column(1);
    }

    /**
     * Mole fraction of a liquid component in the gas at the outlet.
     *
     * @param component index of the liquid component
     * @return mole fraction per stored row, {@code NaN} until the pig has reached the outlet
     */
    public double[] getOutletMoleFractions(int component) {
      return column(4 + component);
    }

    /**
     * Water dew point of the gas at the outlet, at the outlet pressure.
     *
     * @return dew point per stored row in K, {@code NaN} until the pig has reached the outlet; limited to 213 K at the
     * dry end; below 273.15 K it refers to subcooled liquid water
     */
    public double[] getOutletWaterDewPointsKelvin() {
      return column(3);
    }

    /**
     * Liquid left in the pipe.
     *
     * @param component index of the liquid component
     * @return mass per stored row in kg
     */
    public double[] getRemainingKg(int component) {
      return column(4 + components.length + component);
    }

    /**
     * Liquid carried away by the gas so far.
     *
     * @param component index of the liquid component
     * @return mass per stored row in kg
     */
    public double[] getEvaporatedKg(int component) {
      return column(4 + 2 * components.length + component);
    }

    /**
     * Profile of the gas along the pipe at a stored row.
     *
     * @param row index of the stored row
     * @param component index of the liquid component
     * @return mole fraction in the gas per cell, {@code NaN} ahead of the pig
     */
    public double[] getGasMoleFractionProfile(int row, int component) {
      return profile(row, component);
    }

    /**
     * Profile of the wall film along the pipe at a stored row.
     *
     * @param row index of the stored row
     * @param component index of the liquid component
     * @return mass per cell in kg per m of pipe
     */
    public double[] getFilmProfileKgPerMetre(int row, int component) {
      return profile(row, components.length + component);
    }

    /**
     * Profile of the liquid at the bottom of the pipe at a stored row.
     *
     * @param row index of the stored row
     * @param component index of the liquid component
     * @return mass per cell in kg per m of pipe
     */
    public double[] getPoolProfileKgPerMetre(int row, int component) {
      return profile(row, 2 * components.length + component);
    }

    /** @return time the pig reaches the outlet in s, zero without a pig */
    public double getPigArrivalSeconds() {
      return pigArrival;
    }

    /**
     * Time from the arrival of the pig at the outlet until the gas at the outlet stays below the dry water content.
     *
     * @return time in s; zero if the gas is never wetter than the limit; {@code NaN} if it is still wetter at the end
     * of the run, no outlet water measurement is available or no limit was set
     */
    public double getDryingTimeSeconds() {
      return getDryingTimeSeconds(dryFraction);
    }

    /**
     * Time from the arrival of the pig at the outlet until the gas at the outlet stays below a water content.
     *
     * @param waterMoleFraction water mole fraction that counts as dry
     * @return time in s; zero if the gas is never wetter than the limit; {@code NaN} if it is still wetter at the end
     * of the run, no outlet water measurement is available, the limit is {@code NaN}, or the liquid holds no water
     */
    public double getDryingTimeSeconds(double waterMoleFraction) {
      if (Double.isNaN(waterMoleFraction) || waterIndex < 0
          || !Double.isFinite(rows.get(rows.size() - 1)[4 + waterIndex])) {
        return Double.NaN;
      }
      int lastWet = -1;
      for (int row = 0; row < rows.size(); row++) {
        double fraction = rows.get(row)[4 + waterIndex];
        if (!Double.isNaN(fraction) && fraction > waterMoleFraction) {
          lastWet = row;
        }
      }
      if (lastWet < 0) {
        return 0.0;
      }
      if (lastWet == rows.size() - 1) {
        return Double.NaN;
      }
      // Linear interpolation in the logarithm of the water content between the last wet row and the next.
      double[] wet = rows.get(lastWet);
      double[] dry = rows.get(lastWet + 1);
      double high = Math.log(wet[4 + waterIndex]);
      double low = Math.log(Math.max(dry[4 + waterIndex], 1.0e-300));
      double share = high > low ? (high - Math.log(waterMoleFraction)) / (high - low) : 1.0;
      return wet[0] + share * (dry[0] - wet[0]) - pigArrival;
    }

    /**
     * Mass balance of a liquid component: what was there at the start against what is left and what the gas took.
     *
     * @param component index of the liquid component
     * @return relative difference at the last stored row
     */
    public double getMassBalanceError(int component) {
      double[] last = rows.get(rows.size() - 1);
      double start = initialMass[component];
      return start > 0.0
          ? (start - last[4 + components.length + component] - last[4 + 2 * components.length + component]) / start
          : 0.0;
    }

    /**
     * Liquid in the pipe at the start.
     *
     * @param component index of the liquid component
     * @return mass in kg
     */
    public double getInitialKg(int component) {
      return initialMass[component];
    }

    /** @return gas velocity at the mean pressure in m/s */
    public double getGasVelocity() {
      return gas.velocity;
    }

    /** @return Reynolds number of the gas */
    public double getReynoldsNumber() {
      return gas.reynolds;
    }

    /** @return Darcy friction factor of the gas */
    public double getFrictionFactor() {
      return gas.frictionFactor;
    }

    /** @return inlet pressure needed to drive the gas, in Pa */
    public double getInletPressure() {
      return inletPressure;
    }

    /**
     * Gas-side mass transfer coefficient at the mean pressure.
     *
     * @param component index of the liquid component
     * @return coefficient in m/s
     */
    public double getGasMassTransferCoefficient(int component) {
      return gas.massTransferCoefficient[component];
    }

    /**
     * Sherwood number of the gas side.
     *
     * @param component index of the liquid component
     * @return Sherwood number
     */
    public double getSherwoodNumber(int component) {
      return gas.sherwood[component];
    }

    /**
     * Diffusion coefficient of a liquid component in the gas at the mean pressure.
     *
     * @param component index of the liquid component
     * @return diffusion coefficient in m2/s
     */
    public double getGasDiffusionCoefficient(int component) {
      return gas.diffusivity[component];
    }

    /** @return cell length in m */
    public double getCellLength() {
      return cellLength;
    }

    /** @return time steps taken */
    public long getStepCount() {
      return steps;
    }

    /** @return phase-equilibrium flashes made */
    public long getFlashCount() {
      return flashes;
    }

    private double[] column(int index) {
      double[] values = new double[rows.size()];
      for (int row = 0; row < values.length; row++) {
        values[row] = rows.get(row)[index];
      }
      return values;
    }

    private double[] profile(int row, int index) {
      double[][] profile = profiles.get(row);
      double[] values = new double[profile.length];
      for (int cell = 0; cell < values.length; cell++) {
        values[cell] = profile[cell][index];
      }
      return values;
    }
  }
}
