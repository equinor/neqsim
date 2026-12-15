package neqsim.physicalproperties.methods.commonphasephysicalproperties;

import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSrkEos;
import neqsim.thermo.system.SystemInterface;

/**
 * Methane reference root selection shared by PFCT conductivity and viscosity.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
public final class PFCTReferencePhase {
  /** Prevent instantiation. */
  private PFCTReferencePhase() {
  }

  /**
   * Keep a dense pure SRK hydrocarbon on the liquid reference branch. Methane can cross its own saturation curve at the
   * scaled state before the target boils. Use the solved volume, since the target phase label can change while the
   * liquid root is still occupied.
   *
   * @param properties target physical properties
   * @param reference initialized two-root SRK methane reference system
   * @return denser available root for liquid targets, otherwise the usual minimum-Gibbs root
   */
  public static PhaseInterface select(PhysicalProperties properties, SystemInterface reference) {
    if (isDenseHydrocarbon(properties == null ? null : properties.getPhase())) {
      PhaseInterface first = reference.getPhase(0);
      PhaseInterface second = reference.getPhase(1);
      double v0 = first.getMolarVolume();
      double v1 = second.getMolarVolume();
      if (v0 > 0.0 && v1 > 0.0 && Double.isFinite(v0) && Double.isFinite(v1) && v0 != v1) {
        return v0 < v1 ? first : second;
      }
    }
    return reference.getLowestGibbsEnergyPhase();
  }

  /**
   * Identify liquid-like pure hydrocarbon states using the unshifted SRK volume.
   *
   * @param target phase whose transport properties are being evaluated
   * @return true for the dense subcritical branch of the standard SRK model
   */
  private static boolean isDenseHydrocarbon(PhaseInterface target) {
    if (target == null || target.getClass() != PhaseSrkEos.class || target.getNumberOfComponents() != 1) {
      return false;
    }
    ComponentInterface component = target.getComponent(0);
    if (!component.isHydrocarbon() || target.getTemperature() >= component.getTC()) {
      return false;
    }
    // Untranslated SRK has Zc = 1/3. Use the EOS volume in internal units, before density corrections.
    double criticalVolume = ThermodynamicConstantsInterface.R * component.getTC() / (3.0 * component.getPC());
    double volume = target.getMolarVolume();
    return volume > 0.0 && volume < criticalVolume;
  }
}
