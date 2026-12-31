package neqsim.process.equipment.energy;

import neqsim.process.equipment.stream.EnergyPort;
import neqsim.process.equipment.stream.EnergyQuality;
import neqsim.process.equipment.stream.EnergyType;

/** Electrical transformer with voltage ratio and optional part-load efficiency curve. */
public class Transformer extends LoadMappedEnergyConverter {
  private static final long serialVersionUID = 1000L;
  private double voltageRatio = 1.0;

  public Transformer(String name) {
    super(name, EnergyType.ELECTRICAL, EnergyType.ELECTRICAL);
    setEfficiency(0.99);
  }

  /**
   * Sizes the transformer using the existing transformer component model. The design uses secondary apparent power and
   * its standard 15% allowance, preserving configured operating limits and energy bus state.
   *
   * @param peakSecondaryPowerW maximum delivered real power in W
   * @param loadPowerFactor secondary load power factor greater than zero and at most one
   * @param primaryVoltageV line-to-line RMS voltage at the primary in V
   * @return selected transformer with preliminary kVA, losses, weight and estimated equipment cost
   */
  public neqsim.process.electricaldesign.components.Transformer sizeForLoad(double peakSecondaryPowerW,
      double loadPowerFactor, double primaryVoltageV) {
    if (!Double.isFinite(peakSecondaryPowerW) || peakSecondaryPowerW <= 0.0 || !Double.isFinite(loadPowerFactor)
        || loadPowerFactor <= 0.0 || loadPowerFactor > 1.0 || !Double.isFinite(primaryVoltageV)
        || primaryVoltageV <= 0.0) {
      throw new IllegalArgumentException("Specify secondary load in W, positive power factor <= 1 and primary voltage");
    }
    double secondaryKVA = peakSecondaryPowerW / loadPowerFactor / 1000.0;
    double secondaryVoltageV = primaryVoltageV * voltageRatio;
    if (!Double.isFinite(secondaryKVA) || !Double.isFinite(secondaryVoltageV)) {
      throw new IllegalArgumentException("Transformer design values exceed the supported range");
    }
    neqsim.process.electricaldesign.components.Transformer design = new neqsim.process.electricaldesign.components.Transformer();
    design.sizeTransformer(secondaryKVA, primaryVoltageV, secondaryVoltageV);
    return design;
  }

  public double getVoltageRatio() {
    return voltageRatio;
  }

  public void setVoltageRatio(double voltageRatio) {
    if (!Double.isFinite(voltageRatio) || voltageRatio <= 0.0) {
      throw new IllegalArgumentException("Voltage ratio must be positive and finite");
    }
    this.voltageRatio = voltageRatio;
    updateOutputQuality();
  }

  private void updateOutputQuality() {
    EnergyPort input = getEnergyPort(INPUT_PORT);
    EnergyPort output = getEnergyPort(OUTPUT_PORT);
    if (!input.isConnected() || !output.isConnected()) {
      return;
    }
    EnergyQuality inputQuality = input.getEnergyStream().getQuality();
    EnergyQuality outputQuality = output.getEnergyStream().getQuality();
    if (Double.isFinite(inputQuality.getVoltage())) {
      outputQuality.setVoltage(inputQuality.getVoltage() * voltageRatio);
    }
    if (Double.isFinite(inputQuality.getFrequency())) {
      outputQuality.setFrequency(inputQuality.getFrequency());
    }
  }
}
