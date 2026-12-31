package neqsim.thermo.util;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;

/**
 * Tells whether a fluid phase is dense like a liquid, whatever its name is.
 *
 * <p>
 * Above the critical temperature there is no boiling point, and a single phase is then named gas also when it is as
 * heavy as a liquid. Pure CO2 at 100 bara is named liquid at 25 °C (818 kg/m3) and gas at 31.5 °C (756 kg/m3), although
 * nothing happens between the two states. The name is correct as a phase label, but it cannot be used to choose between
 * a rule for gas and a rule for liquid.
 * </p>
 *
 * <p>
 * This class compares the molar density of the phase with the critical density of its composition. The ratio is the
 * reduced density. It is 1 at the critical point, changes smoothly with temperature and pressure, is above 1 for
 * liquids and far below 1 for ordinary gas. A phase is called dense from a reduced density of 1.
 * </p>
 *
 * <p>
 * The critical volume of a component is Zc R Tc / Pc with Zc = 0.2918 - 0.0928 omega, the same expression as for oil
 * fractions with given critical properties. The critical volumes in the component database are not used, because many
 * components have a placeholder there. For a mixture the critical volumes are weighted with the mole fractions (Kay's
 * rule). This is an estimate of a few percent for CO2 with impurities and natural gas, and it is not the true critical
 * point of the mixture. No flash is needed.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class DensePhaseClassifier {
  /** Reduced density from which a phase is called dense. */
  public static final double DENSE_REDUCED_DENSITY = 1.0;
  /** Critical compressibility factor of a component with zero acentric factor. */
  private static final double SIMPLE_FLUID_CRITICAL_Z = 0.2918;
  /** Decrease of the critical compressibility factor with the acentric factor. */
  private static final double ACENTRIC_SLOPE = 0.0928;
  /** Largest acentric factor used in the expression, so that very heavy components keep a positive volume. */
  private static final double LARGEST_ACENTRIC_FACTOR = 1.5;
  /** Molar volumes of the phases are in 1e-5 m3/mol. */
  private static final double MOLAR_VOLUME_UNIT = 1.0e-5;
  /** Pa in one bar. */
  private static final double PASCAL_PER_BAR = 1.0e5;

  /** Prevents creation of objects. */
  private DensePhaseClassifier() {
  }

  /**
   * Tells whether a phase is dense like a liquid.
   *
   * @param phase phase of a flashed fluid
   * @return true from a reduced density of {@value #DENSE_REDUCED_DENSITY}, false for lighter phases and when the
   * reduced density is not known
   */
  public static boolean isDense(PhaseInterface phase) {
    return getReducedDensity(phase) >= DENSE_REDUCED_DENSITY;
  }

  /**
   * Tells whether a fluid has a phase that is named gas but is dense like a liquid.
   *
   * @param fluid flashed fluid
   * @return true for example for pure CO2 at 40 °C and 100 bara
   */
  public static boolean hasDenseGas(SystemInterface fluid) {
    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      if (fluid.getPhase(i).getType() == PhaseType.GAS && isDense(fluid.getPhase(i))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Calculates the density of a phase divided by the estimated critical density of its composition.
   *
   * @param phase phase of a flashed fluid
   * @return reduced density, or NaN for solids, hydrate and wax and when the volume or critical data are missing
   */
  public static double getReducedDensity(PhaseInterface phase) {
    if (!isFluid(phase.getType())) {
      return Double.NaN;
    }
    double molarVolume = phase.getMolarVolume() * MOLAR_VOLUME_UNIT;
    double criticalVolume = estimateCriticalVolume(phase);
    return molarVolume > 0.0 && Double.isFinite(molarVolume) ? criticalVolume / molarVolume : Double.NaN;
  }

  /**
   * Estimates the critical molar volume of the composition of a phase.
   *
   * @param phase phase with mole fractions
   * @return critical volume in m3/mol, or NaN when a component that is present has no critical data
   */
  private static double estimateCriticalVolume(PhaseInterface phase) {
    double volume = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface component = phase.getComponent(i);
      double fraction = component.getx();
      if (fraction > 0.0) {
        volume += fraction * criticalVolume(component);
      }
    }
    return volume > 0.0 && Double.isFinite(volume) ? volume : Double.NaN;
  }

  /**
   * Estimates the critical molar volume of one component from its critical temperature and pressure.
   *
   * @param component component with critical data
   * @return critical volume in m3/mol, or NaN without usable critical data
   */
  private static double criticalVolume(ComponentInterface component) {
    double temperature = component.getTC();
    double pressure = component.getPC() * PASCAL_PER_BAR;
    if (!(temperature > 0.0) || !(pressure > 0.0)) {
      return Double.NaN;
    }
    double acentricFactor = Math.min(component.getAcentricFactor(), LARGEST_ACENTRIC_FACTOR);
    double compressibility = SIMPLE_FLUID_CRITICAL_Z - ACENTRIC_SLOPE * acentricFactor;
    return compressibility * ThermodynamicConstantsInterface.R * temperature / pressure;
  }

  /**
   * Tells whether a phase label is for a fluid.
   *
   * @param type phase label
   * @return true for gas and liquids
   */
  private static boolean isFluid(PhaseType type) {
    return type == PhaseType.GAS || type == PhaseType.LIQUID || type == PhaseType.OIL || type == PhaseType.AQUEOUS;
  }
}
