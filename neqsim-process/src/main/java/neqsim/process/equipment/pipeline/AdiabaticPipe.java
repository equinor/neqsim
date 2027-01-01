package neqsim.process.equipment.pipeline;

import neqsim.fluidmechanics.util.FrictionFactorCalculator;

import java.io.Serializable;
import java.util.Locale;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import neqsim.fluidmechanics.flowsystem.FlowSystemInterface;
import neqsim.process.dynamics.TransientStateParticipant;
import neqsim.process.electricaldesign.pipeline.PipelineElectricalDesign;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.instrumentdesign.pipeline.PipelineInstrumentDesign;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.exception.InvalidOutputException;

/**
 * Single-phase hydraulic pipe model.
 *
 * <p>
 * The default adiabatic outlet flash conserves total energy. Call {@link #setEnergyBalanceEnabled(boolean)} with
 * {@code false} to retain the inlet temperature unless an outlet temperature is specified. Pressure drop follows from
 * friction and elevation changes and is phase-aware: a gas phase uses the compressible general flow equation (P₁² − P₂²
 * form) while an incompressible liquid phase uses the Darcy-Weisbach equation. Both share the same Haaland friction
 * factor, giving results consistent with the Beggs and Brills single-phase limit.
 * </p>
 *
 * <p>
 * <b>Gas and liquid together:</b> use {@link PipeBeggsAndBrills}. When this model meets more than one phase it treats
 * them as one mixed fluid at equal velocity, so that all mass counts, but slip and flow regime are left out. It then
 * logs a warning, {@link #getSinglePhaseModelWarning()} gives the reason, and the quality gate of {@code runProcess} is
 * not passed.
 * </p>
 *
 * <h2>Calculation Modes</h2>
 * <ul>
 * <li><b>Calculate outlet pressure</b> - Given inlet conditions and flow rate</li>
 * <li><b>Calculate flow rate</b> - Given inlet and outlet pressures (when outlet pressure is set)</li>
 * </ul>
 *
 * <p>
 * The pipeline implements CapacityConstrainedEquipment (inherited from Pipeline) with constraints:
 * </p>
 * <ul>
 * <li>Velocity - SOFT limit based on erosional velocity</li>
 * <li>LOF (Likelihood of Failure) - SOFT limit for flow-induced vibration</li>
 * <li>FRMS - SOFT limit for flow-induced vibration intensity</li>
 * <li>Volume flow - DESIGN limit from mechanical design</li>
 * </ul>
 *
 * <h2>Example Usage</h2>
 *
 * <pre>{@code
 * // Create gas stream
 * SystemInterface gas = new SystemSrkEos(278.15, 220.0);
 * gas.addComponent("methane", 24.0, "MSm^3/day");
 * gas.setMixingRule("classic");
 *
 * Stream inlet = new Stream("inlet", gas);
 * inlet.run();
 *
 * // Create adiabatic pipe
 * AdiabaticPipe pipe = new AdiabaticPipe("pipeline", inlet);
 * pipe.setLength(700000.0); // 700 km
 * pipe.setDiameter(0.7112); // ~28 inches
 * pipe.setPipeWallRoughness(5e-6);
 * pipe.run();
 *
 * System.out.println("Outlet pressure: " + pipe.getOutletPressure("bara") + " bara");
 * }</pre>
 *
 * @author Even Solbraa
 * @version 2.0
 */
public class AdiabaticPipe extends Pipeline
    implements neqsim.process.design.AutoSizeable, TransientStateParticipant<AdiabaticPipe.TransientState> {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(AdiabaticPipe.class);

  /** Volume fraction of the second phase below which it is only a trace. */
  public static final double TRACE_PHASE_VOLUME_FRACTION = 1.0e-3;

  /**
   * Density ratio that separates a real change between liquid and gas from a new label. A dense fluid above its
   * critical point can change label along the pipe while its density changes little.
   */
  private static final double PHASE_CHANGE_DENSITY_RATIO = 2.0;

  /** Inlet pressure used by the pressure-drop calculation, in bara. */
  double inletPressure = 0;
  /** Whether an outlet temperature has been specified. */
  boolean setTemperature = false;
  private boolean energyBalanceEnabled = true;
  /** Whether a fixed outlet pressure has been specified. */
  boolean setPressureOut = false;
  /** Specified outlet temperature, in kelvin. */
  protected double temperatureOut = 270;
  /** Specified outlet pressure, in bara. */
  protected double pressureOut = 0.0;
  /** Enthalpy change used by the pipe calculation. */
  double dH = 0.0;
  /** Pipe specification used to derive the pipe geometry. */
  String pipeSpecification = "AP02";

  // Use parent's length, diameter, roughness, inletElevation, outletElevation
  // Override with local insideDiameter for backward compatibility
  /** Local pipe inside diameter, in metres. */
  double insideDiameter = 0.1;
  /** Local pipe-wall roughness, in metres. */
  double pipeWallRoughnessLocal = 1e-5;
  /** Electrical design data for the pipeline. */
  PipelineElectricalDesign electricalDesign;
  /** Instrument design data for the pipeline. */
  PipelineInstrumentDesign instrumentDesign;

  /** True after the warning for gas and liquid was logged for the present state. */
  private transient boolean singlePhaseModelWarningLogged = false;

  /**
   * Enables an adiabatic outlet flash after the hydraulic calculation. Enabled by default for new pipes. An explicit
   * outlet temperature or nonadiabatic operation takes precedence. The model assumes homogeneous velocity and a
   * constant bore. It does not iterate the hydraulic pressure loss against the corrected temperature.
   *
   * @param enabled true to conserve enthalpy plus kinetic and potential energy
   */
  public void setEnergyBalanceEnabled(boolean enabled) {
    energyBalanceEnabled = enabled;
  }

  /**
   * Computes the bulk kinetic energy rate for a flowing stream.
   *
   * @param fluid equilibrium stream
   * @return kinetic power in watts
   */
  private double kineticPower(SystemInterface fluid) {
    double speed = fluid.getVolume("m3") / (Math.PI * insideDiameter * insideDiameter / 4.0);
    return 0.5 * fluid.getFlowRate("kg/sec") * speed * speed;
  }

  /**
   * Solves the steady-flow energy equation at the hydraulic outlet pressure.
   *
   * @param operations flash operations on the outlet fluid
   */
  private void balanceOutletEnergy(ThermodynamicOperations operations) {
    SystemInterface inlet = inStream.getThermoSystem();
    double available = inlet.getEnthalpy() + kineticPower(inlet)
        + inlet.getFlowRate("kg/sec") * 9.80665 * (inletElevation - outletElevation);
    double tolerance = 1.0e-6 + 1.0e-8 * Math.abs(available);
    // Predict the outlet temperature cheaply at fixed composition. Always verify phase stability and
    // the total energy residual after an equilibrium flash before accepting this single-phase shortcut.
    if (system.getNumberOfPhases() == 1) {
      double originalTemperature = system.getTemperature();
      for (int i = 0; i < 3; i++) {
        system.init(2);
        double residual = available - system.getEnthalpy() - kineticPower(system);
        double correction = residual / system.getCp();
        if (!Double.isFinite(correction) || Math.abs(correction) > 5.0 || system.getTemperature() + correction <= 0.0) {
          system.setTemperature(originalTemperature);
          break;
        }
        system.setTemperature(system.getTemperature() + correction);
        if (Math.abs(residual) <= tolerance || i == 2) {
          operations.TPflash();
          system.init(2);
          if (Math.abs(system.getEnthalpy() + kineticPower(system) - available) <= tolerance) {
            return;
          }
          break;
        }
      }
    }
    double kinetic = kineticPower(system);
    for (int i = 0; i < 10; i++) {
      operations.PHflash(available - kinetic);
      system.init(2);
      kinetic = kineticPower(system);
      if (Math.abs(system.getEnthalpy() + kinetic - available) <= tolerance) {
        return;
      }
    }
    throw new IllegalStateException("Outlet energy balance did not converge for pipe " + getName());
  }

  /**
   * Constructor for AdiabaticPipe.
   *
   * @param name name of pipe
   */
  public AdiabaticPipe(String name) {
    super(name);
    this.adiabatic = true;
  }

  /**
   * Constructor for AdiabaticPipe.
   *
   * @param name name of pipe
   * @param inStream input stream, must not be null
   * @throws IllegalArgumentException if {@code inStream} is null
   */
  public AdiabaticPipe(String name, StreamInterface inStream) {
    this(name);
    if (inStream == null) {
      throw new IllegalArgumentException("AdiabaticPipe '" + name + "' requires a non-null inlet stream");
    }
    this.inStream = inStream;
    outStream = inStream.clone();
  }

  /** {@inheritDoc} */
  @Override
  public PipelineElectricalDesign getElectricalDesign() {
    if (electricalDesign == null) {
      initElectricalDesign();
    }
    return electricalDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initElectricalDesign() {
    electricalDesign = new PipelineElectricalDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public PipelineInstrumentDesign getInstrumentDesign() {
    if (instrumentDesign == null) {
      initInstrumentDesign();
    }
    return instrumentDesign;
  }

  /** {@inheritDoc} */
  @Override
  public void initInstrumentDesign() {
    instrumentDesign = new PipelineInstrumentDesign(this);
  }

  /** {@inheritDoc} */
  @Override
  public void setLength(double length) {
    super.setLength(length);
  }

  /** {@inheritDoc} */
  @Override
  public double getLength() {
    return super.getLength();
  }

  /** {@inheritDoc} */
  @Override
  public void setDiameter(double diameter) {
    super.setDiameter(diameter);
    this.insideDiameter = diameter;
  }

  /** {@inheritDoc} */
  @Override
  public double getDiameter() {
    return insideDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeWallRoughness(double roughness) {
    super.setPipeWallRoughness(roughness);
    this.pipeWallRoughnessLocal = roughness;
  }

  /** {@inheritDoc} */
  @Override
  public double getPipeWallRoughness() {
    return pipeWallRoughnessLocal;
  }

  /** {@inheritDoc} */
  @Override
  public void setPipeSpecification(double nominalDiameter, String pipeSec) {
    pipeSpecification = pipeSec;
    insideDiameter = nominalDiameter / 1000.0;
    super.setDiameter(insideDiameter);
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletTemperature(double temperature) {
    setTemperature = true;
    this.temperatureOut = temperature;
  }

  /** {@inheritDoc} */
  @Override
  public void setOutletPressure(double pressure) {
    setPressureOut = true;
    this.pressureOut = pressure;
  }

  /**
   * Calculate the wall friction factor using the Haaland equation.
   *
   * @param reynoldsNumber the Reynolds number
   * @return the Darcy friction factor
   */
  public double calcWallFrictionFactor(double reynoldsNumber) {
    flowRegime = FrictionFactorCalculator.getFlowRegime(reynoldsNumber);
    return FrictionFactorCalculator.calcDarcyFrictionFactor(reynoldsNumber, getPipeWallRoughness() / insideDiameter);
  }

  /**
   * Calculate the outlet pressure based on friction and elevation losses.
   *
   * <p>
   * The method is phase-aware and selects the appropriate hydraulic model, accounting for:
   * </p>
   * <ul>
   * <li>Friction pressure loss (using effective length including fittings)</li>
   * <li>Elevation pressure change (hydrostatic head)</li>
   * </ul>
   *
   * <p>
   * For a <b>gas</b> phase the compressible general flow equation is used (P₁² − P₂² form). For an <b>incompressible
   * liquid</b> phase the Darcy-Weisbach equation is used:
   * </p>
   *
   * <pre>
   * ΔP_friction = f · (L_eff / D) · ρ · v² / 2
   * </pre>
   *
   * <p>
   * With <b>more than one phase</b> the total mass flow, the mixture density and the mixture viscosity are used, see
   * {@link HomogeneousPipeFlow}.
   * </p>
   *
   * <p>
   * Both models share the same Haaland friction factor and velocity/Reynolds evaluation, so results are consistent with
   * the Beggs and Brills single-phase limit. The effective length includes both physical pipe length and equivalent
   * length from fittings:
   * </p>
   *
   * <pre>
   * L_eff = L_physical + Σ(L/D)_i × D
   * </pre>
   *
   * @return the outlet pressure in bara, NaN when a gas or a mixture has no pressure left before the outlet, or zero or
   * negative when a liquid has none
   */
  public double calcPressureOut() {
    // Without flow there is no mixture to average, and the equations below give zero friction
    if (system.getNumberOfPhases() > 1 && system.getFlowRate("kg/sec") > 0.0) {
      return calcMixturePressureOut();
    }
    // Use effective length (physical + fittings equivalent length)
    double effectiveLength = getEffectiveLength();

    double area = Math.PI / 4.0 * Math.pow(insideDiameter, 2.0);
    velocity = system.getPhase(0).getTotalVolume() / area / 1.0e5;
    reynoldsNumber = velocity * insideDiameter / system.getPhase(0).getPhysicalProperties().getKinematicViscosity();
    frictionFactor = calcWallFrictionFactor(reynoldsNumber);

    double dp_gravity = system.getDensity("kg/m3") * neqsim.thermo.ThermodynamicConstantsInterface.gravity
        * (inletElevation - outletElevation);

    if (system.getPhase(0).getType() == PhaseType.GAS) {
      // Compressible general flow equation (P1^2 - P2^2 form) for gas.
      double dp = Math
          .pow(4.0 * system.getPhase(0).getNumberOfMolesInPhase() * system.getPhase(0).getMolarMass()
              / neqsim.thermo.ThermodynamicConstantsInterface.pi, 2.0)
          * frictionFactor * effectiveLength * system.getPhase(0).getZ()
          * neqsim.thermo.ThermodynamicConstantsInterface.R / system.getPhase(0).getMolarMass()
          * system.getTemperature() / Math.pow(insideDiameter, 5.0);
      return Math.sqrt(Math.pow(inletPressure * 1e5, 2.0) - dp) / 1.0e5 + dp_gravity / 1.0e5;
    }

    // Incompressible Darcy-Weisbach equation for liquid. Use the physical-properties density
    // (rather than the EOS molar volume) for both velocity and the friction term so the result is
    // consistent with the Beggs and Brills single-phase limit. Cubic EOS liquid volumes are
    // inaccurate for polar fluids (e.g. water), which would otherwise bias the velocity.
    double density = system.getPhase(0).getPhysicalProperties().getDensity();
    double massFlowRate = system.getFlowRate("kg/sec");
    velocity = massFlowRate / density / area;
    reynoldsNumber = velocity * insideDiameter / system.getPhase(0).getPhysicalProperties().getKinematicViscosity();
    frictionFactor = calcWallFrictionFactor(reynoldsNumber);
    double dpFriction = frictionFactor * effectiveLength / insideDiameter * density * velocity * velocity / 2.0;
    return (inletPressure * 1e5 - dpFriction + dp_gravity) / 1.0e5;
  }

  /**
   * Calculates the outlet pressure when more than one phase flows. Reading only the first phase would leave the other
   * phases out of the friction.
   *
   * @return the outlet pressure in bara, or NaN when the pipe has no pressure left before the outlet
   */
  private double calcMixturePressureOut() {
    double area = Math.PI / 4.0 * Math.pow(insideDiameter, 2.0);
    HomogeneousPipeFlow mixture = new HomogeneousPipeFlow(system);
    velocity = mixture.getVelocity(system.getPressure() * 1.0e5, area);
    reynoldsNumber = mixture.getReynoldsNumber(insideDiameter, area);
    frictionFactor = calcWallFrictionFactor(reynoldsNumber);
    return mixture.getOutletPressure(inletPressure * 1.0e5, frictionFactor, getEffectiveLength(), insideDiameter, area,
        outletElevation - inletElevation) / 1.0e5;
  }

  /**
   * Sets the calculated outlet pressure on the fluid, and stops when the pipe can not carry the flow.
   *
   * @param outletPressure calculated outlet pressure in bara
   * @throws IllegalStateException if no pressure is left before the outlet
   */
  private void acceptOutletPressure(double outletPressure) {
    if (!(outletPressure > 0.0)) {
      String reason = String.format(Locale.ROOT,
          "Pipe '%s' has no pressure left before the outlet. It can not carry %.4g kg/hr from %.4g bara. "
              + "Reduce the flow, raise the inlet pressure or use a larger diameter",
          getName(), system.getFlowRate("kg/hr"), inletPressure);
      throw new IllegalStateException(reason,
          new InvalidOutputException("AdiabaticPipe", "run", "outlet pressure", "is not positive: " + outletPressure));
    }
    system.setPressure(outletPressure);
  }

  /**
   * Calculate the flow rate required to achieve the specified outlet pressure.
   *
   * <p>
   * Checks the previous rate and tries local corrections before falling back to bisection.
   * </p>
   *
   * @return the calculated flow rate in the current system units
   */
  public double calcFlow() {
    double originalFlowRate = system.getFlowRate("kg/sec");
    // The previous solve writes its result back to the feed. Accept it only after checking the
    // hydraulic residual, so a repeated boundary does not drift as the bisection interval moves.
    double tolerance = 1.0e-9;
    double pressureTolerance = tolerance * Math.abs(inletPressure - pressureOut);
    if (originalFlowRate > 0 && tryPressureFlow(originalFlowRate, pressureTolerance)) {
      return system.getFlowRate("kg/sec");
    }
    if (originalFlowRate <= 0) {
      originalFlowRate = 1.0;
    }

    double flowLow = originalFlowRate * 0.001;
    double flowHigh = originalFlowRate * 100.0;

    double pOutLow = calcPressureOutAtFlow(flowLow);

    double pOutHigh = calcPressureOutAtFlow(flowHigh);

    int boundIter = 0;
    while (pOutLow < pressureOut && boundIter < 20) {
      flowLow /= 10.0;
      pOutLow = calcPressureOutAtFlow(flowLow);
      boundIter++;
    }

    boundIter = 0;
    while (pOutHigh > pressureOut && boundIter < 20) {
      flowHigh *= 10.0;
      pOutHigh = calcPressureOutAtFlow(flowHigh);
      boundIter++;
    }

    double flowMid = 0;
    double pOutMid = 0;
    int maxIter = 50;

    for (int i = 0; i < maxIter; i++) {
      flowMid = (flowLow + flowHigh) / 2.0;
      pOutMid = calcPressureOutAtFlow(flowMid);

      if (Math.abs(pOutMid - pressureOut) <= pressureTolerance) {
        break;
      }

      if (pOutMid > pressureOut) {
        flowLow = flowMid;
      } else {
        flowHigh = flowMid;
      }

      if (Math.abs(flowHigh - flowLow) / flowMid < tolerance) {
        break;
      }
    }

    return system.getFlowRate("kg/sec");
  }

  /**
   * Tries the incoming rate, then a few secant updates in squared flow. This approximates turbulent friction and avoids
   * repeated flashes over the whole bisection interval for small boundary changes. Fall back to bracketing when a trial
   * is infeasible or the pressure loss is dominated by elevation.
   *
   * @param rate positive incoming flow in kg/s
   * @param pressureTolerance maximum absolute pressure error in bar
   * @return true if the current fluid state satisfies the imposed pressure
   */
  private boolean tryPressureFlow(double rate, double pressureTolerance) {
    double previousSquare = 0.0;
    double previousPressure = inletPressure;
    for (int i = 0; i < 6; i++) {
      double pressure = calcPressureOutAtFlow(rate);
      if (Math.abs(pressure - pressureOut) <= pressureTolerance) {
        return true;
      }
      double square = rate * rate;
      if (!Double.isFinite(pressure) || pressure == previousPressure || pressure <= 0.0) {
        return false;
      }
      double nextSquare = square + (pressureOut - pressure) * (square - previousSquare) / (pressure - previousPressure);
      if (!Double.isFinite(nextSquare) || nextSquare < 0.01 * square || nextSquare > 100.0 * square) {
        return false;
      }
      previousSquare = square;
      previousPressure = pressure;
      rate = Math.sqrt(nextSquare);
    }
    return false;
  }

  /**
   * Calculates the outlet pressure for a trial flow. Setting a new flow resets the phase amounts of the fluid, so it is
   * flashed again. Without the flash each phase would hold the whole flow.
   *
   * @param flowRate trial flow in kg/s
   * @return the outlet pressure in bara as {@link #calcPressureOut()} gives it
   */
  private double calcPressureOutAtFlow(double flowRate) {
    system.setTotalFlowRate(flowRate, "kg/sec");
    new ThermodynamicOperations(system).TPflash();
    system.init(3);
    system.initPhysicalProperties();
    return calcPressureOut();
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    system = inStream.getThermoSystem().clone();
    inletPressure = system.getPressure();
    if (setTemperature) {
      system.setTemperature(this.temperatureOut);
    }

    double oldPressure = 0.0;
    int iter = 0;
    if (!setPressureOut) {
      do {
        iter++;
        oldPressure = system.getPressure();
        system.init(3);
        system.initPhysicalProperties();
        acceptOutletPressure(calcPressureOut());
      } while (Math.abs(system.getPressure() - oldPressure) > 1e-2 && iter < 25);
    } else {
      calcFlow();
      system.setPressure(pressureOut);
      system.init(3);
    }
    ThermodynamicOperations testOps = new ThermodynamicOperations(system);
    if (setPressureOut) {
      SystemInterface inletFluid = inStream.getThermoSystem();
      inletFluid.setTotalFlowRate(system.getFlowRate("kg/sec"), "kg/sec");
      // The new flow resets the phase amounts of the inlet fluid, so restore them.
      new ThermodynamicOperations(inletFluid).TPflash();
      inletFluid.initProperties();
    }

    if (energyBalanceEnabled && adiabatic && !setTemperature && system.getFlowRate("kg/sec") > 0.0) {
      balanceOutletEnergy(testOps);
    } else {
      testOps.TPflash();
    }

    // Calculate pressure drop
    pressureDrop = inletPressure - system.getPressure();

    outStream.setThermoSystem(system);
    outStream.setCalculationIdentifier(id);
    setCalculationIdentifier(id);
    logSinglePhaseModelWarning();
  }

  /**
   * Logs once when the pipe starts to hold gas and liquid. A pipe in a loop or a dynamic run is calculated many times,
   * so the message is not repeated before the pipe has been back to one phase.
   */
  private void logSinglePhaseModelWarning() {
    String warning = getSinglePhaseModelWarning();
    if (!warning.isEmpty() && !singlePhaseModelWarningLogged) {
      logger.warn(warning);
    }
    singlePhaseModelWarningLogged = !warning.isEmpty();
  }

  /**
   * Gets how much of a second phase the solved pipe holds. Gas and liquid are the two phases here: oil and water
   * without gas count as liquid.
   *
   * @return volume fraction of the smaller of gas and liquid, at the end of the pipe where it is largest. 0 when the
   * pipe has gas only or liquid only all the way, and 1 when all the fluid changes between liquid and gas
   */
  public double getSecondPhaseVolumeFraction() {
    if (inStream == null || outStream == null || inStream.getThermoSystem() == null
        || outStream.getThermoSystem() == null) {
      return 0.0;
    }
    SystemInterface inletFluid = inStream.getThermoSystem();
    SystemInterface outletFluid = outStream.getThermoSystem();
    double inletLiquid = liquidVolumeFraction(inletFluid);
    double outletLiquid = liquidVolumeFraction(outletFluid);
    double secondPhase = Math.max(Math.min(inletLiquid, 1.0 - inletLiquid), Math.min(outletLiquid, 1.0 - outletLiquid));
    if (secondPhase == 0.0 && inletLiquid != outletLiquid) {
      double densityRatio = inletFluid.getDensity() / outletFluid.getDensity();
      return Math.max(densityRatio, 1.0 / densityRatio) > PHASE_CHANGE_DENSITY_RATIO ? 1.0 : 0.0;
    }
    return secondPhase;
  }

  /**
   * Explains why the result is not reliable when the solved pipe holds both gas and liquid.
   *
   * @return one sentence with the reason and one with the advice, or an empty text when the pipe has one phase
   */
  public String getSinglePhaseModelWarning() {
    if (getSecondPhaseVolumeFraction() == 0.0) {
      return "";
    }
    return String.format(Locale.ROOT,
        "Pipe '%s' has gas and liquid: %.3g vol%% liquid at the inlet and %.3g vol%% at the outlet. "
            + "%s is a model for one phase and leaves out slip and flow regime, so its pressure drop is not reliable. "
            + "Use PipeBeggsAndBrills",
        getName(), 100.0 * liquidVolumeFraction(inStream.getThermoSystem()),
        100.0 * liquidVolumeFraction(outStream.getThermoSystem()), getClass().getSimpleName());
  }

  /**
   * Gets the volume fraction of everything that is not gas.
   *
   * @param fluid flashed fluid
   * @return liquid volume fraction between 0 and 1
   */
  private static double liquidVolumeFraction(SystemInterface fluid) {
    double gas = 0.0;
    double liquid = 0.0;
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      double volume = fluid.getPhase(i).getTotalVolume();
      if (fluid.getPhase(i).getType() == PhaseType.GAS) {
        gas += volume;
      } else {
        liquid += volume;
      }
    }
    // Adding a zero volume keeps exactly 0 or 1 for a fluid with one phase
    return gas == 0.0 ? 1.0 : liquid / (gas + liquid);
  }

  /**
   * Executes a quasi-steady transient step.
   *
   * <p>
   * {@code AdiabaticPipe} is a lightweight algebraic pressure-drop model and does not create the distributed
   * {@link FlowSystemInterface} used by {@link Pipeline#runTransient(double, UUID)}. Re-evaluating the pipe at the
   * current inlet conditions lets it participate safely in a dynamic {@code ProcessSystem}; line-pack and wave
   * propagation require a dedicated transient pipeline model.
   * </p>
   *
   * @param dt time step in seconds
   * @param id calculation identifier
   */
  @Override
  public void runTransient(double dt, UUID id) {
    boolean alreadyEvaluatedForStep = id != null && id.equals(getCalculationIdentifier());
    run(id);
    if (!alreadyEvaluatedForStep) {
      increaseTime(dt);
    }
  }

  /** Stable across serialization, including lazy initialization for older process files. */
  private UUID transientStateIdentity;

  /** {@inheritDoc} */
  @Override
  public String getTransientStateIdentity() {
    if (transientStateIdentity == null) {
      transientStateIdentity = UUID.randomUUID();
    }
    return "equipment:adiabatic-pipe:" + transientStateIdentity;
  }

  /** {@inheritDoc} */
  @Override
  public String getTransientStateCoverageIssue() {
    if (getClass() != AdiabaticPipe.class) {
      return "pipe subclass must extend the snapshot for subclass-owned mutable state";
    }
    String issue = getBaseTransientStateCoverageIssue();
    if (issue != null) {
      return issue;
    }
    if (getNumberOfFittings() != 0 || hasPipelineConstraintState()) {
      return "pipe fittings, capacity constraints and thermowells require separate state coverage";
    }
    if (!(inStream instanceof Stream) || !(outStream instanceof Stream)) {
      return "pipe requires concrete inlet and outlet streams";
    }
    for (StreamInterface port : new StreamInterface[] {inStream, outStream}) {
      issue = ((Stream) port).getTransientStateCoverageIssue();
      if (issue != null) {
        return "pipe stream " + port.getName() + ": " + issue;
      }
    }
    if (inStream.getThermoSystem() == outStream.getThermoSystem()) {
      return "pipe inlet and outlet must have independent fluid states";
    }
    if (system != null && system != outStream.getThermoSystem()) {
      return "pipe calculation state is detached from the outlet";
    }
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public TransientState captureTransientState() {
    String issue = getTransientStateCoverageIssue();
    if (issue != null) {
      throw new IllegalStateException("Cannot capture pipe '" + getName() + "': " + issue);
    }
    return new TransientState(this);
  }

  /** {@inheritDoc} */
  @Override
  public void restoreTransientState(TransientState snapshot) {
    if (!getTransientStateIdentity().equals(snapshot.owner)) {
      throw new IllegalArgumentException("Transient snapshot belongs to another pipe");
    }
    if (!(inStream instanceof Stream) || !(outStream instanceof Stream)
        || !snapshot.inletId.equals(((Stream) inStream).getTransientStateIdentity())
        || !snapshot.outletId.equals(((Stream) outStream).getTransientStateIdentity())) {
      throw new IllegalStateException("Pipe connections changed during the trial");
    }
    restoreBaseTransientState(snapshot.base);
    ((Stream) inStream).restoreTransientState(snapshot.inlet);
    ((Stream) outStream).restoreTransientState(snapshot.outlet);
    system = snapshot.initialized ? outStream.getThermoSystem() : null;
    inletPressure = snapshot.inletPressure;
    temperatureOut = snapshot.temperatureOut;
    pressureOut = snapshot.pressureOut;
    dH = snapshot.dH;
    length = snapshot.length;
    diameter = snapshot.diameter;
    insideDiameter = snapshot.insideDiameter;
    roughness = snapshot.roughness;
    pipeWallRoughnessLocal = snapshot.pipeWallRoughnessLocal;
    elevation = snapshot.elevation;
    inletElevation = snapshot.inletElevation;
    outletElevation = snapshot.outletElevation;
    angle = snapshot.angle;
    pressureDrop = snapshot.pressureDrop;
    velocity = snapshot.velocity;
    reynoldsNumber = snapshot.reynoldsNumber;
    frictionFactor = snapshot.frictionFactor;
    setTemperature = snapshot.setTemperature;
    energyBalanceEnabled = snapshot.energyBalanceEnabled;
    setPressureOut = snapshot.setPressureOut;
    adiabatic = snapshot.adiabatic;
    useFittings = snapshot.useFittings;
    singlePhaseModelWarningLogged = snapshot.singlePhaseModelWarningLogged;
    pipeSpecification = snapshot.pipeSpecification;
    flowRegime = snapshot.flowRegime;
  }

  /**
   * Checkpoint of a fixed-topology algebraic pipe. Specifying delivery pressure changes the inlet flow, so both stream
   * states are required even when the feed is not registered separately.
   */
  public static final class TransientState implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String owner;
    private final ProcessEquipmentTransientState base;
    private final String inletId;
    private final String outletId;
    private final Stream.TransientState inlet;
    private final Stream.TransientState outlet;
    private final boolean initialized;
    private final double inletPressure;
    private final double temperatureOut;
    private final double pressureOut;
    private final double dH;
    private final double length;
    private final double diameter;
    private final double insideDiameter;
    private final double roughness;
    private final double pipeWallRoughnessLocal;
    private final double elevation;
    private final double inletElevation;
    private final double outletElevation;
    private final double angle;
    private final double pressureDrop;
    private final double velocity;
    private final double reynoldsNumber;
    private final double frictionFactor;
    private final boolean setTemperature;
    private final boolean energyBalanceEnabled;
    private final boolean setPressureOut;
    private final boolean adiabatic;
    private final boolean useFittings;
    private final boolean singlePhaseModelWarningLogged;
    private final String pipeSpecification;
    private final String flowRegime;

    /**
     * Captures the live specifications independently of the last hydraulic solution.
     *
     * @param source pipe with verified coverage
     */
    private TransientState(AdiabaticPipe source) {
      owner = source.getTransientStateIdentity();
      base = source.captureBaseTransientState();
      inletId = ((Stream) source.inStream).getTransientStateIdentity();
      outletId = ((Stream) source.outStream).getTransientStateIdentity();
      inlet = ((Stream) source.inStream).captureTransientState();
      outlet = ((Stream) source.outStream).captureTransientState();
      initialized = source.system != null;
      inletPressure = source.inletPressure;
      temperatureOut = source.temperatureOut;
      pressureOut = source.pressureOut;
      dH = source.dH;
      length = source.length;
      diameter = source.diameter;
      insideDiameter = source.insideDiameter;
      roughness = source.roughness;
      pipeWallRoughnessLocal = source.pipeWallRoughnessLocal;
      elevation = source.elevation;
      inletElevation = source.inletElevation;
      outletElevation = source.outletElevation;
      angle = source.angle;
      pressureDrop = source.pressureDrop;
      velocity = source.velocity;
      reynoldsNumber = source.reynoldsNumber;
      frictionFactor = source.frictionFactor;
      setTemperature = source.setTemperature;
      energyBalanceEnabled = source.energyBalanceEnabled;
      setPressureOut = source.setPressureOut;
      adiabatic = source.adiabatic;
      useFittings = source.useFittings;
      singlePhaseModelWarningLogged = source.singlePhaseModelWarningLogged;
      pipeSpecification = source.pipeSpecification;
      flowRegime = source.flowRegime;
    }
  }

  /** {@inheritDoc} */
  @Override
  public FlowSystemInterface getPipe() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public void setInitialFlowPattern(String flowPattern) {
    // Not applicable for single-phase adiabatic pipe
  }

  /** {@inheritDoc} */
  @Override
  public double getPressureDrop() {
    return pressureDrop;
  }

  /** {@inheritDoc} */
  @Override
  public String getFlowRegime() {
    return flowRegime;
  }

  /** {@inheritDoc} */
  @Override
  public double getVelocity() {
    return velocity;
  }

  /** {@inheritDoc} */
  @Override
  public double getReynoldsNumber() {
    return reynoldsNumber;
  }

  /** {@inheritDoc} */
  @Override
  public double getFrictionFactor() {
    return frictionFactor;
  }

  // ============================================================================
  // Flow-Induced Vibration (FIV) Calculations
  // ============================================================================

  /** Support arrangement for FIV calculations. */
  private String supportArrangement = "Medium stiff";

  /** Maximum design velocity in m/s. */
  private double maxDesignVelocity = 20.0;

  /** Maximum design LOF value. */
  private double maxDesignLOF = 1.0;

  /** Maximum design FRMS value. */
  private double maxDesignFRMS = 500.0;

  /**
   * Rhone-Poulenc velocity calculator. When non-null, maximum velocity is determined from the Rhone-Poulenc curves
   * instead of API RP 14E.
   */
  private RhonePoulencVelocity rhonePoulencVelocity = null;

  /** Wall thickness in meters. */
  private double pipeWallThickness = 0.01;

  /** Flag indicating if pipe has been auto-sized. */
  private boolean autoSized = false;

  /**
   * Get support arrangement for FIV calculations.
   *
   * @return support arrangement (Stiff, Medium stiff, Medium, Flexible)
   */
  public String getSupportArrangement() {
    return supportArrangement;
  }

  /**
   * Set support arrangement for FIV calculations.
   *
   * @param arrangement support arrangement (Stiff, Medium stiff, Medium, Flexible)
   */
  public void setSupportArrangement(String arrangement) {
    this.supportArrangement = arrangement;
  }

  /**
   * Enable Rhone-Poulenc maximum velocity calculation for gas pipes.
   *
   * <p>
   * When enabled, the maximum allowable velocity is determined from the Rhone-Poulenc curves instead of the API RP 14E
   * erosional velocity. The Rhone-Poulenc method uses a power-law correlation between gas density and maximum velocity,
   * with service-type-dependent constants.
   * </p>
   *
   * @param serviceType the gas service type (NON_CORROSIVE_GAS or CORROSIVE_GAS)
   */
  public void setRhonePoulencServiceType(RhonePoulencVelocity.ServiceType serviceType) {
    this.rhonePoulencVelocity = new RhonePoulencVelocity(serviceType);
  }

  /**
   * Enable Rhone-Poulenc maximum velocity calculation with default non-corrosive gas settings.
   *
   * <p>
   * Equivalent to calling {@code setRhonePoulencServiceType(ServiceType.NON_CORROSIVE_GAS)}.
   * </p>
   */
  public void useRhonePoulencVelocity() {
    this.rhonePoulencVelocity = new RhonePoulencVelocity(RhonePoulencVelocity.ServiceType.NON_CORROSIVE_GAS);
  }

  /**
   * Enable Rhone-Poulenc maximum velocity calculation using tabulated data with log-log interpolation for higher
   * accuracy.
   *
   * @param serviceType the gas service type
   * @param useInterpolation true to use tabulated interpolation, false for power-law formula
   */
  public void setRhonePoulencServiceType(RhonePoulencVelocity.ServiceType serviceType, boolean useInterpolation) {
    this.rhonePoulencVelocity = new RhonePoulencVelocity(serviceType);
    this.rhonePoulencVelocity.setUseInterpolation(useInterpolation);
  }

  /**
   * Disable Rhone-Poulenc maximum velocity and revert to API RP 14E erosional velocity.
   */
  public void disableRhonePoulencVelocity() {
    this.rhonePoulencVelocity = null;
  }

  /**
   * Check if Rhone-Poulenc maximum velocity is enabled.
   *
   * @return true if Rhone-Poulenc method is active
   */
  public boolean isRhonePoulencEnabled() {
    return rhonePoulencVelocity != null;
  }

  /**
   * Get the Rhone-Poulenc velocity calculator, or null if not enabled.
   *
   * @return the RhonePoulencVelocity calculator or null
   */
  public RhonePoulencVelocity getRhonePoulencCalculator() {
    return rhonePoulencVelocity;
  }

  /**
   * Calculate the maximum allowable gas velocity using the Rhone-Poulenc curves.
   *
   * <p>
   * This method uses the current gas density from the simulation to look up the maximum velocity from the Rhone-Poulenc
   * correlation. If Rhone-Poulenc is not enabled, this returns 0.0.
   * </p>
   *
   * @return maximum allowable velocity in m/s, or 0.0 if not enabled or density unavailable
   */
  public double getRhonePoulencMaxVelocity() {
    if (rhonePoulencVelocity == null) {
      return 0.0;
    }
    double density = getGasDensityForVelocity();
    if (density <= 0) {
      return 0.0;
    }
    return rhonePoulencVelocity.getMaxVelocity(density);
  }

  /**
   * Get the effective maximum allowable velocity using the currently configured method.
   *
   * <p>
   * Returns Rhone-Poulenc max velocity if enabled, otherwise the API RP 14E erosional velocity.
   * </p>
   *
   * @return maximum allowable velocity in m/s
   */
  public double getMaxAllowableVelocity() {
    if (rhonePoulencVelocity != null) {
      double rpVel = getRhonePoulencMaxVelocity();
      return rpVel > 0 ? rpVel : getErosionalVelocity();
    }
    return getErosionalVelocity();
  }

  /**
   * Get the name of the currently active maximum velocity method.
   *
   * @return "RHONE_POULENC" or "API_RP_14E"
   */
  public String getMaxVelocityMethod() {
    return rhonePoulencVelocity != null ? "RHONE_POULENC" : "API_RP_14E";
  }

  /**
   * Get the gas density used for velocity calculations.
   *
   * @return gas density in kg/m3, or 0.0 if unavailable
   */
  private double getGasDensityForVelocity() {
    if (system != null) {
      return system.getDensity("kg/m3");
    }
    if (inStream != null && inStream.getFluid() != null) {
      return inStream.getFluid().getDensity("kg/m3");
    }
    return 0.0;
  }

  /**
   * Set pipe wall thickness.
   *
   * @param thickness wall thickness in meters
   */
  public void setPipeWallThickness(double thickness) {
    this.pipeWallThickness = thickness;
  }

  /**
   * Get pipe wall thickness.
   *
   * @return wall thickness in meters
   */
  public double getPipeWallThickness() {
    return pipeWallThickness;
  }

  /**
   * Calculate erosional velocity per API RP 14E.
   *
   * @param cFactor erosional C-factor (typically 100-150)
   * @return erosional velocity in m/s
   */
  public double getErosionalVelocity(double cFactor) {
    if (system == null && inStream != null) {
      double density = inStream.getFluid().getDensity("kg/m3");
      return density > 0 ? cFactor / Math.sqrt(density) : 0.0;
    }
    if (system != null) {
      double density = system.getDensity("kg/m3");
      return density > 0 ? cFactor / Math.sqrt(density) : 0.0;
    }
    return 0.0;
  }

  /**
   * Calculate erosional velocity with default C-factor of 100.
   *
   * @return erosional velocity in m/s
   */
  public double getErosionalVelocity() {
    return getErosionalVelocity(100.0);
  }

  /**
   * Get the mixture velocity in m/s.
   *
   * @return mixture velocity in m/s
   */
  public double getMixtureVelocity() {
    return velocity;
  }

  /**
   * Calculate Likelihood of Failure (LOF) for flow-induced vibration.
   *
   * <p>
   * LOF interpretation:
   * </p>
   * <ul>
   * <li>&lt; 0.5: Low risk - acceptable</li>
   * <li>0.5 - 1.0: Medium risk - monitoring recommended</li>
   * <li>&gt; 1.0: High risk - design review required</li>
   * </ul>
   *
   * @return LOF value (dimensionless)
   */
  public double calculateLOF() {
    double mixVelocity = getMixtureVelocity();
    if (mixVelocity <= 0 || Double.isNaN(mixVelocity)) {
      return Double.NaN;
    }

    // Get mixture density in kg/m³
    double densityKgM3;
    if (system != null) {
      densityKgM3 = system.getDensity("kg/m3");
    } else if (inStream != null && inStream.getFluid() != null) {
      densityKgM3 = inStream.getFluid().getDensity("kg/m3");
    } else {
      return Double.NaN;
    }

    // For single-phase adiabatic pipe, assume GVF = 1.0 (gas)
    double GVF = 1.0;

    // Calculate flow velocity factor (FVF) for gas
    double FVF = 1.0;
    if (GVF > 0.99) {
      double viscosity = 0.001;
      if (system != null) {
        try {
          viscosity = system.getViscosity("kg/msec");
        } catch (Exception e) {
          // Use default
        }
      }
      FVF = Math.sqrt(viscosity / 0.001);
    }

    // External diameter in mm
    double outerDiameter = (insideDiameter + 2 * pipeWallThickness) * 1000.0;

    // Wall thickness in mm
    double wallThicknessMM = pipeWallThickness * 1000.0;
    if (wallThicknessMM < 1.0) {
      wallThicknessMM = outerDiameter * 0.05;
    }

    // Support arrangement coefficients
    double alpha;
    double beta;
    if ("Stiff".equals(supportArrangement)) {
      alpha = 446187 + 646 * outerDiameter + 9.17E-4 * outerDiameter * outerDiameter * outerDiameter;
      beta = 0.1 * Math.log(outerDiameter) - 1.3739;
    } else if ("Medium stiff".equals(supportArrangement)) {
      alpha = 283921 + 370 * outerDiameter;
      beta = 0.1106 * Math.log(outerDiameter) - 1.501;
    } else if ("Medium".equals(supportArrangement)) {
      alpha = 150412 + 209 * outerDiameter;
      beta = 0.0815 * Math.log(outerDiameter) - 1.3269;
    } else {
      // Flexible
      alpha = 41.21 * Math.log(outerDiameter) + 49397;
      beta = 0.0815 * Math.log(outerDiameter) - 1.3842;
    }

    double diameterOverThickness = outerDiameter / wallThicknessMM;
    double Fv = alpha * Math.pow(diameterOverThickness, beta);

    return densityKgM3 * mixVelocity * mixVelocity * FVF / Fv;
  }

  /**
   * Calculate Flow-induced vibration RMS (FRMS).
   *
   * @return FRMS value
   */
  public double calculateFRMS() {
    return calculateFRMS(6.7);
  }

  /**
   * Calculate Flow-induced vibration RMS (FRMS) with specified constant.
   *
   * @param frmsConstant FRMS constant (typically 6.7)
   * @return FRMS value
   */
  public double calculateFRMS(double frmsConstant) {
    double mixVelocity = getMixtureVelocity();
    if (mixVelocity <= 0 || Double.isNaN(mixVelocity)) {
      return Double.NaN;
    }

    // For gas-only, GVF = 1.0, so C factor is low
    double GVF = 1.0;
    double C = Math.min(Math.min(1, 5 * (1 - GVF)), 5 * GVF) * frmsConstant;

    // Get density
    double density;
    if (system != null) {
      density = system.getDensity("kg/m3");
    } else if (inStream != null && inStream.getFluid() != null) {
      density = inStream.getFluid().getDensity("kg/m3");
    } else {
      return Double.NaN;
    }

    return C * Math.pow(insideDiameter, 1.6) * Math.pow(density, 0.6) * Math.pow(mixVelocity, 1.2);
  }

  /**
   * Get comprehensive FIV analysis results as a map.
   *
   * @return map containing all FIV analysis results
   */
  public java.util.Map<String, Object> getFIVAnalysis() {
    java.util.Map<String, Object> result = new java.util.LinkedHashMap<String, Object>();

    result.put("supportArrangement", supportArrangement);
    result.put("mixtureVelocity_m_s", getMixtureVelocity());
    result.put("erosionalVelocity_m_s", getErosionalVelocity());
    result.put("velocityRatio",
        getErosionalVelocity() > 0 ? getMixtureVelocity() / getErosionalVelocity() : Double.NaN);

    // Rhone-Poulenc max velocity (if enabled)
    result.put("maxVelocityMethod", getMaxVelocityMethod());
    result.put("maxAllowableVelocity_m_s", getMaxAllowableVelocity());
    if (rhonePoulencVelocity != null) {
      result.put("rhonePoulencMaxVelocity_m_s", getRhonePoulencMaxVelocity());
      result.put("rhonePoulencServiceType", rhonePoulencVelocity.getServiceType().name());
      double rpMaxVel = getRhonePoulencMaxVelocity();
      result.put("rhonePoulencVelocityRatio", rpMaxVel > 0 ? getMixtureVelocity() / rpMaxVel : Double.NaN);
    }

    double lof = calculateLOF();
    result.put("LOF", lof);
    if (Double.isNaN(lof)) {
      result.put("LOF_risk", "UNKNOWN");
    } else if (lof < 0.5) {
      result.put("LOF_risk", "LOW");
    } else if (lof < 1.0) {
      result.put("LOF_risk", "MEDIUM");
    } else {
      result.put("LOF_risk", "HIGH");
    }

    result.put("FRMS", calculateFRMS());

    return result;
  }

  /**
   * Get FIV analysis as JSON string.
   *
   * @return JSON string with FIV analysis
   */
  public String getFIVAnalysisJson() {
    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create()
        .toJson(getFIVAnalysis());
  }

  /**
   * Set maximum design velocity for capacity constraints.
   *
   * @param maxVelocity maximum velocity in m/s
   */
  public void setMaxDesignVelocity(double maxVelocity) {
    this.maxDesignVelocity = maxVelocity;
    updateDesignValue("velocity", maxVelocity);
  }

  /**
   * Set maximum design LOF for capacity constraints.
   *
   * @param maxLOF maximum LOF value
   */
  public void setMaxDesignLOF(double maxLOF) {
    this.maxDesignLOF = maxLOF;
    updateDesignValue("LOF", maxLOF);
  }

  /**
   * Set maximum design FRMS for capacity constraints.
   *
   * @param maxFRMS maximum FRMS value
   */
  public void setMaxDesignFRMS(double maxFRMS) {
    this.maxDesignFRMS = maxFRMS;
    updateDesignValue("FRMS", maxFRMS);
  }

  /**
   * Override parent's capacity constraint initialization to add FIV/FRMS constraints.
   */
  @Override
  protected void initializeCapacityConstraints() {
    // Velocity constraint (SOFT limit - uses Rhone-Poulenc if enabled, else erosional)
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("velocity", "m/s",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignVelocity)
        .setMaxValue(getMaxAllowableVelocity()).setWarningThreshold(0.9)
        .setDescription("Velocity vs " + getMaxVelocityMethod() + " limit")
        .setValueSupplier(() -> getMixtureVelocity()));

    // LOF (Likelihood of Failure) - FIV constraint
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("LOF", "-",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignLOF)
        .setMaxValue(1.5).setWarningThreshold(0.5).setDescription("LOF for flow-induced vibration (>1.0 = high risk)")
        .setValueSupplier(() -> calculateLOF()));

    // FRMS (Flow-induced vibration RMS)
    addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("FRMS", "-",
        neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.SOFT).setDesignValue(maxDesignFRMS)
        .setMaxValue(750.0).setWarningThreshold(0.8).setDescription("FRMS vibration intensity")
        .setValueSupplier(() -> calculateFRMS()));

    // Volume flow constraint from mechanical design
    if (getMechanicalDesign() != null && getMechanicalDesign().maxDesignVolumeFlow > 0) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("volumeFlow", "m3/hr",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
          .setDesignValue(getMechanicalDesign().maxDesignVolumeFlow).setWarningThreshold(0.9)
          .setDescription("Volume flow vs mechanical design limit")
          .setValueSupplier(() -> getOutletStream() != null ? getOutletStream().getFlowRate("m3/hr") : 0.0));
    }

    // Pressure drop constraint
    if (getMechanicalDesign() != null && getMechanicalDesign().maxDesignPressureDrop > 0) {
      addCapacityConstraint(new neqsim.process.equipment.capacity.CapacityConstraint("pressureDrop", "bar",
          neqsim.process.equipment.capacity.CapacityConstraint.ConstraintType.DESIGN)
          .setDesignValue(getMechanicalDesign().maxDesignPressureDrop).setWarningThreshold(0.9)
          .setDescription("Pressure drop vs mechanical design limit").setValueSupplier(() -> getPressureDrop()));
    }
  }

  // ============================================================================
  // AutoSizeable Implementation
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public void autoSize(double safetyFactor) {
    if (inStream == null) {
      throw new IllegalStateException("Cannot auto-size pipeline without inlet stream");
    }

    // Run to establish operating conditions
    run();

    // Calculate optimal diameter based on velocity criteria
    double volumetricFlowRate = inStream.getFluid().getFlowRate("m3/sec");

    // Handle zero flow case - use minimum default diameter
    if (Double.isNaN(volumetricFlowRate) || volumetricFlowRate <= 0) {
      // For zero-flow pipe, set reasonable minimum design values
      double minDesignDiameter = 0.0254 * 2.0; // 2 inch minimum
      setDiameter(minDesignDiameter);
      setPipeWallThickness(minDesignDiameter * 0.05);

      // Set minimum design values for capacity tracking
      getMechanicalDesign().maxDesignVelocity = 10.0 * safetyFactor; // 10 m/s default
      getMechanicalDesign().maxDesignVolumeFlow = 100.0 * safetyFactor; // 100 m3/hr default
      getMechanicalDesign().maxDesignPressureDrop = 1.0; // 1 bar default

      // Clear and reinitialize capacity constraints with new design values
      clearCapacityConstraints();
      initializeCapacityConstraints();

      autoSized = true;
      return;
    }

    // Target velocity depends on fluid type (gas vs liquid)
    double targetVelocity;
    if (inStream.getFluid().hasPhaseType("gas") && !inStream.getFluid().hasPhaseType("oil")
        && !inStream.getFluid().hasPhaseType("aqueous")) {
      // Gas pipeline - typical 15-20 m/s
      targetVelocity = 15.0 / safetyFactor;
    } else if (!inStream.getFluid().hasPhaseType("gas")) {
      // Liquid pipeline - typical 2-3 m/s
      targetVelocity = 2.5 / safetyFactor;
    } else {
      // Multiphase - use mixture velocity approach
      targetVelocity = 8.0 / safetyFactor;
    }

    // Calculate required diameter: D = sqrt(4 * Q / (pi * v))
    double requiredDiameter = Math.sqrt(4.0 * volumetricFlowRate / (Math.PI * targetVelocity));

    // Apply safety factor to diameter
    double designDiameter = requiredDiameter * Math.sqrt(safetyFactor);

    // Round up to nearest standard pipe size (in inches)
    double diameterInches = designDiameter / 0.0254;
    double standardDiameter = selectStandardPipeSize(diameterInches);

    // Set the diameter
    setDiameter(standardDiameter * 0.0254);

    // Estimate wall thickness (5% of OD is typical)
    setPipeWallThickness(standardDiameter * 0.0254 * 0.05);

    // Re-run to update calculations with new diameter
    run();

    // Set design values for capacity constraints (with guards for NaN/invalid
    // values)
    try {
      double currentVelocity = getVelocity();
      double currentVolumeFlow = outStream != null ? outStream.getFlowRate("m3/hr") : 0.0;
      double currentPressureDrop = getPressureDrop();

      // Set default values if current values are invalid
      if (Double.isNaN(currentVelocity) || currentVelocity <= 0) {
        currentVelocity = 10.0; // Default 10 m/s
      }
      if (Double.isNaN(currentVolumeFlow) || currentVolumeFlow <= 0) {
        currentVolumeFlow = 100.0; // Default 100 m3/hr
      }

      getMechanicalDesign().maxDesignVelocity = currentVelocity * safetyFactor;
      getMechanicalDesign().maxDesignVolumeFlow = currentVolumeFlow * safetyFactor;
      if (!Double.isNaN(currentPressureDrop) && currentPressureDrop > 0) {
        getMechanicalDesign().maxDesignPressureDrop = currentPressureDrop * safetyFactor;
      }

      // Clear and reinitialize capacity constraints with new design values
      clearCapacityConstraints();
      initializeCapacityConstraints();
    } catch (Exception e) {
      // Silently continue if we can't calculate design values
      // The pipeline was still sized, just without constraint design values
    }

    autoSized = true;
  }

  /**
   * Selects standard pipe nominal diameter based on calculated diameter.
   *
   * @param calculatedDiameterInches calculated inside diameter in inches
   * @return nearest standard pipe nominal diameter in inches
   */
  private double selectStandardPipeSize(double calculatedDiameterInches) {
    double[] standardSizes = {0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0,
        20.0, 24.0, 30.0, 36.0, 42.0, 48.0};

    for (double size : standardSizes) {
      if (size >= calculatedDiameterInches) {
        return size;
      }
    }
    return Math.ceil(calculatedDiameterInches / 6.0) * 6.0;
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize() {
    autoSize(1.2);
  }

  /** {@inheritDoc} */
  @Override
  public void autoSize(String company, String trDocument) {
    double safetyFactor = 1.2;
    if ("Equinor".equalsIgnoreCase(company)) {
      safetyFactor = 1.25;
    }
    autoSize(safetyFactor);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isAutoSized() {
    return autoSized;
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReport() {
    StringBuilder report = new StringBuilder();
    report.append("AdiabaticPipe Sizing Report for: ").append(getName()).append("\n");
    report.append("=========================================\n");
    report.append("Auto-sized: ").append(autoSized).append("\n");

    if (inStream != null) {
      report.append("\nOperating Conditions:\n");
      report.append(String.format("  Inlet Pressure: %.2f bara\n", inletPressure));
      report.append(String.format("  Outlet Pressure: %.2f bara\n", pressureOut));
      report.append(String.format("  Pressure Drop: %.2f bar\n", pressureDrop));
      report.append(String.format("  Flow Rate: %.2f kg/hr\n", inStream.getFlowRate("kg/hr")));
    }

    report.append("\nGeometry:\n");
    report.append(
        String.format("  Inside Diameter: %.1f mm (%.2f inch)\n", insideDiameter * 1000, insideDiameter / 0.0254));
    report.append(String.format("  Wall Thickness: %.1f mm\n", pipeWallThickness * 1000));
    report.append(String.format("  Length: %.1f m\n", getLength()));

    report.append("\nFlow Characteristics:\n");
    report.append(String.format("  Velocity: %.2f m/s\n", velocity));
    report.append(String.format("  Erosional Velocity (API RP 14E): %.2f m/s\n", getErosionalVelocity()));
    if (rhonePoulencVelocity != null) {
      report.append(String.format("  Rhone-Poulenc Max Velocity: %.2f m/s (%s)\n", getRhonePoulencMaxVelocity(),
          rhonePoulencVelocity.getServiceType().name()));
    }
    report.append(
        String.format("  Max Allowable Velocity (%s): %.2f m/s\n", getMaxVelocityMethod(), getMaxAllowableVelocity()));
    report.append(String.format("  Flow Regime: %s\n", flowRegime));
    report.append(String.format("  Reynolds Number: %.0f\n", reynoldsNumber));

    report.append("\nFIV Analysis:\n");
    report.append(String.format("  Support Arrangement: %s\n", supportArrangement));
    report.append(String.format("  LOF: %.4f\n", calculateLOF()));
    report.append(String.format("  FRMS: %.2f\n", calculateFRMS()));

    return report.toString();
  }

  /** {@inheritDoc} */
  @Override
  public String getSizingReportJson() {
    java.util.Map<String, Object> reportData = new java.util.LinkedHashMap<String, Object>();

    reportData.put("equipmentName", getName());
    reportData.put("equipmentType", "AdiabaticPipe");
    reportData.put("autoSized", autoSized);

    if (inStream != null) {
      java.util.Map<String, Object> operating = new java.util.LinkedHashMap<String, Object>();
      operating.put("inletPressure_bara", inletPressure);
      operating.put("outletPressure_bara", pressureOut);
      operating.put("pressureDrop_bar", pressureDrop);
      operating.put("flowRate_kghr", inStream.getFlowRate("kg/hr"));
      reportData.put("operatingConditions", operating);

      java.util.Map<String, Object> geometry = new java.util.LinkedHashMap<String, Object>();
      geometry.put("insideDiameter_mm", insideDiameter * 1000);
      geometry.put("insideDiameter_inch", insideDiameter / 0.0254);
      geometry.put("wallThickness_mm", pipeWallThickness * 1000);
      geometry.put("length_m", getLength());
      reportData.put("geometry", geometry);

      java.util.Map<String, Object> velocities = new java.util.LinkedHashMap<String, Object>();
      velocities.put("velocity_ms", velocity);
      velocities.put("erosionalVelocity_ms", getErosionalVelocity());
      velocities.put("maxAllowableVelocity_ms", getMaxAllowableVelocity());
      velocities.put("maxVelocityMethod", getMaxVelocityMethod());
      if (rhonePoulencVelocity != null) {
        velocities.put("rhonePoulencMaxVelocity_ms", getRhonePoulencMaxVelocity());
        velocities.put("rhonePoulencServiceType", rhonePoulencVelocity.getServiceType().name());
      }
      reportData.put("velocities", velocities);

      reportData.put("fivAnalysis", getFIVAnalysis());
    }

    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(reportData);
  }

  /**
   * Main method for testing.
   *
   * @param name command line arguments
   */
  @ExcludeFromJacocoGeneratedReport
  public static void main(String[] name) {
    neqsim.thermo.system.SystemInterface testSystem = new neqsim.thermo.system.SystemSrkEos((273.15 + 5.0), 220.00);
    testSystem.addComponent("methane", 24.0, "MSm^3/day");
    testSystem.createDatabase(true);
    testSystem.setMixingRule(2);
    testSystem.init(0);

    Stream stream_1 = new Stream("Stream1", testSystem);

    AdiabaticPipe pipe = new AdiabaticPipe("pipe1", stream_1);
    pipe.setLength(700000.0);
    pipe.setDiameter(0.7112);
    pipe.setPipeWallRoughness(5e-6);
    pipe.setOutPressure(112.0);

    neqsim.process.processmodel.ProcessSystem operations = new neqsim.process.processmodel.ProcessSystem();
    operations.add(stream_1);
    operations.add(pipe);
    operations.run();
    pipe.displayResult();
  }
}
