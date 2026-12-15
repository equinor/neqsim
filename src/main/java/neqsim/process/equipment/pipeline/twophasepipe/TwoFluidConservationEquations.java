package neqsim.process.equipment.pipeline.twophasepipe;

import static neqsim.util.util.ArrayUtils.copyMatrixArray;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.pipeline.twophasepipe.closure.BubbleSizeClosure;
import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator;
import neqsim.process.equipment.pipeline.twophasepipe.closure.GeometryCalculator.StratifiedPressureMoments;
import neqsim.process.equipment.pipeline.twophasepipe.closure.InterfacialFriction;
import neqsim.process.equipment.pipeline.twophasepipe.closure.OilWaterFlowRegimeDetector.OilWaterFlowRegime;
import neqsim.process.equipment.pipeline.twophasepipe.closure.SlugForceBalance;
import neqsim.process.equipment.pipeline.twophasepipe.closure.WallFriction;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.AUSMPlusFluxCalculator;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.AUSMPlusFluxCalculator.PhaseFlux;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.AUSMPlusFluxCalculator.PhaseState;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.DispersedBubbleDragSolver;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.DirectionalPhaseFaceFlux;
import neqsim.process.equipment.pipeline.twophasepipe.numerics.MUSCLReconstructor;
import neqsim.thermo.system.SystemInterface;

/**
 * Two-fluid conservation equations for transient multiphase pipe flow.
 *
 * <p>
 * Implements the spatial discretization of the two-fluid model equations:
 * </p>
 *
 * <h2>Conservation Equations</h2>
 * <ul>
 * <li><b>Gas Mass:</b> ∂/∂t(α_g·ρ_g·A) + ∂/∂x(α_g·ρ_g·v_g·A) = Γ_g</li>
 * <li><b>Liquid Mass:</b> ∂/∂t(α_L·ρ_L·A) + ∂/∂x(α_L·ρ_L·v_L·A) = Γ_L</li>
 * <li><b>Gas Momentum:</b> ∂/∂t(α_g·ρ_g·v_g·A) + ∂/∂x(α_g·ρ_g·v_g²·A) = -α_g·A·∂P/∂x - τ_wg·S_g - τ_i·S_i -
 * α_g·ρ_g·g·A·sin(θ)</li>
 * <li><b>Liquid Momentum:</b> ∂/∂t(α_L·ρ_L·v_L·A) + ∂/∂x(α_L·ρ_L·v_L²·A) = -α_L·A·∂P/∂x - τ_wL·S_L + τ_i·S_i -
 * α_L·ρ_L·g·A·sin(θ)</li>
 * <li><b>Total Energy:</b> phase total-enthalpy advection, wall heat transfer and gravitational work</li>
 * </ul>
 *
 * <h2>Variable Indices</h2>
 * <ul>
 * <li>0: Gas mass per length (α_g·ρ_g·A)</li>
 * <li>1, 2: Oil and water mass per length</li>
 * <li>3, 4, 5: Gas, oil and water momentum per length</li>
 * <li>6: Total energy per length, excluding gravitational potential</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class TwoFluidConservationEquations implements Serializable {

  private static final long serialVersionUID = 1L;
  private static final Logger logger = LogManager.getLogger(TwoFluidConservationEquations.class);
  private static final double GRAVITY = 9.81;
  /** Shared immutable-by-shape empty force ledger for the default-off hot path. */
  private static final double[][] EMPTY_PHASE_FORCE_MATRIX = new double[0][3];
  /** Largest number of resistance evaluations in one backward-Euler mean-cell friction solve. */
  private static final int MAXIMUM_IMPLICIT_FRICTION_ITERATIONS = 50;
  /** Relative change of the end-of-step phase velocities at which the implicit friction solve stops. */
  private static final double IMPLICIT_FRICTION_TOLERANCE = 1.0e-10;
  /** Largest number of bisections of the evaluation velocity after the fixed-point iteration did not converge. */
  private static final int MAXIMUM_IMPLICIT_FRICTION_BISECTIONS = 80;
  /** Largest number of bisections repeated with a new evaluation velocity of the phase that is not bisected. */
  private static final int MAXIMUM_IMPLICIT_FRICTION_SUBSTITUTIONS = 40;

  /**
   * Number of conservation equations (7 for three-phase with water-oil slip: gas mass, oil mass, water mass, gas
   * momentum, oil momentum, water momentum, energy).
   */
  public static final int NUM_EQUATIONS = 7;

  /** Index for gas mass. */
  public static final int IDX_GAS_MASS = 0;

  /** Index for oil mass (separate from water). */
  public static final int IDX_OIL_MASS = 1;

  /** Index for water mass (separate conservation equation). */
  public static final int IDX_WATER_MASS = 2;

  /** Index for gas momentum. */
  public static final int IDX_GAS_MOMENTUM = 3;

  /** Index for oil momentum (separate from water for slip). */
  public static final int IDX_OIL_MOMENTUM = 4;

  /** Index for water momentum (separate for water-oil slip). */
  public static final int IDX_WATER_MOMENTUM = 5;

  /** Index for energy. */
  public static final int IDX_ENERGY = 6;

  /** Legacy index for liquid momentum (for compatibility - uses oil momentum). */
  public static final int IDX_LIQUID_MOMENTUM = 4;

  // Closure models
  private WallFriction wallFriction;
  /** Opt-in liquid-wetted slug mechanical force allocation. */
  private boolean sharedSlugForceBalanceEnabled;
  /** Shared evaluator, lazily initialized for serialized legacy objects. */
  private SlugForceBalance sharedSlugForceBalance;

  private InterfacialFriction interfacialFriction;
  private FlowRegimeDetector flowRegimeDetector;
  private GeometryCalculator geometryCalc;
  /** Hard per-cell regime choices imposed only for one transactional active-set evaluation. */
  private transient PipeSection.FlowRegime[] frozenFlowRegimes;
  /** Free regime selected before any transactional hard-regime override. */
  private transient PipeSection.FlowRegime[] candidateFlowRegimes = new PipeSection.FlowRegime[0];
  /** Whether the free selection used continuous regime weights in each cell. */
  private transient boolean[] candidateRegimeBlended = new boolean[0];
  private EntrainmentDeposition entrainmentDeposition;
  private ThermodynamicCoupling thermodynamicCoupling;

  // Numerical methods
  private AUSMPlusFluxCalculator fluxCalculator;
  private MUSCLReconstructor reconstructor;

  /** Opt-in two-sided local Lax-Friedrichs operator for independently resolved internal phase faces. */
  private boolean rusanovInternalFluxEnabled;

  /** Internal face transport operator. */
  private enum InternalPhaseFlux {
    AUSM_PLUS, ACOUSTIC_RUSANOV, MATERIAL_RUSANOV
  }

  /** A null selector reads the original boolean from previously serialized pipes. */
  private volatile InternalPhaseFlux internalPhaseFlux;

  /** Pressure-gradient interpolation impulse in seconds; zero retains the original spatial operator. */
  private double pressureInterpolationTimeScale;

  /**
   * Set the time scale for conservative collocated pressure/velocity interpolation at internal faces.
   *
   * <p>
   * Each phase receives a face-velocity correction {@code -timeScale * gradientDefect / rhoFace}. The defect is the
   * compact cell-to-cell pressure gradient minus the interpolated cell gradients. It vanishes for constant and affine
   * pressure on nonuniform meshes. The arithmetic mean of the two densities is used when both cells contain the phase;
   * an absent phase's placeholder density does not determine the mobility. Corrected advection selects one donor for
   * mass, momentum and enthalpy, and the resulting face flux is shared by neighboring cells and their conservation
   * ledger. External boundary fluxes and pressure traction are unchanged.
   * </p>
   *
   * <p>
   * A caller using an unsplit theta method supplies {@code theta * dt} for the current attempted step, evaluates the
   * term at the same time level as all other fluxes, and restores it after a trial. This is a bounded transient
   * interpolation, without retained face-velocity history or a general hydrostatic reconstruction. Nonlinear density
   * stratification and source-balanced nonlinear pressure fields need separate qualification. Slug reconstruction and
   * the combined-liquid donor path are unsupported when the time scale is positive.
   * </p>
   *
   * @param timeScale finite nonnegative pressure impulse time in seconds; zero disables the correction
   */
  public void setPressureInterpolationTimeScale(double timeScale) {
    if (!Double.isFinite(timeScale) || timeScale < 0.0) {
      throw new IllegalArgumentException("Pressure interpolation time scale must be finite and nonnegative");
    }
    pressureInterpolationTimeScale = timeScale;
  }

  /** @return pressure interpolation impulse time in seconds, zero when disabled */
  public double getPressureInterpolationTimeScale() {
    return pressureInterpolationTimeScale;
  }

  /** Accepted tracked geometry; reconstruction never owns a second phase inventory. */
  private List<LagrangianSlugTracker.SlugBubbleUnit> conservativeSlugs = Collections.emptyList();

  /** Liquid pressure terms actually used at each numerical interface. */
  private double[][] interfacePhaseHoldup = new double[0][3];
  private double[][] interfacePhasePressure = new double[0][3];
  private TwoFluidSection reconstructedOutlet;
  private TwoFluidSection inletBoundaryState;
  private TwoFluidSection outletBoundaryState;
  /** Prescribed phase advection with pressure extrapolated from the current inlet cell. */
  private boolean inletPhaseFlowPrescribed;
  /** External pressure reservoir whose signed face speeds follow one-sided acoustic compatibility. */
  private boolean inletPressureDriven;
  private boolean inletClosed;
  private boolean outletClosed;

  /** Prescribed pressure at the external outlet face in Pa; NaN uses the outlet-cell pressure. */
  private double outletBoundaryPressure = Double.NaN;

  /**
   * Impose impermeable external faces independently of reconstructed subcell velocities.
   *
   * @param closeInlet true for a closed inlet
   * @param closeOutlet true for a closed outlet
   */
  public void setClosedBoundaries(boolean closeInlet, boolean closeOutlet) {
    inletClosed = closeInlet;
    outletClosed = closeOutlet;
  }

  /**
   * Prescribe pressure at the external outlet face without replacing the final cell pressure.
   *
   * <p>
   * The value contributes only to the outlet momentum traction. Phase mass and energy remain the signed or one-way
   * advective fluxes selected by the existing outlet policy. Pass {@link Double#NaN} to restore the cell-based
   * boundary, whose face pressure is the second-order extrapolation from the two outlet cells.
   * </p>
   *
   * @param pressure positive finite outlet-face pressure in Pa, or NaN for the cell-based pressure
   * @throws IllegalArgumentException if a finite pressure is not positive
   */
  public void setOutletBoundaryPressure(double pressure) {
    if (!Double.isNaN(pressure) && (!(pressure > 0.0) || !Double.isFinite(pressure))) {
      throw new IllegalArgumentException("Outlet boundary pressure must be positive and finite, or NaN");
    }
    outletBoundaryPressure = pressure;
  }

  /**
   * Get the prescribed external outlet-face pressure.
   *
   * @return pressure in Pa, or NaN when the outlet-cell pressure is used
   */
  public double getOutletBoundaryPressure() {
    return outletBoundaryPressure;
  }

  /**
   * Set an external inflow state without replacing the first finite-volume cell.
   *
   * <p>
   * This legacy boundary prescribes pressure traction as well as phase advection. For a phase-flow inlet paired with a
   * pressure outlet, use {@link #setInletPhaseFlowBoundaryState(TwoFluidSection)} instead.
   * </p>
   *
   * @param state prescribed inflow face state, or null for the cell-based boundary
   */
  public void setInletBoundaryState(TwoFluidSection state) {
    inletBoundaryState = state == null ? null : state.clone();
    inletPhaseFlowPrescribed = false;
    inletPressureDriven = false;
  }

  /**
   * Prescribe phase advection while extrapolating inlet pressure from the current finite-volume cell.
   *
   * <p>
   * Positive phase velocities use the supplied face area, holdups, densities and enthalpies for mass, advective
   * momentum and energy fluxes. Negative phase velocities instead use the first cell's area and donor properties. The
   * supplied pressure is ignored: pressure traction and its matching source use the current trial-cell pressure, area
   * and holdups on every residual evaluation. This supplies a phase-flow inlet without simultaneously imposing an
   * independent inlet pressure. The state is defensively copied. A closed inlet still carries no advected mass or
   * energy. Pass null to restore the cell-based boundary.
   * </p>
   *
   * @param state prescribed advective face state, or null for the cell-based boundary
   */
  public void setInletPhaseFlowBoundaryState(TwoFluidSection state) {
    inletBoundaryState = state == null ? null : state.clone();
    inletPhaseFlowPrescribed = state != null;
    inletPressureDriven = false;
  }

  /**
   * Supply a pressure reservoir whose phase velocities are resolved from acoustic compatibility.
   *
   * <p>
   * The external state owns pressure, composition, density and enthalpy for inflow, while the first finite-volume cell
   * owns outflow donor properties. At every residual evaluation, each phase face velocity is calculated from the
   * two-sided linear acoustic relation {@code u* = (Zext uext + Zcell ucell + Pext - Pcell) / (Zext + Zcell)}, with a
   * stationary external reservoir. This admits material when reservoir pressure exceeds cell pressure and permits
   * signed blowdown when the gradient reverses. The result is limited to the smaller finite acoustic speed because this
   * subsonic characteristic boundary is not an orifice or release model.
   * </p>
   *
   * @param state flashed external reservoir state, or {@code null}
   */
  public void setInletPressureBoundaryState(TwoFluidSection state) {
    inletBoundaryState = state == null ? null : state.clone();
    inletPhaseFlowPrescribed = false;
    inletPressureDriven = state != null;
  }

  /**
   * Supply an explicit external thermodynamic donor for reversed outlet flow.
   *
   * <p>
   * The supplied phase holdups, densities and enthalpies are used only when the corresponding outlet-cell phase
   * velocity points into the pipe. The interior velocity determines the signed face speed, while
   * {@link #setOutletBoundaryPressure(double)} remains the independent pressure-traction owner. Forward outflow keeps
   * the interior donor. Pass {@code null} to restore the legacy zero-gradient donor.
   * </p>
   *
   * @param state external donor state, or {@code null}
   */
  public void setOutletBoundaryState(TwoFluidSection state) {
    outletBoundaryState = state == null ? null : state.clone();
  }

  /** Obtain consistent inlet traction and source metadata without mutating the prescribed state. */
  private TwoFluidSection inletFaceState(TwoFluidSection inletCell) {
    if (inletClosed || inletBoundaryState == null) {
      return inletCell;
    }
    if (!inletPhaseFlowPrescribed) {
      return inletPressureDriven ? pressureDrivenInletFace(inletCell) : inletBoundaryState;
    }
    TwoFluidSection face = inletBoundaryState.clone();
    face.setPressure(inletCell.getPressure());
    return face;
  }

  /** Resolve signed pressure-reservoir face speeds without changing either donor state. */
  private TwoFluidSection pressureDrivenInletFace(TwoFluidSection inletCell) {
    TwoFluidSection face = inletBoundaryState.clone();
    face.setGasVelocity(acousticBoundaryVelocity(inletBoundaryState.getGasDensity(),
        inletBoundaryState.getGasSoundSpeed(), 0.0, inletCell.getGasDensity(), inletCell.getGasSoundSpeed(),
        inletCell.getGasVelocity(), inletBoundaryState.getPressure() - inletCell.getPressure()));
    double oilVelocity = acousticBoundaryVelocity(inletBoundaryState.getOilDensity(),
        inletBoundaryState.getOilSoundSpeed(), 0.0, inletCell.getOilDensity(), inletCell.getOilSoundSpeed(),
        inletCell.getOilVelocity(), inletBoundaryState.getPressure() - inletCell.getPressure());
    double waterVelocity = acousticBoundaryVelocity(inletBoundaryState.getWaterDensity(),
        inletBoundaryState.getWaterSoundSpeed(), 0.0, inletCell.getWaterDensity(), inletCell.getWaterSoundSpeed(),
        inletCell.getWaterVelocity(), inletBoundaryState.getPressure() - inletCell.getPressure());
    face.setOilVelocity(oilVelocity);
    face.setWaterVelocity(waterVelocity);
    double liquidHoldup = inletBoundaryState.getOilHoldup() + inletBoundaryState.getWaterHoldup();
    face.setLiquidVelocity(
        liquidHoldup > 0.0
            ? (inletBoundaryState.getOilHoldup() * oilVelocity + inletBoundaryState.getWaterHoldup() * waterVelocity)
                / liquidHoldup
            : 0.0);
    return face;
  }

  /** Return the subsonic acoustic face speed for one phase. */
  private static double acousticBoundaryVelocity(double externalDensity, double externalSoundSpeed,
      double externalVelocity, double cellDensity, double cellSoundSpeed, double cellVelocity, double pressureJump) {
    double externalImpedance = acousticImpedance(externalDensity, externalSoundSpeed);
    double cellImpedance = acousticImpedance(cellDensity, cellSoundSpeed);
    double speed = (externalImpedance * externalVelocity + cellImpedance * cellVelocity + pressureJump)
        / (externalImpedance + cellImpedance);
    double acousticLimit = Math.min(externalSoundSpeed, cellSoundSpeed);
    if (!Double.isFinite(speed) || !(acousticLimit > 0.0) || !Double.isFinite(acousticLimit)) {
      throw new IllegalStateException("Pressure-driven inlet requires finite positive phase acoustic impedance");
    }
    return Math.max(-acousticLimit, Math.min(acousticLimit, speed));
  }

  /** Return positive finite acoustic impedance or fail before a nonphysical boundary flux is evaluated. */
  private static double acousticImpedance(double density, double soundSpeed) {
    double impedance = density * soundSpeed;
    if (!(impedance > 0.0) || !Double.isFinite(impedance)) {
      throw new IllegalStateException("Pressure-driven inlet requires finite positive phase acoustic impedance");
    }
    return impedance;
  }

  /**
   * Pressure at the external inlet face used for traction and the matching holdup-gradient source.
   *
   * <p>
   * A legacy inlet state with its own pressure keeps that pressure, and a phase-flow inlet keeps its documented
   * trial-cell pressure. The cell-based inlet uses the second-order extrapolation from the two inlet cells: the
   * inlet-cell centre pressure would give the inlet cell only half of its pressure force while it carries the full
   * gravity and friction of the cell. On an undulating liquid line that deficit (0.4 bar on a 100 m cell at 6 degrees)
   * seeded an odd-even velocity mode in the first transient step.
   * </p>
   *
   * Explicitly closed faces instead use local mechanical wall compatibility and ignore external donor states.
   *
   * @param sections current stage state
   * @return inlet-face pressure in Pa
   */
  private double inletFacePressure(TwoFluidSection[] sections) {
    if (inletClosed) {
      return closedWallPressure(sections[0], -1.0);
    }
    if (inletBoundaryState != null) {
      return inletPhaseFlowPrescribed ? sections[0].getPressure() : inletBoundaryState.getPressure();
    }
    return extrapolatedFacePressure(sections[0], sections.length > 1 ? sections[1] : null);
  }

  /**
   * Evaluate the currently configured inlet-face pressure without changing state or diagnostics.
   *
   * <p>
   * Event schedulers use this value to start a pressure ramp continuously from the accepted face traction. In
   * particular, a closed inclined boundary generally differs from the adjacent cell-centre pressure by a hydrostatic
   * half-cell head.
   * </p>
   *
   * @param sections accepted physical pipe cells
   * @return inlet-face pressure in Pa
   */
  public double getInletFacePressure(TwoFluidSection[] sections) {
    if (sections == null || sections.length == 0 || sections[0] == null) {
      throw new IllegalArgumentException("Inlet-face pressure requires at least one physical pipe cell");
    }
    return inletFacePressure(sections);
  }

  /**
   * Pressure at the external outlet face used for traction and the matching holdup-gradient source.
   *
   * @param sections current stage state
   * @param boundary outlet boundary section (reconstructed when slugs are tracked)
   * @return outlet-face pressure in Pa
   */
  private double outletFacePressure(TwoFluidSection[] sections, TwoFluidSection boundary) {
    if (outletClosed) {
      return closedWallPressure(boundary, 1.0);
    }
    if (!Double.isNaN(outletBoundaryPressure)) {
      return outletBoundaryPressure;
    }
    int n = sections.length;
    return extrapolatedFacePressure(boundary, n > 1 ? sections[n - 2] : null);
  }

  /**
   * Pressure traction at an impermeable face with local hydrostatic wall compatibility.
   *
   * <p>
   * A rigid wall has zero normal advective flux. Its pressure gradient balances the local mixture body force;
   * conservative phase masses supply the same inertia used by the gravity source. This half-cell reconstruction leaves
   * horizontal closed-wall pressure unchanged. It is not a general interior hydrostatic reconstruction, and does not
   * assert that phases of different density can remain stationary with a common axial pressure.
   * </p>
   *
   * @param section adjacent cell or conservative subcell boundary
   * @param direction minus one for the inlet, plus one for the outlet
   * @return finite positive wall-face pressure in Pa
   * @throws IllegalStateException if the mechanical wall state is inadmissible
   */
  private static double closedWallPressure(TwoFluidSection section, double direction) {
    double mass = section.getGasMassPerLength() + section.getOilMassPerLength() + section.getWaterMassPerLength();
    double area = section.getArea();
    double length = section.getLength();
    double pressure = section.getPressure();
    if (!Double.isFinite(mass) || mass < 0.0 || !Double.isFinite(area) || !(area > 0.0) || !Double.isFinite(length)
        || !(length > 0.0)) {
      throw new IllegalStateException("Closed-wall pressure requires admissible conservative inertia and geometry");
    }
    double wall = pressure - direction * 0.5 * length * GRAVITY * Math.sin(section.getInclination()) * mass / area;
    if (!Double.isFinite(wall) || !(wall > 0.0)) {
      throw new IllegalStateException("Closed-wall hydrostatic pressure must be finite and positive");
    }
    return wall;
  }

  /**
   * Second-order extrapolation of the cell-centre pressure to the external face of an end cell.
   *
   * @param end the boundary cell
   * @param neighbour its interior neighbour, or null when the mesh has one cell
   * @return face pressure in Pa, never below one tenth of the cell pressure
   */
  private static double extrapolatedFacePressure(TwoFluidSection end, TwoFluidSection neighbour) {
    double pEnd = end.getPressure();
    if (neighbour == null) {
      return pEnd;
    }
    double distance = 0.5 * (end.getLength() + neighbour.getLength());
    if (!(distance > 0.0) || !Double.isFinite(pEnd) || !Double.isFinite(neighbour.getPressure())) {
      return pEnd;
    }
    double gradientTowardsNeighbour = (neighbour.getPressure() - pEnd) / distance;
    double face = pEnd - 0.5 * end.getLength() * gradientTowardsNeighbour;
    return Double.isFinite(face) ? Math.max(0.1 * pEnd, face) : pEnd;
  }

  /**
   * Select accepted geometry for conservative slug/film face reconstruction.
   *
   * @param slugs tracked geometry, or null to disable reconstruction
   */
  public void setConservativeSlugs(List<LagrangianSlugTracker.SlugBubbleUnit> slugs) {
    conservativeSlugs = slugs == null ? Collections.emptyList() : new java.util.ArrayList<>(slugs);
  }

  // Settings
  private boolean includeEnergyEquation = true;
  private boolean includeMassTransfer = false;
  private double massTransferRelaxationTime = 30.0;
  private double massTransferCoefficient = 0.01; // kg/(m³·s·Pa)

  /** Enable heat transfer to surroundings. */
  private boolean enableHeatTransfer = false;

  /** Surface temperature for heat transfer (K). */
  private double surfaceTemperature = 288.15;

  /** Heat transfer coefficient (W/(m²·K)). */
  private double heatTransferCoefficient = 0.0;

  /**
   * Enable water-oil velocity slip (7-equation model). When true, oil and water have separate momentum equations
   * allowing different velocities.
   */
  private boolean enableWaterOilSlip = true;

  /**
   * Enable the non-conservative holdup-gradient momentum term, including the interfacial pressure correction that keeps
   * the two-fluid system hyperbolic.
   *
   * <p>
   * Off by default. The term removes the sustained phase backflow and the unbounded liquid packing that liquid-rich
   * lines otherwise show, but it is acoustic in scale and is evaluated explicitly, so it needs a CFL number near 0.05
   * rather than the default 0.5. Enabling it without also tightening the CFL diverges. Completing it means folding the
   * term into the implicit pressure solve of the IMEX integrator.
   * </p>
   */
  private boolean enableInterfacialPressure = false;

  /** Apply consistent phase pressure forces independently of the optional Bestion stabilization. */
  private boolean consistentPhasePressureEnabled;

  /** Add opt-in circular-stratified cross-sectional pressure moments to phase traction and work. */
  private boolean stratifiedHydrostaticPressureMomentsEnabled;

  /** Whether the Bestion stabilizer is handled by the time integrator instead of the explicit RHS. */
  private boolean implicitInterfacialPressure = false;

  /**
   * Interfacial pressure coefficient delta in the Bestion closure. The two-fluid system has real characteristics for
   * delta greater than or equal to one; a value slightly above one leaves margin. Reference: Bestion, D. (1990), "The
   * physical closure laws in the CATHARE code", Nuclear Engineering and Design 124, 229-245.
   */
  private double interfacialPressureCoefficient = 1.2;

  /**
   * Whether the transmissive outlet has had to suppress a reversed phase velocity.
   *
   * <p>
   * Sticky once set, so a caller can ask after a sequence of steps. Cleared with {@link #clearOutletBackflowClamped()}.
   * </p>
   */
  private boolean outletBackflowClamped = false;

  /** Allow a zero-gradient pressure outlet to carry a phase back into the domain. */
  private boolean allowOutletPhaseBackflow = false;

  /** Retain oil and water at a gas-only pressure outlet while leaving gas transmissive. */
  private boolean gasOnlyOutletTakeoff = false;

  /** Interface gas holdup used by the pressure part of the momentum flux, one per interface. */
  private double[] interfaceGasHoldup = new double[0];

  /** Interface liquid holdup used by the pressure part of the momentum flux, one per interface. */
  private double[] interfaceLiquidHoldup = new double[0];

  /** Interface pressure used by the pressure part of the momentum flux, one per interface. */
  private double[] interfacePressure = new double[0];

  /** Well-balanced pressure correction applied at each internal face, in Pa. */
  private double[] hydrostaticFacePressureCorrection = new double[0];

  /**
   * Gas-face pressure construction diagnostics: base pressure, hydrostatic correction, interpolation velocity,
   * pressure-gradient defect, left/right gas holdup and left/right cell pressure.
   */
  private double[][] gasFacePressureComponents = new double[0][8];

  /** Signed circular-stratified pressure force at each internal face, indexed by gas/oil/water. */
  private double[][] interfaceStratifiedPressureForce = EMPTY_PHASE_FORCE_MATRIX;

  /** Signed circular-stratified pressure force at inlet/outlet, indexed by gas/oil/water. */
  private double[][] boundaryStratifiedPressureForce = EMPTY_PHASE_FORCE_MATRIX;

  /**
   * Enable virtual mass force term in momentum equations. The virtual mass force accounts for the inertia of the
   * displaced phase during rapid acceleration/deceleration. Reference: Drew, D.A. and Lahey, R.T. (1987), "The virtual
   * mass and lift force on a sphere in rotating and straining inviscid flow", Int. J. Multiphase Flow.
   */
  private boolean enableVirtualMassForce = false;

  /**
   * Virtual mass coefficient. For spherical bubbles/droplets, C_vm = 0.5 (theoretical). Values 0.3-0.7 are common in
   * practice.
   */
  private double virtualMassCoefficient = 0.5;

  /** Treat corrected bubble drag with a conservative local implicit source step when opted in. */
  private boolean enableStiffBubbleDrag = false;

  /** Retained timestep setting for source compatibility with existing callers. */
  private double dt = 0.01;

  /**
   * Per-cell phase momentum forces, N/m in gas/oil/water order, that make the steady handoff a fixed point of the
   * transient operator; null when not calibrated.
   */
  private double[][] steadyMomentumCorrection;

  /** Phase momenta per length at calibration, kg/s, retained for diagnostics. */
  private double[][] steadyMomentumReference;

  /** Flow regime of each cell at calibration; the correction only holds while a cell keeps it. */
  private PipeSection.FlowRegime[] steadyMomentumRegime;

  /**
   * Oil-water regime of each cell at calibration; the relative oil-water part of the correction only holds while a cell
   * keeps it. Null entries mean that no oil-water closure was active. Every access is synchronized; the array is
   * replaced whole and never mutated after calibration.
   */
  private OilWaterFlowRegime[] steadyMomentumOilWaterRegime;

  /** Multiplier applied to the calibrated correction, set by the owner from the boundary flow. */
  private double steadyMomentumCorrectionScale = 1.0;

  /**
   * Set the multiplier of the steady-consistency correction.
   *
   * <p>
   * The owner scales it with the square of the inlet flow relative to calibration, as a friction force scales. A global
   * factor is used deliberately: scaling with the local phase momentum makes a correction that drives a phase grow with
   * that phase's own velocity, which is positive feedback and ran a turndown case away.
   * </p>
   *
   * @param scale finite nonnegative multiplier
   */
  public void setSteadyMomentumCorrectionScale(double scale) {
    steadyMomentumCorrectionScale = Double.isFinite(scale) && scale >= 0.0 ? scale : 1.0;
  }

  /**
   * Calibrate a steady-consistency correction so the supplied steady state is a fixed point of this operator.
   *
   * <p>
   * The steady solver and the transient operator use different mechanical closures, so the converged steady holdup and
   * slip do not in general satisfy the transient phase momentum balances: evaluated at the handoff, a liquid-loaded
   * slug state accelerated its gas at about -12 m/s2 and its oil at +1.6 m/s2, draining half the line inventory within
   * an hour at constant boundaries. This stores the negative of each phase momentum rate as a force per length, applied
   * with the multiplier set by {@link #setSteadyMomentumCorrectionScale(double)}. The force is the residual of one
   * regime's closures, so a cell drops it once its flow regime differs from the regime at calibration.
   * </p>
   *
   * <p>
   * The oil and water forces also contain a relative part that balances the oil-water drag closure at calibration. That
   * drag changes by orders of magnitude between a dispersed and a stratified oil-water regime, so once a cell's
   * oil-water regime differs from calibration only the combined liquid force is retained, partitioned by the current
   * oil and water masses. Keeping the relative part after the drag it balanced has gone drives an unbalanced oil-water
   * counterflow (equinor/neqsim#5046).
   * </p>
   *
   * @param sections steady sections; the caller must pass defensive copies
   * @param dx representative cell size in m
   */
  public synchronized void calibrateSteadyMomentumCorrection(TwoFluidSection[] sections, double dx) {
    steadyMomentumCorrection = null;
    steadyMomentumReference = null;
    steadyMomentumRegime = null;
    steadyMomentumOilWaterRegime = null;
    double[][] rates = calcRHSTransactional(sections, dx);
    double[][] correction = new double[sections.length][3];
    double[][] reference = new double[sections.length][3];
    PipeSection.FlowRegime[] regimes = new PipeSection.FlowRegime[sections.length];
    OilWaterFlowRegime[] oilWaterRegimes = new OilWaterFlowRegime[sections.length];
    int[] momentumIndex = {IDX_GAS_MOMENTUM, IDX_OIL_MOMENTUM, IDX_WATER_MOMENTUM};
    for (int cell = 0; cell < sections.length; cell++) {
      double[] state = sections[cell].getStateVector();
      regimes[cell] = sections[cell].getFlowRegime();
      oilWaterRegimes[cell] = sections[cell].getOilWaterFlowRegime();
      for (int phase = 0; phase < 3; phase++) {
        double rate = rates[cell][momentumIndex[phase]];
        reference[cell][phase] = state[momentumIndex[phase]];
        correction[cell][phase] = Double.isFinite(rate) && state[phase] > 0.0 ? -rate : 0.0;
      }
    }
    steadyMomentumCorrection = correction;
    steadyMomentumReference = reference;
    steadyMomentumRegime = regimes;
    steadyMomentumOilWaterRegime = oilWaterRegimes;
    steadyMomentumCorrectionScale = 1.0;
  }

  /** Remove any steady-consistency momentum correction. */
  public synchronized void clearSteadyMomentumCorrection() {
    steadyMomentumCorrection = null;
    steadyMomentumReference = null;
    steadyMomentumRegime = null;
    steadyMomentumOilWaterRegime = null;
  }

  /** @return whether a steady-consistency momentum correction is active */
  public boolean hasSteadyMomentumCorrection() {
    return steadyMomentumCorrection != null;
  }

  /**
   * Add the calibrated steady-consistency force to the phase momentum rates.
   *
   * @param sections current sections
   * @param dUdt rates to update in place
   */
  private void applySteadyMomentumCorrection(TwoFluidSection[] sections, double[][] dUdt) {
    if (steadyMomentumCorrection == null || steadyMomentumCorrection.length != sections.length) {
      return;
    }
    int[] momentumIndex = {IDX_GAS_MOMENTUM, IDX_OIL_MOMENTUM, IDX_WATER_MOMENTUM};
    OilWaterFlowRegime[] oilWaterRegimes = calibratedOilWaterRegimes();
    for (int cell = 0; cell < sections.length; cell++) {
      if (steadyMomentumRegime != null && sections[cell].getFlowRegime() != steadyMomentumRegime[cell]) {
        continue;
      }
      double[] state = sections[cell].getStateVector();
      double[] correction = steadyMomentumCorrection[cell].clone();
      if (oilWaterRegimes != null && oilWaterRegimes.length == sections.length
          && sections[cell].getOilWaterFlowRegime() != oilWaterRegimes[cell]) {
        correction = retainCombinedLiquidCorrection(correction, state);
      }
      for (int phase = 0; phase < 3; phase++) {
        if (correction[phase] == 0.0 || state[phase] <= 0.0) {
          continue;
        }
        dUdt[cell][momentumIndex[phase]] += correction[phase] * steadyMomentumCorrectionScale;
      }
    }
  }

  /**
   * Get the oil-water regimes recorded at calibration.
   *
   * @return calibrated oil-water regime per cell, or null when not calibrated; the caller must not modify it
   */
  private synchronized OilWaterFlowRegime[] calibratedOilWaterRegimes() {
    return steadyMomentumOilWaterRegime;
  }

  /**
   * Remove the relative oil-water part of a calibrated correction and keep the combined liquid force.
   *
   * <p>
   * The combined liquid force is partitioned by the current oil and water masses, which gives both liquids the same
   * correction acceleration. Gas is unchanged. A cell without both liquids keeps its correction unchanged.
   * </p>
   *
   * @param correction calibrated gas, oil and water forces in N/m
   * @param state current conservative state
   * @return corrected gas, oil and water forces in N/m
   */
  static double[] retainCombinedLiquidCorrection(double[] correction, double[] state) {
    double oilMass = state[IDX_OIL_MASS];
    double waterMass = state[IDX_WATER_MASS];
    if (!(oilMass > 0.0) || !(waterMass > 0.0)) {
      return correction;
    }
    double liquidForce = correction[1] + correction[2];
    double[] split = partitionLiquidMixtureForce(liquidForce, oilMass, waterMass);
    return new double[] {correction[0], split[0], split[1]};
  }

  /** Most recent phase-resolved boundary and source rates calculated by {@link #calcRHS}. */
  private MassBalanceRate lastMassBalanceRate = new MassBalanceRate(new double[3], new double[3], new double[3]);

  /** Phase-resolved face mass flows from the most recent {@link #calcRHS} evaluation. */
  private double[][] lastPhaseMassFaceFluxes = new double[0][3];

  /** Total-energy flow at each face from the most recent {@link #calcRHS} evaluation. */
  private double[] lastEnergyFaceFluxes = new double[0];

  /** Gas/oil/water energy flow at the inlet and outlet faces from the most recent evaluation. */
  private double[][] lastBoundaryPhaseEnergyFluxes = new double[0][3];

  /** Gas/oil/water total momentum flow at the inlet and outlet faces from the most recent evaluation. */
  private double[][] lastBoundaryPhaseMomentumFluxes = new double[0][3];

  /** Gas/oil/water pressure traction at the inlet and outlet faces from the most recent evaluation. */
  private double[][] lastBoundaryPhasePressureForces = new double[0][3];

  /** Transactional directional mass/momentum decomposition at internal faces. */
  private DirectionalPhaseFaceFlux[][] lastDirectionalPhaseFaceFluxes = new DirectionalPhaseFaceFlux[0][3];

  /** Phase-resolved cell source rates from the most recent {@link #calcRHS} evaluation. */
  private double[][] lastPhaseMassSourcesPerLength = new double[0][3];
  private boolean momentumForceDiagnosticsEnabled;
  private boolean conservativeSlugForceIntegrationEnabled;

  /** Frozen-resistance conservative wall, gas/liquid and oil/water source integration. */
  private boolean conservativeFrictionEnabled;

  private double[][] lastMomentumSourceForcesPerLength = new double[0][6];

  /**
   * Interfacial-pressure, virtual-mass and steady-correction momentum rates from the most recent evaluation.
   */
  private double[][] lastPressureCouplingMomentumRatesPerLength = new double[0][9];

  /**
   * Select volume-weighted slug-body and annular-film mechanical forces for conservative tracked geometry.
   *
   * @param enabled true to use reconstructed velocities and wetted geometry in friction sources
   */
  public void setConservativeSlugForceIntegrationEnabled(boolean enabled) {
    conservativeSlugForceIntegrationEnabled = enabled;
  }

  /** @return whether subcell mechanical-force integration is enabled */
  public boolean isConservativeSlugForceIntegrationEnabled() {
    return conservativeSlugForceIntegrationEnabled;
  }

  /**
   * Determine whether a marker body occupies any part of a cell, including fully covered cells.
   *
   * @param section accepted cell geometry
   * @return whether the tracked subcell friction update owns this cell
   */
  public boolean hasConservativeSlugCoverage(TwoFluidSection section) {
    return conservativeSlugForceIntegrationEnabled && conservativeSlugs != null && !conservativeSlugs.isEmpty()
        && SlugFilmCoupling.reconstruct(section, conservativeSlugs).getBodyFraction() > 0.0;
  }

  /**
   * Evaluate the geometry-resolved friction contribution without changing the cell or its phase inventories.
   *
   * @param section mean cell state
   * @return signed gas wall, liquid wall, gas interface, liquid interface in N/m, or null without active geometry
   */
  double[] conservativeSlugForces(TwoFluidSection section) {
    if (!conservativeSlugForceIntegrationEnabled || conservativeSlugs == null || conservativeSlugs.isEmpty()) {
      return null;
    }
    SlugFilmCoupling.Reconstruction split = SlugFilmCoupling.reconstruct(section, conservativeSlugs);
    if (!split.isActive() && !(split.getBodyFraction() > 0.0)) {
      return null;
    }
    TwoFluidSection[] states = split.isActive() ? new TwoFluidSection[] {split.getBodyState(), split.getFilmState()}
        : new TwoFluidSection[] {section.clone()};
    double[] weights = split.isActive() ? new double[] {split.getBodyFraction(), 1.0 - split.getBodyFraction()}
        : new double[] {1.0};
    double[] forces = new double[4];
    for (int part = 0; part < states.length; part++) {
      TwoFluidSection state = states[part];
      Map<PipeSection.FlowRegime, Double> regimeWeights = state.getRegimeWeights();
      if (split.isActive()) {
        // Reconstructed geometry owns the subcell closure. Do not reclassify it using the cell-average flow map.
        state.setRegimeWeights(null);
        state.setFlowRegime(part == 0 ? PipeSection.FlowRegime.SLUG : PipeSection.FlowRegime.ANNULAR);
        regimeWeights = null;
      }
      WallFriction.WallFrictionResult wall = calculateWallFriction(state, regimeWeights);
      InterfacialFriction.InterfacialFrictionResult drag = calculateInterfacialFriction(state, regimeWeights);
      forces[0] -= weights[part] * (state.getGasHoldup() > 0.0 ? wall.gasWallForcePerLength : 0.0);
      forces[1] -= weights[part] * (state.getLiquidHoldup() > 0.0 ? wall.liquidWallForcePerLength : 0.0);
      if (state.getGasHoldup() > 0.0 && state.getLiquidHoldup() > 0.0) {
        forces[2] -= weights[part] * drag.interfacialShear * drag.interfacialAreaPerLength;
      }
    }
    forces[3] = -forces[2];
    return forces;
  }

  /**
   * Advance reconstructed friction implicitly, preserving phase masses and total energy. Wall resistance is solved in
   * each phase velocity, or by a coupled frozen-resistance solve for proportional mixture wall laws. Interface drag is
   * solved in slip velocity at fixed total momentum. Scalar roots are bracketed by the old velocity and zero. When
   * mean-cell friction splitting is enabled, it advances only cells outside the tracked body. Each cell uses one wall
   * and gas/liquid friction update.
   *
   * @param state conservative predictor
   * @param sections geometry and thermophysical state
   * @param dt source interval in seconds
   * @return new conservative state, or the input reference when the option is disabled
   */
  public double[][] applyConservativeSlugFriction(double[][] state, TwoFluidSection[] sections, double dt) {
    return applyConservativeSlugFriction(state, sections, dt, null);
  }

  /**
   * Advance friction in cells whose momentum source was not integrated inside transport.
   *
   * @param state conservative predictor
   * @param sections cell geometry and thermophysical state
   * @param dt source interval in seconds
   * @param coupledCells cells whose friction was already integrated, or null for the complete grid
   * @return updated conservative state
   */
  public double[][] applyConservativeSlugFriction(double[][] state, TwoFluidSection[] sections, double dt,
      boolean[] coupledCells) {
    if (coupledCells != null && (state == null || coupledCells.length != state.length)) {
      throw new IllegalArgumentException("Cell friction ownership must match the grid");
    }
    if (!conservativeSlugForceIntegrationEnabled) {
      return state;
    }
    if (coupledCells == null && (conservativeSlugs == null || conservativeSlugs.isEmpty())) {
      return conservativeFrictionEnabled ? applyMeanCellFriction(state, sections, dt) : state;
    }
    if (state == null || sections == null || state.length != sections.length || !Double.isFinite(dt) || dt < 0.0) {
      throw new IllegalArgumentException("Tracked friction requires matching cells and a finite nonnegative interval");
    }
    if (dt == 0.0) {
      return state;
    }
    double[][] result = new double[state.length][];
    for (int cell = 0; cell < state.length; cell++) {
      result[cell] = state[cell].clone();
      if (coupledCells != null && coupledCells[cell]) {
        continue;
      }
      if (conservativeSlugs == null || conservativeSlugs.isEmpty()) {
        if (conservativeFrictionEnabled) {
          result[cell] = advanceMeanCellFriction(state[cell], sections[cell], dt);
        }
        continue;
      }
      TwoFluidSection mean = sections[cell].clone();
      mean.setStateVector(state[cell]);
      mean.extractPrimitiveVariables();
      SlugFilmCoupling.Reconstruction split = SlugFilmCoupling.reconstruct(mean, conservativeSlugs);
      if (!split.isActive()) {
        if (split.getBodyFraction() > 0.0) {
          // Legacy primitive recovery can retain a previous velocity for a positive trace phase.
          setConservativeDragVelocities(mean, state[cell]);
          integrateSubcellFriction(mean, dt, mean.getRegimeWeights());
          double[] advanced = mean.getStateVector();
          for (int phase = 0; phase < 3; phase++) {
            result[cell][phase + 3] = advanced[phase + 3];
          }
        } else if (conservativeFrictionEnabled) {
          result[cell] = advanceMeanCellFriction(state[cell], sections[cell], dt);
        }
        continue;
      }
      TwoFluidSection[] parts = {split.getBodyState(), split.getFilmState()};
      double weight = split.getBodyFraction();
      for (int part = 0; part < 2; part++) {
        parts[part].setRegimeWeights(null);
        parts[part].setFlowRegime(part == 0 ? PipeSection.FlowRegime.SLUG : PipeSection.FlowRegime.ANNULAR);
        integrateSubcellFriction(parts[part], dt, null);
      }
      for (int phase = 0; phase < 3; phase++) {
        result[cell][phase + 3] = weight * parts[0].getStateVector()[phase + 3]
            + (1.0 - weight) * parts[1].getStateVector()[phase + 3];
      }
    }
    return result;
  }

  /** Solve passive wall and interface friction in a frozen subcell without an explicit stiffness limit. */
  private void integrateSubcellFriction(TwoFluidSection state, double dt,
      Map<PipeSection.FlowRegime, Double> regimeWeights) {
    double gasMass = state.getGasMassPerLength();
    double liquidMass = state.getOilMassPerLength() + state.getWaterMassPerLength();
    double gasVelocity = state.getGasVelocity();
    double liquidVelocity = state.getLiquidVelocity();
    WallFriction.WallFrictionResult initialWall = calculateWallFriction(state, regimeWeights);
    double alphaL = state.getLiquidHoldup();
    double alphaG = 1.0 - alphaL;
    double gasWeight = initialWall.gasMixtureResistance * alphaL;
    double liquidWeight = initialWall.liquidMixtureResistance * alphaG;
    // The homogeneous wall law is passive as a coupled source, but its force need not vanish at zero phase speed.
    // Restrict this correction to proportional mixture resistance; other native wall laws retain their treatment.
    if (gasWeight > 0.0 && liquidWeight > 0.0
        && Math.abs(gasWeight - liquidWeight) <= 64.0 * Math.ulp(Math.max(gasWeight, liquidWeight))) {
      double[] momentum = solveConservativeBulkFriction(new double[] {gasMass, liquidMass},
          new double[] {gasMass * gasVelocity, liquidMass * liquidVelocity}, initialWall, alphaL, 0.0, dt);
      gasVelocity = gasMass > 0.0 ? momentum[0] / gasMass : 0.0;
      liquidVelocity = liquidMass > 0.0 ? momentum[1] / liquidMass : 0.0;
      state.setGasVelocity(gasVelocity);
      state.setLiquidVelocity(liquidVelocity);
    } else {
      for (int phase = 0; phase < 2; phase++) {
        double mass = phase == 0 ? gasMass : liquidMass;
        double old = phase == 0 ? gasVelocity : liquidVelocity;
        if (mass <= 0.0 || old == 0.0) {
          continue;
        }
        double low = Math.min(0.0, old);
        double high = Math.max(0.0, old);
        for (int iteration = 0; iteration < 50; iteration++) {
          double trial = 0.5 * (low + high);
          if (phase == 0) {
            state.setGasVelocity(trial);
          } else {
            state.setLiquidVelocity(trial);
          }
          WallFriction.WallFrictionResult wall = calculateWallFriction(state, regimeWeights);
          double resistance = phase == 0 ? wall.gasWallForcePerLength : wall.liquidWallForcePerLength;
          double residual = mass * (trial - old) + dt * resistance;
          if (!Double.isFinite(residual)) {
            throw new IllegalStateException("Nonfinite subcell friction residual");
          }
          if (residual > 0.0) {
            high = trial;
          } else {
            low = trial;
          }
        }
        if (phase == 0) {
          gasVelocity = 0.5 * (low + high);
          state.setGasVelocity(gasVelocity);
        } else {
          liquidVelocity = 0.5 * (low + high);
          state.setLiquidVelocity(liquidVelocity);
        }
      }
    }
    if (gasMass > 0.0 && liquidMass > 0.0) {
      double oldSlip = gasVelocity - liquidVelocity;
      double totalMomentum = gasMass * gasVelocity + liquidMass * liquidVelocity;
      double meanVelocity = totalMomentum / (gasMass + liquidMass);
      double low = Math.min(0.0, oldSlip);
      double high = Math.max(0.0, oldSlip);
      for (int iteration = 0; iteration < 50; iteration++) {
        double trial = 0.5 * (low + high);
        state.setGasVelocity(meanVelocity + liquidMass / (gasMass + liquidMass) * trial);
        state.setLiquidVelocity(meanVelocity - gasMass / (gasMass + liquidMass) * trial);
        InterfacialFriction.InterfacialFrictionResult drag = calculateInterfacialFriction(state, regimeWeights);
        double force = drag.interfacialShear * drag.interfacialAreaPerLength;
        double residual = trial - oldSlip + dt * (1.0 / gasMass + 1.0 / liquidMass) * force;
        if (!Double.isFinite(residual)) {
          throw new IllegalStateException("Nonfinite subcell friction residual");
        }
        if (residual > 0.0) {
          high = trial;
        } else {
          low = trial;
        }
      }
      double slip = 0.5 * (low + high);
      gasVelocity = meanVelocity + liquidMass / (gasMass + liquidMass) * slip;
      liquidVelocity = meanVelocity - gasMass / (gasMass + liquidMass) * slip;
    }
    double liquidChange = liquidVelocity
        - (liquidMass > 0.0 ? (state.getOilMomentumPerLength() + state.getWaterMomentumPerLength()) / liquidMass : 0.0);
    state.setGasMomentumPerLength(gasMass * gasVelocity);
    state.setOilMomentumPerLength(state.getOilMomentumPerLength() + state.getOilMassPerLength() * liquidChange);
    state.setWaterMomentumPerLength(state.getWaterMomentumPerLength() + state.getWaterMassPerLength() * liquidChange);
  }

  /**
   * Select conservative, implicit friction outside the explicit right-hand side.
   *
   * <p>
   * The source step solves the backward-Euler relaxation of wall and gas-liquid friction with the configured
   * nonnegative resistance evaluated at the velocities the step ends with, so a balance between a driving force and
   * friction does not depend on the step. It is first-order consistent with the same instantaneous closure, including
   * regime blending. It preserves phase masses and total energy, with external wall impulse in total momentum. The
   * oil-water slip is relaxed with the resistance of the slip before the step. Gas-liquid drag gives both liquids the
   * same acceleration; their independent slip is relaxed only by the configured oil-water law. Native wall driving
   * velocities are retained. The caller must apply {@link #applyConservativeFriction} exactly once for each explicit
   * source interval and recover thermodynamics from the unchanged total energy afterwards. This option does not select
   * a different friction correlation or qualify a physical evaporation time.
   * </p>
   *
   * @param enabled true to remove friction from the explicit source and use the conservative source step
   */
  public void setConservativeFrictionEnabled(boolean enabled) {
    conservativeFrictionEnabled = enabled;
  }

  /**
   * Report whether the frozen-resistance source owns wall and interfacial friction.
   *
   * @return true when conservative friction is enabled
   */
  public boolean isConservativeFrictionEnabled() {
    return conservativeFrictionEnabled;
  }

  /**
   * Advance coupled wall and gas/bulk-liquid friction at the resistance of the end-of-step velocities, then oil-water
   * slip at the resistance of its slip before the step.
   *
   * <p>
   * Without wall resistance, phase-pair reduced mass {@code mr}, slip {@code w}, and native force {@code F=K*w} at the
   * new slip give the new slip {@code w*mr/(mr+dt*K)}. Thus the slip contracts without overshoot for arbitrary positive
   * inertia; no liquid seed, momentum cap or phase-mass threshold is needed. Lost kinetic energy remains in the
   * unchanged total energy and is recovered as internal energy by the caller. A coupled two-velocity solve retains
   * mixture-driven wall closures, and rejects native wall states that add mechanical energy. Only roundoff-scale
   * momentum in an exactly absent phase is transferred to the largest present inertia; a material absent-phase momentum
   * is rejected. A zero-duration call performs only that conservative consistency check.
   * </p>
   *
   * @param state conservative predictor, never modified
   * @param sections frozen geometry, thermophysical properties and regime weights, never modified
   * @param dt source interval in seconds
   * @return independent conservative state when enabled, otherwise the input reference
   * @throws IllegalArgumentException for inconsistent dimensions, a negative interval or an inadmissible phase state
   * @throws IllegalStateException for competing source owners or a nonpassive/nonfinite configured drag force
   */
  public double[][] applyConservativeFriction(double[][] state, TwoFluidSection[] sections, double dt) {
    if (!conservativeFrictionEnabled) {
      return state;
    }
    if (enableStiffBubbleDrag || conservativeSlugForceIntegrationEnabled) {
      throw new IllegalStateException("Conservative interfacial drag cannot share another implicit friction owner");
    }
    return applyMeanCellFriction(state, sections, dt);
  }

  /**
   * Apply the mean-cell friction source on the entire mesh.
   *
   * @param state conservative predictor
   * @param sections frozen closure states
   * @param dt source interval in seconds
   * @return independently owned state after passive friction
   */
  private double[][] applyMeanCellFriction(double[][] state, TwoFluidSection[] sections, double dt) {
    if (sections == null || state == null || sections.length != state.length || !Double.isFinite(dt) || dt < 0.0) {
      throw new IllegalArgumentException("Conservative drag requires matching cells and a finite nonnegative interval");
    }
    double[][] result = new double[state.length][];
    for (int cell = 0; cell < state.length; cell++) {
      result[cell] = advanceMeanCellFriction(state[cell], sections[cell], dt);
    }
    return result;
  }

  /**
   * Apply the mean-cell friction source to one cell.
   *
   * @param state cell conservative predictor
   * @param section frozen cell closure state
   * @param dt source interval in seconds
   * @return independently owned cell state after passive friction
   */
  private double[] advanceMeanCellFriction(double[] state, TwoFluidSection section, double dt) {
    if (state == null || state.length != NUM_EQUATIONS || section == null) {
      throw new IllegalArgumentException("Conservative drag requires seven finite variables per cell");
    }
    double[] updated = state.clone();
    normalizeAbsentPhaseMomenta(updated);
    if (dt == 0.0) {
      return updated;
    }
    double initialKinetic = conservativeKineticEnergy(updated);
    TwoFluidSection probe = section.clone();
    probe.setStateVector(updated);
    probe.extractPrimitiveVariables();
    setConservativeDragVelocities(probe, updated);
    double gasMass = updated[IDX_GAS_MASS];
    double liquidMass = updated[IDX_OIL_MASS] + updated[IDX_WATER_MASS];
    double liquidMomentum = updated[IDX_OIL_MOMENTUM] + updated[IDX_WATER_MOMENTUM];
    double oldLiquidSlip = probe.getOilVelocity() - probe.getWaterVelocity();
    double[] bulk = solveImplicitBulkFriction(probe, new double[] {gasMass, liquidMass},
        new double[] {updated[IDX_GAS_MOMENTUM], liquidMomentum}, dt);
    updated[IDX_GAS_MOMENTUM] = bulk[0];
    if (liquidMass > 0.0) {
      preserveLiquidSlipAtMomentum(updated, bulk[1], oldLiquidSlip);
    }
    setConservativeDragVelocities(probe, updated);
    double oilMass = updated[IDX_OIL_MASS];
    double waterMass = updated[IDX_WATER_MASS];
    if (enableWaterOilSlip && oilMass > 0.0 && waterMass > 0.0) {
      double oldSlip = updated[IDX_OIL_MOMENTUM] / oilMass - updated[IDX_WATER_MOMENTUM] / waterMass;
      double force = probe.calcOilWaterInterfacialShear() * probe.calcOilWaterInterfacialAreaPerLength();
      double slip = relaxedSlip(oilMass, waterMass, oldSlip, force, dt);
      preserveLiquidSlipAtMomentum(updated, updated[IDX_OIL_MOMENTUM] + updated[IDX_WATER_MOMENTUM], slip);
    }
    double finalKinetic = conservativeKineticEnergy(updated);
    double roundoff = 64.0 * Math.ulp(Math.max(initialKinetic, finalKinetic));
    if (finalKinetic > initialKinetic + roundoff) {
      throw new IllegalStateException("Conservative interfacial drag increased phase kinetic energy");
    }
    return updated;
  }

  /**
   * Friction relaxation over one step of a phase mass flow that leaves each cell through a face.
   *
   * <p>
   * The coupled pressure correction keeps, for every internal face, the part of the phase mass flow that the compact
   * face pressure gradient drives beyond the mean of the two cell momenta. That flow meets the same wall and gas-liquid
   * friction as the momentum of the cell it leaves. This method returns, per cell, the linear backward-Euler friction
   * step of {@link #applyConservativeFriction} as a matrix over gas, oil and water, with the resistances of the
   * supplied cell state. A phase that a cell does not hold keeps no flow there.
   * </p>
   *
   * @param state conservative cell states at the start of the step, never modified
   * @param sections geometry, thermophysical properties and regime weights of the same cells, never modified
   * @param dt step in seconds
   * @return matrices indexed by cell, then receiving phase, then driving phase
   * @throws IllegalArgumentException for inconsistent dimensions or a negative or nonfinite step
   */
  public double[][][] calcConservativeFrictionCellRelaxation(double[][] state, TwoFluidSection[] sections, double dt) {
    if (sections == null || state == null || sections.length != state.length || !Double.isFinite(dt) || dt < 0.0) {
      throw new IllegalArgumentException("Cell friction requires matching cells and a finite nonnegative interval");
    }
    double[][][] cellRelaxation = new double[state.length][][];
    for (int cell = 0; cell < state.length; cell++) {
      cellRelaxation[cell] = meanCellFrictionRelaxation(state[cell], sections[cell], dt);
    }
    return cellRelaxation;
  }

  /**
   * Linear backward-Euler friction step of one cell as a matrix over gas, oil and water momentum.
   *
   * @param state conservative cell state that selects the resistances
   * @param section geometry, thermophysical properties and regime weights of the cell
   * @param dt step in seconds
   * @return matrix indexed by receiving phase, then driving phase
   */
  private double[][] meanCellFrictionRelaxation(double[] state, TwoFluidSection section, double dt) {
    if (state == null || state.length != NUM_EQUATIONS || section == null) {
      throw new IllegalArgumentException("Cell friction requires seven finite variables per cell");
    }
    double gasMass = Math.max(state[IDX_GAS_MASS], 0.0);
    double oilMass = Math.max(state[IDX_OIL_MASS], 0.0);
    double waterMass = Math.max(state[IDX_WATER_MASS], 0.0);
    double liquidMass = oilMass + waterMass;
    double[][] relaxation = new double[3][3];
    if (dt == 0.0) {
      relaxation[0][0] = gasMass > 0.0 ? 1.0 : 0.0;
      relaxation[1][1] = oilMass > 0.0 ? 1.0 : 0.0;
      relaxation[2][2] = waterMass > 0.0 ? 1.0 : 0.0;
      return relaxation;
    }
    TwoFluidSection probe = section.clone();
    probe.setStateVector(state.clone());
    probe.extractPrimitiveVariables();
    setConservativeDragVelocities(probe, state);
    WallFriction.WallFrictionResult wall = calculateWallFriction(probe, probe.getRegimeWeights());
    double alphaL = probe.getLiquidHoldup();
    double[] masses = {gasMass, liquidMass};
    double gasFromGas;
    double liquidFromGas;
    double gasFromLiquid;
    double liquidFromLiquid;
    try {
      double resistance = 0.0;
      if (gasMass > 0.0 && liquidMass > 0.0) {
        double slip = probe.getGasVelocity() - probe.getLiquidVelocity();
        InterfacialFriction.InterfacialFrictionResult friction = calculateInterfacialFriction(probe,
            probe.getRegimeWeights());
        resistance = passiveResistance(slip, interfacialForcePerLength(probe, friction));
      }
      double[] fromGas = solveConservativeBulkFriction(masses, new double[] {1.0, 0.0}, wall, alphaL, resistance, dt);
      double[] fromLiquid = solveConservativeBulkFriction(masses, new double[] {0.0, 1.0}, wall, alphaL, resistance,
          dt);
      gasFromGas = fromGas[0];
      liquidFromGas = fromGas[1];
      gasFromLiquid = fromLiquid[0];
      liquidFromLiquid = fromLiquid[1];
    } catch (IllegalStateException exception) {
      // A unit momentum can be a state the native closure rejects although the cell state is admissible. Each phase
      // then keeps the relaxation of its own wall resistance.
      if (logger.isDebugEnabled()) {
        logger.debug(
            "Cell friction relaxation keeps wall resistance only, without gas-liquid coupling: dt={}, cause={}", dt,
            exception.getMessage());
      }
      double gasResistance = Math.max(0.0, wall.gasWallResistance + wall.gasMixtureResistance * (1.0 - alphaL));
      double liquidResistance = Math.max(0.0, wall.liquidWallResistance + wall.liquidMixtureResistance * alphaL);
      gasFromGas = gasMass > 0.0 ? gasMass / (gasMass + dt * gasResistance) : 0.0;
      liquidFromLiquid = liquidMass > 0.0 ? liquidMass / (liquidMass + dt * liquidResistance) : 0.0;
      liquidFromGas = 0.0;
      gasFromLiquid = 0.0;
    }
    if (gasMass > 0.0) {
      relaxation[0][0] = gasFromGas;
      relaxation[0][1] = oilMass > 0.0 ? gasFromLiquid : 0.0;
      relaxation[0][2] = waterMass > 0.0 ? gasFromLiquid : 0.0;
    }
    if (oilMass > 0.0) {
      relaxation[1][0] = gasMass > 0.0 ? liquidFromGas * oilMass / liquidMass : 0.0;
      relaxation[1][1] = liquidFromLiquid;
    }
    if (waterMass > 0.0) {
      relaxation[2][0] = gasMass > 0.0 ? liquidFromGas * waterMass / liquidMass : 0.0;
      relaxation[2][2] = liquidFromLiquid;
    }
    for (int row = 0; row < 3; row++) {
      for (int column = 0; column < 3; column++) {
        if (!Double.isFinite(relaxation[row][column])) {
          throw new IllegalStateException("Cell friction relaxation must be finite");
        }
      }
    }
    return relaxation;
  }

  /**
   * Solve the backward-Euler wall and gas-liquid friction step with the resistance of the end-of-step velocities.
   *
   * <p>
   * The resistance of a turbulent phase grows with its speed. Taken at the predictor velocity, which holds a full step
   * of pressure and gravity acceleration and no friction, it is too large by about the factor
   * {@code 1 + dt * resistance / mass}. A flow that is in balance between pressure gradient and friction then moved too
   * slowly by that factor, so the flow resistance of a line depended on the step. Here the resistance is evaluated at
   * the velocity the step ends with, so that the balance between a constant driving force and friction is the same for
   * every step.
   * </p>
   *
   * <p>
   * Each iterate is an unconditionally stable, passive linear solve with nonnegative resistances. The velocity at which
   * the resistances are evaluated moves between the previous one and the one it produced, by a secant estimate in the
   * logarithm that is bounded by the geometric mean and the produced value. That iteration assumes a resistance that
   * grows no faster than in proportion to the speed. Where a closure grows faster, or jumps, it is followed by
   * {@link #bisectImplicitBulkFriction}.
   * </p>
   *
   * @param probe private closure state holding the predictor velocities, modified
   * @param masses gas and combined-liquid masses per length in kg/m
   * @param momenta gas and combined-liquid predictor momenta per length in kg/s
   * @param dt positive source interval in seconds
   * @return gas and combined-liquid momentum per length after friction in kg/s
   */
  private double[] solveImplicitBulkFriction(TwoFluidSection probe, double[] masses, double[] momenta, double dt) {
    double oilOffset = probe.getOilVelocity() - probe.getLiquidVelocity();
    double waterOffset = probe.getWaterVelocity() - probe.getLiquidVelocity();
    double evaluatedGas = probe.getGasVelocity();
    double evaluatedLiquid = probe.getLiquidVelocity();
    // NaN denotes unavailable secant history on the first iteration. Keep history in scalar
    // locals rather than nullable arrays: Java 8 C2 has crashed compiling this loop.
    double previousEvaluatedGas = Double.NaN;
    double previousEvaluatedLiquid = Double.NaN;
    double previousSolvedGas = Double.NaN;
    double previousSolvedLiquid = Double.NaN;
    double[] bulk = null;
    boolean converged = false;
    for (int iteration = 0; iteration < MAXIMUM_IMPLICIT_FRICTION_ITERATIONS; iteration++) {
      bulk = solveFrozenBulkFriction(probe, masses, momenta, dt);
      double solvedGas = masses[0] > 0.0 ? bulk[0] / masses[0] : 0.0;
      double solvedLiquid = masses[1] > 0.0 ? bulk[1] / masses[1] : 0.0;
      double scale = Math.max(Math.abs(solvedGas), Math.abs(solvedLiquid));
      double tolerance = IMPLICIT_FRICTION_TOLERANCE * scale;
      boolean atSolution = Math.abs(solvedGas - evaluatedGas) <= tolerance
          && Math.abs(solvedLiquid - evaluatedLiquid) <= tolerance;
      boolean unchanged = Math.abs(solvedGas - previousSolvedGas) <= tolerance
          && Math.abs(solvedLiquid - previousSolvedLiquid) <= tolerance;
      if (atSolution || unchanged || iteration == MAXIMUM_IMPLICIT_FRICTION_ITERATIONS - 1) {
        converged = atSolution || unchanged;
        break;
      }
      double nextGas = nextFrictionEvaluationVelocity(evaluatedGas, solvedGas, previousEvaluatedGas, previousSolvedGas);
      double nextLiquid = nextFrictionEvaluationVelocity(evaluatedLiquid, solvedLiquid, previousEvaluatedLiquid,
          previousSolvedLiquid);
      previousEvaluatedGas = evaluatedGas;
      previousEvaluatedLiquid = evaluatedLiquid;
      previousSolvedGas = solvedGas;
      previousSolvedLiquid = solvedLiquid;
      evaluatedGas = nextGas;
      evaluatedLiquid = nextLiquid;
      probe.setGasVelocity(evaluatedGas);
      probe.setLiquidVelocity(evaluatedLiquid);
      probe.setOilVelocity(evaluatedLiquid + oilOffset);
      probe.setWaterVelocity(evaluatedLiquid + waterOffset);
    }
    if (converged) {
      return bulk;
    }
    return bisectImplicitBulkFriction(probe, masses, momenta, dt, new double[] {evaluatedGas, evaluatedLiquid}, bulk,
        new double[] {oilOffset, waterOffset});
  }

  /**
   * Close the implicit friction solve by bisection after the fixed-point iteration did not converge.
   *
   * <p>
   * The phase with the larger difference between the velocity its resistance was evaluated at and the velocity that
   * resistance produced is bisected between those two velocities, with the resistance of the other phase held at one
   * evaluation velocity. A resistance that does not fall with speed produces a lower velocity when it is evaluated at a
   * higher one, so the two ends lie on opposite sides of the end-of-step velocity.
   * </p>
   *
   * <p>
   * Where the resistance is continuous the bracket closes on the end-of-step velocity. Where it jumps, as between a
   * laminar and a turbulent friction factor, no velocity reproduces itself: the resistance below the jump produces a
   * velocity above it and the resistance above the jump a velocity below it. The step then ends at the jump, with the
   * momenta the two resistances produce weighted so that the bisected phase has that velocity. For one phase this is
   * the backward-Euler step with a resistance between the two values, and the kinetic energy does not exceed that of
   * either weighted state.
   * </p>
   *
   * <p>
   * The other phase is then evaluated at the velocity this gave it and the bisection is repeated, until that velocity
   * reproduces itself. The bisection is repeated in full because a jump at a given slip moves with the velocity of the
   * other phase. If the two ends do not bracket the end-of-step velocity, or the other phase does not settle, the
   * latest state is returned and that is logged at debug level.
   * </p>
   *
   * @param probe private closure state, modified
   * @param masses gas and combined-liquid masses per length in kg/m
   * @param momenta gas and combined-liquid predictor momenta per length in kg/s
   * @param dt positive source interval in seconds
   * @param evaluated gas and liquid velocity in m/s at which the last iterate evaluated its resistances
   * @param produced gas and combined-liquid momentum per length in kg/s that the last iterate produced
   * @param liquidOffsets oil and water velocity minus the combined-liquid velocity in m/s
   * @return gas and combined-liquid momentum per length after friction in kg/s
   */
  private double[] bisectImplicitBulkFriction(TwoFluidSection probe, double[] masses, double[] momenta, double dt,
      double[] evaluated, double[] produced, double[] liquidOffsets) {
    double[] velocity = bulkVelocities(produced, masses);
    int phase = Math.abs(velocity[0] - evaluated[0]) >= Math.abs(velocity[1] - evaluated[1]) ? 0 : 1;
    int other = 1 - phase;
    double firstEnd = evaluated[phase];
    double secondEnd = velocity[phase];
    double[] evaluation = new double[2];
    evaluation[other] = velocity[other];
    double[] weighted = produced;
    for (int substitution = 0; substitution < MAXIMUM_IMPLICIT_FRICTION_SUBSTITUTIONS; substitution++) {
      evaluation[phase] = firstEnd;
      double[] firstBulk = solveFrictionAt(probe, evaluation, liquidOffsets, masses, momenta, dt);
      double firstResidual = bulkVelocities(firstBulk, masses)[phase] - firstEnd;
      evaluation[phase] = secondEnd;
      double[] secondBulk = solveFrictionAt(probe, evaluation, liquidOffsets, masses, momenta, dt);
      double secondResidual = bulkVelocities(secondBulk, masses)[phase] - secondEnd;
      if (!(masses[phase] > 0.0) || !(firstResidual * secondResidual <= 0.0)) {
        if (logger.isDebugEnabled()) {
          logger.debug(
              "Implicit friction solve is not bracketed by its last iterate: gasVelocity={}, liquidVelocity={}, "
                  + "bisectedPhase={}, evaluatedVelocity={}, producedVelocity={}, regime={}, dt={}",
              velocity[0], velocity[1], phase == 0 ? "gas" : "liquid", firstEnd, secondEnd, probe.getFlowRegime(), dt);
        }
        return weighted;
      }
      double first = firstEnd;
      double second = secondEnd;
      double closed = IMPLICIT_FRICTION_TOLERANCE * Math.max(Math.abs(velocity[0]), Math.abs(velocity[1]));
      for (int bisection = 0; bisection < MAXIMUM_IMPLICIT_FRICTION_BISECTIONS; bisection++) {
        double middle = 0.5 * (first + second);
        boolean separable = Math.min(first, second) < middle && middle < Math.max(first, second);
        if (Math.abs(second - first) <= closed || !separable) {
          break;
        }
        evaluation[phase] = middle;
        double[] bulk = solveFrictionAt(probe, evaluation, liquidOffsets, masses, momenta, dt);
        if ((bulk[phase] / masses[phase] - middle) * firstResidual > 0.0) {
          first = middle;
          firstBulk = bulk;
        } else {
          second = middle;
          secondBulk = bulk;
        }
      }
      double target = 0.5 * (first + second);
      double firstProduced = firstBulk[phase] / masses[phase];
      double secondProduced = secondBulk[phase] / masses[phase];
      // Two ends that produce the same velocity give no finite quotient; any weight then gives that velocity.
      double weight = (firstProduced - target) / (firstProduced - secondProduced);
      weight = Double.isFinite(weight) ? Math.max(0.0, Math.min(1.0, weight)) : 0.5;
      weighted = new double[] {firstBulk[0] + weight * (secondBulk[0] - firstBulk[0]),
          firstBulk[1] + weight * (secondBulk[1] - firstBulk[1])};
      velocity = bulkVelocities(weighted, masses);
      double tolerance = IMPLICIT_FRICTION_TOLERANCE * Math.max(Math.abs(velocity[0]), Math.abs(velocity[1]));
      if (Math.abs(velocity[other] - evaluation[other]) <= tolerance) {
        return weighted;
      }
      evaluation[other] = velocity[other];
    }
    if (logger.isDebugEnabled()) {
      logger.debug(
          "Implicit friction solve did not settle the phase it does not bisect: gasVelocity={}, liquidVelocity={}, "
              + "bisectedPhase={}, regime={}, dt={}",
          velocity[0], velocity[1], phase == 0 ? "gas" : "liquid", probe.getFlowRegime(), dt);
    }
    return weighted;
  }

  /**
   * Solve the linear friction step with the resistances of given gas and combined-liquid velocities.
   *
   * @param probe private closure state, modified to hold the evaluation velocities
   * @param evaluation gas and combined-liquid velocity in m/s that select the resistances
   * @param liquidOffsets oil and water velocity minus the combined-liquid velocity in m/s
   * @param masses gas and combined-liquid masses per length in kg/m
   * @param momenta gas and combined-liquid predictor momenta per length in kg/s
   * @param dt positive source interval in seconds
   * @return gas and combined-liquid momentum per length after friction in kg/s
   */
  private double[] solveFrictionAt(TwoFluidSection probe, double[] evaluation, double[] liquidOffsets, double[] masses,
      double[] momenta, double dt) {
    probe.setGasVelocity(evaluation[0]);
    probe.setLiquidVelocity(evaluation[1]);
    probe.setOilVelocity(evaluation[1] + liquidOffsets[0]);
    probe.setWaterVelocity(evaluation[1] + liquidOffsets[1]);
    return solveFrozenBulkFriction(probe, masses, momenta, dt);
  }

  /**
   * Phase velocities of gas and combined-liquid momenta; a phase without mass is at rest.
   *
   * @param bulk gas and combined-liquid momentum per length in kg/s
   * @param masses gas and combined-liquid masses per length in kg/m
   * @return gas and combined-liquid velocity in m/s
   */
  private static double[] bulkVelocities(double[] bulk, double[] masses) {
    return new double[] {masses[0] > 0.0 ? bulk[0] / masses[0] : 0.0, masses[1] > 0.0 ? bulk[1] / masses[1] : 0.0};
  }

  /**
   * Solve the linear wall and gas-liquid friction step with the resistances of the velocities held by a probe.
   *
   * @param probe private closure state; its phase velocities select the resistances
   * @param masses gas and combined-liquid masses per length in kg/m
   * @param momenta gas and combined-liquid predictor momenta per length in kg/s
   * @param dt positive source interval in seconds
   * @return gas and combined-liquid momentum per length after friction in kg/s
   */
  private double[] solveFrozenBulkFriction(TwoFluidSection probe, double[] masses, double[] momenta, double dt) {
    WallFriction.WallFrictionResult wall = calculateWallFriction(probe, probe.getRegimeWeights());
    double resistance = 0.0;
    if (masses[0] > 0.0 && masses[1] > 0.0) {
      double slip = probe.getGasVelocity() - probe.getLiquidVelocity();
      InterfacialFriction.InterfacialFrictionResult friction = calculateInterfacialFriction(probe,
          probe.getRegimeWeights());
      resistance = passiveResistance(slip, interfacialForcePerLength(probe, friction));
    }
    return solveConservativeBulkFriction(masses, momenta, wall, probe.getLiquidHoldup(), resistance, dt);
  }

  /**
   * Choose the velocity at which the next iterate of the implicit friction solve evaluates its resistance.
   *
   * <p>
   * With a resistance proportional to a power {@code q} of the speed, the produced velocity varies as the evaluation
   * velocity to the power {@code -q} when friction dominates, and the fixed point is
   * {@code evaluated * (solved / evaluated)^(1 / (1 + q))}. The power is estimated from the two latest iterates and
   * kept between zero (resistance independent of speed) and one (fully rough turbulent friction), so the result always
   * lies between the geometric mean and the produced velocity.
   * </p>
   *
   * @param evaluated velocity in m/s at which the latest resistance was evaluated
   * @param solved velocity in m/s that resistance produced
   * @param previousEvaluated evaluation velocity of the iterate before in m/s, or NaN for the first iterate
   * @param previousSolved produced velocity of the iterate before in m/s, or NaN for the first iterate
   * @return next evaluation velocity in m/s
   */
  static double nextFrictionEvaluationVelocity(double evaluated, double solved, double previousEvaluated,
      double previousSolved) {
    if (!(evaluated * solved > 0.0)) {
      return 0.5 * (evaluated + solved);
    }
    double power = 1.0;
    if (previousEvaluated * evaluated > 0.0 && previousSolved * solved > 0.0 && previousEvaluated != evaluated) {
      double estimate = -Math.log(solved / previousSolved) / Math.log(evaluated / previousEvaluated);
      if (Double.isFinite(estimate)) {
        power = Math.max(0.0, Math.min(1.0, estimate));
      }
    }
    double next = evaluated * Math.pow(solved / evaluated, 1.0 / (1.0 + power));
    return Double.isFinite(next) ? next : 0.5 * (evaluated + solved);
  }

  /**
   * Check conservative inputs and transfer only an exactly absent phase's roundoff momentum to present inertia.
   *
   * @param state seven conservative variables, modified only for roundoff momentum redistribution
   * @throws IllegalArgumentException for negative/nonfinite mass or material momentum in an absent phase
   */
  private static void normalizeAbsentPhaseMomenta(double[] state) {
    int recipient = 0;
    double momentumScale = 0.0;
    for (int variable = 0; variable < NUM_EQUATIONS; variable++) {
      if (!Double.isFinite(state[variable])) {
        throw new IllegalArgumentException("Conservative drag requires finite state variables");
      }
    }
    for (int phase = 0; phase < 3; phase++) {
      if (state[phase] < 0.0) {
        throw new IllegalArgumentException("Conservative drag requires nonnegative phase mass");
      }
      if (state[phase] > state[recipient]) {
        recipient = phase;
      }
      if (state[phase] > 0.0) {
        momentumScale += Math.abs(state[phase + 3]);
      }
    }
    double tolerance = 64.0 * Math.ulp(momentumScale);
    for (int phase = 0; phase < 3; phase++) {
      if (state[phase] == 0.0 && state[phase + 3] != 0.0) {
        if (state[recipient] == 0.0 || Math.abs(state[phase + 3]) > tolerance) {
          throw new IllegalArgumentException("An absent phase cannot carry material momentum");
        }
        state[recipient + 3] += state[phase + 3];
        state[phase + 3] = 0.0;
      }
    }
  }

  /**
   * Publish uncapped conservative phase velocities to a private closure probe.
   *
   * @param probe private closure state
   * @param state conservative masses and momenta
   */
  private static void setConservativeDragVelocities(TwoFluidSection probe, double[] state) {
    probe.setGasVelocity(state[0] > 0.0 ? state[3] / state[0] : 0.0);
    double liquidMass = state[1] + state[2];
    probe.setLiquidVelocity(liquidMass > 0.0 ? (state[4] + state[5]) / liquidMass : 0.0);
    probe.setOilVelocity(state[1] > 0.0 ? state[4] / state[1] : 0.0);
    probe.setWaterVelocity(state[2] > 0.0 ? state[5] / state[2] : 0.0);
  }

  /**
   * Contract one pair's slip using its nonnegative frozen native force coefficient.
   *
   * @param firstMass first positive phase mass per length
   * @param secondMass second positive phase mass per length
   * @param oldSlip conservative relative velocity in m/s
   * @param force native signed drag force per length in N/m
   * @param dt source interval in seconds
   * @return relaxed relative velocity in m/s
   * @throws IllegalStateException if the configured force is nonfinite or does not oppose slip
   */
  private static double relaxedSlip(double firstMass, double secondMass, double oldSlip, double force, double dt) {
    double resistance = passiveResistance(oldSlip, force);
    if (oldSlip == 0.0 || resistance == 0.0) {
      return oldSlip;
    }
    double smallerMass = Math.min(firstMass, secondMass);
    double largerMass = Math.max(firstMass, secondMass);
    double reducedMass = smallerMass / (1.0 + smallerMass / largerMass);
    return oldSlip * (reducedMass / (reducedMass + dt * resistance));
  }

  /**
   * Evaluate a finite nonnegative frozen coefficient from a native passive force.
   *
   * @param slip relative velocity in m/s
   * @param force signed resistance force per length
   * @return nonnegative force divided by slip, zero at the force-free endpoint
   * @throws IllegalStateException for a nonfinite or active force
   */
  private static double passiveResistance(double slip, double force) {
    if (!Double.isFinite(slip) || !Double.isFinite(force) || slip == 0.0 && force != 0.0 || slip * force < 0.0) {
      throw new IllegalStateException("Conservative friction requires a finite passive force");
    }
    double resistance = slip != 0.0 ? force / slip : 0.0;
    if (!Double.isFinite(resistance) || resistance < 0.0) {
      throw new IllegalStateException("Frozen friction resistance must be finite and nonnegative");
    }
    return resistance;
  }

  /**
   * Solve the two-velocity frozen wall/interface backward-Euler system without subtracting squared stiff drag.
   *
   * <p>
   * Wall forces have the native form {@code (dG*uG+pG*uMix, dL*uL+pL*uMix)} with nonnegative coefficients and
   * {@code uMix=(1-alphaL)*uG+alphaL*uL}. Regime blending sums those four coefficients. The wall determinant is
   * {@code dG*dL+dG*pL*alphaL+dL*pG*(1-alphaL)}, avoiding cancellation of a mixture-law rank-one product. Adding
   * symmetric gas-liquid resistance {@code ki} contributes {@code ki*(dG+dL+pG+pL)} to the determinant, not subtracting
   * two terms of order {@code ki*ki}. Native bubble-wall laws may be active in counterflow; endpoint wall work is
   * tested independently of interfacial dissipation so that a falling total kinetic energy cannot hide them.
   * </p>
   *
   * @param masses gas and combined-liquid masses per length
   * @param momenta gas and combined-liquid momenta per length
   * @param wall native frozen wall resistance coefficients
   * @param alphaL local liquid volume fraction
   * @param interfaceResistance symmetric gas-liquid resistance
   * @param dt positive source interval in seconds
   * @return new gas and combined-liquid momentum per length
   * @throws IllegalStateException for nonfinite coefficients, singular algebra or active stationary wall work
   */
  static double[] solveConservativeBulkFriction(double[] masses, double[] momenta, WallFriction.WallFrictionResult wall,
      double alphaL, double interfaceResistance, double dt) {
    double gasMass = masses[0];
    double liquidMass = masses[1];
    double[] coefficients = {wall.gasWallResistance, wall.liquidWallResistance, wall.gasMixtureResistance,
        wall.liquidMixtureResistance, interfaceResistance};
    double maximumResistance = 0.0;
    for (double coefficient : coefficients) {
      if (!Double.isFinite(coefficient) || coefficient < 0.0) {
        throw new IllegalStateException("Native frozen friction coefficients must be finite and nonnegative");
      }
      maximumResistance = Math.max(maximumResistance, coefficient);
    }
    if (maximumResistance == 0.0 || gasMass + liquidMass == 0.0) {
      return momenta.clone();
    }
    double scale = Math.max(Math.max(gasMass, liquidMass), dt * maximumResistance);
    if (!Double.isFinite(scale) || scale <= 0.0 || !Double.isFinite(alphaL) || alphaL < 0.0 || alphaL > 1.0) {
      throw new IllegalStateException("Frozen friction system requires finite inertia and valid holdup");
    }
    double gas = gasMass / scale;
    double liquid = liquidMass / scale;
    double gasMomentum = momenta[0] / scale;
    double liquidMomentum = momenta[1] / scale;
    double dG = dt * wall.gasWallResistance / scale;
    double dL = dt * wall.liquidWallResistance / scale;
    double pG = dt * wall.gasMixtureResistance / scale;
    double pL = dt * wall.liquidMixtureResistance / scale;
    double ki = dt * interfaceResistance / scale;
    double alphaG = 1.0 - alphaL;
    double wGG = dG + pG * alphaG;
    double wLL = dL + pL * alphaL;
    double wGL = pG * alphaL;
    double wLG = pL * alphaG;
    double gasVelocity;
    double liquidVelocity;
    if (gasMass == 0.0) {
      gasVelocity = 0.0;
      liquidVelocity = liquidMomentum / (liquid + wLL);
    } else if (liquidMass == 0.0) {
      gasVelocity = gasMomentum / (gas + wGG);
      liquidVelocity = 0.0;
    } else {
      double wallDeterminant = dG * dL + dG * pL * alphaL + dL * pG * alphaG;
      double determinant = gas * liquid + gas * (wLL + ki) + liquid * (wGG + ki) + wallDeterminant
          + ki * (dG + dL + pG + pL);
      if (!Double.isFinite(determinant) || determinant <= 0.0) {
        throw new IllegalStateException("Frozen friction system is singular");
      }
      double interfaceTerm = ki * (gasMomentum + liquidMomentum);
      gasVelocity = (gasMomentum * liquid + gasMomentum * wLL - liquidMomentum * wGL + interfaceTerm) / determinant;
      liquidVelocity = (liquidMomentum * gas + liquidMomentum * wGG - gasMomentum * wLG + interfaceTerm) / determinant;
    }
    double ownWallPower = dG * gasVelocity * gasVelocity + dL * liquidVelocity * liquidVelocity;
    double mixtureWallPower = (pG * gasVelocity + pL * liquidVelocity)
        * (alphaG * gasVelocity + alphaL * liquidVelocity);
    double powerTolerance = 64.0 * Math.ulp(Math.abs(ownWallPower) + Math.abs(mixtureWallPower));
    if (!Double.isFinite(gasVelocity) || !Double.isFinite(liquidVelocity)
        || !Double.isFinite(ownWallPower + mixtureWallPower) || ownWallPower + mixtureWallPower < -powerTolerance) {
      throw new IllegalStateException("Native stationary wall closure adds mechanical energy in this state");
    }
    double[] result = {gasMass * gasVelocity, liquidMass * liquidVelocity};
    if (dG + dL + pG + pL == 0.0) {
      double totalMomentum = momenta[0] + momenta[1];
      if (gasMass <= liquidMass) {
        result[1] = totalMomentum - result[0];
      } else {
        result[0] = totalMomentum - result[1];
      }
    }
    return result;
  }

  /**
   * Recover independent liquid momenta at specified bulk momentum and unchanged or relaxed oil-water slip.
   *
   * @param state conservative state updated in place
   * @param liquidMomentum desired combined liquid momentum per length
   * @param slip oil minus water velocity in m/s
   */
  private static void preserveLiquidSlipAtMomentum(double[] state, double liquidMomentum, double slip) {
    double oilMass = state[IDX_OIL_MASS];
    double waterMass = state[IDX_WATER_MASS];
    double liquidMass = oilMass + waterMass;
    double meanVelocity = liquidMomentum / liquidMass;
    if (oilMass <= waterMass) {
      state[IDX_OIL_MOMENTUM] = oilMass * (meanVelocity + waterMass / liquidMass * slip);
      state[IDX_WATER_MOMENTUM] = liquidMomentum - state[IDX_OIL_MOMENTUM];
    } else {
      state[IDX_WATER_MOMENTUM] = waterMass * (meanVelocity - oilMass / liquidMass * slip);
      state[IDX_OIL_MOMENTUM] = liquidMomentum - state[IDX_WATER_MOMENTUM];
    }
  }

  /**
   * Evaluate kinetic energy directly from positive conservative phase inertias.
   *
   * @param state conservative state
   * @return kinetic energy per length in J/m
   * @throws IllegalStateException if conservative phase speeds or kinetic energy are nonfinite
   */
  private static double conservativeKineticEnergy(double[] state) {
    double energy = 0.0;
    for (int phase = 0; phase < 3; phase++) {
      if (state[phase] > 0.0) {
        energy += 0.5 * state[phase + 3] * (state[phase + 3] / state[phase]);
      }
    }
    if (!Double.isFinite(energy)) {
      throw new IllegalStateException("Conservative drag requires finite phase kinetic energy");
    }
    return energy;
  }

  /** @param enabled true to retain mechanical force diagnostics from the latest RHS evaluation */
  public void setMomentumForceDiagnosticsEnabled(boolean enabled) {
    momentumForceDiagnosticsEnabled = enabled;
    if (!enabled) {
      lastMomentumSourceForcesPerLength = new double[0][6];
    }
  }

  /**
   * @return defensive copy indexed by cell then gas/liquid wall, gas/liquid interface, gas/liquid gravity, signed N/m;
   * excludes pressure, advection and mass-transfer momentum
   */
  public double[][] getLastMomentumSourceForcesPerLength() {
    if (lastMomentumSourceForcesPerLength == null) {
      return new double[0][6];
    }
    double[][] copy = new double[lastMomentumSourceForcesPerLength.length][];
    for (int i = 0; i < copy.length; i++) {
      copy[i] = lastMomentumSourceForcesPerLength[i].clone();
    }
    return copy;
  }

  /** Paired gas/liquid component sources for the current Euler stage. */
  private transient double[][][] finiteRateComponentSources;

  /**
   * Supply component-specific gas/aqueous source pairs for the next RHS evaluation.
   *
   * @param sources cell/phase/component sources in kg/(m s), or null for the default closure
   */
  public void setFiniteRateComponentSources(double[][][] sources) {
    if (sources != null) {
      for (double[][] cell : sources) {
        if (cell == null || cell.length != 3 || cell[0] == null || cell[1] == null || cell[2] == null
            || cell[0].length != cell[1].length || cell[0].length != cell[2].length) {
          throw new IllegalArgumentException("Finite-rate sources require three matching phase arrays");
        }
        for (int i = 0; i < cell[0].length; i++) {
          if (!Double.isFinite(cell[0][i]) || cell[1][i] != 0.0 || cell[2][i] != -cell[0][i]) {
            throw new IllegalArgumentException("Finite-rate gas/aqueous sources must be finite and opposite");
          }
        }
      }
    }
    finiteRateComponentSources = sources;
  }

  /**
   * Supply component-conservative gas, oil and aqueous sources to the existing stage owner.
   *
   * @param sources cell/phase/component sources in kg/(m s), or null to restore the legacy source
   */
  public void setComponentMassTransferSources(double[][][] sources) {
    if (sources != null) {
      for (double[][] cell : sources) {
        if (cell == null || cell.length != 3 || cell[0] == null || cell[1] == null || cell[2] == null
            || cell[0].length != cell[1].length || cell[0].length != cell[2].length) {
          throw new IllegalArgumentException("Component mass sources require three matching phase arrays");
        }
        for (int component = 0; component < cell[0].length; component++) {
          if (!Double.isFinite(cell[0][component]) || !Double.isFinite(cell[1][component])
              || !Double.isFinite(cell[2][component])
              || cell[0][component] != -(cell[1][component] + cell[2][component])) {
            throw new IllegalArgumentException("Component transfer must be finite and conserve each species");
          }
        }
      }
    }
    finiteRateComponentSources = sources;
  }

  /** @return current approximate phase-relaxation time in seconds */
  public double getMassTransferRelaxationTime() {
    return massTransferRelaxationTime;
  }

  /** Read-only local component-equilibrium states supplied for the current RHS evaluation. */
  private transient SystemInterface[] localEquilibriumStates;

  /**
   * Supply flashed local component states for gas-liquid source evaluation.
   *
   * @param states one state per cell, or null to use the legacy reference-composition closure
   */
  public void setLocalEquilibriumStates(SystemInterface[] states) {
    localEquilibriumStates = states == null ? null : states.clone();
  }

  /**
   * Instantaneous phase-resolved terms in the finite-volume domain mass balance.
   */
  public static final class MassBalanceRate implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double[] inletMassFlowKgPerSecond;
    private final double[] outletMassFlowKgPerSecond;
    private final double[] sourceMassFlowKgPerSecond;

    private MassBalanceRate(double[] inletMassFlowKgPerSecond, double[] outletMassFlowKgPerSecond,
        double[] sourceMassFlowKgPerSecond) {
      this.inletMassFlowKgPerSecond = inletMassFlowKgPerSecond.clone();
      this.outletMassFlowKgPerSecond = outletMassFlowKgPerSecond.clone();
      this.sourceMassFlowKgPerSecond = sourceMassFlowKgPerSecond.clone();
    }

    /**
     * Get gas, oil, and water inlet mass-flow rates.
     *
     * @return three-element array in kg/s
     */
    public double[] getInletMassFlowKgPerSecond() {
      return inletMassFlowKgPerSecond.clone();
    }

    /**
     * Get gas, oil, and water outlet mass-flow rates.
     *
     * @return three-element array in kg/s
     */
    public double[] getOutletMassFlowKgPerSecond() {
      return outletMassFlowKgPerSecond.clone();
    }

    /**
     * Get gas, oil, and water domain-integrated source rates.
     *
     * @return three-element array in kg/s
     */
    public double[] getSourceMassFlowKgPerSecond() {
      return sourceMassFlowKgPerSecond.clone();
    }
  }

  /**
   * Constructor.
   */
  public TwoFluidConservationEquations() {
    this.wallFriction = new WallFriction();
    this.interfacialFriction = new InterfacialFriction();
    this.flowRegimeDetector = new FlowRegimeDetector();
    this.geometryCalc = new GeometryCalculator();
    this.entrainmentDeposition = new EntrainmentDeposition();
    this.fluxCalculator = new AUSMPlusFluxCalculator();
    this.reconstructor = new MUSCLReconstructor();
  }

  /**
   * Impose hard per-cell flow-regime choices for the next transactional evaluation.
   *
   * <p>
   * A null array disables the override, and null entries leave individual cells on their freely classified regime. An
   * entry is imposed only when the free candidate crosses the hard slug/dispersed-bubble ownership boundary.
   * Continuous transition weights are intentionally never supplied here; they remain smooth closure inputs.
   * </p>
   *
   * @param regimes hard choices in mesh order, with null entries for freely classified cells
   */
  public synchronized void setFrozenFlowRegimes(PipeSection.FlowRegime[] regimes) {
    frozenFlowRegimes = regimes == null ? null : regimes.clone();
  }

  /** Clear the transactional hard-regime override. */
  public synchronized void clearFrozenFlowRegimes() {
    frozenFlowRegimes = null;
  }

  /**
   * Calculate the right-hand side (dU/dt) for all cells.
   *
   * <p>
   * This is the main entry point for the numerical integration. Returns the time derivative of conservative variables
   * for each cell. Conservative phase inventories must already be initialized and consistent with the supplied
   * primitive state; mixture-force partitioning uses that inertia and does not infer missing inventory from holdup.
   * </p>
   *
   * @param sections Array of pipe sections with current state
   * @param dx Cell size (m) — used as uniform dx; for non-uniform mesh each section's own length is used via
   * {@code sections[i].getLength()}
   * @return Time derivatives [nCells][NUM_EQUATIONS]
   */
  public double[][] calcRHS(TwoFluidSection[] sections, double dx) {
    validatePressureInterpolationConfiguration();
    int nCells = sections.length;
    double[][] dUdt = new double[nCells][NUM_EQUATIONS];
    boundaryStratifiedPressureForce = stratifiedHydrostaticPressureMomentsEnabled ? new double[2][3]
        : EMPTY_PHASE_FORCE_MATRIX;

    // First pass: update flow regimes, geometry, and closure relations
    updateClosureRelations(sections);

    // Calculate fluxes at each interface (nCells-1 interfaces between cells)
    double[][] fluxes = calcInterfaceFluxes(sections, dx);

    // Calculate source terms for each cell
    double[][] sources = calcSourceTerms(sections);

    // Calculate the two external boundary fluxes once. These exact values are also
    // retained for a stage-consistent domain mass-balance diagnostic.
    lastBoundaryPhaseEnergyFluxes = new double[2][3];
    lastBoundaryPhaseMomentumFluxes = new double[2][3];
    lastBoundaryPhasePressureForces = new double[2][3];
    double[] inletFlux = calcInletFlux(sections[0], inletFacePressure(sections));
    TwoFluidSection outletBoundary = reconstructedOutlet == null ? sections[nCells - 1] : reconstructedOutlet;
    double[] outletFlux = calcOutletFlux(outletBoundary, outletFacePressure(sections, outletBoundary));
    lastPhaseMassFaceFluxes = populatePhaseMassFaceFluxes(lastPhaseMassFaceFluxes, nCells, fluxes, inletFlux,
        outletFlux);
    lastEnergyFaceFluxes = populateEnergyFaceFluxes(lastEnergyFaceFluxes, nCells, fluxes, inletFlux, outletFlux);

    boolean separatePressure = consistentPhasePressureEnabled || enableInterfacialPressure
        || stratifiedHydrostaticPressureMomentsEnabled;
    TwoFluidSection inletBoundary = inletFaceState(sections[0]);
    double[] inletVelocity = {inletBoundary.getGasVelocity(), inletBoundary.getOilVelocity(),
        inletBoundary.getWaterVelocity()};
    double[] outletVelocity = {outletBoundary.getGasVelocity(), outletBoundary.getOilVelocity(),
        outletBoundary.getWaterVelocity()};

    // Assemble RHS: dU/dt = -1/dx_i * (F_{i+1/2} - F_{i-1/2}) + S_i
    //
    // Boundary treatment:
    // - For inlet cell (i=0): Use inlet flux from cell 0 state (inlet stream sets this state)
    // The inlet boundary condition will maintain the proper state, so we use the cell's own flux
    // - For outlet cell (i=nCells-1): Use transmissive outlet with extrapolated flux
    for (int i = 0; i < nCells; i++) {
      double[] fluxLeft, fluxRight;

      if (nCells == 1) {
        fluxLeft = inletFlux;
        fluxRight = outletFlux;
      } else if (i == 0) {
        // Inlet cell: Inlet BC maintains the state, so inlet flux = outlet flux from cell 0
        // This creates a "quasi-steady" inlet where what enters = what leaves for the cell
        // The mass is replenished by the boundary condition after each step
        fluxLeft = inletFlux;
        fluxRight = fluxes[0];
      } else if (i == nCells - 1) {
        // Outlet cell: left flux from last interface, right flux uses extrapolation
        // For transmissive outlet, we compute the outgoing flux from the outlet cell state
        fluxLeft = fluxes[nCells - 2];
        fluxRight = outletFlux;
      } else {
        // Interior cells: use interface fluxes normally
        fluxLeft = fluxes[i - 1];
        fluxRight = fluxes[i];
      }

      // Use per-section length for non-uniform mesh
      double secDx = sections[i].getLength();

      for (int j = 0; j < NUM_EQUATIONS; j++) {
        if (separatePressure && j >= IDX_GAS_MOMENTUM && j <= IDX_WATER_MOMENTUM) {
          int phase = j - IDX_GAS_MOMENTUM;
          double left = i == 0 ? (inletFlux[phase] == 0.0 ? 0.0 : inletFlux[phase] * inletVelocity[phase])
              : lastDirectionalPhaseFaceFluxes[i - 1][phase].getAdvectiveMomentumN();
          double right = i == nCells - 1 ? (outletFlux[phase] == 0.0 ? 0.0 : outletFlux[phase] * outletVelocity[phase])
              : lastDirectionalPhaseFaceFluxes[i][phase].getAdvectiveMomentumN();
          dUdt[i][j] = -(right - left) / secDx + sources[i][j];
        } else {
          dUdt[i][j] = -1.0 / secDx * (fluxRight[j] - fluxLeft[j]) + sources[i][j];
        }
      }
    }

    double[][] pressureCouplingRates = momentumForceDiagnosticsEnabled ? new double[nCells][9] : new double[0][9];
    double[][] previousMomentumRates = momentumForceDiagnosticsEnabled ? snapshotMomentumRates(dUdt) : new double[0][3];
    applyInterfacialPressure(sections, dUdt, !separatePressure);
    if (momentumForceDiagnosticsEnabled) {
      captureMomentumRateContribution(dUdt, previousMomentumRates, pressureCouplingRates, 0);
    }
    applyVirtualMassCoupling(sections, dUdt);
    if (momentumForceDiagnosticsEnabled) {
      captureMomentumRateContribution(dUdt, previousMomentumRates, pressureCouplingRates, 3);
    }
    applySteadyMomentumCorrection(sections, dUdt);
    if (momentumForceDiagnosticsEnabled) {
      captureMomentumRateContribution(dUdt, previousMomentumRates, pressureCouplingRates, 6);
    }
    lastPressureCouplingMomentumRatesPerLength = pressureCouplingRates;

    double[] inletMassFlow = {inletFlux[IDX_GAS_MASS], inletFlux[IDX_OIL_MASS], inletFlux[IDX_WATER_MASS]};
    double[] outletMassFlow = {outletFlux[IDX_GAS_MASS], outletFlux[IDX_OIL_MASS], outletFlux[IDX_WATER_MASS]};
    double[] sourceMassFlow = new double[3];
    for (int i = 0; i < nCells; i++) {
      double sectionLength = sections[i].getLength();
      sourceMassFlow[0] += sources[i][IDX_GAS_MASS] * sectionLength;
      sourceMassFlow[1] += sources[i][IDX_OIL_MASS] * sectionLength;
      sourceMassFlow[2] += sources[i][IDX_WATER_MASS] * sectionLength;
    }
    lastMassBalanceRate = new MassBalanceRate(inletMassFlow, outletMassFlow, sourceMassFlow);

    return dUdt;
  }

  /**
   * Snapshot the three phase-momentum rates from a conservative rate matrix.
   *
   * @param rates conservative rates by cell
   * @return gas/oil/water momentum rates by cell
   */
  private static double[][] snapshotMomentumRates(double[][] rates) {
    double[][] snapshot = new double[rates.length][3];
    for (int cell = 0; cell < rates.length; cell++) {
      for (int phase = 0; phase < 3; phase++) {
        snapshot[cell][phase] = rates[cell][IDX_GAS_MOMENTUM + phase];
      }
    }
    return snapshot;
  }

  /**
   * Retain the additive rate contributed by one pressure/coupling operator and advance the snapshot.
   *
   * @param rates conservative rates after applying the operator
   * @param previous gas/oil/water momentum rates before applying the operator
   * @param contributions destination with three columns per operator
   * @param columnOffset first destination column for this operator
   */
  private static void captureMomentumRateContribution(double[][] rates, double[][] previous, double[][] contributions,
      int columnOffset) {
    for (int cell = 0; cell < rates.length; cell++) {
      for (int phase = 0; phase < 3; phase++) {
        double current = rates[cell][IDX_GAS_MOMENTUM + phase];
        contributions[cell][columnOffset + phase] = current - previous[cell][phase];
        previous[cell][phase] = current;
      }
    }
  }

  /**
   * Evaluate the finite-volume operator without committing its retained diagnostics.
   *
   * <p>
   * The supplied sections are trial objects and may be updated by closure evaluation. Callers that own accepted
   * sections must therefore pass clones. All evaluator-owned interface reconstructions, boundary diagnostics, phase
   * rates, and momentum-force ledgers are restored even if evaluation fails. This contract makes repeated residual and
   * finite-difference Jacobian probes deterministic.
   * </p>
   *
   * @param sections trial pipe sections
   * @param dx representative cell size in m
   * @return time derivatives with the same shape as {@link #calcRHS(TwoFluidSection[], double)}
   */
  public synchronized double[][] calcRHSTransactional(TwoFluidSection[] sections, double dx) {
    DiagnosticSnapshot saved = new DiagnosticSnapshot();
    try {
      return calcRHS(sections, dx);
    } finally {
      saved.restore();
    }
  }

  /**
   * Evaluate one trial and return its exact flux/source ledger without publishing equation diagnostics.
   *
   * <p>
   * Unlike reading diagnostic getters after {@link #calcRHSTransactional}, the returned ledger belongs to this
   * evaluation, not the preceding accepted step. Supplied sections remain caller-owned trial objects and may be updated
   * by closures. Callers must pass clones of accepted sections. The returned backflow flag describes only this
   * evaluation; an earlier sticky flag is restored independently. Concurrent callers must synchronize on this equations
   * instance when configuring it; unsynchronized legacy configuration/evaluation is not made thread-safe.
   * </p>
   *
   * @param sections trial pipe sections
   * @param dx representative cell size in m
   * @return immutable trial derivatives and phase-resolved ledgers
   */
  public synchronized TransactionalEvaluation evaluateTransactional(TwoFluidSection[] sections, double dx) {
    DiagnosticSnapshot saved = new DiagnosticSnapshot();
    try {
      outletBackflowClamped = false;
      double[][] rates = calcRHS(sections, dx);
      return new TransactionalEvaluation(rates, lastMassBalanceRate, lastPhaseMassFaceFluxes, lastEnergyFaceFluxes,
          lastBoundaryPhaseMomentumFluxes, lastBoundaryPhasePressureForces, lastDirectionalPhaseFaceFluxes,
          lastPhaseMassSourcesPerLength, lastMomentumSourceForcesPerLength, lastPressureCouplingMomentumRatesPerLength,
          interfacePressure, gasFacePressureComponents, getLastStratifiedHydrostaticPressureForces(),
          outletBackflowClamped, candidateFlowRegimes, candidateRegimeBlended);
    } finally {
      saved.restore();
    }
  }

  /** Immutable evidence from a single finite-volume operator evaluation, in gas/oil/water order. */
  public static final class TransactionalEvaluation implements Serializable {
    private static final long serialVersionUID = 1L;
    private final double[][] rates;
    private final MassBalanceRate massBalanceRate;
    private final double[][] phaseMassFaceFluxes;
    private final double[] energyFaceFluxes;
    private final double[][] boundaryPhaseMomentumFluxes;
    private final double[][] boundaryPhasePressureForces;
    private final DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes;
    private final double[][] phaseMassSourcesPerLength;
    private final double[][] momentumSourceForcesPerLength;
    private final double[][] pressureCouplingMomentumRatesPerLength;
    private final double[] interfacePressures;
    private final double[][] gasFacePressureComponents;
    private final double[][] stratifiedHydrostaticPressureForces;
    private final boolean outletBackflowClamped;
    private final PipeSection.FlowRegime[] candidateFlowRegimes;
    private final boolean[] candidateRegimeBlended;

    private TransactionalEvaluation(double[][] rates, MassBalanceRate massBalanceRate, double[][] phaseMassFaceFluxes,
        double[] energyFaceFluxes, double[][] boundaryPhaseMomentumFluxes, double[][] boundaryPhasePressureForces,
        DirectionalPhaseFaceFlux[][] directionalPhaseFaceFluxes, double[][] phaseMassSourcesPerLength,
        double[][] momentumSourceForcesPerLength, double[][] pressureCouplingMomentumRatesPerLength,
        double[] interfacePressures, double[][] gasFacePressureComponents,
        double[][] stratifiedHydrostaticPressureForces, boolean outletBackflowClamped,
        PipeSection.FlowRegime[] candidateFlowRegimes, boolean[] candidateRegimeBlended) {
      this.rates = copyMatrixArray(rates);
      this.massBalanceRate = massBalanceRate;
      this.phaseMassFaceFluxes = copyMatrixArray(phaseMassFaceFluxes);
      this.energyFaceFluxes = energyFaceFluxes.clone();
      this.boundaryPhaseMomentumFluxes = copyMatrixArray(boundaryPhaseMomentumFluxes);
      this.boundaryPhasePressureForces = copyMatrixArray(boundaryPhasePressureForces);
      this.directionalPhaseFaceFluxes = copyMatrixArray(directionalPhaseFaceFluxes);
      this.phaseMassSourcesPerLength = copyMatrixArray(phaseMassSourcesPerLength);
      this.momentumSourceForcesPerLength = copyMatrixArray(momentumSourceForcesPerLength);
      this.pressureCouplingMomentumRatesPerLength = copyMatrixArray(pressureCouplingMomentumRatesPerLength);
      this.interfacePressures = interfacePressures.clone();
      this.gasFacePressureComponents = copyMatrixArray(gasFacePressureComponents);
      this.stratifiedHydrostaticPressureForces = copyMatrixArray(stratifiedHydrostaticPressureForces);
      this.outletBackflowClamped = outletBackflowClamped;
      this.candidateFlowRegimes = candidateFlowRegimes.clone();
      this.candidateRegimeBlended = candidateRegimeBlended.clone();
    }

    /** @return conservative time derivatives, with seven columns per cell */
    public double[][] getRates() {
      return copyMatrixArray(rates);
    }

    /**
     * Return the same immutable transport ledger with additive conservative-rate corrections.
     *
     * <p>
     * This is used by separately integrated conservative source owners. Boundary, mass-source and face ledgers remain
     * unchanged; the caller owns the physical provenance and conservation proof for every supplied correction.
     * </p>
     *
     * @param corrections additive rates with the same cell and seven-variable shape as {@link #getRates()}
     * @return independent evaluation carrying the corrected conservative rates
     */
    public TransactionalEvaluation withRateCorrections(double[][] corrections) {
      if (corrections == null || corrections.length != rates.length) {
        throw new IllegalArgumentException("Rate corrections must cover every evaluation cell");
      }
      double[][] corrected = copyMatrixArray(rates);
      for (int cell = 0; cell < corrected.length; cell++) {
        if (corrections[cell] == null || corrections[cell].length != corrected[cell].length) {
          throw new IllegalArgumentException("Rate corrections must match every conservative variable");
        }
        for (int variable = 0; variable < corrected[cell].length; variable++) {
          if (!Double.isFinite(corrections[cell][variable])) {
            throw new IllegalArgumentException("Rate corrections must be finite");
          }
          corrected[cell][variable] += corrections[cell][variable];
        }
      }
      return new TransactionalEvaluation(corrected, massBalanceRate, phaseMassFaceFluxes, energyFaceFluxes,
          boundaryPhaseMomentumFluxes, boundaryPhasePressureForces, directionalPhaseFaceFluxes,
          phaseMassSourcesPerLength, momentumSourceForcesPerLength, pressureCouplingMomentumRatesPerLength,
          interfacePressures, gasFacePressureComponents, stratifiedHydrostaticPressureForces, outletBackflowClamped,
          candidateFlowRegimes, candidateRegimeBlended);
    }

    /**
     * @return defensive free flow-regime candidates in mesh order, before a transactional active-set override
     */
    public PipeSection.FlowRegime[] getCandidateFlowRegimes() {
      return candidateFlowRegimes.clone();
    }

    /**
     * @return defensive flags identifying free candidates that use continuous transition weights
     */
    public boolean[] getCandidateRegimeBlended() {
      return candidateRegimeBlended.clone();
    }

    /** @return immutable external boundary and domain source rates in kg/s */
    public MassBalanceRate getMassBalanceRate() {
      return massBalanceRate;
    }

    /** @return defensive face mass fluxes in kg/s, shape [cellCount + 1][3] */
    public double[][] getPhaseMassFaceFluxes() {
      return copyMatrixArray(phaseMassFaceFluxes);
    }

    /** @return defensive face total-energy fluxes in W, shape [cellCount + 1] */
    public double[] getEnergyFaceFluxes() {
      return energyFaceFluxes.clone();
    }

    /**
     * @return total momentum flow at inlet/outlet in N, shape [2][3] in gas/oil/water order
     */
    public double[][] getBoundaryPhaseMomentumFluxes() {
      return copyMatrixArray(boundaryPhaseMomentumFluxes);
    }

    /**
     * @return pressure traction at inlet/outlet in N, shape [2][3] in gas/oil/water order
     */
    public double[][] getBoundaryPhasePressureForces() {
      return copyMatrixArray(boundaryPhasePressureForces);
    }

    /**
     * Return the free directional mass and advective-momentum transport used at each internal face.
     *
     * <p>
     * The shape is {@code [cellCount - 1][3]} in gas, oil and water order. Immutable entries retain pressure traction
     * separately from donor advection so a mixed face solve can replace the latter without double-counting pressure.
     * </p>
     *
     * @return defensive outer copy of immutable directional face ledgers
     */
    public DirectionalPhaseFaceFlux[][] getDirectionalPhaseFaceFluxes() {
      return copyMatrixArray(directionalPhaseFaceFluxes);
    }

    /** @return defensive phase mass sources in kg/(m s), shape [cellCount][3] */
    public double[][] getPhaseMassSourcesPerLength() {
      return copyMatrixArray(phaseMassSourcesPerLength);
    }

    /**
     * @return defensive momentum-force diagnostics in N/m, shape [cellCount][6], or empty when disabled; column order
     * matches {@link TwoFluidConservationEquations#getLastMomentumSourceForcesPerLength()}
     */
    public double[][] getMomentumSourceForcesPerLength() {
      return copyMatrixArray(momentumSourceForcesPerLength);
    }

    /**
     * Return the additive phase-momentum rates contributed by pressure/coupling operators.
     *
     * <p>
     * Columns 0-2 are interfacial pressure, 3-5 virtual mass and 6-8 calibrated steady correction, each in
     * gas/oil/water order.
     * </p>
     *
     * @return defensive rates in kg/(m s2), shape [cellCount][9], or empty when diagnostics are disabled
     */
    public double[][] getPressureCouplingMomentumRatesPerLength() {
      return copyMatrixArray(pressureCouplingMomentumRatesPerLength);
    }

    /**
     * Return the internal-face pressures used by the pressure-gradient momentum operator.
     *
     * @return defensive pressure array in Pa, shape [cellCount - 1]
     */
    public double[] getInterfacePressures() {
      return interfacePressures.clone();
    }

    /**
     * Return the gas-face pressure construction owned by this trial evaluation.
     *
     * <p>
     * Columns are base interface pressure before hydrostatic correction in Pa, hydrostatic correction in Pa,
     * pressure-interpolation velocity in m/s, pressure-gradient defect in Pa/m, left/right gas holdup and left/right
     * cell pressure in Pa.
     * </p>
     *
     * @return defensive matrix with shape [cellCount - 1][8]
     */
    public double[][] getGasFacePressureComponents() {
      return copyMatrixArray(gasFacePressureComponents);
    }

    /**
     * Return the signed circular-stratified pressure force owned by this trial evaluation.
     *
     * @return defensive matrix in N, with inlet/internal/outlet rows and gas/oil/water columns; empty when disabled
     */
    public double[][] getStratifiedHydrostaticPressureForces() {
      return copyMatrixArray(stratifiedHydrostaticPressureForces);
    }

    /** @return whether this trial clamped a reversed outlet phase */
    public boolean isOutletBackflowClamped() {
      return outletBackflowClamped;
    }
  }

  /** Save buffers that closures can overwrite in place, plus immutable diagnostic objects. */
  private final class DiagnosticSnapshot {
    private final double[] savedGasHoldup = interfaceGasHoldup.clone();
    private final double[] savedLiquidHoldup = interfaceLiquidHoldup.clone();
    private final double[] savedPressure = interfacePressure.clone();
    private final double[] savedHydrostaticCorrection = hydrostaticFacePressureCorrection.clone();
    private final double[][] savedGasFacePressureComponents = copyMatrixArray(gasFacePressureComponents);
    private final double[][] savedInterfaceStratifiedPressureForce = copyMatrixArray(interfaceStratifiedPressureForce);
    private final double[][] savedBoundaryStratifiedPressureForce = copyMatrixArray(boundaryStratifiedPressureForce);
    private final double[][] savedPhaseHoldup = copyMatrixArray(interfacePhaseHoldup);
    private final double[][] savedPhasePressure = copyMatrixArray(interfacePhasePressure);
    private final TwoFluidSection savedOutlet = reconstructedOutlet;
    private final boolean savedBackflow = outletBackflowClamped;
    private final MassBalanceRate savedBalance = lastMassBalanceRate;
    private final double[][] savedFaces = copyMatrixArray(lastPhaseMassFaceFluxes);
    private final double[] savedEnergyFaces = lastEnergyFaceFluxes.clone();
    private final double[][] savedBoundaryPhaseEnergy = copyMatrixArray(lastBoundaryPhaseEnergyFluxes);
    private final double[][] savedBoundaryPhaseMomentum = copyMatrixArray(lastBoundaryPhaseMomentumFluxes);
    private final double[][] savedBoundaryPhasePressure = copyMatrixArray(lastBoundaryPhasePressureForces);
    private final DirectionalPhaseFaceFlux[][] savedDirectionalFaces = copyMatrixArray(lastDirectionalPhaseFaceFluxes);
    private final double[][] savedSources = copyMatrixArray(lastPhaseMassSourcesPerLength);
    private final double[][] savedForces = copyMatrixArray(lastMomentumSourceForcesPerLength);
    private final double[][] savedPressureCouplingRates = copyMatrixArray(lastPressureCouplingMomentumRatesPerLength);

    private void restore() {
      interfaceGasHoldup = savedGasHoldup;
      interfaceLiquidHoldup = savedLiquidHoldup;
      interfacePressure = savedPressure;
      hydrostaticFacePressureCorrection = savedHydrostaticCorrection;
      gasFacePressureComponents = savedGasFacePressureComponents;
      interfaceStratifiedPressureForce = savedInterfaceStratifiedPressureForce;
      boundaryStratifiedPressureForce = savedBoundaryStratifiedPressureForce;
      interfacePhaseHoldup = savedPhaseHoldup;
      interfacePhasePressure = savedPhasePressure;
      reconstructedOutlet = savedOutlet;
      outletBackflowClamped = savedBackflow;
      lastMassBalanceRate = savedBalance;
      lastPhaseMassFaceFluxes = savedFaces;
      lastEnergyFaceFluxes = savedEnergyFaces;
      lastBoundaryPhaseEnergyFluxes = savedBoundaryPhaseEnergy;
      lastBoundaryPhaseMomentumFluxes = savedBoundaryPhaseMomentum;
      lastBoundaryPhasePressureForces = savedBoundaryPhasePressure;
      lastDirectionalPhaseFaceFluxes = savedDirectionalFaces;
      lastPhaseMassSourcesPerLength = savedSources;
      lastMomentumSourceForcesPerLength = savedForces;
      lastPressureCouplingMomentumRatesPerLength = savedPressureCouplingRates;
    }
  }

  /**
   * Get the phase-resolved boundary and source rates from the most recent right-hand-side evaluation.
   *
   * @return immutable mass-balance rate snapshot
   */
  public MassBalanceRate getLastMassBalanceRate() {
    return lastMassBalanceRate;
  }

  /**
   * Get a defensive copy of the phase-resolved face mass flows from the most recent
   * {@link #calcRHS(TwoFluidSection[], double)} evaluation.
   *
   * @return face mass flows with shape {@code [sections.length + 1][3]}, or an empty array before the first evaluation
   */
  public double[][] getLastPhaseMassFaceFluxes() {
    double[][] snapshot = new double[lastPhaseMassFaceFluxes.length][];
    for (int face = 0; face < lastPhaseMassFaceFluxes.length; face++) {
      snapshot[face] = lastPhaseMassFaceFluxes[face].clone();
    }
    return snapshot;
  }

  /**
   * Add the most recently evaluated phase-resolved face mass flows to a caller-owned accumulator.
   *
   * <p>
   * This avoids allocating a defensive snapshot for every Runge-Kutta stage while keeping the retained internal buffer
   * encapsulated. The accumulator must have shape {@code [sections.length + 1][3]} for the most recent
   * {@link #calcRHS(TwoFluidSection[], double)} evaluation.
   * </p>
   *
   * @param accumulator destination receiving {@code weight * faceMassFlow}
   * @param weight integration-stage weight
   * @throws IllegalArgumentException if the accumulator shape is incompatible or the weight is not finite
   */
  public void accumulateLastPhaseMassFaceFluxes(double[][] accumulator, double weight) {
    if (accumulator == null || accumulator.length != lastPhaseMassFaceFluxes.length) {
      throw new IllegalArgumentException("Accumulator must match the most recent face-flux shape");
    }
    if (!Double.isFinite(weight)) {
      throw new IllegalArgumentException("Integration-stage weight must be finite");
    }
    for (int face = 0; face < lastPhaseMassFaceFluxes.length; face++) {
      if (accumulator[face] == null || accumulator[face].length != 3) {
        throw new IllegalArgumentException("Accumulator must contain three phase columns at every face");
      }
      for (int phase = 0; phase < 3; phase++) {
        accumulator[face][phase] += weight * lastPhaseMassFaceFluxes[face][phase];
      }
    }
  }

  /**
   * Add the most recent internal-face donor streams to a caller-owned Runge-Kutta accumulator.
   *
   * <p>
   * The final dimension is ordered as left-to-right then right-to-left nonnegative mass flow. Unlike the net face flux,
   * both entries may be positive for a diffusive numerical operator. Boundary faces remain represented by
   * {@link #accumulateLastPhaseMassFaceFluxes(double[][], double)} because their external donor states are handled
   * explicitly by component transport.
   * </p>
   *
   * @param accumulator destination with shape {@code [sections.length - 1][3][2]}
   * @param weight integration-stage weight
   * @throws IllegalArgumentException if dimensions or weight are invalid
   */
  public void accumulateLastDirectionalPhaseMassFaceFluxes(double[][][] accumulator, double weight) {
    if (accumulator == null || accumulator.length != lastDirectionalPhaseFaceFluxes.length
        || !Double.isFinite(weight)) {
      throw new IllegalArgumentException("Directional accumulator must match the internal faces and finite weight");
    }
    for (int face = 0; face < lastDirectionalPhaseFaceFluxes.length; face++) {
      if (accumulator[face] == null || accumulator[face].length != 3) {
        throw new IllegalArgumentException("Directional accumulator must contain three phases at every face");
      }
      for (int phase = 0; phase < 3; phase++) {
        if (accumulator[face][phase] == null || accumulator[face][phase].length != 2
            || lastDirectionalPhaseFaceFluxes[face][phase] == null) {
          throw new IllegalArgumentException("Each directional phase accumulator requires two donor streams");
        }
        accumulator[face][phase][0] += weight
            * lastDirectionalPhaseFaceFluxes[face][phase].getForwardMassFlowKgPerSecond();
        accumulator[face][phase][1] += weight
            * lastDirectionalPhaseFaceFluxes[face][phase].getReverseMassFlowKgPerSecond();
      }
    }
  }

  /**
   * Get a defensive copy of the total-energy flow at every finite-volume face.
   *
   * <p>
   * Positive values point from inlet to outlet. The first and last entries are therefore the signed inlet and outlet
   * boundary transfers needed to route accepted energy conservatively between network branches.
   * </p>
   *
   * @return face total-energy flows in W, or an empty array before the first evaluation
   */
  public double[] getLastEnergyFaceFluxes() {
    return lastEnergyFaceFluxes.clone();
  }

  /**
   * Get the well-balanced pressure correction applied at every internal finite-volume face.
   *
   * <p>
   * Positive values increase the original AUSM+ interface pressure. The correction is zero for a horizontal
   * constant-area line and is reported separately from the final interface pressure so diagnostics can distinguish
   * hydrostatic reconstruction from dynamic pressure transport.
   * </p>
   *
   * @return defensive pressure corrections in Pa, or an empty array before the first evaluation
   */
  public double[] getLastHydrostaticFacePressureCorrections() {
    return hydrostaticFacePressureCorrection.clone();
  }

  /**
   * Get the signed circular-stratified pressure forces used at every numerical face.
   *
   * <p>
   * Rows are inlet, internal faces in order, then outlet; columns are gas, oil, and water. Values are in newtons. An
   * empty matrix means the opt-in closure has not been enabled for the most recent evaluation.
   * </p>
   *
   * @return defensive face-by-phase force matrix in N
   */
  public double[][] getLastStratifiedHydrostaticPressureForces() {
    if (!stratifiedHydrostaticPressureMomentsEnabled || boundaryStratifiedPressureForce.length != 2) {
      return EMPTY_PHASE_FORCE_MATRIX;
    }
    double[][] result = new double[interfaceStratifiedPressureForce.length + 2][3];
    result[0] = boundaryStratifiedPressureForce[0].clone();
    for (int face = 0; face < interfaceStratifiedPressureForce.length; face++) {
      result[face + 1] = interfaceStratifiedPressureForce[face].clone();
    }
    result[result.length - 1] = boundaryStratifiedPressureForce[1].clone();
    return result;
  }

  /**
   * Add the most recently evaluated total-energy face flows to a caller-owned accumulator.
   *
   * @param accumulator destination receiving {@code weight * energyFlow}
   * @param weight integration-stage weight
   * @throws IllegalArgumentException if the accumulator shape is incompatible or the weight is not finite
   */
  public void accumulateLastEnergyFaceFluxes(double[] accumulator, double weight) {
    if (accumulator == null || accumulator.length != lastEnergyFaceFluxes.length) {
      throw new IllegalArgumentException("Accumulator must match the most recent energy-flux shape");
    }
    if (!Double.isFinite(weight)) {
      throw new IllegalArgumentException("Integration-stage weight must be finite");
    }
    for (int face = 0; face < lastEnergyFaceFluxes.length; face++) {
      accumulator[face] += weight * lastEnergyFaceFluxes[face];
    }
  }

  /**
   * Get phase-resolved energy flow at the external inlet and outlet faces.
   *
   * <p>
   * Rows are inlet and outlet; columns are gas, oil and water. Summing a row reproduces the corresponding first or last
   * entry of {@link #getLastEnergyFaceFluxes()} apart from floating-point round-off.
   * </p>
   *
   * @return defensive energy-flow array in W with shape {@code [2][3]}, or empty before the first evaluation
   */
  public double[][] getLastBoundaryPhaseEnergyFluxes() {
    return copyMatrixArray(lastBoundaryPhaseEnergyFluxes);
  }

  /**
   * Get phase-resolved total momentum flow at the external inlet and outlet faces.
   *
   * <p>
   * Rows are inlet and outlet; columns are gas, oil and water. Values contain advective momentum plus pressure traction
   * and use the finite-volume positive inlet-to-outlet orientation.
   * </p>
   *
   * @return defensive momentum-flow array in N with shape {@code [2][3]}, or empty before the first evaluation
   */
  public double[][] getLastBoundaryPhaseMomentumFluxes() {
    return copyMatrixArray(lastBoundaryPhaseMomentumFluxes);
  }

  /**
   * Get the pressure-traction part of the phase-resolved external momentum flows.
   *
   * <p>
   * The reported force includes the optional stratified hydrostatic pressure moment and excludes donor advection. This
   * makes the pressure term auditable independently when a boundary phase reverses.
   * </p>
   *
   * @return defensive pressure-force array in N with shape {@code [2][3]}, or empty before the first evaluation
   */
  public double[][] getLastBoundaryPhasePressureForces() {
    return copyMatrixArray(lastBoundaryPhasePressureForces);
  }

  /**
   * Add the most recently evaluated phase-resolved boundary energy flows to an accumulator.
   *
   * @param accumulator destination with inlet/outlet rows and gas/oil/water columns
   * @param weight integration-stage weight
   * @throws IllegalArgumentException if the accumulator shape is incompatible or the weight is not finite
   */
  public void accumulateLastBoundaryPhaseEnergyFluxes(double[][] accumulator, double weight) {
    if (accumulator == null || accumulator.length != lastBoundaryPhaseEnergyFluxes.length) {
      throw new IllegalArgumentException("Accumulator must match the most recent boundary energy-flux shape");
    }
    if (!Double.isFinite(weight)) {
      throw new IllegalArgumentException("Integration-stage weight must be finite");
    }
    for (int boundary = 0; boundary < lastBoundaryPhaseEnergyFluxes.length; boundary++) {
      if (accumulator[boundary] == null || accumulator[boundary].length != 3) {
        throw new IllegalArgumentException("Accumulator must contain three phase columns at each boundary");
      }
      for (int phase = 0; phase < 3; phase++) {
        accumulator[boundary][phase] += weight * lastBoundaryPhaseEnergyFluxes[boundary][phase];
      }
    }
  }

  /**
   * Add the most recently evaluated boundary momentum flows to caller-owned accumulators.
   *
   * @param momentumAccumulator total momentum-flow destination with inlet/outlet rows and three phase columns
   * @param pressureAccumulator pressure-traction destination with inlet/outlet rows and three phase columns
   * @param weight integration-stage weight
   * @throws IllegalArgumentException if either shape is incompatible or the weight is not finite
   */
  public void accumulateLastBoundaryPhaseMomentumFluxes(double[][] momentumAccumulator, double[][] pressureAccumulator,
      double weight) {
    validateBoundaryPhaseAccumulator(momentumAccumulator, weight);
    validateBoundaryPhaseAccumulator(pressureAccumulator, weight);
    for (int boundary = 0; boundary < lastBoundaryPhaseMomentumFluxes.length; boundary++) {
      for (int phase = 0; phase < 3; phase++) {
        momentumAccumulator[boundary][phase] += weight * lastBoundaryPhaseMomentumFluxes[boundary][phase];
        pressureAccumulator[boundary][phase] += weight * lastBoundaryPhasePressureForces[boundary][phase];
      }
    }
  }

  /** Validate a two-boundary, three-phase accumulator. */
  private void validateBoundaryPhaseAccumulator(double[][] accumulator, double weight) {
    if (accumulator == null || accumulator.length != lastBoundaryPhaseMomentumFluxes.length
        || !Double.isFinite(weight)) {
      throw new IllegalArgumentException("Accumulator must match the boundary momentum shape and finite weight");
    }
    for (int boundary = 0; boundary < accumulator.length; boundary++) {
      if (accumulator[boundary] == null || accumulator[boundary].length != 3) {
        throw new IllegalArgumentException("Accumulator must contain three phase columns at each boundary");
      }
    }
  }

  /**
   * Add the most recently evaluated cell phase-mass sources to a caller-owned accumulator.
   *
   * <p>
   * Rows are finite-volume cells and columns are gas, oil, and water in kg/(m s). This is the source counterpart to
   * {@link #accumulateLastPhaseMassFaceFluxes(double[][], double)} and lets component transport use the same
   * Runge-Kutta stage weights as the accepted hydrodynamic phase masses.
   * </p>
   *
   * @param accumulator destination receiving {@code weight * sourceRate}
   * @param weight integration-stage weight
   */
  public void accumulateLastPhaseMassSourcesPerLength(double[][] accumulator, double weight) {
    if (accumulator == null || accumulator.length != lastPhaseMassSourcesPerLength.length) {
      throw new IllegalArgumentException("Accumulator must match the most recent phase-source shape");
    }
    if (!Double.isFinite(weight)) {
      throw new IllegalArgumentException("Accumulator weight must be finite");
    }
    for (int cell = 0; cell < lastPhaseMassSourcesPerLength.length; cell++) {
      if (accumulator[cell] == null || accumulator[cell].length != 3) {
        throw new IllegalArgumentException("Accumulator must contain three phase columns at every cell");
      }
      for (int phase = 0; phase < 3; phase++) {
        accumulator[cell][phase] += weight * lastPhaseMassSourcesPerLength[cell][phase];
      }
    }
  }

  /**
   * Calculate phase-resolved mass flow at every finite-volume face from the same boundary and AUSM+ fluxes used by the
   * conservative equations.
   *
   * <p>
   * Rows are faces from inlet through outlet; columns are gas, oil, and water in kg/s. A positive value points in the
   * increasing section-index direction. CLOSED boundaries explicitly suppress external transport after reconstruction,
   * so their external face flow is exactly zero while internal convection remains available.
   * </p>
   *
   * @param sections current finite-volume sections
   * @param dx minimum mesh spacing in metres, retained for consistency with the spatial flux API
   * @return face mass flows with shape {@code [sections.length + 1][3]}
   * @throws IllegalArgumentException if {@code sections} is null or empty
   */
  public double[][] calcPhaseMassFaceFluxes(TwoFluidSection[] sections, double dx) {
    if (sections == null || sections.length == 0) {
      throw new IllegalArgumentException("At least one section is required to calculate face fluxes");
    }

    double[][] interfaceFluxes = calcInterfaceFluxes(sections, dx);
    double[] inletFlux = calcInletFlux(sections[0], inletFacePressure(sections));
    TwoFluidSection outletBoundary = reconstructedOutlet == null ? sections[sections.length - 1] : reconstructedOutlet;
    double[] outletFlux = calcOutletFlux(outletBoundary, outletFacePressure(sections, outletBoundary));
    return populatePhaseMassFaceFluxes(null, sections.length, interfaceFluxes, inletFlux, outletFlux);
  }

  /**
   * Populate a caller-provided face-flux buffer, allocating only when its face count is incompatible.
   *
   * @param phaseMassFaceFluxes reusable destination, or {@code null}
   * @param sectionCount number of finite-volume sections
   * @param interfaceFluxes conservative fluxes at internal faces
   * @param inletFlux conservative inlet-face flux
   * @param outletFlux conservative outlet-face flux
   * @return populated face mass flows with gas, oil, and water columns
   */
  private double[][] populatePhaseMassFaceFluxes(double[][] phaseMassFaceFluxes, int sectionCount,
      double[][] interfaceFluxes, double[] inletFlux, double[] outletFlux) {
    if (phaseMassFaceFluxes == null || phaseMassFaceFluxes.length != sectionCount + 1) {
      phaseMassFaceFluxes = new double[sectionCount + 1][3];
    }
    phaseMassFaceFluxes[0][0] = inletFlux[IDX_GAS_MASS];
    phaseMassFaceFluxes[0][1] = inletFlux[IDX_OIL_MASS];
    phaseMassFaceFluxes[0][2] = inletFlux[IDX_WATER_MASS];

    for (int face = 1; face < sectionCount; face++) {
      double[] interfaceFlux = interfaceFluxes[face - 1];
      phaseMassFaceFluxes[face][0] = interfaceFlux[IDX_GAS_MASS];
      phaseMassFaceFluxes[face][1] = interfaceFlux[IDX_OIL_MASS];
      phaseMassFaceFluxes[face][2] = interfaceFlux[IDX_WATER_MASS];
    }

    phaseMassFaceFluxes[sectionCount][0] = outletFlux[IDX_GAS_MASS];
    phaseMassFaceFluxes[sectionCount][1] = outletFlux[IDX_OIL_MASS];
    phaseMassFaceFluxes[sectionCount][2] = outletFlux[IDX_WATER_MASS];
    return phaseMassFaceFluxes;
  }

  /**
   * Populate a caller-provided total-energy face-flux buffer.
   *
   * @param energyFaceFluxes reusable destination, or {@code null}
   * @param sectionCount number of finite-volume sections
   * @param interfaceFluxes conservative fluxes at internal faces
   * @param inletFlux conservative inlet-face flux
   * @param outletFlux conservative outlet-face flux
   * @return populated total-energy face flows in W
   */
  private double[] populateEnergyFaceFluxes(double[] energyFaceFluxes, int sectionCount, double[][] interfaceFluxes,
      double[] inletFlux, double[] outletFlux) {
    if (energyFaceFluxes == null || energyFaceFluxes.length != sectionCount + 1) {
      energyFaceFluxes = new double[sectionCount + 1];
    }
    energyFaceFluxes[0] = inletFlux[IDX_ENERGY];
    for (int face = 1; face < sectionCount; face++) {
      energyFaceFluxes[face] = interfaceFluxes[face - 1][IDX_ENERGY];
    }
    energyFaceFluxes[sectionCount] = outletFlux[IDX_ENERGY];
    return energyFaceFluxes;
  }

  /**
   * Calculate inlet flux using the inlet cell state. This represents mass entering the domain from the inlet stream.
   * Uses holdups directly (set by steady state or BC) rather than computing from mass per length to avoid feedback from
   * cell depletion.
   *
   * @param sec the inlet pipe section
   * @param facePressure pressure at the external inlet face in Pa, see {@link #inletFacePressure}
   * @return array of flux values for each conserved variable
   */
  private double[] calcInletFlux(TwoFluidSection sec, double facePressure) {
    ensureBoundaryPhaseEnergyBuffer();
    ensureBoundaryPhaseMomentumBuffer();
    for (int phase = 0; phase < 3; phase++) {
      lastBoundaryPhaseEnergyFluxes[0][phase] = 0.0;
      lastBoundaryPhaseMomentumFluxes[0][phase] = 0.0;
      lastBoundaryPhasePressureForces[0][phase] = 0.0;
    }
    TwoFluidSection interior = sec;
    TwoFluidSection boundary = inletFaceState(sec);
    StratifiedPressureFace stratified = stratifiedHydrostaticPressureMomentsEnabled
        ? calculateStratifiedPressureFace(interior, interior,
            new PhaseState[] {createGasState(interior), createLiquidPhaseState(interior, false),
                createLiquidPhaseState(interior, true)},
            new PhaseState[] {createGasState(interior), createLiquidPhaseState(interior, false),
                createLiquidPhaseState(interior, true)},
            new double[] {interior.getGasHoldup(), interior.getOilHoldup(), interior.getWaterHoldup()})
        : NO_STRATIFIED_PRESSURE;
    if (stratifiedHydrostaticPressureMomentsEnabled) {
      boundaryStratifiedPressureForce[0] = stratified.force.clone();
    }
    if (inletClosed) {
      double[] closedFlux = closedFaceFlux(interior, stratified.force);
      recordBoundaryMomentum(0, closedFlux,
          new double[] {interior.getGasHoldup() * facePressure * interior.getArea() + stratified.force[0],
              interior.getOilHoldup() * facePressure * interior.getArea() + stratified.force[1],
              interior.getWaterHoldup() * facePressure * interior.getArea() + stratified.force[2]});
      return closedFlux;
    }
    double[] flux = new double[NUM_EQUATIONS];
    double A = interior.getArea();

    // Gas flux (positive velocity means flow INTO domain)
    // The external state owns inflow; the first physical cell owns outflow.
    double vG = boundary.getGasVelocity();
    TwoFluidSection gasDonor = inletDonor(interior, boundary, vG);
    double gasArea = gasDonor.getArea();
    double rhoG = gasDonor.getGasDensity();
    if (!Double.isFinite(rhoG) || rhoG <= 0.0)
      rhoG = 1.0; // Default gas density
    double alphaG = gasDonor.getGasHoldup();
    alphaG = Math.max(0.0, Math.min(1.0, alphaG));
    flux[IDX_GAS_MASS] = alphaG == 0.0 ? 0.0 : alphaG * rhoG * vG * gasArea;
    double pressureAlphaG = Math.max(0.0, Math.min(1.0, interior.getGasHoldup()));
    flux[IDX_GAS_MOMENTUM] = (alphaG == 0.0 ? 0.0 : alphaG * rhoG * vG * vG * gasArea)
        + pressureAlphaG * facePressure * A;
    flux[IDX_GAS_MOMENTUM] += stratified.force[0];

    // Oil flux - use holdup directly for inlet BC stability
    double vO = boundary.getOilVelocity();
    TwoFluidSection oilDonor = inletDonor(interior, boundary, vO);
    double oilArea = oilDonor.getArea();
    double rhoO = oilDonor.getOilDensity();
    if (!Double.isFinite(rhoO) || rhoO <= 0.0)
      rhoO = 700.0; // Default oil density
    double alphaO = oilDonor.getOilHoldup();
    // Phase-resolved boundary holdup is authoritative, including positive traces
    // smaller than the rounding error in gas holdup.
    alphaO = Math.max(0, Math.min(1.0, alphaO));
    flux[IDX_OIL_MASS] = alphaO == 0.0 ? 0.0 : alphaO * rhoO * vO * oilArea;
    double pressureAlphaO = Math.max(0.0, Math.min(1.0, interior.getOilHoldup()));
    flux[IDX_OIL_MOMENTUM] = (alphaO == 0.0 ? 0.0 : alphaO * rhoO * vO * vO * oilArea)
        + pressureAlphaO * facePressure * A;
    flux[IDX_OIL_MOMENTUM] += stratified.force[1];

    // Water flux - use holdup directly for inlet BC stability
    double vW = boundary.getWaterVelocity();
    TwoFluidSection waterDonor = inletDonor(interior, boundary, vW);
    double waterArea = waterDonor.getArea();
    double rhoW = waterDonor.getWaterDensity();
    if (!Double.isFinite(rhoW) || rhoW <= 0.0)
      rhoW = 1000.0; // Default water density
    double alphaW = waterDonor.getWaterHoldup();
    // Do not subtract other phase holdups to recover this phase's availability.
    alphaW = Math.max(0, Math.min(1.0, alphaW));
    flux[IDX_WATER_MASS] = alphaW == 0.0 ? 0.0 : alphaW * rhoW * vW * waterArea;
    double pressureAlphaW = Math.max(0.0, Math.min(1.0, interior.getWaterHoldup()));
    flux[IDX_WATER_MOMENTUM] = (alphaW == 0.0 ? 0.0 : alphaW * rhoW * vW * vW * waterArea)
        + pressureAlphaW * facePressure * A;
    flux[IDX_WATER_MOMENTUM] += stratified.force[2];

    // Energy flux
    if (includeEnergyEquation) {
      double HG = gasDonor.getGasEnthalpy();
      double HO = oilDonor.getOilEnthalpy();
      double HW = waterDonor.getWaterEnthalpy();
      // Exactly absent phases have no enthalpy flux even when their unused properties are non-finite.
      lastBoundaryPhaseEnergyFluxes[0][0] = alphaG == 0.0 ? 0.0 : flux[IDX_GAS_MASS] * (HG + 0.5 * vG * vG);
      lastBoundaryPhaseEnergyFluxes[0][1] = alphaO == 0.0 ? 0.0 : flux[IDX_OIL_MASS] * (HO + 0.5 * vO * vO);
      lastBoundaryPhaseEnergyFluxes[0][2] = alphaW == 0.0 ? 0.0 : flux[IDX_WATER_MASS] * (HW + 0.5 * vW * vW);
      lastBoundaryPhaseEnergyFluxes[0][0] += stratifiedPressureWork(flux[IDX_GAS_MASS], rhoG, stratified.force[0],
          stratified.area[0]);
      lastBoundaryPhaseEnergyFluxes[0][1] += stratifiedPressureWork(flux[IDX_OIL_MASS], rhoO, stratified.force[1],
          stratified.area[1]);
      lastBoundaryPhaseEnergyFluxes[0][2] += stratifiedPressureWork(flux[IDX_WATER_MASS], rhoW, stratified.force[2],
          stratified.area[2]);
      flux[IDX_ENERGY] = lastBoundaryPhaseEnergyFluxes[0][0] + lastBoundaryPhaseEnergyFluxes[0][1]
          + lastBoundaryPhaseEnergyFluxes[0][2];
    }

    recordBoundaryMomentum(0, flux,
        new double[] {pressureAlphaG * facePressure * A + stratified.force[0],
            pressureAlphaO * facePressure * A + stratified.force[1],
            pressureAlphaW * facePressure * A + stratified.force[2]});
    return flux;
  }

  /**
   * Select the physical upwind donor at the inlet without changing the signed face velocity.
   *
   * @param interior first finite-volume cell
   * @param boundary prescribed external face state
   * @param velocity signed phase velocity, positive into the pipe
   * @return external state for inflow, or the first cell for outflow
   */
  private static TwoFluidSection inletDonor(TwoFluidSection interior, TwoFluidSection boundary, double velocity) {
    return velocity >= 0.0 ? boundary : interior;
  }

  /**
   * Calculate outlet flux using upwind scheme (transmissive boundary).
   *
   * <p>
   * By default, each reversed phase velocity is clamped at zero because a one-way transmissive boundary has no upstream
   * state to advect in. When signed outlet flow is explicitly enabled, an explicit outlet donor supplied through
   * {@link #setOutletBoundaryState(TwoFluidSection)} provides phase density, holdup and enthalpy for reversed flow. The
   * legacy zero-gradient interior donor remains available when no external state is supplied. Use signed flow only with
   * a well-posed pressure-momentum model and a boundary whose physical interpretation permits fallback.
   * </p>
   *
   * <p>
   * Use the recovered phase fractions consistently with the internal faces and pressure source. Nonlinear trial states
   * need not satisfy volume closure yet. Recomputing and independently clipping mass/(density*area) here would
   * introduce a kink at a single-phase endpoint and give incompatible mass and pressure Jacobian columns, even along a
   * direction that preserves volume. At a volume-closed state the recovered fractions have the same phase inventories,
   * including positive trace phases.
   * </p>
   *
   * @param sec the outlet pipe section
   * @param facePressure pressure at the external outlet face in Pa, see {@link #outletFacePressure}
   * @return array of flux values for each conserved variable
   */
  private double[] calcOutletFlux(TwoFluidSection sec, double facePressure) {
    ensureBoundaryPhaseEnergyBuffer();
    ensureBoundaryPhaseMomentumBuffer();
    for (int phase = 0; phase < 3; phase++) {
      lastBoundaryPhaseEnergyFluxes[1][phase] = 0.0;
      lastBoundaryPhaseMomentumFluxes[1][phase] = 0.0;
      lastBoundaryPhasePressureForces[1][phase] = 0.0;
    }
    StratifiedPressureFace stratified = stratifiedHydrostaticPressureMomentsEnabled ? calculateStratifiedPressureFace(
        sec, sec,
        new PhaseState[] {createGasState(sec), createLiquidPhaseState(sec, false), createLiquidPhaseState(sec, true)},
        new PhaseState[] {createGasState(sec), createLiquidPhaseState(sec, false), createLiquidPhaseState(sec, true)},
        new double[] {sec.getGasHoldup(), sec.getOilHoldup(), sec.getWaterHoldup()}) : NO_STRATIFIED_PRESSURE;
    if (stratifiedHydrostaticPressureMomentsEnabled) {
      boundaryStratifiedPressureForce[1] = stratified.force.clone();
    }
    if (outletClosed) {
      double[] closedFlux = closedFaceFlux(sec, stratified.force);
      recordBoundaryMomentum(1, closedFlux,
          new double[] {sec.getGasHoldup() * facePressure * sec.getArea() + stratified.force[0],
              sec.getOilHoldup() * facePressure * sec.getArea() + stratified.force[1],
              sec.getWaterHoldup() * facePressure * sec.getArea() + stratified.force[2]});
      return closedFlux;
    }
    double[] flux = new double[NUM_EQUATIONS];
    double A = sec.getArea();

    if (!allowOutletPhaseBackflow && (sec.getGasHoldup() > 0.0 && sec.getGasVelocity() < 0.0
        || !gasOnlyOutletTakeoff && sec.getOilHoldup() > 0.0 && sec.getOilVelocity() < 0.0
        || !gasOnlyOutletTakeoff && sec.getWaterHoldup() > 0.0 && sec.getWaterVelocity() < 0.0)) {
      outletBackflowClamped = true;
    }

    // The external donor owns advection only. Pressure traction uses the same interior/reconstructed
    // phase fractions as applyInterfacialPressure, including absent and trace phases.
    // Gas flux (positive velocity means outflow) - use default density if not set
    double vG = allowOutletPhaseBackflow ? sec.getGasVelocity() : Math.max(0.0, sec.getGasVelocity());
    TwoFluidSection gasDonor = outletDonor(sec, vG);
    double rhoG = gasDonor.getGasDensity();
    if (!Double.isFinite(rhoG) || rhoG <= 0.0)
      rhoG = 1.0; // Default gas density
    double alphaG = gasDonor.getGasHoldup();
    flux[IDX_GAS_MASS] = alphaG == 0.0 ? 0.0 : alphaG * rhoG * vG * A;
    flux[IDX_GAS_MOMENTUM] = (alphaG == 0.0 ? 0.0 : alphaG * rhoG * vG * vG * A)
        + sec.getGasHoldup() * facePressure * A;
    flux[IDX_GAS_MOMENTUM] += stratified.force[0];

    // Oil flux - use default density if not set
    double vO = gasOnlyOutletTakeoff ? 0.0
        : allowOutletPhaseBackflow ? sec.getOilVelocity() : Math.max(0.0, sec.getOilVelocity());
    TwoFluidSection oilDonor = outletDonor(sec, vO);
    double rhoO = oilDonor.getOilDensity();
    if (!Double.isFinite(rhoO) || rhoO <= 0.0)
      rhoO = 700.0; // Default oil density
    // Recover oil and water independently; subtracting gas holdup would erase positive trace liquid.
    double alphaO = oilDonor.getOilHoldup();
    flux[IDX_OIL_MASS] = alphaO == 0.0 ? 0.0 : alphaO * rhoO * vO * A;
    flux[IDX_OIL_MOMENTUM] = (alphaO == 0.0 ? 0.0 : alphaO * rhoO * vO * vO * A)
        + sec.getOilHoldup() * facePressure * A;
    flux[IDX_OIL_MOMENTUM] += stratified.force[1];

    // Water flux - use default density if not set
    double vW = gasOnlyOutletTakeoff ? 0.0
        : allowOutletPhaseBackflow ? sec.getWaterVelocity() : Math.max(0.0, sec.getWaterVelocity());
    TwoFluidSection waterDonor = outletDonor(sec, vW);
    double rhoW = waterDonor.getWaterDensity();
    if (!Double.isFinite(rhoW) || rhoW <= 0.0)
      rhoW = 1000.0; // Default water density
    double alphaW = waterDonor.getWaterHoldup();
    flux[IDX_WATER_MASS] = alphaW == 0.0 ? 0.0 : alphaW * rhoW * vW * A;
    flux[IDX_WATER_MOMENTUM] = (alphaW == 0.0 ? 0.0 : alphaW * rhoW * vW * vW * A)
        + sec.getWaterHoldup() * facePressure * A;
    flux[IDX_WATER_MOMENTUM] += stratified.force[2];

    // Energy flux
    if (includeEnergyEquation) {
      double HG = gasDonor.getGasEnthalpy();
      double HO = oilDonor.getOilEnthalpy();
      double HW = waterDonor.getWaterEnthalpy();
      // Exactly absent phases have no enthalpy flux even when their unused properties are non-finite.
      lastBoundaryPhaseEnergyFluxes[1][0] = (alphaG == 0.0 ? 0.0 : alphaG * rhoG * vG * (HG + 0.5 * vG * vG)) * A;
      lastBoundaryPhaseEnergyFluxes[1][1] = (alphaO == 0.0 ? 0.0 : alphaO * rhoO * vO * (HO + 0.5 * vO * vO)) * A;
      lastBoundaryPhaseEnergyFluxes[1][2] = (alphaW == 0.0 ? 0.0 : alphaW * rhoW * vW * (HW + 0.5 * vW * vW)) * A;
      lastBoundaryPhaseEnergyFluxes[1][0] += stratifiedPressureWork(flux[IDX_GAS_MASS], rhoG, stratified.force[0],
          stratified.area[0]);
      lastBoundaryPhaseEnergyFluxes[1][1] += stratifiedPressureWork(flux[IDX_OIL_MASS], rhoO, stratified.force[1],
          stratified.area[1]);
      lastBoundaryPhaseEnergyFluxes[1][2] += stratifiedPressureWork(flux[IDX_WATER_MASS], rhoW, stratified.force[2],
          stratified.area[2]);
      flux[IDX_ENERGY] = lastBoundaryPhaseEnergyFluxes[1][0] + lastBoundaryPhaseEnergyFluxes[1][1]
          + lastBoundaryPhaseEnergyFluxes[1][2];
    }

    recordBoundaryMomentum(1, flux,
        new double[] {sec.getGasHoldup() * facePressure * A + stratified.force[0],
            sec.getOilHoldup() * facePressure * A + stratified.force[1],
            sec.getWaterHoldup() * facePressure * A + stratified.force[2]});
    return flux;
  }

  private void ensureBoundaryPhaseEnergyBuffer() {
    if (lastBoundaryPhaseEnergyFluxes.length != 2) {
      lastBoundaryPhaseEnergyFluxes = new double[2][3];
    }
  }

  /** Ensure external phase-momentum diagnostic buffers have their fixed shape. */
  private void ensureBoundaryPhaseMomentumBuffer() {
    if (lastBoundaryPhaseMomentumFluxes.length != 2) {
      lastBoundaryPhaseMomentumFluxes = new double[2][3];
    }
    if (lastBoundaryPhasePressureForces.length != 2) {
      lastBoundaryPhasePressureForces = new double[2][3];
    }
  }

  /** Record total and pressure-only phase momentum flows for one external face. */
  private void recordBoundaryMomentum(int boundary, double[] flux, double[] pressureForces) {
    int[] momentumIndices = {IDX_GAS_MOMENTUM, IDX_OIL_MOMENTUM, IDX_WATER_MOMENTUM};
    for (int phase = 0; phase < 3; phase++) {
      lastBoundaryPhaseMomentumFluxes[boundary][phase] = flux[momentumIndices[phase]];
      lastBoundaryPhasePressureForces[boundary][phase] = pressureForces[phase];
    }
  }

  /**
   * Select the external thermodynamic donor only for explicitly enabled reversed outlet flow.
   *
   * @param interior interior or reconstructed outlet state
   * @param velocity signed phase velocity in m/s
   * @return external donor for reverse flow, otherwise the interior state
   */
  private TwoFluidSection outletDonor(TwoFluidSection interior, double velocity) {
    return allowOutletPhaseBackflow && velocity < 0.0 && outletBoundaryState != null ? outletBoundaryState : interior;
  }

  /** A closed face carries pressure traction but no advected mass or energy. */
  private double[] closedFaceFlux(TwoFluidSection sec, double[] stratifiedForce) {
    double[] flux = new double[NUM_EQUATIONS];
    double pressureForce = sec.getPressure() * sec.getArea();
    flux[IDX_GAS_MOMENTUM] = sec.getGasHoldup() * pressureForce + stratifiedForce[0];
    flux[IDX_OIL_MOMENTUM] = sec.getOilHoldup() * pressureForce + stratifiedForce[1];
    flux[IDX_WATER_MOMENTUM] = sec.getWaterHoldup() * pressureForce + stratifiedForce[2];
    return flux;
  }

  /**
   * Update closure relations for all sections.
   *
   * @param sections array of pipe sections to update
   */
  private void updateClosureRelations(TwoFluidSection[] sections) {
    candidateFlowRegimes = new PipeSection.FlowRegime[sections.length];
    candidateRegimeBlended = new boolean[sections.length];
    if (frozenFlowRegimes != null && frozenFlowRegimes.length != sections.length) {
      throw new IllegalStateException("Frozen flow-regime count must match the trial mesh");
    }
    for (int cell = 0; cell < sections.length; cell++) {
      TwoFluidSection sec = sections[cell];
      boolean wasGasAgitated = TwoFluidSection.isGasAgitatedLiquid(sec.getFlowRegime());
      sec.updateThreePhaseProperties();

      // Classify the free candidate first. The transactional active set may then retain a
      // hard choice while Newton probes cross the detector boundary.
      flowRegimeDetector.classify(sec);
      candidateFlowRegimes[cell] = sec.getFlowRegime();
      candidateRegimeBlended[cell] = sec.getRegimeWeights() != null;
      if (frozenFlowRegimes != null
          && isSlugDispersedTransition(frozenFlowRegimes[cell], candidateFlowRegimes[cell])) {
        sec.setFlowRegime(frozenFlowRegimes[cell]);
      }
      if (TwoFluidSection.isGasAgitatedLiquid(sec.getFlowRegime()) != wasGasAgitated) {
        // The oil-water mixing scale depends on the final regime used by this evaluation. Re-detect so the oil-water
        // drag uses the same active choice as the other closures (#5046).
        sec.updateThreePhaseProperties();
      }
      Map<PipeSection.FlowRegime, Double> regimeWeights = sec.getRegimeWeights();

      // A non-zero stratified share uses the same segment geometry on both sides
      // of the transition, avoiding a second hard switch in the source terms.
      PipeSection.FlowRegime regime = sec.getFlowRegime();
      if (regime == PipeSection.FlowRegime.STRATIFIED_SMOOTH || regime == PipeSection.FlowRegime.STRATIFIED_WAVY
          || hasStratifiedShare(regimeWeights)) {
        sec.updateStratifiedGeometry();
      }

      WallFriction.WallFrictionResult wallResult = calculateWallFriction(sec, regimeWeights);
      sec.setGasWallShear(wallResult.gasWallShear);
      sec.setLiquidWallShear(wallResult.liquidWallShear);

      InterfacialFriction.InterfacialFrictionResult ifResult = calculateInterfacialFriction(sec, regimeWeights);
      sec.setInterfacialShear(ifResult.interfacialShear);
      sec.setInterfacialWidth(ifResult.interfacialAreaPerLength);

      EntrainmentDeposition.EntrainmentResult entrainment = calculateEntrainment(sec, regimeWeights);
      sec.setEntrainmentFraction(entrainment.entrainmentFraction);
      sec.setEntrainedDropletDiameter(entrainment.dropletDiameter);

      double gasCarryoverNumber = calcInclinedSectionGasCarryoverNumber(sec);
      sec.setInclinedSectionGasCarryoverNumber(gasCarryoverNumber);
      sec.setInclinedSectionLiquidFallbackPotential(gasCarryoverNumber < 1.0);
    }
  }

  /**
   * Return whether two hard choices cross the mutually exclusive slug/dispersed-bubble source ownership boundary.
   *
   * @param first first regime, or null
   * @param second second regime, or null
   * @return true only for a slug to dispersed-bubble transition in either direction
   */
  private static boolean isSlugDispersedTransition(PipeSection.FlowRegime first,
      PipeSection.FlowRegime second) {
    return first == PipeSection.FlowRegime.SLUG && second == PipeSection.FlowRegime.DISPERSED_BUBBLE
        || first == PipeSection.FlowRegime.DISPERSED_BUBBLE && second == PipeSection.FlowRegime.SLUG;
  }

  /**
   * Returns whether continuous closure blending includes stratified geometry.
   *
   * @param weights dimensionless normalized regime weights, or {@code null} outside a transition
   * @return {@code true} when a stratified closure has non-zero weight
   */
  private static boolean hasStratifiedShare(Map<PipeSection.FlowRegime, Double> weights) {
    return weights != null && (weights.containsKey(PipeSection.FlowRegime.STRATIFIED_SMOOTH)
        || weights.containsKey(PipeSection.FlowRegime.STRATIFIED_WAVY));
  }

  /**
   * Calculates wall shear from the active regime or its continuous transition weights.
   *
   * @param sec local pipe state
   * @param weights dimensionless normalized regime weights, or {@code null} outside a transition
   * @return wall-friction result in Pa
   */
  private WallFriction.WallFrictionResult calculateWallFriction(TwoFluidSection sec,
      Map<PipeSection.FlowRegime, Double> weights) {
    if (sharedSlugForceBalanceEnabled && SlugForceBalance.applies(sec)) {
      SlugForceBalance.Forces force = sharedSlugForceBalance.evaluate(sec);
      WallFriction.WallFrictionResult result = new WallFriction.WallFrictionResult();
      result.gasWallForcePerLength = force.gasWall;
      result.liquidWallForcePerLength = force.liquidWall;
      result.gasWallResistance = force.gasWallResistance;
      result.liquidWallResistance = force.liquidWallResistance;
      result.gasMixtureResistance = force.gasMixtureResistance;
      result.liquidMixtureResistance = force.liquidMixtureResistance;
      result.gasWallShear = force.gasWall / (Math.PI * sec.getDiameter());
      result.liquidWallShear = force.liquidWall / (Math.PI * sec.getDiameter());
      return result;
    }
    if (weights == null) {
      return wallFriction.calculate(sec.getFlowRegime(), sec.getGasVelocity(), sec.getLiquidVelocity(),
          sec.getGasDensity(), sec.getLiquidDensity(), sec.getGasViscosity(), sec.getLiquidViscosity(),
          sec.getLiquidHoldup(), sec.getDiameter(), sec.getRoughness());
    }

    WallFriction.WallFrictionResult blended = new WallFriction.WallFrictionResult();
    for (Map.Entry<PipeSection.FlowRegime, Double> entry : weights.entrySet()) {
      WallFriction.WallFrictionResult component = wallFriction.calculate(entry.getKey(), sec.getGasVelocity(),
          sec.getLiquidVelocity(), sec.getGasDensity(), sec.getLiquidDensity(), sec.getGasViscosity(),
          sec.getLiquidViscosity(), sec.getLiquidHoldup(), sec.getDiameter(), sec.getRoughness());
      blended.gasWallShear += entry.getValue() * component.gasWallShear;
      blended.liquidWallShear += entry.getValue() * component.liquidWallShear;
      blended.gasWallForcePerLength += entry.getValue() * component.gasWallForcePerLength;
      blended.liquidWallForcePerLength += entry.getValue() * component.liquidWallForcePerLength;
      blended.gasWallResistance += entry.getValue() * component.gasWallResistance;
      blended.liquidWallResistance += entry.getValue() * component.liquidWallResistance;
      blended.gasMixtureResistance += entry.getValue() * component.gasMixtureResistance;
      blended.liquidMixtureResistance += entry.getValue() * component.liquidMixtureResistance;
    }
    return blended;
  }

  /**
   * Calculates interfacial shear from the active regime or its transition weights.
   *
   * <p>
   * The momentum source uses shear multiplied by interface area per length. Blend that force directly, then recover an
   * effective shear on the blended area. Multiplying independently averaged shear and area would introduce cross terms
   * between different regimes and would not preserve their weighted momentum transfer.
   * </p>
   *
   * @param sec local pipe state
   * @param weights dimensionless normalized regime weights, or {@code null} outside a transition
   * @return interfacial shear in Pa and area per length in m
   */
  private InterfacialFriction.InterfacialFrictionResult calculateInterfacialFriction(TwoFluidSection sec,
      Map<PipeSection.FlowRegime, Double> weights) {
    if (weights == null) {
      return calculateRegimeInterfacialFriction(sec, sec.getFlowRegime());
    }

    InterfacialFriction.InterfacialFrictionResult blended = new InterfacialFriction.InterfacialFrictionResult();
    double weightedForcePerLength = 0.0;
    for (Map.Entry<PipeSection.FlowRegime, Double> entry : weights.entrySet()) {
      InterfacialFriction.InterfacialFrictionResult component = calculateRegimeInterfacialFriction(sec, entry.getKey());
      weightedForcePerLength += entry.getValue() * component.interfacialShear * component.interfacialAreaPerLength;
      blended.interfacialAreaPerLength += entry.getValue() * component.interfacialAreaPerLength;
    }
    if (blended.interfacialAreaPerLength > 0.0) {
      blended.interfacialShear = weightedForcePerLength / blended.interfacialAreaPerLength;
    }
    return blended;
  }

  /**
   * Preserve independently represented trace gas in each bubble contribution, including blended regimes.
   *
   * @param sec current phase state
   * @param regime individual closure regime
   * @return native interfacial force representation
   */
  private InterfacialFriction.InterfacialFrictionResult calculateRegimeInterfacialFriction(TwoFluidSection sec,
      PipeSection.FlowRegime regime) {
    if (isDispersedBubbleRegime(regime)) {
      return interfacialFriction.calculateBubbleWithGasHoldup(sec.getGasVelocity(), sec.getLiquidVelocity(),
          sec.getGasDensity(), sec.getLiquidDensity(), sec.getGasViscosity(), sec.getLiquidViscosity(),
          sec.getGasHoldup(), sec.getDiameter(), sec.getSurfaceTension());
    }
    return interfacialFriction.calculate(regime, sec.getGasVelocity(), sec.getLiquidVelocity(), sec.getGasDensity(),
        sec.getLiquidDensity(), sec.getGasViscosity(), sec.getLiquidViscosity(), sec.getLiquidHoldup(),
        sec.getDiameter(), sec.getSurfaceTension());
  }

  /**
   * Calculates entrainment properties from the active regime or its transition weights.
   *
   * @param sec local pipe state
   * @param weights dimensionless normalized regime weights, or {@code null} outside a transition
   * @return dimensionless entrainment fraction and droplet diameter in m
   */
  private EntrainmentDeposition.EntrainmentResult calculateEntrainment(TwoFluidSection sec,
      Map<PipeSection.FlowRegime, Double> weights) {
    if (weights == null) {
      return entrainmentDeposition.calculate(sec.getFlowRegime(), sec.getGasVelocity(), sec.getLiquidVelocity(),
          sec.getGasDensity(), sec.getLiquidDensity(), sec.getGasViscosity(), sec.getLiquidViscosity(),
          sec.getSurfaceTension(), sec.getDiameter(), sec.getLiquidHoldup());
    }

    EntrainmentDeposition.EntrainmentResult blended = new EntrainmentDeposition.EntrainmentResult();
    double weightedDropletDiameter = 0.0;
    for (Map.Entry<PipeSection.FlowRegime, Double> entry : weights.entrySet()) {
      EntrainmentDeposition.EntrainmentResult component = entrainmentDeposition.calculate(entry.getKey(),
          sec.getGasVelocity(), sec.getLiquidVelocity(), sec.getGasDensity(), sec.getLiquidDensity(),
          sec.getGasViscosity(), sec.getLiquidViscosity(), sec.getSurfaceTension(), sec.getDiameter(),
          sec.getLiquidHoldup());
      blended.entrainmentFraction += entry.getValue() * component.entrainmentFraction;
      weightedDropletDiameter += entry.getValue() * component.dropletDiameter;
    }
    blended.dropletDiameter = weightedDropletDiameter;
    return blended;
  }

  /**
   * Reconstruct the pressure correction that makes cell-centred gravity and face traction well balanced.
   *
   * <p>
   * Each cell is the finite-volume owner of a piecewise-constant conservative mixture inertia. Extrapolating the two
   * adjacent cell-centre pressures through their own half-cell gravity heads gives two estimates of the common face
   * pressure. Their average preserves a centred horizontal pressure flux exactly and is exact for the discrete
   * hydrostatic state, including curved terrain and changing density. The common mixture correction balances total
   * momentum only; it does not assert that phases of different density can remain individually stationary under one
   * pressure gradient.
   * </p>
   *
   * @param left section to the left of the face
   * @param right section to the right of the face
   * @return additive correction to the centred face pressure in Pa
   * @throws IllegalStateException if conservative inertia, geometry, or the reconstructed pressure is inadmissible
   */
  private static double hydrostaticFacePressureCorrection(TwoFluidSection left, TwoFluidSection right) {
    double leftDensity = conservativeMixtureDensity(left);
    double rightDensity = conservativeMixtureDensity(right);
    double leftHead = 0.5 * left.getLength() * GRAVITY * Math.sin(left.getInclination()) * leftDensity;
    double rightHead = 0.5 * right.getLength() * GRAVITY * Math.sin(right.getInclination()) * rightDensity;
    double correction = 0.5 * (rightHead - leftHead);
    double reconstructedPressure = 0.5 * (left.getPressure() + right.getPressure()) + correction;
    if (!Double.isFinite(correction) || !Double.isFinite(reconstructedPressure) || !(reconstructedPressure > 0.0)) {
      throw new IllegalStateException("Hydrostatic face pressure requires positive finite pressure and geometry");
    }
    return correction;
  }

  /**
   * Recover mixture density from the conservative phase inventories owned by one cell.
   *
   * @param section finite-volume section
   * @return mixture density in kg/m3
   * @throws IllegalStateException if the conservative state or area is inadmissible
   */
  private static double conservativeMixtureDensity(TwoFluidSection section) {
    double mass = section.getGasMassPerLength() + section.getOilMassPerLength() + section.getWaterMassPerLength();
    double area = section.getArea();
    if (!Double.isFinite(mass) || mass < 0.0 || !Double.isFinite(area) || !(area > 0.0)
        || !Double.isFinite(section.getLength()) || !(section.getLength() > 0.0)) {
      throw new IllegalStateException("Hydrostatic reconstruction requires admissible conservative inertia");
    }
    return mass / area;
  }

  /**
   * Apply one pressure reconstruction consistently to momentum traction and signed enthalpy transport.
   *
   * <p>
   * The energy correction is {@code Q * deltaP}, where the signed volume flow {@code Q} uses the same donor density as
   * the AUSM+ mass flux. It therefore preserves the donor direction for reversed flow and adds no energy when the phase
   * is absent or stationary.
   * </p>
   *
   * @param flux calculated phase flux, modified in place
   * @param left left phase state
   * @param right right phase state
   * @param area face area in m2
   * @param pressureCorrection additive pressure correction in Pa
   * @throws IllegalStateException if a transported phase has no admissible donor density
   */
  private static void applyHydrostaticFaceCorrection(PhaseFlux flux, PhaseState left, PhaseState right, double area,
      double pressureCorrection) {
    if (pressureCorrection == 0.0 || left.holdup == 0.0 && right.holdup == 0.0) {
      return;
    }
    boolean twoDonors = hasTwoDonors(flux);
    double donorDensity = twoDonors ? Double.NaN
        : requireNetDonorDensity(flux, left, right, "Hydrostatic pressure work");
    flux.momentumFlux += flux.interfaceHoldup * pressureCorrection * area;
    flux.energyFlux += twoDonors
        ? directionalVolumeFlow(flux, left, right, "Hydrostatic pressure work") * pressureCorrection
        : flux.massFlux == 0.0 ? 0.0 : flux.massFlux * pressureCorrection / donorDensity;
    flux.forwardAdvectiveEnergyFlux += flux.forwardMassFlux == 0.0 ? 0.0
        : flux.forwardMassFlux * pressureCorrection / left.density;
    flux.reverseAdvectiveEnergyFlux -= flux.reverseMassFlux == 0.0 ? 0.0
        : flux.reverseMassFlux * pressureCorrection / right.density;
    flux.interfacePressure += pressureCorrection;
  }

  /** Phase-resolved cross-sectional hydrostatic traction at one face. */
  private static final class StratifiedPressureFace {
    private final double[] force = new double[3];
    private final double[] area = new double[3];
  }

  /** Shared read-only zero result on the default-off path. */
  private static final StratifiedPressureFace NO_STRATIFIED_PRESSURE = new StratifiedPressureFace();

  /**
   * Evaluate the circular-stratified pressure moment using the same phase fractions as pressure transport.
   *
   * <p>
   * The thermodynamic pressure is interpreted as interface pressure. The limiting interface is the invert for an
   * all-gas section and the crown for an all-liquid section, so the force is continuous through exact phase
   * disappearance without a numerical seed. The qualified geometry owns one liquid surface; simultaneous positive oil
   * and water therefore reject instead of silently inventing a second interface or partitioning the moment.
   * </p>
   */
  private StratifiedPressureFace calculateStratifiedPressureFace(TwoFluidSection left, TwoFluidSection right,
      PhaseState[] leftPhases, PhaseState[] rightPhases, double[] phaseHoldups) {
    if (!stratifiedHydrostaticPressureMomentsEnabled) {
      return NO_STRATIFIED_PRESSURE;
    }
    StratifiedPressureFace result = new StratifiedPressureFace();
    double diameter = left.getDiameter();
    double rightDiameter = right.getDiameter();
    double diameterScale = Math.max(Math.abs(diameter), Math.abs(rightDiameter));
    if (!(diameter > 0.0) || !Double.isFinite(diameter) || !Double.isFinite(rightDiameter)
        || Math.abs(diameter - rightDiameter) > 1.0e-12 * diameterScale) {
      throw new IllegalStateException("Stratified pressure moments require one positive constant face diameter");
    }
    if (phaseHoldups.length != 3 || leftPhases.length != 3 || rightPhases.length != 3) {
      throw new IllegalArgumentException("Stratified pressure moments require gas, oil, and water face states");
    }
    double alphaGas = checkedPhaseVolumeWeight(phaseHoldups[0]);
    double alphaOil = checkedPhaseVolumeWeight(phaseHoldups[1]);
    double alphaWater = checkedPhaseVolumeWeight(phaseHoldups[2]);
    if (alphaOil > 0.0 && alphaWater > 0.0) {
      throw new IllegalStateException(
          "Stratified pressure moments support one liquid phase; simultaneous oil and water need two-interface geometry");
    }
    double alphaLiquid = alphaOil + alphaWater;
    double closure = alphaGas + alphaLiquid;
    if (!Double.isFinite(closure) || Math.abs(closure - 1.0) > 1.0e-10) {
      throw new IllegalStateException("Stratified pressure moments require volume-closed face holdups");
    }
    // Conservative thermodynamic recovery retains its occupied-volume residual, including all-gas values a few
    // ulps above one. Convert those nonnegative weights to geometric fractions only after the unchanged closure
    // check. This does not alter stored holdups, mass, momentum, energy or the thermodynamic recovery tolerance.
    StratifiedPressureMoments moments = geometryCalc.calculateStratifiedPressureMomentsFromHoldups(alphaGas / closure,
        alphaLiquid / closure, diameter);
    result.area[0] = moments.getGasArea();
    result.area[1] = alphaOil > 0.0 ? moments.getLiquidArea() : 0.0;
    result.area[2] = alphaWater > 0.0 ? moments.getLiquidArea() : 0.0;
    double normalGravity = GRAVITY * 0.5 * (Math.cos(left.getInclination()) + Math.cos(right.getInclination()));
    if (!Double.isFinite(normalGravity)) {
      throw new IllegalStateException("Stratified pressure moments require finite face inclination");
    }
    if (result.area[0] > 0.0) {
      result.force[0] = facePhaseDensity(leftPhases[0], rightPhases[0]) * normalGravity * moments.getGasMoment();
    }
    if (result.area[1] > 0.0) {
      result.force[1] = facePhaseDensity(leftPhases[1], rightPhases[1]) * normalGravity * moments.getLiquidMoment();
    }
    if (result.area[2] > 0.0) {
      result.force[2] = facePhaseDensity(leftPhases[2], rightPhases[2]) * normalGravity * moments.getLiquidMoment();
    }
    return result;
  }

  /**
   * Reject invalid occupied-volume weights; the face sum separately enforces the existing volume-closure bound.
   *
   * @param holdup independently retained occupied-volume weight
   * @return the unchanged nonnegative finite weight
   * @throws IllegalStateException if the weight is negative or nonfinite
   */
  private static double checkedPhaseVolumeWeight(double holdup) {
    if (!Double.isFinite(holdup) || holdup < 0.0) {
      throw new IllegalStateException("Stratified pressure moments require nonnegative finite face volume weights");
    }
    return holdup;
  }

  /** Recover a volume-weighted face density from the two states that own the reported face holdup. */
  private static double facePhaseDensity(PhaseState left, PhaseState right) {
    double holdup = left.holdup + right.holdup;
    double density = holdup == 0.0 ? Double.NaN : (left.holdup * left.density + right.holdup * right.density) / holdup;
    if (!Double.isFinite(density) || !(density > 0.0)) {
      throw new IllegalStateException("Stratified pressure moments require positive finite present-phase density");
    }
    return density;
  }

  /** Add one phase's moment traction and matching signed pressure work to its conservative face flux. */
  private static void applyStratifiedPressureFace(PhaseFlux flux, PhaseState left, PhaseState right, double force,
      double phaseArea) {
    flux.momentumFlux += force;
    if (force == 0.0) {
      return;
    }
    if (!(phaseArea > 0.0) || !Double.isFinite(phaseArea)) {
      throw new IllegalStateException("Stratified pressure work requires positive finite transported phase area");
    }
    double pressureIncrement = force / phaseArea;
    boolean twoDonors = hasTwoDonors(flux);
    double donorDensity = twoDonors ? Double.NaN
        : requireNetDonorDensity(flux, left, right, "Stratified pressure work");
    flux.energyFlux += twoDonors
        ? directionalVolumeFlow(flux, left, right, "Stratified pressure work") * pressureIncrement
        : flux.massFlux == 0.0 ? 0.0 : flux.massFlux / donorDensity * force / phaseArea;
    flux.forwardAdvectiveEnergyFlux += flux.forwardMassFlux == 0.0 ? 0.0
        : flux.forwardMassFlux * pressureIncrement / left.density;
    flux.reverseAdvectiveEnergyFlux -= flux.reverseMassFlux == 0.0 ? 0.0
        : flux.reverseMassFlux * pressureIncrement / right.density;
  }

  /** Return signed volume flow from the exact directional mass donors. */
  private static double directionalVolumeFlow(PhaseFlux flux, PhaseState left, PhaseState right, String context) {
    if (!flux.directionalAdvectionAvailable) {
      double donorDensity = flux.massFlux >= 0.0 ? left.density : right.density;
      if (flux.massFlux != 0.0 && (!Double.isFinite(donorDensity) || !(donorDensity > 0.0))) {
        throw new IllegalStateException(context + " requires a positive finite donor density");
      }
      return flux.massFlux == 0.0 ? 0.0 : flux.massFlux / donorDensity;
    }
    if (flux.forwardMassFlux > 0.0 && (!Double.isFinite(left.density) || !(left.density > 0.0))
        || flux.reverseMassFlux > 0.0 && (!Double.isFinite(right.density) || !(right.density > 0.0))) {
      throw new IllegalStateException(context + " requires positive finite directional donor densities");
    }
    return (flux.forwardMassFlux == 0.0 ? 0.0 : flux.forwardMassFlux / left.density)
        - (flux.reverseMassFlux == 0.0 ? 0.0 : flux.reverseMassFlux / right.density);
  }

  /** @return whether the numerical operator retained simultaneous counter-transport */
  private static boolean hasTwoDonors(PhaseFlux flux) {
    return flux.directionalAdvectionAvailable && flux.forwardMassFlux > 0.0 && flux.reverseMassFlux > 0.0;
  }

  /** Return the historical single net donor density, preserving default arithmetic order. */
  private static double requireNetDonorDensity(PhaseFlux flux, PhaseState left, PhaseState right, String context) {
    double donorDensity = flux.massFlux >= 0.0 ? left.density : right.density;
    if (flux.massFlux != 0.0 && (!Double.isFinite(donorDensity) || !(donorDensity > 0.0))) {
      throw new IllegalStateException(context + " requires a positive finite donor density");
    }
    return donorDensity;
  }

  /** Calculate signed boundary pressure work from the transported donor volume. */
  private static double stratifiedPressureWork(double massFlow, double donorDensity, double force, double phaseArea) {
    if (massFlow == 0.0 || force == 0.0) {
      return 0.0;
    }
    if (!(phaseArea > 0.0) || !Double.isFinite(phaseArea) || !(donorDensity > 0.0) || !Double.isFinite(donorDensity)) {
      throw new IllegalStateException("Stratified boundary pressure work requires finite phase area and donor density");
    }
    return massFlow / donorDensity * force / phaseArea;
  }

  /**
   * Calculate a local inclined-section gas-carryover screen.
   *
   * <p>
   * The result contains no upstream gas volume, riser height, top pressure, or choke response and therefore must not be
   * interpreted as a severe-slugging system criterion.
   * </p>
   *
   * @param sec local solved pipe section
   * @return dimensionless gas-carryover number, or positive infinity when not applicable
   */
  private double calcInclinedSectionGasCarryoverNumber(TwoFluidSection sec) {
    if (sec.getInclination() <= Math.toRadians(5.0)) {
      return Double.POSITIVE_INFINITY;
    }

    double alphaL = sec.getLiquidHoldup();
    if (alphaL <= 0.0) {
      return Double.POSITIVE_INFINITY;
    }
    double rhoG = Math.max(sec.getGasDensity(), 0.1);
    double rhoL = Math.max(sec.getLiquidDensity(), 100.0);
    double densityContrast = Math.max(rhoL - rhoG, 1.0);
    double gasFroude = Math.abs(sec.getSuperficialGasVelocity())
        / Math.sqrt(GRAVITY * sec.getDiameter() * densityContrast / rhoL);
    return gasFroude / alphaL;
  }

  /**
   * Calculate fluxes at cell interfaces using the selected phase operator.
   *
   * <p>
   * For three-phase flow with water-oil slip, we track oil and water mass and momentum fluxes separately. Water
   * generally moves slower than oil in upward flow due to density differences.
   * </p>
   *
   * @param sections Pipe sections
   * @param dx Cell size
   * @return Fluxes at interfaces [nInterfaces][NUM_EQUATIONS]
   */
  private double[][] calcInterfaceFluxes(TwoFluidSection[] sections, double dx) {
    validatePressureInterpolationConfiguration();
    validateInternalFluxConfiguration();
    int nCells = sections.length;
    int nInterfaces = nCells - 1;
    double[][] fluxes = new double[nInterfaces][NUM_EQUATIONS];
    double[] pressureGradientDefects = pressureInterpolationTimeScale > 0.0
        ? pressureInterpolationGradientDefects(sections)
        : null;
    if (interfaceGasHoldup.length != nInterfaces) {
      interfaceGasHoldup = new double[nInterfaces];
      interfaceLiquidHoldup = new double[nInterfaces];
      interfacePressure = new double[nInterfaces];
    }
    if (hydrostaticFacePressureCorrection.length != nInterfaces) {
      hydrostaticFacePressureCorrection = new double[nInterfaces];
    }
    gasFacePressureComponents = new double[nInterfaces][8];
    interfaceStratifiedPressureForce = stratifiedHydrostaticPressureMomentsEnabled ? new double[nInterfaces][3]
        : EMPTY_PHASE_FORCE_MATRIX;

    interfacePhaseHoldup = new double[nInterfaces][3];
    interfacePhasePressure = new double[nInterfaces][3];
    lastDirectionalPhaseFaceFluxes = new DirectionalPhaseFaceFlux[nInterfaces][3];
    SlugFilmCoupling.Reconstruction[] reconstructions = new SlugFilmCoupling.Reconstruction[nCells];
    if (!conservativeSlugs.isEmpty()) {
      for (int cell = 0; cell < nCells; cell++) {
        reconstructions[cell] = SlugFilmCoupling.reconstruct(sections[cell], conservativeSlugs);
      }
    }
    reconstructedOutlet = nCells > 0 && reconstructions[nCells - 1] != null
        ? reconstructions[nCells - 1].getRightFaceState()
        : null;

    for (int i = 0; i < nInterfaces; i++) {
      TwoFluidSection left = reconstructions[i] == null ? sections[i] : reconstructions[i].getRightFaceState();
      TwoFluidSection right = reconstructions[i + 1] == null ? sections[i + 1]
          : reconstructions[i + 1].getLeftFaceState();
      double A = 0.5 * (left.getArea() + right.getArea());
      double pressureCorrection = hydrostaticFacePressureCorrection(left, right);
      hydrostaticFacePressureCorrection[i] = pressureCorrection;

      // Create phase states for the selected internal-face operator.
      PhaseState gasL = createGasState(left);
      PhaseState gasR = createGasState(right);

      if (isMaterialWaveRusanovEnabled()) {
        setMaterialDonorInertia(gasL, left.getGasHoldup(), left.getGasMassPerLength(), left.getArea());
        setMaterialDonorInertia(gasR, right.getGasHoldup(), right.getGasMassPerLength(), right.getArea());
      }

      // Calculate gas flux using the selected internal-face operator.
      double gradientDefect = pressureGradientDefects == null ? 0.0 : pressureGradientDefects[i];
      double interpolationVelocity = pressureInterpolationVelocity(gasL, gasR, gradientDefect);
      PhaseFlux gasFlux = calcInternalPhaseFlux(gasL, gasR, A, interpolationVelocity);
      gasFacePressureComponents[i][0] = gasFlux.interfacePressure;
      gasFacePressureComponents[i][1] = pressureCorrection;
      gasFacePressureComponents[i][2] = interpolationVelocity;
      gasFacePressureComponents[i][3] = gradientDefect;
      gasFacePressureComponents[i][4] = gasL.holdup;
      gasFacePressureComponents[i][5] = gasR.holdup;
      gasFacePressureComponents[i][6] = gasL.pressure;
      gasFacePressureComponents[i][7] = gasR.pressure;
      applyHydrostaticFaceCorrection(gasFlux, gasL, gasR, A, pressureCorrection);
      fluxes[i][IDX_GAS_MASS] = gasFlux.massFlux;
      fluxes[i][IDX_GAS_MOMENTUM] = gasFlux.momentumFlux;
      interfaceGasHoldup[i] = gasFlux.interfaceHoldup;
      interfacePressure[i] = gasFlux.interfacePressure;
      interfacePhaseHoldup[i][0] = gasFlux.interfaceHoldup;
      interfacePhasePressure[i][0] = gasFlux.interfacePressure;

      if (enableWaterOilSlip) {
        // Each phase has its own donor and velocity, including countercurrent oil/water flow.
        PhaseState oilL = createLiquidPhaseState(left, false);
        PhaseState oilR = createLiquidPhaseState(right, false);
        PhaseState waterL = createLiquidPhaseState(left, true);
        PhaseState waterR = createLiquidPhaseState(right, true);
        if (isMaterialWaveRusanovEnabled()) {
          setMaterialDonorInertia(oilL, left.getOilHoldup(), left.getOilMassPerLength(), left.getArea());
          setMaterialDonorInertia(oilR, right.getOilHoldup(), right.getOilMassPerLength(), right.getArea());
          setMaterialDonorInertia(waterL, left.getWaterHoldup(), left.getWaterMassPerLength(), left.getArea());
          setMaterialDonorInertia(waterR, right.getWaterHoldup(), right.getWaterMassPerLength(), right.getArea());
        }
        PhaseFlux oilFlux = calcInternalPhaseFlux(oilL, oilR, A,
            pressureInterpolationVelocity(oilL, oilR, gradientDefect));
        PhaseFlux waterFlux = calcInternalPhaseFlux(waterL, waterR, A,
            pressureInterpolationVelocity(waterL, waterR, gradientDefect));
        applyHydrostaticFaceCorrection(oilFlux, oilL, oilR, A, pressureCorrection);
        applyHydrostaticFaceCorrection(waterFlux, waterL, waterR, A, pressureCorrection);
        StratifiedPressureFace stratified = stratifiedHydrostaticPressureMomentsEnabled
            ? calculateStratifiedPressureFace(left, right, new PhaseState[] {gasL, oilL, waterL},
                new PhaseState[] {gasR, oilR, waterR},
                new double[] {gasFlux.interfaceHoldup, oilFlux.interfaceHoldup, waterFlux.interfaceHoldup})
            : NO_STRATIFIED_PRESSURE;
        applyStratifiedPressureFace(gasFlux, gasL, gasR, stratified.force[0], stratified.area[0]);
        applyStratifiedPressureFace(oilFlux, oilL, oilR, stratified.force[1], stratified.area[1]);
        applyStratifiedPressureFace(waterFlux, waterL, waterR, stratified.force[2], stratified.area[2]);
        fluxes[i][IDX_GAS_MOMENTUM] = gasFlux.momentumFlux;
        if (stratifiedHydrostaticPressureMomentsEnabled) {
          interfaceStratifiedPressureForce[i] = stratified.force.clone();
        }
        fluxes[i][IDX_OIL_MASS] = oilFlux.massFlux;
        fluxes[i][IDX_WATER_MASS] = waterFlux.massFlux;
        fluxes[i][IDX_OIL_MOMENTUM] = oilFlux.momentumFlux;
        fluxes[i][IDX_WATER_MOMENTUM] = waterFlux.momentumFlux;
        interfacePhaseHoldup[i][1] = oilFlux.interfaceHoldup;
        interfacePhaseHoldup[i][2] = waterFlux.interfaceHoldup;
        interfacePhasePressure[i][1] = oilFlux.interfacePressure;
        interfacePhasePressure[i][2] = waterFlux.interfacePressure;
        lastDirectionalPhaseFaceFluxes[i][0] = directionalFlux(gasFlux, gasL, gasR, A, stratified.force[0]);
        lastDirectionalPhaseFaceFluxes[i][1] = directionalFlux(oilFlux, oilL, oilR, A, stratified.force[1]);
        lastDirectionalPhaseFaceFluxes[i][2] = directionalFlux(waterFlux, waterL, waterR, A, stratified.force[2]);
        interfaceLiquidHoldup[i] = oilFlux.interfaceHoldup + waterFlux.interfaceHoldup;
        if (gasFlux.interfaceHoldup == 0.0) {
          interfacePressure[i] = oilFlux.interfaceHoldup > 0.0 ? oilFlux.interfacePressure
              : waterFlux.interfacePressure;
        }
        if (includeEnergyEquation) {
          fluxes[i][IDX_ENERGY] = gasFlux.energyFlux + oilFlux.energyFlux + waterFlux.energyFlux;
        }
        continue;
      }

      // For oil and water, use coupled approach to prevent oscillations.
      // Calculate combined liquid flux first, then split by upwind water cut.
      // This ensures oil and water move together proportionally.
      PhaseState liqL = createLiquidState(left);
      PhaseState liqR = createLiquidState(right);
      PhaseFlux liqFlux = calcInternalPhaseFlux(liqL, liqR, A, 0.0);
      applyHydrostaticFaceCorrection(liqFlux, liqL, liqR, A, pressureCorrection);
      interfaceLiquidHoldup[i] = liqFlux.interfaceHoldup;
      if (gasFlux.interfaceHoldup == 0.0) {
        interfacePressure[i] = liqFlux.interfacePressure;
      }

      // Determine upwind direction for liquid
      double cHalf = 0.5 * (liqL.soundSpeed + liqR.soundSpeed);
      double Mhalf = liqL.velocity / cHalf + liqR.velocity / cHalf;
      boolean upwindIsLeft = (Mhalf >= 0) || (liqL.velocity >= 0 && liqR.velocity >= 0);

      // Get upwind water cut and densities for flux splitting
      double upwindWaterCut, upwindOilFrac;
      double rhoO, rhoW, vO, vW;
      if (upwindIsLeft) {
        upwindWaterCut = left.getWaterCut();
        rhoO = left.getOilDensity() > 0 ? left.getOilDensity() : 700.0;
        rhoW = left.getWaterDensity() > 0 ? left.getWaterDensity() : 1000.0;
        vO = left.getOilVelocity();
        vW = left.getWaterVelocity();
      } else {
        upwindWaterCut = right.getWaterCut();
        rhoO = right.getOilDensity() > 0 ? right.getOilDensity() : 700.0;
        rhoW = right.getWaterDensity() > 0 ? right.getWaterDensity() : 1000.0;
        vO = right.getOilVelocity();
        vW = right.getWaterVelocity();
      }
      upwindOilFrac = 1.0 - upwindWaterCut;
      interfacePhaseHoldup[i][1] = liqFlux.interfaceHoldup * upwindOilFrac;
      interfacePhaseHoldup[i][2] = liqFlux.interfaceHoldup * upwindWaterCut;
      interfacePhasePressure[i][1] = liqFlux.interfacePressure;
      interfacePhasePressure[i][2] = liqFlux.interfacePressure;

      PhaseState oilL = createLiquidPhaseState(left, false);
      PhaseState oilR = createLiquidPhaseState(right, false);
      PhaseState waterL = createLiquidPhaseState(left, true);
      PhaseState waterR = createLiquidPhaseState(right, true);
      StratifiedPressureFace stratified = stratifiedHydrostaticPressureMomentsEnabled
          ? calculateStratifiedPressureFace(left, right, new PhaseState[] {gasL, oilL, waterL},
              new PhaseState[] {gasR, oilR, waterR},
              new double[] {gasFlux.interfaceHoldup, interfacePhaseHoldup[i][1], interfacePhaseHoldup[i][2]})
          : NO_STRATIFIED_PRESSURE;
      double liquidStratifiedForce = stratified.force[1] + stratified.force[2];
      applyStratifiedPressureFace(gasFlux, gasL, gasR, stratified.force[0], stratified.area[0]);
      applyStratifiedPressureFace(liqFlux, liqL, liqR, liquidStratifiedForce, stratified.area[1] + stratified.area[2]);
      fluxes[i][IDX_GAS_MOMENTUM] = gasFlux.momentumFlux;
      if (stratifiedHydrostaticPressureMomentsEnabled) {
        interfaceStratifiedPressureForce[i] = stratified.force.clone();
      }
      lastDirectionalPhaseFaceFluxes[i][0] = directionalFlux(gasFlux, gasL, gasR, A, stratified.force[0]);

      // Split liquid mass flux by water cut (volume-based)
      // But account for density difference: m_oil/m_water = (1-wc)*rho_o / (wc*rho_w)
      double totalLiqMassFlux = liqFlux.massFlux;
      double oilMassFrac = upwindOilFrac * rhoO / (upwindOilFrac * rhoO + upwindWaterCut * rhoW);
      double waterMassFrac = 1.0 - oilMassFrac;

      fluxes[i][IDX_OIL_MASS] = totalLiqMassFlux * oilMassFrac;
      fluxes[i][IDX_WATER_MASS] = totalLiqMassFlux * waterMassFrac;

      // Split momentum flux similarly, but use individual velocities if available
      double liquidPressureFlux = liqFlux.interfaceHoldup * liqFlux.interfacePressure * A + liquidStratifiedForce;
      fluxes[i][IDX_OIL_MOMENTUM] = fluxes[i][IDX_OIL_MASS] * vO + upwindOilFrac * liquidPressureFlux;
      fluxes[i][IDX_WATER_MOMENTUM] = fluxes[i][IDX_WATER_MASS] * vW + upwindWaterCut * liquidPressureFlux;

      lastDirectionalPhaseFaceFluxes[i][1] = directionalFlux(fluxes[i][IDX_OIL_MASS], fluxes[i][IDX_OIL_MASS] * vO,
          upwindOilFrac * liquidPressureFlux, oilL, oilR, A);
      lastDirectionalPhaseFaceFluxes[i][2] = directionalFlux(fluxes[i][IDX_WATER_MASS], fluxes[i][IDX_WATER_MASS] * vW,
          upwindWaterCut * liquidPressureFlux, waterL, waterR, A);

      if (includeEnergyEquation) {
        fluxes[i][IDX_ENERGY] = gasFlux.energyFlux + liqFlux.energyFlux;
      }
    }

    return fluxes;
  }

  /** Build the immutable donor ledger from one phase flux. */
  private static DirectionalPhaseFaceFlux directionalFlux(PhaseFlux flux, PhaseState left, PhaseState right,
      double area) {
    return directionalFlux(flux, left, right, area, 0.0);
  }

  /** Build the immutable donor ledger with an additional cross-sectional pressure traction. */
  private static DirectionalPhaseFaceFlux directionalFlux(PhaseFlux flux, PhaseState left, PhaseState right,
      double area, double additionalPressureTraction) {
    double pressureTraction = flux.interfaceHoldup * flux.interfacePressure * area + additionalPressureTraction;
    if (flux.directionalAdvectionAvailable) {
      double leftMass = left.holdup * left.density * area;
      double rightMass = right.holdup * right.density * area;
      return new DirectionalPhaseFaceFlux(flux.forwardMassFlux, flux.reverseMassFlux, flux.forwardAdvectiveMomentumFlux,
          flux.reverseAdvectiveMomentumFlux, pressureTraction, leftMass, rightMass, leftMass * left.velocity,
          rightMass * right.velocity);
    }
    double donorVelocity = flux.massFlux >= 0.0 ? left.velocity : right.velocity;
    return directionalFlux(flux.massFlux, flux.massFlux == 0.0 ? 0.0 : flux.massFlux * donorVelocity, pressureTraction,
        left, right, area);
  }

  /** Build the immutable donor ledger from explicit signed transport. */
  private static DirectionalPhaseFaceFlux directionalFlux(double massFlow, double advectiveMomentum,
      double pressureTraction, PhaseState left, PhaseState right, double area) {
    double leftMass = left.holdup * left.density * area;
    double rightMass = right.holdup * right.density * area;
    return new DirectionalPhaseFaceFlux(massFlow, advectiveMomentum, pressureTraction, leftMass, rightMass,
        leftMass * left.velocity, rightMass * right.velocity);
  }

  /** A face pressure impulse must not obtain its density from an absent phase's algebraic extension. */
  private double pressureInterpolationVelocity(PhaseState left, PhaseState right, double gradientDefect) {
    if (pressureInterpolationTimeScale == 0.0 || gradientDefect == 0.0 || left.holdup == 0.0 && right.holdup == 0.0) {
      return 0.0;
    }
    double density;
    if (left.holdup == 0.0) {
      density = right.density;
    } else if (right.holdup == 0.0) {
      density = left.density;
    } else {
      density = 0.5 * left.density + 0.5 * right.density;
    }
    if (!(density > 0.0) || !Double.isFinite(density)) {
      throw new IllegalStateException("Pressure interpolation requires positive finite present-phase density");
    }
    return -pressureInterpolationTimeScale * (gradientDefect / density);
  }

  /** Keep every face-flux entry point within the supported interpolation/donor contract. */
  private void validatePressureInterpolationConfiguration() {
    if (pressureInterpolationTimeScale > 0.0 && (!enableWaterOilSlip || !conservativeSlugs.isEmpty())) {
      throw new IllegalStateException(
          "Pressure interpolation requires independent phase advection without slug reconstruction");
    }
  }

  /**
   * Reconstruct a transport donor from its conservative inertia and recovered pressure-traction area. During a split
   * stage the thermodynamic phase volumes need not yet fill the cell. The transported density times holdup must still
   * reproduce the phase mass divided by the pipe area.
   *
   * @param donor temporary face state
   * @param holdup recovered phase area fraction
   * @param mass phase inventory in kg/m
   * @param area cell area in square metres
   */
  private static void setMaterialDonorInertia(PhaseState donor, double holdup, double mass, double area) {
    donor.holdup = holdup;
    if (mass > 0.0 && !(holdup > 0.0)) {
      throw new IllegalStateException("Material-wave flux needs a positive donor area for a present phase");
    }
    if (holdup > 0.0) {
      donor.density = mass / (holdup * area);
    }
  }

  /** Select the internal phase operator while preserving the default AUSM+ path. */
  private PhaseFlux calcInternalPhaseFlux(PhaseState left, PhaseState right, double area,
      double faceVelocityCorrection) {
    return isRusanovInternalFluxEnabled()
        ? fluxCalculator.calcRusanovFlux(left, right, area, isMaterialWaveRusanovEnabled(), faceVelocityCorrection)
        : fluxCalculator.calcPhaseFlux(left, right, area, faceVelocityCorrection);
  }

  /** Reject numerical combinations whose donor contracts are not representable. */
  private void validateInternalFluxConfiguration() {
    if (!isRusanovInternalFluxEnabled()) {
      return;
    }
    if (!enableWaterOilSlip) {
      throw new IllegalStateException(
          "Rusanov internal flux requires independent oil/water phase faces; the combined-liquid one-donor split is incompatible");
    }
    if (pressureInterpolationTimeScale != 0.0 && !isMaterialWaveRusanovEnabled()) {
      throw new IllegalStateException(
          "Acoustic Rusanov cannot use face-velocity interpolation; select material-wave Rusanov with the coupled pressure solve");
    }
    if (!conservativeSlugs.isEmpty()) {
      throw new IllegalStateException("Rusanov internal flux is not qualified with reconstructed slug faces");
    }
  }

  /**
   * Compact face gradient minus linearly interpolated cell gradients, using the actual nonuniform cell lengths.
   *
   * <p>
   * This is the same affine-preserving pressure defect used by the coupled pressure/momentum solver. Keeping it in the
   * finite-volume face operator makes the unsplit rate and ledger include the complete correction. No external face
   * correction is generated. The two-cell limit has no interior pressure curvature and returns zero.
   * </p>
   */
  private static double[] pressureInterpolationGradientDefects(TwoFluidSection[] sections) {
    int count = sections.length;
    double[] defects = new double[Math.max(0, count - 1)];
    if (count < 2) {
      return defects;
    }
    double[] lengths = new double[count];
    double[] pressures = new double[count];
    for (int cell = 0; cell < count; cell++) {
      lengths[cell] = sections[cell].getLength();
      pressures[cell] = sections[cell].getPressure();
      if (!(lengths[cell] > 0.0) || !Double.isFinite(lengths[cell]) || !Double.isFinite(pressures[cell])) {
        throw new IllegalStateException("Pressure interpolation requires finite pressures and positive cell lengths");
      }
    }
    for (int face = 0; face < defects.length; face++) {
      defects[face] = (pressures[face + 1] - pressures[face]) / (0.5 * lengths[face] + 0.5 * lengths[face + 1]);
    }
    double[] cellGradients = new double[count];
    cellGradients[0] = defects[0];
    cellGradients[count - 1] = defects[count - 2];
    for (int cell = 1; cell < count - 1; cell++) {
      cellGradients[cell] = (pressures[cell + 1] - pressures[cell - 1])
          / (0.5 * lengths[cell - 1] + lengths[cell] + 0.5 * lengths[cell + 1]);
    }
    for (int face = 0; face < defects.length; face++) {
      double interpolated = (lengths[face + 1] * cellGradients[face] + lengths[face] * cellGradients[face + 1])
          / (lengths[face] + lengths[face + 1]);
      defects[face] -= interpolated;
      if (!Double.isFinite(defects[face])) {
        throw new IllegalStateException("Pressure interpolation gradient must be finite");
      }
    }
    return defects;
  }

  /**
   * Estimate the explicit momentum-source time step from local friction relaxation.
   *
   * <p>
   * An implicit acoustic solve does not make wall or interphase drag implicit. For a pair of phases with masses per
   * length {@code m1,m2} and drag derivative {@code k=dF/d(u1-u2)}, their relative velocity relaxes with rate
   * {@code k*(1/m1+1/m2)}. The gas-liquid and oil-water rates are combined with a conservative row-sum bound of the
   * wall-force Jacobian. Small centered velocity probes retain the finite laminar limit at zero velocity and evaluate
   * the configured regime closures without assuming every friction law is quadratic. Absolute-speed-dependent drag uses
   * both phase-velocity derivatives, and three-phase force fractions retain each receiving phase's inertia. Regime
   * weights and thermophysical properties are held fixed during these local probes; the estimate does not replace
   * nonlinear state validation. The caller applies its CFL safety factor to the returned time step.
   * </p>
   *
   * <p>
   * Exactly absent phases contribute no inverse mass. Bubble drag already advanced by the stiff source split is
   * excluded. Cells with an active conservative slug reconstruction also exclude wall and gas-liquid friction advanced
   * by the implicit subcell split, while retaining explicitly advanced oil-water shear. This method refreshes closure
   * diagnostics but does not change conservative phase mass or momentum. A present phase with very small inertia can
   * produce an arbitrarily short relaxation time, including a stationary laminar film. No minimum phase inventory or
   * timestep is imposed. TwoFluidPipe applies this estimate to its IMEX timestep; its explicit Euler and Runge-Kutta
   * methods retain their acoustic CFL selection.
   * </p>
   *
   * @param sections current finite-volume sections
   * @return source time step in seconds, positive infinity without explicit momentum relaxation
   */
  public double calcExplicitMomentumSourceTimeStep(TwoFluidSection[] sections) {
    updateClosureRelations(sections);
    double maximumRate = 0.0;
    for (TwoFluidSection section : sections) {
      double gasMass = section.getGasMassPerLength();
      double oilMass = section.getOilMassPerLength();
      double waterMass = section.getWaterMassPerLength();
      double liquidMass = oilMass + waterMass;
      TwoFluidSection probe = section.clone();
      double rate = 0.0;
      // Use the same activation predicate as calcSourceTerms: these wall and gas-liquid forces are already
      // advanced by applyConservativeSlugFriction, not the explicit RHS. Oil-water shear remains explicit below.
      if (conservativeSlugForces(section) == null && !conservativeFrictionEnabled) {
        // Unresolved wall and gas-liquid drag use the mass-weighted bulk liquid velocity.
        // Both give present liquid phases a common acceleration, also when oil-water slip is enabled.
        double liquidWallInverseMass = liquidMass > 0.0 ? 1.0 / liquidMass : 0.0;
        double liquidInterfaceInverseMass = liquidWallInverseMass;
        Map<PipeSection.FlowRegime, Double> weights = section.getRegimeWeights();
        double gasVelocity = section.getGasVelocity();
        double liquidVelocity = section.getLiquidVelocity();
        double gasPerturbation = momentumSourceVelocityPerturbation(gasVelocity);
        double liquidPerturbation = momentumSourceVelocityPerturbation(liquidVelocity);

        probe.setGasVelocity(gasVelocity + gasPerturbation);
        WallFriction.WallFrictionResult gasPlus = calculateWallFriction(probe, weights);
        probe.setGasVelocity(gasVelocity - gasPerturbation);
        WallFriction.WallFrictionResult gasMinus = calculateWallFriction(probe, weights);
        probe.setGasVelocity(gasVelocity);
        probe.setLiquidVelocity(liquidVelocity + liquidPerturbation);
        WallFriction.WallFrictionResult liquidPlus = calculateWallFriction(probe, weights);
        probe.setLiquidVelocity(liquidVelocity - liquidPerturbation);
        WallFriction.WallFrictionResult liquidMinus = calculateWallFriction(probe, weights);
        probe.setLiquidVelocity(liquidVelocity);
        probe.setOilVelocity(section.getOilVelocity());
        probe.setWaterVelocity(section.getWaterVelocity());

        double gasWallRate = gasMass > 0.0
            ? (Math.abs(gasPlus.gasWallForcePerLength - gasMinus.gasWallForcePerLength) / (2.0 * gasPerturbation)
                + Math.abs(liquidPlus.gasWallForcePerLength - liquidMinus.gasWallForcePerLength)
                    / (2.0 * liquidPerturbation))
                / gasMass
            : 0.0;
        double liquidWallRate = liquidMass > 0.0
            ? (Math.abs(gasPlus.liquidWallForcePerLength - gasMinus.liquidWallForcePerLength) / (2.0 * gasPerturbation)
                + Math.abs(liquidPlus.liquidWallForcePerLength - liquidMinus.liquidWallForcePerLength)
                    / (2.0 * liquidPerturbation))
                * liquidWallInverseMass
            : 0.0;
        rate = Math.max(gasWallRate, liquidWallRate);

        boolean implicitBubbleDrag = enableStiffBubbleDrag && isDispersedBubbleRegime(section.getFlowRegime());
        if (gasMass > 0.0 && liquidMass > 0.0 && !implicitBubbleDrag && !conservativeFrictionEnabled) {
          probe.setGasVelocity(gasVelocity + gasPerturbation);
          InterfacialFriction.InterfacialFrictionResult plus = calculateInterfacialFriction(probe, weights);
          probe.setGasVelocity(gasVelocity - gasPerturbation);
          InterfacialFriction.InterfacialFrictionResult minus = calculateInterfacialFriction(probe, weights);
          probe.setGasVelocity(gasVelocity);
          double gasDragDerivative = Math
              .abs(interfacialForcePerLength(probe, plus) - interfacialForcePerLength(probe, minus))
              / (2.0 * gasPerturbation);
          probe.setLiquidVelocity(liquidVelocity + liquidPerturbation);
          plus = calculateInterfacialFriction(probe, weights);
          probe.setLiquidVelocity(liquidVelocity - liquidPerturbation);
          minus = calculateInterfacialFriction(probe, weights);
          probe.setLiquidVelocity(liquidVelocity);
          double liquidDragDerivative = Math
              .abs(interfacialForcePerLength(probe, plus) - interfacialForcePerLength(probe, minus))
              / (2.0 * liquidPerturbation);
          // Annular and wavy closures also depend on absolute gas Reynolds number,
          // so the two velocity derivatives need not have equal magnitude.
          rate += gasDragDerivative / gasMass + liquidDragDerivative * liquidInterfaceInverseMass;
        }
      }
      if (enableWaterOilSlip && oilMass > 0.0 && waterMass > 0.0 && !conservativeFrictionEnabled) {
        double oilVelocity = section.getOilVelocity();
        double perturbation = momentumSourceVelocityPerturbation(oilVelocity);
        probe.setOilVelocity(oilVelocity + perturbation);
        double plus = probe.calcOilWaterInterfacialShear();
        probe.setOilVelocity(oilVelocity - perturbation);
        double minus = probe.calcOilWaterInterfacialShear();
        double areaPerLength = section.calcOilWaterInterfacialAreaPerLength();
        double dragDerivative = Math.abs(plus - minus) * areaPerLength / (2.0 * perturbation);
        rate += dragDerivative * (1.0 / oilMass + 1.0 / waterMass);
      }
      if (!Double.isFinite(rate)) {
        return 0.0;
      }
      maximumRate = Math.max(maximumRate, rate);
    }
    return maximumRate > 0.0 ? 1.0 / maximumRate : Double.POSITIVE_INFINITY;
  }

  private static double momentumSourceVelocityPerturbation(double velocity) {
    return 1.0e-6 * Math.max(1.0, Math.abs(velocity));
  }

  /** Integrate the interface shear with the same geometry fallback as the explicit source. */
  private static double interfacialForcePerLength(TwoFluidSection section,
      InterfacialFriction.InterfacialFrictionResult friction) {
    double area = friction.interfacialAreaPerLength;
    if (!Double.isFinite(area) || area <= 0.0) {
      area = section.getDiameter();
    }
    return friction.interfacialShear * area;
  }

  /**
   * Partition an unresolved bulk-liquid force using the conservative inertia that defines its velocity.
   *
   * <p>
   * Wall and gas-liquid closures use the mass-weighted bulk liquid velocity. This split gives liquid mechanical power
   * {@code force * uLiquid} and a finite common liquid acceleration; gas-liquid exchange additionally includes the
   * equal-and-opposite gas reaction. It does not model separately resolved wall-wetting or gas-liquid contact areas.
   * Oil-water drag and gravity remain independent phase forces. The smaller mass receives its force directly; assigning
   * the remainder to the larger preserves positive trace contributions without subtracting a near-unit mass fraction
   * from one. Conservative masses must already match the recovered primitives.
   * </p>
   *
   * @param force total force on the liquid mixture in N/m
   * @param oilMass conservative oil mass per length in kg/m
   * @param waterMass conservative water mass per length in kg/m
   * @return oil and water forces in N/m
   */
  private static double[] partitionLiquidMixtureForce(double force, double oilMass, double waterMass) {
    double liquidMass = oilMass + waterMass;
    if (oilMass < 0.0 || waterMass < 0.0 || !Double.isFinite(liquidMass) || !Double.isFinite(force)) {
      throw new IllegalStateException("Liquid mixture drag requires nonnegative finite masses and a finite force");
    }
    if (liquidMass == 0.0) {
      if (force != 0.0) {
        throw new IllegalStateException("An absent liquid mixture cannot receive a bulk force");
      }
      return new double[2];
    }
    if (oilMass <= waterMass) {
      double oilForce = force * (oilMass / liquidMass);
      return new double[] {oilForce, force - oilForce};
    }
    double waterForce = force * (waterMass / liquidMass);
    return new double[] {force - waterForce, waterForce};
  }

  /**
   * Calculate source terms for all cells.
   *
   * <p>
   * For three-phase flow, tracks water separately from oil. Water accumulates more in valleys due to higher density. As
   * in {@link #calcRHS(TwoFluidSection[], double)}, the supplied conservative phase inventories must already be
   * initialized and consistent with the primitive state. Direct closure callers constructing only primitive values must
   * first call {@link TwoFluidSection#updateConservativeVariables()}.
   * </p>
   *
   * @param sections Pipe sections
   * @return Source terms [nCells][NUM_EQUATIONS]
   */
  double[][] calcSourceTerms(TwoFluidSection[] sections) {
    int nCells = sections.length;
    double[][] sources = new double[nCells][NUM_EQUATIONS];
    if (momentumForceDiagnosticsEnabled
        && (lastMomentumSourceForcesPerLength == null || lastMomentumSourceForcesPerLength.length != nCells)) {
      lastMomentumSourceForcesPerLength = new double[nCells][6];
    }
    if (lastPhaseMassSourcesPerLength.length != nCells) {
      lastPhaseMassSourcesPerLength = new double[nCells][3];
    }

    for (int i = 0; i < nCells; i++) {
      TwoFluidSection sec = sections[i];
      double alphaG = sec.getGasHoldup();
      double alphaL = sec.getLiquidHoldup();
      double sinTheta = Math.sin(sec.getInclination());

      // Get water and oil holdups
      double alphaW = sec.getWaterHoldup();
      double alphaO = sec.getOilHoldup();

      // Get geometry parameters
      double S_G = sec.getGasWettedPerimeter();
      double S_L = sec.getLiquidWettedPerimeter();
      double S_i = sec.getInterfacialWidth();

      // Default to simple estimates if geometry not set
      if (S_G < 1e-10) {
        S_G = Math.PI * sec.getDiameter() * (1 - alphaL);
      }
      if (S_L < 1e-10) {
        S_L = Math.PI * sec.getDiameter() * alphaL;
      }
      if (!Double.isFinite(S_i) || S_i <= 0.0) {
        S_i = sec.getDiameter(); // Approximate for non-stratified
      }

      // Integrate each regime's shear over its own wall geometry before blending.
      double F_wG;
      double F_wL;
      if (sec.getRegimeWeights() != null || (sharedSlugForceBalanceEnabled && SlugForceBalance.applies(sec))) {
        WallFriction.WallFrictionResult wallResult = calculateWallFriction(sec, sec.getRegimeWeights());
        F_wG = -wallResult.gasWallForcePerLength;
        F_wL = -wallResult.liquidWallForcePerLength;
      } else {
        boolean stratified = sec.getFlowRegime() == PipeSection.FlowRegime.STRATIFIED_SMOOTH
            || sec.getFlowRegime() == PipeSection.FlowRegime.STRATIFIED_WAVY;
        double gasPerimeter = stratified ? S_G : Math.PI * sec.getDiameter();
        double liquidPerimeter = stratified ? S_L : Math.PI * sec.getDiameter();
        F_wG = -sec.getGasWallShear() * gasPerimeter;
        F_wL = -sec.getLiquidWallShear() * liquidPerimeter;
      }
      F_wG = alphaG > 0.0 ? F_wG : 0.0;
      F_wL = alphaL > 0.0 ? F_wL : 0.0;

      // Interfacial friction force (N/m)
      // Positive interfacial shear decelerates gas, accelerates liquid
      boolean stiffBubbleDrag = enableStiffBubbleDrag && isDispersedBubbleRegime(sec.getFlowRegime());
      double F_iG = stiffBubbleDrag || alphaG <= 0.0 || alphaL <= 0.0 ? 0.0 : -sec.getInterfacialShear() * S_i;
      double F_iL = -F_iG;
      double[] subcellForces = conservativeSlugForces(sec);
      if (subcellForces != null) {
        F_wG = subcellForces[0];
        F_wL = subcellForces[1];
        F_iG = subcellForces[2];
        F_iL = subcellForces[3];
      }

      // Body force uses conservative phase inertia directly. An absent phase's unused density must not
      // contaminate another phase or rescale gravity when recovered holdups have been normalized.
      double F_gG = -sec.getGasMassPerLength() * GRAVITY * sinTheta;
      double F_gO = -sec.getOilMassPerLength() * GRAVITY * sinTheta;
      double F_gW = -sec.getWaterMassPerLength() * GRAVITY * sinTheta;
      double F_gL = F_gO + F_gW;
      if (momentumForceDiagnosticsEnabled) {
        double[] forces = lastMomentumSourceForcesPerLength[i];
        forces[0] = F_wG;
        forces[1] = F_wL;
        forces[2] = F_iG;
        forces[3] = F_iL;
        forces[4] = F_gG;
        forces[5] = F_gL;
      }

      boolean meanCellFrictionSplit = conservativeFrictionEnabled && subcellForces == null;
      if (meanCellFrictionSplit || subcellForces != null) {
        // Advance wall and gas/liquid friction once after transport with the appropriate cell geometry.
        F_wG = 0.0;
        F_wL = 0.0;
        F_iG = 0.0;
        F_iL = 0.0;
      }

      // Mass transfer source (if enabled)
      PhaseMassTransfer phaseMassTransfer = PhaseMassTransfer.zero(true, true, null);
      if (includeMassTransfer) {
        if (finiteRateComponentSources != null) {
          if (finiteRateComponentSources.length != sections.length) {
            throw new IllegalStateException("Finite-rate sources must cover every cell");
          }
          double oilRate = 0.0;
          double waterRate = 0.0;
          for (double rate : finiteRateComponentSources[i][1]) {
            oilRate += rate;
          }
          for (double rate : finiteRateComponentSources[i][2]) {
            waterRate += rate;
          }
          // Source setters validate each species; close the aggregate after component cancellation.
          double gasRate = -(oilRate + waterRate);
          phaseMassTransfer = new PhaseMassTransfer(gasRate, oilRate, waterRate, true, true, null);
        } else if (localEquilibriumStates != null && thermodynamicCoupling != null) {
          if (localEquilibriumStates.length != sections.length || localEquilibriumStates[i] == null) {
            throw new IllegalStateException("Local equilibrium states must cover every hydrodynamic cell");
          }
          phaseMassTransfer = thermodynamicCoupling.calcPhaseMassTransferRatePerLength(sec, massTransferRelaxationTime,
              localEquilibriumStates[i]);
        } else {
          phaseMassTransfer = calcPhaseMassTransfer(sec);
        }
      }
      double Gamma_G = phaseMassTransfer.getGasSourceKgPerMetreSecond();
      double Gamma_O = phaseMassTransfer.getOilSourceKgPerMetreSecond();
      double Gamma_W = phaseMassTransfer.getWaterSourceKgPerMetreSecond();
      double Gamma_L = Gamma_O + Gamma_W;
      double[] transferMomentum = calcTransferMomentumSources(sec, phaseMassTransfer);
      if (includeMassTransfer && finiteRateComponentSources != null) {
        // Opposing component fluxes carry their respective donor momentum even at zero net mass flux.
        transferMomentum = componentTransferMomentumSources(sec, finiteRateComponentSources[i]);
      }

      // Assemble source terms - now with separate oil and water mass equations
      sources[i][IDX_GAS_MASS] = Gamma_G;

      // Oil-water segregation is driven by the separate momentum equations and
      // transported through phase fluxes. A local mass relaxation would convert oil
      // into water (or vice versa) and, because their densities differ, would also
      // change total inventory without a conservative face flux.
      sources[i][IDX_OIL_MASS] = Gamma_O;
      sources[i][IDX_WATER_MASS] = Gamma_W;
      lastPhaseMassSourcesPerLength[i][0] = Gamma_G;
      lastPhaseMassSourcesPerLength[i][1] = Gamma_O;
      lastPhaseMassSourcesPerLength[i][2] = Gamma_W;

      sources[i][IDX_GAS_MOMENTUM] = F_wG + F_iG + F_gG + transferMomentum[0];

      double oilHoldupFrac = alphaL > 0.0 ? alphaO / alphaL : 0.0;
      double waterHoldupFrac = alphaL > 0.0 ? alphaW / alphaL : 0.0;
      if (enableWaterOilSlip && NUM_EQUATIONS == 7) {
        // The unresolved wall law uses the mass-weighted liquid velocity. Partition its force by the same
        // inertia, so wall work remains passive even when oil and water counterflow at unequal densities.
        double[] liquidWallForces = partitionLiquidMixtureForce(F_wL, sec.getOilMassPerLength(),
            sec.getWaterMassPerLength());
        double F_wO = liquidWallForces[0];
        double F_wW = liquidWallForces[1];

        // The gas-liquid force acts on the unresolved liquid mixture with its mass-weighted velocity.
        double[] liquidInterfaceForces = partitionLiquidMixtureForce(F_iL, sec.getOilMassPerLength(),
            sec.getWaterMassPerLength());
        double F_iO = liquidInterfaceForces[0];
        double F_iW = liquidInterfaceForces[1];

        // Oil-water interfacial shear (from TwoFluidSection calculation)
        double tau_ow = meanCellFrictionSplit ? 0.0 : sec.calcOilWaterInterfacialShear();

        double S_ow = sec.calcOilWaterInterfacialAreaPerLength();

        // Force on oil from oil-water interface (negative = retarded by water)
        double F_ow_oil = -tau_ow * S_ow;
        double F_ow_water = tau_ow * S_ow; // Opposite sign

        // Assemble oil momentum source
        sources[i][IDX_OIL_MOMENTUM] = F_wO + F_iO + F_gO + F_ow_oil + transferMomentum[1];

        // Assemble water momentum source
        sources[i][IDX_WATER_MOMENTUM] = F_wW + F_iW + F_gW + F_ow_water + transferMomentum[2];
      } else {
        // The conservative state still has separate oil and water momenta when
        // slip is disabled. A common acceleration requires mass-weighted force.
        double liquidMass = sec.getOilMassPerLength() + sec.getWaterMassPerLength();
        double oilMassFrac = liquidMass > 0.0 ? sec.getOilMassPerLength() / liquidMass : oilHoldupFrac;
        double waterMassFrac = liquidMass > 0.0 ? sec.getWaterMassPerLength() / liquidMass : waterHoldupFrac;
        double liquidForce = F_wL + F_iL + F_gL;
        sources[i][IDX_OIL_MOMENTUM] = liquidForce * oilMassFrac + transferMomentum[1];
        sources[i][IDX_WATER_MOMENTUM] = liquidForce * waterMassFrac + transferMomentum[2];
      }

      if (includeEnergyEquation) {
        // Total energy excludes gravitational potential. Stationary walls do no
        // mechanical work: friction converts kinetic to internal energy within U[6].
        double Q_wall = calcHeatTransfer(sec);
        double gravityWork = -GRAVITY * sinTheta
            * (sec.getGasMomentumPerLength() + sec.getOilMomentumPerLength() + sec.getWaterMomentumPerLength());
        sources[i][IDX_ENERGY] = Q_wall + gravityWork;
      }

      // Store in section for diagnostics
      sec.setGasMassSource(Gamma_G);
      sec.setLiquidMassSource(Gamma_L);
      sec.setGasMomentumSource(sources[i][IDX_GAS_MOMENTUM]);
      // Combined liquid momentum for diagnostics
      double liquidMomSource = sources[i][IDX_OIL_MOMENTUM] + sources[i][IDX_WATER_MOMENTUM];
      sec.setLiquidMomentumSource(liquidMomSource);
      sec.setEnergySource(sources[i][IDX_ENERGY]);

    }

    return sources;
  }

  /**
   * Apply the geometric area-pressure source and optional non-conservative holdup-gradient momentum term.
   *
   * <p>
   * The geometric source balances the pressure traction on a changing pipe area and is required even in single-phase
   * flow without interfacial stabilization. It uses the same face areas as the momentum flux. Phase-pressure
   * consistency can be enabled independently of Bestion stabilization through
   * {@link #setConsistentPhasePressureEnabled(boolean)}. The legacy interfacial-pressure option enables both.
   * </p>
   *
   * <p>
   * The momentum flux carries the phase pressure contribution as {@code alpha_k * p * A}, so its divergence produces
   * {@code p * A * d(alpha_k)/dx} on top of the physical {@code alpha_k * A * dp/dx}. That extra term is spurious and
   * must be cancelled. Cancelling it alone would leave the classical two-fluid system, which has complex
   * characteristics and is ill-posed: short wavelengths grow without bound, which shows up as sustained phase backflow
   * in liquid-rich flow. The standard remedy is to retain an interfacial pressure difference
   * {@code delta_p_i = p - p_i} in the same term, giving
   * </p>
   *
   * <pre>
   * S_k += (p - delta_p_i) * A * d(alpha_k) / dx
   * </pre>
   *
   * <p>
   * with the Bestion closure {@code delta_p_i = delta * rho_g * rho_l * (u_g - u_l)^2 / (alpha_g * rho_l + alpha_l *
   * rho_g)}. Because the phase fractions sum to one their gradients sum to zero, so the total momentum added over the
   * three phases is exactly zero and the scheme stays conservative.
   * </p>
   *
   * @param sections current stage state
   * @param dUdt complete uncoupled conservative-variable rates, modified in place
   */
  void applyInterfacialPressure(TwoFluidSection[] sections, double[][] dUdt) {
    applyInterfacialPressure(sections, dUdt, true);
  }

  /**
   * Apply pressure forces consistently with full or separately assembled advective momentum fluxes.
   *
   * @param sections current stage state
   * @param dUdt conservative-variable rates, modified in place
   * @param fluxContainsPressure whether the incoming momentum divergence already includes pressure traction
   */
  private void applyInterfacialPressure(TwoFluidSection[] sections, double[][] dUdt, boolean fluxContainsPressure) {
    int nCells = sections.length;
    if (nCells == 0 || interfaceGasHoldup.length != nCells - 1) {
      return;
    }

    // Boundary pressure traction uses interior geometry even when advection has an independent external donor.
    TwoFluidSection inletFace = sections[0];
    double inletPressure = inletFacePressure(sections);
    for (int i = 0; i < nCells; i++) {
      TwoFluidSection sec = sections[i];
      double area = sec.getArea();
      double pressure = sec.getPressure();
      double secDx = sec.getLength();
      if (!(area > 0.0) || !(pressure > 0.0) || !(secDx > 0.0)) {
        continue;
      }

      double[] cellHoldups = {sec.getGasHoldup(), sec.getOilHoldup(), sec.getWaterHoldup()};
      double[] inletHoldups = {inletFace.getGasHoldup(), inletFace.getOilHoldup(), inletFace.getWaterHoldup()};
      TwoFluidSection boundary = reconstructedOutlet == null ? sec : reconstructedOutlet;
      double[] outletHoldups = {boundary.getGasHoldup(), boundary.getOilHoldup(), boundary.getWaterHoldup()};
      double outletPressure = i == nCells - 1 ? outletFacePressure(sections, boundary) : boundary.getPressure();
      double rightArea = i < nCells - 1 ? 0.5 * (area + sections[i + 1].getArea()) : boundary.getArea();
      double leftArea = i > 0 ? 0.5 * (sections[i - 1].getArea() + area) : inletFace.getArea();
      double pRight = i < nCells - 1 ? interfacePressure[i] : outletPressure;
      double pLeft = i > 0 ? interfacePressure[i - 1] : inletPressure;
      double dp = pRight - pLeft;
      double deltaPi = enableInterfacialPressure ? calcInterfacialPressureDifference(sec) : 0.0;
      for (int phase = 0; phase < 3; phase++) {
        double alphaRight = i < nCells - 1 ? interfacePhaseHoldup[i][phase] : outletHoldups[phase];
        double alphaLeft = i > 0 ? interfacePhaseHoldup[i - 1][phase] : inletHoldups[phase];
        double phasePRight = i < nCells - 1 ? interfacePhasePressure[i][phase] : outletPressure;
        double phasePLeft = i > 0 ? interfacePhasePressure[i - 1][phase] : inletPressure;
        // The wall-area source cancels the pressure force from the variation of face area. Its explicit differences
        // are exactly zero on a uniform-area mesh, preserving the established transport operator there.
        double pressureSource = (rightArea - area) * alphaRight * phasePRight
            - (leftArea - area) * alphaLeft * phasePLeft;
        if (consistentPhasePressureEnabled || enableInterfacialPressure
            || stratifiedHydrostaticPressureMomentsEnabled) {
          double spurious = alphaRight * phasePRight - alphaLeft * phasePLeft - cellHoldups[phase] * dp;
          double stabilizer = implicitInterfacialPressure ? 0.0 : deltaPi * (alphaRight - alphaLeft);
          // Assemble the surviving pressure force directly when advection was kept separate.
          // Cancelling large face tractions after adding tiny advective momentum loses trace-phase inertia.
          pressureSource = fluxContainsPressure ? pressureSource + (spurious - stabilizer) * area
              : (-cellHoldups[phase] * dp - stabilizer) * area;
        }
        if (stratifiedHydrostaticPressureMomentsEnabled) {
          double rightMomentForce = i < nCells - 1 ? interfaceStratifiedPressureForce[i][phase]
              : boundaryStratifiedPressureForce[1][phase];
          double leftMomentForce = i > 0 ? interfaceStratifiedPressureForce[i - 1][phase]
              : boundaryStratifiedPressureForce[0][phase];
          pressureSource -= rightMomentForce - leftMomentForce;
        }
        dUdt[i][IDX_GAS_MOMENTUM + phase] += pressureSource / secDx;
      }
    }
  }

  /**
   * Get the interfacial pressure difference {@code p - p_i} from the Bestion closure.
   *
   * <p>
   * The characteristics of the two-fluid system are real when {@code p - p_i} is at least
   * {@code alpha_g * alpha_l * rho_g * rho_l * (u_g - u_l)^2 / (alpha_g * rho_l + alpha_l * rho_g)}, so the coefficient
   * is that critical value scaled by delta. The {@code alpha_g * alpha_l} factor makes the term vanish in both
   * single-phase limits, where no interfacial pressure exists.
   * </p>
   *
   * @param sec pipe section to evaluate
   * @return interfacial pressure difference in pascals, never negative
   */
  double calcInterfacialPressureDifference(TwoFluidSection sec) {
    double alphaG = Math.max(0.0, Math.min(1.0, sec.getGasHoldup()));
    double alphaL = Math.max(0.0, Math.min(1.0, sec.getLiquidHoldup()));
    double rhoG = sec.getGasDensity();
    double rhoL = sec.getLiquidDensity();
    if (!(rhoG > 0.0) || !(rhoL > 0.0) || alphaG <= 0.0 || alphaL <= 0.0) {
      return 0.0;
    }
    double mixed = alphaG * rhoL + alphaL * rhoG;
    if (!(mixed > 0.0)) {
      return 0.0;
    }
    double slip = sec.getGasVelocity() - sec.getLiquidVelocity();
    double deltaPi = interfacialPressureCoefficient * alphaG * alphaL * rhoG * rhoL * slip * slip / mixed;
    return Double.isFinite(deltaPi) ? Math.max(0.0, deltaPi) : 0.0;
  }

  /**
   * Get the drift-flux slip coefficient of the interfacial pressure term.
   *
   * <p>
   * Converting the two phase momentum sources {@code -delta_p_i * A * d(alpha_k)/dx} into an equation for the drift
   * flux {@code q = alpha_g * alpha_l * (u_g - u_l)} gives {@code dq/dt = -K * d(alpha_g)/dx} with
   * {@code K = delta_p_i * (alpha_l / rho_g + alpha_g / rho_l)}. That coefficient is what the implicit void-wave update
   * needs, and it is not the same as the square of {@link #calcVoidWaveSpeed(TwoFluidSection)}.
   * </p>
   *
   * @param sec pipe section to evaluate
   * @return slip coefficient in m2/s2, never negative
   */
  public double calcVoidWaveSlipCoefficient(TwoFluidSection sec) {
    double alphaG = Math.max(0.0, Math.min(1.0, sec.getGasHoldup()));
    double alphaL = Math.max(0.0, Math.min(1.0, sec.getLiquidHoldup()));
    double rhoG = sec.getGasDensity();
    double rhoL = sec.getLiquidDensity();
    if (!enableInterfacialPressure || !(rhoG > 0.0) || !(rhoL > 0.0) || alphaG <= 0.0 || alphaL <= 0.0) {
      return 0.0;
    }
    double coefficient = calcInterfacialPressureDifference(sec) * (alphaL / rhoG + alphaG / rhoL);
    return Double.isFinite(coefficient) ? Math.max(0.0, coefficient) : 0.0;
  }

  /**
   * Get the void-wave speed introduced by the interfacial pressure term.
   *
   * <p>
   * This is the extra characteristic speed relative to the mixture velocity, and it must be included in the CFL limit
   * once the term is active.
   * </p>
   *
   * @param sec pipe section to evaluate
   * @return void-wave speed in m/s, never negative
   */
  public double calcVoidWaveSpeed(TwoFluidSection sec) {
    if (!enableInterfacialPressure) {
      return 0.0;
    }
    double alphaG = Math.max(0.0, Math.min(1.0, sec.getGasHoldup()));
    double alphaL = Math.max(0.0, Math.min(1.0, sec.getLiquidHoldup()));
    double rhoG = sec.getGasDensity();
    double rhoL = sec.getLiquidDensity();
    if (!(rhoG > 0.0) || !(rhoL > 0.0) || alphaG <= 0.0 || alphaL <= 0.0) {
      return 0.0;
    }
    double mixed = alphaG * rhoL + alphaL * rhoG;
    if (!(mixed > 0.0)) {
      return 0.0;
    }
    double deltaPi = calcInterfacialPressureDifference(sec);
    double speed = Math.sqrt(Math.max(0.0, deltaPi / mixed));
    return Double.isFinite(speed) ? speed : 0.0;
  }

  /**
   * Apply the local, stage-pure virtual-mass momentum coupling.
   *
   * <p>
   * The uncoupled conservative rates already contain flux divergence, pressure, gravity, friction, and transfer
   * sources. Converting those rates to phase accelerations and solving the two-phase added-inertia relation
   * algebraically avoids hidden velocity history and makes repeated RHS evaluations deterministic.
   * </p>
   *
   * @param sections current stage state
   * @param dUdt complete uncoupled conservative-variable rates, modified in place
   */
  void applyVirtualMassCoupling(TwoFluidSection[] sections, double[][] dUdt) {
    if (!enableVirtualMassForce || virtualMassCoefficient <= 0.0) {
      return;
    }

    for (int i = 0; i < sections.length; i++) {
      TwoFluidSection sec = sections[i];
      double gasMass = sec.getGasMassPerLength();
      double oilMass = sec.getOilMassPerLength();
      double waterMass = sec.getWaterMassPerLength();
      double liquidMass = oilMass + waterMass;
      double liquidDensity = sec.getLiquidDensity();
      double area = sec.getArea();
      double gasHoldup = Math.max(0.0, Math.min(1.0, sec.getGasHoldup()));

      if (!Double.isFinite(gasMass) || !Double.isFinite(liquidMass) || !Double.isFinite(liquidDensity)
          || !Double.isFinite(area) || gasMass <= 0.0 || liquidMass <= 0.0 || liquidDensity <= 0.0 || area <= 0.0
          || gasHoldup <= 0.0) {
        continue;
      }

      double gasVelocity = sec.getGasVelocity();
      double gasAcceleration = (dUdt[i][IDX_GAS_MOMENTUM] - gasVelocity * dUdt[i][IDX_GAS_MASS]) / gasMass;

      double liquidMomentumRate = dUdt[i][IDX_OIL_MOMENTUM] + dUdt[i][IDX_WATER_MOMENTUM];
      double liquidMassVelocityRate;
      if (enableWaterOilSlip) {
        liquidMassVelocityRate = sec.getOilVelocity() * dUdt[i][IDX_OIL_MASS]
            + sec.getWaterVelocity() * dUdt[i][IDX_WATER_MASS];
      } else {
        liquidMassVelocityRate = sec.getLiquidVelocity() * (dUdt[i][IDX_OIL_MASS] + dUdt[i][IDX_WATER_MASS]);
      }
      double liquidAcceleration = (liquidMomentumRate - liquidMassVelocityRate) / liquidMass;

      double addedMassPerLength = virtualMassCoefficient * gasHoldup * liquidDensity * area;
      double denominator = 1.0 + addedMassPerLength * (1.0 / gasMass + 1.0 / liquidMass);
      double gasVirtualMassForce = -addedMassPerLength * (gasAcceleration - liquidAcceleration) / denominator;
      if (!Double.isFinite(gasVirtualMassForce)) {
        continue;
      }

      dUdt[i][IDX_GAS_MOMENTUM] += gasVirtualMassForce;
      // Both liquid momenta exist in either slip mode. A mass-weighted reaction
      // gives common added acceleration and cannot accelerate an absent phase.
      double liquidVirtualMassForce = -gasVirtualMassForce;
      double oilVirtualMassForce = liquidVirtualMassForce * (oilMass / liquidMass);
      double waterVirtualMassForce = liquidVirtualMassForce - oilVirtualMassForce;
      dUdt[i][IDX_OIL_MOMENTUM] += oilVirtualMassForce;
      dUdt[i][IDX_WATER_MOMENTUM] += waterVirtualMassForce;

      sec.setGasMomentumSource(sec.getGasMomentumSource() + gasVirtualMassForce);
      sec.setLiquidMomentumSource(sec.getLiquidMomentumSource() - gasVirtualMassForce);
    }
  }

  /**
   * Advance corrected dispersed-bubble drag with a pure local implicit source solve.
   *
   * <p>
   * The input state is not modified. Gas and combined-liquid momentum are coupled conservatively; the liquid impulse is
   * distributed by active oil/water mass so water-oil slip is preserved. The energy state is unchanged, making lost
   * kinetic energy available as internal energy.
   * </p>
   *
   * @param sections sections whose primitive properties correspond to {@code state}
   * @param state conservative state before the drag source step
   * @param timeStep source-step duration in s
   * @return a new conservative state after dispersed-bubble drag
   * @throws IllegalArgumentException if section/state dimensions or the time step are invalid
   */
  public double[][] applyStiffBubbleDrag(TwoFluidSection[] sections, double[][] state, double timeStep) {
    if (sections == null || state == null || sections.length != state.length) {
      throw new IllegalArgumentException("Section and state dimensions must agree");
    }
    if (!Double.isFinite(timeStep) || timeStep < 0.0) {
      throw new IllegalArgumentException("Bubble-drag source-step duration must be finite and non-negative");
    }

    double[][] result = new double[state.length][NUM_EQUATIONS];
    for (int sectionIndex = 0; sectionIndex < state.length; sectionIndex++) {
      if (state[sectionIndex] == null || state[sectionIndex].length != NUM_EQUATIONS) {
        throw new IllegalArgumentException("Every section state must contain seven conservative variables");
      }
      System.arraycopy(state[sectionIndex], 0, result[sectionIndex], 0, NUM_EQUATIONS);
      if (!enableStiffBubbleDrag || timeStep == 0.0) {
        continue;
      }

      TwoFluidSection section = sections[sectionIndex];
      PipeSection.FlowRegime regime = flowRegimeDetector.detectFlowRegime(section);
      if (!isDispersedBubbleRegime(regime)) {
        continue;
      }
      double[] masses = {state[sectionIndex][IDX_GAS_MASS], state[sectionIndex][IDX_OIL_MASS],
          state[sectionIndex][IDX_WATER_MASS]};
      double[] momenta = {state[sectionIndex][IDX_GAS_MOMENTUM], state[sectionIndex][IDX_OIL_MOMENTUM],
          state[sectionIndex][IDX_WATER_MOMENTUM]};
      double[] relaxedMomenta = DispersedBubbleDragSolver.relax(regime, masses, momenta, section.getGasDensity(),
          section.getLiquidDensity(), section.getGasViscosity(), section.getLiquidViscosity(),
          section.getLiquidHoldup(), section.getDiameter(), section.getSurfaceTension(), timeStep, interfacialFriction);
      result[sectionIndex][IDX_GAS_MOMENTUM] = relaxedMomenta[0];
      result[sectionIndex][IDX_OIL_MOMENTUM] = relaxedMomenta[1];
      result[sectionIndex][IDX_WATER_MOMENTUM] = relaxedMomenta[2];
    }
    return result;
  }

  private boolean isDispersedBubbleRegime(PipeSection.FlowRegime flowRegime) {
    return flowRegime == PipeSection.FlowRegime.BUBBLE || flowRegime == PipeSection.FlowRegime.DISPERSED_BUBBLE;
  }

  /**
   * Create gas phase state for flux calculation. Uses true holdup from mass per length for mass-consistent flux.
   *
   * @param sec the pipe section
   * @return gas phase state object
   */
  private PhaseState createGasState(TwoFluidSection sec) {
    PhaseState state = new PhaseState();
    state.density = sec.getGasDensity();
    state.velocity = sec.getGasVelocity();
    state.pressure = sec.getPressure();
    state.soundSpeed = sec.getGasSoundSpeed();
    state.enthalpy = sec.getGasEnthalpy() + 0.5 * state.velocity * state.velocity;
    // Use true holdup from conservative variables for mass-consistent flux
    double A = sec.getArea();
    double rhoG = state.density;
    if (A > 0 && rhoG > 0.0) {
      state.holdup = sec.getGasMassPerLength() / (rhoG * A);
    } else {
      state.holdup = sec.getGasHoldup();
    }
    return state;
  }

  /**
   * Create liquid phase state for flux calculation. Uses true holdup from mass per length for mass-consistent flux.
   *
   * @param sec the pipe section
   * @return liquid phase state object
   */
  private PhaseState createLiquidState(TwoFluidSection sec) {
    PhaseState state = new PhaseState();
    state.density = sec.getLiquidDensity();
    state.velocity = sec.getLiquidVelocity();
    state.pressure = sec.getPressure();
    state.soundSpeed = sec.getLiquidSoundSpeed();
    double liquidMass = sec.getLiquidMassPerLength();
    double kinetic = liquidMass > 0.0 ? 0.5 * (sec.getOilMassPerLength() * sec.getOilVelocity() * sec.getOilVelocity()
        + sec.getWaterMassPerLength() * sec.getWaterVelocity() * sec.getWaterVelocity()) / liquidMass : 0.0;
    state.enthalpy = sec.getLiquidEnthalpy() + kinetic;
    // Use true holdup from conservative variables for mass-consistent flux
    double A = sec.getArea();
    double rhoL = state.density;
    if (A > 0 && rhoL > 0.0) {
      state.holdup = sec.getLiquidMassPerLength() / (rhoL * A);
    } else {
      state.holdup = sec.getLiquidHoldup();
    }
    return state;
  }

  /**
   * Apply the velocity-jump part of the linear acoustic Riemann traction conservatively at internal faces. For phase
   * line impedances Z = mass per length times sound speed, the face resistance is Zl Zr / (Zl + Zr). A backward Euler
   * tridiagonal solve prevents the acoustic viscosity from imposing an additional explicit time-step constraint. Zero
   * phase inertia disconnects the face. Equal velocities and stationary contacts have exactly zero traction. Face work
   * uses the average of the two endpoint velocities.
   *
   * @param state admissible conservative trial, updated in place
   * @param cells cell geometry and frozen acoustic properties
   * @param dt trial duration in seconds
   */
  public static void applyAcousticFaceTraction(double[][] state, TwoFluidSection[] cells, double dt) {
    int count = state.length;
    double[] resistance = new double[count + 1];
    double[] lower = new double[count];
    double[] diagonal = new double[count];
    double[] upper = new double[count];
    double[] rhs = new double[count];
    for (int phase = 0; phase < 3; phase++) {
      int momentum = TwoFluidConservationEquations.IDX_GAS_MOMENTUM + phase;
      double previousImpedance = 0.0;
      for (int cell = 0; cell < count; cell++) {
        double sound = phase == 0 ? cells[cell].getGasSoundSpeed()
            : phase == 1 ? cells[cell].getOilSoundSpeed() : cells[cell].getWaterSoundSpeed();
        double impedance = state[cell][phase] > 0.0 ? state[cell][phase] * sound : 0.0;
        if (!Double.isFinite(impedance) || state[cell][phase] > 0.0 && impedance <= 0.0) {
          throw new IllegalStateException(
              "Acoustic traction requires positive finite impedance in each occupied phase");
        }
        resistance[cell] = previousImpedance > 0.0 && impedance > 0.0 ? dt / (1.0 / previousImpedance + 1.0 / impedance)
            : 0.0;
        previousImpedance = impedance;
      }
      for (int cell = 0; cell < count; cell++) {
        double mass = state[cell][phase] * cells[cell].getLength();
        lower[cell] = -resistance[cell];
        upper[cell] = -resistance[cell + 1];
        diagonal[cell] = mass > 0.0 ? mass - lower[cell] - upper[cell] : 1.0;
        rhs[cell] = mass > 0.0 ? state[cell][momentum] * cells[cell].getLength() : 0.0;
      }
      double[] velocity = neqsim.mathlib.generalmath.TDMAsolve.solve(lower, diagonal, upper, rhs);
      for (int cell = 1; cell < count; cell++) {
        double impulse = resistance[cell] * (velocity[cell - 1] - velocity[cell]);
        double work = impulse * (0.5 * velocity[cell - 1] + 0.5 * velocity[cell]);
        state[cell - 1][momentum] -= impulse / cells[cell - 1].getLength();
        state[cell][momentum] += impulse / cells[cell].getLength();
        state[cell - 1][TwoFluidConservationEquations.IDX_ENERGY] -= work / cells[cell - 1].getLength();
        state[cell][TwoFluidConservationEquations.IDX_ENERGY] += work / cells[cell].getLength();
      }
    }
  }

  /** Build a liquid phase state with its own transported mass and velocity. */
  private PhaseState createLiquidPhaseState(TwoFluidSection sec, boolean water) {
    double density = water ? sec.getWaterDensity() : sec.getOilDensity();
    double velocity = water ? sec.getWaterVelocity() : sec.getOilVelocity();
    double mass = water ? sec.getWaterMassPerLength() : sec.getOilMassPerLength();
    double holdup = density > 0.0 && sec.getArea() > 0.0 ? mass / (density * sec.getArea()) : 0.0;
    return new PhaseState(density, velocity, sec.getPressure(),
        water ? sec.getWaterSoundSpeed() : sec.getOilSoundSpeed(),
        (water ? sec.getWaterEnthalpy() : sec.getOilEnthalpy()) + 0.5 * velocity * velocity, holdup);
  }

  /**
   * Create oil phase state for flux calculation in three-phase flow. Uses true holdup from mass per length for
   * mass-consistent flux.
   *
   * @param sec the pipe section
   * @return oil phase state object
   */
  private PhaseState createOilState(TwoFluidSection sec) {
    PhaseState state = new PhaseState();
    // Use default density if not properly set
    double rhoO = sec.getOilDensity();
    if (rhoO < 100) {
      rhoO = 700.0; // Default oil density
    }
    state.density = rhoO;
    state.velocity = sec.getOilVelocity();
    state.pressure = sec.getPressure();
    state.soundSpeed = sec.getOilSoundSpeed();
    state.enthalpy = sec.getLiquidEnthalpy() * sec.getOilFractionInLiquid();
    // Use true holdup from conservative variables for mass-consistent flux
    double A = sec.getArea();
    if (A > 0) {
      state.holdup = sec.getOilMassPerLength() / (rhoO * A);
      state.holdup = Math.max(0, Math.min(1, state.holdup));
    } else {
      state.holdup = sec.getOilHoldup();
    }
    return state;
  }

  /**
   * Create water phase state for flux calculation in three-phase flow. Uses true holdup from mass per length for
   * mass-consistent flux.
   *
   * @param sec the pipe section
   * @return water phase state object
   */
  private PhaseState createWaterState(TwoFluidSection sec) {
    PhaseState state = new PhaseState();
    // Use default density if not properly set
    double rhoW = sec.getWaterDensity();
    if (rhoW < 100) {
      rhoW = 1000.0; // Default water density
    }
    state.density = rhoW;
    state.velocity = sec.getWaterVelocity();
    state.pressure = sec.getPressure();
    state.soundSpeed = sec.getWaterSoundSpeed();
    state.enthalpy = sec.getLiquidEnthalpy() * sec.getWaterCut();
    // Use true holdup from conservative variables for mass-consistent flux
    double A = sec.getArea();
    if (A > 0) {
      state.holdup = sec.getWaterMassPerLength() / (rhoW * A);
      state.holdup = Math.max(0, Math.min(1, state.holdup));
    } else {
      state.holdup = sec.getWaterHoldup();
    }
    return state;
  }

  /**
   * Calculate conservative mass transfer between gas and liquid phases.
   *
   * @param sec Pipe section
   * @return [gasSource, liquidSource] in kg/(m·s)
   */
  double[] calcMassTransfer(TwoFluidSection sec) {
    if (thermodynamicCoupling != null) {
      PhaseMassTransfer transfer = calcPhaseMassTransfer(sec);
      return new double[] {transfer.getGasSourceKgPerMetreSecond(),
          transfer.getOilSourceKgPerMetreSecond() + transfer.getWaterSourceKgPerMetreSecond()};
    }

    return conservedMassTransferPair(getPrescribedGasSourcePerLength(sec));
  }

  /**
   * Calculate phase-resolved mass-transfer sources for a section.
   *
   * <p>
   * Flash-driven transfer delegates to {@link ThermodynamicCoupling}. A prescribed evaporation source is distributed
   * over the actual oil and water donor inventories. A prescribed condensation source has no equilibrium phase
   * identity, so the explicitly configured hydrodynamic water cut is retained for backward compatibility.
   * </p>
   *
   * @param sec pipe section
   * @return immutable phase-resolved transfer result in kg/(m s)
   */
  PhaseMassTransfer calcPhaseMassTransfer(TwoFluidSection sec) {
    if (thermodynamicCoupling != null) {
      return thermodynamicCoupling.calcPhaseMassTransferRatePerLength(sec, massTransferRelaxationTime);
    }

    double gasSource = getPrescribedGasSourcePerLength(sec);
    if (gasSource > 0.0) {
      double oilInventory = Math.max(0.0, sec.getOilMassPerLength());
      double waterInventory = Math.max(0.0, sec.getWaterMassPerLength());
      double liquidInventory = oilInventory + waterInventory;
      if (liquidInventory <= 0.0) {
        return PhaseMassTransfer.zero(true, false, "No liquid donor inventory for prescribed evaporation");
      }
      double oilSource = -gasSource * oilInventory / liquidInventory;
      double waterSource = -gasSource - oilSource;
      return new PhaseMassTransfer(gasSource, oilSource, waterSource, true, true, null);
    }
    if (gasSource < 0.0) {
      double waterFraction = Math.max(0.0, Math.min(1.0, sec.getWaterCut()));
      double oilSource = -gasSource * (1.0 - waterFraction);
      double waterSource = -gasSource - oilSource;
      return new PhaseMassTransfer(gasSource, oilSource, waterSource, true, true, null);
    }
    return PhaseMassTransfer.zero(true, true, null);
  }

  /**
   * Convert a prescribed section transfer rate to a gas source per unit pipe length.
   *
   * @param sec pipe section
   * @return gas source in kg/(m s)
   */
  private double getPrescribedGasSourcePerLength(TwoFluidSection sec) {
    double prescribedRate = sec.getMassTransferRate();
    if (!Double.isFinite(prescribedRate)) {
      throw new IllegalStateException("Mass transfer rate must be finite");
    }
    if (Math.abs(prescribedRate) == 0.0) {
      return 0.0;
    }
    double sectionLength = sec.getLength();
    if (!Double.isFinite(sectionLength) || sectionLength <= 0.0) {
      throw new IllegalStateException("Section length must be positive for mass transfer");
    }
    return prescribedRate / sectionLength;
  }

  /**
   * Carry each component's momentum directly from its donating phases to its receiving phases.
   *
   * @param section phase velocities at the source stage
   * @param rates validated gas/oil/water component source rates in kg/(m s)
   * @return conservative gas/oil/water momentum sources in N/m
   */
  static double[] componentTransferMomentumSources(TwoFluidSection section, double[][] rates) {
    double[] momentum = new double[3];
    double[] velocity = {section.getGasVelocity(), section.getOilVelocity(), section.getWaterVelocity()};
    for (int component = 0; component < rates[0].length; component++) {
      double receivingRate = 0.0;
      for (int phase = 0; phase < 3; phase++) {
        receivingRate += Math.max(0.0, rates[phase][component]);
      }
      if (receivingRate == 0.0) {
        continue;
      }
      for (int donor = 0; donor < 3; donor++) {
        if (rates[donor][component] >= 0.0) {
          continue;
        }
        for (int receiver = 0; receiver < 3; receiver++) {
          if (rates[receiver][component] > 0.0) {
            double transfer = -rates[donor][component] * (rates[receiver][component] / receivingRate) * velocity[donor];
            momentum[donor] -= transfer;
            momentum[receiver] += transfer;
          }
        }
      }
    }
    return momentum;
  }

  /**
   * Calculate transfer-only phase momentum sources using donor velocity.
   *
   * <p>
   * During evaporation the gas receives the momentum removed from each liquid donor. During condensation the gas loses
   * momentum at gas velocity and each receiving liquid gains momentum at that same donor velocity. The three returned
   * sources therefore sum to zero apart from round-off.
   * </p>
   *
   * @param sec pipe section containing phase velocities
   * @param transfer phase-resolved mass-transfer sources
   * @return gas, oil, and water momentum sources in N/m
   */
  double[] calcTransferMomentumSources(TwoFluidSection sec, PhaseMassTransfer transfer) {
    double gasMassSource = transfer.getGasSourceKgPerMetreSecond();
    double oilMassSource = transfer.getOilSourceKgPerMetreSecond();
    double waterMassSource = transfer.getWaterSourceKgPerMetreSecond();
    double gasMomentumSource;
    double oilMomentumSource;
    double waterMomentumSource;

    if (gasMassSource > 0.0) {
      oilMomentumSource = oilMassSource * sec.getOilVelocity();
      waterMomentumSource = waterMassSource * sec.getWaterVelocity();
      gasMomentumSource = -oilMomentumSource - waterMomentumSource;
    } else if (gasMassSource < 0.0) {
      gasMomentumSource = gasMassSource * sec.getGasVelocity();
      oilMomentumSource = oilMassSource * sec.getGasVelocity();
      waterMomentumSource = -gasMomentumSource - oilMomentumSource;
    } else {
      gasMomentumSource = 0.0;
      oilMomentumSource = 0.0;
      waterMomentumSource = 0.0;
    }
    return new double[] {gasMomentumSource, oilMomentumSource, waterMomentumSource};
  }

  private double[] conservedMassTransferPair(double gasSource) {
    if (!Double.isFinite(gasSource)) {
      throw new IllegalStateException("Mass transfer source must be finite");
    }

    double liquidSource = -gasSource;
    if (Math.abs(gasSource + liquidSource) > 1e-12) {
      throw new IllegalStateException("Mass transfer source terms must sum to zero");
    }

    return new double[] {gasSource, liquidSource};
  }

  /**
   * Calculate heat transfer to/from pipe wall.
   *
   * @param sec Pipe section
   * @return Heat source (W/m)
   */
  private double calcHeatTransfer(TwoFluidSection sec) {
    if (!enableHeatTransfer || heatTransferCoefficient <= 0) {
      return 0.0; // Adiabatic
    }

    // Heat transfer from external surface: Q = h * A * (T_surface - T_fluid)
    // where:
    // h = heat transfer coefficient [W/(m²·K)]
    // A = pipe outer surface area per unit length = π * D [m²/m]
    // T_fluid = bulk fluid temperature [K]
    // T_surface = surrounding surface temperature [K]
    // Q = heat flow per unit length [W/m]

    double diameter = sec.getDiameter();
    double fluidTemperature = sec.getTemperature();
    double pipePerimeter = Math.PI * diameter; // Surface area per unit length

    // Heat transfer rate (W/m)
    // Positive when surroundings heat the fluid; negative when the fluid cools.
    double Q = heatTransferCoefficient * pipePerimeter * (surfaceTemperature - fluidTemperature);

    return Q;
  }

  /**
   * Apply pressure gradient term (handled separately for numerical stability).
   *
   * @param sections Pipe sections
   * @param dUdt Current RHS values to modify
   * @param dx Cell size (used for uniform mesh; per-section length used when available)
   */
  public void applyPressureGradient(TwoFluidSection[] sections, double[][] dUdt, double dx) {
    int nCells = sections.length;

    for (int i = 0; i < nCells; i++) {
      TwoFluidSection sec = sections[i];

      // Central difference for pressure gradient using per-section lengths
      double dPdx;
      if (i == 0) {
        double dxFwd = 0.5 * (sections[0].getLength() + sections[1].getLength());
        dPdx = (sections[1].getPressure() - sections[0].getPressure()) / dxFwd;
      } else if (i == nCells - 1) {
        double dxBwd = 0.5 * (sections[nCells - 2].getLength() + sections[nCells - 1].getLength());
        dPdx = (sections[nCells - 1].getPressure() - sections[nCells - 2].getPressure()) / dxBwd;
      } else {
        // Distance from center of cell i-1 to center of cell i+1
        double dxCentral = 0.5 * sections[i - 1].getLength() + sections[i].getLength()
            + 0.5 * sections[i + 1].getLength();
        dPdx = (sections[i + 1].getPressure() - sections[i - 1].getPressure()) / dxCentral;
      }

      double A = sec.getArea();

      // Pressure force on gas phase
      dUdt[i][IDX_GAS_MOMENTUM] -= sec.getGasHoldup() * A * dPdx;

      if (enableWaterOilSlip && NUM_EQUATIONS == 7) {
        // Separate pressure forces for oil and water
        dUdt[i][IDX_OIL_MOMENTUM] -= sec.getOilHoldup() * A * dPdx;
        dUdt[i][IDX_WATER_MOMENTUM] -= sec.getWaterHoldup() * A * dPdx;
      } else {
        // Combined liquid pressure force
        dUdt[i][IDX_OIL_MOMENTUM] -= sec.getLiquidHoldup() * A * dPdx;
        // IDX_WATER_MOMENTUM not used in 6-equation mode
      }
    }
  }

  /**
   * Extract state from sections into array format.
   *
   * <p>
   * For three-phase flow, extracts gas mass, oil mass, water mass separately.
   * </p>
   *
   * @param sections Pipe sections
   * @return State array [nCells][NUM_EQUATIONS]
   */
  public double[][] extractState(TwoFluidSection[] sections) {
    int nCells = sections.length;
    double[][] U = new double[nCells][NUM_EQUATIONS];

    for (int i = 0; i < nCells; i++) {
      // DO NOT call updateConservativeVariables() here!
      // The conservative variables should already be correct from:
      // - Steady-state initialization (which calls updateConservativeVariables at the end)
      // - Previous transient step (which applies state via applyState -> setStateVector)
      // Calling updateConservativeVariables here would recalculate mass from current holdups,
      // which can corrupt mass conservation if holdups were modified by normalization.
      U[i] = sections[i].getStateVector();
    }

    return U;
  }

  /**
   * Apply state to sections from array format.
   *
   * <p>
   * For three-phase flow, updates water and oil holdups after extracting primitives.
   * </p>
   *
   * @param sections Pipe sections
   * @param U State array [nCells][NUM_EQUATIONS]
   */
  public void applyState(TwoFluidSection[] sections, double[][] U) {
    int nCells = sections.length;

    for (int i = 0; i < nCells; i++) {
      sections[i].setStateVector(U[i]);
      sections[i].extractPrimitiveVariables();
      sections[i].updateWaterOilHoldups();
      sections[i].updateThreePhaseProperties();
    }
  }

  // Getters and setters

  /**
   * Select the same slug force model as the steady pipe solver.
   *
   * @param enabled true to use the reduced shared slug force balance
   */
  public void setSharedSlugForceBalanceEnabled(boolean enabled) {
    sharedSlugForceBalanceEnabled = enabled;
    if (enabled && sharedSlugForceBalance == null) {
      sharedSlugForceBalance = new SlugForceBalance();
    }
  }

  public boolean isIncludeEnergyEquation() {
    return includeEnergyEquation;
  }

  public void setIncludeEnergyEquation(boolean includeEnergyEquation) {
    this.includeEnergyEquation = includeEnergyEquation;
  }

  public boolean isIncludeMassTransfer() {
    return includeMassTransfer;
  }

  public void setIncludeMassTransfer(boolean includeMassTransfer) {
    this.includeMassTransfer = includeMassTransfer;
  }

  /** @return true when the holdup-gradient and interfacial pressure momentum term is applied */
  public boolean isEnableInterfacialPressure() {
    return enableInterfacialPressure;
  }

  /**
   * Enable or disable the holdup-gradient momentum term with its interfacial pressure correction.
   *
   * @param enableInterfacialPressure true to apply the term
   */
  public void setEnableInterfacialPressure(boolean enableInterfacialPressure) {
    this.enableInterfacialPressure = enableInterfacialPressure;
  }

  /**
   * Apply the phase-holdup pressure source independently of interfacial-pressure stabilization.
   *
   * <p>
   * The source cancels the extra pressure force caused by writing the phase momentum flux as alpha times pressure,
   * leaving each phase's share of the common pressure gradient. This preserves a stationary constant-pressure contact
   * even when holdup changes. It does not add a Bestion pressure difference, make the classical two-fluid equations
   * hyperbolic, or replace the separate stabilization setting. The default is false for legacy operators; enabling
   * interfacial pressure already includes this consistency term regardless of this flag.
   * </p>
   *
   * @param enabled true to retain phase-pressure consistency when interfacial stabilization is disabled
   */
  public void setConsistentPhasePressureEnabled(boolean enabled) {
    consistentPhasePressureEnabled = enabled;
  }

  /** @return whether phase-pressure consistency is independently enabled */
  public boolean isConsistentPhasePressureEnabled() {
    return consistentPhasePressureEnabled;
  }

  /**
   * Enable circular-stratified cross-sectional hydrostatic pressure traction and work.
   *
   * <p>
   * The option uses the qualified signed pressure moments at internal and external faces and automatically assembles
   * pressure separately from advective momentum. It supports gas with exactly one liquid phase, including exact all-gas
   * and all-liquid limits. Simultaneous positive oil and water fail closed because they require two resolved liquid
   * interfaces. The option is off by default.
   * </p>
   *
   * @param enabled true to couple the signed pressure moments
   */
  public void setStratifiedHydrostaticPressureMomentsEnabled(boolean enabled) {
    stratifiedHydrostaticPressureMomentsEnabled = enabled;
    if (!enabled) {
      interfaceStratifiedPressureForce = EMPTY_PHASE_FORCE_MATRIX;
      boundaryStratifiedPressureForce = EMPTY_PHASE_FORCE_MATRIX;
    }
  }

  /** @return whether signed circular-stratified pressure moments are coupled to the operator */
  public boolean isStratifiedHydrostaticPressureMomentsEnabled() {
    return stratifiedHydrostaticPressureMomentsEnabled;
  }

  /**
   * Select whether the time integrator handles the stiff Bestion stabilizer implicitly.
   *
   * @param implicitInterfacialPressure true to omit the stabilizer from the explicit RHS
   */
  public void setImplicitInterfacialPressure(boolean implicitInterfacialPressure) {
    this.implicitInterfacialPressure = implicitInterfacialPressure;
  }

  /** @return true when the Bestion stabilizer is omitted from the RHS for a separate implicit update */
  public boolean isImplicitInterfacialPressure() {
    return implicitInterfacialPressure;
  }

  /**
   * Whether the transmissive outlet has had to suppress a reversed phase velocity.
   *
   * @return true when at least one phase reversed at the outlet since the flag was last cleared
   */
  public boolean isOutletBackflowClamped() {
    return outletBackflowClamped;
  }

  /** Clear the outlet backflow record. */
  public void clearOutletBackflowClamped() {
    this.outletBackflowClamped = false;
  }

  /**
   * Allow signed phase flow through the zero-gradient outlet.
   *
   * @param allow true to extrapolate the interior phase state for outlet fallback
   */
  public void setAllowOutletPhaseBackflow(boolean allow) {
    this.allowOutletPhaseBackflow = allow;
  }

  /** @return true when signed outlet phase flow is enabled */
  public boolean isOutletPhaseBackflowAllowed() {
    return allowOutletPhaseBackflow;
  }

  /**
   * Select a phase-selective pressure outlet that transmits gas and retains hydrocarbon and aqueous liquid.
   *
   * <p>
   * Retained liquid phases keep their pressure and hydrostatic traction, but carry exactly zero external mass, momentum
   * advection and energy. Internal liquid face transport remains unchanged.
   * </p>
   *
   * @param enabled true for a gas-only external takeoff
   */
  public void setGasOnlyOutletTakeoff(boolean enabled) {
    gasOnlyOutletTakeoff = enabled;
  }

  /** @return true when the pressure outlet transmits gas only */
  public boolean isGasOnlyOutletTakeoffEnabled() {
    return gasOnlyOutletTakeoff;
  }

  /** @return interfacial pressure coefficient delta */
  public double getInterfacialPressureCoefficient() {
    return interfacialPressureCoefficient;
  }

  /**
   * Set the interfacial pressure coefficient delta. Values below one leave the system ill-posed.
   *
   * @param interfacialPressureCoefficient non-negative finite coefficient
   */
  public void setInterfacialPressureCoefficient(double interfacialPressureCoefficient) {
    if (!Double.isFinite(interfacialPressureCoefficient) || interfacialPressureCoefficient < 0.0) {
      throw new IllegalArgumentException("Interfacial pressure coefficient must be finite and non-negative");
    }
    this.interfacialPressureCoefficient = interfacialPressureCoefficient;
  }

  public void setThermodynamicCoupling(ThermodynamicCoupling thermodynamicCoupling) {
    this.thermodynamicCoupling = thermodynamicCoupling;
  }

  public void setMassTransferRelaxationTime(double massTransferRelaxationTime) {
    if (!Double.isFinite(massTransferRelaxationTime) || massTransferRelaxationTime <= 0.0) {
      throw new IllegalArgumentException("Mass transfer relaxation time must be finite and positive");
    }
    this.massTransferRelaxationTime = massTransferRelaxationTime;
  }

  /**
   * Check if water-oil velocity slip modeling is enabled.
   *
   * @return true if 7-equation model with separate oil/water momentum is enabled
   */
  public boolean isEnableWaterOilSlip() {
    return enableWaterOilSlip;
  }

  /**
   * Enable or disable water-oil velocity slip modeling.
   *
   * <p>
   * When enabled, uses 7-equation model with separate oil and water momentum equations, allowing water to flow at
   * different velocity than oil (e.g., water slipping back in uphill flow).
   * </p>
   *
   * @param enableWaterOilSlip true to enable 7-equation slip model
   */
  public void setEnableWaterOilSlip(boolean enableWaterOilSlip) {
    this.enableWaterOilSlip = enableWaterOilSlip;
  }

  public double getMassTransferCoefficient() {
    return massTransferCoefficient;
  }

  public void setMassTransferCoefficient(double massTransferCoefficient) {
    if (!Double.isFinite(massTransferCoefficient) || massTransferCoefficient < 0.0) {
      throw new IllegalArgumentException("Mass transfer coefficient must be finite and non-negative");
    }
    this.massTransferCoefficient = massTransferCoefficient;
  }

  public WallFriction getWallFriction() {
    return wallFriction;
  }

  public InterfacialFriction getInterfacialFriction() {
    return interfacialFriction;
  }

  /**
   * Get the bubble-size closure used by the interfacial momentum model.
   *
   * @return mutable bubble-size closure configuration
   */
  public BubbleSizeClosure getBubbleSizeClosure() {
    return interfacialFriction.getBubbleSizeClosure();
  }

  public FlowRegimeDetector getFlowRegimeDetector() {
    return flowRegimeDetector;
  }

  public AUSMPlusFluxCalculator getFluxCalculator() {
    return fluxCalculator;
  }

  /** Select conservative two-donor AUSM transport across internal-face flow reversal. */
  public void setSignedDonorTransportEnabled(boolean enabled) {
    fluxCalculator.setSignedDonorTransportEnabled(enabled);
  }

  /** @return whether internal AUSM transport retains both signed donor contributions */
  public boolean isSignedDonorTransportEnabled() {
    return fluxCalculator.isSignedDonorTransportEnabled();
  }

  /**
   * Select the optional two-sided Rusanov operator for internal phase faces.
   *
   * <p>
   * The default remains AUSM+. Acoustic Rusanov requires independent oil/water phase faces and is rejected with the
   * collocated pressure interpolation, reconstructed slug faces, or the current unsplit complementarity block. The
   * material-wave selector has a separate pressure-interpolation contract. The caller remains responsible for an
   * explicit wave-speed Courant bound and admissible thermodynamic states.
   * </p>
   *
   * @param enabled true to use the qualified two-donor internal operator
   */
  public void setRusanovInternalFluxEnabled(boolean enabled) {
    internalPhaseFlux = enabled ? InternalPhaseFlux.ACOUSTIC_RUSANOV : InternalPhaseFlux.AUSM_PLUS;
  }

  /**
   * Select the material-wave Rusanov operator for the coupled pressure-momentum predictor.
   *
   * @param enabled true to select material-wave transport, false to return to AUSM+
   */
  public void setMaterialWaveRusanovEnabled(boolean enabled) {
    internalPhaseFlux = enabled ? InternalPhaseFlux.MATERIAL_RUSANOV : InternalPhaseFlux.AUSM_PLUS;
  }

  /** @return whether the Rusanov dissipation uses material speeds */
  public boolean isMaterialWaveRusanovEnabled() {
    return internalPhaseFlux == InternalPhaseFlux.MATERIAL_RUSANOV;
  }

  /** @return true when internal phase faces use the optional Rusanov operator */
  public boolean isRusanovInternalFluxEnabled() {
    InternalPhaseFlux selected = internalPhaseFlux;
    return selected == null ? rusanovInternalFluxEnabled : selected != InternalPhaseFlux.AUSM_PLUS;
  }

  public MUSCLReconstructor getReconstructor() {
    return reconstructor;
  }

  /**
   * Set surface temperature for heat transfer calculations.
   *
   * @param temperature Surface temperature in Kelvin
   */
  public void setSurfaceTemperature(double temperature) {
    this.surfaceTemperature = temperature;
    this.enableHeatTransfer = true;
  }

  /**
   * Set heat transfer coefficient for convective heat transfer.
   *
   * @param heatTransferCoefficient Heat transfer coefficient in W/(m²·K)
   */
  public void setHeatTransferCoefficient(double heatTransferCoefficient) {
    this.heatTransferCoefficient = Math.max(0, heatTransferCoefficient);
    this.enableHeatTransfer = heatTransferCoefficient > 0;
  }

  /**
   * Enable/disable heat transfer modeling.
   *
   * @param enable true to enable heat transfer
   */
  public void setEnableHeatTransfer(boolean enable) {
    this.enableHeatTransfer = enable;
  }

  /**
   * Get the surface temperature used in heat transfer calculations.
   *
   * @return Surface temperature in Kelvin
   */
  public double getSurfaceTemperature() {
    return surfaceTemperature;
  }

  /**
   * Get the heat transfer coefficient.
   *
   * @return Heat transfer coefficient in W/(m²·K)
   */
  public double getHeatTransferCoefficient() {
    return heatTransferCoefficient;
  }

  /**
   * Check if heat transfer is enabled.
   *
   * @return true if heat transfer modeling is active
   */
  public boolean isHeatTransferEnabled() {
    return enableHeatTransfer && heatTransferCoefficient > 0;
  }

  // ============ Virtual Mass Force Configuration ============

  /**
   * Enable or disable the virtual mass force term.
   *
   * <p>
   * The virtual mass force accounts for the inertia of displaced fluid during phase acceleration. It is important for:
   * </p>
   * <ul>
   * <li>Slug initiation and propagation</li>
   * <li>Rapid transients (valve closures, ramp-ups)</li>
   * <li>Wave growth and slug frequency prediction</li>
   * </ul>
   *
   * <p>
   * Reference: Drew, D.A. and Lahey, R.T. (1987), Int. J. Multiphase Flow.
   * </p>
   *
   * @param enable true to enable virtual mass force
   */
  public void setEnableVirtualMassForce(boolean enable) {
    this.enableVirtualMassForce = enable;
  }

  /**
   * Check if virtual mass force is enabled.
   *
   * @return true if virtual mass force is active
   */
  public boolean isVirtualMassForceEnabled() {
    return enableVirtualMassForce;
  }

  /**
   * Set the virtual mass coefficient.
   *
   * <p>
   * For spherical particles, the theoretical value is C_vm = 0.5. Practical values range from 0.3 to 0.7 depending on
   * void fraction and flow regime.
   * </p>
   *
   * @param coefficient Virtual mass coefficient (typically 0.3-0.7)
   */
  public void setVirtualMassCoefficient(double coefficient) {
    this.virtualMassCoefficient = Math.max(0, Math.min(coefficient, 1.0));
  }

  /**
   * Get the virtual mass coefficient.
   *
   * @return Virtual mass coefficient
   */
  public double getVirtualMassCoefficient() {
    return virtualMassCoefficient;
  }

  /**
   * Enable or disable conservative local implicit treatment of bubble drag.
   *
   * <p>
   * This mode is opt-in because the corrected closure is not yet quantitatively validated by the public Tengesdal
   * severe-slugging benchmark. Enabling it selects the corrected force and the stiff source treatment together.
   * </p>
   *
   * @param enable true to use the local stiff source solve
   */
  public void setEnableStiffBubbleDrag(boolean enable) {
    this.enableStiffBubbleDrag = enable;
    interfacialFriction.setUseCorrectedBubbleDrag(enable);
  }

  /**
   * Check whether corrected bubble drag uses the local stiff source solve.
   *
   * @return true when conservative implicit bubble drag is enabled
   */
  public boolean isStiffBubbleDragEnabled() {
    return enableStiffBubbleDrag;
  }

  /**
   * Retain the timestep setting used by earlier virtual-mass implementations.
   *
   * <p>
   * The stage-pure algebraic coupling no longer depends on a stored timestep. This method remains for source and
   * serialization compatibility.
   * </p>
   *
   * @param timestep Timestep in seconds
   */
  public void setTimestep(double timestep) {
    this.dt = Math.max(1e-10, timestep);
  }

  /**
   * Get the retained legacy timestep setting.
   *
   * @return Timestep in seconds
   */
  public double getTimestep() {
    return dt;
  }

  /** Reset legacy virtual-mass history (no-op for the stage-pure implementation). */
  public void resetVirtualMassState() {
    // No hidden history is retained.
  }
}
