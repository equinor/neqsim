package neqsim.process.mechanicaldesign.motor;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import neqsim.process.equipment.energy.ElectricMotor;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;

/**
 * Connects the stand-alone motor, foundation and installation design to an energy-network drive motor.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class DriveMotorMechanicalDesign extends EquipmentBoundMechanicalDesign {
  private static final long serialVersionUID = 1000L;
  private final MotorMechanicalDesign motorDesign = new MotorMechanicalDesign();
  private double specifiedPowerKW;

  /**
   * Creates the design for the given motor.
   *
   * @param equipment energy-network drive motor
   */
  public DriveMotorMechanicalDesign(ElectricMotor equipment) {
    super(equipment);
  }

  /** {@inheritDoc} */
  @Override
  public void setMaxDesignPower(double powerKW) {
    if (!Double.isFinite(powerKW) || powerKW < 0.0) {
      throw new IllegalArgumentException("Motor design shaft power must be non-negative and finite in kW");
    }
    specifiedPowerKW = powerKW;
    super.setMaxDesignPower(powerKW);
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    ElectricMotor unit = (ElectricMotor) getProcessEquipment();
    double shaftPowerKW = specifiedPowerKW;
    if (shaftPowerKW == 0.0) {
      shaftPowerKW = unit.hasPerformanceModel() ? unit.getPerformanceModel().getRatedPower()
          : unit.getOutputPower() / 1000.0;
    }
    if (!Double.isFinite(shaftPowerKW) || shaftPowerKW <= 0.0) {
      setWeightTotal(0.0);
      setModuleLength(0.0);
      setModuleWidth(0.0);
      setModuleHeight(0.0);
      super.setMaxDesignPower(0.0);
      throw new IllegalArgumentException("Specify motor design shaft power in kW or run the loaded motor");
    }
    motorDesign.setShaftPowerKW(shaftPowerKW);
    if (Double.isFinite(unit.getOperatingSpeed()) && unit.getOperatingSpeed() > 0.0) {
      motorDesign.setRatedSpeedRPM(unit.getOperatingSpeed());
    }
    motorDesign.calcDesign();
    setWeightTotal(motorDesign.getMotorWeightKg());
    setModuleLength(motorDesign.getMotorLengthMm() / 1000.0);
    setModuleWidth(motorDesign.getMotorWidthMm() / 1000.0);
    setModuleHeight(motorDesign.getMotorHeightMm() / 1000.0);
    super.setMaxDesignPower(shaftPowerKW);
  }

  /**
   * Accesses the established detailed motor and foundation calculations and configurable vendor basis.
   *
   * @return motor design and calculated results
   */
  @SuppressFBWarnings(value = "EI_EXPOSE_REP", justification = "Callers configure the motor and foundation model that calcDesign sizes and reads.")
  public MotorMechanicalDesign getMotorDesign() {
    return motorDesign;
  }
}
