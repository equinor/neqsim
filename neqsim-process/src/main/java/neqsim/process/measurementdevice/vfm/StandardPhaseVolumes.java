package neqsim.process.measurementdevice.vfm;

import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/** Single-stage stock-tank flash of a private fluid copy, expressed in cubic metres per second. */
final class StandardPhaseVolumes {
  final double oil;
  final double gas;
  final double water;

  /**
   * Flashes the supplied working fluid at 15 degrees Celsius and atmospheric pressure.
   *
   * @param fluid isolated fluid or phase, owned by this calculation
   */
  StandardPhaseVolumes(SystemInterface fluid) {
    fluid.setTemperature(288.15);
    fluid.setPressure(1.01325);
    new ThermodynamicOperations(fluid).TPflash();
    oil = volume(fluid, "oil");
    gas = volume(fluid, "gas");
    water = volume(fluid, "aqueous");
  }

  private static double volume(SystemInterface fluid, String phase) {
    return fluid.hasPhaseType(phase) ? fluid.getPhase(phase).getFlowRate("m3/sec") : 0.0;
  }
}
