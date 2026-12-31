package neqsim.thermo.phase;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentInterface;

/**
 * Immutable derivative state for the extended Debye-Huckel Helmholtz contribution used by
 * {@link PhaseElectrolyteCPAMM}.
 *
 * <p>
 * All derivatives are generated from the same scalar expression at fixed total volume, temperature and component
 * amounts. Internal volume derivatives use cubic metres; callers convert to NeqSim's pressure-scaled volume coordinate
 * at the phase boundary.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class DebyeHuckelDerivativeState {
  /** Vacuum permittivity [F/m]. */
  private static final double VACUUM_PERMITTIVITY = 8.854187817e-12;
  /** Elementary charge [C]. */
  private static final double ELECTRON_CHARGE = 1.60217662e-19;
  /** Avogadro constant [1/mol]. */
  private static final double AVOGADRO = ThermodynamicConstantsInterface.avagadroNumber;
  /** Boltzmann constant [J/K]. */
  private static final double BOLTZMANN = ThermodynamicConstantsInterface.R / AVOGADRO;
  /** Helmholtz prefactor, {@code 1/(12*pi*N_A)}. */
  private static final double HELMHOLTZ_FACTOR = 1.0 / (12.0 * Math.PI * AVOGADRO);
  /** Amount derivatives of a state that holds volume derivatives only. */
  private static final double[] EMPTY_VECTOR = new double[0];
  /** Amount Hessian of a state that holds volume derivatives only. */
  private static final double[][] EMPTY_MATRIX = new double[0][0];

  /** Scalar contribution. */
  private final double value;
  /** First temperature derivative. */
  private final double dT;
  /** Second temperature derivative. */
  private final double dTT;
  /** First SI-volume derivative. */
  private final double dV;
  /** Second SI-volume derivative. */
  private final double dVV;
  /** Third SI-volume derivative. */
  private final double dVVV;
  /** Mixed temperature/SI-volume derivative. */
  private final double dTV;
  /** Component amount derivatives at fixed temperature and total volume. */
  private final double[] dN;
  /** Component amount-temperature derivatives. */
  private final double[] dNT;
  /** Component amount-SI-volume derivatives. */
  private final double[] dNV;
  /** Component amount Hessian. */
  private final double[][] dNN;

  /**
   * Builds the complete derivative state for a phase.
   *
   * @param phase initialized electrolyte phase
   */
  DebyeHuckelDerivativeState(PhaseElectrolyteCPAMM phase) {
    int count = phase.getNumberOfComponents();
    dN = new double[count];
    dNT = new double[count];
    dNV = new double[count];
    dNN = new double[count][count];

    double temperature = phase.getTemperature();
    double volume = phase.getMolarVolume() * phase.getNumberOfMolesInPhase() * 1e-5;
    PrimitiveState primitive = new PrimitiveState(phase, temperature, volume);
    if (!primitive.isActive()) {
      value = 0.0;
      dT = 0.0;
      dTT = 0.0;
      dV = 0.0;
      dVV = 0.0;
      dVVV = 0.0;
      dTV = 0.0;
      return;
    }

    IonSizes sizes = phase.isIonSpecificDebyeHuckel() ? new IonSizes(phase, phase.calcIonicStrengthSum()) : null;
    Kernel kernel = sizes == null ? new Kernel(primitive.kappa, primitive.meanDiameter)
        : new Kernel(primitive.kappa, sizes);
    value = -HELMHOLTZ_FACTOR * volume * kernel.value;

    double kappaT = primitive.kappa * primitive.logKappaT;
    double kappaTT = primitive.kappa * (primitive.logKappaTT + primitive.logKappaT * primitive.logKappaT);
    double kernelT = kernel.kappa * kappaT;
    double kernelTT = kernel.kappaKappa * kappaT * kappaT + kernel.kappa * kappaTT;
    dT = -HELMHOLTZ_FACTOR * volume * kernelT;
    dTT = -HELMHOLTZ_FACTOR * volume * kernelTT;

    double kappaV = primitive.kappa * primitive.logKappaV;
    double kappaVV = primitive.kappa * (primitive.logKappaVV + primitive.logKappaV * primitive.logKappaV);
    double kappaVVV = primitive.kappa * (primitive.logKappaVVV + 3.0 * primitive.logKappaV * primitive.logKappaVV
        + primitive.logKappaV * primitive.logKappaV * primitive.logKappaV);
    double kernelV = kernel.kappa * kappaV;
    double kernelVV = kernel.kappaKappa * kappaV * kappaV + kernel.kappa * kappaVV;
    double kernelVVV = kernel.kappaKappaKappa * kappaV * kappaV * kappaV + 3.0 * kernel.kappaKappa * kappaV * kappaVV
        + kernel.kappa * kappaVVV;
    dV = -HELMHOLTZ_FACTOR * (kernel.value + volume * kernelV);
    dVV = -HELMHOLTZ_FACTOR * (2.0 * kernelV + volume * kernelVV);
    dVVV = -HELMHOLTZ_FACTOR * (3.0 * kernelVV + volume * kernelVVV);

    double kappaTV = primitive.kappa * (primitive.logKappaT * primitive.logKappaV + primitive.logKappaTV);
    double kernelTV = kernel.kappaKappa * kappaT * kappaV + kernel.kappa * kappaTV;
    dTV = -HELMHOLTZ_FACTOR * (kernelT + volume * kernelTV);

    // At fixed kappa differentiate either K(kappa, mean d) or sum_i w_i K(kappa, d_i).
    // Include ions present at zero amount because their first derivative need not be zero.
    double[] fixedN = new double[count];
    double[] mixedN = new double[count];
    for (int i = 0; i < count; i++) {
      if (sizes == null) {
        fixedN[i] = kernel.diameter * primitive.meanDiameterN[i];
        mixedN[i] = kernel.kappaDiameter * primitive.meanDiameterN[i];
      } else if (sizes.chargeRatio[i] != 0.0) {
        double chi = primitive.kappa * sizes.diameter[i];
        double squared = primitive.kappa * primitive.kappa;
        fixedN[i] = sizes.chargeRatio[i]
            * (squared * primitive.kappa * PhaseElectrolyteCPAMM.calcTauDH(chi) - kernel.value);
        mixedN[i] = sizes.chargeRatio[i] * (3.0 * squared / (1.0 + chi) - kernel.kappa);
      }
    }
    for (int i = 0; i < count; i++) {
      double kappaN = primitive.kappa * primitive.logKappaN[i];
      double kernelN = kernel.kappa * kappaN + fixedN[i];
      dN[i] = -HELMHOLTZ_FACTOR * volume * kernelN;

      double kappaNT = primitive.kappa * (primitive.logKappaN[i] * primitive.logKappaT + primitive.logKappaNT[i]);
      double kernelNT = kernel.kappaKappa * kappaN * kappaT + kernel.kappa * kappaNT + mixedN[i] * kappaT;
      dNT[i] = -HELMHOLTZ_FACTOR * volume * kernelNT;

      double kappaNV = primitive.kappa * (primitive.logKappaN[i] * primitive.logKappaV + primitive.logKappaNV[i]);
      double kernelNV = kernel.kappaKappa * kappaN * kappaV + kernel.kappa * kappaNV + mixedN[i] * kappaV;
      dNV[i] = -HELMHOLTZ_FACTOR * (kernelN + volume * kernelNV);

      for (int j = 0; j < count; j++) {
        double kappaNj = primitive.kappa * primitive.logKappaN[j];
        double kappaNN = primitive.kappa
            * (primitive.logKappaN[i] * primitive.logKappaN[j] + primitive.logKappaNN[i][j]);
        double fixedNN = sizes == null
            ? kernel.diameterDiameter * primitive.meanDiameterN[i] * primitive.meanDiameterN[j]
                + kernel.diameter * primitive.meanDiameterNN[i][j]
            : -sizes.chargeRatio[i] * fixedN[j] - sizes.chargeRatio[j] * fixedN[i];
        double kernelNN = kernel.kappaKappa * kappaN * kappaNj + kernel.kappa * kappaNN + kappaN * mixedN[j]
            + mixedN[i] * kappaNj + fixedNN;
        dNN[i][j] = -HELMHOLTZ_FACTOR * volume * kernelNN;
      }
    }
  }

  /**
   * Builds the value and the volume derivatives only, for a trial volume of the molar-volume iteration.
   *
   * <p>
   * Temperature and amounts are fixed during that iteration, so everything that depends on them is taken from the
   * basis. The formulas are those of the complete state. The temperature derivatives are NaN and the amount derivatives
   * are empty: a state built here must be replaced by a complete state before anything but the volume derivatives is
   * read.
   * </p>
   *
   * @param basis temperature- and amount-dependent inputs
   * @param volume total SI volume [m3]
   */
  DebyeHuckelDerivativeState(VolumeBasis basis, double volume) {
    dN = EMPTY_VECTOR;
    dNT = EMPTY_VECTOR;
    dNV = EMPTY_VECTOR;
    dNN = EMPTY_MATRIX;
    dT = Double.NaN;
    dTT = Double.NaN;
    dTV = Double.NaN;

    double kappa = 0.0;
    double eta = 0.0;
    if (basis.ionicStrength >= 1e-30 && volume >= 1e-30 && basis.temperature > 0.0) {
      eta = basis.packingMoment / volume;
      double mixturePermittivity = basis.solventPermittivity * (1.0 - eta) / (1.0 + eta / 2.0);
      if (mixturePermittivity > 0.0 && Double.isFinite(mixturePermittivity)) {
        kappa = Math.sqrt(ELECTRON_CHARGE * ELECTRON_CHARGE * AVOGADRO * basis.ionicStrength
            / (VACUUM_PERMITTIVITY * mixturePermittivity * BOLTZMANN * basis.temperature * volume));
      }
    }
    if (!(kappa > 0.0) || !Double.isFinite(kappa)) {
      value = 0.0;
      dV = 0.0;
      dVV = 0.0;
      dVVV = 0.0;
      return;
    }

    double d = (1.0 - eta) * (2.0 + eta);
    double q = 3.0 * eta / d;
    double qEta = 3.0 * (2.0 + eta * eta) / (d * d);
    double qEtaEta = 6.0 * (2.0 + 6.0 * eta + eta * eta * eta) / (d * d * d);
    double logKappaV = -(1.0 + q) / (2.0 * volume);
    double logKappaVV = (1.0 + q + eta * qEta) / (2.0 * volume * volume);
    double logKappaVVV = -(2.0 + 2.0 * q + 4.0 * eta * qEta + eta * eta * qEtaEta) / (2.0 * volume * volume * volume);

    Kernel kernel = basis.sizes == null ? new Kernel(kappa, basis.meanDiameter) : new Kernel(kappa, basis.sizes);
    value = -HELMHOLTZ_FACTOR * volume * kernel.value;
    double kappaV = kappa * logKappaV;
    double kappaVV = kappa * (logKappaVV + logKappaV * logKappaV);
    double kappaVVV = kappa * (logKappaVVV + 3.0 * logKappaV * logKappaVV + logKappaV * logKappaV * logKappaV);
    double kernelV = kernel.kappa * kappaV;
    double kernelVV = kernel.kappaKappa * kappaV * kappaV + kernel.kappa * kappaVV;
    double kernelVVV = kernel.kappaKappaKappa * kappaV * kappaV * kappaV + 3.0 * kernel.kappaKappa * kappaV * kappaVV
        + kernel.kappa * kappaVVV;
    dV = -HELMHOLTZ_FACTOR * (kernel.value + volume * kernelV);
    dVV = -HELMHOLTZ_FACTOR * (2.0 * kernelV + volume * kernelVV);
    dVVV = -HELMHOLTZ_FACTOR * (3.0 * kernelVV + volume * kernelVVV);
  }

  /**
   * Temperature- and amount-dependent inputs of the Debye-Huckel term, constant during a molar-volume iteration.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  static final class VolumeBasis {
    /** Temperature [K]. */
    private final double temperature;
    /** Sum of amount times squared charge [mol]. */
    private final double ionicStrength;
    /** Charge-weighted mean ion diameter [m]. */
    private final double meanDiameter;
    /** Packing fraction of the ions times total volume [m3]. */
    private final double packingMoment;
    /** Solvent permittivity. */
    private final double solventPermittivity;
    /** Fixed per-ion screening weights, or null for mean-diameter screening. */
    private final IonSizes sizes;

    /**
     * Collects the inputs from a phase.
     *
     * @param phase electrolyte phase with current temperature and amounts
     */
    VolumeBasis(PhaseElectrolyteCPAMM phase) {
      temperature = phase.getTemperature();
      double strength = 0.0;
      double diameterMoment = 0.0;
      double packing = 0.0;
      int count = phase.getNumberOfComponents();
      for (int i = 0; i < count; i++) {
        ComponentInterface component = phase.getComponent(i);
        double charge = component.getIonicCharge();
        if (charge != 0.0) {
          double sigma = component.getLennardJonesMolecularDiameter() * 1e-10;
          double amount = component.getNumberOfMolesInPhase();
          strength += amount * charge * charge;
          diameterMoment += amount * charge * charge * sigma;
          if (phase.reducesPermittivityWithIons()) {
            packing += amount * (AVOGADRO * Math.PI / 6.0 * sigma * sigma * sigma);
          }
        }
      }
      ionicStrength = strength;
      sizes = phase.isIonSpecificDebyeHuckel() && strength >= 1e-30 ? new IonSizes(phase, strength) : null;
      packingMoment = packing;
      if (strength < 1e-30 || temperature <= 0.0) {
        meanDiameter = 0.0;
        solventPermittivity = 0.0;
      } else {
        meanDiameter = diameterMoment / strength;
        solventPermittivity = phase.solventState(temperature).value;
      }
    }
  }

  /**
   * Gets the scalar extended Debye-Huckel contribution.
   *
   * @return scalar contribution
   */
  double getValue() {
    return value;
  }

  /**
   * Gets the first temperature derivative.
   *
   * @return first temperature derivative
   */
  double getDT() {
    return dT;
  }

  /**
   * Gets the second temperature derivative.
   *
   * @return second temperature derivative
   */
  double getDTT() {
    return dTT;
  }

  /**
   * Gets the first SI-volume derivative.
   *
   * @return first SI-volume derivative
   */
  double getDV() {
    return dV;
  }

  /**
   * Gets the second SI-volume derivative.
   *
   * @return second SI-volume derivative
   */
  double getDVV() {
    return dVV;
  }

  /**
   * Gets the third SI-volume derivative.
   *
   * @return third SI-volume derivative
   */
  double getDVVV() {
    return dVVV;
  }

  /**
   * Gets the mixed temperature and SI-volume derivative.
   *
   * @return mixed temperature/SI-volume derivative
   */
  double getDTV() {
    return dTV;
  }

  /**
   * Gets a component amount derivative.
   *
   * @param component component index
   * @return derivative at fixed temperature and total volume
   */
  double getDN(int component) {
    return dN[component];
  }

  /**
   * Gets a component amount-temperature derivative.
   *
   * @param component component index
   * @return mixed derivative
   */
  double getDNT(int component) {
    return dNT[component];
  }

  /**
   * Gets a component amount-SI-volume derivative.
   *
   * @param component component index
   * @return mixed derivative
   */
  double getDNV(int component) {
    return dNV[component];
  }

  /**
   * Gets a component amount Hessian element.
   *
   * @param first first component index
   * @param second second component index
   * @return mixed amount derivative
   */
  double getDNN(int first, int second) {
    return dNN[first][second];
  }

  /**
   * Primitive electrolyte state and derivatives used by the Helmholtz kernel.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class PrimitiveState {
    /** Debye screening parameter. */
    private final double kappa;
    /** Mean ion diameter. */
    private final double meanDiameter;
    /** First mean-diameter derivatives. */
    private final double[] meanDiameterN;
    /** Second mean-diameter derivatives. */
    private final double[][] meanDiameterNN;
    /** Log-kappa temperature derivative. */
    private final double logKappaT;
    /** Log-kappa second temperature derivative. */
    private final double logKappaTT;
    /** Log-kappa SI-volume derivative. */
    private final double logKappaV;
    /** Log-kappa second SI-volume derivative. */
    private final double logKappaVV;
    /** Log-kappa third SI-volume derivative. */
    private final double logKappaVVV;
    /** Log-kappa temperature-volume derivative. */
    private final double logKappaTV;
    /** Log-kappa component derivatives. */
    private final double[] logKappaN;
    /** Log-kappa component-temperature derivatives. */
    private final double[] logKappaNT;
    /** Log-kappa component-volume derivatives. */
    private final double[] logKappaNV;
    /** Log-kappa component Hessian. */
    private final double[][] logKappaNN;

    /**
     * Constructs primitive state derivatives.
     *
     * @param phase electrolyte phase
     * @param temperature temperature [K]
     * @param volume total SI volume [m3]
     */
    private PrimitiveState(PhaseElectrolyteCPAMM phase, double temperature, double volume) {
      int count = phase.getNumberOfComponents();
      meanDiameterN = new double[count];
      meanDiameterNN = new double[count][count];
      logKappaN = new double[count];
      logKappaNT = new double[count];
      logKappaNV = new double[count];
      logKappaNN = new double[count][count];

      double ionicStrength = 0.0;
      double diameterMoment = 0.0;
      double packingMoment = 0.0;
      double[] chargeSquared = new double[count];
      double[] diameterWeightedCharge = new double[count];
      double[] packingCoefficient = new double[count];
      for (int i = 0; i < count; i++) {
        ComponentInterface component = phase.getComponent(i);
        double charge = component.getIonicCharge();
        double sigma = component.getLennardJonesMolecularDiameter() * 1e-10;
        double amount = component.getNumberOfMolesInPhase();
        chargeSquared[i] = charge * charge;
        diameterWeightedCharge[i] = chargeSquared[i] * sigma;
        if (charge != 0.0) {
          packingCoefficient[i] = phase.reducesPermittivityWithIons() ? AVOGADRO * Math.PI / 6.0 * sigma * sigma * sigma
              : 0.0;
        }
        ionicStrength += amount * chargeSquared[i];
        diameterMoment += amount * diameterWeightedCharge[i];
        packingMoment += amount * packingCoefficient[i];
      }

      if (ionicStrength < 1e-30 || volume < 1e-30 || temperature <= 0.0) {
        kappa = 0.0;
        meanDiameter = 0.0;
        logKappaT = 0.0;
        logKappaTT = 0.0;
        logKappaV = 0.0;
        logKappaVV = 0.0;
        logKappaVVV = 0.0;
        logKappaTV = 0.0;
        return;
      }

      meanDiameter = diameterMoment / ionicStrength;
      for (int i = 0; i < count; i++) {
        meanDiameterN[i] = (diameterWeightedCharge[i] - meanDiameter * chargeSquared[i]) / ionicStrength;
      }
      for (int i = 0; i < count; i++) {
        for (int j = 0; j < count; j++) {
          meanDiameterNN[i][j] = -(chargeSquared[i] * meanDiameterN[j] + chargeSquared[j] * meanDiameterN[i])
              / ionicStrength;
        }
      }

      ElectrolyteCPAMMSolventState solvent = phase.solventState(temperature);
      double eta = packingMoment / volume;
      double denominator = 1.0 + eta / 2.0;
      double dielectricFactor = (1.0 - eta) / denominator;
      double dielectricFactorEta = -1.5 / (denominator * denominator);
      double dielectricFactorEtaEta = 1.5 / (denominator * denominator * denominator);
      double mixturePermittivity = solvent.value * dielectricFactor;
      if (!(mixturePermittivity > 0.0) || !Double.isFinite(mixturePermittivity)) {
        kappa = 0.0;
        logKappaT = 0.0;
        logKappaTT = 0.0;
        logKappaV = 0.0;
        logKappaVV = 0.0;
        logKappaVVV = 0.0;
        logKappaTV = 0.0;
        return;
      }

      double kappaSquared = ELECTRON_CHARGE * ELECTRON_CHARGE * AVOGADRO * ionicStrength
          / (VACUUM_PERMITTIVITY * mixturePermittivity * BOLTZMANN * temperature * volume);
      kappa = Math.sqrt(kappaSquared);

      double dielectricT = solvent.dT * dielectricFactor;
      double dielectricTT = solvent.dTT * dielectricFactor;
      logKappaT = -0.5 * (1.0 / temperature + dielectricT / mixturePermittivity);
      logKappaTT = 0.5 * (1.0 / (temperature * temperature) - dielectricTT / mixturePermittivity
          + dielectricT * dielectricT / (mixturePermittivity * mixturePermittivity));

      double d = (1.0 - eta) * (2.0 + eta);
      double q = 3.0 * eta / d;
      double qEta = 3.0 * (2.0 + eta * eta) / (d * d);
      double qEtaEta = 6.0 * (2.0 + 6.0 * eta + eta * eta * eta) / (d * d * d);
      logKappaV = -(1.0 + q) / (2.0 * volume);
      logKappaVV = (1.0 + q + eta * qEta) / (2.0 * volume * volume);
      logKappaVVV = -(2.0 + 2.0 * q + 4.0 * eta * qEta + eta * eta * qEtaEta) / (2.0 * volume * volume * volume);
      logKappaTV = 0.0;

      double etaV = -eta / volume;
      double dielectricV = solvent.value * dielectricFactorEta * etaV;
      for (int i = 0; i < count; i++) {
        double etaN = packingCoefficient[i] / volume;
        double etaNV = -etaN / volume;
        double dielectricN = solvent.dN[i] * dielectricFactor + solvent.value * dielectricFactorEta * etaN;
        double dielectricNT = solvent.dNT[i] * dielectricFactor + solvent.dT * dielectricFactorEta * etaN;
        double dielectricNV = solvent.dN[i] * dielectricFactorEta * etaV
            + solvent.value * (dielectricFactorEtaEta * etaN * etaV + dielectricFactorEta * etaNV);
        logKappaN[i] = 0.5 * (chargeSquared[i] / ionicStrength - dielectricN / mixturePermittivity);
        logKappaNT[i] = -0.5 * (dielectricNT / mixturePermittivity
            - dielectricN * dielectricT / (mixturePermittivity * mixturePermittivity));
        logKappaNV[i] = -0.5 * (dielectricNV / mixturePermittivity
            - dielectricN * dielectricV / (mixturePermittivity * mixturePermittivity));
        for (int j = 0; j < count; j++) {
          double etaNj = packingCoefficient[j] / volume;
          double dielectricNN = solvent.dNN[i][j] * dielectricFactor + solvent.dN[i] * dielectricFactorEta * etaNj
              + solvent.dN[j] * dielectricFactorEta * etaN + solvent.value * dielectricFactorEtaEta * etaN * etaNj;
          logKappaNN[i][j] = 0.5 * (-chargeSquared[i] * chargeSquared[j] / (ionicStrength * ionicStrength)
              - dielectricNN / mixturePermittivity
              + dielectricN * (solvent.dN[j] * dielectricFactor + solvent.value * dielectricFactorEta * etaNj)
                  / (mixturePermittivity * mixturePermittivity));
        }
      }
    }

    /**
     * Checks whether ionic screening is active.
     *
     * @return true when the screening parameter is finite and positive
     */
    private boolean isActive() {
      return kappa > 0.0 && Double.isFinite(kappa);
    }
  }

  /**
   * Fixed inputs for the per-ion charging integral at a given composition.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class IonSizes {
    /** Diameters in metres. */
    private final double[] diameter;
    /** Charge squared divided by the charge-squared amount. */
    private final double[] chargeRatio;
    /** Normalized charge-squared amounts. */
    private final double[] weight;

    /**
     * Collects the per-ion weights before the volume iteration.
     *
     * @param phase phase at fixed composition
     * @param strength positive sum of charge-squared amounts
     */
    private IonSizes(PhaseElectrolyteCPAMM phase, double strength) {
      int count = phase.getNumberOfComponents();
      diameter = new double[count];
      chargeRatio = new double[count];
      weight = new double[count];
      for (int i = 0; i < count; i++) {
        ComponentInterface ion = phase.getComponent(i);
        double z = ion.getIonicCharge();
        chargeRatio[i] = z * z / strength;
        weight[i] = ion.getNumberOfMolesInPhase() * chargeRatio[i];
        diameter[i] = ion.getLennardJonesMolecularDiameter() * 1e-10;
      }
    }
  }

  /**
   * Helmholtz screening kernel and partial derivatives.
   *
   * @author Even Solbraa
   * @version 1.0
   */
  private static final class Kernel {
    /** Kernel value. */
    private final double value;
    /** First kappa derivative. */
    private final double kappa;
    /** Second kappa derivative. */
    private final double kappaKappa;
    /** Third kappa derivative. */
    private final double kappaKappaKappa;
    /** First diameter derivative. */
    private final double diameter;
    /** Kappa-diameter derivative. */
    private final double kappaDiameter;
    /** Second diameter derivative. */
    private final double diameterDiameter;

    /**
     * Averages the charging functions and their first three screening derivatives. For K = κ³ τ(κ d) the first
     * derivative simplifies to 3 κ²/(1 + κ d). In this form the individual diameters are fixed, only their weights vary
     * with amounts.
     *
     * @param screening screening parameter in inverse metres
     * @param sizes fixed diameters and normalized weights
     */
    private Kernel(double screening, IonSizes sizes) {
      double sum = 0.0;
      double first = 0.0;
      double second = 0.0;
      double third = 0.0;
      for (int i = 0; i < sizes.weight.length; i++) {
        if (sizes.weight[i] != 0.0) {
          double chi = screening * sizes.diameter[i];
          double inverse = 1.0 / (1.0 + chi);
          double scaled = sizes.weight[i] * inverse;
          sum += sizes.weight[i] * PhaseElectrolyteCPAMM.calcTauDH(chi);
          first += scaled;
          second += scaled * (1.0 + inverse);
          third += scaled * inverse * inverse;
        }
      }
      value = screening * screening * screening * sum;
      kappa = 3.0 * screening * screening * first;
      kappaKappa = 3.0 * screening * second;
      kappaKappaKappa = 6.0 * third;
      diameter = 0.0;
      kappaDiameter = 0.0;
      diameterDiameter = 0.0;
    }

    /**
     * Builds kernel derivatives.
     *
     * @param screening Debye screening parameter [1/m]
     * @param meanDiameter mean ion diameter [m]
     */
    private Kernel(double screening, double meanDiameter) {
      double chi = screening * meanDiameter;
      double tau = PhaseElectrolyteCPAMM.calcTauDH(chi);
      double tauFirst = PhaseElectrolyteCPAMM.calcTauDHprime(chi);
      double tauSecond = PhaseElectrolyteCPAMM.calcTauDHsecond(chi);
      double tauThird = PhaseElectrolyteCPAMM.calcTauDHthird(chi);
      double screeningSquared = screening * screening;
      value = screeningSquared * screening * tau;
      kappa = screeningSquared * (3.0 * tau + chi * tauFirst);
      kappaKappa = screening * (6.0 * tau + 6.0 * chi * tauFirst + chi * chi * tauSecond);
      kappaKappaKappa = 6.0 * tau + 18.0 * chi * tauFirst + 9.0 * chi * chi * tauSecond + chi * chi * chi * tauThird;
      diameter = screeningSquared * screeningSquared * tauFirst;
      kappaDiameter = screeningSquared * screening * (4.0 * tauFirst + chi * tauSecond);
      diameterDiameter = screeningSquared * screeningSquared * screening * tauSecond;
    }
  }

}
