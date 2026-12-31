package neqsim.process.equipment.flare.dto;

import java.io.Serializable;

/**
 * DTO describing surrogate parameters used for dispersion screening of flare releases.
 */
public class FlareDispersionSurrogateDTO implements Serializable {
  private static final long serialVersionUID = 1L;

  private final double massRateKgS;
  private final double molarRateMoleS;
  private final double exitVelocityMs;
  private final double momentumFlux;
  private final double momentumPerMass;
  private final double standardVolumeSm3PerSec;
  private final Double tipExitPressureBar;
  private final Double tipExitDensityKgM3;
  private final Double tipMachNumber;
  private final Boolean gasOnlyAtTip;
  private final Boolean inletPressureAtLeastTipPressure;

  public FlareDispersionSurrogateDTO(double massRateKgS, double molarRateMoleS, double exitVelocityMs,
      double momentumFlux, double momentumPerMass, double standardVolumeSm3PerSec) {
    this(massRateKgS, molarRateMoleS, exitVelocityMs, momentumFlux, momentumPerMass, standardVolumeSm3PerSec, null,
        null, null, null, null);
  }

  /**
   * Constructs a dispersion surrogate with optional evidence for the isothermal ambient-or-sonic tip screening.
   *
   * @param massRateKgS mass rate in kg/s
   * @param molarRateMoleS molar rate in mol/s
   * @param exitVelocityMs tip velocity in m/s
   * @param momentumFlux momentum flux in Pa
   * @param momentumPerMass momentum flux divided by mass flow
   * @param standardVolumeSm3PerSec standard volume flow in Sm3/s
   * @param tipExitPressureBar absolute opening pressure in bara, null if not evaluated
   * @param tipExitDensityKgM3 bulk flashed density in kg/m3, null if not evaluated
   * @param tipMachNumber gas-phase Mach number, null for no gas or not evaluated
   * @param gasOnlyAtTip whether the flashed state is all gas, null if not evaluated
   * @param inletPressureAtLeastTipPressure whether the inlet pressure is at least the calculated opening pressure; this
   * is not a capacity or backpressure qualification
   */
  public FlareDispersionSurrogateDTO(double massRateKgS, double molarRateMoleS, double exitVelocityMs,
      double momentumFlux, double momentumPerMass, double standardVolumeSm3PerSec, Double tipExitPressureBar,
      Double tipExitDensityKgM3, Double tipMachNumber, Boolean gasOnlyAtTip, Boolean inletPressureAtLeastTipPressure) {
    this.massRateKgS = massRateKgS;
    this.molarRateMoleS = molarRateMoleS;
    this.exitVelocityMs = exitVelocityMs;
    this.momentumFlux = momentumFlux;
    this.momentumPerMass = momentumPerMass;
    this.standardVolumeSm3PerSec = standardVolumeSm3PerSec;
    this.tipExitPressureBar = tipExitPressureBar;
    this.tipExitDensityKgM3 = tipExitDensityKgM3;
    this.tipMachNumber = tipMachNumber;
    this.gasOnlyAtTip = gasOnlyAtTip;
    this.inletPressureAtLeastTipPressure = inletPressureAtLeastTipPressure;
  }

  public double getMassRateKgS() {
    return massRateKgS;
  }

  public double getMolarRateMoleS() {
    return molarRateMoleS;
  }

  public double getExitVelocityMs() {
    return exitVelocityMs;
  }

  public double getMomentumFlux() {
    return momentumFlux;
  }

  public double getMomentumPerMass() {
    return momentumPerMass;
  }

  public double getStandardVolumeSm3PerSec() {
    return standardVolumeSm3PerSec;
  }

  /** @return opening pressure in bara, null if not evaluated */
  public Double getTipExitPressureBar() {
    return tipExitPressureBar;
  }

  /** @return bulk flashed density in kg/m3, null if not evaluated */
  public Double getTipExitDensityKgM3() {
    return tipExitDensityKgM3;
  }

  /** @return gas-phase Mach number, null for no gas or not evaluated */
  public Double getTipMachNumber() {
    return tipMachNumber;
  }

  /** @return whether the flashed state is entirely gas, null if not evaluated */
  public Boolean getGasOnlyAtTip() {
    return gasOnlyAtTip;
  }

  /** @return whether inlet pressure reaches the opening pressure, not a qualification of upstream flow capacity */
  public Boolean getInletPressureAtLeastTipPressure() {
    return inletPressureAtLeastTipPressure;
  }
}
