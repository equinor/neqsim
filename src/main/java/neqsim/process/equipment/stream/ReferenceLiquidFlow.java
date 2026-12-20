package neqsim.process.equipment.stream;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.phase.StateOfMatter;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Single-stage reference flash shared by liquid rate and tracer PTB reporting. */
final class ReferenceLiquidFlow {
  private ReferenceLiquidFlow() {
  }

  /**
   * Sum mass rate divided by physical density for the selected equilibrium liquids. See
   * {@link PhaseInterface#getCorrectedVolume()} for the volume basis.
   *
   * @param fluid stream material on a per-second basis
   * @param temperatureK reference temperature in K
   * @param pressurePa absolute reference pressure in Pa
   * @param aqueous true for free aqueous liquid, false for non-aqueous liquids
   * @return selected reference volume in m3/s, zero if absent
   */
  static double volumeRate(SystemInterface fluid, double temperatureK, double pressurePa, boolean aqueous) {
    if (fluid.getTotalNumberOfMoles() == 0.0) {
      return 0.0;
    }
    SystemInterface reference = fluid.clone();
    reference.setTemperature(temperatureK);
    reference.setPressure(pressurePa, "Pa");
    new ThermodynamicOperations(reference).TPflashForModel();
    reference.initPhysicalProperties("density");
    double volume = 0.0;
    for (int i = 0; i < reference.getNumberOfPhases(); i++) {
      PhaseInterface phase = reference.getPhase(i);
      if (StateOfMatter.isLiquid(phase.getType()) && (phase.getType() == PhaseType.AQUEOUS) == aqueous
          && phase.getMass() > 0.0) {
        double density = phase.getPhysicalProperties().getDensity();
        if (!Double.isFinite(density) || density <= 0.0) {
          throw new IllegalStateException("Reference liquid requires positive finite density");
        }
        volume += phase.getMass() / density;
      }
    }
    return volume;
  }
}
