package neqsim.process.safety.release;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.safety.release.ReleaseFlowResult.Diagnostic;
import neqsim.process.safety.release.ReleaseFlowResult.Station;
import neqsim.process.util.heattransfer.HorizontalCylinderNaturalConvection;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Conservative one-dimensional EOS-backed gas-pipe decompression inventory.
 *
 * <p>
 * A first-order local Lax-Friedrichs finite-volume scheme advances mass, momentum and total energy. Every conservative
 * cell state is recovered with the caller-selected NeqSim EOS by a volume/internal-energy flash, so pressure,
 * temperature, density and acoustic speed evolve with the decompression. The pipe is rigid, initially uniform, and
 * connected at its downstream end to a constant-pressure receiver. The upstream end is either closed or coupled to an
 * optional rigid, adiabatic, well-mixed gas vessel. The default pipe wall is adiabatic; opt-in boundaries apply either
 * a constant overall heat-transfer coefficient directly to a fixed external temperature or a finite-capacitance wall
 * with separate gas-side and environment-side coefficients. A cylindrical material wall can retain either one lumped
 * temperature or conservative 2--20-node radial temperature states. Specified Darcy friction acts only on momentum. The
 * exact vessel/pipe interface flux, wall-energy transaction and outlet mass/total-enthalpy flux are committed
 * atomically, while the outlet flux is exported to the source-term frame. The opening is instantaneous by default; an
 * opt-in immutable profile can prescribe a delayed linear ramp of effective opening area within the conservative CFL
 * substeps.
 * </p>
 *
 * <p>
 * The model requires one equilibrium gas phase with fixed composition. Phase appearance, reactions, forced phases,
 * solids and hydrate calculations fail closed. An opt-in smooth-tube internal-film boundary predicts the local gas-side
 * coefficient from EOS transport properties with bounded fully developed laminar, transition and Gnielinski turbulent
 * correlations. Separate opt-in external boundaries predict fixed-property ambient forced crossflow, natural
 * convection, or their assisting/transverse mixed-convection envelope over the bare circular wall with bounded
 * Churchill--Bernstein, Churchill--Chu and Churchill--Usagi correlations. The conservative two-node wall can also opt
 * into additive diffuse-gray radiation to large isothermal surroundings with a caller-declared scalar view factor and
 * independent surroundings temperature. A prescribed-film wall can add either a massless constant-property cylindrical
 * insulation resistance, one finite-capacitance insulation control volume or a bounded equal-volume radial insulation
 * mesh, all with a solved outer-surface temperature. Wall capacity is either prescribed directly or derived from
 * explicit cylindrical geometry, density and specific heat. The one-node material factory uses a fail-closed
 * lumped-Biot guard; the steel and insulation radial meshes resolve bounded equal-volume gradients using exact
 * cylindrical resistance. Opposing-flow mixed convection, participating-media or spectral radiation, fire, soil,
 * seawater, predictive insulation contact resistance, moisture, aging or property variation, pipe elasticity,
 * predictive crack propagation or opening, two-sided-rupture coupling, non-equilibrium slip, entrainment and
 * solid-bearing transport are outside this model. A prescribed opening profile is a sensitivity boundary, not a
 * fracture or fluid-structure model. The optional upstream vessel is a lumped boundary, not a vessel nozzle,
 * internal-wave or phase-separation model. Numerical validation is not facility qualification.
 * </p>
 */
public final class RealGasPipeDecompression extends ProcessEquipmentBaseClass implements CoupledReleaseSource {
  private static final long serialVersionUID = 1L;
  private static final int MAX_SUBSTEPS = 100000;
  private static final double CLOSURE_TOLERANCE = 3.0e-10;
  private static final double DENSITY_TOLERANCE = 2.0e-3;
  private static final double STEFAN_BOLTZMANN_W_PER_M2_K4 = 5.670374419e-8;

  private final SystemInterface compositionReference;
  private final double lengthM;
  private final double diameterM;
  private final double areaM2;
  private final double cellVolumeM3;
  private final double upstreamVesselVolumeM3;
  private final double dischargeCoefficient;
  private final double backPressurePa;
  private final double darcyFrictionFactor;
  private final double heatTransferCoefficientWPerM2K;
  private final double wallToEnvironmentCoefficientWPerM2K;
  private final double wallArealHeatCapacityJPerM2K;
  private final double outerWallArealHeatCapacityJPerM2K;
  private final double radialWallConductanceWPerM2K;
  private final double insulationArealHeatCapacityJPerM2K;
  private int wallRadialNodes;
  private int insulationRadialNodes;
  private final double initialInsulationTemperatureK;
  private final double initialWallTemperatureK;
  private final double externalTemperatureK;
  private final double cellExternalAreaM2;
  private final WallThermalBoundary wallThermalBoundary;
  private final double cfl;
  private final double[] massFractions;
  private final TransientBoundaryModel releaseModel = new TransientBoundaryModel();
  private double[] density;
  private double[] momentum;
  private double[] energy;
  /** Derived reporting values for the committed inventory. Rebuilt on first access after deserialization. */
  private transient CellProfiles profiles;
  private double[] wallTemperatureK;
  private double[] outerWallTemperatureK;
  private double[] radialWallTemperatureK;
  private double[] insulationTemperatureK;
  private final double initialMassKg;
  private final double initialEnergyJ;
  private double upstreamVesselMassKg;
  private double upstreamVesselEnergyJ;
  private double releasedMassKg;
  private double releasedEnergyJ;
  private double cumulativeHeatTransferJ;
  private double cumulativeGasWallHeatTransferJ;
  private double lastMassFlowKgS;
  private double lastEnergyFlowW;
  private double lastHeatTransferRateW;
  private double lastGasWallHeatTransferRateW;
  private int lastSubsteps;
  private boolean releaseEnabled = true;
  private ReleaseOpeningProfile releaseOpeningProfile = ReleaseOpeningProfile.instantaneous();
  private UUID lastTransientId;
  private double lastTransientDurationS;
  private ReleaseFlowResult currentResult;

  /** Restores radial metadata when reading pre-1.9.0 insulation or pre-1.10.0 wall equipment. */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    wallRadialNodes = wallThermalBoundary.wallRadialNodes;
    insulationRadialNodes = wallThermalBoundary.insulationRadialNodes;
    if (radialWallTemperatureK == null) {
      radialWallTemperatureK = new double[0];
    }
  }

  /**
   * Creates a one-sided EOS-backed transient pipe inventory.
   *
   * @param name unique process-equipment name
   * @param initialGas initial uniform equilibrium gas and selected EOS
   * @param lengthM pipe length in m
   * @param diameterM internal diameter in m
   * @param dischargeCoefficient effective full-bore area factor in (0,1]
   * @param backPressurePa constant absolute receiver pressure in Pa
   * @param darcyFrictionFactor specified Darcy friction factor in [0,1]
   * @param cells finite-volume cell count, at least 8
   * @param cfl Courant number in (0,0.7]
   */
  public RealGasPipeDecompression(String name, SystemInterface initialGas, double lengthM, double diameterM,
      double dischargeCoefficient, double backPressurePa, double darcyFrictionFactor, int cells, double cfl) {
    this(name, initialGas, lengthM, diameterM, dischargeCoefficient, backPressurePa, darcyFrictionFactor, 0.0, cells,
        cfl);
  }

  /**
   * Creates a one-sided EOS-backed transient pipe with a finite upstream gas vessel.
   *
   * <p>
   * The vessel is rigid, adiabatic and perfectly mixed, starts at the same thermodynamic state and composition as the
   * pipe, and exchanges the exact conservative interface mass and total-energy flux with the first pipe cell. A
   * positive volume is required; use the legacy constructor for a closed upstream end.
   * </p>
   *
   * @param name unique process-equipment name
   * @param initialGas initial uniform equilibrium gas and selected EOS
   * @param lengthM pipe length in m
   * @param diameterM internal diameter in m
   * @param dischargeCoefficient effective full-bore area factor in (0,1]
   * @param backPressurePa constant absolute receiver pressure in Pa
   * @param darcyFrictionFactor specified Darcy friction factor in [0,1]
   * @param upstreamVesselVolumeM3 rigid upstream vessel volume in m3; zero retains the closed upstream end
   * @param cells finite-volume cell count, at least 8
   * @param cfl Courant number in (0,0.7]
   */
  public RealGasPipeDecompression(String name, SystemInterface initialGas, double lengthM, double diameterM,
      double dischargeCoefficient, double backPressurePa, double darcyFrictionFactor, double upstreamVesselVolumeM3,
      int cells, double cfl) {
    this(name, initialGas, lengthM, diameterM, dischargeCoefficient, backPressurePa, darcyFrictionFactor,
        upstreamVesselVolumeM3, 0.0, 0.0, cells, cfl);
  }

  /**
   * Creates a one-sided EOS-backed transient pipe with optional vessel and distributed wall heat transfer.
   *
   * <p>
   * Positive heat is transferred into the pipe according to
   * {@code U * pi * diameter * cellLength * (externalTemperature - cellTemperature)}. The coefficient and fixed
   * external temperature are explicit sensitivity inputs, not a wall, soil, seawater, fire or ambient correlation. Pass
   * zero for both thermal inputs to retain the adiabatic model. The optional upstream vessel remains adiabatic.
   * </p>
   *
   * @param name unique process-equipment name
   * @param initialGas initial uniform equilibrium gas and selected EOS
   * @param lengthM pipe length in m
   * @param diameterM internal diameter in m
   * @param dischargeCoefficient effective full-bore area factor in (0,1]
   * @param backPressurePa constant absolute receiver pressure in Pa
   * @param darcyFrictionFactor specified Darcy friction factor in [0,1]
   * @param upstreamVesselVolumeM3 rigid upstream vessel volume in m3; zero retains the closed upstream end
   * @param heatTransferCoefficientWPerM2K prescribed overall pipe-to-environment coefficient in W/(m2 K); zero is
   * adiabatic
   * @param externalTemperatureK fixed external-boundary temperature in K; zero is required for the adiabatic mode
   * @param cells finite-volume cell count, at least 8
   * @param cfl Courant number in (0,0.7]
   */
  public RealGasPipeDecompression(String name, SystemInterface initialGas, double lengthM, double diameterM,
      double dischargeCoefficient, double backPressurePa, double darcyFrictionFactor, double upstreamVesselVolumeM3,
      double heatTransferCoefficientWPerM2K, double externalTemperatureK, int cells, double cfl) {
    this(name, initialGas, lengthM, diameterM, dischargeCoefficient, backPressurePa, darcyFrictionFactor,
        upstreamVesselVolumeM3,
        WallThermalBoundary.fixedExternalTemperature(heatTransferCoefficientWPerM2K, externalTemperatureK), cells, cfl);
  }

  /**
   * Creates a one-sided EOS-backed transient pipe with an explicit thermal boundary.
   *
   * <p>
   * Use {@link WallThermalBoundary#capacitive(double, double, double, double, double)} to retain one wall-temperature
   * state per finite-volume cell. The wall exchanges equal-and-opposite heat with the gas and receives heat from the
   * fixed external boundary. Gas, wall, upstream-vessel and released energy are advanced in one atomic transaction.
   * </p>
   *
   * @param name unique process-equipment name
   * @param initialGas initial uniform equilibrium gas and selected EOS
   * @param lengthM pipe length in m
   * @param diameterM internal diameter in m
   * @param dischargeCoefficient effective full-bore area factor in (0,1]
   * @param backPressurePa constant absolute receiver pressure in Pa
   * @param darcyFrictionFactor specified Darcy friction factor in [0,1]
   * @param upstreamVesselVolumeM3 rigid upstream vessel volume in m3; zero retains the closed upstream end
   * @param thermalBoundary immutable prescribed wall boundary
   * @param cells finite-volume cell count, at least 8
   * @param cfl Courant number in (0,0.7]
   */
  public RealGasPipeDecompression(String name, SystemInterface initialGas, double lengthM, double diameterM,
      double dischargeCoefficient, double backPressurePa, double darcyFrictionFactor, double upstreamVesselVolumeM3,
      WallThermalBoundary thermalBoundary, int cells, double cfl) {
    super(name);
    Objects.requireNonNull(initialGas, "initialGas");
    Objects.requireNonNull(thermalBoundary, "thermalBoundary");
    this.lengthM = ReleaseFlowRequest.positive(lengthM, "lengthM");
    this.diameterM = ReleaseFlowRequest.positive(diameterM, "diameterM");
    this.dischargeCoefficient = ReleaseFlowRequest.positive(dischargeCoefficient, "dischargeCoefficient");
    this.backPressurePa = ReleaseFlowRequest.positive(backPressurePa, "backPressurePa");
    this.darcyFrictionFactor = ReleaseFlowRequest.nonnegative(darcyFrictionFactor, "darcyFrictionFactor");
    this.heatTransferCoefficientWPerM2K = thermalBoundary.gasToWallCoefficientWPerM2K;
    this.wallToEnvironmentCoefficientWPerM2K = thermalBoundary.wallToEnvironmentCoefficientWPerM2K;
    this.wallArealHeatCapacityJPerM2K = thermalBoundary.wallArealHeatCapacityJPerM2K;
    this.outerWallArealHeatCapacityJPerM2K = thermalBoundary.outerWallArealHeatCapacityJPerM2K;
    this.radialWallConductanceWPerM2K = thermalBoundary.radialWallConductanceWPerM2K;
    this.insulationArealHeatCapacityJPerM2K = thermalBoundary.insulationArealHeatCapacityJPerM2K;
    this.wallRadialNodes = thermalBoundary.wallRadialNodes;
    this.insulationRadialNodes = thermalBoundary.insulationRadialNodes;
    this.initialInsulationTemperatureK = thermalBoundary.initialInsulationTemperatureK;
    this.initialWallTemperatureK = thermalBoundary.initialWallTemperatureK;
    this.wallThermalBoundary = thermalBoundary;
    if (!Double.isFinite(upstreamVesselVolumeM3) || upstreamVesselVolumeM3 < 0.0 || dischargeCoefficient > 1.0
        || darcyFrictionFactor > 1.0 || cells < 8 || cells > 400 || !Double.isFinite(cfl) || cfl <= 0.0 || cfl > 0.7) {
      throw new IllegalArgumentException("Invalid decompression discretization or geometry");
    }
    this.upstreamVesselVolumeM3 = upstreamVesselVolumeM3;
    this.externalTemperatureK = thermalBoundary.externalTemperatureK;
    if (thermalBoundary.hasMaterialGeometry()
        && Math.abs(thermalBoundary.innerDiameterM - diameterM) > 1.0e-12 * diameterM) {
      throw new IllegalArgumentException("Wall inner diameter must match the pipe internal diameter");
    }
    this.cfl = cfl;
    compositionReference = initialGas.clone();
    new ThermodynamicOperations(compositionReference).TPflash();
    compositionReference.init(3);
    requireGasOnly(compositionReference);
    double initialPressurePa = ReleaseFlowRequest.positive(compositionReference.getPressure("Pa"), "initial pressure");
    if (initialPressurePa < backPressurePa) {
      throw new IllegalArgumentException("Initial pressure must not be below receiver pressure");
    }
    areaM2 = Math.PI * diameterM * diameterM / 4.0;
    cellVolumeM3 = areaM2 * lengthM / cells;
    cellExternalAreaM2 = Math.PI * thermalBoundary.heatTransferAreaDiameterM(diameterM) * lengthM / cells;
    density = new double[cells];
    momentum = new double[cells];
    energy = new double[cells];
    wallTemperatureK = hasCapacitiveWall() ? new double[cells] : new double[0];
    outerWallTemperatureK = hasRadialWallConduction() ? new double[cells] : new double[0];
    radialWallTemperatureK = hasMultiNodeRadialWallConduction() ? new double[cells * wallRadialNodes] : new double[0];
    insulationTemperatureK = hasCapacitiveInsulationState() ? new double[cells * insulationRadialNodes] : new double[0];
    double initialDensity = density(compositionReference);
    double initialInternalEnergy = finite(compositionReference.getInternalEnergy("J/kg"), "initial internal energy");
    Arrays.fill(density, initialDensity);
    Arrays.fill(energy, initialDensity * initialInternalEnergy);
    Arrays.fill(wallTemperatureK, initialWallTemperatureK);
    Arrays.fill(outerWallTemperatureK, initialWallTemperatureK);
    Arrays.fill(radialWallTemperatureK, initialWallTemperatureK);
    Arrays.fill(insulationTemperatureK, initialInsulationTemperatureK);
    upstreamVesselMassKg = initialDensity * upstreamVesselVolumeM3;
    upstreamVesselEnergyJ = initialDensity * initialInternalEnergy * upstreamVesselVolumeM3;
    massFractions = componentMassFractions(compositionReference);
    initialMassKg = totalMass(density) + upstreamVesselMassKg;
    initialEnergyJ = totalEnergy(energy) + upstreamVesselEnergyJ
        + wallEnergy(wallTemperatureK, outerWallTemperatureK, radialWallTemperatureK, insulationTemperatureK);
    CellState[] states = cellStates(density, momentum, energy);
    currentResult = result(states, upstreamState(upstreamVesselMassKg, upstreamVesselEnergyJ, states[0]), 0.0);
    profiles = new CellProfiles(states);
    setCalculateSteadyState(false);
  }

  /** Commits a stationary source snapshot without changing line-pack state. */
  @Override
  public synchronized void run(UUID id) {
    Objects.requireNonNull(id, "id");
    CellState[] states = cellStates(density, momentum, energy);
    Flux outlet = boundaryFlux(states[states.length - 1], getTime());
    lastMassFlowKgS = outlet.mass * areaM2;
    lastEnergyFlowW = outlet.energy * areaM2;
    lastHeatTransferRateW = nextHeatTransferRate(states);
    lastGasWallHeatTransferRateW = nextGasWallHeatTransferRate(states, wallTemperatureK);
    currentResult = result(states, upstreamState(upstreamVesselMassKg, upstreamVesselEnergyJ, states[0]), outlet.mass);
    setCalculationIdentifier(id);
  }

  /**
   * Advances the conservative state atomically with internally selected CFL substeps.
   *
   * @param dt caller timestep in s
   * @param id successful calculation identity
   */
  @Override
  public synchronized void runTransient(double dt, UUID id) {
    ReleaseFlowRequest.positive(dt, "dt");
    Objects.requireNonNull(id, "id");
    if (getCalculateSteadyState()) {
      throw new IllegalArgumentException("RealGasPipeDecompression requires dynamic mode");
    }
    if (id.equals(lastTransientId)) {
      if (dt != lastTransientDurationS) {
        throw new IllegalArgumentException("Repeated transient identity has a different duration");
      }
      return;
    }
    double[] candidateDensity = density.clone();
    double[] candidateMomentum = momentum.clone();
    double[] candidateEnergy = energy.clone();
    double[] candidateWallTemperature = wallTemperatureK.clone();
    double[] candidateOuterWallTemperature = outerWallTemperatureK.clone();
    double[] candidateRadialWallTemperature = radialWallTemperatureK.clone();
    double[] candidateInsulationTemperature = insulationTemperatureK.clone();
    double candidateReleasedMass = releasedMassKg;
    double candidateReleasedEnergy = releasedEnergyJ;
    double candidateHeatTransfer = cumulativeHeatTransferJ;
    double candidateGasWallHeatTransfer = cumulativeGasWallHeatTransferJ;
    double candidateUpstreamMass = upstreamVesselMassKg;
    double candidateUpstreamEnergy = upstreamVesselEnergyJ;
    double elapsed = 0.0;
    int substeps = 0;
    CellState[] states = cellStates(candidateDensity, candidateMomentum, candidateEnergy);
    CellState upstream = upstreamState(candidateUpstreamMass, candidateUpstreamEnergy, states[0]);
    Flux outlet = boundaryFlux(states[states.length - 1], getTime());
    while (elapsed < dt) {
      if (Thread.currentThread().isInterrupted()) {
        throw new IllegalStateException("REAL_GAS_PIPE_DECOMPRESSION_INTERRUPTED");
      }
      if (++substeps > MAX_SUBSTEPS) {
        throw new IllegalStateException("REAL_GAS_PIPE_DECOMPRESSION_SUBSTEP_LIMIT");
      }
      double step = Math.min(dt - elapsed, stableStep(states, upstream, candidateUpstreamMass));
      step = Math.min(step, releaseOpeningProfile.getMaximumSubstepSeconds(getTime() + elapsed));
      if (!(step > 0.0) || elapsed + step <= elapsed) {
        throw new IllegalStateException("REAL_GAS_PIPE_DECOMPRESSION_TIMESTEP_UNREPRESENTABLE");
      }
      Step next = advance(candidateDensity, candidateMomentum, candidateEnergy, candidateWallTemperature,
          candidateOuterWallTemperature, candidateRadialWallTemperature, candidateInsulationTemperature, states,
          upstream, candidateUpstreamMass, candidateUpstreamEnergy, step, getTime() + elapsed + 0.5 * step);
      candidateDensity = next.density;
      candidateMomentum = next.momentum;
      candidateEnergy = next.energy;
      candidateWallTemperature = next.wallTemperatureK;
      candidateOuterWallTemperature = next.outerWallTemperatureK;
      candidateRadialWallTemperature = next.radialWallTemperatureK;
      candidateInsulationTemperature = next.insulationTemperatureK;
      candidateUpstreamMass = next.upstreamMass;
      candidateUpstreamEnergy = next.upstreamEnergy;
      candidateReleasedMass += next.outlet.mass * areaM2 * step;
      candidateReleasedEnergy += next.outlet.energy * areaM2 * step;
      candidateHeatTransfer += next.heatTransferJ;
      candidateGasWallHeatTransfer += next.gasWallHeatTransferJ;
      outlet = next.outlet;
      states = next.states;
      upstream = next.upstream;
      elapsed += step;
    }
    if (!releaseOpeningProfile.isInstantaneous()) {
      outlet = boundaryFlux(states[states.length - 1], getTime() + dt);
    }
    close(totalMass(candidateDensity) + candidateUpstreamMass + candidateReleasedMass, initialMassKg, initialMassKg,
        "REAL_GAS_PIPE_TOTAL_MASS_CLOSURE_FAILED");
    close(
        totalEnergy(candidateEnergy) + wallEnergy(candidateWallTemperature, candidateOuterWallTemperature,
            candidateRadialWallTemperature, candidateInsulationTemperature) + candidateUpstreamEnergy
            + candidateReleasedEnergy,
        initialEnergyJ + candidateHeatTransfer, initialEnergyJ + candidateHeatTransfer,
        "REAL_GAS_PIPE_TOTAL_ENERGY_CLOSURE_FAILED");
    ReleaseFlowResult candidateResult = result(states, upstream, outlet.mass);
    density = candidateDensity;
    momentum = candidateMomentum;
    energy = candidateEnergy;
    wallTemperatureK = candidateWallTemperature;
    outerWallTemperatureK = candidateOuterWallTemperature;
    radialWallTemperatureK = candidateRadialWallTemperature;
    insulationTemperatureK = candidateInsulationTemperature;
    upstreamVesselMassKg = candidateUpstreamMass;
    upstreamVesselEnergyJ = candidateUpstreamEnergy;
    releasedMassKg = candidateReleasedMass;
    releasedEnergyJ = candidateReleasedEnergy;
    cumulativeHeatTransferJ = candidateHeatTransfer;
    cumulativeGasWallHeatTransferJ = candidateGasWallHeatTransfer;
    lastMassFlowKgS = outlet.mass * areaM2;
    lastEnergyFlowW = outlet.energy * areaM2;
    lastHeatTransferRateW = substeps == 0 ? 0.0 : nextHeatTransferRate(states);
    lastGasWallHeatTransferRateW = substeps == 0 ? 0.0 : nextGasWallHeatTransferRate(states, wallTemperatureK);
    lastSubsteps = substeps;
    lastTransientId = id;
    lastTransientDurationS = dt;
    profiles = new CellProfiles(states);
    currentResult = candidateResult;
    setTime(getTime() + dt);
    setCalculationIdentifier(id);
  }

  private Step advance(double[] rho, double[] mom, double[] totalEnergy, double[] wallTemperatures,
      double[] outerWallTemperatures, double[] radialWallTemperatures, double[] insulationTemperatures,
      CellState[] states, CellState upstream, double upstreamMass, double upstreamEnergy, double dt,
      double boundaryTimeS) {
    int cells = rho.length;
    Flux[] faces = new Flux[cells + 1];
    faces[0] = hasUpstreamVessel() ? flux(upstream, states[0]) : flux(states[0].reflected(), states[0]);
    for (int face = 1; face < cells; face++) {
      faces[face] = flux(states[face - 1], states[face]);
    }
    faces[cells] = boundaryFlux(states[cells - 1], boundaryTimeS);
    double scale = dt / (lengthM / cells);
    double[] nextRho = new double[cells];
    double[] nextMom = new double[cells];
    double[] nextEnergy = new double[cells];
    double[] nextWallTemperature = wallTemperatures.clone();
    double[] nextOuterWallTemperature = outerWallTemperatures.clone();
    double[] nextRadialWallTemperature = radialWallTemperatures.clone();
    double[] nextInsulationTemperature = insulationTemperatures.clone();
    double environmentHeatTransferRate = 0.0;
    double gasWallHeatTransferRate = 0.0;
    for (int cell = 0; cell < cells; cell++) {
      nextRho[cell] = rho[cell] - scale * (faces[cell + 1].mass - faces[cell].mass);
      nextMom[cell] = mom[cell] - scale * (faces[cell + 1].momentum - faces[cell].momentum);
      nextEnergy[cell] = totalEnergy[cell] - scale * (faces[cell + 1].energy - faces[cell].energy);
      double gasHeatRate = gasHeatTransferRate(states[cell], wallTemperatures, cell);
      double environmentHeatRate = environmentHeatTransferRate(states[cell], wallTemperatures, outerWallTemperatures,
          insulationTemperatures, cell);
      nextEnergy[cell] += dt * gasHeatRate / cellVolumeM3;
      if (hasMultiNodeRadialWallConduction()) {
        double wallOuterHeatRate = environmentHeatRate;
        if (hasCapacitiveInsulationState()) {
          wallOuterHeatRate = wallThermalBoundary.insulationInterfaceConductancesWPerM2K[0] * cellExternalAreaM2
              * (insulationTemperature(insulationTemperatures, cell, 0) - outerWallTemperatures[cell]);
        }
        for (int radialNode = 0; radialNode < wallRadialNodes; radialNode++) {
          int index = wallTemperatureIndex(cell, radialNode);
          double nodeTemperature = radialWallTemperatures[index];
          double innerHeatRate = radialNode == 0 ? -gasHeatRate
              : wallThermalBoundary.wallInterfaceConductancesWPerM2K[radialNode - 1] * cellExternalAreaM2
                  * (wallTemperature(radialWallTemperatures, cell, radialNode - 1) - nodeTemperature);
          double outerHeatRate = radialNode == wallRadialNodes - 1 ? wallOuterHeatRate
              : wallThermalBoundary.wallInterfaceConductancesWPerM2K[radialNode] * cellExternalAreaM2
                  * (wallTemperature(radialWallTemperatures, cell, radialNode + 1) - nodeTemperature);
          nextRadialWallTemperature[index] += dt * (innerHeatRate + outerHeatRate)
              / (wallThermalBoundary.wallNodeArealHeatCapacitiesJPerM2K[radialNode] * cellExternalAreaM2);
          ReleaseFlowRequest.positive(nextRadialWallTemperature[index], "pipe radial wall temperature");
        }
        nextWallTemperature[cell] = wallTemperature(nextRadialWallTemperature, cell, 0);
        nextOuterWallTemperature[cell] = wallTemperature(nextRadialWallTemperature, cell, wallRadialNodes - 1);
        if (hasCapacitiveInsulationState()) {
          advanceInsulation(nextInsulationTemperature, insulationTemperatures, cell, outerWallTemperatures[cell],
              environmentHeatRate, dt);
        }
      } else if (hasRadialWallConduction()) {
        double radialHeatRate = radialWallConductanceWPerM2K * cellExternalAreaM2
            * (outerWallTemperatures[cell] - wallTemperatures[cell]);
        double outerBoundaryHeatRate = environmentHeatRate;
        if (hasCapacitiveInsulationState()) {
          double innerNodeTemperature = insulationTemperature(insulationTemperatures, cell, 0);
          outerBoundaryHeatRate = wallThermalBoundary.insulationInterfaceConductancesWPerM2K[0] * cellExternalAreaM2
              * (innerNodeTemperature - outerWallTemperatures[cell]);
          for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
            int index = insulationTemperatureIndex(cell, radialNode);
            double nodeTemperature = insulationTemperatures[index];
            double innerTemperature = radialNode == 0 ? outerWallTemperatures[cell]
                : insulationTemperature(insulationTemperatures, cell, radialNode - 1);
            double innerHeatRate = wallThermalBoundary.insulationInterfaceConductancesWPerM2K[radialNode]
                * cellExternalAreaM2 * (innerTemperature - nodeTemperature);
            double outerHeatRate = radialNode == insulationRadialNodes - 1 ? environmentHeatRate
                : wallThermalBoundary.insulationInterfaceConductancesWPerM2K[radialNode + 1] * cellExternalAreaM2
                    * (insulationTemperature(insulationTemperatures, cell, radialNode + 1) - nodeTemperature);
            nextInsulationTemperature[index] += dt * (innerHeatRate + outerHeatRate)
                / (wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K[radialNode] * cellExternalAreaM2);
            ReleaseFlowRequest.positive(nextInsulationTemperature[index], "pipe insulation temperature");
          }
        }
        nextWallTemperature[cell] += dt * (radialHeatRate - gasHeatRate)
            / (wallArealHeatCapacityJPerM2K * cellExternalAreaM2);
        nextOuterWallTemperature[cell] += dt * (outerBoundaryHeatRate - radialHeatRate)
            / (outerWallArealHeatCapacityJPerM2K * cellExternalAreaM2);
        ReleaseFlowRequest.positive(nextWallTemperature[cell], "pipe inner wall temperature");
        ReleaseFlowRequest.positive(nextOuterWallTemperature[cell], "pipe outer wall temperature");
      } else if (hasCapacitiveWall()) {
        nextWallTemperature[cell] += dt * (environmentHeatRate - gasHeatRate)
            / (wallArealHeatCapacityJPerM2K * cellExternalAreaM2);
        ReleaseFlowRequest.positive(nextWallTemperature[cell], "pipe wall temperature");
      }
      environmentHeatTransferRate += environmentHeatRate;
      gasWallHeatTransferRate += gasHeatRate;
      double velocity = nextMom[cell] / nextRho[cell];
      nextMom[cell] -= dt * darcyFrictionFactor * nextRho[cell] * velocity * Math.abs(velocity) / (2.0 * diameterM);
    }
    CellState[] nextStates = cellStates(nextRho, nextMom, nextEnergy, states);
    double nextUpstreamMass = upstreamMass;
    double nextUpstreamEnergy = upstreamEnergy;
    CellState nextUpstream = nextStates[0];
    if (hasUpstreamVessel()) {
      nextUpstreamMass -= faces[0].mass * areaM2 * dt;
      nextUpstreamEnergy -= faces[0].energy * areaM2 * dt;
      nextUpstream = upstreamState(nextUpstreamMass, nextUpstreamEnergy, nextStates[0]);
    }
    return new Step(nextRho, nextMom, nextEnergy, nextWallTemperature, nextOuterWallTemperature,
        nextRadialWallTemperature, nextInsulationTemperature, nextStates, nextUpstream, nextUpstreamMass,
        nextUpstreamEnergy, faces[cells], environmentHeatTransferRate * dt, gasWallHeatTransferRate * dt);
  }

  /** Advances all insulation nodes from the current steel outer-node temperature. */
  private void advanceInsulation(double[] nextTemperatures, double[] temperatures, int cell,
      double outerWallTemperature, double environmentHeatRate, double dt) {
    for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
      int index = insulationTemperatureIndex(cell, radialNode);
      double nodeTemperature = temperatures[index];
      double innerTemperature = radialNode == 0 ? outerWallTemperature
          : insulationTemperature(temperatures, cell, radialNode - 1);
      double innerHeatRate = wallThermalBoundary.insulationInterfaceConductancesWPerM2K[radialNode] * cellExternalAreaM2
          * (innerTemperature - nodeTemperature);
      double outerHeatRate = radialNode == insulationRadialNodes - 1 ? environmentHeatRate
          : wallThermalBoundary.insulationInterfaceConductancesWPerM2K[radialNode + 1] * cellExternalAreaM2
              * (insulationTemperature(temperatures, cell, radialNode + 1) - nodeTemperature);
      nextTemperatures[index] += dt * (innerHeatRate + outerHeatRate)
          / (wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K[radialNode] * cellExternalAreaM2);
      ReleaseFlowRequest.positive(nextTemperatures[index], "pipe insulation temperature");
    }
  }

  private double stableStep(CellState[] states, CellState upstream, double upstreamMass) {
    double maximumSignal = 0.0;
    for (CellState state : states) {
      maximumSignal = Math.max(maximumSignal, Math.abs(state.velocity) + state.soundSpeed);
    }
    if (hasUpstreamVessel()) {
      maximumSignal = Math.max(maximumSignal, upstream.soundSpeed);
    }
    double step = cfl * lengthM / states.length / ReleaseFlowRequest.positive(maximumSignal, "maximum signal speed");
    if (hasUpstreamVessel()) {
      Flux inlet = flux(upstream, states[0]);
      if (inlet.mass > 0.0) {
        step = Math.min(step, 0.2 * upstreamMass / (inlet.mass * areaM2));
      }
    }
    if (hasDistributedHeatTransfer()) {
      for (int cell = 0; cell < states.length; cell++) {
        double gasCapacityJPerK = states[cell].density * cellVolumeM3
            * ReleaseFlowRequest.positive(states[cell].fluid.getCv("J/kgK"), "EOS constant-volume heat capacity");
        double gasFilmCoefficient = gasHeatTransferCoefficientWPerM2K(states[cell]);
        step = Math.min(step, 0.1 * gasCapacityJPerK / (gasFilmCoefficient * cellExternalAreaM2));
        if (hasCapacitiveWall()) {
          if (hasMultiNodeRadialWallConduction()) {
            double environmentCoefficient = hasCapacitiveInsulationState()
                ? wallThermalBoundary.insulationInterfaceConductancesWPerM2K[0]
                : wallThermalBoundary.environmentCoefficientWPerM2K(outerWallTemperatureK[cell]);
            for (int radialNode = 0; radialNode < wallRadialNodes; radialNode++) {
              double nodeCapacityJPerK = wallThermalBoundary.wallNodeArealHeatCapacitiesJPerM2K[radialNode]
                  * cellExternalAreaM2;
              double innerConductance = radialNode == 0 ? gasFilmCoefficient
                  : wallThermalBoundary.wallInterfaceConductancesWPerM2K[radialNode - 1];
              double outerConductance = radialNode == wallRadialNodes - 1 ? environmentCoefficient
                  : wallThermalBoundary.wallInterfaceConductancesWPerM2K[radialNode];
              step = Math.min(step,
                  0.1 * nodeCapacityJPerK / ((innerConductance + outerConductance) * cellExternalAreaM2));
            }
          } else {
            double wallCapacityJPerK = wallArealHeatCapacityJPerM2K * cellExternalAreaM2;
            double innerNodeConductance = gasFilmCoefficient
                + (hasRadialWallConduction() ? radialWallConductanceWPerM2K : wallToEnvironmentCoefficientWPerM2K);
            step = Math.min(step, 0.1 * wallCapacityJPerK / (innerNodeConductance * cellExternalAreaM2));
          }
          if (hasRadialWallConduction() && !hasMultiNodeRadialWallConduction()) {
            double outerWallCapacityJPerK = outerWallArealHeatCapacityJPerM2K * cellExternalAreaM2;
            double environmentCoefficient = hasCapacitiveInsulationState()
                ? wallThermalBoundary.insulationInterfaceConductancesWPerM2K[0]
                : wallThermalBoundary.environmentCoefficientWPerM2K(outerWallTemperatureK[cell]);
            step = Math.min(step, 0.1 * outerWallCapacityJPerK
                / ((radialWallConductanceWPerM2K + environmentCoefficient) * cellExternalAreaM2));
          }
          if (hasCapacitiveInsulationState()) {
            for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
              double insulationCapacityJPerK = wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K[radialNode]
                  * cellExternalAreaM2;
              double nodeConductance = wallThermalBoundary.insulationInterfaceConductancesWPerM2K[radialNode]
                  + wallThermalBoundary.insulationInterfaceConductancesWPerM2K[radialNode + 1];
              step = Math.min(step, 0.1 * insulationCapacityJPerK / (nodeConductance * cellExternalAreaM2));
            }
          }
        }
      }
    }
    return step;
  }

  private double gasHeatTransferRate(CellState state, double[] wallTemperatures, int cell) {
    if (!hasDistributedHeatTransfer()) {
      return 0.0;
    }
    double boundaryTemperatureK = hasCapacitiveWall() ? wallTemperatures[cell] : externalTemperatureK;
    return gasHeatTransferCoefficientWPerM2K(state) * cellExternalAreaM2 * (boundaryTemperatureK - state.temperatureK);
  }

  private double gasHeatTransferCoefficientWPerM2K(CellState state) {
    if (!wallThermalBoundary.usesPredictiveGasFilm()) {
      return heatTransferCoefficientWPerM2K;
    }
    return state.internalConvection.getHeatTransferCoefficientWPerM2K() * diameterM
        / wallThermalBoundary.heatTransferAreaDiameterM(diameterM);
  }

  private double environmentHeatTransferRate(CellState state, double[] wallTemperatures, double[] outerWallTemperatures,
      double[] insulationTemperatures, int cell) {
    if (!hasDistributedHeatTransfer()) {
      return 0.0;
    }
    if (!hasCapacitiveWall()) {
      return gasHeatTransferRate(state, wallTemperatures, cell);
    }
    double boundaryTemperatureK = hasRadialWallConduction() ? outerWallTemperatures[cell] : wallTemperatures[cell];
    double insulationTemperature = hasCapacitiveInsulationState()
        ? insulationTemperature(insulationTemperatures, cell, insulationRadialNodes - 1)
        : 0.0;
    return wallThermalBoundary.environmentHeatFluxWPerM2(boundaryTemperatureK, insulationTemperature)
        * cellExternalAreaM2;
  }

  private double nextHeatTransferRate(CellState[] states) {
    double sum = 0.0;
    for (int cell = 0; cell < states.length; cell++) {
      if (hasCapacitiveWall()) {
        double boundaryTemperatureK = hasRadialWallConduction() ? outerWallTemperatureK[cell] : wallTemperatureK[cell];
        double insulationTemperature = hasCapacitiveInsulationState()
            ? insulationTemperature(insulationTemperatureK, cell, insulationRadialNodes - 1)
            : 0.0;
        sum += wallThermalBoundary.environmentHeatFluxWPerM2(boundaryTemperatureK, insulationTemperature)
            * cellExternalAreaM2;
      } else {
        sum += gasHeatTransferRate(states[cell], wallTemperatureK, cell);
      }
    }
    return sum;
  }

  private double nextGasWallHeatTransferRate(CellState[] states, double[] wallTemperatures) {
    double sum = 0.0;
    for (int cell = 0; cell < states.length; cell++) {
      sum += gasHeatTransferRate(states[cell], wallTemperatures, cell);
    }
    return sum;
  }

  private boolean hasDistributedHeatTransfer() {
    return wallThermalBoundary.usesPredictiveGasFilm() || heatTransferCoefficientWPerM2K > 0.0;
  }

  private boolean hasCapacitiveWall() {
    return wallArealHeatCapacityJPerM2K > 0.0;
  }

  private boolean hasRadialWallConduction() {
    return outerWallArealHeatCapacityJPerM2K > 0.0;
  }

  /** @return true when the steel wall uses more than two conservative radial nodes */
  private boolean hasMultiNodeRadialWallConduction() {
    return wallRadialNodes > 2;
  }

  /** Returns one flattened radial steel-wall temperature index. */
  private int wallTemperatureIndex(int cell, int radialNode) {
    return cell * wallRadialNodes + radialNode;
  }

  /** Returns one flattened radial steel-wall temperature. */
  private double wallTemperature(double[] temperaturesK, int cell, int radialNode) {
    return temperaturesK[wallTemperatureIndex(cell, radialNode)];
  }

  /** @return true when each axial cell retains finite-capacitance insulation states */
  private boolean hasCapacitiveInsulationState() {
    return insulationArealHeatCapacityJPerM2K > 0.0;
  }

  private int insulationTemperatureIndex(int cell, int radialNode) {
    return cell * insulationRadialNodes + radialNode;
  }

  private double insulationTemperature(double[] temperaturesK, int cell, int radialNode) {
    return temperaturesK[insulationTemperatureIndex(cell, radialNode)];
  }

  /**
   * Resolves the current insulation outer-surface temperature for one axial cell.
   *
   * @param cell zero-based axial cell index
   * @return insulation outer-surface temperature in K
   */
  private double currentInsulationSurfaceTemperatureK(int cell) {
    return hasCapacitiveInsulationState()
        ? wallThermalBoundary.capacitiveInsulationSurfaceTemperatureK(
            insulationTemperature(insulationTemperatureK, cell, insulationRadialNodes - 1))
        : wallThermalBoundary.insulationSurfaceTemperatureK(outerWallTemperatureK[cell]);
  }

  private boolean hasUpstreamVessel() {
    return upstreamVesselVolumeM3 > 0.0;
  }

  private CellState upstreamState(double massKg, double energyJ, CellState closedEndState) {
    if (!hasUpstreamVessel()) {
      return closedEndState;
    }
    return vesselState(massKg, energyJ);
  }

  private CellState vesselState(double massKg, double energyJ) {
    if (!Double.isFinite(massKg) || massKg <= 0.0 || !Double.isFinite(energyJ)) {
      throw new IllegalStateException("REAL_GAS_UPSTREAM_VESSEL_NONPHYSICAL_STATE");
    }
    return cellState(massKg / upstreamVesselVolumeM3, 0.0, energyJ / upstreamVesselVolumeM3);
  }

  private Flux boundaryFlux(CellState inside, double timeS) {
    double openingFraction = releaseOpeningProfile.getOpeningFraction(timeS);
    if (!releaseEnabled || openingFraction == 0.0 || inside.pressurePa <= backPressurePa * (1.0 + 1.0e-10)) {
      return flux(inside, inside.reflected());
    }
    SystemInterface receiverFluid = compositionReference.clone();
    receiverFluid.setTemperature(inside.temperatureK);
    receiverFluid.setPressure(backPressurePa, "Pa");
    new ThermodynamicOperations(receiverFluid).TPflash();
    receiverFluid.init(3);
    requireGasOnly(receiverFluid);
    double receiverDensity = density(receiverFluid);
    double receiverEnergy = receiverDensity * finite(receiverFluid.getInternalEnergy("J/kg"), "receiver energy");
    CellState receiver = cellState(receiverDensity, 0.0, receiverEnergy);
    Flux candidate = flux(inside, receiver);
    if (candidate.mass <= 0.0 || !Double.isFinite(candidate.energy)) {
      return new Flux(0.0, inside.pressurePa, 0.0);
    }
    double effectiveCoefficient = dischargeCoefficient * openingFraction;
    return new Flux(candidate.mass * effectiveCoefficient, candidate.momentum * effectiveCoefficient,
        candidate.energy * effectiveCoefficient);
  }

  private static Flux flux(CellState left, CellState right) {
    double waveSpeed = Math.max(Math.abs(left.velocity) + left.soundSpeed, Math.abs(right.velocity) + right.soundSpeed);
    double leftEnergyFlux = (left.energy + left.pressurePa) * left.velocity;
    double rightEnergyFlux = (right.energy + right.pressurePa) * right.velocity;
    return new Flux(0.5 * (left.momentum + right.momentum - waveSpeed * (right.density - left.density)),
        0.5 * (left.momentum * left.velocity + left.pressurePa + right.momentum * right.velocity + right.pressurePa
            - waveSpeed * (right.momentum - left.momentum)),
        0.5 * (leftEnergyFlux + rightEnergyFlux - waveSpeed * (right.energy - left.energy)));
  }

  private CellState[] cellStates(double[] rho, double[] mom, double[] totalEnergy) {
    return cellStates(rho, mom, totalEnergy, null);
  }

  private CellState[] cellStates(double[] rho, double[] mom, double[] totalEnergy, CellState[] previous) {
    CellState[] states = new CellState[rho.length];
    for (int cell = 0; cell < states.length; cell++) {
      // Composition, EOS and film law are fixed for this pipe. Reuse only identical conservative inputs.
      if (previous != null && previous[cell].matches(rho[cell], mom[cell], totalEnergy[cell])) {
        states[cell] = previous[cell];
      } else if (cell > 0 && states[cell - 1].matches(rho[cell], mom[cell], totalEnergy[cell])) {
        states[cell] = states[cell - 1];
      } else {
        states[cell] = cellState(rho[cell], mom[cell], totalEnergy[cell]);
      }
    }
    return states;
  }

  private CellProfiles currentProfiles() {
    if (profiles == null) {
      profiles = new CellProfiles(cellStates(density, momentum, energy));
    }
    return profiles;
  }

  private CellState cellState(double rho, double mom, double totalEnergy) {
    if (!Double.isFinite(rho) || rho <= 0.0 || !Double.isFinite(mom) || !Double.isFinite(totalEnergy)) {
      throw new IllegalStateException("REAL_GAS_PIPE_NONPHYSICAL_CONSERVATIVE_STATE");
    }
    double velocity = mom / rho;
    double internalEnergyDensity = totalEnergy - 0.5 * mom * velocity;
    if (!Double.isFinite(internalEnergyDensity)) {
      throw new IllegalStateException("REAL_GAS_PIPE_NONFINITE_INTERNAL_ENERGY");
    }
    SystemInterface fluid = compositionReference.clone();
    fluid.setTotalNumberOfMoles(rho / fluid.getMolarMass());
    new ThermodynamicOperations(fluid).VUflash(1.0, internalEnergyDensity, "m3", "J");
    fluid.init(3);
    requireGasOnly(fluid);
    double recoveredDensity = density(fluid);
    if (Math.abs(recoveredDensity - rho) > DENSITY_TOLERANCE * Math.max(1.0, rho)) {
      throw new IllegalStateException("REAL_GAS_PIPE_VU_DENSITY_CLOSURE_FAILED");
    }
    double pressurePa = ReleaseFlowRequest.positive(fluid.getPressure("Pa"), "EOS pressure");
    double temperatureK = ReleaseFlowRequest.positive(fluid.getTemperature(), "EOS temperature");
    double soundSpeed = ReleaseFlowRequest.positive(fluid.getPhase(0).getSoundSpeed(), "EOS sound speed");
    PipeInternalConvection.Result internalConvection = null;
    if (wallThermalBoundary.usesPredictiveGasFilm()) {
      fluid.initProperties();
      internalConvection = PipeInternalConvection.smoothCircularTube(rho, velocity, diameterM,
          fluid.getPhase(0).getViscosity("kg/msec"), fluid.getPhase(0).getThermalConductivity("W/mK"),
          fluid.getPhase(0).getCp("J/kgK"));
    }
    return new CellState(rho, mom, totalEnergy, velocity, pressurePa, temperatureK, soundSpeed, fluid,
        internalConvection);
  }

  private ReleaseFlowResult result(CellState[] states, CellState upstream, double outletMassFlux) {
    for (int cell = 0; cell < states.length; cell++) {
      ReleaseSolidRiskAssessment assessment = ReleaseSolidRiskAssessment.assess(states[cell].fluid);
      if (assessment.getStatus() == ReleaseSolidRiskAssessment.Status.UNRESOLVED) {
        throw new IllegalStateException(
            "SOLID_RISK_ASSESSMENT_FAILED in pipe cell " + cell + ": " + assessment.getMessage());
      }
      if (!assessment.isClear()) {
        throw new UnsupportedOperationException(
            assessment.getStatus().name() + " in pipe cell " + cell + ": " + assessment.getMessage());
      }
    }
    if (hasUpstreamVessel()) {
      ReleaseSolidRiskAssessment vesselAssessment = ReleaseSolidRiskAssessment.assess(upstream.fluid);
      if (vesselAssessment.getStatus() == ReleaseSolidRiskAssessment.Status.UNRESOLVED) {
        throw new IllegalStateException(
            "SOLID_RISK_ASSESSMENT_FAILED in upstream vessel: " + vesselAssessment.getMessage());
      }
      if (!vesselAssessment.isClear()) {
        throw new UnsupportedOperationException(
            vesselAssessment.getStatus().name() + " in upstream vessel: " + vesselAssessment.getMessage());
      }
    }
    CellState inlet = hasUpstreamVessel() ? upstream : states[0];
    CellState exit = states[states.length - 1];
    double positiveFlux = releaseEnabled ? Math.max(0.0, outletMassFlux) : 0.0;
    double boundaryVelocity = positiveFlux / exit.density;
    Map<Station, ReleaseState> stations = new EnumMap<Station, ReleaseState>(Station.class);
    stations.put(Station.UPSTREAM_STAGNATION, ReleaseState.fromFluid(inlet.fluid, inlet.velocity));
    ReleaseState opening = ReleaseState.fromFluid(exit.fluid, boundaryVelocity);
    stations.put(Station.THROAT_CRITICAL, opening);
    stations.put(Station.ORIFICE_EXIT, opening);
    List<Diagnostic> diagnostics = new ArrayList<Diagnostic>();
    String thermalBoundary = wallThermalBoundary.usesPredictiveAmbientMixedConvection()
        ? "distributed material-derived cylindrical wall with conservative radial nodes, predictive smooth-pipe internal convection and fixed-property assisting/transverse ambient mixed convection"
        : wallThermalBoundary.usesPredictiveAmbientNaturalConvection()
            ? "distributed material-derived cylindrical wall with conservative radial nodes, predictive smooth-pipe internal convection and fixed-property ambient natural convection"
            : wallThermalBoundary.usesPredictiveAmbientCrossflow()
                ? "distributed material-derived cylindrical wall with conservative radial nodes, predictive smooth-pipe internal convection and fixed-property ambient forced crossflow"
                : wallThermalBoundary.usesPredictiveGasFilm()
                    ? "distributed material-derived cylindrical wall with conservative radial nodes and predictive smooth-pipe internal convection"
                    : hasRadialWallConduction()
                        ? "distributed material-derived cylindrical wall with conservative inner/outer radial nodes"
                        : wallThermalBoundary.hasMaterialGeometry()
                            ? "distributed material-derived cylindrical lumped wall within a fail-closed Biot limit"
                            : hasCapacitiveWall()
                                ? "distributed finite-capacitance wall with prescribed gas-side and environment-side coefficients"
                                : hasDistributedHeatTransfer()
                                    ? "distributed constant-U heat exchange to a fixed external temperature"
                                    : "adiabatic pipe wall";
    if (wallThermalBoundary.usesDiffuseGrayRadiation()) {
      thermalBoundary += " plus additive diffuse-gray radiation to large isothermal surroundings";
    }
    if (wallThermalBoundary.usesCylindricalInsulation()) {
      thermalBoundary += wallThermalBoundary.usesCapacitiveCylindricalInsulation()
          ? insulationRadialNodes == 1
              ? " through one finite-capacitance constant-property cylindrical insulation control volume"
              : " through " + insulationRadialNodes
                  + " finite-capacitance constant-property cylindrical insulation control volumes"
          : " through a massless constant-property cylindrical insulation resistance";
    }
    diagnostics.add(new Diagnostic("REAL_GAS_TRANSIENT_PIPE_ASSUMPTIONS",
        hasUpstreamVessel()
            ? "One-dimensional rigid equilibrium gas; " + thermalBoundary
                + "; lumped rigid adiabatic upstream vessel and constant-pressure receiver"
            : "One-dimensional rigid equilibrium gas; " + thermalBoundary
                + "; closed upstream end and constant-pressure receiver"));
    diagnostics.add(new Diagnostic("EOS_FINITE_VOLUME_LINE_PACKING", "EOS=" + compositionReference.getModelName()
        + ", cells=" + states.length + ", CFL=" + cfl + ", Darcy friction=" + darcyFrictionFactor));
    if (wallThermalBoundary.usesPredictiveGasFilm()) {
      double minReynolds = Double.POSITIVE_INFINITY;
      double maxReynolds = 0.0;
      double minPrandtl = Double.POSITIVE_INFINITY;
      double maxPrandtl = 0.0;
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (CellState state : states) {
        PipeInternalConvection.Result convection = state.internalConvection;
        minReynolds = Math.min(minReynolds, convection.getReynoldsNumber());
        maxReynolds = Math.max(maxReynolds, convection.getReynoldsNumber());
        minPrandtl = Math.min(minPrandtl, convection.getPrandtlNumber());
        maxPrandtl = Math.max(maxPrandtl, convection.getPrandtlNumber());
        minCoefficient = Math.min(minCoefficient, convection.getHeatTransferCoefficientWPerM2K());
        maxCoefficient = Math.max(maxCoefficient, convection.getHeatTransferCoefficientWPerM2K());
      }
      diagnostics.add(new Diagnostic("PREDICTIVE_INTERNAL_GAS_FILM",
          "Smooth circular tube; fully developed laminar/transition/Gnielinski; Re=" + minReynolds + "--" + maxReynolds
              + ", Pr=" + minPrandtl + "--" + maxPrandtl + ", inner-area h=" + minCoefficient + "--" + maxCoefficient
              + " W/(m2 K)"));
    }
    if (wallThermalBoundary.usesPredictiveAmbientCrossflow()) {
      PipeExternalConvection.Result convection = wallThermalBoundary.externalCrossflowConvection;
      diagnostics.add(new Diagnostic("PREDICTIVE_AMBIENT_CROSSFLOW_FILM",
          (wallThermalBoundary.usesCylindricalInsulation() ? "Insulation outer surface" : "Bare circular cylinder")
              + "; fixed-property Churchill--Bernstein forced crossflow; Re=" + convection.getReynoldsNumber() + ", Pr="
              + convection.getPrandtlNumber() + ", outer-area h=" + convection.getHeatTransferCoefficientWPerM2K()
              + " W/(m2 K) at declared property temperature " + convection.getPropertyEvaluationTemperatureK() + " K"));
    }
    if (wallThermalBoundary.usesPredictiveAmbientNaturalConvection()) {
      double minRayleigh = Double.POSITIVE_INFINITY;
      double maxRayleigh = 0.0;
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
        HorizontalCylinderNaturalConvection.Result convection = wallThermalBoundary.ambientNaturalConvection
            .evaluate(surfaceTemperatureK, externalTemperatureK);
        minRayleigh = Math.min(minRayleigh, convection.getRayleighNumber());
        maxRayleigh = Math.max(maxRayleigh, convection.getRayleighNumber());
        minCoefficient = Math.min(minCoefficient, convection.getHeatTransferCoefficientWPerM2K());
        maxCoefficient = Math.max(maxCoefficient, convection.getHeatTransferCoefficientWPerM2K());
      }
      diagnostics.add(new Diagnostic("PREDICTIVE_AMBIENT_NATURAL_CONVECTION_FILM",
          (wallThermalBoundary.usesCylindricalInsulation() ? "Horizontal insulation outer surface"
              : "Bare horizontal cylinder") + "; fixed-property Churchill--Chu natural convection; Ra_D=" + minRayleigh
              + "--" + maxRayleigh + ", Pr=" + wallThermalBoundary.ambientNaturalConvection.getPrandtlNumber()
              + ", outer-area h=" + minCoefficient + "--" + maxCoefficient
              + " W/(m2 K) at declared property temperature "
              + wallThermalBoundary.ambientNaturalConvection.getPropertyEvaluationTemperatureK() + " K"));
    }
    if (wallThermalBoundary.usesPredictiveAmbientMixedConvection()) {
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
        double coefficient = wallThermalBoundary.convectiveEnvironmentCoefficientWPerM2K(surfaceTemperatureK);
        minCoefficient = Math.min(minCoefficient, coefficient);
        maxCoefficient = Math.max(maxCoefficient, coefficient);
      }
      diagnostics.add(new Diagnostic("PREDICTIVE_AMBIENT_MIXED_CONVECTION_FILM",
          (wallThermalBoundary.usesCylindricalInsulation()
              ? "Horizontal insulation outer surface"
              : "Bare horizontal cylinder")
              + "; assisting/transverse Churchill--Usagi cube sum of Churchill--Bernstein forced and Churchill--Chu natural convection; outer-area h="
              + minCoefficient + "--" + maxCoefficient + " W/(m2 K)"));
    }
    if (wallThermalBoundary.usesDiffuseGrayRadiation()) {
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      double minHeatFlux = Double.POSITIVE_INFINITY;
      double maxHeatFlux = Double.NEGATIVE_INFINITY;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
        double coefficient = wallThermalBoundary.radiationCoefficientWPerM2K(surfaceTemperatureK);
        double heatFlux = wallThermalBoundary.radiationHeatFluxWPerM2(surfaceTemperatureK);
        minCoefficient = Math.min(minCoefficient, coefficient);
        maxCoefficient = Math.max(maxCoefficient, coefficient);
        minHeatFlux = Math.min(minHeatFlux, heatFlux);
        maxHeatFlux = Math.max(maxHeatFlux, heatFlux);
      }
      diagnostics.add(new Diagnostic("DIFFUSE_GRAY_AMBIENT_RADIATION",
          "Large isothermal surroundings; scalar view factor=" + wallThermalBoundary.diffuseGrayViewFactor
              + ", emissivity=" + wallThermalBoundary.diffuseGraySurfaceEmissivity + ", T_surroundings="
              + wallThermalBoundary.radiationSurroundingsTemperatureK + " K, outer-area h_rad=" + minCoefficient + "--"
              + maxCoefficient + " W/(m2 K), q_rad=" + minHeatFlux + "--" + maxHeatFlux + " W/m2"));
    }
    if (wallThermalBoundary.usesCylindricalInsulation()) {
      double minSurfaceTemperature = Double.POSITIVE_INFINITY;
      double maxSurfaceTemperature = 0.0;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperature = currentInsulationSurfaceTemperatureK(cell);
        minSurfaceTemperature = Math.min(minSurfaceTemperature, surfaceTemperature);
        maxSurfaceTemperature = Math.max(maxSurfaceTemperature, surfaceTemperature);
      }
      diagnostics.add(new Diagnostic("CYLINDRICAL_INSULATION_SENSITIVITY",
          (wallThermalBoundary.usesCapacitiveCylindricalInsulation()
              ? "One finite-capacitance constant-property cylindrical control volume"
              : "Massless constant-property cylindrical layer") + "; thickness="
              + wallThermalBoundary.insulationThicknessM + " m, conductivity="
              + wallThermalBoundary.insulationConductivityWPerMK + " W/(m K), insulation-surface temperature="
              + minSurfaceTemperature + "--" + maxSurfaceTemperature + " K, steel-to-insulation contact resistance="
              + wallThermalBoundary.insulationContactResistanceM2KPerW
              + " m2 K/W; prescribed sensitivity, no predictive contact, moisture, aging, property variation or "
              + "jacketing"));
    }
    if (!releaseOpeningProfile.isInstantaneous()) {
      diagnostics.add(new Diagnostic("PRESCRIBED_FINITE_OPENING",
          "Opening=" + releaseOpeningProfile.getProfileCode() + ", delay=" + releaseOpeningProfile.getDelaySeconds()
              + " s, duration=" + releaseOpeningProfile.getDurationSeconds()
              + " s; prescribed sensitivity, not fracture or fluid-structure physics"));
    }
    diagnostics.add(
        new Diagnostic("SOLID_RISK_ASSESSED", "Mixture-specific equilibrium-solid and hydrate checks passed for all "
            + states.length + " cells" + (hasUpstreamVessel() ? " and the upstream vessel" : "")));
    diagnostics.add(new Diagnostic("TRANSIENT_MODEL_UNQUALIFIED",
        "Conservation, dilute-limit and refinement evidence do not establish facility qualification"));
    return ReleaseFlowResult.success(releaseModel, positiveFlux * areaM2, boundaryVelocity >= exit.soundSpeed * 0.999,
        stations, diagnostics, exit.soundSpeed, false);
  }

  private static void requireGasOnly(SystemInterface fluid) {
    if (fluid.isChemicalSystem() || fluid.isForcePhaseTypes() || fluid.doSolidPhaseCheck() || fluid.getHydrateCheck()) {
      throw new UnsupportedOperationException("Reactions, forced phases, solids and hydrates are excluded");
    }
    if (fluid.getNumberOfPhases() != 1 || fluid.getPhase(0).getType() != PhaseType.GAS) {
      throw new UnsupportedOperationException("Real-gas decompression requires one equilibrium gas phase");
    }
  }

  private static double density(SystemInterface fluid) {
    return ReleaseFlowRequest.positive(fluid.getMass("kg") / fluid.getVolume("m3"), "EOS density");
  }

  private static double[] componentMassFractions(SystemInterface fluid) {
    double totalMass = ReleaseFlowRequest.positive(fluid.getMass("kg"), "composition mass");
    double[] fractions = new double[fluid.getNumberOfComponents()];
    double sum = 0.0;
    for (int component = 0; component < fractions.length; component++) {
      fractions[component] = fluid.getComponent(component).getNumberOfmoles()
          * fluid.getComponent(component).getMolarMass() / totalMass;
      sum += fractions[component];
    }
    if (Math.abs(sum - 1.0) > 1.0e-8) {
      throw new IllegalStateException("REAL_GAS_PIPE_COMPOSITION_MASS_FRACTIONS_DO_NOT_CLOSE");
    }
    return fractions;
  }

  private double totalMass(double[] rho) {
    double sum = 0.0;
    for (double value : rho) {
      sum += value * cellVolumeM3;
    }
    return sum;
  }

  private double totalEnergy(double[] values) {
    double sum = 0.0;
    for (double value : values) {
      sum += value * cellVolumeM3;
    }
    return sum;
  }

  private double wallEnergy(double[] temperaturesK, double[] outerTemperaturesK, double[] radialTemperaturesK,
      double[] insulationTemperaturesK) {
    if (!hasCapacitiveWall()) {
      return 0.0;
    }
    double sum = 0.0;
    for (int cell = 0; cell < temperaturesK.length; cell++) {
      if (hasMultiNodeRadialWallConduction()) {
        for (int radialNode = 0; radialNode < wallRadialNodes; radialNode++) {
          sum += wallThermalBoundary.wallNodeArealHeatCapacitiesJPerM2K[radialNode] * cellExternalAreaM2
              * wallTemperature(radialTemperaturesK, cell, radialNode);
        }
      } else {
        sum += wallArealHeatCapacityJPerM2K * cellExternalAreaM2 * temperaturesK[cell];
      }
      if (hasRadialWallConduction() && !hasMultiNodeRadialWallConduction()) {
        sum += outerWallArealHeatCapacityJPerM2K * cellExternalAreaM2 * outerTemperaturesK[cell];
      }
      if (hasCapacitiveInsulationState()) {
        for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
          sum += wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K[radialNode] * cellExternalAreaM2
              * insulationTemperature(insulationTemperaturesK, cell, radialNode);
        }
      }
    }
    return sum;
  }

  /**
   * Returns stored energy in the finite-capacitance insulation state.
   *
   * @return insulation sensible-energy reference in J, or zero for no/massless insulation
   */
  private double insulationStoredEnergyJ() {
    if (!hasCapacitiveInsulationState()) {
      return 0.0;
    }
    double sum = 0.0;
    for (int cell = 0; cell < density.length; cell++) {
      for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
        sum += wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K[radialNode] * cellExternalAreaM2
            * insulationTemperature(insulationTemperatureK, cell, radialNode);
      }
    }
    return sum;
  }

  private double meanInsulationTemperatureK() {
    if (!hasCapacitiveInsulationState()) {
      return 0.0;
    }
    double weightedTemperature = 0.0;
    double totalCapacity = 0.0;
    for (int cell = 0; cell < density.length; cell++) {
      for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
        double capacity = wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K[radialNode];
        weightedTemperature += capacity * insulationTemperature(insulationTemperatureK, cell, radialNode);
        totalCapacity += capacity;
      }
    }
    return weightedTemperature / ReleaseFlowRequest.positive(totalCapacity, "insulation heat capacity");
  }

  private double meanWallTemperatureK() {
    if (!hasCapacitiveWall()) {
      return 0.0;
    }
    if (!hasRadialWallConduction()) {
      return mean(wallTemperatureK);
    }
    if (hasMultiNodeRadialWallConduction()) {
      double weightedTemperature = 0.0;
      double totalCapacity = 0.0;
      for (int cell = 0; cell < density.length; cell++) {
        for (int radialNode = 0; radialNode < wallRadialNodes; radialNode++) {
          double capacity = wallThermalBoundary.wallNodeArealHeatCapacitiesJPerM2K[radialNode];
          weightedTemperature += capacity * wallTemperature(radialWallTemperatureK, cell, radialNode);
          totalCapacity += capacity;
        }
      }
      return weightedTemperature / ReleaseFlowRequest.positive(totalCapacity, "wall heat capacity");
    }
    return (wallArealHeatCapacityJPerM2K * mean(wallTemperatureK)
        + outerWallArealHeatCapacityJPerM2K * mean(outerWallTemperatureK))
        / (wallArealHeatCapacityJPerM2K + outerWallArealHeatCapacityJPerM2K);
  }

  private static double finite(double value, String name) {
    if (!Double.isFinite(value)) {
      throw new IllegalStateException(name + " must be finite");
    }
    return value;
  }

  private static double mean(double[] values) {
    double sum = 0.0;
    for (double value : values) {
      sum += value;
    }
    return values.length == 0 ? 0.0 : sum / values.length;
  }

  /** Returns a deterministic comma-separated SI array for provenance. */
  private static String joined(double[] values) {
    StringBuilder result = new StringBuilder();
    for (int index = 0; index < values.length; index++) {
      if (index > 0) {
        result.append(',');
      }
      result.append(Double.toString(values[index]));
    }
    return result.toString();
  }

  private static void close(double actual, double expected, double scale, String code) {
    if (!Double.isFinite(actual) || Math.abs(actual - expected) > CLOSURE_TOLERANCE * Math.max(1.0, Math.abs(scale))) {
      throw new IllegalStateException(code + ": residual=" + (actual - expected));
    }
  }

  /** @return outlet-adjacent EOS snapshot */
  @Override
  public synchronized SystemInterface getFluid() {
    return cellState(density[density.length - 1], momentum[momentum.length - 1], energy[energy.length - 1]).fluid
        .clone();
  }

  /** @return current immutable release-boundary request */
  @Override
  public synchronized ReleaseFlowRequest getReleaseRequest() {
    return new ReleaseFlowRequest(getFluid(), diameterM, dischargeCoefficient, backPressurePa, lengthM,
        darcyFrictionFactor);
  }

  /** @return transient model identity; direct stateless calculation is unsupported */
  @Override
  public ReleaseFlowModel getReleaseModel() {
    return releaseModel;
  }

  /** @return exact committed end-of-step boundary result */
  @Override
  public synchronized ReleaseFlowResult getReleaseResult() {
    return currentResult;
  }

  /** @return whether the physical downstream boundary is open */
  @Override
  public synchronized boolean isReleaseEnabled() {
    return releaseEnabled;
  }

  /** Opens or closes the physical boundary before the next process calculation. */
  public synchronized void setReleaseEnabled(boolean enabled) {
    releaseEnabled = enabled;
    setCalculationIdentifier(null);
  }

  /**
   * Configures the prescribed rupture-opening history before transient execution starts.
   *
   * <p>
   * The profile scales the declared full-bore discharge coefficient inside every accepted CFL substep. It is a
   * prescribed boundary condition, not a pipe-fracture or fluid-structure model. Configuration is intentionally frozen
   * after inventory time advances or mass is released so a live frame cannot silently change model history.
   * </p>
   *
   * @param profile immutable prescribed opening profile
   * @throws NullPointerException if {@code profile} is null
   * @throws IllegalStateException if transient execution or release has already started
   */
  public synchronized void setReleaseOpeningProfile(ReleaseOpeningProfile profile) {
    Objects.requireNonNull(profile, "profile");
    if (getTime() != 0.0 || releasedMassKg != 0.0) {
      throw new IllegalStateException("Release opening profile must be configured before transient execution");
    }
    ReleaseOpeningProfile previous = releaseOpeningProfile;
    releaseOpeningProfile = profile;
    try {
      CellState[] states = cellStates(density, momentum, energy);
      CellState upstream = upstreamState(upstreamVesselMassKg, upstreamVesselEnergyJ, states[0]);
      Flux outlet = boundaryFlux(states[states.length - 1], 0.0);
      lastMassFlowKgS = outlet.mass * areaM2;
      lastEnergyFlowW = outlet.energy * areaM2;
      currentResult = result(states, upstream, outlet.mass);
      setCalculationIdentifier(null);
    } catch (RuntimeException exception) {
      releaseOpeningProfile = previous;
      throw exception;
    }
  }

  /** @return immutable prescribed rupture-opening profile */
  public synchronized ReleaseOpeningProfile getReleaseOpeningProfile() {
    return releaseOpeningProfile;
  }

  /** @return current prescribed fraction of the declared full-bore area in [0,1] */
  public synchronized double getReleaseOpeningFraction() {
    return releaseOpeningProfile.getOpeningFraction(getTime());
  }

  /** @return stable frame provenance basis */
  @Override
  public String getReleaseBasis() {
    return hasUpstreamVessel() ? "COUPLED_1D_REAL_GAS_VESSEL_PIPE_DECOMPRESSION"
        : "COUPLED_1D_REAL_GAS_PIPE_DECOMPRESSION_LINE_PACKING";
  }

  /** @return immutable SI accounting and discretization provenance */
  @Override
  public synchronized Map<String, String> getReleaseProvenance() {
    Map<String, String> provenance = new LinkedHashMap<String, String>();
    provenance.put("pipeLengthM", Double.toString(lengthM));
    provenance.put("pipeDiameterM", Double.toString(diameterM));
    provenance.put("pipeVolumeM3", Double.toString(areaM2 * lengthM));
    provenance.put("pipeCells", Integer.toString(density.length));
    provenance.put("pipeCfl", Double.toString(cfl));
    provenance.put("pipeDarcyFrictionFactor", Double.toString(darcyFrictionFactor));
    String heatTransferBoundary = wallThermalBoundary.usesPredictiveAmbientMixedConvection()
        ? "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_MIXED_CONVECTION_FILMS"
        : wallThermalBoundary.usesPredictiveAmbientNaturalConvection()
            ? "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_NATURAL_CONVECTION_FILMS"
            : wallThermalBoundary.usesPredictiveAmbientCrossflow()
                ? "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_AND_AMBIENT_CROSSFLOW_FILMS"
                : wallThermalBoundary.usesPredictiveGasFilm()
                    ? "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_PREDICTIVE_INTERNAL_FILM_FIXED_ENVIRONMENT"
                    : hasMultiNodeRadialWallConduction()
                        ? "CYLINDRICAL_" + wallRadialNodes + "_NODE_MATERIAL_WALL_FIXED_ENVIRONMENT"
                        : hasRadialWallConduction() ? "CYLINDRICAL_TWO_NODE_MATERIAL_WALL_FIXED_ENVIRONMENT"
                            : wallThermalBoundary.hasMaterialGeometry()
                                ? "CYLINDRICAL_LUMPED_MATERIAL_WALL_FIXED_ENVIRONMENT"
                                : hasCapacitiveWall() ? "FINITE_CAPACITANCE_WALL_FIXED_ENVIRONMENT"
                                    : hasDistributedHeatTransfer() ? "CONSTANT_U_FIXED_EXTERNAL_TEMPERATURE"
                                        : "ADIABATIC";
    if (wallThermalBoundary.usesDiffuseGrayRadiation()) {
      heatTransferBoundary += "_PLUS_DIFFUSE_GRAY_RADIATION";
    }
    if (wallThermalBoundary.usesCylindricalInsulation()) {
      heatTransferBoundary += wallThermalBoundary.usesCapacitiveCylindricalInsulation()
          ? insulationRadialNodes == 1 ? "_THROUGH_ONE_NODE_CAPACITIVE_CYLINDRICAL_INSULATION"
              : "_THROUGH_" + insulationRadialNodes + "_NODE_CAPACITIVE_CYLINDRICAL_INSULATION"
          : "_THROUGH_MASSLESS_CYLINDRICAL_INSULATION";
    }
    provenance.put("pipeHeatTransferBoundary", heatTransferBoundary);
    if (wallThermalBoundary.usesPredictiveGasFilm()) {
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      double minReynolds = Double.POSITIVE_INFINITY;
      double maxReynolds = 0.0;
      double minPrandtl = Double.POSITIVE_INFINITY;
      double maxPrandtl = 0.0;
      for (PipeInternalConvection.Result convection : currentProfiles().internalConvection) {
        minCoefficient = Math.min(minCoefficient, convection.getHeatTransferCoefficientWPerM2K());
        maxCoefficient = Math.max(maxCoefficient, convection.getHeatTransferCoefficientWPerM2K());
        minReynolds = Math.min(minReynolds, convection.getReynoldsNumber());
        maxReynolds = Math.max(maxReynolds, convection.getReynoldsNumber());
        minPrandtl = Math.min(minPrandtl, convection.getPrandtlNumber());
        maxPrandtl = Math.max(maxPrandtl, convection.getPrandtlNumber());
      }
      provenance.put("pipeHeatTransferCoefficientMode", "PREDICTED_LOCAL_INNER_AREA");
      provenance.put("pipeInternalConvectionCorrelation", "LAMINAR_NU_3_66_TRANSITION_GNIELINSKI_SMOOTH_TUBE_1976");
      provenance.put("pipeInternalFilmCoefficientMinWPerM2K", Double.toString(minCoefficient));
      provenance.put("pipeInternalFilmCoefficientMaxWPerM2K", Double.toString(maxCoefficient));
      provenance.put("pipeInternalFilmReynoldsMin", Double.toString(minReynolds));
      provenance.put("pipeInternalFilmReynoldsMax", Double.toString(maxReynolds));
      provenance.put("pipeInternalFilmPrandtlMin", Double.toString(minPrandtl));
      provenance.put("pipeInternalFilmPrandtlMax", Double.toString(maxPrandtl));
    } else {
      provenance.put("pipeHeatTransferCoefficientWPerM2K", Double.toString(heatTransferCoefficientWPerM2K));
    }
    if (wallThermalBoundary.usesPredictiveAmbientCrossflow()) {
      PipeExternalConvection.Result convection = wallThermalBoundary.externalCrossflowConvection;
      provenance.put("pipeEnvironmentHeatTransferCoefficientMode",
          "PREDICTED_FIXED_PROPERTY_AMBIENT_CROSSFLOW_OUTER_AREA");
      provenance.put("pipeExternalConvectionCorrelation", "CHURCHILL_BERNSTEIN_CIRCULAR_CYLINDER_CROSSFLOW_1977");
      provenance.put("pipeAmbientDensityKgPerM3", Double.toString(convection.getDensityKgPerM3()));
      provenance.put("pipeAmbientCrossflowVelocityMPerS", Double.toString(convection.getVelocityMPerS()));
      provenance.put("pipeAmbientDynamicViscosityPaS", Double.toString(convection.getDynamicViscosityPaS()));
      provenance.put("pipeAmbientThermalConductivityWPerMK",
          Double.toString(convection.getThermalConductivityWPerMK()));
      provenance.put("pipeAmbientHeatCapacityJPerKgK", Double.toString(convection.getHeatCapacityJPerKgK()));
      provenance.put("pipeAmbientPropertyEvaluationTemperatureK",
          Double.toString(convection.getPropertyEvaluationTemperatureK()));
      provenance.put("pipeAmbientCrossflowReynolds", Double.toString(convection.getReynoldsNumber()));
      provenance.put("pipeAmbientCrossflowPrandtl", Double.toString(convection.getPrandtlNumber()));
      provenance.put("pipeAmbientCrossflowNusselt", Double.toString(convection.getNusseltNumber()));
      provenance.put("pipeAmbientCrossflowCoefficientWPerM2K",
          Double.toString(convection.getHeatTransferCoefficientWPerM2K()));
    }
    if (wallThermalBoundary.usesPredictiveAmbientCrossflow()
        || wallThermalBoundary.usesPredictiveAmbientNaturalConvection()) {
      provenance.put("pipeAmbientConvectionSurface",
          wallThermalBoundary.usesCylindricalInsulation() ? "INSULATION_OUTER_SURFACE" : "STEEL_OUTER_SURFACE");
      provenance.put("pipeAmbientConvectionDiameterM",
          Double.toString(wallThermalBoundary.usesCylindricalInsulation() ? wallThermalBoundary.insulationOuterDiameterM
              : wallThermalBoundary.outerDiameterM));
    }
    if (wallThermalBoundary.usesPredictiveAmbientNaturalConvection()) {
      HorizontalCylinderNaturalConvection.Inputs inputs = wallThermalBoundary.ambientNaturalConvection;
      double minRayleigh = Double.POSITIVE_INFINITY;
      double maxRayleigh = 0.0;
      double minNusselt = Double.POSITIVE_INFINITY;
      double maxNusselt = 0.0;
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
        HorizontalCylinderNaturalConvection.Result convection = inputs.evaluate(surfaceTemperatureK,
            externalTemperatureK);
        minRayleigh = Math.min(minRayleigh, convection.getRayleighNumber());
        maxRayleigh = Math.max(maxRayleigh, convection.getRayleighNumber());
        minNusselt = Math.min(minNusselt, convection.getNusseltNumber());
        maxNusselt = Math.max(maxNusselt, convection.getNusseltNumber());
        minCoefficient = Math.min(minCoefficient, convection.getHeatTransferCoefficientWPerM2K());
        maxCoefficient = Math.max(maxCoefficient, convection.getHeatTransferCoefficientWPerM2K());
      }
      provenance.put("pipeEnvironmentHeatTransferCoefficientMode",
          "PREDICTED_LOCAL_FIXED_PROPERTY_AMBIENT_NATURAL_CONVECTION_OUTER_AREA");
      provenance.put("pipeExternalConvectionCorrelation", "CHURCHILL_CHU_HORIZONTAL_CYLINDER_1975");
      provenance.put("pipeAmbientDensityKgPerM3", Double.toString(inputs.getDensityKgPerM3()));
      provenance.put("pipeAmbientDynamicViscosityPaS", Double.toString(inputs.getDynamicViscosityPaS()));
      provenance.put("pipeAmbientThermalConductivityWPerMK", Double.toString(inputs.getThermalConductivityWPerMK()));
      provenance.put("pipeAmbientHeatCapacityJPerKgK", Double.toString(inputs.getHeatCapacityJPerKgK()));
      provenance.put("pipeAmbientThermalExpansionCoefficientPerK",
          Double.toString(inputs.getThermalExpansionCoefficientPerK()));
      provenance.put("pipeAmbientPropertyEvaluationTemperatureK",
          Double.toString(inputs.getPropertyEvaluationTemperatureK()));
      provenance.put("pipeAmbientNaturalConvectionPrandtl", Double.toString(inputs.getPrandtlNumber()));
      provenance.put("pipeAmbientNaturalConvectionRayleighMin", Double.toString(minRayleigh));
      provenance.put("pipeAmbientNaturalConvectionRayleighMax", Double.toString(maxRayleigh));
      provenance.put("pipeAmbientNaturalConvectionNusseltMin", Double.toString(minNusselt));
      provenance.put("pipeAmbientNaturalConvectionNusseltMax", Double.toString(maxNusselt));
      provenance.put("pipeAmbientNaturalConvectionCoefficientMinWPerM2K", Double.toString(minCoefficient));
      provenance.put("pipeAmbientNaturalConvectionCoefficientMaxWPerM2K", Double.toString(maxCoefficient));
    }
    if (wallThermalBoundary.usesPredictiveAmbientMixedConvection()) {
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
        double coefficient = wallThermalBoundary.convectiveEnvironmentCoefficientWPerM2K(surfaceTemperatureK);
        minCoefficient = Math.min(minCoefficient, coefficient);
        maxCoefficient = Math.max(maxCoefficient, coefficient);
      }
      provenance.put("pipeEnvironmentHeatTransferCoefficientMode",
          "PREDICTED_LOCAL_FIXED_PROPERTY_AMBIENT_ASSISTING_OR_TRANSVERSE_MIXED_CONVECTION_OUTER_AREA");
      provenance.put("pipeAmbientMixedConvectionCombination",
          "CHURCHILL_USAGI_POSITIVE_CUBE_SUM_FORCED_AND_NATURAL_1972");
      provenance.put("pipeAmbientMixedConvectionExponent", "3.0");
      provenance.put("pipeAmbientMixedConvectionCoefficientMinWPerM2K", Double.toString(minCoefficient));
      provenance.put("pipeAmbientMixedConvectionCoefficientMaxWPerM2K", Double.toString(maxCoefficient));
    }
    if (wallThermalBoundary.usesDiffuseGrayRadiation()) {
      double minCoefficient = Double.POSITIVE_INFINITY;
      double maxCoefficient = 0.0;
      double minHeatFlux = Double.POSITIVE_INFINITY;
      double maxHeatFlux = Double.NEGATIVE_INFINITY;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
        double coefficient = wallThermalBoundary.radiationCoefficientWPerM2K(surfaceTemperatureK);
        double heatFlux = wallThermalBoundary.radiationHeatFluxWPerM2(surfaceTemperatureK);
        minCoefficient = Math.min(minCoefficient, coefficient);
        maxCoefficient = Math.max(maxCoefficient, coefficient);
        minHeatFlux = Math.min(minHeatFlux, heatFlux);
        maxHeatFlux = Math.max(maxHeatFlux, heatFlux);
      }
      provenance.put("pipeAmbientRadiationModel",
          wallThermalBoundary.diffuseGrayViewFactor == 1.0
              && wallThermalBoundary.radiationSurroundingsTemperatureK == externalTemperatureK
                  ? "DIFFUSE_GRAY_LARGE_ISOTHERMAL_SURROUNDINGS_VIEW_FACTOR_ONE"
                  : "DIFFUSE_GRAY_LARGE_ISOTHERMAL_SURROUNDINGS_SCALAR_VIEW_FACTOR");
      provenance.put("pipeAmbientRadiationSurfaceEmissivity",
          Double.toString(wallThermalBoundary.diffuseGraySurfaceEmissivity));
      provenance.put("pipeAmbientRadiationViewFactor", Double.toString(wallThermalBoundary.diffuseGrayViewFactor));
      provenance.put("pipeAmbientRadiationSurroundingsTemperatureK",
          Double.toString(wallThermalBoundary.radiationSurroundingsTemperatureK));
      provenance.put("pipeAmbientRadiationStefanBoltzmannWPerM2K4", Double.toString(STEFAN_BOLTZMANN_W_PER_M2_K4));
      provenance.put("pipeAmbientRadiationCoefficientMinWPerM2K", Double.toString(minCoefficient));
      provenance.put("pipeAmbientRadiationCoefficientMaxWPerM2K", Double.toString(maxCoefficient));
      provenance.put("pipeAmbientRadiationHeatFluxMinWPerM2", Double.toString(minHeatFlux));
      provenance.put("pipeAmbientRadiationHeatFluxMaxWPerM2", Double.toString(maxHeatFlux));
    }
    provenance.put("pipeExternalAreaM2", Double.toString(cellExternalAreaM2 * density.length));
    if (wallThermalBoundary.usesCylindricalInsulation()) {
      double minSurfaceTemperature = Double.POSITIVE_INFINITY;
      double maxSurfaceTemperature = 0.0;
      for (int cell = 0; cell < outerWallTemperatureK.length; cell++) {
        double surfaceTemperature = currentInsulationSurfaceTemperatureK(cell);
        minSurfaceTemperature = Math.min(minSurfaceTemperature, surfaceTemperature);
        maxSurfaceTemperature = Math.max(maxSurfaceTemperature, surfaceTemperature);
      }
      provenance.put("pipeInsulationModel",
          wallThermalBoundary.usesCapacitiveCylindricalInsulation()
              ? insulationRadialNodes == 1 ? "ONE_NODE_FINITE_CAPACITANCE_CONSTANT_PROPERTY_CYLINDRICAL_INSULATION"
                  : insulationRadialNodes + "_NODE_FINITE_CAPACITANCE_CONSTANT_PROPERTY_CYLINDRICAL_INSULATION"
              : "MASSLESS_CONSTANT_PROPERTY_CYLINDRICAL_RESISTANCE");
      provenance.put("pipeInsulationThicknessM", Double.toString(wallThermalBoundary.insulationThicknessM));
      provenance.put("pipeInsulationConductivityWPerMK",
          Double.toString(wallThermalBoundary.insulationConductivityWPerMK));
      provenance.put("pipeInsulationOuterDiameterM", Double.toString(wallThermalBoundary.insulationOuterDiameterM));
      provenance.put("pipeInsulationConductanceWPerM2K",
          Double.toString(wallThermalBoundary.insulationConductanceWPerM2K));
      provenance.put("pipeInsulationContactResistanceM2KPerW",
          Double.toString(wallThermalBoundary.insulationContactResistanceM2KPerW));
      provenance.put("pipeInsulationOuterAreaM2",
          Double.toString(Math.PI * wallThermalBoundary.insulationOuterDiameterM * lengthM));
      provenance.put("pipeInsulationSurfaceTemperatureMinK", Double.toString(minSurfaceTemperature));
      provenance.put("pipeInsulationSurfaceTemperatureMaxK", Double.toString(maxSurfaceTemperature));
      if (wallThermalBoundary.usesCapacitiveCylindricalInsulation()) {
        provenance.put("pipeInsulationDensityKgPerM3", Double.toString(wallThermalBoundary.insulationDensityKgPerM3));
        provenance.put("pipeInsulationSpecificHeatJPerKgK",
            Double.toString(wallThermalBoundary.insulationSpecificHeatJPerKgK));
        provenance.put("pipeInsulationArealHeatCapacityJPerM2K",
            Double.toString(wallThermalBoundary.insulationArealHeatCapacityJPerM2K));
        provenance.put("pipeInitialInsulationTemperatureK",
            Double.toString(wallThermalBoundary.initialInsulationTemperatureK));
        provenance.put("pipeInsulationInnerConductanceWPerM2K",
            Double.toString(wallThermalBoundary.insulationInnerConductanceWPerM2K));
        provenance.put("pipeInsulationOuterConductanceWPerM2K",
            Double.toString(wallThermalBoundary.insulationOuterConductanceWPerM2K));
        provenance.put("pipeInsulationRadialNodes", Integer.toString(insulationRadialNodes));
        provenance.put("pipeMeanInsulationTemperatureK", Double.toString(meanInsulationTemperatureK()));
        provenance.put("pipeInsulationStoredEnergyJ", Double.toString(insulationStoredEnergyJ()));
      }
    }
    if (hasDistributedHeatTransfer()) {
      provenance.put("pipeExternalTemperatureK", Double.toString(externalTemperatureK));
    }
    if (hasCapacitiveWall()) {
      provenance.put("pipeWallToEnvironmentCoefficientWPerM2K", Double.toString(wallToEnvironmentCoefficientWPerM2K));
      provenance.put("pipeWallArealHeatCapacityJPerM2K", Double.toString(wallArealHeatCapacityJPerM2K));
      provenance.put("pipeInitialWallTemperatureK", Double.toString(initialWallTemperatureK));
      provenance.put("pipeMeanWallTemperatureK", Double.toString(meanWallTemperatureK()));
      provenance.put("pipeWallStoredEnergyJ", Double.toString(
          wallEnergy(wallTemperatureK, outerWallTemperatureK, radialWallTemperatureK, insulationTemperatureK)));
      if (wallThermalBoundary.hasMaterialGeometry()) {
        provenance.put("pipeWallInnerDiameterM", Double.toString(wallThermalBoundary.innerDiameterM));
        provenance.put("pipeWallOuterDiameterM", Double.toString(wallThermalBoundary.outerDiameterM));
        provenance.put("pipeWallThicknessM", Double.toString(wallThermalBoundary.wallThicknessM));
        provenance.put("pipeWallDensityKgPerM3", Double.toString(wallThermalBoundary.wallDensityKgPerM3));
        provenance.put("pipeWallSpecificHeatJPerKgK", Double.toString(wallThermalBoundary.wallSpecificHeatJPerKgK));
        provenance.put("pipeWallConductivityWPerMK", Double.toString(wallThermalBoundary.wallConductivityWPerMK));
        if (wallThermalBoundary.usesPredictiveGasFilm()) {
          provenance.put("pipeWallInnerFilmCoefficientMode", "PREDICTED_LOCAL");
        } else {
          provenance.put("pipeWallInnerFilmCoefficientWPerM2K",
              Double.toString(wallThermalBoundary.innerFilmCoefficientWPerM2K));
        }
        if (wallThermalBoundary.usesPredictiveAmbientMixedConvection()) {
          provenance.put("pipeWallOuterFilmCoefficientMode", "PREDICTED_LOCAL_AMBIENT_MIXED_CONVECTION");
        } else if (wallThermalBoundary.usesPredictiveAmbientNaturalConvection()) {
          provenance.put("pipeWallOuterFilmCoefficientMode", "PREDICTED_LOCAL_AMBIENT_NATURAL_CONVECTION");
        } else if (wallThermalBoundary.usesPredictiveAmbientCrossflow()) {
          provenance.put("pipeWallOuterFilmCoefficientMode", "PREDICTED_AMBIENT_CROSSFLOW");
        }
        provenance.put("pipeWallOuterFilmCoefficientWPerM2K",
            Double.toString(wallThermalBoundary.outerFilmCoefficientWPerM2K));
        if (hasRadialWallConduction()) {
          provenance.put("pipeWallRadialNodes", Integer.toString(wallRadialNodes));
          provenance.put("pipeWallRadialNodeRadiiM", joined(wallThermalBoundary.wallNodeRadiiM));
          provenance.put("pipeWallRadialNodeArealHeatCapacitiesJPerM2K",
              joined(wallThermalBoundary.wallNodeArealHeatCapacitiesJPerM2K));
          provenance.put("pipeWallRadialInterfaceConductancesWPerM2K",
              joined(wallThermalBoundary.wallInterfaceConductancesWPerM2K));
          provenance.put("pipeWallInnerNodeRadiusM", Double.toString(wallThermalBoundary.innerNodeRadiusM));
          provenance.put("pipeWallOuterNodeRadiusM", Double.toString(wallThermalBoundary.outerNodeRadiusM));
          provenance.put("pipeWallSplitRadiusM", Double.toString(wallThermalBoundary.splitRadiusM));
          provenance.put("pipeWallInnerNodeArealHeatCapacityJPerM2K", Double.toString(wallArealHeatCapacityJPerM2K));
          provenance.put("pipeWallOuterNodeArealHeatCapacityJPerM2K",
              Double.toString(outerWallArealHeatCapacityJPerM2K));
          provenance.put("pipeWallRadialConductanceWPerM2K", Double.toString(radialWallConductanceWPerM2K));
          provenance.put("pipeMeanInnerWallTemperatureK", Double.toString(mean(wallTemperatureK)));
          provenance.put("pipeMeanOuterWallTemperatureK", Double.toString(mean(outerWallTemperatureK)));
        } else {
          provenance.put("pipeWallLumpedCharacteristicLengthM",
              Double.toString(wallThermalBoundary.lumpedCharacteristicLengthM));
          provenance.put("pipeWallLumpedBiotNumber", Double.toString(wallThermalBoundary.lumpedBiotNumber));
          provenance.put("pipeWallLumpedBiotLimit", Double.toString(WallThermalBoundary.MAX_LUMPED_BIOT_NUMBER));
        }
      }
    }
    provenance.put("pipeIntegrator",
        wallThermalBoundary.usesPredictiveAmbientCrossflow()
            ? hasUpstreamVessel() ? "EOS_VU_LUMPED_VESSEL_PIPE_LLF_RADIAL_WALL_PREDICTIVE_FILMS_V1"
                : "EOS_VU_FINITE_VOLUME_LLF_RADIAL_WALL_PREDICTIVE_FILMS_V1"
            : wallThermalBoundary.usesPredictiveGasFilm()
                ? hasUpstreamVessel() ? "EOS_VU_LUMPED_VESSEL_PIPE_LLF_RADIAL_WALL_PREDICTIVE_FILM_V1"
                    : "EOS_VU_FINITE_VOLUME_LLF_RADIAL_WALL_PREDICTIVE_FILM_V1"
                : hasRadialWallConduction()
                    ? hasUpstreamVessel() ? "EOS_VU_LUMPED_VESSEL_FINITE_VOLUME_PIPE_LLF_RADIAL_WALL_V1"
                        : "EOS_VU_FINITE_VOLUME_LLF_RADIAL_WALL_V1"
                    : hasUpstreamVessel() ? "EOS_VU_LUMPED_VESSEL_FINITE_VOLUME_PIPE_LLF_V1"
                        : "EOS_VU_FINITE_VOLUME_LOCAL_LAX_FRIEDRICHS_V1");
    provenance.put("pipeThermodynamicModel", compositionReference.getModelName());
    provenance.put("inventoryTimeS", Double.toString(getTime()));
    provenance.put("releaseOpeningProfile", releaseOpeningProfile.getProfileCode());
    provenance.put("releaseOpeningDelayS", Double.toString(releaseOpeningProfile.getDelaySeconds()));
    provenance.put("releaseOpeningDurationS", Double.toString(releaseOpeningProfile.getDurationSeconds()));
    provenance.put("releaseOpeningFraction", Double.toString(releaseOpeningProfile.getOpeningFraction(getTime())));
    provenance.put("releaseOpeningCoefficientBasis", "MAXIMUM_DISCHARGE_COEFFICIENT_TIMES_PRESCRIBED_FRACTION");
    provenance.put("inventoryVolumeM3", Double.toString(areaM2 * lengthM + upstreamVesselVolumeM3));
    provenance.put("upstreamBoundary", hasUpstreamVessel() ? "RIGID_ADIABATIC_WELL_MIXED_GAS_VESSEL" : "CLOSED_END");
    if (hasUpstreamVessel()) {
      ReleaseState upstream = currentResult.getStations().get(Station.UPSTREAM_STAGNATION);
      provenance.put("upstreamVesselVolumeM3", Double.toString(upstreamVesselVolumeM3));
      provenance.put("upstreamVesselMassKg", Double.toString(upstreamVesselMassKg));
      provenance.put("upstreamVesselInternalEnergyJ", Double.toString(upstreamVesselEnergyJ));
      provenance.put("upstreamVesselPressurePa", Double.toString(upstream.getPressurePa()));
      provenance.put("upstreamVesselTemperatureK", Double.toString(upstream.getTemperatureK()));
    }
    provenance.put("cumulativeReleasedMassKg", Double.toString(releasedMassKg));
    provenance.put("cumulativeReleasedTotalEnergyJ", Double.toString(releasedEnergyJ));
    provenance.put("cumulativePipeHeatTransferJ", Double.toString(cumulativeHeatTransferJ));
    provenance.put("cumulativePipeGasWallHeatTransferJ", Double.toString(cumulativeGasWallHeatTransferJ));
    provenance.put("instantaneousPipeHeatTransferW", Double.toString(lastHeatTransferRateW));
    provenance.put("instantaneousPipeGasWallHeatTransferW", Double.toString(lastGasWallHeatTransferRateW));
    provenance.put("instantaneousMassFlowKgS", Double.toString(lastMassFlowKgS));
    provenance.put("instantaneousTotalEnergyFlowW", Double.toString(lastEnergyFlowW));
    provenance.put("inventoryLastSubsteps", Integer.toString(lastSubsteps));
    provenance.put("rateTimeBasis", "INSTANTANEOUS_AT_FRAME_TIME");
    return Collections.unmodifiableMap(provenance);
  }

  /** @return initial EOS line-pack mass in kg */
  public double getInitialMassKg() {
    return initialMassKg;
  }

  /** @return current finite-volume line-pack mass in kg */
  public synchronized double getRemainingMassKg() {
    return totalMass(density) + upstreamVesselMassKg;
  }

  /** @return current finite-volume pipe line-pack mass in kg, excluding the upstream vessel */
  public synchronized double getRemainingPipeMassKg() {
    return totalMass(density);
  }

  /** @return true when a finite rigid upstream gas vessel is coupled to the first pipe cell */
  public boolean hasFiniteUpstreamVessel() {
    return hasUpstreamVessel();
  }

  /** @return configured upstream vessel volume in m3, or zero for the legacy closed end */
  public double getUpstreamVesselVolumeM3() {
    return upstreamVesselVolumeM3;
  }

  /** @return current upstream vessel mass in kg, or zero for the legacy closed end */
  public synchronized double getUpstreamVesselMassKg() {
    return upstreamVesselMassKg;
  }

  /** @return current upstream vessel internal energy in J, or zero for the legacy closed end */
  public synchronized double getUpstreamVesselEnergyJ() {
    return upstreamVesselEnergyJ;
  }

  /** @return defensive current upstream-vessel EOS snapshot, or null for the legacy closed end */
  public synchronized SystemInterface getUpstreamVesselFluid() {
    if (!hasUpstreamVessel()) {
      return null;
    }
    return vesselState(upstreamVesselMassKg, upstreamVesselEnergyJ).fluid;
  }

  /** @return cumulative discharged mass in kg */
  public synchronized double getReleasedMassKg() {
    return releasedMassKg;
  }

  /** @return initial conservative gas, optional vessel and optional wall total energy in J */
  public double getInitialEnergyJ() {
    return initialEnergyJ;
  }

  /** @return current conservative gas, optional vessel and optional wall total energy in J */
  public synchronized double getRemainingEnergyJ() {
    return totalEnergy(energy)
        + wallEnergy(wallTemperatureK, outerWallTemperatureK, radialWallTemperatureK, insulationTemperatureK)
        + upstreamVesselEnergyJ;
  }

  /** @return current conservative pipe total energy in J, excluding the upstream vessel */
  public synchronized double getRemainingPipeEnergyJ() {
    return totalEnergy(energy);
  }

  /** @return cumulative discharged total energy in J */
  public synchronized double getReleasedEnergyJ() {
    return releasedEnergyJ;
  }

  /** @return true when the pipe has a prescribed distributed wall heat-transfer boundary */
  public boolean hasDistributedWallHeatTransfer() {
    return hasDistributedHeatTransfer();
  }

  /**
   * Returns the prescribed area-basis coefficient.
   *
   * @return prescribed coefficient in W/(m2 K), or zero for adiabatic and predictive-film boundaries
   */
  public double getHeatTransferCoefficientWPerM2K() {
    return heatTransferCoefficientWPerM2K;
  }

  /** @return true when the gas-side coefficient is predicted from local EOS transport properties */
  public boolean hasPredictiveInternalGasFilm() {
    return wallThermalBoundary.usesPredictiveGasFilm();
  }

  /**
   * Returns current local gas-side coefficients on the pipe inner-area basis.
   *
   * @return defensive coefficient profile in W/(m2 K), or an empty array for prescribed boundaries
   */
  public synchronized double[] getInternalGasFilmCoefficientProfileWPerM2K() {
    if (!wallThermalBoundary.usesPredictiveGasFilm()) {
      return new double[0];
    }
    PipeInternalConvection.Result[] film = currentProfiles().internalConvection;
    double[] coefficients = new double[film.length];
    for (int cell = 0; cell < film.length; cell++) {
      coefficients[cell] = film[cell].getHeatTransferCoefficientWPerM2K();
    }
    return coefficients;
  }

  /** @return true when the environment coefficient is predicted from a bounded ambient crossflow correlation */
  public boolean hasPredictiveAmbientCrossflowFilm() {
    return wallThermalBoundary.usesPredictiveAmbientCrossflow();
  }

  /**
   * Returns the predicted fixed-property ambient crossflow coefficient.
   *
   * @return outer-area coefficient in W/(m2 K), or zero for a prescribed environment coefficient
   */
  public double getAmbientCrossflowCoefficientWPerM2K() {
    return wallThermalBoundary.usesPredictiveAmbientCrossflow()
        ? wallThermalBoundary.externalCrossflowConvection.getHeatTransferCoefficientWPerM2K()
        : 0.0;
  }

  /** @return true when the environment coefficient is predicted from bounded ambient natural convection */
  public boolean hasPredictiveAmbientNaturalConvectionFilm() {
    return wallThermalBoundary.usesPredictiveAmbientNaturalConvection();
  }

  /**
   * Returns current local natural-convection coefficients on the pipe outer-area basis.
   *
   * @return defensive coefficient profile in W/(m2 K), or an empty array for other boundaries
   */
  public synchronized double[] getAmbientNaturalConvectionCoefficientProfileWPerM2K() {
    if (!wallThermalBoundary.usesPredictiveAmbientNaturalConvection()) {
      return new double[0];
    }
    double[] coefficients = new double[outerWallTemperatureK.length];
    for (int cell = 0; cell < coefficients.length; cell++) {
      coefficients[cell] = wallThermalBoundary.ambientNaturalConvection
          .evaluate(currentInsulationSurfaceTemperatureK(cell), externalTemperatureK)
          .getHeatTransferCoefficientWPerM2K();
    }
    return coefficients;
  }

  /** @return true when the environment coefficient uses the bounded assisting/transverse mixed-convection envelope */
  public boolean hasPredictiveAmbientMixedConvectionFilm() {
    return wallThermalBoundary.usesPredictiveAmbientMixedConvection();
  }

  /**
   * Returns current local assisting/transverse mixed-convection coefficients on the pipe outer-area basis.
   *
   * @return defensive coefficient profile in W/(m2 K), or an empty array for other boundaries
   */
  public synchronized double[] getAmbientMixedConvectionCoefficientProfileWPerM2K() {
    if (!wallThermalBoundary.usesPredictiveAmbientMixedConvection()) {
      return new double[0];
    }
    double[] coefficients = new double[outerWallTemperatureK.length];
    for (int cell = 0; cell < coefficients.length; cell++) {
      coefficients[cell] = wallThermalBoundary
          .convectiveEnvironmentCoefficientWPerM2K(currentInsulationSurfaceTemperatureK(cell));
    }
    return coefficients;
  }

  /** @return true when additive diffuse-gray exchange with large isothermal surroundings is enabled */
  public boolean hasDiffuseGrayRadiation() {
    return wallThermalBoundary.usesDiffuseGrayRadiation();
  }

  /** @return scalar radiation view factor in (0,1], or zero when radiation is disabled */
  public double getDiffuseGrayRadiationViewFactor() {
    return wallThermalBoundary.diffuseGrayViewFactor;
  }

  /** @return isothermal radiation-surroundings temperature in K, or zero when radiation is disabled */
  public double getDiffuseGrayRadiationSurroundingsTemperatureK() {
    return wallThermalBoundary.radiationSurroundingsTemperatureK;
  }

  /**
   * Returns current local secant-linearized radiation coefficients on the emitting-surface area basis.
   *
   * <p>
   * The emitting surface is the steel outer wall for an uninsulated boundary and the insulation outer surface when
   * cylindrical insulation is enabled.
   *
   * @return defensive coefficient profile in W/(m2 K), or an empty array when radiation is disabled
   */
  public synchronized double[] getDiffuseGrayRadiationCoefficientProfileWPerM2K() {
    if (!wallThermalBoundary.usesDiffuseGrayRadiation()) {
      return new double[0];
    }
    double[] coefficients = new double[outerWallTemperatureK.length];
    for (int cell = 0; cell < coefficients.length; cell++) {
      double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
      coefficients[cell] = wallThermalBoundary.radiationCoefficientWPerM2K(surfaceTemperatureK);
    }
    return coefficients;
  }

  /**
   * Returns current signed diffuse-gray heat fluxes into the emitting surface.
   *
   * <p>
   * The emitting surface is the steel outer wall for an uninsulated boundary and the insulation outer surface when
   * cylindrical insulation is enabled. The conservative wall-energy transaction applies the corresponding cylindrical
   * area ratio separately.
   *
   * @return defensive heat-flux profile in W/m2, or an empty array when radiation is disabled; cooling is negative
   */
  public synchronized double[] getDiffuseGrayRadiationHeatFluxProfileWPerM2() {
    if (!wallThermalBoundary.usesDiffuseGrayRadiation()) {
      return new double[0];
    }
    double[] heatFluxes = new double[outerWallTemperatureK.length];
    for (int cell = 0; cell < heatFluxes.length; cell++) {
      double surfaceTemperatureK = currentInsulationSurfaceTemperatureK(cell);
      heatFluxes[cell] = wallThermalBoundary.radiationHeatFluxWPerM2(surfaceTemperatureK);
    }
    return heatFluxes;
  }

  /** @return true when a massless or finite-capacitance constant-property cylindrical insulation is enabled */
  public boolean hasCylindricalInsulation() {
    return wallThermalBoundary.usesCylindricalInsulation();
  }

  /** @return insulation thickness in m, or zero when insulation is disabled */
  public double getCylindricalInsulationThicknessM() {
    return wallThermalBoundary.insulationThicknessM;
  }

  /** @return insulation conductivity in W/(m K), or zero when insulation is disabled */
  public double getCylindricalInsulationConductivityWPerMK() {
    return wallThermalBoundary.insulationConductivityWPerMK;
  }

  /**
   * Returns the effective steel-to-insulation-outer-surface conductance on the steel outer-area basis.
   *
   * <p>
   * When a contact resistance is configured, this includes that resistance in series with the full cylindrical
   * insulation resistance.
   * </p>
   *
   * @return effective conductance in W/(m2 K), or zero when insulation is disabled
   */
  public double getCylindricalInsulationConductanceWPerM2K() {
    return wallThermalBoundary.insulationConductanceWPerM2K;
  }

  /**
   * Returns the prescribed steel-to-insulation contact resistance on the steel outer-area basis.
   *
   * @return contact resistance in m2 K/W, or zero when absent
   */
  public double getCylindricalInsulationContactResistanceM2KPerW() {
    return wallThermalBoundary.insulationContactResistanceM2KPerW;
  }

  /** @return true when the insulation retains finite-capacitance radial states per axial cell */
  public boolean hasCapacitiveCylindricalInsulation() {
    return hasCapacitiveInsulationState();
  }

  /** @return radial insulation-node count, or zero for no/massless insulation */
  public int getCylindricalInsulationRadialNodeCount() {
    return insulationRadialNodes;
  }

  /**
   * Returns current insulation outer-surface temperatures.
   *
   * @return defensive surface-temperature profile in K, or an empty array when insulation is disabled
   */
  public synchronized double[] getCylindricalInsulationSurfaceTemperatureProfileK() {
    if (!wallThermalBoundary.usesCylindricalInsulation()) {
      return new double[0];
    }
    double[] temperatures = new double[outerWallTemperatureK.length];
    for (int cell = 0; cell < temperatures.length; cell++) {
      temperatures[cell] = currentInsulationSurfaceTemperatureK(cell);
    }
    return temperatures;
  }

  /**
   * Returns current finite-capacitance insulation-node temperatures in cell-major, radial-node-minor order.
   *
   * @return defensive insulation-node profile in K, or an empty array for no/massless insulation
   */
  public synchronized double[] getCylindricalInsulationTemperatureProfileK() {
    return insulationTemperatureK.clone();
  }

  /**
   * Returns the radial insulation temperatures for one axial cell.
   *
   * @param cell zero-based axial-cell index
   * @return defensive radial-node temperature profile from steel to environment in K
   */
  public synchronized double[] getCylindricalInsulationRadialTemperatureProfileK(int cell) {
    if (cell < 0 || cell >= density.length) {
      throw new IllegalArgumentException("Invalid axial cell index");
    }
    double[] temperatures = new double[insulationRadialNodes];
    for (int radialNode = 0; radialNode < insulationRadialNodes; radialNode++) {
      temperatures[radialNode] = insulationTemperature(insulationTemperatureK, cell, radialNode);
    }
    return temperatures;
  }

  /** @return defensive radial insulation-node radii in m */
  public double[] getCylindricalInsulationRadialNodeRadiiM() {
    return wallThermalBoundary.insulationNodeRadiiM.clone();
  }

  /** @return defensive radial-node heat capacities per steel outer area in J/(m2 K) */
  public double[] getCylindricalInsulationRadialNodeArealHeatCapacitiesJPerM2K() {
    return wallThermalBoundary.insulationNodeArealHeatCapacitiesJPerM2K.clone();
  }

  /** @return defensive interface conductances from steel to the outer surface in W/(m2 K) */
  public double[] getCylindricalInsulationRadialInterfaceConductancesWPerM2K() {
    return wallThermalBoundary.insulationInterfaceConductancesWPerM2K.clone();
  }

  /** @return insulation density in kg/m3, or zero for no/massless insulation */
  public double getCylindricalInsulationDensityKgPerM3() {
    return wallThermalBoundary.insulationDensityKgPerM3;
  }

  /** @return insulation specific heat in J/(kg K), or zero for no/massless insulation */
  public double getCylindricalInsulationSpecificHeatJPerKgK() {
    return wallThermalBoundary.insulationSpecificHeatJPerKgK;
  }

  /** @return insulation heat capacity per steel outer area in J/(m2 K), or zero for no/massless insulation */
  public double getCylindricalInsulationArealHeatCapacityJPerM2K() {
    return wallThermalBoundary.insulationArealHeatCapacityJPerM2K;
  }

  /** @return insulation inner-half conductance per steel outer area in W/(m2 K), or zero for no/massless insulation */
  public double getCylindricalInsulationInnerConductanceWPerM2K() {
    return wallThermalBoundary.insulationInnerConductanceWPerM2K;
  }

  /** @return insulation outer-half conductance per steel outer area in W/(m2 K), or zero for no/massless insulation */
  public double getCylindricalInsulationOuterConductanceWPerM2K() {
    return wallThermalBoundary.insulationOuterConductanceWPerM2K;
  }

  /** @return initial insulation-node temperature in K, or zero for no/massless insulation */
  public double getInitialCylindricalInsulationTemperatureK() {
    return wallThermalBoundary.initialInsulationTemperatureK;
  }

  /** @return current insulation stored-energy reference in J, or zero for no/massless insulation */
  public synchronized double getCylindricalInsulationStoredEnergyJ() {
    return insulationStoredEnergyJ();
  }

  /** @return fixed external-boundary temperature in K, or zero for adiabatic */
  public double getExternalTemperatureK() {
    return externalTemperatureK;
  }

  /** @return cumulative heat transferred into the pipe in J; cooling is negative */
  public synchronized double getCumulativeHeatTransferJ() {
    return cumulativeHeatTransferJ;
  }

  /** @return latest distributed heat-transfer rate into the pipe in W; cooling is negative */
  public synchronized double getLastHeatTransferRateW() {
    return lastHeatTransferRateW;
  }

  /** @return true when each finite-volume cell retains an explicit wall-temperature state */
  public boolean hasFiniteWallThermalCapacitance() {
    return hasCapacitiveWall();
  }

  /** @return true when the material wall retains separate inner and outer radial temperature nodes */
  public boolean hasTwoNodeRadialWallConduction() {
    return wallRadialNodes == 2;
  }

  /** @return true when the material wall retains two or more conservative radial temperature nodes */
  public boolean hasRadiallyDiscretizedWallConduction() {
    return wallRadialNodes >= 2;
  }

  /** @return radial steel-wall node count, or zero for no/lumped wall conduction */
  public int getWallRadialNodeCount() {
    return wallRadialNodes;
  }

  /** @return defensive radial steel-wall node radii in m */
  public double[] getWallRadialNodeRadiiM() {
    return wallThermalBoundary.wallNodeRadiiM.clone();
  }

  /** @return defensive radial steel-wall node capacities per outer area in J/(m2 K) */
  public double[] getWallRadialNodeArealHeatCapacitiesJPerM2K() {
    return wallThermalBoundary.wallNodeArealHeatCapacitiesJPerM2K.clone();
  }

  /** @return defensive steel-wall interface conductances per outer area in W/(m2 K) */
  public double[] getWallRadialInterfaceConductancesWPerM2K() {
    return wallThermalBoundary.wallInterfaceConductancesWPerM2K.clone();
  }

  /**
   * Returns all radial steel-wall temperatures in cell-major, radial-node-minor order.
   *
   * @return defensive radial wall-temperature profile in K, or an empty array without radial conduction
   */
  public synchronized double[] getWallRadialTemperatureProfileK() {
    if (!hasRadialWallConduction()) {
      return new double[0];
    }
    if (hasMultiNodeRadialWallConduction()) {
      return radialWallTemperatureK.clone();
    }
    double[] temperatures = new double[density.length * 2];
    for (int cell = 0; cell < density.length; cell++) {
      temperatures[2 * cell] = wallTemperatureK[cell];
      temperatures[2 * cell + 1] = outerWallTemperatureK[cell];
    }
    return temperatures;
  }

  /**
   * Returns the radial steel-wall temperatures for one axial cell.
   *
   * @param cell zero-based axial-cell index
   * @return defensive temperature profile ordered gas side to environment side in K
   */
  public synchronized double[] getWallRadialTemperatureProfileK(int cell) {
    if (cell < 0 || cell >= density.length) {
      throw new IllegalArgumentException("Invalid axial cell index");
    }
    if (!hasRadialWallConduction()) {
      return new double[0];
    }
    if (!hasMultiNodeRadialWallConduction()) {
      return new double[] {wallTemperatureK[cell], outerWallTemperatureK[cell]};
    }
    double[] temperatures = new double[wallRadialNodes];
    for (int radialNode = 0; radialNode < wallRadialNodes; radialNode++) {
      temperatures[radialNode] = wallTemperature(radialWallTemperatureK, cell, radialNode);
    }
    return temperatures;
  }

  /**
   * Returns the lumped or inner radial-node temperatures.
   *
   * @return defensive wall-temperature profile in K, or an empty array for a massless/adiabatic wall
   */
  public synchronized double[] getWallTemperatureProfileK() {
    return wallTemperatureK.clone();
  }

  /**
   * Returns the outer radial-node temperatures.
   *
   * @return defensive outer-node profile in K, or an empty array without two-node radial conduction
   */
  public synchronized double[] getOuterWallTemperatureProfileK() {
    return outerWallTemperatureK.clone();
  }

  /** @return current prescribed wall stored energy in J, or zero without wall capacitance */
  public synchronized double getWallStoredEnergyJ() {
    return wallEnergy(wallTemperatureK, outerWallTemperatureK, radialWallTemperatureK, insulationTemperatureK);
  }

  /** @return cumulative heat transferred from the wall into the gas in J */
  public synchronized double getCumulativeGasWallHeatTransferJ() {
    return cumulativeGasWallHeatTransferJ;
  }

  /** @return latest heat-transfer rate from wall to gas in W */
  public synchronized double getLastGasWallHeatTransferRateW() {
    return lastGasWallHeatTransferRateW;
  }

  /** @return current cell-centre absolute pressures in Pa, ordered closed end to release end */
  public synchronized double[] getPressureProfilePa() {
    return currentProfiles().pressurePa.clone();
  }

  /** @return current cell-centre temperatures in K, ordered closed end to release end */
  public synchronized double[] getTemperatureProfileK() {
    return currentProfiles().temperatureK.clone();
  }

  /** @return fixed overall component mass fractions in input order */
  public double[] getComponentMassFractions() {
    return massFractions.clone();
  }

  /**
   * Immutable prescribed opening history for the release boundary.
   *
   * <p>
   * The profile scales the maximum discharge coefficient and is evaluated at the midpoint of every accepted
   * finite-volume substep. It supplies deterministic finite-opening sensitivity without claiming crack propagation,
   * pipe-wall fracture, fluid-structure coupling or pressure feedback across a two-sided break.
   * </p>
   *
   * @author Even Solbraa
   * @version 1.0
   */
  public static final class ReleaseOpeningProfile implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final int MINIMUM_RAMP_SUBSTEPS = 20;
    private final String profileCode;
    private final double delaySeconds;
    private final double durationSeconds;

    /**
     * Creates a validated immutable profile.
     *
     * @param profileCode stable machine-readable profile code
     * @param delaySeconds time before opening starts in s
     * @param durationSeconds ramp duration in s; zero denotes an instantaneous full opening
     */
    private ReleaseOpeningProfile(String profileCode, double delaySeconds, double durationSeconds) {
      this.profileCode = profileCode;
      this.delaySeconds = delaySeconds;
      this.durationSeconds = durationSeconds;
    }

    /**
     * Creates the backward-compatible fully open boundary.
     *
     * @return instantaneous full-opening profile
     */
    public static ReleaseOpeningProfile instantaneous() {
      return new ReleaseOpeningProfile("INSTANTANEOUS_FULL_OPENING", 0.0, 0.0);
    }

    /**
     * Creates a delayed linear ramp from closed to the declared full-bore area.
     *
     * @param delaySeconds nonnegative time before the opening starts in s
     * @param durationSeconds positive time from zero to full opening in s
     * @return immutable prescribed linear-opening profile
     * @throws IllegalArgumentException for nonfinite or invalid time inputs
     */
    public static ReleaseOpeningProfile linearRamp(double delaySeconds, double durationSeconds) {
      if (!Double.isFinite(delaySeconds) || delaySeconds < 0.0) {
        throw new IllegalArgumentException("Opening delay must be finite and nonnegative");
      }
      ReleaseFlowRequest.positive(durationSeconds, "opening duration");
      return new ReleaseOpeningProfile("DELAYED_LINEAR_AREA_RAMP", delaySeconds, durationSeconds);
    }

    /**
     * Evaluates the prescribed open-area fraction.
     *
     * @param timeSeconds inventory time in s
     * @return fraction of the declared maximum effective area in [0,1]
     * @throws IllegalArgumentException for negative or nonfinite time
     */
    public double getOpeningFraction(double timeSeconds) {
      if (!Double.isFinite(timeSeconds) || timeSeconds < 0.0) {
        throw new IllegalArgumentException("Opening-profile time must be finite and nonnegative");
      }
      if (isInstantaneous()) {
        return 1.0;
      }
      if (timeSeconds <= delaySeconds) {
        return 0.0;
      }
      return Math.min(1.0, (timeSeconds - delaySeconds) / durationSeconds);
    }

    /**
     * Bounds numerical substeps at the delay and through the ramp independently of the caller reporting interval.
     *
     * @param timeSeconds current inventory time in s
     * @return positive maximum substep in s, or positive infinity outside a finite ramp
     */
    private double getMaximumSubstepSeconds(double timeSeconds) {
      if (isInstantaneous() || timeSeconds >= delaySeconds + durationSeconds) {
        return Double.POSITIVE_INFINITY;
      }
      if (timeSeconds < delaySeconds) {
        return delaySeconds - timeSeconds;
      }
      return Math.min(durationSeconds / MINIMUM_RAMP_SUBSTEPS, delaySeconds + durationSeconds - timeSeconds);
    }

    /** @return stable machine-readable profile code */
    public String getProfileCode() {
      return profileCode;
    }

    /** @return nonnegative delay before opening starts in s */
    public double getDelaySeconds() {
      return delaySeconds;
    }

    /** @return ramp duration in s; zero for an instantaneous full opening */
    public double getDurationSeconds() {
      return durationSeconds;
    }

    /** @return true for the backward-compatible immediately open boundary */
    private boolean isInstantaneous() {
      return durationSeconds == 0.0;
    }
  }

  /** Immutable prescribed thermal boundary for the finite-volume pipe wall. */
  public static final class WallThermalBoundary implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final double MAX_LUMPED_BIOT_NUMBER = 0.1;
    private final double gasToWallCoefficientWPerM2K;
    private final double wallToEnvironmentCoefficientWPerM2K;
    private final double wallArealHeatCapacityJPerM2K;
    private final double initialWallTemperatureK;
    private final double externalTemperatureK;
    private final double innerDiameterM;
    private final double outerDiameterM;
    private final double wallThicknessM;
    private final double wallDensityKgPerM3;
    private final double wallSpecificHeatJPerKgK;
    private final double wallConductivityWPerMK;
    private final double innerFilmCoefficientWPerM2K;
    private final double outerFilmCoefficientWPerM2K;
    private final double lumpedCharacteristicLengthM;
    private final double lumpedBiotNumber;
    private final double outerWallArealHeatCapacityJPerM2K;
    private final double radialWallConductanceWPerM2K;
    private final double innerNodeRadiusM;
    private final double outerNodeRadiusM;
    private final double splitRadiusM;
    private int wallRadialNodes;
    private double[] wallNodeRadiiM;
    private double[] wallNodeArealHeatCapacitiesJPerM2K;
    private double[] wallInterfaceConductancesWPerM2K;
    private final PipeExternalConvection.Result externalCrossflowConvection;
    private final HorizontalCylinderNaturalConvection.Inputs ambientNaturalConvection;
    private final double diffuseGraySurfaceEmissivity;
    private final double diffuseGrayViewFactor;
    private final double radiationSurroundingsTemperatureK;
    private final double insulationThicknessM;
    private final double insulationConductivityWPerMK;
    private final double insulationOuterDiameterM;
    private final double insulationConductanceWPerM2K;
    private final double insulationContactResistanceM2KPerW;
    private final double insulationDensityKgPerM3;
    private final double insulationSpecificHeatJPerKgK;
    private final double insulationArealHeatCapacityJPerM2K;
    private final double initialInsulationTemperatureK;
    private final double insulationInnerConductanceWPerM2K;
    private final double insulationOuterConductanceWPerM2K;
    private int insulationRadialNodes;
    private double[] insulationNodeRadiiM;
    private double[] insulationNodeArealHeatCapacitiesJPerM2K;
    private double[] insulationInterfaceConductancesWPerM2K;

    /** Restores the implicit one-node discretization used by pre-1.9.0 serialized boundaries. */
    private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
      input.defaultReadObject();
      restoreLegacyWallDiscretization();
      if (insulationNodeRadiiM != null) {
        return;
      }
      if (insulationArealHeatCapacityJPerM2K > 0.0) {
        double wallOuterRadius = outerDiameterM / 2.0;
        double insulationOuterRadius = insulationOuterDiameterM / 2.0;
        insulationRadialNodes = 1;
        insulationNodeRadiiM = new double[] {
            Math.sqrt(0.5 * (wallOuterRadius * wallOuterRadius + insulationOuterRadius * insulationOuterRadius))};
        insulationNodeArealHeatCapacitiesJPerM2K = new double[] {insulationArealHeatCapacityJPerM2K};
        insulationInterfaceConductancesWPerM2K = new double[] {insulationInnerConductanceWPerM2K,
            insulationOuterConductanceWPerM2K};
      } else {
        insulationRadialNodes = 0;
        insulationNodeRadiiM = new double[0];
        insulationNodeArealHeatCapacitiesJPerM2K = new double[0];
        insulationInterfaceConductancesWPerM2K = new double[0];
      }
    }

    /** Restores the implicit two-node radial steel discretization used by pre-1.10.0 boundaries. */
    private void restoreLegacyWallDiscretization() {
      if (wallNodeRadiiM != null) {
        return;
      }
      if (outerWallArealHeatCapacityJPerM2K > 0.0) {
        wallRadialNodes = 2;
        wallNodeRadiiM = new double[] {innerNodeRadiusM, outerNodeRadiusM};
        wallNodeArealHeatCapacitiesJPerM2K = new double[] {wallArealHeatCapacityJPerM2K,
            outerWallArealHeatCapacityJPerM2K};
        wallInterfaceConductancesWPerM2K = new double[] {radialWallConductanceWPerM2K};
      } else {
        wallRadialNodes = 0;
        wallNodeRadiiM = new double[0];
        wallNodeArealHeatCapacitiesJPerM2K = new double[0];
        wallInterfaceConductancesWPerM2K = new double[0];
      }
    }

    /**
     * Creates a boundary without material-geometry provenance.
     *
     * @param gasToWallCoefficientWPerM2K gas coefficient on the heat-transfer area basis in W/(m2 K)
     * @param wallToEnvironmentCoefficientWPerM2K environment coefficient in W/(m2 K)
     * @param wallArealHeatCapacityJPerM2K wall heat capacity per heat-transfer area in J/(m2 K)
     * @param initialWallTemperatureK initial wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     */
    private WallThermalBoundary(double gasToWallCoefficientWPerM2K, double wallToEnvironmentCoefficientWPerM2K,
        double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK, double externalTemperatureK) {
      this(gasToWallCoefficientWPerM2K, wallToEnvironmentCoefficientWPerM2K, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
          0.0, 0.0, 0.0);
    }

    /**
     * Creates a boundary including optional material-geometry provenance.
     *
     * @param gasToWallCoefficientWPerM2K gas coefficient on the heat-transfer area basis in W/(m2 K)
     * @param wallToEnvironmentCoefficientWPerM2K environment coefficient in W/(m2 K)
     * @param wallArealHeatCapacityJPerM2K wall heat capacity per heat-transfer area in J/(m2 K)
     * @param initialWallTemperatureK initial wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     * @param innerDiameterM pipe internal diameter in m, or zero without material geometry
     * @param outerDiameterM wall outer diameter in m, or zero without material geometry
     * @param wallThicknessM wall thickness in m, or zero without material geometry
     * @param wallDensityKgPerM3 wall density in kg/m3, or zero without material geometry
     * @param wallSpecificHeatJPerKgK wall specific heat in J/(kg K), or zero without material geometry
     * @param wallConductivityWPerMK wall conductivity in W/(m K), or zero without material geometry
     * @param innerFilmCoefficientWPerM2K inner-area film coefficient in W/(m2 K), or zero without material geometry
     * @param outerFilmCoefficientWPerM2K outer-area film coefficient in W/(m2 K), or zero without material geometry
     * @param lumpedCharacteristicLengthM lumped characteristic length in m, or zero without material geometry
     * @param lumpedBiotNumber lumped Biot number, or zero without material geometry
     * @param outerWallArealHeatCapacityJPerM2K outer radial-node heat capacity per outer area in J/(m2 K)
     * @param radialWallConductanceWPerM2K radial conductance between wall nodes on the outer-area basis in W/(m2 K)
     * @param innerNodeRadiusM inner radial-node centroid radius in m
     * @param outerNodeRadiusM outer radial-node centroid radius in m
     * @param splitRadiusM control-volume split radius in m
     */
    private WallThermalBoundary(double gasToWallCoefficientWPerM2K, double wallToEnvironmentCoefficientWPerM2K,
        double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK, double externalTemperatureK,
        double innerDiameterM, double outerDiameterM, double wallThicknessM, double wallDensityKgPerM3,
        double wallSpecificHeatJPerKgK, double wallConductivityWPerMK, double innerFilmCoefficientWPerM2K,
        double outerFilmCoefficientWPerM2K, double lumpedCharacteristicLengthM, double lumpedBiotNumber,
        double outerWallArealHeatCapacityJPerM2K, double radialWallConductanceWPerM2K, double innerNodeRadiusM,
        double outerNodeRadiusM, double splitRadiusM) {
      this(gasToWallCoefficientWPerM2K, wallToEnvironmentCoefficientWPerM2K, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM, wallThicknessM,
          wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK, innerFilmCoefficientWPerM2K,
          outerFilmCoefficientWPerM2K, lumpedCharacteristicLengthM, lumpedBiotNumber, outerWallArealHeatCapacityJPerM2K,
          radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM, splitRadiusM, null, null, 0.0, 0.0, 0.0);
    }

    /**
     * Creates a boundary with optional fixed-property ambient crossflow provenance.
     *
     * @param gasToWallCoefficientWPerM2K gas coefficient on the outer-area basis in W/(m2 K)
     * @param wallToEnvironmentCoefficientWPerM2K environment coefficient in W/(m2 K)
     * @param wallArealHeatCapacityJPerM2K inner-node heat capacity per outer area in J/(m2 K)
     * @param initialWallTemperatureK initial wall temperature in K
     * @param externalTemperatureK fixed ambient temperature in K
     * @param innerDiameterM pipe inner diameter in m
     * @param outerDiameterM pipe outer diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall density in kg/m3
     * @param wallSpecificHeatJPerKgK wall specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall conductivity in W/(m K)
     * @param innerFilmCoefficientWPerM2K inner-area coefficient or NaN for prediction
     * @param outerFilmCoefficientWPerM2K outer-area environment coefficient in W/(m2 K)
     * @param lumpedCharacteristicLengthM lumped characteristic length in m
     * @param lumpedBiotNumber lumped Biot number
     * @param outerWallArealHeatCapacityJPerM2K outer-node heat capacity per outer area in J/(m2 K)
     * @param radialWallConductanceWPerM2K inter-node conductance per outer area in W/(m2 K)
     * @param innerNodeRadiusM inner-node centroid radius in m
     * @param outerNodeRadiusM outer-node centroid radius in m
     * @param splitRadiusM radial control-volume split in m
     * @param externalCrossflowConvection ambient crossflow receipt, or null for another outer film
     * @param ambientNaturalConvection ambient natural-convection property basis, or null for another outer film
     * @param diffuseGraySurfaceEmissivity surface emissivity in (0,1], or zero when radiation is disabled
     * @param diffuseGrayViewFactor scalar view factor in (0,1], or zero when radiation is disabled
     * @param radiationSurroundingsTemperatureK isothermal radiation-surroundings temperature in K, or zero when
     * radiation is disabled
     */
    private WallThermalBoundary(double gasToWallCoefficientWPerM2K, double wallToEnvironmentCoefficientWPerM2K,
        double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK, double externalTemperatureK,
        double innerDiameterM, double outerDiameterM, double wallThicknessM, double wallDensityKgPerM3,
        double wallSpecificHeatJPerKgK, double wallConductivityWPerMK, double innerFilmCoefficientWPerM2K,
        double outerFilmCoefficientWPerM2K, double lumpedCharacteristicLengthM, double lumpedBiotNumber,
        double outerWallArealHeatCapacityJPerM2K, double radialWallConductanceWPerM2K, double innerNodeRadiusM,
        double outerNodeRadiusM, double splitRadiusM, PipeExternalConvection.Result externalCrossflowConvection,
        HorizontalCylinderNaturalConvection.Inputs ambientNaturalConvection, double diffuseGraySurfaceEmissivity,
        double diffuseGrayViewFactor, double radiationSurroundingsTemperatureK) {
      this(gasToWallCoefficientWPerM2K, wallToEnvironmentCoefficientWPerM2K, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM, wallThicknessM,
          wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK, innerFilmCoefficientWPerM2K,
          outerFilmCoefficientWPerM2K, lumpedCharacteristicLengthM, lumpedBiotNumber, outerWallArealHeatCapacityJPerM2K,
          radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM, splitRadiusM, externalCrossflowConvection,
          ambientNaturalConvection, diffuseGraySurfaceEmissivity, diffuseGrayViewFactor,
          radiationSurroundingsTemperatureK, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
    }

    private WallThermalBoundary(double gasToWallCoefficientWPerM2K, double wallToEnvironmentCoefficientWPerM2K,
        double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK, double externalTemperatureK,
        double innerDiameterM, double outerDiameterM, double wallThicknessM, double wallDensityKgPerM3,
        double wallSpecificHeatJPerKgK, double wallConductivityWPerMK, double innerFilmCoefficientWPerM2K,
        double outerFilmCoefficientWPerM2K, double lumpedCharacteristicLengthM, double lumpedBiotNumber,
        double outerWallArealHeatCapacityJPerM2K, double radialWallConductanceWPerM2K, double innerNodeRadiusM,
        double outerNodeRadiusM, double splitRadiusM, PipeExternalConvection.Result externalCrossflowConvection,
        HorizontalCylinderNaturalConvection.Inputs ambientNaturalConvection, double diffuseGraySurfaceEmissivity,
        double diffuseGrayViewFactor, double radiationSurroundingsTemperatureK, double insulationThicknessM,
        double insulationConductivityWPerMK, double insulationOuterDiameterM, double insulationConductanceWPerM2K,
        double insulationDensityKgPerM3, double insulationSpecificHeatJPerKgK,
        double insulationArealHeatCapacityJPerM2K, double initialInsulationTemperatureK,
        double insulationInnerConductanceWPerM2K, double insulationOuterConductanceWPerM2K) {
      this(gasToWallCoefficientWPerM2K, wallToEnvironmentCoefficientWPerM2K, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM, wallThicknessM,
          wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK, innerFilmCoefficientWPerM2K,
          outerFilmCoefficientWPerM2K, lumpedCharacteristicLengthM, lumpedBiotNumber, outerWallArealHeatCapacityJPerM2K,
          radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM, splitRadiusM, externalCrossflowConvection,
          ambientNaturalConvection, diffuseGraySurfaceEmissivity, diffuseGrayViewFactor,
          radiationSurroundingsTemperatureK, insulationThicknessM, insulationConductivityWPerMK,
          insulationOuterDiameterM, insulationConductanceWPerM2K, insulationDensityKgPerM3,
          insulationSpecificHeatJPerKgK, insulationArealHeatCapacityJPerM2K, initialInsulationTemperatureK,
          insulationInnerConductanceWPerM2K, insulationOuterConductanceWPerM2K, null, null, null);
    }

    private WallThermalBoundary(double gasToWallCoefficientWPerM2K, double wallToEnvironmentCoefficientWPerM2K,
        double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK, double externalTemperatureK,
        double innerDiameterM, double outerDiameterM, double wallThicknessM, double wallDensityKgPerM3,
        double wallSpecificHeatJPerKgK, double wallConductivityWPerMK, double innerFilmCoefficientWPerM2K,
        double outerFilmCoefficientWPerM2K, double lumpedCharacteristicLengthM, double lumpedBiotNumber,
        double outerWallArealHeatCapacityJPerM2K, double radialWallConductanceWPerM2K, double innerNodeRadiusM,
        double outerNodeRadiusM, double splitRadiusM, PipeExternalConvection.Result externalCrossflowConvection,
        HorizontalCylinderNaturalConvection.Inputs ambientNaturalConvection, double diffuseGraySurfaceEmissivity,
        double diffuseGrayViewFactor, double radiationSurroundingsTemperatureK, double insulationThicknessM,
        double insulationConductivityWPerMK, double insulationOuterDiameterM, double insulationConductanceWPerM2K,
        double insulationDensityKgPerM3, double insulationSpecificHeatJPerKgK,
        double insulationArealHeatCapacityJPerM2K, double initialInsulationTemperatureK,
        double insulationInnerConductanceWPerM2K, double insulationOuterConductanceWPerM2K,
        double[] insulationNodeRadiiM, double[] insulationNodeArealHeatCapacitiesJPerM2K,
        double[] insulationInterfaceConductancesWPerM2K) {
      this(gasToWallCoefficientWPerM2K, wallToEnvironmentCoefficientWPerM2K, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM, wallThicknessM,
          wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK, innerFilmCoefficientWPerM2K,
          outerFilmCoefficientWPerM2K, lumpedCharacteristicLengthM, lumpedBiotNumber, outerWallArealHeatCapacityJPerM2K,
          radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM, splitRadiusM, externalCrossflowConvection,
          ambientNaturalConvection, diffuseGraySurfaceEmissivity, diffuseGrayViewFactor,
          radiationSurroundingsTemperatureK, null, null, null, insulationThicknessM, insulationConductivityWPerMK,
          insulationOuterDiameterM, insulationConductanceWPerM2K, insulationDensityKgPerM3,
          insulationSpecificHeatJPerKgK, insulationArealHeatCapacityJPerM2K, initialInsulationTemperatureK,
          insulationInnerConductanceWPerM2K, insulationOuterConductanceWPerM2K, insulationNodeRadiiM,
          insulationNodeArealHeatCapacitiesJPerM2K, insulationInterfaceConductancesWPerM2K, 0.0);
    }

    private WallThermalBoundary(double gasToWallCoefficientWPerM2K, double wallToEnvironmentCoefficientWPerM2K,
        double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK, double externalTemperatureK,
        double innerDiameterM, double outerDiameterM, double wallThicknessM, double wallDensityKgPerM3,
        double wallSpecificHeatJPerKgK, double wallConductivityWPerMK, double innerFilmCoefficientWPerM2K,
        double outerFilmCoefficientWPerM2K, double lumpedCharacteristicLengthM, double lumpedBiotNumber,
        double outerWallArealHeatCapacityJPerM2K, double radialWallConductanceWPerM2K, double innerNodeRadiusM,
        double outerNodeRadiusM, double splitRadiusM, PipeExternalConvection.Result externalCrossflowConvection,
        HorizontalCylinderNaturalConvection.Inputs ambientNaturalConvection, double diffuseGraySurfaceEmissivity,
        double diffuseGrayViewFactor, double radiationSurroundingsTemperatureK, double[] wallNodeRadiiM,
        double[] wallNodeArealHeatCapacitiesJPerM2K, double[] wallInterfaceConductancesWPerM2K,
        double insulationThicknessM, double insulationConductivityWPerMK, double insulationOuterDiameterM,
        double insulationConductanceWPerM2K, double insulationDensityKgPerM3, double insulationSpecificHeatJPerKgK,
        double insulationArealHeatCapacityJPerM2K, double initialInsulationTemperatureK,
        double insulationInnerConductanceWPerM2K, double insulationOuterConductanceWPerM2K,
        double[] insulationNodeRadiiM, double[] insulationNodeArealHeatCapacitiesJPerM2K,
        double[] insulationInterfaceConductancesWPerM2K, double insulationContactResistanceM2KPerW) {
      this.gasToWallCoefficientWPerM2K = gasToWallCoefficientWPerM2K;
      this.wallToEnvironmentCoefficientWPerM2K = wallToEnvironmentCoefficientWPerM2K;
      this.wallArealHeatCapacityJPerM2K = wallArealHeatCapacityJPerM2K;
      this.initialWallTemperatureK = initialWallTemperatureK;
      this.externalTemperatureK = externalTemperatureK;
      this.innerDiameterM = innerDiameterM;
      this.outerDiameterM = outerDiameterM;
      this.wallThicknessM = wallThicknessM;
      this.wallDensityKgPerM3 = wallDensityKgPerM3;
      this.wallSpecificHeatJPerKgK = wallSpecificHeatJPerKgK;
      this.wallConductivityWPerMK = wallConductivityWPerMK;
      this.innerFilmCoefficientWPerM2K = innerFilmCoefficientWPerM2K;
      this.outerFilmCoefficientWPerM2K = outerFilmCoefficientWPerM2K;
      this.lumpedCharacteristicLengthM = lumpedCharacteristicLengthM;
      this.lumpedBiotNumber = lumpedBiotNumber;
      this.outerWallArealHeatCapacityJPerM2K = outerWallArealHeatCapacityJPerM2K;
      this.radialWallConductanceWPerM2K = radialWallConductanceWPerM2K;
      this.innerNodeRadiusM = innerNodeRadiusM;
      this.outerNodeRadiusM = outerNodeRadiusM;
      this.splitRadiusM = splitRadiusM;
      if (wallNodeRadiiM == null) {
        restoreLegacyWallDiscretization();
      } else {
        if (wallNodeRadiiM.length < 2 || wallNodeRadiiM.length > 20 || wallNodeArealHeatCapacitiesJPerM2K == null
            || wallNodeArealHeatCapacitiesJPerM2K.length != wallNodeRadiiM.length
            || wallInterfaceConductancesWPerM2K == null
            || wallInterfaceConductancesWPerM2K.length != wallNodeRadiiM.length - 1) {
          throw new IllegalArgumentException("Invalid cylindrical wall radial discretization");
        }
        this.wallRadialNodes = wallNodeRadiiM.length;
        this.wallNodeRadiiM = wallNodeRadiiM.clone();
        this.wallNodeArealHeatCapacitiesJPerM2K = wallNodeArealHeatCapacitiesJPerM2K.clone();
        this.wallInterfaceConductancesWPerM2K = wallInterfaceConductancesWPerM2K.clone();
        for (double value : this.wallNodeRadiiM) {
          ReleaseFlowRequest.positive(value, "wallNodeRadiusM");
        }
        for (double value : this.wallNodeArealHeatCapacitiesJPerM2K) {
          ReleaseFlowRequest.positive(value, "wallNodeArealHeatCapacityJPerM2K");
        }
        for (double value : this.wallInterfaceConductancesWPerM2K) {
          ReleaseFlowRequest.positive(value, "wallInterfaceConductanceWPerM2K");
        }
      }
      this.externalCrossflowConvection = externalCrossflowConvection;
      this.ambientNaturalConvection = ambientNaturalConvection;
      this.diffuseGraySurfaceEmissivity = diffuseGraySurfaceEmissivity;
      this.diffuseGrayViewFactor = diffuseGrayViewFactor;
      this.radiationSurroundingsTemperatureK = radiationSurroundingsTemperatureK;
      this.insulationThicknessM = insulationThicknessM;
      this.insulationConductivityWPerMK = insulationConductivityWPerMK;
      this.insulationOuterDiameterM = insulationOuterDiameterM;
      this.insulationConductanceWPerM2K = insulationConductanceWPerM2K;
      this.insulationContactResistanceM2KPerW = ReleaseFlowRequest.nonnegative(insulationContactResistanceM2KPerW,
          "insulationContactResistanceM2KPerW");
      this.insulationDensityKgPerM3 = insulationDensityKgPerM3;
      this.insulationSpecificHeatJPerKgK = insulationSpecificHeatJPerKgK;
      this.insulationArealHeatCapacityJPerM2K = insulationArealHeatCapacityJPerM2K;
      this.initialInsulationTemperatureK = initialInsulationTemperatureK;
      this.insulationInnerConductanceWPerM2K = insulationInnerConductanceWPerM2K;
      this.insulationOuterConductanceWPerM2K = insulationOuterConductanceWPerM2K;
      if (insulationNodeRadiiM == null) {
        if (insulationArealHeatCapacityJPerM2K > 0.0) {
          double wallOuterRadius = outerDiameterM / 2.0;
          double insulationOuterRadius = insulationOuterDiameterM / 2.0;
          this.insulationRadialNodes = 1;
          this.insulationNodeRadiiM = new double[] {
              Math.sqrt(0.5 * (wallOuterRadius * wallOuterRadius + insulationOuterRadius * insulationOuterRadius))};
          this.insulationNodeArealHeatCapacitiesJPerM2K = new double[] {insulationArealHeatCapacityJPerM2K};
          this.insulationInterfaceConductancesWPerM2K = new double[] {insulationInnerConductanceWPerM2K,
              insulationOuterConductanceWPerM2K};
        } else {
          this.insulationRadialNodes = 0;
          this.insulationNodeRadiiM = new double[0];
          this.insulationNodeArealHeatCapacitiesJPerM2K = new double[0];
          this.insulationInterfaceConductancesWPerM2K = new double[0];
        }
      } else {
        if (insulationNodeRadiiM.length < 1 || insulationNodeRadiiM.length > 20
            || insulationNodeArealHeatCapacitiesJPerM2K == null
            || insulationNodeArealHeatCapacitiesJPerM2K.length != insulationNodeRadiiM.length
            || insulationInterfaceConductancesWPerM2K == null
            || insulationInterfaceConductancesWPerM2K.length != insulationNodeRadiiM.length + 1) {
          throw new IllegalArgumentException("Invalid cylindrical insulation radial discretization");
        }
        this.insulationRadialNodes = insulationNodeRadiiM.length;
        this.insulationNodeRadiiM = insulationNodeRadiiM.clone();
        this.insulationNodeArealHeatCapacitiesJPerM2K = insulationNodeArealHeatCapacitiesJPerM2K.clone();
        this.insulationInterfaceConductancesWPerM2K = insulationInterfaceConductancesWPerM2K.clone();
        for (double value : this.insulationNodeRadiiM) {
          ReleaseFlowRequest.positive(value, "insulationNodeRadiusM");
        }
        for (double value : this.insulationNodeArealHeatCapacitiesJPerM2K) {
          ReleaseFlowRequest.positive(value, "insulationNodeArealHeatCapacityJPerM2K");
        }
        for (double value : this.insulationInterfaceConductancesWPerM2K) {
          ReleaseFlowRequest.positive(value, "insulationInterfaceConductanceWPerM2K");
        }
      }
    }

    /** @return an adiabatic boundary with no wall state */
    public static WallThermalBoundary adiabatic() {
      return new WallThermalBoundary(0.0, 0.0, 0.0, 0.0, 0.0);
    }

    /**
     * Creates a massless constant-U boundary to a fixed external temperature.
     *
     * @param overallCoefficientWPerM2K prescribed overall coefficient in W/(m2 K), or zero for adiabatic
     * @param externalTemperatureK fixed external temperature in K, or zero for adiabatic
     * @return immutable direct boundary
     */
    public static WallThermalBoundary fixedExternalTemperature(double overallCoefficientWPerM2K,
        double externalTemperatureK) {
      ReleaseFlowRequest.nonnegative(overallCoefficientWPerM2K, "overallCoefficientWPerM2K");
      if (overallCoefficientWPerM2K == 0.0 && externalTemperatureK == 0.0) {
        return adiabatic();
      }
      ReleaseFlowRequest.positive(overallCoefficientWPerM2K, "overallCoefficientWPerM2K");
      ReleaseFlowRequest.positive(externalTemperatureK, "externalTemperatureK");
      return new WallThermalBoundary(overallCoefficientWPerM2K, 0.0, 0.0, 0.0, externalTemperatureK);
    }

    /**
     * Creates a finite-capacitance wall coupled separately to gas and a fixed environment.
     *
     * <p>
     * The wall uses one lumped temperature per axial cell and no radial temperature profile. Coefficients, areal heat
     * capacity and temperatures are caller-prescribed SI inputs; this factory does not derive material properties or
     * fire, soil, ambient or seawater correlations.
     * </p>
     *
     * @param gasToWallCoefficientWPerM2K gas-to-wall coefficient in W/(m2 K)
     * @param wallToEnvironmentCoefficientWPerM2K wall-to-environment coefficient in W/(m2 K)
     * @param wallArealHeatCapacityJPerM2K wall heat capacity per pipe external area in J/(m2 K)
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     * @return immutable capacitive boundary
     */
    public static WallThermalBoundary capacitive(double gasToWallCoefficientWPerM2K,
        double wallToEnvironmentCoefficientWPerM2K, double wallArealHeatCapacityJPerM2K, double initialWallTemperatureK,
        double externalTemperatureK) {
      return new WallThermalBoundary(
          ReleaseFlowRequest.positive(gasToWallCoefficientWPerM2K, "gasToWallCoefficientWPerM2K"),
          ReleaseFlowRequest.positive(wallToEnvironmentCoefficientWPerM2K, "wallToEnvironmentCoefficientWPerM2K"),
          ReleaseFlowRequest.positive(wallArealHeatCapacityJPerM2K, "wallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK"),
          ReleaseFlowRequest.positive(externalTemperatureK, "externalTemperatureK"));
    }

    /**
     * Derives a lumped cylindrical wall boundary from explicit geometry and material properties.
     *
     * <p>
     * The heat-transfer area is the cylinder outer area. The supplied inner film coefficient is converted to that area,
     * and the wall heat capacity is derived from the annular material volume. The lumped temperature approximation is
     * accepted only when {@code max(hInner, hOuter) * (outerDiameter - innerDiameter) / (4 * conductivity) < 0.1}. This
     * fail-closed check is an applicability guard, not a radial-conduction solution or material-property database.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param innerFilmCoefficientWPerM2K gas-side film coefficient on inner area in W/(m2 K)
     * @param outerFilmCoefficientWPerM2K environment-side film coefficient on outer area in W/(m2 K)
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     * @return immutable material-derived lumped wall boundary
     */
    public static WallThermalBoundary cylindricalLumpedWall(double innerDiameterM, double wallThicknessM,
        double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double innerFilmCoefficientWPerM2K, double outerFilmCoefficientWPerM2K, double initialWallTemperatureK,
        double externalTemperatureK) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double innerFilm = ReleaseFlowRequest.positive(innerFilmCoefficientWPerM2K, "innerFilmCoefficientWPerM2K");
      double outerFilm = ReleaseFlowRequest.positive(outerFilmCoefficientWPerM2K, "outerFilmCoefficientWPerM2K");
      double outerDiameter = ReleaseFlowRequest.positive(innerDiameter + 2.0 * thickness, "outerDiameterM");
      double characteristicLength = (outerDiameter - innerDiameter) / 4.0;
      double biotNumber = Math.max(innerFilm, outerFilm) * characteristicLength / conductivity;
      if (!Double.isFinite(biotNumber) || biotNumber >= MAX_LUMPED_BIOT_NUMBER) {
        throw new IllegalArgumentException(
            "Lumped cylindrical wall requires Biot number below 0.1; calculated " + biotNumber);
      }
      double gasCoefficientOnOuterArea = innerFilm * innerDiameter / outerDiameter;
      double arealHeatCapacity = density * specificHeat
          * (outerDiameter * outerDiameter - innerDiameter * innerDiameter) / (4.0 * outerDiameter);
      return new WallThermalBoundary(gasCoefficientOnOuterArea, outerFilm,
          ReleaseFlowRequest.positive(arealHeatCapacity, "wallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK"),
          ReleaseFlowRequest.positive(externalTemperatureK, "externalTemperatureK"), innerDiameter, outerDiameter,
          thickness, density, specificHeat, conductivity, innerFilm, outerFilm, characteristicLength, biotNumber, 0.0,
          0.0, 0.0, 0.0, 0.0);
    }

    /**
     * Derives a conservative two-node radial cylindrical wall from explicit geometry and material properties.
     *
     * <p>
     * The annulus is split into equal-volume inner and outer control volumes. Each node retains its own temperature.
     * The node-to-node conductance uses the exact cylindrical resistance between the two volume-centroid radii. Film
     * coefficients and all wall properties remain caller-supplied SI inputs; this factory neither predicts boundary
     * correlations nor represents more than two radial wall nodes.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param innerFilmCoefficientWPerM2K gas-side film coefficient on inner area in W/(m2 K)
     * @param outerFilmCoefficientWPerM2K environment-side film coefficient on outer area in W/(m2 K)
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     * @return immutable two-node radial material wall boundary
     */
    public static WallThermalBoundary cylindricalTwoNodeWall(double innerDiameterM, double wallThicknessM,
        double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double innerFilmCoefficientWPerM2K, double outerFilmCoefficientWPerM2K, double initialWallTemperatureK,
        double externalTemperatureK) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double innerFilm = ReleaseFlowRequest.positive(innerFilmCoefficientWPerM2K, "innerFilmCoefficientWPerM2K");
      double outerFilm = ReleaseFlowRequest.positive(outerFilmCoefficientWPerM2K, "outerFilmCoefficientWPerM2K");
      double innerRadius = innerDiameter / 2.0;
      double outerRadius = innerRadius + thickness;
      double outerDiameter = 2.0 * outerRadius;
      double splitRadius = Math.sqrt((innerRadius * innerRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeRadius = Math.sqrt((innerRadius * innerRadius + splitRadius * splitRadius) / 2.0);
      double outerNodeRadius = Math.sqrt((splitRadius * splitRadius + outerRadius * outerRadius) / 2.0);
      double gasCoefficientOnOuterArea = innerFilm * innerRadius / outerRadius;
      double innerNodeCapacity = density * specificHeat * (splitRadius * splitRadius - innerRadius * innerRadius)
          / (2.0 * outerRadius);
      double outerNodeCapacity = density * specificHeat * (outerRadius * outerRadius - splitRadius * splitRadius)
          / (2.0 * outerRadius);
      double radialConductance = conductivity / (outerRadius * Math.log(outerNodeRadius / innerNodeRadius));
      return new WallThermalBoundary(gasCoefficientOnOuterArea, outerFilm,
          ReleaseFlowRequest.positive(innerNodeCapacity, "innerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK"),
          ReleaseFlowRequest.positive(externalTemperatureK, "externalTemperatureK"), innerDiameter, outerDiameter,
          thickness, density, specificHeat, conductivity, innerFilm, outerFilm, 0.0, 0.0,
          ReleaseFlowRequest.positive(outerNodeCapacity, "outerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(radialConductance, "radialWallConductanceWPerM2K"), innerNodeRadius,
          outerNodeRadius, splitRadius);
    }

    /**
     * Derives a conservative equal-volume radial cylindrical wall mesh.
     *
     * <p>
     * Each node owns an equal annular material volume and is located at that control volume's area centroid. Interface
     * conductances use the exact logarithmic cylindrical resistance between adjacent centroids on the steel outer-area
     * basis. The first and last nodes exchange heat with the prescribed inner and outer films. Properties are constant
     * caller-supplied SI inputs; contact resistance, property variation and material qualification are excluded.
     * Cylindrical resistance follows F. P. Incropera et al., <i>Fundamentals of Heat and Mass Transfer</i>, 7th ed.,
     * Wiley (2011), ISBN 978-0470501979; the equal-volume finite-volume placement is stated explicitly above.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param innerFilmCoefficientWPerM2K gas-side film coefficient on inner area in W/(m2 K)
     * @param outerFilmCoefficientWPerM2K environment-side film coefficient on outer area in W/(m2 K)
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     * @param radialNodes radial control-volume count from 2 through 20
     * @return immutable multi-node radial material wall boundary
     */
    public static WallThermalBoundary cylindricalRadialWall(double innerDiameterM, double wallThicknessM,
        double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double innerFilmCoefficientWPerM2K, double outerFilmCoefficientWPerM2K, double initialWallTemperatureK,
        double externalTemperatureK, int radialNodes) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double innerFilm = ReleaseFlowRequest.positive(innerFilmCoefficientWPerM2K, "innerFilmCoefficientWPerM2K");
      double outerFilm = ReleaseFlowRequest.positive(outerFilmCoefficientWPerM2K, "outerFilmCoefficientWPerM2K");
      if (radialNodes < 2 || radialNodes > 20) {
        throw new IllegalArgumentException("radialNodes must be between 2 and 20");
      }
      double innerRadius = innerDiameter / 2.0;
      double outerRadius = innerRadius + thickness;
      double outerDiameter = 2.0 * outerRadius;
      double annularArea = outerRadius * outerRadius - innerRadius * innerRadius;
      double[] nodeRadii = new double[radialNodes];
      double[] nodeCapacities = new double[radialNodes];
      double[] interfaceConductances = new double[radialNodes - 1];
      for (int radialNode = 0; radialNode < radialNodes; radialNode++) {
        double innerBoundarySquared = innerRadius * innerRadius + annularArea * radialNode / radialNodes;
        double outerBoundarySquared = innerRadius * innerRadius + annularArea * (radialNode + 1.0) / radialNodes;
        nodeRadii[radialNode] = Math.sqrt(0.5 * (innerBoundarySquared + outerBoundarySquared));
        nodeCapacities[radialNode] = density * specificHeat * (outerBoundarySquared - innerBoundarySquared)
            / (2.0 * outerRadius);
        if (radialNode > 0) {
          interfaceConductances[radialNode - 1] = conductivity
              / (outerRadius * Math.log(nodeRadii[radialNode] / nodeRadii[radialNode - 1]));
        }
      }
      double gasCoefficientOnOuterArea = innerFilm * innerRadius / outerRadius;
      return new WallThermalBoundary(gasCoefficientOnOuterArea, outerFilm, nodeCapacities[0],
          ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK"),
          ReleaseFlowRequest.positive(externalTemperatureK, "externalTemperatureK"), innerDiameter, outerDiameter,
          thickness, density, specificHeat, conductivity, innerFilm, outerFilm, 0.0, 0.0,
          nodeCapacities[radialNodes - 1], interfaceConductances[0], nodeRadii[0], nodeRadii[radialNodes - 1],
          Math.sqrt(innerRadius * innerRadius + annularArea / radialNodes), null, null, 0.0, 0.0, 0.0, nodeRadii,
          nodeCapacities, interfaceConductances, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, null, null, null,
          0.0);
    }

    /**
     * Derives a two-node cylindrical wall with a locally predicted smooth-tube gas film.
     *
     * <p>
     * The gas-side coefficient is recalculated in every finite-volume cell from the recovered EOS density, heat
     * capacity, viscosity and thermal conductivity. Fully developed laminar flow uses Nu=3.66, the 2300--3000
     * transition is blended continuously, and turbulent flow uses the Gnielinski smooth-tube equation up to Re=5e6 and
     * for 0.5&lt;=Pr&lt;=2000. The outer coefficient remains an explicit sensitivity input.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param outerFilmCoefficientWPerM2K prescribed environment-side coefficient in W/(m2 K)
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param externalTemperatureK fixed environment temperature in K
     * @return immutable two-node radial wall with predictive internal convection
     */
    public static WallThermalBoundary cylindricalTwoNodeWallWithPredictiveGasFilm(double innerDiameterM,
        double wallThicknessM, double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double outerFilmCoefficientWPerM2K, double initialWallTemperatureK, double externalTemperatureK) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double outerFilm = ReleaseFlowRequest.positive(outerFilmCoefficientWPerM2K, "outerFilmCoefficientWPerM2K");
      double innerRadius = innerDiameter / 2.0;
      double outerRadius = innerRadius + thickness;
      double outerDiameter = 2.0 * outerRadius;
      double splitRadius = Math.sqrt((innerRadius * innerRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeRadius = Math.sqrt((innerRadius * innerRadius + splitRadius * splitRadius) / 2.0);
      double outerNodeRadius = Math.sqrt((splitRadius * splitRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeCapacity = density * specificHeat * (splitRadius * splitRadius - innerRadius * innerRadius)
          / (2.0 * outerRadius);
      double outerNodeCapacity = density * specificHeat * (outerRadius * outerRadius - splitRadius * splitRadius)
          / (2.0 * outerRadius);
      double radialConductance = conductivity / (outerRadius * Math.log(outerNodeRadius / innerNodeRadius));
      return new WallThermalBoundary(0.0, outerFilm,
          ReleaseFlowRequest.positive(innerNodeCapacity, "innerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK"),
          ReleaseFlowRequest.positive(externalTemperatureK, "externalTemperatureK"), innerDiameter, outerDiameter,
          thickness, density, specificHeat, conductivity, Double.NaN, outerFilm, 0.0, 0.0,
          ReleaseFlowRequest.positive(outerNodeCapacity, "outerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(radialConductance, "radialWallConductanceWPerM2K"), innerNodeRadius,
          outerNodeRadius, splitRadius);
    }

    /**
     * Derives a two-node cylindrical wall with predictive internal gas and ambient crossflow films.
     *
     * <p>
     * The internal coefficient uses the local EOS-backed smooth-tube calculation. The outer coefficient uses the
     * Churchill--Bernstein forced-crossflow correlation for a bare circular cylinder with fixed caller-supplied ambient
     * properties evaluated at a declared temperature. The external correlation requires Re*Pr&gt;=0.2, Re&lt;=1e7 and
     * 0.2&lt;=Pr&lt;=1000 and fails closed outside that range. Natural convection, radiation, insulation, fire, soil,
     * seawater and property variation are not represented.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param ambientDensityKgPerM3 ambient-fluid density in kg/m3
     * @param ambientCrossflowVelocityMPerS ambient speed normal to the pipe axis in m/s
     * @param ambientDynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
     * @param ambientThermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
     * @param ambientHeatCapacityJPerKgK ambient-fluid constant-pressure heat capacity in J/(kg K)
     * @param ambientPropertyEvaluationTemperatureK temperature used for the supplied properties in K
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param ambientTemperatureK fixed ambient bulk temperature in K
     * @return immutable two-node radial wall with predictive internal and ambient crossflow convection
     */
    public static WallThermalBoundary cylindricalTwoNodeWallWithPredictiveGasAndAmbientFilms(double innerDiameterM,
        double wallThicknessM, double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double ambientDensityKgPerM3, double ambientCrossflowVelocityMPerS, double ambientDynamicViscosityPaS,
        double ambientThermalConductivityWPerMK, double ambientHeatCapacityJPerKgK,
        double ambientPropertyEvaluationTemperatureK, double initialWallTemperatureK, double ambientTemperatureK) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double innerRadius = innerDiameter / 2.0;
      double outerRadius = innerRadius + thickness;
      double outerDiameter = 2.0 * outerRadius;
      PipeExternalConvection.Result externalConvection = PipeExternalConvection.churchillBernsteinCrossflow(
          ambientDensityKgPerM3, ambientCrossflowVelocityMPerS, outerDiameter, ambientDynamicViscosityPaS,
          ambientThermalConductivityWPerMK, ambientHeatCapacityJPerKgK, ambientPropertyEvaluationTemperatureK);
      double splitRadius = Math.sqrt((innerRadius * innerRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeRadius = Math.sqrt((innerRadius * innerRadius + splitRadius * splitRadius) / 2.0);
      double outerNodeRadius = Math.sqrt((splitRadius * splitRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeCapacity = density * specificHeat * (splitRadius * splitRadius - innerRadius * innerRadius)
          / (2.0 * outerRadius);
      double outerNodeCapacity = density * specificHeat * (outerRadius * outerRadius - splitRadius * splitRadius)
          / (2.0 * outerRadius);
      double radialConductance = conductivity / (outerRadius * Math.log(outerNodeRadius / innerNodeRadius));
      return new WallThermalBoundary(0.0, externalConvection.getHeatTransferCoefficientWPerM2K(),
          ReleaseFlowRequest.positive(innerNodeCapacity, "innerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK"),
          ReleaseFlowRequest.positive(ambientTemperatureK, "ambientTemperatureK"), innerDiameter, outerDiameter,
          thickness, density, specificHeat, conductivity, Double.NaN,
          externalConvection.getHeatTransferCoefficientWPerM2K(), 0.0, 0.0,
          ReleaseFlowRequest.positive(outerNodeCapacity, "outerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(radialConductance, "radialWallConductanceWPerM2K"), innerNodeRadius,
          outerNodeRadius, splitRadius, externalConvection, null, 0.0, 0.0, 0.0);
    }

    /**
     * Derives a two-node cylindrical wall with predictive internal gas and ambient natural-convection films.
     *
     * <p>
     * The internal coefficient uses the local EOS-backed smooth-tube calculation. The outer coefficient is recomputed
     * for every axial cell from its live outer-wall temperature using the Churchill--Chu horizontal-cylinder
     * correlation and explicit fixed ambient properties. The model requires 0.2&lt;=Pr&lt;=1000 and Ra_D&lt;=1e12 and
     * fails closed if the evolving state leaves that envelope. Mixed convection, radiation, insulation, fire, soil,
     * seawater and ambient-property variation are not represented.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param ambientDensityKgPerM3 ambient-fluid density in kg/m3
     * @param ambientDynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
     * @param ambientThermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
     * @param ambientHeatCapacityJPerKgK ambient-fluid constant-pressure heat capacity in J/(kg K)
     * @param ambientThermalExpansionCoefficientPerK ambient-fluid volumetric thermal expansion coefficient in 1/K
     * @param ambientPropertyEvaluationTemperatureK temperature used for the supplied properties in K
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param ambientTemperatureK fixed ambient bulk temperature in K
     * @return immutable two-node radial wall with predictive internal and ambient natural convection
     */
    public static WallThermalBoundary cylindricalTwoNodeWallWithPredictiveGasAndNaturalConvection(double innerDiameterM,
        double wallThicknessM, double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double ambientDensityKgPerM3, double ambientDynamicViscosityPaS, double ambientThermalConductivityWPerMK,
        double ambientHeatCapacityJPerKgK, double ambientThermalExpansionCoefficientPerK,
        double ambientPropertyEvaluationTemperatureK, double initialWallTemperatureK, double ambientTemperatureK) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double initialTemperature = ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK");
      double ambientTemperature = ReleaseFlowRequest.positive(ambientTemperatureK, "ambientTemperatureK");
      double innerRadius = innerDiameter / 2.0;
      double outerRadius = innerRadius + thickness;
      double outerDiameter = 2.0 * outerRadius;
      HorizontalCylinderNaturalConvection.Inputs naturalConvection = HorizontalCylinderNaturalConvection
          .fixedProperties(ambientDensityKgPerM3, ambientDynamicViscosityPaS, ambientThermalConductivityWPerMK,
              ambientHeatCapacityJPerKgK, ambientThermalExpansionCoefficientPerK, outerDiameter,
              ambientPropertyEvaluationTemperatureK);
      double initialOuterFilm = naturalConvection.evaluate(initialTemperature, ambientTemperature)
          .getHeatTransferCoefficientWPerM2K();
      double splitRadius = Math.sqrt((innerRadius * innerRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeRadius = Math.sqrt((innerRadius * innerRadius + splitRadius * splitRadius) / 2.0);
      double outerNodeRadius = Math.sqrt((splitRadius * splitRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeCapacity = density * specificHeat * (splitRadius * splitRadius - innerRadius * innerRadius)
          / (2.0 * outerRadius);
      double outerNodeCapacity = density * specificHeat * (outerRadius * outerRadius - splitRadius * splitRadius)
          / (2.0 * outerRadius);
      double radialConductance = conductivity / (outerRadius * Math.log(outerNodeRadius / innerNodeRadius));
      return new WallThermalBoundary(0.0, initialOuterFilm,
          ReleaseFlowRequest.positive(innerNodeCapacity, "innerWallArealHeatCapacityJPerM2K"), initialTemperature,
          ambientTemperature, innerDiameter, outerDiameter, thickness, density, specificHeat, conductivity, Double.NaN,
          initialOuterFilm, 0.0, 0.0,
          ReleaseFlowRequest.positive(outerNodeCapacity, "outerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(radialConductance, "radialWallConductanceWPerM2K"), innerNodeRadius,
          outerNodeRadius, splitRadius, null, naturalConvection, 0.0, 0.0, 0.0);
    }

    /**
     * Derives a two-node cylindrical wall with predictive internal gas and assisting/transverse mixed ambient
     * convection.
     *
     * <p>
     * The forced contribution uses Churchill--Bernstein crossflow and the live natural contribution uses Churchill--Chu
     * for a horizontal cylinder. The contributions are combined by the positive Churchill--Usagi cube rule,
     * {@code hMixed = cbrt(hForced^3 + hNatural^3)}. This positive form represents transverse or assisting interaction
     * only. Opposing flow, orientation-specific separation effects and variable ambient properties are not represented.
     * Each constituent correlation retains its own fail-closed validity envelope.
     * </p>
     *
     * @param innerDiameterM pipe internal diameter in m
     * @param wallThicknessM wall thickness in m
     * @param wallDensityKgPerM3 wall material density in kg/m3
     * @param wallSpecificHeatJPerKgK wall material specific heat in J/(kg K)
     * @param wallConductivityWPerMK wall material conductivity in W/(m K)
     * @param ambientDensityKgPerM3 ambient-fluid density in kg/m3
     * @param ambientCrossflowVelocityMPerS ambient speed normal to the pipe axis in m/s
     * @param ambientDynamicViscosityPaS ambient-fluid dynamic viscosity in Pa s
     * @param ambientThermalConductivityWPerMK ambient-fluid thermal conductivity in W/(m K)
     * @param ambientHeatCapacityJPerKgK ambient-fluid constant-pressure heat capacity in J/(kg K)
     * @param ambientThermalExpansionCoefficientPerK ambient-fluid volumetric thermal expansion coefficient in 1/K
     * @param ambientPropertyEvaluationTemperatureK temperature used for the supplied properties in K
     * @param initialWallTemperatureK initial uniform wall temperature in K
     * @param ambientTemperatureK fixed ambient bulk temperature in K
     * @return immutable two-node radial wall with predictive internal and assisting/transverse mixed convection
     */
    public static WallThermalBoundary cylindricalTwoNodeWallWithPredictiveGasAndMixedConvection(double innerDiameterM,
        double wallThicknessM, double wallDensityKgPerM3, double wallSpecificHeatJPerKgK, double wallConductivityWPerMK,
        double ambientDensityKgPerM3, double ambientCrossflowVelocityMPerS, double ambientDynamicViscosityPaS,
        double ambientThermalConductivityWPerMK, double ambientHeatCapacityJPerKgK,
        double ambientThermalExpansionCoefficientPerK, double ambientPropertyEvaluationTemperatureK,
        double initialWallTemperatureK, double ambientTemperatureK) {
      double innerDiameter = ReleaseFlowRequest.positive(innerDiameterM, "innerDiameterM");
      double thickness = ReleaseFlowRequest.positive(wallThicknessM, "wallThicknessM");
      double density = ReleaseFlowRequest.positive(wallDensityKgPerM3, "wallDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(wallSpecificHeatJPerKgK, "wallSpecificHeatJPerKgK");
      double conductivity = ReleaseFlowRequest.positive(wallConductivityWPerMK, "wallConductivityWPerMK");
      double initialTemperature = ReleaseFlowRequest.positive(initialWallTemperatureK, "initialWallTemperatureK");
      double ambientTemperature = ReleaseFlowRequest.positive(ambientTemperatureK, "ambientTemperatureK");
      double innerRadius = innerDiameter / 2.0;
      double outerRadius = innerRadius + thickness;
      double outerDiameter = 2.0 * outerRadius;
      PipeExternalConvection.Result forcedConvection = PipeExternalConvection.churchillBernsteinCrossflow(
          ambientDensityKgPerM3, ambientCrossflowVelocityMPerS, outerDiameter, ambientDynamicViscosityPaS,
          ambientThermalConductivityWPerMK, ambientHeatCapacityJPerKgK, ambientPropertyEvaluationTemperatureK);
      HorizontalCylinderNaturalConvection.Inputs naturalConvection = HorizontalCylinderNaturalConvection
          .fixedProperties(ambientDensityKgPerM3, ambientDynamicViscosityPaS, ambientThermalConductivityWPerMK,
              ambientHeatCapacityJPerKgK, ambientThermalExpansionCoefficientPerK, outerDiameter,
              ambientPropertyEvaluationTemperatureK);
      double naturalCoefficient = naturalConvection.evaluate(initialTemperature, ambientTemperature)
          .getHeatTransferCoefficientWPerM2K();
      double forcedCoefficient = forcedConvection.getHeatTransferCoefficientWPerM2K();
      double initialOuterFilm = Math.cbrt(forcedCoefficient * forcedCoefficient * forcedCoefficient
          + naturalCoefficient * naturalCoefficient * naturalCoefficient);
      double splitRadius = Math.sqrt((innerRadius * innerRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeRadius = Math.sqrt((innerRadius * innerRadius + splitRadius * splitRadius) / 2.0);
      double outerNodeRadius = Math.sqrt((splitRadius * splitRadius + outerRadius * outerRadius) / 2.0);
      double innerNodeCapacity = density * specificHeat * (splitRadius * splitRadius - innerRadius * innerRadius)
          / (2.0 * outerRadius);
      double outerNodeCapacity = density * specificHeat * (outerRadius * outerRadius - splitRadius * splitRadius)
          / (2.0 * outerRadius);
      double radialConductance = conductivity / (outerRadius * Math.log(outerNodeRadius / innerNodeRadius));
      return new WallThermalBoundary(0.0, initialOuterFilm,
          ReleaseFlowRequest.positive(innerNodeCapacity, "innerWallArealHeatCapacityJPerM2K"), initialTemperature,
          ambientTemperature, innerDiameter, outerDiameter, thickness, density, specificHeat, conductivity, Double.NaN,
          initialOuterFilm, 0.0, 0.0,
          ReleaseFlowRequest.positive(outerNodeCapacity, "outerWallArealHeatCapacityJPerM2K"),
          ReleaseFlowRequest.positive(radialConductance, "radialWallConductanceWPerM2K"), innerNodeRadius,
          outerNodeRadius, splitRadius, forcedConvection, naturalConvection, 0.0, 0.0, 0.0);
    }

    /**
     * Adds diffuse-gray exchange with large isothermal surroundings to this two-node wall.
     *
     * <p>
     * The surroundings temperature is the boundary's existing external temperature and the view factor is one. The net
     * outer-wall heat flux is {@code emissivity * sigma * (T_surroundings^4 - T_wall^4)}. Radiation is additive to the
     * selected prescribed, forced-crossflow or natural-convection outer film. This immutable sensitivity boundary
     * excludes participating media, spectral effects, shielding, solar load and fire exposure.
     * </p>
     *
     * @param surfaceEmissivity diffuse-gray wall emissivity in (0,1]
     * @return copied boundary with additive diffuse-gray radiation enabled
     */
    public WallThermalBoundary withDiffuseGrayRadiation(double surfaceEmissivity) {
      return withDiffuseGrayRadiation(surfaceEmissivity, 1.0, externalTemperatureK);
    }

    /**
     * Adds diffuse-gray exchange with caller-declared scalar view factor and isothermal surroundings.
     *
     * <p>
     * The exact signed outer-wall heat flux is {@code emissivity * viewFactor * sigma * (T_surroundings^4 - T_wall^4)}.
     * The supplied view factor is a bounded sensitivity input, not a geometry-derived enclosure calculation. Radiation
     * is additive to the selected convective film and is committed through the same conservative wall/environment
     * energy transaction.
     * </p>
     *
     * @param surfaceEmissivity diffuse-gray wall emissivity in (0,1]
     * @param viewFactor scalar wall-to-surroundings view factor in (0,1]
     * @param surroundingsTemperatureK isothermal radiation-surroundings temperature in K
     * @return copied boundary with additive diffuse-gray radiation enabled
     */
    public WallThermalBoundary withDiffuseGrayRadiation(double surfaceEmissivity, double viewFactor,
        double surroundingsTemperatureK) {
      double emissivity = ReleaseFlowRequest.positive(surfaceEmissivity, "surfaceEmissivity");
      if (emissivity > 1.0) {
        throw new IllegalArgumentException("surfaceEmissivity must not exceed 1.0");
      }
      double factor = ReleaseFlowRequest.positive(viewFactor, "viewFactor");
      if (factor > 1.0) {
        throw new IllegalArgumentException("viewFactor must not exceed 1.0");
      }
      double surroundingsTemperature = ReleaseFlowRequest.positive(surroundingsTemperatureK,
          "surroundingsTemperatureK");
      if (outerWallArealHeatCapacityJPerM2K <= 0.0 || radialWallConductanceWPerM2K <= 0.0) {
        throw new IllegalStateException("Diffuse-gray radiation requires a conservative two-node wall");
      }
      return new WallThermalBoundary(gasToWallCoefficientWPerM2K, wallToEnvironmentCoefficientWPerM2K,
          wallArealHeatCapacityJPerM2K, initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM,
          wallThicknessM, wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK,
          innerFilmCoefficientWPerM2K, outerFilmCoefficientWPerM2K, lumpedCharacteristicLengthM, lumpedBiotNumber,
          outerWallArealHeatCapacityJPerM2K, radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM,
          splitRadiusM, externalCrossflowConvection, ambientNaturalConvection, emissivity, factor,
          surroundingsTemperature, wallRadialNodes == 0 ? null : wallNodeRadiiM,
          wallRadialNodes == 0 ? null : wallNodeArealHeatCapacitiesJPerM2K,
          wallRadialNodes == 0 ? null : wallInterfaceConductancesWPerM2K, insulationThicknessM,
          insulationConductivityWPerMK, insulationOuterDiameterM, insulationConductanceWPerM2K,
          insulationDensityKgPerM3, insulationSpecificHeatJPerKgK, insulationArealHeatCapacityJPerM2K,
          initialInsulationTemperatureK, insulationInnerConductanceWPerM2K, insulationOuterConductanceWPerM2K,
          insulationRadialNodes == 0 ? null : insulationNodeRadiiM,
          insulationRadialNodes == 0 ? null : insulationNodeArealHeatCapacitiesJPerM2K,
          insulationRadialNodes == 0 ? null : insulationInterfaceConductancesWPerM2K,
          insulationContactResistanceM2KPerW);
    }

    /**
     * Adds a massless, constant-property cylindrical insulation resistance outside this two-node wall.
     *
     * <p>
     * The exact cylindrical resistance is evaluated from the steel outer radius to the insulation outer radius. The
     * prescribed convective film and optional diffuse-gray radiation act on the insulation outer surface, and the
     * massless surface temperature is solved from its steady energy balance for every axial cell. Heat is reported on
     * the steel outer-area basis so the existing wall capacities and conservative ledger remain unchanged. This is a
     * sensitivity boundary: it excludes insulation heat capacity, moisture, aging, property variation and jacketing. An
     * optional area-specific steel-to-insulation contact resistance can be added explicitly. When the base wall uses a
     * bounded fixed-property forced, natural or mixed ambient correlation, the correlation is rebuilt with the
     * insulation outer diameter and evaluated at the solved insulation-surface temperature.
     * </p>
     *
     * @param thicknessM insulation thickness in m
     * @param conductivityWPerMK constant insulation conductivity in W/(m K)
     * @return copied boundary with cylindrical insulation enabled
     */
    public WallThermalBoundary withCylindricalInsulation(double thicknessM, double conductivityWPerMK) {
      return withCylindricalInsulation(thicknessM, conductivityWPerMK, 0.0);
    }

    /**
     * Adds massless cylindrical insulation with an explicit steel-to-insulation contact resistance.
     *
     * <p>
     * The contact resistance and exact cylindrical insulation resistance are placed in series on the steel outer-area
     * basis. The resistance is a caller-supplied sensitivity; this adapter does not predict contact pressure,
     * roughness, gaps, aging or temperature dependence.
     * </p>
     *
     * @param thicknessM insulation thickness in m
     * @param conductivityWPerMK constant insulation conductivity in W/(m K)
     * @param contactResistanceM2KPerW steel-to-insulation contact resistance on the steel outer-area basis in m2 K/W
     * @return copied boundary with cylindrical insulation and contact resistance enabled
     */
    public WallThermalBoundary withCylindricalInsulation(double thicknessM, double conductivityWPerMK,
        double contactResistanceM2KPerW) {
      double thickness = ReleaseFlowRequest.positive(thicknessM, "insulationThicknessM");
      double conductivity = ReleaseFlowRequest.positive(conductivityWPerMK, "insulationConductivityWPerMK");
      double contactResistance = ReleaseFlowRequest.nonnegative(contactResistanceM2KPerW,
          "insulationContactResistanceM2KPerW");
      if (outerWallArealHeatCapacityJPerM2K <= 0.0 || radialWallConductanceWPerM2K <= 0.0 || outerDiameterM <= 0.0) {
        throw new IllegalStateException("Cylindrical insulation requires a conservative two-node material wall");
      }
      if (usesCylindricalInsulation()) {
        throw new IllegalStateException("Cylindrical insulation is already configured");
      }
      double wallOuterRadius = outerDiameterM / 2.0;
      double insulationOuterRadius = wallOuterRadius + thickness;
      double outerDiameter = 2.0 * insulationOuterRadius;
      double insulationResistance = wallOuterRadius * Math.log(insulationOuterRadius / wallOuterRadius) / conductivity;
      double conductance = 1.0 / (contactResistance + insulationResistance);
      PipeExternalConvection.Result insulatedCrossflow = ambientCrossflowForDiameter(outerDiameter);
      HorizontalCylinderNaturalConvection.Inputs insulatedNatural = ambientNaturalConvectionForDiameter(outerDiameter);
      double insulatedOuterFilm = initialAmbientConvectionCoefficient(insulatedCrossflow, insulatedNatural,
          initialWallTemperatureK);
      return new WallThermalBoundary(gasToWallCoefficientWPerM2K, insulatedOuterFilm, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM, wallThicknessM,
          wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK, innerFilmCoefficientWPerM2K,
          insulatedOuterFilm, lumpedCharacteristicLengthM, lumpedBiotNumber, outerWallArealHeatCapacityJPerM2K,
          radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM, splitRadiusM, insulatedCrossflow,
          insulatedNatural, diffuseGraySurfaceEmissivity, diffuseGrayViewFactor, radiationSurroundingsTemperatureK,
          wallRadialNodes == 0 ? null : wallNodeRadiiM,
          wallRadialNodes == 0 ? null : wallNodeArealHeatCapacitiesJPerM2K,
          wallRadialNodes == 0 ? null : wallInterfaceConductancesWPerM2K, thickness, conductivity, outerDiameter,
          ReleaseFlowRequest.positive(conductance, "insulationConductanceWPerM2K"), 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, null,
          null, null, contactResistance);
    }

    /**
     * Adds one finite-capacitance, constant-property cylindrical insulation control volume.
     *
     * <p>
     * The insulation node is placed at the equal-volume annular centroid. Exact cylindrical half-resistances connect
     * the steel outer surface to that node and the node to a massless insulation outer surface. The prescribed
     * convective film and optional diffuse-gray radiation act on the solved outer surface. Density, specific heat and
     * initial temperature are explicit SI sensitivity inputs. This is one radial control volume, not radial-mesh
     * convergence or a material-property database; it excludes moisture, aging, property variation and jacketing. An
     * optional area-specific steel-to-insulation contact resistance can be added explicitly. Bounded fixed-property
     * forced, natural and mixed ambient correlations are rebuilt for the insulation outer diameter and use the solved
     * insulation-surface temperature.
     * </p>
     *
     * @param thicknessM insulation thickness in m
     * @param conductivityWPerMK constant insulation conductivity in W/(m K)
     * @param densityKgPerM3 constant insulation density in kg/m3
     * @param specificHeatJPerKgK constant insulation specific heat in J/(kg K)
     * @param initialTemperatureK initial insulation-node temperature in K
     * @return copied boundary with finite-capacitance cylindrical insulation enabled
     */
    public WallThermalBoundary withCapacitiveCylindricalInsulation(double thicknessM, double conductivityWPerMK,
        double densityKgPerM3, double specificHeatJPerKgK, double initialTemperatureK) {
      return withDiscretizedCylindricalInsulation(thicknessM, conductivityWPerMK, densityKgPerM3, specificHeatJPerKgK,
          initialTemperatureK, 1, 0.0);
    }

    /**
     * Adds one finite-capacitance insulation node with explicit steel-to-insulation contact resistance.
     *
     * @param thicknessM insulation thickness in m
     * @param conductivityWPerMK constant insulation conductivity in W/(m K)
     * @param densityKgPerM3 constant insulation density in kg/m3
     * @param specificHeatJPerKgK constant insulation specific heat in J/(kg K)
     * @param initialTemperatureK initial insulation-node temperature in K
     * @param contactResistanceM2KPerW steel-to-insulation contact resistance on the steel outer-area basis in m2 K/W
     * @return copied boundary with finite-capacitance cylindrical insulation and contact resistance enabled
     */
    public WallThermalBoundary withCapacitiveCylindricalInsulation(double thicknessM, double conductivityWPerMK,
        double densityKgPerM3, double specificHeatJPerKgK, double initialTemperatureK,
        double contactResistanceM2KPerW) {
      return withDiscretizedCylindricalInsulation(thicknessM, conductivityWPerMK, densityKgPerM3, specificHeatJPerKgK,
          initialTemperatureK, 1, contactResistanceM2KPerW);
    }

    /**
     * Adds a radially discretized, finite-capacitance, constant-property cylindrical insulation layer.
     *
     * <p>
     * Equal-volume annular control volumes retain independent temperatures. Their centroids and all steel-to-node,
     * node-to-node and node-to-surface conductances use exact cylindrical logarithmic resistance. The outer surface
     * remains massless and is solved against the configured convection and radiation boundary. This is a numerical
     * radial-convergence adapter for declared constant properties, not a material-property, moisture, jacketing, fire,
     * soil or seawater model.
     * </p>
     *
     * @param thicknessM insulation thickness in m
     * @param conductivityWPerMK constant insulation conductivity in W/(m K)
     * @param densityKgPerM3 constant insulation density in kg/m3
     * @param specificHeatJPerKgK constant insulation specific heat in J/(kg K)
     * @param initialTemperatureK initial insulation-node temperature in K
     * @param radialNodes radial control-volume count in [2,20]
     * @return copied boundary with radially discretized cylindrical insulation enabled
     */
    public WallThermalBoundary withRadiallyDiscretizedCylindricalInsulation(double thicknessM,
        double conductivityWPerMK, double densityKgPerM3, double specificHeatJPerKgK, double initialTemperatureK,
        int radialNodes) {
      if (radialNodes < 2 || radialNodes > 20) {
        throw new IllegalArgumentException("radialNodes must be in [2,20]");
      }
      return withDiscretizedCylindricalInsulation(thicknessM, conductivityWPerMK, densityKgPerM3, specificHeatJPerKgK,
          initialTemperatureK, radialNodes, 0.0);
    }

    /**
     * Adds a radially discretized insulation layer with explicit steel-to-insulation contact resistance.
     *
     * @param thicknessM insulation thickness in m
     * @param conductivityWPerMK constant insulation conductivity in W/(m K)
     * @param densityKgPerM3 constant insulation density in kg/m3
     * @param specificHeatJPerKgK constant insulation specific heat in J/(kg K)
     * @param initialTemperatureK initial insulation-node temperature in K
     * @param radialNodes radial control-volume count in [2,20]
     * @param contactResistanceM2KPerW steel-to-insulation contact resistance on the steel outer-area basis in m2 K/W
     * @return copied boundary with radially discretized insulation and contact resistance enabled
     */
    public WallThermalBoundary withRadiallyDiscretizedCylindricalInsulation(double thicknessM,
        double conductivityWPerMK, double densityKgPerM3, double specificHeatJPerKgK, double initialTemperatureK,
        int radialNodes, double contactResistanceM2KPerW) {
      if (radialNodes < 2 || radialNodes > 20) {
        throw new IllegalArgumentException("radialNodes must be in [2,20]");
      }
      return withDiscretizedCylindricalInsulation(thicknessM, conductivityWPerMK, densityKgPerM3, specificHeatJPerKgK,
          initialTemperatureK, radialNodes, contactResistanceM2KPerW);
    }

    private WallThermalBoundary withDiscretizedCylindricalInsulation(double thicknessM, double conductivityWPerMK,
        double densityKgPerM3, double specificHeatJPerKgK, double initialTemperatureK, int radialNodes,
        double contactResistanceM2KPerW) {
      double thickness = ReleaseFlowRequest.positive(thicknessM, "insulationThicknessM");
      double conductivity = ReleaseFlowRequest.positive(conductivityWPerMK, "insulationConductivityWPerMK");
      double density = ReleaseFlowRequest.positive(densityKgPerM3, "insulationDensityKgPerM3");
      double specificHeat = ReleaseFlowRequest.positive(specificHeatJPerKgK, "insulationSpecificHeatJPerKgK");
      double initialTemperature = ReleaseFlowRequest.positive(initialTemperatureK, "initialInsulationTemperatureK");
      double contactResistance = ReleaseFlowRequest.nonnegative(contactResistanceM2KPerW,
          "insulationContactResistanceM2KPerW");
      if (outerWallArealHeatCapacityJPerM2K <= 0.0 || radialWallConductanceWPerM2K <= 0.0 || outerDiameterM <= 0.0) {
        throw new IllegalStateException(
            "Capacitive cylindrical insulation requires a conservative two-node material wall");
      }
      if (usesCylindricalInsulation()) {
        throw new IllegalStateException("Cylindrical insulation is already configured");
      }
      double wallOuterRadius = outerDiameterM / 2.0;
      double insulationOuterRadius = wallOuterRadius + thickness;
      double outerDiameter = 2.0 * insulationOuterRadius;
      double insulationResistance = wallOuterRadius * Math.log(insulationOuterRadius / wallOuterRadius) / conductivity;
      double totalConductance = 1.0 / (contactResistance + insulationResistance);
      double arealHeatCapacity = density * specificHeat
          * (insulationOuterRadius * insulationOuterRadius - wallOuterRadius * wallOuterRadius)
          / (2.0 * wallOuterRadius);
      double[] nodeRadii = new double[radialNodes];
      double[] nodeCapacities = new double[radialNodes];
      double[] interfaceConductances = new double[radialNodes + 1];
      double annulusArea = insulationOuterRadius * insulationOuterRadius - wallOuterRadius * wallOuterRadius;
      double previousNodeRadius = wallOuterRadius;
      for (int radialNode = 0; radialNode < radialNodes; radialNode++) {
        double innerFraction = (double) radialNode / radialNodes;
        double outerFraction = (double) (radialNode + 1) / radialNodes;
        double innerControlRadius = Math.sqrt(wallOuterRadius * wallOuterRadius + innerFraction * annulusArea);
        double outerControlRadius = Math.sqrt(wallOuterRadius * wallOuterRadius + outerFraction * annulusArea);
        nodeRadii[radialNode] = Math
            .sqrt(0.5 * (innerControlRadius * innerControlRadius + outerControlRadius * outerControlRadius));
        nodeCapacities[radialNode] = density * specificHeat
            * (outerControlRadius * outerControlRadius - innerControlRadius * innerControlRadius)
            / (2.0 * wallOuterRadius);
        interfaceConductances[radialNode] = conductivity
            / (wallOuterRadius * Math.log(nodeRadii[radialNode] / previousNodeRadius));
        previousNodeRadius = nodeRadii[radialNode];
      }
      interfaceConductances[radialNodes] = conductivity
          / (wallOuterRadius * Math.log(insulationOuterRadius / previousNodeRadius));
      interfaceConductances[0] = 1.0 / (contactResistance + 1.0 / interfaceConductances[0]);
      double innerConductance = interfaceConductances[0];
      double outerConductance = interfaceConductances[radialNodes];
      PipeExternalConvection.Result insulatedCrossflow = ambientCrossflowForDiameter(outerDiameter);
      HorizontalCylinderNaturalConvection.Inputs insulatedNatural = ambientNaturalConvectionForDiameter(outerDiameter);
      double insulatedOuterFilm = initialAmbientConvectionCoefficient(insulatedCrossflow, insulatedNatural,
          initialTemperature);
      return new WallThermalBoundary(gasToWallCoefficientWPerM2K, insulatedOuterFilm, wallArealHeatCapacityJPerM2K,
          initialWallTemperatureK, externalTemperatureK, innerDiameterM, outerDiameterM, wallThicknessM,
          wallDensityKgPerM3, wallSpecificHeatJPerKgK, wallConductivityWPerMK, innerFilmCoefficientWPerM2K,
          insulatedOuterFilm, lumpedCharacteristicLengthM, lumpedBiotNumber, outerWallArealHeatCapacityJPerM2K,
          radialWallConductanceWPerM2K, innerNodeRadiusM, outerNodeRadiusM, splitRadiusM, insulatedCrossflow,
          insulatedNatural, diffuseGraySurfaceEmissivity, diffuseGrayViewFactor, radiationSurroundingsTemperatureK,
          wallRadialNodes == 0 ? null : wallNodeRadiiM,
          wallRadialNodes == 0 ? null : wallNodeArealHeatCapacitiesJPerM2K,
          wallRadialNodes == 0 ? null : wallInterfaceConductancesWPerM2K, thickness, conductivity, outerDiameter,
          ReleaseFlowRequest.positive(totalConductance, "insulationConductanceWPerM2K"), density, specificHeat,
          ReleaseFlowRequest.positive(arealHeatCapacity, "insulationArealHeatCapacityJPerM2K"), initialTemperature,
          ReleaseFlowRequest.positive(innerConductance, "insulationInnerConductanceWPerM2K"),
          ReleaseFlowRequest.positive(outerConductance, "insulationOuterConductanceWPerM2K"), nodeRadii, nodeCapacities,
          interfaceConductances, contactResistance);
    }

    /**
     * Rebuilds the fixed-property forced-crossflow result for a changed emitting diameter.
     *
     * @param diameterM emitting-surface diameter in m
     * @return rebuilt result, or null when forced crossflow is not configured
     */
    private PipeExternalConvection.Result ambientCrossflowForDiameter(double diameterM) {
      if (externalCrossflowConvection == null) {
        return null;
      }
      return PipeExternalConvection.churchillBernsteinCrossflow(externalCrossflowConvection.getDensityKgPerM3(),
          externalCrossflowConvection.getVelocityMPerS(), diameterM,
          externalCrossflowConvection.getDynamicViscosityPaS(),
          externalCrossflowConvection.getThermalConductivityWPerMK(),
          externalCrossflowConvection.getHeatCapacityJPerKgK(),
          externalCrossflowConvection.getPropertyEvaluationTemperatureK());
    }

    /**
     * Rebuilds the fixed-property natural-convection inputs for a changed emitting diameter.
     *
     * @param diameterM emitting-surface diameter in m
     * @return rebuilt inputs, or null when natural convection is not configured
     */
    private HorizontalCylinderNaturalConvection.Inputs ambientNaturalConvectionForDiameter(double diameterM) {
      if (ambientNaturalConvection == null) {
        return null;
      }
      return HorizontalCylinderNaturalConvection.fixedProperties(ambientNaturalConvection.getDensityKgPerM3(),
          ambientNaturalConvection.getDynamicViscosityPaS(), ambientNaturalConvection.getThermalConductivityWPerMK(),
          ambientNaturalConvection.getHeatCapacityJPerKgK(),
          ambientNaturalConvection.getThermalExpansionCoefficientPerK(), diameterM,
          ambientNaturalConvection.getPropertyEvaluationTemperatureK());
    }

    /**
     * Resolves the initial outer-film coefficient for rebuilt ambient correlations.
     *
     * @param crossflow rebuilt forced-crossflow result, or null
     * @param natural rebuilt natural-convection inputs, or null
     * @param surfaceTemperatureK initial emitting-surface temperature in K
     * @return positive initial outer-film coefficient in W/(m2 K)
     */
    private double initialAmbientConvectionCoefficient(PipeExternalConvection.Result crossflow,
        HorizontalCylinderNaturalConvection.Inputs natural, double surfaceTemperatureK) {
      double forcedCoefficient = crossflow == null ? 0.0 : crossflow.getHeatTransferCoefficientWPerM2K();
      double naturalCoefficient = natural == null ? 0.0
          : natural.evaluate(surfaceTemperatureK, externalTemperatureK).getHeatTransferCoefficientWPerM2K();
      if (crossflow != null && natural != null) {
        return Math.cbrt(forcedCoefficient * forcedCoefficient * forcedCoefficient
            + naturalCoefficient * naturalCoefficient * naturalCoefficient);
      }
      if (crossflow != null) {
        return forcedCoefficient;
      }
      if (natural != null) {
        return naturalCoefficient;
      }
      return wallToEnvironmentCoefficientWPerM2K;
    }

    private boolean usesPredictiveGasFilm() {
      return Double.isNaN(innerFilmCoefficientWPerM2K);
    }

    /** @return true when the outer film comes from the bounded ambient crossflow correlation */
    private boolean usesPredictiveAmbientCrossflow() {
      return externalCrossflowConvection != null;
    }

    /** @return true when the outer film comes from bounded ambient natural convection */
    private boolean usesPredictiveAmbientNaturalConvection() {
      return ambientNaturalConvection != null;
    }

    /** @return true when both ambient correlations form the assisting/transverse mixed-convection envelope */
    private boolean usesPredictiveAmbientMixedConvection() {
      return externalCrossflowConvection != null && ambientNaturalConvection != null;
    }

    /** @return true when additive diffuse-gray radiation is enabled */
    private boolean usesDiffuseGrayRadiation() {
      return diffuseGraySurfaceEmissivity > 0.0;
    }

    /** @return true when a massless cylindrical insulation resistance is enabled */
    private boolean usesCylindricalInsulation() {
      return insulationThicknessM > 0.0;
    }

    /** @return true when the cylindrical insulation retains finite-capacitance radial states */
    private boolean usesCapacitiveCylindricalInsulation() {
      return insulationArealHeatCapacityJPerM2K > 0.0;
    }

    /**
     * Resolves the convective contribution to the environment coefficient.
     *
     * @param boundaryTemperatureK outer-wall temperature in K
     * @return outer-area convective coefficient in W/(m2 K)
     */
    private double convectiveEnvironmentCoefficientWPerM2K(double boundaryTemperatureK) {
      if (usesPredictiveAmbientMixedConvection()) {
        double forcedCoefficient = externalCrossflowConvection.getHeatTransferCoefficientWPerM2K();
        double naturalCoefficient = ambientNaturalConvection.evaluate(boundaryTemperatureK, externalTemperatureK)
            .getHeatTransferCoefficientWPerM2K();
        return Math.cbrt(forcedCoefficient * forcedCoefficient * forcedCoefficient
            + naturalCoefficient * naturalCoefficient * naturalCoefficient);
      }
      return usesPredictiveAmbientNaturalConvection()
          ? ambientNaturalConvection.evaluate(boundaryTemperatureK, externalTemperatureK)
              .getHeatTransferCoefficientWPerM2K()
          : wallToEnvironmentCoefficientWPerM2K;
    }

    /**
     * Resolves the exact secant-linearized diffuse-gray radiation coefficient.
     *
     * @param boundaryTemperatureK outer-wall temperature in K
     * @return outer-area radiation coefficient in W/(m2 K), or zero when disabled
     */
    private double radiationCoefficientWPerM2K(double boundaryTemperatureK) {
      if (!usesDiffuseGrayRadiation()) {
        return 0.0;
      }
      double wallTemperature = ReleaseFlowRequest.positive(boundaryTemperatureK, "boundaryTemperatureK");
      return diffuseGraySurfaceEmissivity * diffuseGrayViewFactor * STEFAN_BOLTZMANN_W_PER_M2_K4
          * (radiationSurroundingsTemperatureK + wallTemperature)
          * (radiationSurroundingsTemperatureK * radiationSurroundingsTemperatureK + wallTemperature * wallTemperature);
    }

    /**
     * Resolves the signed diffuse-gray heat flux into the wall.
     *
     * @param boundaryTemperatureK outer-wall temperature in K
     * @return signed radiation heat flux in W/m2; cooling is negative
     */
    private double radiationHeatFluxWPerM2(double boundaryTemperatureK) {
      return radiationCoefficientWPerM2K(boundaryTemperatureK)
          * (radiationSurroundingsTemperatureK - boundaryTemperatureK);
    }

    private double insulationOuterToWallAreaRatio() {
      return insulationOuterDiameterM / outerDiameterM;
    }

    private double outerEnvironmentHeatFluxOnWallAreaWPerM2(double surfaceTemperatureK) {
      double areaRatio = usesCylindricalInsulation() ? insulationOuterToWallAreaRatio() : 1.0;
      return areaRatio
          * (convectiveEnvironmentCoefficientWPerM2K(surfaceTemperatureK) * (externalTemperatureK - surfaceTemperatureK)
              + radiationHeatFluxWPerM2(surfaceTemperatureK));
    }

    /**
     * Solves the massless insulation outer-surface temperature from conduction and environment balance.
     *
     * @param wallSurfaceTemperatureK steel outer-wall temperature in K
     * @return insulation outer-surface temperature in K, or the wall temperature without insulation
     */
    private double insulationSurfaceTemperatureK(double wallSurfaceTemperatureK) {
      double wallTemperature = ReleaseFlowRequest.positive(wallSurfaceTemperatureK, "wallSurfaceTemperatureK");
      if (!usesCylindricalInsulation()) {
        return wallTemperature;
      }
      if (usesCapacitiveCylindricalInsulation()) {
        throw new IllegalStateException("Capacitive insulation surface temperature requires the insulation node");
      }
      return insulationOuterSurfaceTemperatureK(wallTemperature, insulationConductanceWPerM2K);
    }

    /**
     * Solves the massless outer-surface temperature from the finite-capacitance insulation node.
     *
     * @param insulationNodeTemperatureK insulation-node temperature in K
     * @return insulation outer-surface temperature in K
     */
    private double capacitiveInsulationSurfaceTemperatureK(double insulationNodeTemperatureK) {
      if (!usesCapacitiveCylindricalInsulation()) {
        throw new IllegalStateException("Capacitive cylindrical insulation is not configured");
      }
      double nodeTemperature = ReleaseFlowRequest.positive(insulationNodeTemperatureK, "insulationNodeTemperatureK");
      return insulationOuterSurfaceTemperatureK(nodeTemperature, insulationOuterConductanceWPerM2K);
    }

    /**
     * Solves a massless insulation outer-surface balance from an adjacent thermal node.
     *
     * @param referenceTemperatureK adjacent wall or insulation-node temperature in K
     * @param conductanceWPerM2K cylindrical conductance from the adjacent node on the steel outer-area basis in W/(m2
     * K)
     * @return balanced insulation outer-surface temperature in K
     */
    private double insulationOuterSurfaceTemperatureK(double referenceTemperatureK, double conductanceWPerM2K) {
      double lower = Math.min(referenceTemperatureK, externalTemperatureK);
      double upper = Math.max(referenceTemperatureK, externalTemperatureK);
      if (usesDiffuseGrayRadiation()) {
        lower = Math.min(lower, radiationSurroundingsTemperatureK);
        upper = Math.max(upper, radiationSurroundingsTemperatureK);
      }
      if (lower == upper) {
        return lower;
      }
      for (int iteration = 0; iteration < 80; iteration++) {
        double middle = 0.5 * (lower + upper);
        double residual = conductanceWPerM2K * (middle - referenceTemperatureK)
            - outerEnvironmentHeatFluxOnWallAreaWPerM2(middle);
        if (residual > 0.0) {
          upper = middle;
        } else {
          lower = middle;
        }
      }
      return 0.5 * (lower + upper);
    }

    /**
     * Resolves total heat flux from the convective environment and radiation surroundings into the wall.
     *
     * @param boundaryTemperatureK outer-wall or lumped-wall temperature in K
     * @param insulationNodeTemperatureK finite-capacitance insulation-node temperature in K, or zero when absent
     * @return signed total environment heat flux in W/m2
     */
    private double environmentHeatFluxWPerM2(double boundaryTemperatureK, double insulationNodeTemperatureK) {
      if (usesCapacitiveCylindricalInsulation()) {
        double surfaceTemperatureK = capacitiveInsulationSurfaceTemperatureK(insulationNodeTemperatureK);
        return insulationOuterConductanceWPerM2K * (surfaceTemperatureK - insulationNodeTemperatureK);
      }
      if (usesCylindricalInsulation()) {
        double surfaceTemperatureK = insulationSurfaceTemperatureK(boundaryTemperatureK);
        return insulationConductanceWPerM2K * (surfaceTemperatureK - boundaryTemperatureK);
      }
      return outerEnvironmentHeatFluxOnWallAreaWPerM2(boundaryTemperatureK);
    }

    /**
     * Resolves the environment coefficient at the live boundary temperature.
     *
     * @param boundaryTemperatureK outer-wall or lumped-wall temperature in K
     * @return outer-area environment coefficient in W/(m2 K)
     */
    private double environmentCoefficientWPerM2K(double boundaryTemperatureK) {
      if (usesCylindricalInsulation()) {
        return insulationConductanceWPerM2K;
      }
      return convectiveEnvironmentCoefficientWPerM2K(boundaryTemperatureK)
          + radiationCoefficientWPerM2K(boundaryTemperatureK);
    }

    private boolean hasMaterialGeometry() {
      return outerDiameterM > 0.0;
    }

    /**
     * Resolves the cylindrical area-basis diameter.
     *
     * @param defaultDiameterM pipe diameter in m for boundaries without explicit wall geometry
     * @return outer wall diameter for material geometry, otherwise the default diameter
     */
    private double heatTransferAreaDiameterM(double defaultDiameterM) {
      return hasMaterialGeometry() ? outerDiameterM : defaultDiameterM;
    }
  }

  /** Keep profile reads inexpensive without retaining per-cell thermodynamic systems between steps. */
  private static final class CellProfiles {
    private final double[] pressurePa;
    private final double[] temperatureK;
    private final PipeInternalConvection.Result[] internalConvection;

    private CellProfiles(CellState[] states) {
      pressurePa = new double[states.length];
      temperatureK = new double[states.length];
      internalConvection = states[0].internalConvection == null ? null
          : new PipeInternalConvection.Result[states.length];
      for (int cell = 0; cell < states.length; cell++) {
        pressurePa[cell] = states[cell].pressurePa;
        temperatureK[cell] = states[cell].temperatureK;
        if (internalConvection != null) {
          internalConvection[cell] = states[cell].internalConvection;
        }
      }
    }
  }

  private static final class CellState {
    private final double density;
    private final double momentum;
    private final double energy;
    private final double velocity;
    private final double pressurePa;
    private final double temperatureK;
    private final double soundSpeed;
    private final SystemInterface fluid;
    private final PipeInternalConvection.Result internalConvection;

    private CellState(double density, double momentum, double energy, double velocity, double pressurePa,
        double temperatureK, double soundSpeed, SystemInterface fluid,
        PipeInternalConvection.Result internalConvection) {
      this.density = density;
      this.momentum = momentum;
      this.energy = energy;
      this.velocity = velocity;
      this.pressurePa = pressurePa;
      this.temperatureK = temperatureK;
      this.soundSpeed = soundSpeed;
      this.fluid = fluid;
      this.internalConvection = internalConvection;
    }

    private boolean matches(double rho, double mom, double totalEnergy) {
      return Double.compare(density, rho) == 0 && Double.compare(momentum, mom) == 0
          && Double.compare(energy, totalEnergy) == 0;
    }

    private CellState reflected() {
      return new CellState(density, -momentum, energy, -velocity, pressurePa, temperatureK, soundSpeed, fluid,
          internalConvection);
    }
  }

  private static final class Flux {
    private final double mass;
    private final double momentum;
    private final double energy;

    private Flux(double mass, double momentum, double energy) {
      this.mass = mass;
      this.momentum = momentum;
      this.energy = energy;
    }
  }

  private static final class Step {
    private final double[] density;
    private final double[] momentum;
    private final double[] energy;
    private final double[] wallTemperatureK;
    private final double[] outerWallTemperatureK;
    private final double[] radialWallTemperatureK;
    private final double[] insulationTemperatureK;
    private final CellState[] states;
    private final CellState upstream;
    private final double upstreamMass;
    private final double upstreamEnergy;
    private final Flux outlet;
    private final double heatTransferJ;
    private final double gasWallHeatTransferJ;

    private Step(double[] density, double[] momentum, double[] energy, double[] wallTemperatureK,
        double[] outerWallTemperatureK, double[] radialWallTemperatureK, double[] insulationTemperatureK,
        CellState[] states, CellState upstream, double upstreamMass, double upstreamEnergy, Flux outlet,
        double heatTransferJ, double gasWallHeatTransferJ) {
      this.density = density;
      this.momentum = momentum;
      this.energy = energy;
      this.wallTemperatureK = wallTemperatureK;
      this.outerWallTemperatureK = outerWallTemperatureK;
      this.radialWallTemperatureK = radialWallTemperatureK;
      this.insulationTemperatureK = insulationTemperatureK;
      this.states = states;
      this.upstream = upstream;
      this.upstreamMass = upstreamMass;
      this.upstreamEnergy = upstreamEnergy;
      this.outlet = outlet;
      this.heatTransferJ = heatTransferJ;
      this.gasWallHeatTransferJ = gasWallHeatTransferJ;
    }
  }

  private static final class TransientBoundaryModel implements ReleaseFlowModel {
    private static final long serialVersionUID = 1L;

    @Override
    public String getModelId() {
      return "real-gas-pipe-decompression";
    }

    @Override
    public String getModelVersion() {
      return "1.11.0";
    }

    @Override
    public ReleaseFlowResult calculate(ReleaseFlowRequest request) {
      return ReleaseFlowResult.failure(this, true, "TRANSIENT_STATE_REQUIRED",
          "Use RealGasPipeDecompression through native process transient execution");
    }

    @Override
    public ReleaseModelEvidence getEvidence() {
      return new ReleaseModelEvidence("real-gas-pipe-decompression:1.11.0",
          Arrays.asList("ONE_DIMENSIONAL_PIPE", "SINGLE_EQUILIBRIUM_GAS", "EOS_PROPERTY_EVOLUTION",
              "TRANSIENT_LINE_PACKING", "OPTIONAL_LUMPED_UPSTREAM_GAS_VESSEL",
              "OPTIONAL_DISTRIBUTED_CONSTANT_U_HEAT_TRANSFER", "OPTIONAL_FINITE_CAPACITANCE_WALL",
              "OPTIONAL_CYLINDRICAL_LUMPED_MATERIAL_WALL", "OPTIONAL_TWO_NODE_RADIAL_MATERIAL_WALL",
              "OPTIONAL_MULTI_NODE_RADIAL_MATERIAL_WALL", "OPTIONAL_MASSLESS_CONSTANT_PROPERTY_CYLINDRICAL_INSULATION",
              "OPTIONAL_ONE_NODE_FINITE_CAPACITANCE_CYLINDRICAL_INSULATION",
              "OPTIONAL_MULTI_NODE_FINITE_CAPACITANCE_CYLINDRICAL_INSULATION",
              "OPTIONAL_PRESCRIBED_STEEL_INSULATION_CONTACT_RESISTANCE",
              "OPTIONAL_PREDICTIVE_SMOOTH_PIPE_INTERNAL_CONVECTION", "CONSERVATIVE_MASS_MOMENTUM_TOTAL_ENERGY",
              "MIXTURE_SOLID_RISK_ASSESSED"),
          Arrays.asList("NO_PREDICTIVE_EXTERNAL_FIRE_OR_AMBIENT_CORRELATION",
              "SMOOTH_FULLY_DEVELOPED_INTERNAL_FORCED_CONVECTION_ONLY",
              "NO_PREDICTIVE_CONTACT_RESISTANCE_OR_CONTACT_PRESSURE_MODEL",
              "NO_INSULATION_MOISTURE_AGING_PROPERTY_VARIATION_OR_JACKET_MODEL", "NO_PREDICTIVE_WALL_MATERIAL_DATABASE",
              "NO_PIPE_ELASTICITY", "NO_TWO_SIDED_RUPTURE", "NO_VESSEL_INTERNAL_WAVES_OR_PHASE_SEPARATION",
              "NO_MULTIPHASE_SLIP", "NO_SOLID_BEARING_FLOW", "NO_EXPERIMENTAL_QUALIFICATION"),
          Arrays.asList(
              new ReleaseModelEvidence.Record("real-gas-pipe-conservation", ReleaseModelEvidence.Type.CONSERVATION,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "EOS finite-volume line pack plus discharged mass and total energy close at every committed step",
                  false),
              new ReleaseModelEvidence.Record("real-gas-pipe-dilute-limit", ReleaseModelEvidence.Type.ANALYTICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "EOS wave and discharge results approach the perfect-gas implementation at dilute conditions", false),
              new ReleaseModelEvidence.Record("real-gas-pipe-refinement", ReleaseModelEvidence.Type.NUMERICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Discharged mass and closed-end pressure are checked under spatial refinement", false),
              new ReleaseModelEvidence.Record("real-gas-vessel-pipe-conservation",
                  ReleaseModelEvidence.Type.CONSERVATION,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Lumped upstream vessel plus pipe line pack plus discharge close mass and total energy", false),
              new ReleaseModelEvidence.Record("real-gas-vessel-pipe-refinement", ReleaseModelEvidence.Type.NUMERICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Vessel pressure and discharged mass are checked under CFL refinement and nearby vessel volumes",
                  false),
              new ReleaseModelEvidence.Record("real-gas-pipe-distributed-heat-conservation",
                  ReleaseModelEvidence.Type.CONSERVATION,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Pipe plus vessel plus discharge energy closes against accumulated distributed wall heat", false),
              new ReleaseModelEvidence.Record("real-gas-pipe-distributed-heat-refinement",
                  ReleaseModelEvidence.Type.NUMERICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Heating and cooling signs, zero-coefficient identity and CFL refinement are checked", false),
              new ReleaseModelEvidence.Record("real-gas-pipe-capacitive-wall-conservation",
                  ReleaseModelEvidence.Type.CONSERVATION,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Gas, wall, vessel and discharge energy close against prescribed environment heat", false),
              new ReleaseModelEvidence.Record("real-gas-pipe-capacitive-wall-refinement",
                  ReleaseModelEvidence.Type.NUMERICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Wall temperature and environment heat are checked under CFL refinement", false),
              new ReleaseModelEvidence.Record("real-gas-pipe-radial-insulation-refinement",
                  ReleaseModelEvidence.Type.NUMERICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Exact cylindrical equal-volume insulation meshes retain energy closure and show convergent environment heat under 2/4/8-node radial refinement",
                  false),
              new ReleaseModelEvidence.Record("real-gas-pipe-predictive-internal-convection",
                  ReleaseModelEvidence.Type.ANALYTICAL,
                  "Gnielinski (1976), International Chemical Engineering 16(2):359-368; src/test/java/neqsim/process/safety/release/PipeInternalConvectionTest.java",
                  "Externally published smooth-tube correlation with bounded laminar/transition implementation and independent hand calculations",
                  true),
              new ReleaseModelEvidence.Record("real-gas-pipe-cylindrical-wall-geometry",
                  ReleaseModelEvidence.Type.ANALYTICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Annular volume, outer-area conversion and fail-closed lumped Biot applicability are checked", false),
              new ReleaseModelEvidence.Record("real-gas-pipe-two-node-radial-wall",
                  ReleaseModelEvidence.Type.ANALYTICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Equal-volume annular nodes, cylindrical resistance, energy closure and timestep refinement are checked",
                  false),
              new ReleaseModelEvidence.Record("real-gas-pipe-multi-node-radial-wall",
                  ReleaseModelEvidence.Type.NUMERICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Exact cylindrical equal-volume steel meshes retain energy closure and show convergent heat transfer under 2/4/8-node radial refinement",
                  false),
              new ReleaseModelEvidence.Record("real-gas-pipe-cylindrical-insulation",
                  ReleaseModelEvidence.Type.ANALYTICAL,
                  "src/test/java/neqsim/process/safety/release/RealGasPipeDecompressionTest.java",
                  "Exact cylindrical resistance, massless and finite-capacitance surface balances, heat-flux reduction, energy closure and timestep refinement are checked",
                  false)));
    }
  }
}
