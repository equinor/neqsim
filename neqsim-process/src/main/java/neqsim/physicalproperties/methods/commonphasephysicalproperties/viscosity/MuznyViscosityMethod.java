package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseLeachmanEos;
import neqsim.thermo.util.leachman.NeqSimLeachman;

/**
 * Viscosity of pure normal hydrogen by Muzny, Huber and Kazakov, J. Chem. Eng. Data 58, 969-979 (2013),
 * doi:10.1021/je301273j.
 *
 * <p>
 * The viscosity is the sum of three terms: the dilute gas, a term that is linear in density (Rainwater-Friend theory)
 * and a residual term for the dense fluid. The correlation covers the triple point to 1000 K and pressures up to 200
 * MPa.
 * </p>
 *
 * <p>
 * It was fitted with densities of the Leachman reference equation. A cubic equation of state is not accurate enough for
 * the dense fluid, so the density is solved from the Leachman equation at the temperature and pressure of the phase.
 * </p>
 *
 * @author esol
 * @version 1.1
 */
public class MuznyViscosityMethod extends Viscosity {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Molar mass of hydrogen in g/mol. */
  private static final double MOLAR_MASS = 2.01588;
  /** Critical temperature that scales the residual term, in K. */
  private static final double CRITICAL_TEMPERATURE = 33.145;
  /** Density that scales the residual term, in kg/m3. */
  private static final double DENSITY_SCALE = 90.909090909;
  /** Lennard-Jones length parameter sigma in nm. */
  private static final double LENGTH_SCALE = 0.297;
  /** Lennard-Jones energy parameter epsilon/kB in K. */
  private static final double ENERGY_SCALE = 30.41;
  /**
   * Converts the dimensionless second viscosity virial coefficient to m3/kg. The coefficient is defined per molecule,
   * so sigma cubed is multiplied by the number of molecules per mass, N_A/M. With sigma in nm and M in g/mol the powers
   * of ten combine to N_A * 1e-24.
   */
  private static final double VIRIAL_SCALE = 0.602214076 * LENGTH_SCALE * LENGTH_SCALE * LENGTH_SCALE / MOLAR_MASS;
  /** Coefficients of the logarithm of the effective collision cross section, in powers of ln(T*). */
  private static final double[] CROSS_SECTION = {2.09630e-1, -4.55274e-1, 1.43602e-1, -3.35325e-2, 2.76981e-3};
  /** Coefficients of the reduced second viscosity virial coefficient, in powers of 1/T*. */
  private static final double[] VIRIAL = {-0.1870, 2.4871, 3.7151, -11.0972, 9.0965, -3.8292, 0.5166};

  /**
   * Constructor for MuznyViscosityMethod.
   *
   * @param phase a {@link neqsim.physicalproperties.system.PhysicalProperties} object
   */
  public MuznyViscosityMethod(PhysicalProperties phase) {
    super(phase);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * A phase that is not pure hydrogen is refused with an {@link Error}. The property initialization of a phase catches
   * exceptions and keeps the previous value, so an exception would leave a wrong viscosity without a message.
   * </p>
   */
  @Override
  public double calcViscosity() {
    PhaseInterface hydrogen = phase.getPhase();
    if (!isPureHydrogen(hydrogen)) {
      throw new Error("Muzny viscosity model supports pure hydrogen only");
    }
    return calculateViscosity(hydrogen.getTemperature(), referenceDensity(hydrogen));
  }

  /**
   * Tells whether normal hydrogen is the only component of a phase.
   *
   * @param phase phase to check
   * @return true for pure hydrogen
   */
  static boolean isPureHydrogen(PhaseInterface phase) {
    return phase.getNumberOfComponents() == 1 && "hydrogen".equalsIgnoreCase(phase.getComponent(0).getName());
  }

  /**
   * Gives the Leachman density of a pure hydrogen phase.
   *
   * <p>
   * Below the critical temperature the density of the phase, and not its pressure, selects the gas or the liquid root.
   * The saturation pressure of a cubic equation differs a little from the reference, so a saturated phase can be on the
   * other side of the reference saturation line. The density of the phase itself is used when the Leachman equation has
   * no root on that side.
   * </p>
   *
   * @param hydrogen pure hydrogen phase
   * @return mass density in kg/m3
   */
  private static double referenceDensity(PhaseInterface hydrogen) {
    if (hydrogen instanceof PhaseLeachmanEos) {
      return hydrogen.getDensity_Leachman();
    }
    double phaseDensity = hydrogen.getDensity();
    double density = new NeqSimLeachman(hydrogen, "normal").getDensityOnSideOf(phaseDensity);
    return Double.isNaN(density) ? phaseDensity : density;
  }

  /**
   * Evaluates the correlation without an equation of state or a flash.
   *
   * @param temperature temperature in K; the correlation is fitted from 13.96 to 1000 K
   * @param density mass density in kg/m3
   * @return viscosity in Pa s
   * @throws IllegalArgumentException if an input is not finite, the temperature is not positive, the density is
   * negative, or the result has no physical meaning
   */
  public static double calculateViscosity(double temperature, double density) {
    if (!Double.isFinite(temperature) || temperature <= 0.0 || !Double.isFinite(density) || density < 0.0) {
      throw new IllegalArgumentException("Hydrogen viscosity requires a positive temperature in K and a nonnegative "
          + "density in kg/m3, but got " + temperature + " K and " + density + " kg/m3");
    }
    double reducedTemperature = temperature / ENERGY_SCALE;
    double crossSection = Math.exp(polynomial(CROSS_SECTION, Math.log(reducedTemperature)));
    double dilute = 0.021357 * Math.sqrt(MOLAR_MASS * temperature) / (LENGTH_SCALE * LENGTH_SCALE * crossSection);
    double initialDensity = dilute * VIRIAL_SCALE * polynomial(VIRIAL, 1.0 / reducedTemperature) * density;
    double viscosity = (dilute + initialDensity + residual(temperature, density)) * 1.0e-6;
    if (!Double.isFinite(viscosity) || viscosity <= 0.0) {
      throw new IllegalArgumentException("The hydrogen viscosity correlation has no physical result at " + temperature
          + " K and " + density + " kg/m3");
    }
    return viscosity;
  }

  /**
   * Calculates the part of the viscosity that dominates in the dense fluid.
   *
   * @param temperature temperature in K
   * @param density mass density in kg/m3
   * @return residual viscosity in micropascal second
   */
  private static double residual(double temperature, double density) {
    double t = temperature / CRITICAL_TEMPERATURE;
    double r2 = density / DENSITY_SCALE * (density / DENSITY_SCALE);
    double exponent = 4.56334068e-2 * t + 2.32797868e-1 / t + 9.58326120e-1 * r2 / (1.27941189e-1 + t)
        + 3.63576595e-1 * r2 * r2 * r2;
    return 6.43449673 * r2 * Math.exp(exponent);
  }

  /**
   * Evaluates a polynomial with Horner's scheme, which needs no power functions.
   *
   * @param coefficients coefficients in rising order
   * @param x variable
   * @return value of the polynomial
   */
  private static double polynomial(double[] coefficients, double x) {
    double sum = 0.0;
    for (int i = coefficients.length - 1; i >= 0; i--) {
      sum = sum * x + coefficients[i];
    }
    return sum;
  }
}
