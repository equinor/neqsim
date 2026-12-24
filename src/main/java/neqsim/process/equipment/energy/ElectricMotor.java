package neqsim.process.equipment.energy;

import neqsim.process.mechanicaldesign.motor.DriveMotorMechanicalDesign;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.capacity.CapacityConstrainedEquipment;
import neqsim.process.equipment.capacity.CapacityConstraint;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.driver.ElectricMotorDriver;
import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.MechanicalShaft;
import neqsim.util.validation.ValidationResult;

/**
 * Electric motor converting electrical power to shaft work.
 *
 * <p>
 * The default model uses constant efficiency. An optional {@link ElectricMotorDriver} adds rated power, fixed-speed or
 * VFD capability, part-load efficiency, and ambient/altitude derating using the same driver model already used by
 * NeqSim compressor studies.
 * </p>
 *
 * <p>
 * Compressors can be connected directly with {@link #addPowerConsumer(Compressor)}. The motor then follows their shaft
 * power, requests the electrical power that this takes, and reports its utilization. With
 * {@link #configureShaft(double, double, double, double)} and dynamic calculation it also integrates the speed of the
 * common shaft from the torque balance:
 * </p>
 *
 * <pre>{@code
 * ElectricMotor motor = new ElectricMotor("motor");
 * ElectricMotorDriver drive = new ElectricMotorDriver(12000.0, 10000.0, 0.96); // kW, rpm, efficiency
 * drive.setHasVFD(true);
 * motor.setPerformanceModel(drive);
 * motor.addPowerConsumer(compressor);
 * motor.configureShaft(9500.0, 60.0, 200.0, 2.0);
 * process.add(motor);
 * process.run();
 * motor.setCalculateSteadyState(false);
 * process.runTransient(0.1);
 * }</pre>
 *
 * <p>
 * The dynamic model has no electrical transients, regenerative braking or torsional vibration, and it does not cover
 * start from standstill.
 * </p>
 *
 * @author NeqSim
 * @version 2.1
 */
public class ElectricMotor extends EnergyConverter implements CapacityConstrainedEquipment {
  /** Persistent mechanical design basis for this unit. */
  private DriveMotorMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public DriveMotorMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new DriveMotorMechanicalDesign(this));
  }

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  private static final long serialVersionUID = 1000L;

  private ElectricMotorDriver performanceModel;
  private double configuredOperatingSpeed = Double.NaN;

  /** Compressors driven by this motor, with compressor speed divided by motor speed for each. */
  private final List<Compressor> drivenCompressors = new ArrayList<Compressor>();
  private final List<Double> gearRatios = new ArrayList<Double>();
  private double transmissionEfficiency = 1.0;
  private double demandedPower = 0.0;
  private double suppliedShaftLimit = Double.POSITIVE_INFINITY;

  /** Common shaft in motor speed; null until {@link #configureShaft} is called. */
  private MechanicalShaft driveShaft;
  private double speedSetPoint = Double.NaN;
  private double motorInertia = 0.0;
  private double maximumAcceleration = Double.POSITIVE_INFINITY;
  private double speedResponseTime = 1.0;
  private boolean shaftInitialized = false;
  private double netTorque = 0.0;

  /** Capacity limits. The power limit is kept up to date until the user replaces or removes it. */
  private final Map<String, CapacityConstraint> capacityConstraints = new LinkedHashMap<String, CapacityConstraint>();
  private boolean automaticPowerLimit = true;

  /**
   * Creates an electric motor with 95 percent efficiency.
   *
   * @param name equipment name
   */
  public ElectricMotor(String name) {
    super(name, EnergyType.ELECTRICAL, EnergyType.SHAFT_WORK);
    setEfficiency(0.95);
  }

  /**
   * Creates an electric motor.
   *
   * @param name equipment name
   * @param efficiency electrical-to-shaft efficiency
   */
  public ElectricMotor(String name, double efficiency) {
    this(name);
    setEfficiency(efficiency);
  }

  /**
   * Attaches a detailed electric-motor performance model.
   *
   * @param performanceModel rated motor/VFD performance model
   */
  public void setPerformanceModel(ElectricMotorDriver performanceModel) {
    ElectricMotorDriver model = Objects.requireNonNull(performanceModel, "performanceModel cannot be null");
    if (!Double.isFinite(model.getRatedPower()) || model.getRatedPower() <= 0.0) {
      throw new IllegalArgumentException("Motor performance model must have positive finite rated power");
    }
    if (!Double.isFinite(model.getRatedSpeed()) || model.getRatedSpeed() <= 0.0) {
      throw new IllegalArgumentException("Motor performance model must have positive finite rated speed");
    }
    this.performanceModel = model;
  }

  /** Removes the detailed performance model and restores constant-efficiency behavior. */
  public void clearPerformanceModel() {
    performanceModel = null;
  }

  /**
   * Gets the attached performance model.
   *
   * @return performance model, or {@code null} when constant efficiency is active
   */
  public ElectricMotorDriver getPerformanceModel() {
    return performanceModel;
  }

  /**
   * Checks whether detailed motor performance is active.
   *
   * @return {@code true} when a driver model is attached
   */
  public boolean hasPerformanceModel() {
    return performanceModel != null;
  }

  /**
   * Sets operating speed used when no positive-speed {@link MechanicalShaft} is connected.
   *
   * @param speed operating speed in rpm
   */
  public void setOperatingSpeed(double speed) {
    if (!Double.isFinite(speed) || speed <= 0.0) {
      throw new IllegalArgumentException("Motor operating speed must be positive and finite");
    }
    configuredOperatingSpeed = speed;
  }

  /** Clears explicit speed so a connected shaft or the rated speed is used. */
  public void clearOperatingSpeed() {
    configuredOperatingSpeed = Double.NaN;
  }

  /**
   * Gets the resolved operating speed.
   *
   * @return connected shaft speed, configured speed, rated speed, or NaN without a detailed model
   */
  public double getOperatingSpeed() {
    EnergyPort outputPort = getEnergyPort(OUTPUT_PORT);
    if (outputPort.isConnected()) {
      EnergyStream outputStream = outputPort.getEnergyStream();
      if (outputStream instanceof MechanicalShaft && ((MechanicalShaft) outputStream).getSpeed() > 0.0) {
        return ((MechanicalShaft) outputStream).getSpeed();
      }
    }
    if (Double.isFinite(configuredOperatingSpeed)) {
      return configuredOperatingSpeed;
    }
    return performanceModel == null ? Double.NaN : performanceModel.getRatedSpeed();
  }

  /**
   * Gets currently available mechanical output capacity.
   *
   * @return available shaft power in W, or positive infinity for the constant-efficiency model
   */
  public double getAvailableShaftPower() {
    if (performanceModel == null) {
      return Double.POSITIVE_INFINITY;
    }
    return getAvailableShaftPower(getOperatingSpeed());
  }

  /**
   * Gets motor efficiency at a requested shaft output.
   *
   * @param outputPower requested shaft output in W
   * @return performance-model efficiency, or nominal constant efficiency
   */
  public double getEfficiencyAtOutputPower(double outputPower) {
    if (!Double.isFinite(outputPower) || outputPower < 0.0) {
      throw new IllegalArgumentException("Motor output power must be non-negative and finite");
    }
    if (performanceModel == null) {
      return getEfficiency();
    }
    if (outputPower == 0.0) {
      return 0.0;
    }
    double speed = getOperatingSpeed();
    double ratedAvailablePower = performanceModel.getAvailablePower(speed) * 1000.0;
    if (ratedAvailablePower <= 0.0) {
      return 0.0;
    }
    double loadFraction = Math.min(1.2, outputPower / ratedAvailablePower);
    return performanceModel.getEfficiency(speed, loadFraction);
  }

  /** {@inheritDoc} */
  @Override
  protected double calculateTargetOutput(double input) {
    if (performanceModel == null) {
      return super.calculateTargetOutput(input);
    }
    if (isTripped() || input <= getIdleLoss()) {
      return 0.0;
    }

    double availableOutput = getAvailableShaftPower();
    if (!Double.isFinite(availableOutput) || availableOutput <= 0.0) {
      return 0.0;
    }
    if (calculateRequiredInputForOutput(availableOutput) <= input) {
      return availableOutput;
    }

    double lowerOutput = 0.0;
    double upperOutput = availableOutput;
    for (int iteration = 0; iteration < 60; iteration++) {
      double trialOutput = 0.5 * (lowerOutput + upperOutput);
      if (calculateRequiredInputForOutput(trialOutput) <= input) {
        lowerOutput = trialOutput;
      } else {
        upperOutput = trialOutput;
      }
    }
    return lowerOutput;
  }

  /** {@inheritDoc} */
  @Override
  protected double calculateRequiredInputForOutput(double output) {
    if (performanceModel == null) {
      return super.calculateRequiredInputForOutput(output);
    }
    if (output <= 0.0) {
      return 0.0;
    }

    double speed = getOperatingSpeed();
    double availableOutput = getAvailableShaftPower(speed);
    if (output > availableOutput + Math.max(1.0e-6, availableOutput * 1.0e-10)) {
      throw new IllegalArgumentException("Requested shaft power exceeds motor capability at the operating speed");
    }
    double efficiency = getEfficiencyAtOutputPower(output);
    if (!Double.isFinite(efficiency) || efficiency <= 0.0 || efficiency > 1.0) {
      throw new IllegalStateException("Motor performance model returned invalid efficiency at the requested load");
    }
    return output / efficiency + getIdleLoss();
  }

  /** Gets derated shaft capability at one speed. */
  private double getAvailableShaftPower(double speed) {
    if (!Double.isFinite(speed) || speed <= 0.0) {
      return 0.0;
    }
    double availablePower = performanceModel.getAvailablePower(speed) * 1000.0;
    double derating = getCombinedEnvironmentalDeratingFactor();
    if (!Double.isFinite(availablePower) || !Double.isFinite(derating)) {
      throw new IllegalStateException("Motor performance model returned non-finite capability");
    }
    return Math.max(0.0, availablePower * derating);
  }

  /**
   * Gets combined ambient-temperature and altitude derating.
   *
   * <p>
   * The legacy driver returns early below 40 degrees Celsius, which omits altitude derating. The energy-network motor
   * preserves that driver behavior for temperature while applying the missing altitude factor whenever the early return
   * is active.
   * </p>
   */
  private double getCombinedEnvironmentalDeratingFactor() {
    double derating = performanceModel.getAmbientDeratingFactor();
    if (performanceModel.getAmbientTemperature() <= 40.0 && performanceModel.getAltitude() > 1000.0) {
      double altitudeDerating = 1.0 - 0.01 * (performanceModel.getAltitude() - 1000.0) / 100.0;
      derating *= altitudeDerating;
    }
    return Math.max(0.5, Math.min(1.0, derating));
  }

  /** {@inheritDoc} */
  @Override
  public ValidationResult validateSetup() {
    ValidationResult result = super.validateSetup();
    if (performanceModel != null) {
      double speed = getOperatingSpeed();
      if (!Double.isFinite(speed) || speed <= 0.0) {
        result.addError("energy", "Motor operating speed is not available",
            "Set shaft speed, call setOperatingSpeed(rpm), or configure a rated motor speed");
      } else if (performanceModel.getAvailablePower(speed) <= 0.0) {
        result.addError("energy", "Motor cannot operate at the configured shaft speed",
            "Select a valid fixed-speed point or configure the VFD speed range");
      }
    }
    return result;
  }

  // Direct connection to compressors

  /**
   * Connect a compressor on the motor shaft without a gear.
   *
   * @param compressor driven compressor
   */
  public void addPowerConsumer(Compressor compressor) {
    addPowerConsumer(compressor, 1.0);
  }

  /**
   * Connect a compressor through a gear.
   *
   * @param compressor driven compressor
   * @param gearRatio compressor speed divided by motor speed
   */
  public void addPowerConsumer(Compressor compressor, double gearRatio) {
    Objects.requireNonNull(compressor, "compressor cannot be null");
    if (!Double.isFinite(gearRatio) || gearRatio <= 0.0) {
      throw new IllegalArgumentException("Gear ratio must be positive and finite");
    }
    if (drivenCompressors.contains(compressor)) {
      throw new IllegalArgumentException("Compressor " + compressor.getName() + " is already connected");
    }
    drivenCompressors.add(compressor);
    gearRatios.add(gearRatio);
  }

  /**
   * Get the connected compressors.
   *
   * @return copy of the list
   */
  public List<Compressor> getDrivenCompressors() {
    return new ArrayList<Compressor>(drivenCompressors);
  }

  /**
   * Set the efficiency of gear and coupling between motor and compressors.
   *
   * @param efficiency fraction above 0 and at most 1
   */
  public void setTransmissionEfficiency(double efficiency) {
    if (!(efficiency > 0.0 && efficiency <= 1.0)) {
      throw new IllegalArgumentException("Transmission efficiency must be in (0, 1]");
    }
    transmissionEfficiency = efficiency;
  }

  /**
   * Get the motor shaft power that the connected compressors need.
   *
   * @return power in W
   */
  public double getDemandedPower() {
    return demandedPower;
  }

  /**
   * Get the shaft power that the motor and its electrical supply can deliver at the present speed.
   *
   * @return power in W, infinite without a performance model or supply limit
   */
  public double getDeliverablePower() {
    return Math.min(getAvailableShaftPower(), suppliedShaftLimit);
  }

  /**
   * Check whether the connected compressors need more than the motor can deliver.
   *
   * @return true when overloaded
   */
  public boolean isOverloaded() {
    return demandedPower > getDeliverablePower() * (1.0 + 1.0e-9);
  }

  /**
   * Sum the power of the connected compressors on the motor shaft.
   *
   * @return power in W
   */
  private double calculateDemandedPower() {
    double sum = 0.0;
    for (Compressor compressor : drivenCompressors) {
      double power = compressor.getPower();
      if (!Double.isFinite(power)) {
        throw new IllegalStateException("Compressor " + compressor.getName() + " has no finite power");
      }
      sum += Math.max(0.0, power);
    }
    return sum / transmissionEfficiency;
  }

  /**
   * Get the electrical power that can be used now. Without a connected supply the grid is taken as unlimited up to the
   * motor input limit.
   *
   * @return power in W
   */
  private double getElectricalSupply() {
    if (isTripped()) {
      return 0.0;
    }
    return isEnergyPortExternallyConnected(INPUT_PORT) ? readAvailableInput() : getMaximumInputPower();
  }

  /**
   * Request electrical power for a shaft power, limited by motor capability.
   *
   * @param shaftPower wanted shaft power in W
   */
  private void requestInputFor(double shaftPower) {
    double power = Math.min(shaftPower, isTripped() ? 0.0 : getAvailableShaftPower());
    double input = power > 0.0 ? calculateRequiredInputForOutput(power) : 0.0;
    setRequestedInputPower(Math.min(input, getMaximumInputPower()));
  }

  /**
   * Find the shaft power that the present electrical supply allows and store it for overload reporting.
   *
   * @param speedLimit motor capability at the present speed in W
   * @return power in W
   */
  private double limitBySupply(double speedLimit) {
    double supply = getElectricalSupply();
    suppliedShaftLimit = Double.isInfinite(supply) ? Double.POSITIVE_INFINITY : calculateTargetOutput(supply);
    return isTripped() ? 0.0 : Math.min(speedLimit, suppliedShaftLimit);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * With connected compressors the motor delivers their power as far as speed, rating and electrical supply allow.
   * </p>
   */
  @Override
  public void run(UUID id) {
    if (drivenCompressors.isEmpty()) {
      super.run(id);
      return;
    }
    shaftInitialized = false;
    updateOperatingSpeedFromCompressors();
    demandedPower = calculateDemandedPower();
    requestInputFor(demandedPower);
    publishShaftPower(Math.min(demandedPower, limitBySupply(getAvailableShaftPower())));
    setCalculationIdentifier(id);
  }

  /**
   * Publish shaft power and the electrical input it takes.
   *
   * @param shaftPower delivered power in W
   */
  private void publishShaftPower(double shaftPower) {
    publish(shaftPower > 0.0 ? Math.max(shaftPower, calculateRequiredInputForOutput(shaftPower)) : 0.0, shaftPower);
  }

  /** Use the speed of the first compressor as motor speed when it is known. */
  private void updateOperatingSpeedFromCompressors() {
    double speed = drivenCompressors.get(0).getSpeed() / gearRatios.get(0);
    if (Double.isFinite(speed) && speed > 0.0) {
      configuredOperatingSpeed = speed;
    }
  }

  // Shaft dynamics

  /**
   * Configure speed control and inertia of the drive train. A drive with variable speed follows the set point. A motor
   * without variable speed must use its rated speed.
   *
   * @param setPoint motor speed set point in rpm
   * @param inertia inertia of motor, coupling and gear at motor speed in kg m2; compressor inertia comes from
   * {@link Compressor#getRotationalInertia()}
   * @param acceleration largest speed change that the drive asks for in rpm/s
   * @param responseTime time constant of the speed controller in s
   */
  public void configureShaft(double setPoint, double inertia, double acceleration, double responseTime) {
    if (!(inertia > 0.0 && acceleration > 0.0 && responseTime > 0.0) || !Double.isFinite(inertia + responseTime)) {
      throw new IllegalArgumentException("Inertia, acceleration and response time must be positive");
    }
    setSpeedSetPoint(setPoint);
    motorInertia = inertia;
    maximumAcceleration = acceleration;
    speedResponseTime = responseTime;
    driveShaft = new MechanicalShaft(getName() + " shaft");
    shaftInitialized = false;
  }

  /**
   * Set the speed set point. A controller connected with {@link #setController} changes it on each time step, for
   * example to hold compressor discharge pressure.
   *
   * @param setPoint motor speed in rpm
   */
  public void setSpeedSetPoint(double setPoint) {
    if (!Double.isFinite(setPoint) || setPoint <= 0.0) {
      throw new IllegalArgumentException("Speed set point must be positive and finite");
    }
    speedSetPoint = setPoint;
  }

  /**
   * Get the speed set point.
   *
   * @return motor speed in rpm, NaN before the shaft is configured
   */
  public double getSpeedSetPoint() {
    return speedSetPoint;
  }

  /**
   * Get the motor shaft speed.
   *
   * @return speed in rpm, NaN without a configured shaft
   */
  public double getShaftSpeedRpm() {
    return driveShaft == null ? Double.NaN : shaftInitialized ? driveShaft.getSpeed() : getOperatingSpeed();
  }

  /**
   * Get the accelerating torque used in the last time step.
   *
   * @return torque on the motor shaft in N m, negative when the shaft slows down
   */
  public double getNetTorqueNm() {
    return netTorque;
  }

  /**
   * Check that the shaft can be integrated in time.
   *
   * @return true with a performance model, a configured shaft and compressors that share the shaft speed
   */
  public boolean isShaftConfigured() {
    if (driveShaft == null || performanceModel == null || drivenCompressors.isEmpty()
        || (getEnergyPort(OUTPUT_PORT).isConnected()
            && getEnergyPort(OUTPUT_PORT).getEnergyStream() instanceof MechanicalShaft)) {
      return false;
    }
    double motorSpeed = shaftInitialized ? driveShaft.getSpeed()
        : drivenCompressors.get(0).getSpeed() / gearRatios.get(0);
    for (int i = 0; i < drivenCompressors.size(); i++) {
      Compressor compressor = drivenCompressors.get(i);
      if (compressor.isSolveSpeed() || !(compressor.getRotationalInertia() > 0.0)
          || !Double.isFinite(compressor.getRotationalInertia()) || !(Math
              .abs(compressor.getSpeed() - motorSpeed * gearRatios.get(i)) <= 1.0e-6 * Math.max(1.0, motorSpeed))) {
        return false;
      }
    }
    return motorSpeed >= 0.0;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * In dynamic calculation the compressors must run before the motor. The drive gives the torque that covers the load
   * and moves the speed towards the set point, limited by motor torque, field weakening and electrical supply. The
   * motor cannot brake. It trips when the speed falls below its operating range.
   * </p>
   */
  @Override
  public void runTransient(double dt, UUID id) {
    if (drivenCompressors.isEmpty()) {
      super.runTransient(dt, id);
      return;
    }
    if (!Double.isFinite(dt) || dt < 0.0) {
      throw new IllegalArgumentException("Expected finite non-negative timestep");
    }
    if (id != null && id.equals(getCalculationIdentifier())) {
      return;
    }
    if (getCalculateSteadyState()) {
      run(id);
    } else {
      if (!isShaftConfigured()) {
        throw new IllegalStateException("Motor " + getName() + " needs a performance model, a configured shaft and "
            + "compressors with inertia, fixed speed and speeds that match the gear ratios");
      }
      advanceShaft(dt, id);
    }
    increaseTime(dt);
    setCalculationIdentifier(id);
  }

  /**
   * Integrate the common shaft over one time step.
   *
   * @param dt time step in s
   * @param id calculation identifier
   */
  private void advanceShaft(double dt, UUID id) {
    double inertia = motorInertia;
    for (int i = 0; i < drivenCompressors.size(); i++) {
      inertia += drivenCompressors.get(i).getRotationalInertia() * gearRatios.get(i) * gearRatios.get(i);
    }
    double speed = shaftInitialized ? driveShaft.getSpeed() : drivenCompressors.get(0).getSpeed() / gearRatios.get(0);
    driveShaft.setMomentOfInertia(inertia);
    driveShaft.setSpeed(speed);
    shaftInitialized = true;
    if (speed > 0.0) {
      configuredOperatingSpeed = speed;
    }

    if (hasController && getController().isActive()) {
      getController().runTransient(speedSetPoint, dt, id);
      setSpeedSetPoint(Math.min(performanceModel.getMaxSpeed(),
          Math.max(performanceModel.getMinSpeed(), getController().getResponse())));
    }

    demandedPower = calculateDemandedPower();
    double omega = speed * Math.PI / 30.0;
    // A controller faster than the time step would overshoot, so the set point is reached in one step at the earliest.
    double acceleration = (speedSetPoint - speed) / Math.max(speedResponseTime, dt);
    acceleration = Math.max(-maximumAcceleration, Math.min(maximumAcceleration, acceleration));
    double wanted = Math.max(0.0, demandedPower + inertia * acceleration * Math.PI / 30.0 * omega);
    double capability = speed > 0.0 ? getAvailableShaftPower() : 0.0;
    if (capability <= 0.0 && speed < performanceModel.getMinSpeed()) {
      setTripped(true);
    }
    requestInputFor(wanted);
    double delivered = Math.min(wanted, limitBySupply(capability));
    publishShaftPower(delivered);

    driveShaft.setGeneratedPower("motor", delivered);
    driveShaft.setConsumedPower("train", demandedPower);
    netTorque = driveShaft.getNetTorque();
    double next = driveShaft.advanceTransient(dt);
    for (int i = 0; i < drivenCompressors.size(); i++) {
      drivenCompressors.get(i).setSpeed(next * gearRatios.get(i));
    }
  }

  /** {@inheritDoc} */
  @Override
  protected boolean requiresPortConnections() {
    return drivenCompressors.isEmpty();
  }

  /** {@inheritDoc} */
  @Override
  public List<ProcessEquipmentInterface> getSignalSources() {
    return new ArrayList<ProcessEquipmentInterface>(drivenCompressors);
  }

  // Capacity

  /** {@inheritDoc} */
  @Override
  public Map<String, CapacityConstraint> getCapacityConstraints() {
    if (automaticPowerLimit) {
      double limit = drivenCompressors.isEmpty() || performanceModel == null ? 0.0 : getAvailableShaftPower() / 1000.0;
      CapacityConstraint power = capacityConstraints.get("power");
      if (limit > 0.0) {
        if (power == null) {
          power = new CapacityConstraint("power", "kW", CapacityConstraint.ConstraintType.HARD).setWarningThreshold(0.9)
              .setDescription("Shaft power demand vs motor capability at present speed and ambient conditions");
          capacityConstraints.put("power", power);
        }
        // Renewed on each call: the limit follows the operating conditions, and suppliers are lost in process copies.
        power.setDesignValue(limit).setMaxValue(limit).setValueSupplier(() -> demandedPower / 1000.0);
      } else {
        capacityConstraints.remove("power");
      }
    }
    return Collections.unmodifiableMap(capacityConstraints);
  }

  /** {@inheritDoc} */
  @Override
  public CapacityConstraint getBottleneckConstraint() {
    CapacityConstraint bottleneck = null;
    double highest = 0.0;
    for (CapacityConstraint constraint : getCapacityConstraints().values()) {
      double utilization = constraint.getUtilization();
      if (constraint.isEnabled() && utilization > highest) {
        highest = utilization;
        bottleneck = constraint;
      }
    }
    return bottleneck;
  }

  /** {@inheritDoc} */
  @Override
  public double getMaxUtilization() {
    CapacityConstraint bottleneck = getBottleneckConstraint();
    return bottleneck == null ? 0.0 : bottleneck.getUtilization();
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCapacityExceeded() {
    return getCapacityConstraints().values().stream().anyMatch(c -> c.isEnabled() && c.isViolated());
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHardLimitExceeded() {
    return getCapacityConstraints().values().stream().anyMatch(c -> c.isEnabled() && c.isHardLimitExceeded());
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * A constraint named "power" replaces the automatic power limit.
   * </p>
   */
  @Override
  public void addCapacityConstraint(CapacityConstraint constraint) {
    if (constraint != null) {
      automaticPowerLimit &= !"power".equals(constraint.getName());
      capacityConstraints.put(constraint.getName(), constraint);
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean removeCapacityConstraint(String constraintName) {
    getCapacityConstraints();
    automaticPowerLimit &= !"power".equals(constraintName);
    return capacityConstraints.remove(constraintName) != null;
  }

  /** {@inheritDoc} */
  @Override
  public void clearCapacityConstraints() {
    automaticPowerLimit = false;
    capacityConstraints.clear();
  }
}
