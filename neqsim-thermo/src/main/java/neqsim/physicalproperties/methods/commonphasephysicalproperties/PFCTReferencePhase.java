package neqsim.physicalproperties.methods.commonphasephysicalproperties;

import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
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
   * Selects the methane root on the same side as the real phase: the liquid root for a dense phase, and the gas root
   * for a light one.
   *
   * <p>
   * Methane at the scaled temperature and pressure can cross its own boiling line before the real phase boils. The
   * stable root is then a gas, while the real phase is still a liquid, and the viscosity becomes 10 to 28 times too
   * low. The solved volume decides, since a phase label can change while the liquid root is still occupied.
   * </p>
   *
   * @param properties target physical properties
   * @param reference initialized two-root SRK methane reference system
   * @return root on the same side as the target phase, or the minimum-Gibbs root when methane has one root or the
   * volume of the target is unknown
   */
  public static PhaseInterface select(PhysicalProperties properties, SystemInterface reference) {
    PhaseInterface target = properties == null ? null : properties.getPhase();
    PhaseInterface first = reference.getPhase(0);
    PhaseInterface second = reference.getPhase(1);
    double v0 = first.getMolarVolume();
    double v1 = second.getMolarVolume();
    boolean twoRoots = v0 > 0.0 && v1 > 0.0 && Double.isFinite(v0) && Double.isFinite(v1) && v0 != v1;
    double volume = target == null ? Double.NaN : target.getMolarVolume();
    if (!twoRoots || !(volume > 0.0) || !Double.isFinite(volume)) {
      return reference.getLowestGibbsEnergyPhase();
    }
    boolean dense = volume < criticalVolume(target);
    return v0 < v1 == dense ? first : second;
  }

  /**
   * Adds up the critical volumes of the SRK equation, where the critical compressibility is 1/3.
   *
   * @param target phase whose transport properties are being evaluated
   * @return molar volume in the internal unit of the equation of state, 1e-5 m3/mol
   */
  private static double criticalVolume(PhaseInterface target) {
    double sum = 0.0;
    for (int i = 0; i < target.getNumberOfComponents(); i++) {
      ComponentInterface component = target.getComponent(i);
      if (component.getTC() > 0.0 && component.getPC() > 0.0) {
        sum += component.getx() * ThermodynamicConstantsInterface.R * component.getTC() / (3.0 * component.getPC());
      }
    }
    return sum;
  }
}
