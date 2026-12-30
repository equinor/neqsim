package neqsim.process.mechanicaldesign.reactor;

import java.util.Locale;
import neqsim.process.equipment.reactor.QuenchSection;
import neqsim.process.mechanicaldesign.EquipmentBoundMechanicalDesign;
import neqsim.process.mechanicaldesign.PartialEquipmentDesign;

/**
 * Direct-contact quench utility capacity from the simulated heat removal and project coolant enthalpy rise.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public class QuenchMechanicalDesign extends EquipmentBoundMechanicalDesign implements PartialEquipmentDesign {
  private static final long serialVersionUID = 1000L;
  private double coolantEnthalpyRiseKJPerKg;
  private double coolantMassFlowKgS = Double.NaN;

  /**
   * Creates a direct-contact utility sizing for the quench.
   *
   * @param unit quench section
   */
  public QuenchMechanicalDesign(QuenchSection unit) {
    super(unit);
    setVolumeTotal(0.0);
  }

  /**
   * Specifies the project coolant's enthalpy change between its delivery and discharge states.
   *
   * @param kJPerKg net heat absorbed per kilogram of coolant in kJ/kg
   */
  public void setCoolantEnthalpyRiseKJPerKg(double kJPerKg) {
    if (!Double.isFinite(kJPerKg) || kJPerKg <= 0.0) {
      throw new IllegalArgumentException("Coolant enthalpy rise must be finite and positive");
    }
    coolantEnthalpyRiseKJPerKg = kJPerKg;
  }

  /** {@inheritDoc} */
  @Override
  public void calcDesign() {
    coolantMassFlowKgS = Double.NaN;
    QuenchSection quench = (QuenchSection) getProcessEquipment();
    if (quench.getCalculationIdentifier() == null || coolantEnthalpyRiseKJPerKg <= 0.0) {
      throw new IllegalStateException("Run the quench and specify coolant enthalpy rise in kJ/kg");
    }
    double dutyKW = quench.getHeatRemoved("kW");
    if (!Double.isFinite(dutyKW) || dutyKW < 0.0) {
      throw new IllegalStateException("Quench cooling duty must be finite and nonnegative");
    }
    coolantMassFlowKgS = dutyKW / coolantEnthalpyRiseKJPerKg;
  }

  /**
   * Returns the required coolant mass flow for the latest calculation.
   *
   * @return coolant requirement in kg/s
   */
  public double getCoolantMassFlowKgS() {
    return coolantMassFlowKgS;
  }

  /** {@inheritDoc} */
  @Override
  public String getScopeDescription() {
    return "Direct-contact coolant capacity only. Nozzle sizing, mixing hardware, vessel dimensions, package weight and price require separate engineering.";
  }

  /** {@inheritDoc} */
  @Override
  public String getSizeDescription() {
    return Double.isFinite(coolantMassFlowKgS)
        ? String.format(Locale.ROOT, "%.3g kg/s design coolant", coolantMassFlowKgS)
        : "";
  }
}
