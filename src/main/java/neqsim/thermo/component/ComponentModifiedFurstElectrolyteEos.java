/*
 * ComponentModifiedFurstElectrolyteEos.java
 *
 * Created on 26. februar 2001, 17:59
 */

package neqsim.thermo.component;

import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseModifiedFurstElectrolyteEos;
import neqsim.thermo.phase.PhaseModifiedFurstElectrolyteEos.DielectricMixingRule;

/**
 * ComponentModifiedFurstElectrolyteEos class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentModifiedFurstElectrolyteEos extends ComponentSrk {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  double Wi = 0;

  double WiT = 0.0;

  double epsi = 0;

  double epsiV = 0;

  double epsIonici = 0;

  double epsIoniciV = 0;

  double dEpsdNi = 0;

  double ionicCoVolume = 0;

  double solventdiElectricdn = 0.0;

  double solventdiElectricdndT = 0;

  double diElectricdn = 0;

  double diElectricdndV = 0;

  double diElectricdndT = 0;

  double bornterm = 0;

  double alphai = 0.0;

  double alphaiT = 0.0;

  double alphaiV = 0.0;

  double XLRi = 0.0;

  double XBorni = 0.0;

  double sr2On = 1.0;

  double lrOn = 1.0;

  double bornOn = 1.0;

  /**
   * Constructor for ComponentModifiedFurstElectrolyteEos.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentModifiedFurstElectrolyteEos(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
    ionicCoVolume = this.getIonicDiameter();
    if (ionicCharge != 0) {
      setIsIon(true);
    }
    b = ionicCharge != 0
        ? (neqsim.thermo.util.constants.FurstElectrolyteConstants.furstParams[0] * Math.pow(getIonicDiameter(), 3.0)
            + neqsim.thermo.util.constants.FurstElectrolyteConstants.furstParams[1]) * 1e5
        : b;
    a = ionicCharge != 0 ? 1.0e-35 : a;
    setAttractiveParameter(new neqsim.thermo.component.attractiveeosterm.AttractiveTermSchwartzentruber(this));
    lennardJonesMolecularDiameter = ionicCharge != 0
        ? Math.pow((6.0 * b / 1.0e5) / (pi * avagadroNumber), 1.0 / 3.0) * 1e10
        : lennardJonesMolecularDiameter;
  }

  /**
   * Constructor for ComponentModifiedFurstElectrolyteEos.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentModifiedFurstElectrolyteEos(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
  }

  /**
   * initFurstParam.
   */
  public void initFurstParam() {
    b = ionicCharge != 0
        ? (neqsim.thermo.util.constants.FurstElectrolyteConstants.furstParams[0] * Math.pow(getIonicDiameter(), 3.0)
            + neqsim.thermo.util.constants.FurstElectrolyteConstants.furstParams[1]) * 1e5
        : b;
    lennardJonesMolecularDiameter = ionicCharge != 0
        ? Math.pow((6.0 * b / 1.0e5) / (pi * avagadroNumber), 1.0 / 3.0) * 1e10
        : lennardJonesMolecularDiameter;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public ComponentModifiedFurstElectrolyteEos clone() {
    ComponentModifiedFurstElectrolyteEos clonedComponent = null;
    try {
      clonedComponent = (ComponentModifiedFurstElectrolyteEos) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of ComponentModifiedFurstElectrolyteEos", ex);
    }

    return clonedComponent;
  }

  /** {@inheritDoc} */
  @Override
  public double calca() {
    if (ionicCharge != 0) {
      return a;
    } else {
      return super.calca();
    }
  }

  /** {@inheritDoc} */
  @Override
  public double calcb() {
    if (ionicCharge != 0) {
      return b;
    } else {
      return super.calcb();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void Finit(PhaseInterface phase, double temp, double pres, double totMoles, double beta,
      int numberOfComponents, int initType) {
    Wi = ((PhaseModifiedFurstElectrolyteEos) phase).calcWi(componentNumber, phase, temp, pres, numberOfComponents);
    WiT = ((PhaseModifiedFurstElectrolyteEos) phase).calcWiT(componentNumber, phase, temp, pres, numberOfComponents);
    epsi = dEpsdNi(phase, numberOfComponents, temp, pres);
    epsiV = dEpsdNidV(phase, numberOfComponents, temp, pres);
    epsIonici = dEpsIonicdNi(phase, numberOfComponents, temp, pres);
    epsIoniciV = dEpsIonicdNidV(phase, numberOfComponents, temp, pres);
    solventdiElectricdn = calcSolventdiElectricdn(phase, numberOfComponents, temp, pres);
    solventdiElectricdndT = calcSolventdiElectricdndT(phase, numberOfComponents, temp, pres);
    diElectricdn = calcdiElectricdn(phase, numberOfComponents, temp, pres);
    diElectricdndV = calcdiElectricdndV(phase, numberOfComponents, temp, pres);
    diElectricdndT = calcdiElectricdndT(phase, numberOfComponents, temp, pres);
    alphai = -(electronCharge * electronCharge * avagadroNumber) / (vacumPermittivity
        * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 2.0) * R * temp) * diElectricdn;
    alphaiT = -electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 2.0) * R
            * temp)
        * diElectricdndT
        + electronCharge * electronCharge * avagadroNumber
            / (vacumPermittivity * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 2.0) * R
                * temp * temp)
            * diElectricdn
        + 2.0
            * electronCharge * electronCharge * avagadroNumber / (vacumPermittivity
                * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 3.0) * R * temp)
            * diElectricdn * ((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstantdT();
    alphaiV = -electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 2.0) * R
            * temp)
        * diElectricdndV
        + 2.0
            * electronCharge * electronCharge * avagadroNumber / (vacumPermittivity
                * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 3.0) * R * temp)
            * diElectricdn * ((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstantdV();
    XLRi = calcXLRdN(phase, numberOfComponents, temp, pres);
    if (getLennardJonesMolecularDiameter() > 0) {
      XBorni = ionicCharge * ionicCharge / (getLennardJonesMolecularDiameter() * 1e-10);
    }
    super.Finit(phase, temp, pres, totMoles, beta, numberOfComponents, initType);
  }

  /**
   * dAlphaLRdndn.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dAlphaLRdndn(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double temp = 2.0 * electronCharge * electronCharge * avagadroNumber
        / (vacumPermittivity
            * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 3.0) * R * temperature)
        * diElectricdn
        * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
            .getDielectricConstantdn()
        - electronCharge
            * electronCharge * avagadroNumber / (vacumPermittivity
                * Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getDielectricConstant(), 2.0) * R * temperature)
            * calcdiElectricdndn(j, phase, numberOfComponents, temperature, pressure);
    return temp;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double Fsup = super.dFdN(phase, numberOfComponents, temperature, pressure);
    double FSR2 = dFSR2dN(phase, numberOfComponents, temperature, pressure);
    double FLR = dFLRdN(phase, numberOfComponents, temperature, pressure);
    double FBorn = dFBorndN(phase, numberOfComponents, temperature, pressure);
    // System.out.println("phase " + phase.getType());
    // System.out.println("name " + componentName);
    // System.out.println("Fsup: " + super.dFdN(phase,
    // numberOfComponents,temperature, pressure));
    // if(componentName.equals("Na+")){
    // System.out.println("FnSR: " + dFSR2dN(phase, numberOfComponents, temperature,
    // pressure));
    // System.out.println("FLRn: " + dFLRdN(phase, numberOfComponents,temperature,
    // pressure));
    // }
    return Fsup + sr2On * FSR2 + lrOn * FLR + bornOn * FBorn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return super.dFdNdT(phase, numberOfComponents, temperature, pressure)
        + sr2On * dFSR2dNdT(phase, numberOfComponents, temperature, pressure)
        + lrOn * dFLRdNdT(phase, numberOfComponents, temperature, pressure)
        + bornOn * dFBorndNdT(phase, numberOfComponents, temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return super.dFdNdV(phase, numberOfComponents, temperature, pressure)
        + sr2On * dFSR2dNdV(phase, numberOfComponents, temperature, pressure)
        + lrOn * dFLRdNdV(phase, numberOfComponents, temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return super.dFdNdN(j, phase, numberOfComponents, temperature, pressure)
        + sr2On * dFSR2dNdN(j, phase, numberOfComponents, temperature, pressure)
        + lrOn * dFLRdNdN(j, phase, numberOfComponents, temperature, pressure)
        + bornOn * dFBorndNdN(j, phase, numberOfComponents, temperature, pressure);
  }

  // Long Range term equations and derivatives
  /**
   * dFLRdN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFLRdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).FLRXLR() * XLRi
        + ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLR() * alphai;
    // + ((PhaseModifiedFurstElectrolyteEos) phase).FLRGammaLR()*gammaLRdn;
  }

  /**
   * dFLRdNdT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFLRdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLRdX() * XLRi
        * ((PhaseModifiedFurstElectrolyteEos) phase).getAlphaLRT()
        + ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLR() * alphaiT
        + dFLRdNdGamma(phase) * ((PhaseModifiedFurstElectrolyteEos) phase).calcShieldingParameterdT();
  }

  /**
   * dFLRdNdV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFLRdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return 1e-5 * (((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLRdX() * XLRi
        * ((PhaseModifiedFurstElectrolyteEos) phase).getAlphaLRV()
        + ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLR() * alphaiV
        + dFLRdNdGamma(phase) * ((PhaseModifiedFurstElectrolyteEos) phase).calcGammaLRdV());
  }

  /**
   * dFLRdNdN.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFLRdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLRdX() * XLRi
        * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
            .getAlphai()
        + ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLR()
            * dAlphaLRdndn(j, phase, numberOfComponents, temperature, pressure)
        + ((PhaseModifiedFurstElectrolyteEos) phase).dFdAlphaLRdX() * alphai
            * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
                .getXLRi()
        + dFLRdNdGamma(phase) * ((ComponentModifiedFurstElectrolyteEos) phase.getComponent(j)).calcGammaLRdn(phase,
            numberOfComponents, temperature, pressure);
  }

  /**
   * calcXLRdN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcXLRdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return Math.pow(getIonicCharge(), 2.0) * ((PhaseModifiedFurstElectrolyteEos) phase).getShieldingParameter()
        / (1.0 + ((PhaseModifiedFurstElectrolyteEos) phase).getShieldingParameter() * getLennardJonesMolecularDiameter()
            * 1e-10);
  }

  /**
   * FLRN.
   *
   * @return a double
   */
  public double FLRN() {
    return 0.0;
  }

  private double volumeDerivative(PhaseModifiedFurstElectrolyteEos phase, double temperature, int j, boolean thermal) {
    double volume = 1e-50;
    for (int k = 0; k < phase.getNumberOfComponents(); k++) {
      ComponentInterface component = phase.getComponent(k);
      if (component.getIonicCharge() == 0) {
        volume += component.getNumberOfMolesInPhase() * component.getCriticalVolume();
      }
    }
    // Differentiate the normalized mean before applying the outer Looyenga cube.
    boolean cube = phase.getDielectricMixingRule() == DielectricMixingRule.LOOYENGA;
    double mean = phase.getSolventDiElectricConstant();
    double value = getDielectricConstant(temperature);
    if (cube) {
      mean = Math.cbrt(mean);
      value = Math.cbrt(value);
    }
    double wi = getCriticalVolume() / volume;
    double di = wi * (value - mean);
    double slope = cube ? 3.0 * mean * mean : 1.0;
    double curvature = cube ? 6.0 * mean : 0.0;
    if (thermal) {
      double dt = phase.getSolventDiElectricConstantdT() / slope;
      double pure = getDielectricConstantdT(temperature);
      if (cube && (value != 0.0 || pure != 0.0)) {
        pure /= 3.0 * value * value;
      }
      return curvature * di * dt + slope * wi * (pure - dt);
    }
    if (j < 0) {
      return slope * di;
    }
    double wj = phase.getComponent(j).getCriticalVolume() / volume;
    double other = phase.getComponent(j).getDielectricConstant(temperature);
    double dj = wj * ((cube ? Math.cbrt(other) : other) - mean);
    return curvature * di * dj - slope * (wi * dj + wj * di);
  }

  /**
   * calcSolventdiElectricdn.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcSolventdiElectricdn(PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    if (getIonicCharge() != 0) {
      return 0.0;
    }
    PhaseModifiedFurstElectrolyteEos eos = (PhaseModifiedFurstElectrolyteEos) phase;
    if (eos.getDielectricMixingRule() != DielectricMixingRule.MOLAR_AVERAGE) {
      return volumeDerivative(eos, temperature, -1, false);
    }
    double ans2 = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (phase.getComponent(i).getIonicCharge() == 0) {
        ans2 += phase.getComponent(i).getNumberOfMolesInPhase();
      }
    }
    // return 0.0;
    return getDielectricConstant(temperature) / ans2
        - ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstant() / ans2;
  }

  /**
   * calcSolventdiElectricdndn.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcSolventdiElectricdndn(int j, PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    if (getIonicCharge() != 0 || ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j).getIonicCharge() != 0) {
      return 0.0;
    }
    PhaseModifiedFurstElectrolyteEos eos = (PhaseModifiedFurstElectrolyteEos) phase;
    if (eos.getDielectricMixingRule() != DielectricMixingRule.MOLAR_AVERAGE) {
      return volumeDerivative(eos, temperature, j, false);
    }
    double ans2 = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (phase.getComponent(i).getIonicCharge() == 0) {
        ans2 += phase.getComponent(i).getNumberOfMolesInPhase();
      }
    }
    // return 0.0;
    return -getDielectricConstant(temperature) / (ans2 * ans2)
        - ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j).getDielectricConstant(temperature) / (ans2 * ans2)
        + 2.0 * ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstant() / (ans2 * ans2);
  }

  /**
   * calcSolventdiElectricdndT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcSolventdiElectricdndT(PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    if (getIonicCharge() != 0) {
      return 0.0;
    }
    PhaseModifiedFurstElectrolyteEos eos = (PhaseModifiedFurstElectrolyteEos) phase;
    if (eos.getDielectricMixingRule() != DielectricMixingRule.MOLAR_AVERAGE) {
      return volumeDerivative(eos, temperature, -1, true);
    }
    double ans2 = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      if (phase.getComponent(i).getIonicCharge() == 0) {
        ans2 += phase.getComponent(i).getNumberOfMolesInPhase();
      }
    }
    // return 0.0;
    return getDielectricConstantdT(temperature) / ans2
        - ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstantdT() / ans2;
  }

  /**
   * calcdiElectricdn.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcdiElectricdn(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double X = (1.0 - ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic())
        / (1.0 + ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0);
    double Y = ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstant() - 1.0;
    double dXdf = getEpsIonici() * -3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 2.0);
    double dYdf = getSolventDiElectricConstantdn();
    return dYdf * X + Y * dXdf;
  }

  /**
   * calcdiElectricdndV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcdiElectricdndV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double dXdf = ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonicdV() * -3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 2.0);
    double dYdf = getSolventDiElectricConstantdn();
    // The dielectric mixture is 1 + (solvent dielectric - 1) times the ionic packing correction.
    double d1 = ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstant() - 1.0;
    double d2 = epsIoniciV * -3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 2.0);
    double d3 = ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonicdV() * epsIonici * 3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 3.0);
    return dYdf * dXdf + d1 * d2 + d1 * d3;
  }

  /**
   * calcdiElectricdndn.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcdiElectricdndn(int j, PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    double dYdf = ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
        .getSolventDiElectricConstantdn();
    double dXdfdfj = getEpsIonici() * -3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 2.0);

    double dXdf = ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
        .getEpsIonici() * getEpsIonici() * 3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 3.0);
    // The dielectric mixture is 1 + (solvent dielectric - 1) times the ionic packing correction.
    double d1 = ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstant() - 1.0;

    double d2 = ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
        .getEpsIonici() * -3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 2.0);
    double d5 = getSolventDiElectricConstantdn();

    double d3 = calcSolventdiElectricdndn(j, phase, numberOfComponents, temperature, pressure);
    double d4 = (1.0 - ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic())
        / (1.0 + ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0);

    return dYdf * dXdfdfj + dXdf * d1 + d2 * d5 + d3 * d4;
  }

  /**
   * calcdiElectricdndT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double calcdiElectricdndT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double X = (1.0 - ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic())
        / (1.0 + ((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0);
    double Y = ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstantdT();
    double dXdf = getEpsIonici() * -3.0 / 2.0
        / Math.pow(((PhaseModifiedFurstElectrolyteEos) phase).getEpsIonic() / 2.0 + 1.0, 2.0);
    double dYdf = solventdiElectricdndT;
    return dYdf * X + Y * dXdf;
  }

  /**
   * Derivative of the stationary shielding parameter with respect to this component amount at fixed T and V.
   *
   * @param phase current electrolyte phase
   * @param numberOfComponents number of components in the phase
   * @param temperature temperature in kelvin
   * @param pressure pressure in bara
   * @return implicit shielding response, or zero when the phase has no ionic inventory
   */
  public double calcGammaLRdn(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    PhaseModifiedFurstElectrolyteEos electrolyte = (PhaseModifiedFurstElectrolyteEos) phase;
    return electrolyte.getShieldingParameter() == 0.0 ? 0.0 : -dFLRdNdGamma(phase) / electrolyte.dFLRdGammaLRdGammaLR();
  }

  /**
   * Mixed component-shielding derivative before eliminating the stationary shielding coordinate.
   *
   * @param phase current electrolyte phase with initialized component derivatives
   * @return the long-range mixed derivative at fixed T and total volume
   */
  private double dFLRdNdGamma(PhaseInterface phase) {
    PhaseModifiedFurstElectrolyteEos electrolyte = (PhaseModifiedFurstElectrolyteEos) phase;
    double denominator = 1.0 + electrolyte.getShieldingParameter() * getLennardJonesMolecularDiameter() * 1e-10;
    return -(alphai * electrolyte.XLRdGammaLR()
        + electrolyte.getAlphaLR2() * getIonicCharge() * getIonicCharge() / (denominator * denominator)) / (4.0 * pi);
  }

  // Short Range term equations and derivatives
  /**
   * dFSR2dN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFSR2dN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).FSR2eps() * epsi
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2W() * Wi;
  }

  /**
   * dFSR2dNdT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFSR2dNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).FSR2W() * WiT
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2epsW() * epsi
            * ((PhaseModifiedFurstElectrolyteEos) phase).getWT();
  }

  /**
   * dFSR2dNdV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFSR2dNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return 1.0e-5 * (+((PhaseModifiedFurstElectrolyteEos) phase).FSR2epseps() * epsi
        * ((PhaseModifiedFurstElectrolyteEos) phase).getEpsdV()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2eps() * epsiV
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2epsW() * Wi
            * ((PhaseModifiedFurstElectrolyteEos) phase).getEpsdV()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2epsV() * epsi
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2VW() * Wi);
  }

  /**
   * dFSR2dNdN.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFSR2dNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).FSR2epseps() * epsi
        * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j)).getEpsi()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2epsW() * Wi
            * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
                .getEpsi()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2W() * ((PhaseModifiedFurstElectrolyteEos) phase)
            .calcWij(componentNumber, j, phase, temperature, pressure, numberOfComponents)
        + ((PhaseModifiedFurstElectrolyteEos) phase).FSR2epsW() * epsi
            * ((PhaseModifiedFurstElectrolyteEos) phase).calcWi(j, phase, temperature, pressure, numberOfComponents);
  }

  /**
   * dEpsdNi.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dEpsdNi(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return avagadroNumber * pi / 6.0 * Math.pow(lennardJonesMolecularDiameter * 1.0e-10, 3.0)
        * (1.0 / (phase.getMolarVolume() * 1.0e-5 * phase.getNumberOfMolesInPhase()));
  }

  /**
   * dEpsdNidV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dEpsdNidV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return (-avagadroNumber * pi / 6.0 * Math.pow(lennardJonesMolecularDiameter * 1.0e-10, 3.0)
        * (1.0 / (Math.pow(phase.getMolarVolume() * 1.0e-5 * phase.getNumberOfMolesInPhase(), 2.0))));
  }

  /**
   * dEpsIonicdNi.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dEpsIonicdNi(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    if (ionicCharge == 0) {
      return 0.0;
    } else {
      return pi / 6.0 * (avagadroNumber * Math.pow(lennardJonesMolecularDiameter * 1.0e-10, 3.0))
          * (1.0 / (phase.getMolarVolume() * 1.0e-5 * phase.getNumberOfMolesInPhase()));
    }
  }

  /**
   * dEpsIonicdNidV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dEpsIonicdNidV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    if (ionicCharge == 0) {
      return 0.0;
    }
    return (-avagadroNumber * pi / 6.0 * Math.pow(lennardJonesMolecularDiameter * 1e-10, 3.0)
        / (Math.pow(phase.getMolarVolume() * 1e-5 * phase.getNumberOfMolesInPhase(), 2.0)));
  }

  // Born term equations and derivatives
  /**
   * dFBorndN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFBorndN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).FBornX() * getXBorni()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornD() * solventdiElectricdn;
  }

  /**
   * dFBorndNdT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFBorndNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return (((PhaseModifiedFurstElectrolyteEos) phase).FBornTX() * XBorni
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornDX() * XBorni
            * ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstantdT())
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornTD() * getSolventDiElectricConstantdn()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornD() * solventdiElectricdndT
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornDD() * getSolventDiElectricConstantdn()
            * ((PhaseModifiedFurstElectrolyteEos) phase).getSolventDiElectricConstantdT();
  }

  /**
   * dFBorndNdN.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFBorndNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    return ((PhaseModifiedFurstElectrolyteEos) phase).FBornDD() * solventdiElectricdn
        * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
            .getSolventDiElectricConstantdn()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornDX() * XBorni
            * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
                .getSolventDiElectricConstantdn()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornDX() * solventdiElectricdn
            * ((ComponentModifiedFurstElectrolyteEos) ((PhaseModifiedFurstElectrolyteEos) phase).getComponent(j))
                .getXBorni()
        + ((PhaseModifiedFurstElectrolyteEos) phase).FBornD()
            * calcSolventdiElectricdndn(j, phase, numberOfComponents, temperature, pressure);
  }

  /**
   * Getter for the field <code>ionicCoVolume</code>.
   *
   * @return a double
   */
  public double getIonicCoVolume() {
    return ionicCoVolume;
  }

  /**
   * getDielectricConstantdn.
   *
   * @return a double
   */
  public double getDielectricConstantdn() {
    return diElectricdn;
  }

  /**
   * getSolventDiElectricConstantdn.
   *
   * @return a double
   */
  public double getSolventDiElectricConstantdn() {
    return solventdiElectricdn;
  }

  /**
   * getBornVal.
   *
   * @return a double
   */
  public double getBornVal() {
    return bornterm;
  }

  /**
   * Getter for the field <code>epsi</code>.
   *
   * @return a double
   */
  public double getEpsi() {
    return epsi;
  }

  /**
   * Getter for the field <code>epsIonici</code>.
   *
   * @return a double
   */
  public double getEpsIonici() {
    return epsIonici;
  }

  /**
   * Getter for the field <code>alphai</code>.
   *
   * @return a double
   */
  public double getAlphai() {
    return alphai;
  }

  /**
   * getXLRi.
   *
   * @return a double
   */
  public double getXLRi() {
    return XLRi;
  }

  /**
   * getXBorni.
   *
   * @return a double
   */
  public double getXBorni() {
    return XBorni;
  }
}
