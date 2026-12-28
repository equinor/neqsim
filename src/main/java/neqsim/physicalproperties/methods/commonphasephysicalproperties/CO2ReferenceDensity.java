package neqsim.physicalproperties.methods.commonphasephysicalproperties;

import neqsim.thermo.phase.PhaseGERG2004Eos;
import neqsim.thermo.phase.PhaseGERG2008Eos;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseSpanWagnerEos;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.util.spanwagner.NeqSimSpanWagner;

/**
 * Supplies the mass density for the pure-CO2 reference correlations of viscosity and thermal conductivity.
 *
 * <p>
 * These correlations were fitted with densities of the Span-Wagner reference equation. In the dense phase a small error
 * in density becomes a several times larger error in the property, so the density of a cubic equation of state is not
 * accurate enough. A phase that already uses a reference equation keeps its own density. For every other phase the
 * density is solved from the Span-Wagner equation at the temperature and pressure of the phase.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class CO2ReferenceDensity {
  /** Critical molar density of CO2 in mol/m3, which separates gas-like from liquid-like states. */
  private static final double CRITICAL_MOLAR_DENSITY = 10624.9063;
  /** Largest mass density in kg/m3 that is accepted from a phase. */
  private static final double MAXIMUM_DENSITY = 1.0e6;

  /** Prevents construction of this utility class. */
  private CO2ReferenceDensity() {
  }

  /**
   * Gives the density to use in a pure-CO2 reference correlation.
   *
   * @param phase pure-CO2 phase with temperature in K and pressure in bara
   * @return mass density in kg/m3, or NaN when the reference equation has no fluid root at this state
   */
  public static double getMassDensity(PhaseInterface phase) {
    double phaseDensity = phase.getDensity();
    boolean usable = Double.isFinite(phaseDensity) && phaseDensity > 0.0 && phaseDensity <= MAXIMUM_DENSITY;
    if (usable && hasReferenceDensity(phase)) {
      return phaseDensity;
    }
    // The density of the phase, and not its label, selects the gas or the liquid root. A dense supercritical or
    // compressed state can be labelled gas, and both saturated phases must keep their own root when the cubic and the
    // reference saturation pressure differ a little.
    double molarMass = phase.getComponent(0).getMolarMass();
    double guess = usable ? phaseDensity / molarMass : typicalMolarDensity(phase.getType());
    return NeqSimSpanWagner.getDensityNear(phase.getTemperature(), phase.getPressure() * 1.0e5, guess) * molarMass;
  }

  /**
   * Tells whether the equation of state of the phase gives CO2 densities of reference quality.
   *
   * @param phase phase to check
   * @return true for the Span-Wagner, GERG-2004, GERG-2008 and EOS-CG equations
   */
  private static boolean hasReferenceDensity(PhaseInterface phase) {
    // EOS-CG is a subclass of the GERG-2008 phase.
    return phase instanceof PhaseSpanWagnerEos || phase instanceof PhaseGERG2008Eos
        || phase instanceof PhaseGERG2004Eos;
  }

  /**
   * Gives a molar density on the gas or liquid side of the critical density for a phase without a usable density.
   *
   * @param type phase label
   * @return molar density in mol/m3
   */
  private static double typicalMolarDensity(PhaseType type) {
    boolean liquid = type == PhaseType.LIQUID || type == PhaseType.OIL || type == PhaseType.AQUEOUS;
    return liquid ? 2.0 * CRITICAL_MOLAR_DENSITY : 0.5 * CRITICAL_MOLAR_DENSITY;
  }
}
