package neqsim.thermo.component;

import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.util.constants.FurstElectrolyteConstants;

/**
 * ComponentElectrolyteCPA class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentElectrolyteCPA extends ComponentModifiedFurstElectrolyteEos implements ComponentCPAInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Flag indicating whether CPA association calculations are enabled. */
  int cpaon = 1;
  /** Current CPA association-site fractions. */
  double[] xsite = new double[0];
  /** Derivatives of CPA site fractions with respect to component mole amounts. */
  double[][] xsitedni = new double[0][0];
  /** Previous CPA association-site fractions. */
  double[] xsiteOld = new double[0];
  /** Derivative of CPA site fractions with respect to volume. */
  double[] xsitedV = new double[0];
  /** Derivative of CPA site fractions with respect to temperature. */
  double[] xsitedT = new double[0];
  /** Temperature derivative of the site-fraction temperature derivative. */
  double[] xsitedTdT = new double[0];

  /**
   * Reinitializes ionic covolume and diameter from the CPA table. Model selection must not switch the shared ScRK
   * defaults: CPA and ScRK components can be constructed and reinitialized in any order.
   */
  @Override
  public void initFurstParam() {
    if (ionicCharge != 0) {
      b = (FurstElectrolyteConstants.getFurstParamCPA(0) * Math.pow(getIonicDiameter(), 3.0)
          + FurstElectrolyteConstants.getFurstParamCPA(1)) * 1e5;
      lennardJonesMolecularDiameter = Math.pow((6.0 * b / 1.0e5) / (pi * avagadroNumber), 1.0 / 3.0) * 1e10;
    }
  }

  /**
   * Constructor for ComponentElectrolyteCPA.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentElectrolyteCPA(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
    initFurstParam();
    xsite = new double[numberOfAssociationSites];
    xsitedni = new double[numberOfAssociationSites][100];
    xsitedV = new double[numberOfAssociationSites];
    xsitedT = new double[numberOfAssociationSites];
    xsitedTdT = new double[numberOfAssociationSites];
    xsiteOld = new double[numberOfAssociationSites];
    if (numberOfAssociationSites != 0 && cpaon == 1) {
      // System.out.println("ass sites: " + numberOfAssociationSites);
      // System.out.println("aSRK " + a + " aCPA " + aCPA);
      // System.out.println("bSRK " + b + " bCPA " + bCPA);
      for (int j = 0; j < getNumberOfAssociationSites(); j++) {
        setXsite(j, 1.0);
        setXsiteOld(j, 1.0);
        setXsitedV(j, 0.0);
        setXsitedT(j, 0.0);
      }
      if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
        a = aCPA;
        b = bCPA;
      }
      setAttractiveTerm(0);
    }
    // double[] surfTensInfluenceParamtemp = {-0.0286407191587279700,
    // -1.85760887578596, 0.520588, -0.1386439759, 1.1216308727071944};
    // this.surfTensInfluenceParam = surfTensInfluenceParamtemp;
  }

  /**
   * Constructor for ComponentElectrolyteCPA.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentElectrolyteCPA(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
    initFurstParam();
    xsite = new double[numberOfAssociationSites];
    xsitedni = new double[numberOfAssociationSites][100];
    xsitedV = new double[numberOfAssociationSites];
    xsitedT = new double[numberOfAssociationSites];
    xsitedTdT = new double[numberOfAssociationSites];
    xsiteOld = new double[numberOfAssociationSites];
    if (numberOfAssociationSites != 0 && cpaon == 1) {
      for (int j = 0; j < getNumberOfAssociationSites(); j++) {
        setXsite(j, 1.0);
        setXsiteOld(j, 1.0);
        setXsitedV(j, 0.0);
        setXsitedT(j, 0.0);
      }
      if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
        a = aCPA;
        b = bCPA;
      }
      setAttractiveTerm(0);
    }
    // double[] surfTensInfluenceParamtemp = {-0.0286407191587279700,
    // -1.85760887578596, 0.520588, -0.1386439759, 1.1216308727071944};
    // this.surfTensInfluenceParam = surfTensInfluenceParamtemp;
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public ComponentElectrolyteCPA clone() {
    ComponentElectrolyteCPA clonedComponent = null;
    try {
      clonedComponent = (ComponentElectrolyteCPA) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of ComponentElectrolyteCPA", ex);
    }

    clonedComponent.xsite = xsite.clone();
    System.arraycopy(this.xsite, 0, clonedComponent.xsite, 0, xsite.length);
    clonedComponent.xsiteOld = xsiteOld.clone();
    System.arraycopy(this.xsiteOld, 0, clonedComponent.xsiteOld, 0, xsiteOld.length);
    clonedComponent.xsitedV = xsitedV.clone();
    System.arraycopy(this.xsitedV, 0, clonedComponent.xsitedV, 0, xsitedV.length);
    clonedComponent.xsitedT = xsitedT.clone();
    System.arraycopy(this.xsitedT, 0, clonedComponent.xsitedT, 0, xsitedT.length);
    clonedComponent.xsitedTdT = xsitedTdT.clone();
    System.arraycopy(this.xsitedTdT, 0, clonedComponent.xsitedTdT, 0, xsitedTdT.length);
    clonedComponent.xsitedni = xsitedni.clone();
    for (int site = 0; site < xsitedni.length; site++) {
      clonedComponent.xsitedni[site] = xsitedni[site] == null ? null : xsitedni[site].clone();
    }
    return clonedComponent;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrection() {
    boolean hasCpaRackettValue = getRacketZCPA() >= 1.0e-10 || cpaon != 1;
    if (!hasCpaRackettValue && !hasVolumeCorrection()) {
      return 0.0;
    }
    if (hasCpaRackettValue) {
      setVolumeCorrectionT(getVolumeCorrectionT_CPA());
      setRacketZ(getRacketZCPA());
    }
    // An explicit volume shift is returned also for a component without a CPA Rackett value.
    return super.getVolumeCorrection();
  }

  /** {@inheritDoc} */
  @Override
  public void setAttractiveTerm(int i) {
    super.setAttractiveTerm(i);
    if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
      getAttractiveTerm().setm(mCPA);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void seta(double a) {
    aCPA = a;
  }

  /** {@inheritDoc} */
  @Override
  public void setb(double value) {
    if (ionicCharge != 0 && !(Math.abs(aCPA) > 1e-6 && cpaon == 1)) {
      // The ionic fallback in calcb() reads the inherited covolume, not bCPA.
      super.setb(value);
    } else {
      bCPA = value;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double calca() {
    if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
      return aCPA;
    } else {
      return super.calca();
    }
  }

  /** {@inheritDoc} */
  @Override
  public double calcb() {
    if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
      return bCPA;
    } else {
      return super.calcb();
    }
  }

  /** {@inheritDoc} */
  @Override
  public double dFdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double Fsup = super.dFdN(phase, numberOfComponents, temperature, pressure);
    double Fcpa = 0.0;
    // if(phase.getPhaseType()==1) cpaon=0;
    if (((PhaseCPAInterface) phase).getTotalNumberOfAccociationSites() > 0) {
      Fcpa = dFCPAdN(phase, numberOfComponents, temperature, pressure);
    }
    // System.out.println("Fsup " + Fsup + " fcpa " + Fcpa);
    // System.out.println("i " + componentNumber + " dFCPAdn " + Fcpa);
    return Fsup + cpaon * Fcpa;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    if (((PhaseCPAInterface) phase).getTotalNumberOfAccociationSites() > 0) {
      return super.dFdNdT(phase, numberOfComponents, temperature, pressure)
          + cpaon * dFCPAdNdT(phase, numberOfComponents, temperature, pressure);
    } else {
      return super.dFdNdT(phase, numberOfComponents, temperature, pressure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    // System.out.println("dQdndV " + dFCPAdNdV(phase, numberOfComponents,
    // temperature, pressure) + " dFdndV " + super.dFdNdV(phase, numberOfComponents,
    // temperature, pressure));
    if (((PhaseCPAInterface) phase).getTotalNumberOfAccociationSites() > 0) {
      return super.dFdNdV(phase, numberOfComponents, temperature, pressure)
          + cpaon * dFCPAdNdV(phase, numberOfComponents, temperature, pressure);
    } else {
      return super.dFdNdV(phase, numberOfComponents, temperature, pressure);
    }
  }

  /** {@inheritDoc} */
  @Override
  public double dFdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    // System.out.println("ij " + componentNumber + " " + j + " dQCPAdndn " +
    // dFCPAdNdN(j, phase, numberOfComponents, temperature, pressure)+ " dQsrkdndn "
    // + super.dFdNdN(j, phase, numberOfComponents, temperature, pressure));
    // System.out.println("dFdndn " +(super.dFdNdN(j, phase, numberOfComponents,
    // temperature, pressure) + dFCPAdNdN(j, phase, numberOfComponents, temperature,
    // pressure)));
    if (((PhaseCPAInterface) phase).getTotalNumberOfAccociationSites() > 0) {
      return super.dFdNdN(j, phase, numberOfComponents, temperature, pressure)
          + cpaon * dFCPAdNdN(j, phase, numberOfComponents, temperature, pressure);
    } else {
      return super.dFdNdN(j, phase, numberOfComponents, temperature, pressure);
    }
  }

  /**
   * dFCPAdNdN.
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFCPAdNdN(int j, PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double temp1 = 0;
    for (int i = 0; i < numberOfAssociationSites; i++) {
      temp1 += 1.0 / getXsite()[i] * getXsitedni(i, j);
    }
    double tot2 = 0.0;
    for (int i = 0; i < phase.getComponent(j).getNumberOfAssociationSites(); i++) {
      tot2 += calc_lngi(phase) * (1.0 - ((ComponentElectrolyteCPA) phase.getComponent(j)).getXsite()[i]);
    }
    double tot1 = 1.0 / 2.0 * tot2;

    double tot4 = 0.0;
    tot4 = 0.5 * ((PhaseCPAInterface) phase).getHcpatot() * calc_lngij(j, phase);
    double tot10 = 0.0;
    for (int kk = 0; kk < phase.getNumberOfComponents(); kk++) {
      for (int k = 0; k < phase.getComponent(kk).getNumberOfAssociationSites(); k++) {
        tot10 += -phase.getComponent(kk).getNumberOfMolesInPhase()
            * ((ComponentElectrolyteCPA) phase.getComponent(kk)).getXsitedni(k, j);
      }
    }
    double tot11 = tot10 / 2.0 * calc_lngi(phase);

    // System.out.println("dFCPAdndn " + (temp1 - tot1 - tot4 - tot11));
    return temp1 - tot1 - tot4 - tot11;
  }

  /**
   * dFCPAdN.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFCPAdN(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double xi = 0.0;
    for (int i = 0; i < numberOfAssociationSites; i++) {
      xi += Math.log(xsite[i]);
    }
    // System.out.println("dFCPAdn " + ((xi - ((PhaseCPAInterface)
    // phase).getHcpatot() / 2.0 * calc_lngi(phase)))+ " " + componentNumber);
    return (xi - ((PhaseCPAInterface) phase).getHcpatot() / 2.0 * calc_lngi(phase));
  }

  /**
   * dFCPAdNdV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFCPAdNdV(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double xi = 0.0;
    for (int i = 0; i < numberOfAssociationSites; i++) {
      xi += (1.0 / xsite[i]) * xsitedV[i];
    }

    double tot1 = 0.0;
    double tot2 = 0.0;
    for (int k = 0; k < phase.getNumberOfComponents(); k++) {
      tot2 = 0.0;
      for (int i = 0; i < phase.getComponent(k).getNumberOfAssociationSites(); i++) {
        tot2 -= calc_lngi(phase) * ((ComponentElectrolyteCPA) phase.getComponent(k)).getXsitedV()[i];
      }
      tot1 += 1.0 / 2.0 * tot2 * phase.getComponent(k).getNumberOfMolesInPhase();
    }

    double tot3 = 0.0;
    double tot4 = 0.0;
    for (int k = 0; k < phase.getNumberOfComponents(); k++) {
      tot3 = 0.0;
      for (int i = 0; i < phase.getComponent(k).getNumberOfAssociationSites(); i++) {
        tot3 += (1.0 - ((ComponentElectrolyteCPA) phase.getComponent(k)).getXsite()[i]) * calc_lngidV(phase);
      }
      tot4 += 0.5 * phase.getComponent(k).getNumberOfMolesInPhase() * tot3;
    }
    // System.out.println("dFCPAdndV " + (xi - tot1 - tot4));
    return xi - tot1 - tot4;
  }

  /**
   * dFCPAdNdT.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param numberOfComponents a int
   * @param temperature a double
   * @param pressure a double
   * @return a double
   */
  public double dFCPAdNdT(PhaseInterface phase, int numberOfComponents, double temperature, double pressure) {
    double xi = 0.0;
    for (int i = 0; i < numberOfAssociationSites; i++) {
      xi += 1.0 / xsite[i] * xsitedT[i];
    }

    double tot1 = 0.0;
    double tot2 = 0.0;
    for (int k = 0; k < phase.getNumberOfComponents(); k++) {
      tot2 = 0.0;
      for (int i = 0; i < phase.getComponent(k).getNumberOfAssociationSites(); i++) {
        tot2 -= ((ComponentElectrolyteCPA) phase.getComponent(k)).getXsitedT()[i];
      }
      tot1 += tot2 * phase.getComponent(k).getNumberOfMolesInPhase();
    }
    // System.out.println("dFCPAdndT " + (xi - 1.0 / 2.0 * calc_lngi(phase) *
    // tot1));
    // System.out.println("dlngdni " + calc_lngi(phase));
    return xi - 1.0 / 2.0 * calc_lngi(phase) * tot1;
  }

  /**
   * calc_hCPAdn.
   *
   * @return a double
   */
  public double calc_hCPAdn() {
    double hdn = 0.0;
    for (int i = 0; i < getNumberOfAssociationSites(); i++) {
      hdn = 1.0 - getXsite()[i];
    }
    return hdn;
  }

  /** {@inheritDoc} */
  @Override
  public double dFCPAdXi(int site, PhaseInterface phase) {
    return getNumberOfMolesInPhase() * (1.0 / xsite[site] - 1.0 / 2.0);
  }

  /**
   * dFCPAdXidni.
   *
   * @param site a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double dFCPAdXidni(int site, PhaseInterface phase) {
    return (1.0 / xsite[site] - 1.0 / 2.0);
  }

  /** {@inheritDoc} */
  @Override
  public double dFCPAdXidXj(int sitei, int sitej, int compj, PhaseInterface phase) {
    double fact = 0.0;
    if (sitei == sitej && compj == componentNumber) {
      fact = 1.0;
    }
    return -getNumberOfMolesInPhase() / Math.pow(xsite[sitei], 2.0) * fact
        - getNumberOfMolesInPhase() * phase.getComponent(compj).getNumberOfMolesInPhase()
            * ((PhaseCPAInterface) phase).getCpaMixingRule().calcDelta(sitei, sitej, componentNumber, compj, phase,
                phase.getTemperature(), phase.getPressure(), phase.getNumberOfComponents());
  }

  /** {@inheritDoc} */
  @Override
  public double dFCPAdVdXi(int site, PhaseInterface phase) {
    return -1.0 / (2.0 * phase.getTotalVolume())
        * (1.0 - phase.getTotalVolume() * ((PhaseCPAInterface) phase).getGcpav()) * getNumberOfMolesInPhase();
  }

  /** {@inheritDoc} */
  @Override
  public double dFCPAdNdXi(int site, PhaseInterface phase) {
    double xi = 1.0 / xsite[site];

    // return xi - tempp;
    return xi + getNumberOfMolesInPhase() / 2.0 * calc_lngi(phase);
  }

  /**
   * dFCPAdNdXidXdV.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double dFCPAdNdXidXdV(PhaseInterface phase) {
    double temp = 0.0;
    for (int i = 0; i < numberOfAssociationSites; i++) {
      temp += dFCPAdNdXi(i, phase) * getXsitedV()[i];
    }
    return temp;
  }

  /**
   * calc_lngi.
   *
   * <p>
   * Uses standard Carnahan-Starling formula to match PhaseCPAInterface.calc_g() and ComponentSrkCPA.calc_lngi().
   * </p>
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double calc_lngi(PhaseInterface phase) {
    return 2.0 * getBi() * (10.0 * phase.getTotalVolume() - phase.getB())
        / ((8.0 * phase.getTotalVolume() - phase.getB()) * (4.0 * phase.getTotalVolume() - phase.getB()));
  }

  /**
   * calc_lngidV.
   *
   * <p>
   * Uses standard Carnahan-Starling formula to match ComponentSrkCPA.calc_lngidV().
   * </p>
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double calc_lngidV(PhaseInterface phase) {
    return 2.0 * getBi() * (10.0)
        / ((8.0 * phase.getTotalVolume() - phase.getB()) * (4.0 * phase.getTotalVolume() - phase.getB()))
        - 2.0 * getBi() * (10.0 * phase.getTotalVolume() - phase.getB())
            * (2.0 * 32.0 * phase.getTotalVolume() - 12.0 * phase.getB()) / Math.pow(
                ((8.0 * phase.getTotalVolume() - phase.getB()) * (4.0 * phase.getTotalVolume() - phase.getB())), 2.0);
  }

  /**
   * calc_lngij.
   *
   * <p>
   * Uses standard Carnahan-Starling formula to match ComponentSrkCPA.calc_lngij().
   * </p>
   *
   * @param j a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public double calc_lngij(int j, PhaseInterface phase) {
    double V = phase.getTotalVolume();
    double B = phase.getB();
    double temp1 = 8.0 * V - B;
    double temp2 = 4.0 * V - B;
    double temp3 = 10.0 * V - B;
    double temp = temp3 / (temp1 * temp2);
    double temp1sq = temp1 * temp1;
    double temp2sq = temp2 * temp2;
    double biJ = ((ComponentEosInterface) phase.getComponent(j)).getBi();
    double tempj = (-biJ * temp1 * temp2 + biJ * temp3 * (temp1 + temp2)) / (temp1sq * temp2sq);
    return 2.0 * (getBij(j) * temp + getBi() * tempj);
  }

  /** {@inheritDoc} */
  @Override
  public double[] getXsite() {
    return this.xsite;
  }

  /**
   * Setter for property xsite.
   *
   * @param xsite New value of property xsite.
   */
  public void setXsite(double[] xsite) {
    this.xsite = xsite;
  }

  /** {@inheritDoc} */
  @Override
  public void setXsite(int i, double xsite) {
    this.xsite[i] = xsite;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getXsitedV() {
    return this.xsitedV;
  }

  /** {@inheritDoc} */
  @Override
  public void setXsitedV(int i, double xsitedV) {
    this.xsitedV[i] = xsitedV;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getXsitedT() {
    return this.xsitedT;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getXsitedTdT() {
    return this.xsitedTdT;
  }

  /** {@inheritDoc} */
  @Override
  public void setXsitedT(int i, double xsitedT) {
    this.xsitedT[i] = xsitedT;
  }

  /** {@inheritDoc} */
  @Override
  public void setXsitedTdT(int i, double xsitedTdT) {
    this.xsitedTdT[i] = xsitedTdT;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getXsiteOld() {
    return this.xsiteOld;
  }

  /**
   * Setter for property xsite.
   *
   * @param xsiteOld an array of type double
   */
  public void setXsiteOld(double[] xsiteOld) {
    this.xsiteOld = xsiteOld;
  }

  /** {@inheritDoc} */
  @Override
  public void setXsiteOld(int i, double xsiteOld) {
    this.xsiteOld[i] = xsiteOld;
  }

  /**
   * Getter for the field <code>xsitedni</code>.
   *
   * @return the xsitedni
   */
  public double[][] getXsitedni() {
    return xsitedni;
  }

  /**
   * Getter for the field <code>xsitedni</code>.
   *
   * @param xNumb a int
   * @param compNumbi a int
   * @return a double
   */
  public double getXsitedni(int xNumb, int compNumbi) {
    return xsitedni[xNumb][compNumbi];
  }

  /**
   * Setter for the field <code>xsitedni</code>.
   *
   * @param xsitedni the xsitedni to set
   */
  public void setXsitedni(double[][] xsitedni) {
    this.xsitedni = xsitedni;
  }

  /** {@inheritDoc} */
  @Override
  public void setXsitedni(int xnumb, int compnumb, double val) {
    xsitedni[xnumb][compnumb] = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getSurfaceTenisionInfluenceParameter(double temperature) {
    double AA = 0;
    double BB = 0;
    if (componentName.equals("water")) {
      double TR = 1.0 - temperature / getTC();
      AA = -2.2367E-16;
      BB = 2.83732E-16;
      // return aT * 1e-5 * Math.pow(b * 1e-5, 2.0 / 3.0) * (AA * TR + BB);

      double AAW1 = 2.2505E-16;
      double AAW2 = -1.3646E-16;

      return aT * 1e-5 * Math.pow(b * 1e-5, 2.0 / 3.0) * (AAW1 + AAW2 * TR + 0.5113e-16 * TR * TR);
    } else if (componentName.equals("water2")) { // THis is the old method from
      double TR = 1.0 - temperature / getTC();
      AA = -2.2367E-16;
      BB = 2.83732E-16;
      return aT * 1e-5 * Math.pow(b * 1e-5, 2.0 / 3.0) * (AA * TR + BB);
    } else if (componentName.equals("MEG")) {
      return 1.04874809905393E-19;
    } else if (componentName.equals("TEG")) {
      return 7.46824658716429E-19;
    } else {
      return super.getSurfaceTenisionInfluenceParameter(temperature);
    }
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Not supported for this CPA variant: its site-fraction arrays are sized at construction.
   * </p>
   */
  @Override
  public void setAssociationSites(int numberOfSites, String scheme) {
    throw new UnsupportedOperationException(
        getClass().getSimpleName() + " does not support changing the number of association sites; use SRK-CPA");
  }
}
