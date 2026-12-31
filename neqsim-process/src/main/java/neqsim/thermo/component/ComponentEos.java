/*
 * ComponentEos.java
 *
 * Created on 14. mai 2000, 21:27
 */

package neqsim.thermo.component;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.component.attractiveeosterm.AtractiveTermMatCopPRUMRNew;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermCPAstatoil;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermCPAWaterCaloric;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermGERG;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermMatCop;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermMatCop5PRUMR;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermMatCopPR;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermMatCopPRUMR;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermMollerup;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermPr;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermPr1978;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermPrDanesh;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermPrDelft1998;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermPrGassem2001;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermPrLeeKesler;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermRk;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermSchwartzentruber;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermSoreideWhitson;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermSrk;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermTwu;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermTwuCoon;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermTwuCoonParam;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermTwuCoonStatoil;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermUMRPRU;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.util.exception.InvalidInputException;

/**
 * Abstract ComponentEos class.
 *
 * @author Even Solbraa
 */
public abstract class ComponentEos extends Component implements ComponentEosInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logarithm of the smallest number with full double precision. */
  private static final double MIN_NORMAL_LOG = -708.0;

  /** Last evaluated logarithmic fugacity coefficient, used when the coefficient is too small to be stored. */
  private double underflowLogFugacity = 0.0;

  public double a = 1;

  public double b = 1;

  /**
   * Per-component OmegaA override. NaN means use the EOS default. Only a finite, positive value is treated as an
   * override: an instance created without running its constructor (for example by XStream when loading a
   * {@code .neqsim} file written before this field existed) holds 0.0 here, and a zero OmegaA would silently remove the
   * EOS attraction term.
   */
  protected double omegaAOverride = Double.NaN;

  public double m = 0;

  public double alpha = 0;

  public double aT = 1;

  /**
   * Cached {@code Math.sqrt(aT)} for use by mixing-rule inner loops. Kept in sync with aT by init().
   */
  public double sqrtAT = 1;

  public double aDiffT = 0;

  public double Bi = 0;

  public double Ai = 0;

  public double AiT = 0;

  public double aDiffDiffT = 0;

  protected double[] Aij = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  protected double[] Bij = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  protected double delta1 = 0;

  protected double delta2 = 0;

  protected double aDern = 0;

  protected double aDerT = 0;

  protected double aDerTT = 0;

  protected double aDerTn = 0;

  protected double bDern = 0;

  protected double bDerTn = 0;

  protected double[] dAdndn = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  protected double[] dBdndn = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  private AttractiveTermInterface attractiveParameter;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ComponentEos.class);

  /**
   * Constructor for ComponentEos.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentEos(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
  }

  /**
   * Constructor for ComponentEos.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentEos(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  /** {@inheritDoc} */
  @Override
  public ComponentEos clone() {
    ComponentEos clonedComponent = null;
    try {
      clonedComponent = (ComponentEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Failed to clone EOS component", ex);
    }

    if (this.getAttractiveParameter() != null) {
      AttractiveTermInterface clonedAttractiveTerm = this.getAttractiveParameter().clone();
      // The alpha function reads Tc, Pc and the acentric factor from its component on every
      // evaluation, so the clone must point at the cloned component. Leaving the original reference
      // in place silently discards any critical-property tuning applied after the clone.
      clonedAttractiveTerm.setComponent(clonedComponent);
      clonedComponent.setAttractiveParameter(clonedAttractiveTerm);
    }

    // A clone can be initialized without overwriting the source's composition curvature.
    clonedComponent.Aij = Aij.clone();
    clonedComponent.Bij = Bij.clone();
    clonedComponent.dAdndn = dAdndn.clone();
    clonedComponent.dBdndn = dBdndn.clone();
    return clonedComponent;
  }

  /**
   * Compares two work arrays whose allocated lengths may differ, treating missing trailing entries as zero.
   *
   * @param first first array
   * @param second second array
   * @return true if both arrays hold the same values
   */
  private static boolean equalsIgnoringTrailingZeros(double[] first, double[] second) {
    if (first == second) {
      return true;
    }
    if (first == null || second == null) {
      return false;
    }
    int length = Math.max(first.length, second.length);
    for (int i = 0; i < length; i++) {
      double a = i < first.length ? first[i] : 0.0;
      double b = i < second.length ? second[i] : 0.0;
      if (Double.doubleToLongBits(a) != Double.doubleToLongBits(b)) {
        return false;
      }
    }
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public void fitCompositionDerivativeArrays(int numberOfComponents) {
    super.fitCompositionDerivativeArrays(numberOfComponents);
    int size = Math.max(1, numberOfComponents);
    if (Aij.length != size) {
      Aij = java.util.Arrays.copyOf(Aij, size);
    }
    if (Bij.length != size) {
      Bij = java.util.Arrays.copyOf(Bij, size);
    }
    if (dAdndn.length != size) {
      dAdndn = java.util.Arrays.copyOf(dAdndn, size);
    }
    if (dBdndn.length != size) {
      dBdndn = java.util.Arrays.copyOf(dBdndn, size);
    }
  }

  /** {@inheritDoc} */
  @Override
  protected void ensureCompositionDerivativeCapacity(int numberOfComponents) {
    super.ensureCompositionDerivativeCapacity(numberOfComponents);
    if (Aij.length < numberOfComponents) {
      Aij = java.util.Arrays.copyOf(Aij, numberOfComponents);
    }
    if (Bij.length < numberOfComponents) {
      Bij = java.util.Arrays.copyOf(Bij, numberOfComponents);
    }
    if (dAdndn.length < numberOfComponents) {
      dAdndn = java.util.Arrays.copyOf(dAdndn, numberOfComponents);
    }
    if (dBdndn.length < numberOfComponents) {
      dBdndn = java.util.Arrays.copyOf(dBdndn, numberOfComponents);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void init(double temp, double pres, double totMoles, double beta, int initType) {
    super.init(temp, pres, totMoles, beta, initType);
    a = calca();
    b = calcb();
    aT = a * alpha(temp);
    sqrtAT = aT > 0 ? Math.sqrt(aT) : 0.0;
    if (initType >= 2) {
      aDiffT = diffaT(temp);
      aDiffDiffT = diffdiffaT(temp);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void Finit(PhaseInterface phase, double temp, double pres, double totMoles, double beta,
      int numberOfComponents, int initType) {
    Bi = phase.calcBi(componentNumber, phase, temp, pres, numberOfComponents);
    Ai = phase.calcAi(componentNumber, phase, temp, pres, numberOfComponents);
    if (initType >= 2) {
      AiT = phase.calcAiT(componentNumber, phase, temp, pres, numberOfComponents);
    }
    double totVol = phase.getMolarVolume() * phase.getNumberOfMolesInPhase();
    voli = -(-R * temp * dFdNdV(phase, numberOfComponents, temp, pres)
        + R * temp / (phase.getMolarVolume() * phase.getNumberOfMolesInPhase()))
        / (-R * temp * phase.dFdVdV() - phase.getNumberOfMolesInPhase() * R * temp / (totVol * totVol));

    if (initType >= 3) {
      ensureCompositionDerivativeCapacity(numberOfComponents);
      for (int j = 0; j < numberOfComponents; j++) {
        Aij[j] = phase.calcAij(componentNumber, j, phase, temp, pres, numberOfComponents);
        Bij[j] = phase.calcBij(componentNumber, j, phase, temp, pres, numberOfComponents);
      }
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws RuntimeException wrapping {@link neqsim.util.exception.InvalidInputException} if {@code i} does not
   * correspond to a known attractive-term formulation (valid range: 0-23). On this failure, neither
   * {@link #getAttractiveTermNumber()} nor {@link #getAttractiveTerm()} is changed.
   */
  @Override
  public void setAttractiveTerm(int i) {
    AttractiveTermInterface term = selectAttractiveTerm(i);
    if (term == null) {
      throw new RuntimeException(
          new InvalidInputException(this, "setAttractiveTerm", "i", "unrecognised attractive term " + i));
    }
    setAttractiveParameter(term);
    attractiveTermNumber = i;
  }

  /**
   * Checks whether the component has fitted Twu-Coon parameters.
   *
   * @return true if at least one parameter is not zero
   */
  private boolean hasTwuCoonParams() {
    for (double parameter : getTwuCoonParams()) {
      if (parameter != 0.0) {
        return true;
      }
    }
    return false;
  }

  private AttractiveTermInterface selectAttractiveTerm(int i) {
    switch (i) {
    case 0:
      // DEA uses a fitted Mathias-Copeman alpha for both vapour pressure and liquid heat capacity.
      if ("DEA".equals(getComponentName()) && getMatiascopemanParams()[0] != 0.0) {
        return new AttractiveTermMatCop(this, getMatiascopemanParams());
      }
      return new AttractiveTermSrk(this);
    case 1:
      return new AttractiveTermPr(this);
    case 2:
      return new AttractiveTermSchwartzentruber(this, getSchwartzentruberParams());
    case 3:
      return new AttractiveTermMollerup(this, getSchwartzentruberParams());
    case 4:
      return new AttractiveTermMatCop(this, getMatiascopemanParams());
    case 5:
      return new AttractiveTermRk(this);
    case 6:
      return new AttractiveTermPr1978(this);
    case 7:
      return new AttractiveTermPrDelft1998(this);
    case 8:
      return new AttractiveTermPrGassem2001(this);
    case 9:
      return new AttractiveTermPrDanesh(this);
    case 10:
      return new AttractiveTermGERG(this);
    case 11:
      return new AttractiveTermTwuCoon(this);
    case 12:
      // Zero means "no fitted values". The function would then be 1 at all temperatures, which gives a vapour
      // pressure that is several times too high. Use the ordinary SRK function of the acentric factor instead.
      return hasTwuCoonParams() ? new AttractiveTermTwuCoonParam(this, getTwuCoonParams())
          : new AttractiveTermSrk(this);
    case 13:
      return new AttractiveTermMatCopPR(this, getMatiascopemanParamsPR());
    case 14:
      return new AttractiveTermTwu(this);
    case 15:
      return new AttractiveTermCPAstatoil(this);
    case 16:
      return new AttractiveTermUMRPRU(this);
    case 17:
      return new AttractiveTermMatCopPRUMR(this);
    case 18:
      return componentName.equals("mercury") ? new AttractiveTermTwuCoonStatoil(this, getTwuCoonParams())
          : new AttractiveTermSrk(this);
    case 19:
      return new AtractiveTermMatCopPRUMRNew(this, getMatiascopemanParamsUMRPRU());
    case 20:
      return new AttractiveTermSoreideWhitson(this);
    case 21:
      return new AttractiveTermPrLeeKesler(this);
    case 22:
      return new AttractiveTermMatCop5PRUMR(this, getMatiascopemanParamsUMRCPA());
    case 23:
      return "water".equals(componentName) ? new AttractiveTermCPAWaterCaloric(this)
          : new AttractiveTermCPAstatoil(this);
    default:
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public AttractiveTermInterface getAttractiveTerm() {
    return this.getAttractiveParameter();
  }

  /** {@inheritDoc} */
  @Override
  public double geta() {
    return a;
  }

  /** {@inheritDoc} */
  @Override
  public double getb() {
    return b;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return phase.Fn() + phase.FB() * getBi() + phase.FD() * getAi();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return (phase.FBT() + phase.FBD() * phase.getAT()) * getBi() + phase.FDT() * getAi() + phase.FD() * getAiT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return phase.FnV() + phase.FBV() * getBi() + phase.FDV() * getAi();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    ComponentEosInterface[] comp_Array = (ComponentEosInterface[]) phase.getcomponentArray();
    return phase.FnB() * (getBi() + comp_Array[j].getBi())
        + phase.FBD() * (getBi() * comp_Array[j].getAi() + comp_Array[j].getBi() * getAi()) + phase.FB() * getBij(j)
        + phase.FBB() * getBi() * comp_Array[j].getBi() + phase.FD() * getAij(j);
  }

  /** {@inheritDoc} */
  @Override
  public double getAi() {
    return Ai;
  }

  /** {@inheritDoc} */
  @Override
  public double getAiT() {
    return AiT;
  }

  /** {@inheritDoc} */
  @Override
  public double getBi() {
    return Bi;
  }

  /** {@inheritDoc} */
  @Override
  public double getBij(int j) {
    return j < Bij.length ? Bij[j] : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getAij(int j) {
    return j < Aij.length ? Aij[j] : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getaDiffT() {
    return aDiffT;
  }

  /** {@inheritDoc} */
  @Override
  public double getaDiffDiffT() {
    return aDiffDiffT;
  }

  /** {@inheritDoc} */
  @Override
  public double getaT() {
    return aT;
  }

  /** {@inheritDoc} */
  @Override
  public double fugcoef(PhaseInterface phase) {
    underflowLogFugacity = calculateLogFugacityCoefficient(phase);
    fugacityCoefficient = Math.exp(underflowLogFugacity);
    return fugacityCoefficient;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Divalent ions can have a logarithm below -745, where the coefficient itself is zero in double precision. Neutral
   * species keep negative infinity in that case, since the stability tests use it to skip a species in a trial phase.
   * </p>
   */
  @Override
  public double getLogFugacityCoefficient() {
    boolean underflow = fugacityCoefficient < Double.MIN_NORMAL && underflowLogFugacity < MIN_NORMAL_LOG;
    return underflow && getIonicCharge() != 0 ? underflowLogFugacity : Math.log(fugacityCoefficient);
  }

  /**
   * Evaluates the EOS log fugacity coefficient before conversion to a coefficient.
   *
   * @param phase phase at the evaluation state
   * @return natural logarithm of the fugacity coefficient
   */
  final double calculateLogFugacityCoefficient(PhaseInterface phase) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    return dFdN(phase, phase.getNumberOfComponents(), temperature, pressure)
        - Math.log(pressure * phase.getMolarVolume() / (R * temperature));
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdP(PhaseInterface phase) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    dfugdp = getVoli() / R / temperature - 1.0 / pressure;
    return dfugdp;
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdT(PhaseInterface phase) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    int numberOfComponents = phase.getNumberOfComponents();
    dfugdt = (this.dFdNdT(phase, numberOfComponents, temperature, pressure) + 1.0 / temperature
        - getVoli() / R / temperature * (-R * temperature * phase.dFdTdV() + pressure / temperature));
    return dfugdt;
  }

  /** {@inheritDoc} */
  @Override
  public double[] logfugcoefdN(PhaseInterface phase) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    int numberOfComponents = phase.getNumberOfComponents();
    ComponentEosInterface[] comp_Array = (ComponentEosInterface[]) phase.getComponents();
    ensureCompositionDerivativeCapacity(numberOfComponents);

    for (int i = 0; i < numberOfComponents; i++) {
      // System.out.println("dfdndn " + dFdNdN(i, phase, numberOfComponents,
      // temperature, pressure) + " n " + phase.getNumberOfMolesInPhase() + " voli " +
      // getVoli()/R/temperature + " dFdNdV " + comp_Array[i].dFdNdV(phase,
      // numberOfComponents, temperature, pressure));
      dfugdn[i] = (this.dFdNdN(i, phase, numberOfComponents, temperature, pressure)
          + 1.0 / phase.getNumberOfMolesInPhase()
          - getVoli() / R / temperature
              * (-R * temperature * comp_Array[i].dFdNdV(phase, numberOfComponents, temperature, pressure)
                  + R * temperature / phase.getTotalVolume()));
      // System.out.println("dfugdn " + dfugdn[i]);
      // System.out.println("dFdndn " + dFdNdN(i, phase, numberOfComponents,
      // temperature, pressure) + " voli " + voli + " dFdvdn " +
      // comp_Array[i].dFdNdV(phase, numberOfComponents, temperature, pressure) + "
      // dfugdn " + dfugdn[i]);
      dfugdx[i] = dfugdn[i] * phase.getNumberOfMolesInPhase();
    }
    // System.out.println("diffN: " + 1 + dfugdn[0]);
    return dfugdn;
  }

  // Method added by Neeraj
  /*
   * public double getdfugdn(int i){ double[] dfugdnv = this.logfugcoefdN(phase); //return 0.0001; return dfugdnv[i]; }
   */
  // Added By Neeraj
  /** {@inheritDoc} */
  @Override
  public double logfugcoefdNi(PhaseInterface phase, int k) {
    double temperature = phase.getTemperature();
    double pressure = phase.getPressure();
    int numberOfComponents = phase.getNumberOfComponents();
    double vol;
    double voli;
    ComponentEosInterface[] comp_Array = (ComponentEosInterface[]) phase.getcomponentArray();
    vol = phase.getMolarVolume();
    voli = getVoli();
    ensureCompositionDerivativeCapacity(Math.max(numberOfComponents, k + 1));

    dfugdn[k] = (this.dFdNdN(k, phase, numberOfComponents, temperature, pressure)
        + 1.0 / phase.getNumberOfMolesInPhase()
        - voli / R / temperature
            * (-R * temperature * comp_Array[k].dFdNdV(phase, numberOfComponents, temperature, pressure)
                + R * temperature / (vol * phase.getNumberOfMolesInPhase())));
    dfugdx[k] = dfugdn[k] * (phase.getNumberOfMolesInPhase());
    // System.out.println("Main dfugdn "+dfugdn[k]);
    return dfugdn[k];
  }

  /** {@inheritDoc} */
  @Override
  public double getAder() {
    return aDern;
  }

  /** {@inheritDoc} */
  @Override
  public void setAder(double val) {
    aDern = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getdAdndn(int j) {
    return j < dAdndn.length ? dAdndn[j] : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setdAdndn(int jComp, double val) {
    if (jComp >= dAdndn.length) {
      ensureCompositionDerivativeCapacity(jComp + 1);
    }
    dAdndn[jComp] = val;
  }

  /** {@inheritDoc} */
  @Override
  public void setdAdT(double val) {
    aDerT = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getdAdT() {
    return aDerT;
  }

  /** {@inheritDoc} */
  @Override
  public void setdAdTdn(double val) {
    aDerTn = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getdAdTdn() {
    return aDerTn;
  }

  /**
   * getdAdTdT.
   *
   * @return a double
   */
  public double getdAdTdT() {
    return aDerTT;
  }

  /** {@inheritDoc} */
  @Override
  public void setdAdTdT(double val) {
    aDerTT = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getBder() {
    return bDern;
  }

  /** {@inheritDoc} */
  @Override
  public void setBder(double val) {
    bDern = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getdBdndn(int j) {
    return j < dBdndn.length ? dBdndn[j] : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setdBdndn(int jComp, double val) {
    if (jComp >= dBdndn.length) {
      ensureCompositionDerivativeCapacity(jComp + 1);
    }
    dBdndn[jComp] = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getdBdT() {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setdBdTdT(double val) {
  }

  /** {@inheritDoc} */
  @Override
  public double getdBdndT() {
    return bDerTn;
  }

  /** {@inheritDoc} */
  @Override
  public void setdBdndT(double val) {
    bDerTn = val;
  }

  /**
   * alpha.
   *
   * @param temperature a double
   * @return a double
   */
  public double alpha(double temperature) {
    return getAttractiveParameter().alpha(temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double aT(double temperature) {
    return getAttractiveParameter().aT(temperature);
  }

  /**
   * diffalphaT.
   *
   * @param temperature a double
   * @return a double
   */
  public double diffalphaT(double temperature) {
    return getAttractiveParameter().diffalphaT(temperature);
  }

  /**
   * diffdiffalphaT.
   *
   * @param temperature a double
   * @return a double
   */
  public double diffdiffalphaT(double temperature) {
    return getAttractiveParameter().diffdiffalphaT(temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double diffaT(double temperature) {
    return getAttractiveParameter().diffaT(temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double diffdiffaT(double temperature) {
    return getAttractiveParameter().diffdiffaT(temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double[] getDeltaEosParameters() {
    double[] param = {delta1, delta2};
    return param;
  }

  /** {@inheritDoc} */
  @Override
  public void seta(double a) {
    this.a = a;
  }

  /**
   * Override the OmegaA parameter used in {@link #calca()}. Once set, every call to {@code calca()} (including those
   * triggered by {@code init()}) will use this value instead of the EOS class default. Use {@code Double.NaN} to revert
   * to the EOS default. Values that are not finite and positive are ignored with a warning, because OmegaA must be
   * positive for a physical attraction term.
   *
   * @param omegaA the OmegaA value, e.g. 0.45724 for PR or 0.42748 for SRK.
   */
  public void setOmegaA(double omegaA) {
    if (!Double.isNaN(omegaA) && !isValidOmegaA(omegaA)) {
      logger.warn("Ignoring OmegaA override {} for component {}: OmegaA must be finite and positive", omegaA,
          getComponentName());
      this.omegaAOverride = Double.NaN;
      return;
    }
    this.omegaAOverride = omegaA;
  }

  /**
   * Returns true when a per-component OmegaA override has been set via {@link #setOmegaA}.
   *
   * @return true if an OmegaA override is active
   */
  public boolean hasOmegaAOverride() {
    return isValidOmegaA(omegaAOverride);
  }

  /**
   * Returns the active OmegaA value, or {@code Double.NaN} when no override has been set.
   *
   * @return active OmegaA override, or NaN
   */
  public double getOmegaAOverride() {
    return hasOmegaAOverride() ? omegaAOverride : Double.NaN;
  }

  /**
   * Checks whether a value can be used as an OmegaA override.
   *
   * @param omegaA candidate OmegaA value
   * @return true if the value is finite and positive
   */
  private static boolean isValidOmegaA(double omegaA) {
    return omegaA > 0.0 && !Double.isInfinite(omegaA);
  }

  /** {@inheritDoc} */
  @Override
  public void setb(double b) {
    this.b = b;
  }

  /** {@inheritDoc} */
  @Override
  public abstract double calca();

  /** {@inheritDoc} */
  @Override
  public abstract double calcb();

  /** {@inheritDoc} */
  @Override
  public double getSurfaceTenisionInfluenceParameter(double temperature) {
    /*
     * double a_inf = -3.471 + 4.927 * getCriticalCompressibilityFactor() + 13.085 *
     * Math.pow(getCriticalCompressibilityFactor(), 2.0) - 2.067 * getAcentricFactor() + 1.891 *
     * Math.pow(getAcentricFactor(), 2.0); double b_inf = -1.690 + 2.311 * getCriticalCompressibilityFactor() + 5.644 *
     * Math.pow(getCriticalCompressibilityFactor(), 2.0) - 1.027 * getAcentricFactor() + 1.424 *
     * Math.pow(getAcentricFactor(), 2.0); double c_inf = -0.318 + 0.299 * getCriticalCompressibilityFactor() + 1.710 *
     * Math.pow(getCriticalCompressibilityFactor(), 2.0) - 0.174 * getAcentricFactor() + 0.157 *
     * Math.pow(getAcentricFactor(), 2.0);
     */

    double TR = 1.0 - temperature / getTC();
    TR = Math.max(TR, 1e-6);

    // double scale1 = aT * 1e-5 * Math.pow(b * 1e-5, 2.0 / 3.0) * Math.exp(a_inf +
    // b_inf *
    // Math.log(TR) + c_inf * (Math.pow(Math.log(TR), 2.0))) /
    // Math.pow(ThermodynamicConstantsInterface.avagadroNumber, 8.0 / 3.0);

    // System.out.println("scale1 " + scale1);
    // return scale1;
    // getAttractiveTerm().alpha(temperature)*1e-5 * Math.pow(b*1e-5, 2.0 / 3.0) *
    // Math.exp(a_inf + b_inf * Math.log(TR) + c_inf * (Math.pow(Math.log(TR),
    // 2.0)))/ Math.pow(ThermodynamicConstantsInterface.avagadroNumber, 8.0 / 3.0);

    double AA = -1.0e-16 / (1.2326 + 1.3757 * getAcentricFactor());
    double BB = 1.0e-16 / (0.9051 + 1.541 * getAcentricFactor());

    // double scale2 = getAttractiveTerm().alpha(temperature) * 1e-5 * Math.pow(b *
    // 1e-5, 2.0 /
    // 3.0) * (AA * TR + BB);
    // System.out.println("scale2 " + scale2);
    return aT * 1e-5 * Math.pow(b * 1e-5, 2.0 / 3.0) * (AA * TR + BB);
    // Math.pow(ThermodynamicConstantsInterface.avagadroNumber, // 2.0 / 3.0);
  }

  /**
   * getAresnTV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double getAresnTV(PhaseInterface phase) {
    return R * phase.getTemperature()
        * dFdN(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure());
  }

  /** {@inheritDoc} */
  @Override
  public double getChemicalPotential(PhaseInterface phase) {
    double entalp = getHID(phase.getTemperature()) * numberOfMolesInPhase;
    double entrop = numberOfMolesInPhase * getIdEntropy(phase.getTemperature());
    // double chempot = ((entalp - phase.getTemperature() * entrop) +
    // numberOfMolesInPhase * R *
    // phase.getTemperature() * Math.log(numberOfMolesInPhase * R *
    // phase.getTemperature() /
    // phase.getVolume() / referencePressure) + getAresnTV(phase) *
    // numberOfMolesInPhase) /
    // numberOfMolesInPhase;

    // double chempot2 = super.getChemicalPotential(phase);
    // System.out.println("d " + chempot + " " + chempot2);
    return ((entalp - phase.getTemperature() * entrop)
        + numberOfMolesInPhase * R * phase.getTemperature()
            * Math.log(numberOfMolesInPhase * R * phase.getTemperature() / phase.getVolume() / referencePressure)
        + getAresnTV(phase) * numberOfMolesInPhase) / numberOfMolesInPhase;
    // return dF;
  }

  /**
   * getdUdnSV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double getdUdnSV(PhaseInterface phase) {
    return getChemicalPotential(phase);
  }

  /**
   * getdUdSdnV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double getdUdSdnV(PhaseInterface phase) {
    return -1.0 / phase.FTT()
        * dFdNdT(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure());
  }

  /**
   * getdUdVdnS.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double getdUdVdnS(PhaseInterface phase) {
    return 1.0 / phase.FTT()
        * dFdNdV(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure());
  }

  /**
   * getdUdndnSV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param compNumb1 a int
   * @param compNumb2 a int
   * @return a double
   */
  public double getdUdndnSV(PhaseInterface phase, int compNumb1, int compNumb2) {
    return dFdNdN(compNumb2, phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure())
        - dFdNdT(phase, phase.getNumberOfComponents(), phase.getTemperature(), phase.getPressure()) * 1.0 / phase.FTT();
    // * phase.getComponent(compNumb2).getF;
  }

  /**
   * Getter for the field <code>attractiveParameter</code>.
   *
   * @return a {@link neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface} object
   */
  public AttractiveTermInterface getAttractiveParameter() {
    return attractiveParameter;
  }

  /**
   * Setter for the field <code>attractiveParameter</code>.
   *
   * @param attractiveParameter a {@link neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface} object
   */
  public void setAttractiveParameter(AttractiveTermInterface attractiveParameter) {
    this.attractiveParameter = attractiveParameter;
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null || getClass() != obj.getClass()) {
      return false;
    }
    ComponentEos other = (ComponentEos) obj;
    boolean result = true;
    result = result && Double.compare(a, other.a) == 0;
    result = result && Double.compare(b, other.b) == 0;
    result = result && Double.compare(m, other.m) == 0;
    result = result && Double.compare(alpha, other.alpha) == 0;
    result = result && Double.compare(aT, other.aT) == 0;
    result = result && Double.compare(aDiffT, other.aDiffT) == 0;
    result = result && Double.compare(Bi, other.Bi) == 0;
    result = result && Double.compare(Ai, other.Ai) == 0;
    result = result && Double.compare(AiT, other.AiT) == 0;
    result = result && Double.compare(aDiffDiffT, other.aDiffDiffT) == 0;
    result = result && Double.compare(delta1, other.delta1) == 0;
    result = result && Double.compare(delta2, other.delta2) == 0;
    result = result && Double.compare(aDern, other.aDern) == 0;
    result = result && Double.compare(aDerT, other.aDerT) == 0;
    result = result && Double.compare(aDerTT, other.aDerTT) == 0;
    result = result && Double.compare(aDerTn, other.aDerTn) == 0;
    result = result && Double.compare(bDern, other.bDern) == 0;
    result = result && Double.compare(bDerTn, other.bDerTn) == 0;
    result = result && equalsIgnoringTrailingZeros(Aij, other.Aij);
    result = result && equalsIgnoringTrailingZeros(Bij, other.Bij);
    result = result && equalsIgnoringTrailingZeros(dAdndn, other.dAdndn);
    result = result && equalsIgnoringTrailingZeros(dBdndn, other.dBdndn);
    result = result && (attractiveParameter == null ? other.attractiveParameter == null
        : attractiveParameter.equals(other.attractiveParameter));
    result = result && super.equals(obj);
    return result;
  }
}
