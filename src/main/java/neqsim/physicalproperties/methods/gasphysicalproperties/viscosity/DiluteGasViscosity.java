package neqsim.physicalproperties.methods.gasphysicalproperties.viscosity;

import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.KTAViscosityMethod;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.phase.PhaseInterface;

/**
 * Viscosity of gases at low pressure, where it depends on temperature and composition only.
 *
 * <p>
 * Pure gases use the Chung et al. (1988) equation with the collision integral of Neufeld. Helium uses its own
 * correlation, because quantum effects make the critical temperature a poor measure of how helium molecules attract
 * each other. Mixtures use the rule of Wilke. All equations are in Poling, Prausnitz and O'Connell, The Properties of
 * Gases and Liquids, 5th ed., chapter 9.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class DiluteGasViscosity {
  /** Methane temperature [K] up to which the methane reference equation is used alone. */
  private static final double REFERENCE_LIMIT_START = 1500.0;

  /** Methane temperature [K] from which the dilute part comes from this class alone. */
  private static final double REFERENCE_LIMIT_END = 2000.0;

  /** Converts micropoise to Pa s. */
  private static final double MICROPOISE = 1.0e-7;

  /**
   * Private constructor, since the class has static methods only.
   */
  private DiluteGasViscosity() {
  }

  /**
   * Calculates the viscosity of a pure gas at low pressure.
   *
   * @param component component with critical properties, acentric factor and dipole moment
   * @param temperature temperature in K
   * @return viscosity in Pa s; not finite when the critical properties are missing
   */
  public static double ofComponent(ComponentInterface component, double temperature) {
    if ("helium".equalsIgnoreCase(component.getComponentName())) {
      return KTAViscosityMethod.heliumViscosity(temperature);
    }
    double criticalTemperature = component.getTC();
    double criticalVolume = component.getCriticalVolume(); // cm3/mol
    double molarMass = component.getMolarMass() * 1000.0; // g/mol
    double reducedDipole = 131.3 * component.getDebyeDipoleMoment() / Math.sqrt(criticalVolume * criticalTemperature);

    // Eq. 9-4.10: correction for shape, polarity and hydrogen bonds
    double shapeFactor = 1.0 - 0.2756 * component.getAcentricFactor() + 0.059035 * Math.pow(reducedDipole, 4)
        + component.getViscosityCorrectionFactor();

    // Eq. 9-4.8 and 9-4.3: collision integral at the reduced temperature
    double reducedTemperature = 1.2593 * temperature / criticalTemperature;
    double collisionIntegral = 1.16145 * Math.pow(reducedTemperature, -0.14874)
        + 0.52487 * Math.exp(-0.77320 * reducedTemperature) + 2.16178 * Math.exp(-2.43787 * reducedTemperature);

    // Eq. 9-4.7
    return 40.785 * shapeFactor * Math.sqrt(molarMass * temperature)
        / (Math.pow(criticalVolume, 2.0 / 3.0) * collisionIntegral) * MICROPOISE;
  }

  /**
   * Calculates the viscosity of a gas mixture at low pressure with the rule of Wilke (eq. 9-5.13 and 9-5.14).
   *
   * @param phase phase with temperature and composition
   * @return viscosity in Pa s; zero for a phase without composition
   */
  public static double ofMixture(PhaseInterface phase) {
    int count = phase.getNumberOfComponents();
    double[] pure = new double[count];
    for (int i = 0; i < count; i++) {
      if (phase.getComponent(i).getx() > 0.0) {
        pure[i] = ofComponent(phase.getComponent(i), phase.getTemperature());
      }
    }
    double viscosity = 0.0;
    for (int i = 0; i < count; i++) {
      double fraction = phase.getComponent(i).getx();
      if (fraction > 0.0) {
        viscosity += fraction * pure[i] / collisionWeight(phase, pure, i);
      }
    }
    return viscosity;
  }

  /**
   * Sums how much the other molecules slow down the transport by one component in the rule of Wilke.
   *
   * @param phase phase with composition
   * @param pure viscosity of the pure components
   * @param i index of the component
   * @return sum of mole fraction times interaction factor, 1 for a pure gas
   */
  private static double collisionWeight(PhaseInterface phase, double[] pure, int i) {
    double massI = phase.getComponent(i).getMolarMass();
    double sum = 0.0;
    for (int j = 0; j < pure.length; j++) {
      double fraction = phase.getComponent(j).getx();
      if (fraction > 0.0) {
        double massJ = phase.getComponent(j).getMolarMass();
        double root = 1.0 + Math.sqrt(pure[i] / pure[j] * Math.sqrt(massJ / massI));
        sum += fraction * root * root / Math.sqrt(8.0 * (1.0 + massI / massJ));
      }
    }
    return sum;
  }

  /**
   * Replaces the dilute part of a corresponding-states viscosity where the methane equation does not hold.
   *
   * <p>
   * Corresponding states scale helium at 20 °C to methane at more than 10,000 K, and hydrogen at 150 °C to 2,430 K. The
   * polynomial for methane falls above about 1,500 K and becomes negative. Between 1,500 and 2,000 K the result changes
   * gradually to the dilute viscosity of the gas itself, plus the effect of pressure from the methane equation.
   * </p>
   *
   * @param phase phase with temperature and composition
   * @param referenceTemperature temperature of methane in the corresponding state, in K
   * @param viscosity viscosity from corresponding states in Pa s
   * @param pressureEffect part of that viscosity that comes from the density, in Pa s
   * @return viscosity in Pa s
   */
  public static double replaceHotReference(PhaseInterface phase, double referenceTemperature, double viscosity,
      double pressureEffect) {
    if (!(referenceTemperature > REFERENCE_LIMIT_START)) {
      return viscosity;
    }
    double gas = ofMixture(phase) + Math.max(0.0, pressureEffect);
    if (!(gas > 0.0) || Double.isInfinite(gas)) {
      return viscosity; // critical properties are missing; a negative value gives a warning in PhysicalProperties
    }
    double weight = Math.min(1.0,
        (referenceTemperature - REFERENCE_LIMIT_START) / (REFERENCE_LIMIT_END - REFERENCE_LIMIT_START));
    return (1.0 - weight) * viscosity + weight * gas;
  }
}
