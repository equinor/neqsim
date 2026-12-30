package neqsim.process.equipment.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import neqsim.process.controllerdevice.ControllerDeviceBaseClass;
import neqsim.process.dynamics.DynamicActivationResolver;
import neqsim.process.dynamics.DynamicActivationStatus;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.compressor.driver.ElectricMotorDriver;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.EnergyType;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.measurementdevice.PressureTransmitter;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/** Tests for compressors driven directly by an electric motor, in steady state and in time. */
class ElectricMotorDriveTest {
  private static final double MOTOR_INERTIA = 100.0;
  private Stream feed;
  private Compressor compressor;
  private ElectricMotorDriver drive;
  private ElectricMotor motor;
  private ProcessSystem process;
  private double ratedSpeed;

  @BeforeEach
  void setUp() {
    SystemInterface gas = new SystemSrkEos(303.15, 30.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    feed = new Stream("feed", gas);
    feed.setFlowRate(150000.0, "kg/hr");
    feed.run();
    compressor = new Compressor("export", feed);
    compressor.setOutletPressure(70.0);
    compressor.setUsePolytropicCalc(true);
    compressor.setPolytropicEfficiency(0.78);
    compressor.run();
    compressor.generateCompressorChart("normal curves", 5);
    compressor.setSolveSpeed(false);
    compressor.setRotationalInertia(50.0);
    compressor.run();
    ratedSpeed = compressor.getSpeed();

    motor = new ElectricMotor("motor");
    drive = new ElectricMotorDriver(1.2 * compressor.getPower("kW"), 1.05 * ratedSpeed, 0.96);
    drive.setHasVFD(true);
    drive.setMinSpeedRatio(0.5);
    motor.setPerformanceModel(drive);
    motor.addPowerConsumer(compressor);
    motor.configureShaft(ratedSpeed, MOTOR_INERTIA, 100.0, 1.0);
    process = new ProcessSystem();
    process.add(feed);
    process.add(compressor);
    process.add(motor);
    process.run();
  }

  private void advance(double seconds, double dt) {
    for (int i = 0; i < Math.round(seconds / dt); i++) {
      process.runTransient(dt, UUID.randomUUID());
    }
  }

  @Test
  void steadyMotorFollowsCompressorPowerAndReportsUtilization() {
    assertEquals(compressor.getPower(), motor.getOutputPower(), 1.0);
    double expectedInput = compressor.getPower() / motor.getEfficiencyAtOutputPower(compressor.getPower());
    assertEquals(expectedInput, motor.getInputPower(), 1.0);
    assertEquals(motor.getInputPower() - motor.getOutputPower(), motor.getHeatLoss(), 1.0e-6);
    // The VFD has constant torque below rated speed, so capability is 1.2/1.05 of the load.
    assertEquals(1.05 / 1.2, motor.getMaxUtilization(), 1.0e-3);
    assertFalse(motor.isOverloaded());
    assertTrue(motor.validateSetup().isValid());

    feed.setFlowRate(190000.0, "kg/hr");
    motor.setMaximumInputPower(0.7 * motor.getInputPower());
    process.run();
    assertTrue(motor.isOverloaded());
    assertTrue(motor.getOutputPower() < compressor.getPower());
  }

  @Test
  void balancedShaftStaysAtItsSetPoint() {
    motor.setCalculateSteadyState(false);
    assertEquals(DynamicActivationStatus.ACTIVE, DynamicActivationResolver.resolve(motor));
    advance(5.0, 0.1);
    assertEquals(ratedSpeed, motor.getShaftSpeedRpm(), 1.0e-6 * ratedSpeed);
    assertEquals(5.0, motor.getTime(), 1.0e-9);
  }

  @Test
  void speedChangeFollowsTheTorqueBalanceAndReachesTheSetPoint() {
    motor.setCalculateSteadyState(false);
    double target = 0.9 * ratedSpeed;
    double pressure = compressor.getOutletPressure();
    motor.setSpeedSetPoint(target);
    advance(20.0, 0.1);
    assertEquals(target, motor.getShaftSpeedRpm(), 1.0e-3 * target);
    assertEquals(motor.getShaftSpeedRpm(), compressor.getSpeed(), 1.0e-9);
    assertTrue(compressor.getOutletPressure() < pressure);
  }

  /** Free coast-down must take the compressor power out of the rotational energy. */
  @Test
  void tripCoastsDownWithTheInertiaOfTheWholeTrain() {
    motor.setCalculateSteadyState(false);
    advance(0.1, 0.1);
    motor.setTripped(true);
    double omega = motor.getShaftSpeedRpm() * Math.PI / 30.0;
    process.runTransient(0.1, UUID.randomUUID());
    double expected = Math.sqrt(omega * omega - 2.0 * motor.getDemandedPower() * 0.1 / (MOTOR_INERTIA + 50.0));
    assertEquals(expected * 30.0 / Math.PI, motor.getShaftSpeedRpm(), 1.0e-6);
    assertEquals(0.0, motor.getInputPower(), 0.0);
    assertTrue(motor.getNetTorqueNm() < 0.0);
    double speed = motor.getShaftSpeedRpm();
    advance(0.5, 0.1);
    assertTrue(motor.getShaftSpeedRpm() < speed);
  }

  @Test
  void supplyLimitSlowsTheTrain() {
    motor.setCalculateSteadyState(false);
    EnergyStream supply = new EnergyStream("supply", EnergyType.ELECTRICAL);
    supply.setDuty(2.0 * motor.getInputPower());
    motor.connectEnergyStream(EnergyConverter.INPUT_PORT, supply);
    advance(2.0, 0.1);
    assertEquals(ratedSpeed, motor.getShaftSpeedRpm(), 1.0);
    supply.setDuty(0.8 * motor.getInputPower());
    advance(2.0, 0.1);
    assertTrue(motor.isOverloaded());
    assertTrue(motor.getShaftSpeedRpm() < 0.99 * ratedSpeed);
  }

  @Test
  void fixedSpeedMotorStallsAndTripsWhenOverloaded() {
    drive.setHasVFD(false);
    drive.setRatedSpeed(ratedSpeed);
    drive.setRatedPower(0.7 * compressor.getPower("kW"));
    drive.setMinSpeed(0.98 * ratedSpeed);
    motor.setCalculateSteadyState(false);
    for (int i = 0; i < 200 && !motor.isTripped(); i++) {
      process.runTransient(0.05, UUID.randomUUID());
    }
    assertTrue(motor.isTripped());
    assertTrue(motor.getShaftSpeedRpm() < 0.95 * ratedSpeed);
  }

  @Test
  void gearedCompressorsKeepTheirSpeedRatio() {
    ElectricMotor geared = new ElectricMotor("geared motor");
    ElectricMotorDriver fourPole = new ElectricMotorDriver(1.2 * compressor.getPower("kW"), ratedSpeed / 4.0, 0.96);
    fourPole.setHasVFD(true);
    geared.setPerformanceModel(fourPole);
    geared.addPowerConsumer(compressor, 4.0);
    geared.setTransmissionEfficiency(0.98);
    geared.configureShaft(0.95 * ratedSpeed / 4.0, 500.0, 50.0, 1.0);
    geared.run();
    assertEquals(compressor.getPower() / 0.98, geared.getOutputPower(), 1.0);
    geared.setCalculateSteadyState(false);
    for (int i = 0; i < 100; i++) {
      compressor.run();
      geared.runTransient(0.1, UUID.randomUUID());
    }
    assertEquals(0.95 * ratedSpeed, compressor.getSpeed(), 1.0);
    assertEquals(4.0 * geared.getShaftSpeedRpm(), compressor.getSpeed(), 1.0e-9);
  }

  /** The motor speed set point can be the output of a discharge-pressure controller. */
  @Test
  void pressureControllerActsOnMotorSpeed() {
    PressureTransmitter transmitter = new PressureTransmitter("PT", compressor.getOutletStream());
    transmitter.setUnit("bara");
    transmitter.setMaximumValue(150.0);
    transmitter.setMinimumValue(0.0);
    double target = compressor.getOutletPressure() - 5.0;
    ControllerDeviceBaseClass controller = new ControllerDeviceBaseClass("PIC");
    controller.setTransmitter(transmitter);
    controller.setControllerSetPoint(target);
    controller.setReverseActing(true);
    controller.setControllerParameters(20.0, 10.0, 0.0);
    motor.setController(controller);
    motor.setCalculateSteadyState(false);
    advance(200.0, 0.5);
    assertEquals(target, compressor.getOutletPressure(), 0.3);
    assertTrue(motor.getShaftSpeedRpm() < ratedSpeed);
  }

  @Test
  void incompleteDrivesAreRejected() {
    assertThrows(IllegalArgumentException.class, () -> motor.addPowerConsumer(compressor));
    ElectricMotor noShaft = new ElectricMotor("no shaft");
    noShaft.addPowerConsumer(compressor);
    noShaft.setCalculateSteadyState(false);
    assertEquals(DynamicActivationStatus.INCOMPLETE_CONFIGURATION, DynamicActivationResolver.resolve(noShaft));
    assertThrows(IllegalStateException.class, () -> noShaft.runTransient(0.1, UUID.randomUUID()));
  }
}
