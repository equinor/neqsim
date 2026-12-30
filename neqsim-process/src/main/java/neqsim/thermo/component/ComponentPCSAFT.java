package neqsim.thermo.component;

import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseEosInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhasePCSAFT;

/**
 * ComponentPCSAFT class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentPCSAFT extends ComponentSrk {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** EOS logarithm lost to underflow or overflow. Zero means that no such value is available. */
  private double outOfRangeLogFugacityCoefficient;

  private double dSAFTi = 1.0;
  private double dmSAFTdi = 1.0;
  double dghsSAFTdi;
  double dnSAFTdi = 1.0;
  double dahsSAFTdi = 1.0;
  double dlogghsSAFTdi = 1.0;
  private double F1dispVolTermdn = 1.0;
  private double F1dispSumTermdn = 1.0;
  private double F1dispI1dn = 1.0;
  private double F2dispI2dn = 1.0;
  private double F2dispZHCdn = 1.0;
  private double F2dispVolTermdn = 1.0;
  private double F2dispSumTermdn = 1;
  int useHS = 1;
  int useDISP1 = 1;
  int useDISP2 = 1;

  /**
   * Constructor for ComponentPCSAFT.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentPCSAFT(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
  }

  /**
   * Constructor for ComponentPCSAFT.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentPCSAFT(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public ComponentPCSAFT clone() {
    ComponentPCSAFT clonedComponent = null;
    try {
      clonedComponent = (ComponentPCSAFT) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of ComponentPCSAFT", ex);
    }

    return clonedComponent;
  }

  /** {@inheritDoc} */
  @Override
  public double fugcoef(PhaseInterface phase) {
    double logCoefficient = calculateLogFugacityCoefficient(phase);
    fugacityCoefficient = Math.exp(logCoefficient);
    outOfRangeLogFugacityCoefficient = (fugacityCoefficient == 0.0 || fugacityCoefficient == Double.POSITIVE_INFINITY)
        ? logCoefficient
        : 0.0;
    return fugacityCoefficient;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Returns the PC-SAFT logarithm when its exponential rounded to zero or infinity.
   * </p>
   */
  @Override
  public double getLogFugacityCoefficient() {
    if ((fugacityCoefficient == 0.0 && outOfRangeLogFugacityCoefficient < 0.0)
        || (fugacityCoefficient == Double.POSITIVE_INFINITY && outOfRangeLogFugacityCoefficient > 0.0)) {
      return outOfRangeLogFugacityCoefficient;
    }
    return Math.log(fugacityCoefficient);
  }

  /** {@inheritDoc} */
  @Override
  public void setFugacityCoefficient(double val) {
    super.setFugacityCoefficient(val);
    outOfRangeLogFugacityCoefficient = 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public void init(double temperature, double pressure, double totalNumberOfMoles, double beta, int initType) {
    setdSAFTi(getSigmaSAFTi() * (1.0 - 0.12 * Math.exp(-3.0 * getEpsikSAFT() / temperature)));
    super.init(temperature, pressure, totalNumberOfMoles, beta, initType);
  }

  /** {@inheritDoc} */
  @Override
  public void Finit(PhaseInterface phase, double temp, double pres, double totMoles, double beta,
      int numberOfComponents, int initType) {
    super.Finit(phase, temp, pres, totMoles, beta, numberOfComponents, initType);
    setDnSAFTdi(calcdnSAFTdi(phase, numberOfComponents, temp, pres));
    setDghsSAFTdi(calcdghsSAFTdi(phase, numberOfComponents, temp, pres));
    setDlogghsSAFTdi(1.0 / ((PhasePCSAFT) phase).getGhsSAFT() * getDghsSAFTdi());
    setDmSAFTdi(calcdmSAFTdi(phase, numberOfComponents, temp, pres));
    setdahsSAFTdi(calcdahsSAFTdi(phase, numberOfComponents, temp, pres));

    F1dispVolTermdn = 1.0 * ThermodynamicConstantsInterface.avagadroNumber / ((PhasePCSAFT) phase).getVolumeSAFT();
    F2dispVolTermdn = F1dispVolTermdn;
    F1dispSumTermdn = calcF1dispSumTermdn(phase, numberOfComponents, temp, pres);
    F2dispSumTermdn = calcF2dispSumTermdn(phase, numberOfComponents, temp, pres);
    F1dispI1dn = ((PhasePCSAFT) phase).calcF1dispI1dN() * getDnSAFTdi()
        + ((PhasePCSAFT) phase).calcF1dispI1dm() * getDmSAFTdi();
    F2dispI2dn = ((PhasePCSAFT) phase).calcF2dispI2dN() * getDnSAFTdi()
        + ((PhasePCSAFT) phase).calcF2dispI2dm() * getDmSAFTdi();

    F2dispZHCdn = ((PhasePCSAFT) phase).getF2dispZHCdN() * getDnSAFTdi()
        + ((PhasePCSAFT) phase).getF2dispZHCdm() * getDmSAFTdi();
    // System.out.println("fugacity " + getFugacityCoefficient());
  }

  /**
   * Initializes only the PC-SAFT specific component derivative quantities from the current phase state. Unlike
   * {@link #Finit}, this method does not call super.Finit() and therefore avoids triggering dFdNdV/dFdNdN computation,
   * which is essential for preventing infinite recursion when those methods are implemented numerically.
   *
   * @param phase the phase to compute quantities for
   * @param numberOfComponents number of components in the phase
   * @param temp temperature in K
   * @param pres pressure in bara
   */
  void initSAFTDerivatives(PhaseInterface phase, int numberOfComponents, double temp, double pres) {
    setDnSAFTdi(calcdnSAFTdi(phase, numberOfComponents, temp, pres));
    setDghsSAFTdi(calcdghsSAFTdi(phase, numberOfComponents, temp, pres));
    setDlogghsSAFTdi(1.0 / ((PhasePCSAFT) phase).getGhsSAFT() * getDghsSAFTdi());
    setDmSAFTdi(calcdmSAFTdi(phase, numberOfComponents, temp, pres));
    setdahsSAFTdi(calcdahsSAFTdi(phase, numberOfComponents, temp, pres));

    F1dispVolTermdn = 1.0 * ThermodynamicConstantsInterface.avagadroNumber / ((PhasePCSAFT) phase).getVolumeSAFT();
    F2dispVolTermdn = F1dispVolTermdn;
    F1dispSumTermdn = calcF1dispSumTermdn(phase, numberOfComponents, temp, pres);
    F2dispSumTermdn = calcF2dispSumTermdn(phase, numberOfComponents, temp, pres);
    F1dispI1dn = ((PhasePCSAFT) phase).calcF1dispI1dN() * getDnSAFTdi()
        + ((PhasePCSAFT) phase).calcF1dispI1dm() * getDmSAFTdi();
    F2dispI2dn = ((PhasePCSAFT) phase).calcF2dispI2dN() * getDnSAFTdi()
        + ((PhasePCSAFT) phase).calcF2dispI2dm() * getDmSAFTdi();
    F2dispZHCdn = ((PhasePCSAFT) phase).getF2dispZHCdN() * getDnSAFTdi()
        + ((PhasePCSAFT) phase).getF2dispZHCdm() * getDmSAFTdi();
  }

  /**
   * Reinitializes PC-SAFT quantities on a perturbed phase clone. Calls volInit() on the phase and then
   * initSAFTDerivatives() on each component, without triggering the full Finit chain.
   *
   * @param perturbedPhase the cloned and perturbed phase
   * @param numberOfComponents number of components
   * @param temperature temperature in K
   * @param pressure pressure in bara
   */
  private static void reinitSAFTOnPhase(PhasePCSAFT perturbedPhase, int numberOfComponents, double temperature,
      double pressure) {
    // The volume of the perturbed phase is its molar volume times its moles, also when the original has a fixed volume.
    perturbedPhase.setConstantPhaseVolume(false);
    perturbedPhase.volInit();
    for (int i = 0; i < numberOfComponents; i++) {
      ((ComponentPCSAFT) perturbedPhase.getComponent(i)).initSAFTDerivatives(perturbedPhase, numberOfComponents,
          temperature, pressure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    // System.out.println("term getF " +
    // ((PhasePCSAFT)phase).getF()/phase.getNumberOfMolesInPhase());
    // System.out.println("term getF21 " +
    // dF_HC_SAFTdN(phase,numberOfComponents,temperature,pressure));
    // System.out.println("term getF22 " +
    // dF_DISP1_SAFTdN(phase,numberOfComponents,temperature,pressure));
    // System.out.println("term getF23 " +
    // dF_DISP2_SAFTdN(phase,numberOfComponents,temperature,pressure));

    // System.out.println("term furgacity coef " + getFugacityCoefficient());
    return useHS * dF_HC_SAFTdN(phase, numberOfComponents, temperature, pressure)
        + useDISP1 * dF_DISP1_SAFTdN(phase, numberOfComponents, temperature, pressure)
        + useDISP2 * dF_DISP2_SAFTdN(phase, numberOfComponents, temperature, pressure);
  }

  /**
   * dF_HC_SAFTdN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dF_HC_SAFTdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhasePCSAFT) phase).F_HC_SAFT() / phase.getNumberOfMolesInPhase() + phase.getNumberOfMolesInPhase()
        * (getDmSAFTdi() * ((PhasePCSAFT) phase).getAHSSAFT() + ((PhasePCSAFT) phase).getmSAFT() * getdahsSAFTdi()
            - (mSAFTi - 1.0) / phase.getNumberOfMolesInPhase() * Math.log(((PhasePCSAFT) phase).getGhsSAFT())
            + ((PhasePCSAFT) phase).getMmin1SAFT() / phase.getNumberOfMolesInPhase()
                * Math.log(((PhasePCSAFT) phase).getGhsSAFT())
            - ((PhasePCSAFT) phase).getMmin1SAFT() * getDlogghsSAFTdi());
    // (ThermodynamicConstantsInterface.R*temperature);
  }

  /**
   * dF_DISP1_SAFTdN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dF_DISP1_SAFTdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhasePCSAFT) phase).F_DISP1_SAFT() / phase.getNumberOfMolesInPhase()
        + phase.getNumberOfMolesInPhase() * ((-2.0 * ThermodynamicConstantsInterface.pi * F1dispVolTermdn
            * ((PhasePCSAFT) phase).getF1dispSumTerm() * ((PhasePCSAFT) phase).getF1dispI1()
            - 2.0 * ThermodynamicConstantsInterface.pi * ((PhasePCSAFT) phase).getF1dispVolTerm() * F1dispSumTermdn
                * ((PhasePCSAFT) phase).getF1dispI1()
            - 2.0 * ThermodynamicConstantsInterface.pi * ((PhasePCSAFT) phase).getF1dispVolTerm()
                * ((PhasePCSAFT) phase).getF1dispSumTerm() * F1dispI1dn));
    // (ThermodynamicConstantsInterface.R*temperature);
  }

  /**
   * calcdmSAFTdi.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param nuberOfComponents a int
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double calcdmSAFTdi(PhaseInterface phase, int nuberOfComponents, double temp, double pres) {
    return mSAFTi / phase.getNumberOfMolesInPhase()
        - ((PhasePCSAFT) phase).getmSAFT() / phase.getNumberOfMolesInPhase();
  }

  /**
   * dF_DISP2_SAFTdN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dF_DISP2_SAFTdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhasePCSAFT) phase).F_DISP2_SAFT() / phase.getNumberOfMolesInPhase()
        + phase.getNumberOfMolesInPhase() * ((-ThermodynamicConstantsInterface.pi * getDmSAFTdi()
            * ((PhasePCSAFT) phase).getF1dispVolTerm() * ((PhasePCSAFT) phase).getF2dispSumTerm()
            * ((PhasePCSAFT) phase).getF2dispI2() * ((PhasePCSAFT) phase).getF2dispZHC()
            - ThermodynamicConstantsInterface.pi * ((PhasePCSAFT) phase).getmSAFT() * F2dispVolTermdn
                * ((PhasePCSAFT) phase).getF2dispSumTerm() * ((PhasePCSAFT) phase).getF2dispI2()
                * ((PhasePCSAFT) phase).getF2dispZHC()
            - ThermodynamicConstantsInterface.pi * ((PhasePCSAFT) phase).getmSAFT()
                * ((PhasePCSAFT) phase).getF1dispVolTerm() * F2dispSumTermdn * ((PhasePCSAFT) phase).getF2dispI2()
                * ((PhasePCSAFT) phase).getF2dispZHC()
            - ThermodynamicConstantsInterface.pi * ((PhasePCSAFT) phase).getmSAFT()
                * ((PhasePCSAFT) phase).getF1dispVolTerm() * ((PhasePCSAFT) phase).getF2dispSumTerm() * F2dispI2dn
                * ((PhasePCSAFT) phase).getF2dispZHC()
            - ThermodynamicConstantsInterface.pi * ((PhasePCSAFT) phase).getmSAFT()
                * ((PhasePCSAFT) phase).getF1dispVolTerm() * ((PhasePCSAFT) phase).getF2dispSumTerm()
                * ((PhasePCSAFT) phase).getF2dispI2() * F2dispZHCdn)); // (ThermodynamicConstantsInterface.R*temperature);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double h = temperature * 1e-6;
    if (h == 0) {
      h = 1e-6;
    }
    PhasePCSAFT plus = ((PhasePCSAFT) phase).clone();
    plus.setTemperature(temperature + h);
    for (int i = 0; i < numberOfComponents; i++) {
      // Level 1 refreshes the segment diameter; level 0 would reset the phase composition to the feed.
      ((ComponentPCSAFT) plus.getComponent(i)).init(plus.getTemperature(), pressure, plus.getNumberOfMolesInPhase(),
          1.0, 1);
    }
    reinitSAFTOnPhase(plus, numberOfComponents, plus.getTemperature(), pressure);
    double dFplus = ((ComponentPCSAFT) plus.getComponent(getComponentNumber())).dFdN(plus, numberOfComponents,
        plus.getTemperature(), pressure);

    PhasePCSAFT minus = ((PhasePCSAFT) phase).clone();
    minus.setTemperature(temperature - h);
    for (int i = 0; i < numberOfComponents; i++) {
      ((ComponentPCSAFT) minus.getComponent(i)).init(minus.getTemperature(), pressure, minus.getNumberOfMolesInPhase(),
          1.0, 1);
    }
    reinitSAFTOnPhase(minus, numberOfComponents, minus.getTemperature(), pressure);
    double dFminus = ((ComponentPCSAFT) minus.getComponent(getComponentNumber())).dFdN(minus, numberOfComponents,
        minus.getTemperature(), pressure);

    return (dFplus - dFminus) / (2.0 * h);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Computes the cross-derivative of the reduced residual Helmholtz energy with respect to moles of component i and
   * total volume using numerical central difference. This derivative is essential for computing partial molar volumes
   * and fugacity coefficient derivatives with respect to pressure.
   * </p>
   */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double totalVolume = phase.getMolarVolume() * phase.getNumberOfMolesInPhase();
    double h = totalVolume * 1.0e-6;
    if (h < 1.0e-10) {
      h = 1.0e-10;
    }

    PhasePCSAFT plus = ((PhasePCSAFT) phase).clone();
    plus.setMolarVolume((totalVolume + h) / phase.getNumberOfMolesInPhase());
    reinitSAFTOnPhase(plus, numberOfComponents, temperature, pressure);
    double dFdNplus = ((ComponentPCSAFT) plus.getComponent(getComponentNumber())).dFdN(plus, numberOfComponents,
        temperature, pressure);

    PhasePCSAFT minus = ((PhasePCSAFT) phase).clone();
    minus.setMolarVolume((totalVolume - h) / phase.getNumberOfMolesInPhase());
    reinitSAFTOnPhase(minus, numberOfComponents, temperature, pressure);
    double dFdNminus = ((ComponentPCSAFT) minus.getComponent(getComponentNumber())).dFdN(minus, numberOfComponents,
        temperature, pressure);

    return (dFdNplus - dFdNminus) / (2.0 * h);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Computes the second cross-derivative of the reduced residual Helmholtz energy with respect to moles of components i
   * and j using numerical central difference at constant volume and temperature. This derivative is essential for
   * Newton-Raphson flash convergence and stability analysis.
   * </p>
   */
  @Override
  public double dFdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double nj = phase.getComponent(j).getNumberOfMolesInPhase();
    double h = Math.max(Math.abs(nj) * 1.0e-6, 1.0e-10);
    double totalVolume = phase.getMolarVolume() * phase.getNumberOfMolesInPhase();
    double totalMoles = phase.getNumberOfMolesInPhase();

    // Component.setNumberOfMolesInPhase takes the moles of the whole phase, so the field is set here.
    PhasePCSAFT plus = ((PhasePCSAFT) phase).clone();
    ((Component) plus.getComponent(j)).numberOfMolesInPhase = nj + h;
    double newTotalPlus = totalMoles + h;
    plus.numberOfMolesInPhase = newTotalPlus;
    plus.setMolarVolume(totalVolume / newTotalPlus);
    reinitSAFTOnPhase(plus, numberOfComponents, temperature, pressure);
    double dFdNplus = ((ComponentPCSAFT) plus.getComponent(getComponentNumber())).dFdN(plus, numberOfComponents,
        temperature, pressure);

    PhasePCSAFT minus = ((PhasePCSAFT) phase).clone();
    ((Component) minus.getComponent(j)).numberOfMolesInPhase = nj - h;
    double newTotalMinus = totalMoles - h;
    minus.numberOfMolesInPhase = newTotalMinus;
    minus.setMolarVolume(totalVolume / newTotalMinus);
    reinitSAFTOnPhase(minus, numberOfComponents, temperature, pressure);
    double dFdNminus = ((ComponentPCSAFT) minus.getComponent(getComponentNumber())).dFdN(minus, numberOfComponents,
        temperature, pressure);

    return (dFdNplus - dFdNminus) / (2.0 * h);
  }

  /**
   * calcF1dispSumTermdn.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcF1dispSumTermdn(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double temp1 = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      temp1 += phase.getComponent(i).getNumberOfMolesInPhase() * phase.getComponent(i).getmSAFTi() * getmSAFTi()
          * Math.sqrt(getEpsikSAFT() / temperature * phase.getComponent(i).getEpsikSAFT() / temperature)
          * (1.0 - ((PhaseEosInterface) phase).getEosMixingRule().getBinaryInteractionParameter(componentNumber, i))
          * Math.pow(0.5 * (phase.getComponent(i).getSigmaSAFTi() + getSigmaSAFTi()), 3.0);
    }
    return -2.0 / Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * ((PhasePCSAFT) phase).getF1dispSumTerm()
        + 2.0 * temp1 / Math.pow(phase.getNumberOfMolesInPhase(), 2.0);
  }

  /**
   * calcF2dispSumTermdn.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcF2dispSumTermdn(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double temp1 = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      temp1 += phase.getComponent(i).getNumberOfMolesInPhase() * phase.getComponent(i).getmSAFTi() * getmSAFTi()
          * getEpsikSAFT() / temperature * phase.getComponent(i).getEpsikSAFT() / temperature
          * Math.pow(
              (1.0 - ((PhaseEosInterface) phase).getEosMixingRule().getBinaryInteractionParameter(componentNumber, i)),
              2.0)
          * Math.pow(0.5 * (phase.getComponent(i).getSigmaSAFTi() + getSigmaSAFTi()), 3.0);
      // System.out.println("kij "+
      // ((PhaseEosInterface)phase).getEosMixingRule().getBinaryInteractionParameter(componentNumber,
      // i));
    }
    return -2.0 / Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * ((PhasePCSAFT) phase).getF2dispSumTerm()
        + 2.0 * temp1 / Math.pow(phase.getNumberOfMolesInPhase(), 2.0);
  }

  /**
   * calcdghsSAFTdi.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param nuberOfComponents a int
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double calcdghsSAFTdi(PhaseInterface phase, int nuberOfComponents, double temp, double pres) {
    double temp1 = ((PhasePCSAFT) phase).getDgHSSAFTdN();
    return temp1 * getDnSAFTdi();
  }

  /**
   * calcdahsSAFTdi.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param nuberOfComponents a int
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double calcdahsSAFTdi(PhaseInterface phase, int nuberOfComponents, double temp, double pres) {
    double temp1 = ((4.0 - 6.0 * ((PhasePCSAFT) phase).getNSAFT())
        * Math.pow(1.0 - ((PhasePCSAFT) phase).getNSAFT(), 2.0)
        - (4.0 * ((PhasePCSAFT) phase).getNSAFT() - 3.0 * Math.pow(((PhasePCSAFT) phase).getNSAFT(), 2.0)) * (-2.0)
            * (1.0 - ((PhasePCSAFT) phase).getNSAFT()));
    return temp1 / Math.pow(1.0 - ((PhasePCSAFT) phase).getNSAFT(), 4.0) * getDnSAFTdi();
  }

  /**
   * calcdnSAFTdi.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param nuberOfComponents a int
   * @param temp a double
   * @param pres a double
   * @return a double
   */
  public double calcdnSAFTdi(PhaseInterface phase, int nuberOfComponents, double temp, double pres) {
    double temp1 = phase.getNumberOfMolesInPhase() / ((PhasePCSAFT) phase).getVolumeSAFT() * getmSAFTi()
        * Math.pow(getdSAFTi(), 3.0) * 1.0 / phase.getNumberOfMolesInPhase()
        + 1.0 / ((PhasePCSAFT) phase).getVolumeSAFT() * ((PhasePCSAFT) phase).getDSAFT()
        - 1.0 / Math.pow(phase.getNumberOfMolesInPhase(), 1.0) * phase.getNumberOfMolesInPhase()
            / ((PhasePCSAFT) phase).getVolumeSAFT() * ((PhasePCSAFT) phase).getDSAFT();
    return ThermodynamicConstantsInterface.pi / 6.0 * ThermodynamicConstantsInterface.avagadroNumber * (temp1);
  }

  /**
   * Getter for the field <code>dSAFTi</code>.
   *
   * @return a double
   */
  public double getdSAFTi() {
    return dSAFTi;
  }

  /**
   * Setter for the field <code>dSAFTi</code>.
   *
   * @param di a double
   */
  public void setdSAFTi(double di) {
    this.dSAFTi = di;
  }

  /**
   * Getter for the field <code>dghsSAFTdi</code>.
   *
   * @return a double
   */
  public double getDghsSAFTdi() {
    return dghsSAFTdi;
  }

  /**
   * Setter for the field <code>dghsSAFTdi</code>.
   *
   * @param dghsSAFTdi a double
   */
  public void setDghsSAFTdi(double dghsSAFTdi) {
    this.dghsSAFTdi = dghsSAFTdi;
  }

  /**
   * Getter for the field <code>dnSAFTdi</code>.
   *
   * @return a double
   */
  public double getDnSAFTdi() {
    return dnSAFTdi;
  }

  /**
   * Setter for the field <code>dnSAFTdi</code>.
   *
   * @param dnSAFTdi a double
   */
  public void setDnSAFTdi(double dnSAFTdi) {
    this.dnSAFTdi = dnSAFTdi;
  }

  /**
   * Getter for the field <code>dahsSAFTdi</code>.
   *
   * @return a double
   */
  public double getdahsSAFTdi() {
    return dahsSAFTdi;
  }

  /**
   * Setter for the field <code>dahsSAFTdi</code>.
   *
   * @param dahsSAFTdi a double
   */
  public void setdahsSAFTdi(double dahsSAFTdi) {
    this.dahsSAFTdi = dahsSAFTdi;
  }

  /**
   * Getter for the field <code>dmSAFTdi</code>.
   *
   * @return a double
   */
  public double getDmSAFTdi() {
    return dmSAFTdi;
  }

  /**
   * Setter for the field <code>dmSAFTdi</code>.
   *
   * @param dmSAFTdi a double
   */
  public void setDmSAFTdi(double dmSAFTdi) {
    this.dmSAFTdi = dmSAFTdi;
  }

  /**
   * Getter for the field <code>dlogghsSAFTdi</code>.
   *
   * @return a double
   */
  public double getDlogghsSAFTdi() {
    return dlogghsSAFTdi;
  }

  /**
   * Setter for the field <code>dlogghsSAFTdi</code>.
   *
   * @param dlogghsSAFTdi a double
   */
  public void setDlogghsSAFTdi(double dlogghsSAFTdi) {
    this.dlogghsSAFTdi = dlogghsSAFTdi;
  }
}
