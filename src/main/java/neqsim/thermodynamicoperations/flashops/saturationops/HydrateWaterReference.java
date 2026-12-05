package neqsim.thermodynamicoperations.flashops.saturationops;

import static neqsim.thermo.ThermodynamicConstantsInterface.R;

import neqsim.thermo.component.ComponentHydrate;
import neqsim.thermo.component.ComponentHydrateGF;
import neqsim.thermo.component.ComponentHydratePVTsim;
import neqsim.thermo.system.SystemInterface;

/**
 * Pure ice Ih chemical potential on the fugacity scale of the hydrate host. Both lattices and all guest mixtures share
 * the same ice reference.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
final class HydrateWaterReference {
  private MethaneIceHydrateEquilibrium calibration;

  /**
   * Evaluates the ice fugacity. The GF model has an absolute empty lattice fugacity, while the PVTsim model references
   * pure liquid water.
   *
   * @param system flashed fluid with an incipient hydrate phase
   * @return fugacity in bar or infinity when ice is excluded
   */
  double iceFugacity(SystemInterface system) {
    double t = system.getTemperature();
    if (t > 278.15) {
      return Double.POSITIVE_INFINITY;
    }
    double p = system.getPressure();
    ComponentHydrate host = (ComponentHydrate) system.getPhase(4).getComponent("water");
    if (host instanceof ComponentHydrateGF) {
      if (calibration == null) {
        calibration = new MethaneIceHydrateEquilibrium();
      }
      double sat = host.getEmptyHydrateStructureVapourPressure(0, t);
      return sat * Math
          .exp(host.getMolarVolumeHydrate(0, t) * (p - sat) * 1e5 / (R * t) - calibration.emptyLatticeDifference(t, p));
    }
    if (host instanceof ComponentHydratePVTsim) {
      return ((ComponentHydratePVTsim) host).iceWaterFugacity(t, p);
    }
    return Double.POSITIVE_INFINITY;
  }
}
