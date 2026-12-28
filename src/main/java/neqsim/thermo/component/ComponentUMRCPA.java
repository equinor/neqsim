package neqsim.thermo.component;

import java.io.IOException;
import java.io.ObjectInputStream;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseUMRCPA;

/**
 * ComponentSrkCPA class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentUMRCPA extends ComponentPR implements ComponentCPAInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  int cpaon = 1;
  double[] xsite = new double[0];
  /** Association-site fraction derivatives with respect to component mole numbers. */
  private double[][] xsitedni = new double[0][0];
  double[] xsiteOld = new double[0];
  double[] xsitedV = new double[0];
  double[] xsitedVdV = new double[0];
  double[] xsitedVdVdV = new double[0];
  double[] xsitedTdV = new double[0];
  double[] xsitedT = new double[0];
  double[] xsitedTdT = new double[0];

  /**
   * Constructor for ComponentSrkCPA.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public ComponentUMRCPA(String name, double moles, double molesInPhase, int compIndex) {
    super(name, moles, molesInPhase, compIndex);
    xsite = new double[numberOfAssociationSites];
    xsitedni = new double[numberOfAssociationSites][compIndex + 1];
    xsitedV = new double[numberOfAssociationSites];
    xsitedVdV = new double[numberOfAssociationSites];
    xsitedVdVdV = new double[numberOfAssociationSites];
    xsitedTdV = new double[numberOfAssociationSites];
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
      // if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
      // a = aCPA;
      // b = bCPA;
      // }
      setAttractiveTerm(0);
    }
    // double[] surfTensInfluenceParamtemp = {-0.0286407191587279700,
    // -1.85760887578596, 0.520588, -0.1386439759, 1.1216308727071944};
    // this.surfTensInfluenceParam = surfTensInfluenceParamtemp;
  }

  /**
   * Constructor for ComponentSrkCPA.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public ComponentUMRCPA(int number, double TC, double PC, double M, double a, double moles) {
    super(number, TC, PC, M, a, moles);
    xsite = new double[numberOfAssociationSites];
    xsitedni = new double[numberOfAssociationSites][1];
    xsitedV = new double[numberOfAssociationSites];
    xsitedVdV = new double[numberOfAssociationSites];
    xsitedVdVdV = new double[numberOfAssociationSites];
    xsitedTdV = new double[numberOfAssociationSites];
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
      // if (Math.abs(aCPA) > 1e-6 && cpaon == 1) {
      // a = aCPA;
      // b = bCPA;
      // }
      setAttractiveTerm(0);
    }
    // double[] surfTensInfluenceParamtemp = {-0.0286407191587279700,
    // -1.85760887578596, 0.520588, -0.1386439759, 1.1216308727071944};
    // this.surfTensInfluenceParam = surfTensInfluenceParamtemp;
  }

  /** {@inheritDoc} */
  @Override
  public void createComponent(String name, double moles, double molesInPhase, int compIndex) {
    super.createComponent(name, moles, molesInPhase, compIndex);
    // Use the CPA-regressed energy parameter and co-volume for associating compounds so the
    // physical PR term is consistent with the association term. Pure-component critical
    // properties, association energy/volume, scheme and the aCPA_PR/bCPA_PR/mCPA_PR parameters
    // are read from the component database (see Component.createComponent).
    if (hasCpaPhysicalParameters()) {
      a = aCPA;
      b = bCPA;
    }
  }

  /**
   * Association-site metadata alone does not imply fitted CPA physical parameters.
   *
   * @return true when both fitted energy and co-volume parameters are available
   */
  private boolean hasCpaPhysicalParameters() {
    return cpaon == 1 && Double.isFinite(aCPA) && aCPA > 0.0 && Double.isFinite(bCPA) && bCPA > 0.0;
  }

  /**
   * Selects dedicated UMR-CPA alpha and translation parameters when sharing the association implementation.
   *
   * @return true for UMR-CPA, false for generic PR-CPA
   */
  protected boolean useUmrParameters() {
    return true;
  }

  /**
   * Initializes site-response buffers absent from older UMR-CPA serialized components.
   *
   * @param input serialized component data
   * @throws IOException if the component cannot be read
   * @throws ClassNotFoundException if a serialized field type cannot be resolved
   */
  private void readObject(ObjectInputStream input) throws IOException, ClassNotFoundException {
    input.defaultReadObject();
    if (xsitedVdV == null) {
      xsitedVdV = new double[xsite.length];
    }
    if (xsitedVdVdV == null) {
      xsitedVdVdV = new double[xsite.length];
    }
    if (xsitedTdV == null) {
      xsitedTdV = new double[xsite.length];
    }
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public ComponentUMRCPA clone() {
    ComponentUMRCPA clonedComponent = null;
    try {
      clonedComponent = (ComponentUMRCPA) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of ComponentUMRCPA", ex);
    }

    clonedComponent.xsite = xsite.clone();
    System.arraycopy(this.xsite, 0, clonedComponent.xsite, 0, xsite.length);
    clonedComponent.xsiteOld = xsiteOld.clone();
    System.arraycopy(this.xsiteOld, 0, clonedComponent.xsiteOld, 0, xsiteOld.length);
    clonedComponent.xsitedV = xsitedV.clone();
    clonedComponent.xsitedVdV = xsitedVdV.clone();
    clonedComponent.xsitedVdVdV = xsitedVdVdV.clone();
    clonedComponent.xsitedTdV = xsitedTdV.clone();
    System.arraycopy(this.xsitedV, 0, clonedComponent.xsitedV, 0, xsitedV.length);
    clonedComponent.xsitedT = xsitedT.clone();
    System.arraycopy(this.xsitedT, 0, clonedComponent.xsitedT, 0, xsitedT.length);
    clonedComponent.xsitedTdT = xsitedTdT.clone();
    System.arraycopy(this.xsitedTdT, 0, clonedComponent.xsitedTdT, 0, xsitedTdT.length);
    clonedComponent.xsitedni = xsitedni.clone();
    for (int site = 0; site < xsitedni.length; site++) {
      clonedComponent.xsitedni[site] = xsitedni[site].clone();
    }
    return clonedComponent;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrection() {
    if (!useUmrParameters()) {
      return hasCpaPhysicalParameters() ? 0.0 : super.getVolumeCorrection();
    }
    // The Peneloux volume translation for the PR-based UMR-CPA model uses a Rackett Z that is
    // regressed specifically for this model (UMRCPA_racketZ / UMRCPA_volcorr_T columns), because
    // the PR Peneloux shift constants differ from the SRK ones used by SRK-CPA. When no dedicated
    // UMR-CPA value is available the model falls back to the SRK-CPA racketZCPA so that existing
    // behaviour is preserved until the UMR-CPA values are regressed (Tasios et al. 2025).
    double racketZused;
    double volumeCorrectionTused;
    if (Math.abs(umrCpaRacketZ) > 1.0e-10) {
      racketZused = umrCpaRacketZ;
      volumeCorrectionTused = umrCpaVolumeCorrectionT;
    } else {
      racketZused = getRacketZCPA();
      volumeCorrectionTused = getVolumeCorrectionT_CPA();
    }
    if ((racketZused < 1.0e-10) && cpaon == 1 && numberOfAssociationSites != 0) {
      // Associating components (water, alcohols, glycols) without a regressed UMR-CPA / SRK-CPA
      // Rackett Z keep zero translation until their value is regressed. Non-associating components
      // (hydrocarbons, N2, CO2) fall through to the inherited PR Peneloux shift so that they are
      // volume-corrected exactly like the standard PR EOS (Z_RA from the acentric-factor
      // correlation when no tabulated Rackett Z exists).
      return 0.0;
    } else {
      setVolumeCorrectionT(volumeCorrectionTused);
      setRacketZ(racketZused);
      return super.getVolumeCorrection();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setAttractiveTerm(int i) {
    if (!useUmrParameters()) {
      super.setAttractiveTerm(i);
      if (hasCpaPhysicalParameters()) {
        getAttractiveTerm().setm(mCPA);
      }
      return;
    }
    double[] umrcpaMc = getMatiascopemanParamsUMRCPA();
    boolean hasUmrcpaMc = false;
    if (umrcpaMc != null) {
      for (int k = 0; k < umrcpaMc.length; k++) {
        if (Math.abs(umrcpaMc[k]) > 1e-20) {
          hasUmrcpaMc = true;
          break;
        }
      }
    }
    if (hasCpaPhysicalParameters()) {
      // Associating compounds (water, glycols, ...). When a dedicated UMR-CPA Mathias-Copeman
      // alpha is available (UMRCPA_MC columns, see Tasios et al., Fluid Phase Equilibria 2025),
      // install the five-parameter Mathias-Copeman term (term 22) so the energy parameter uses
      // the regressed UMR-CPA alpha. Otherwise fall back to the standard PR alpha with the
      // CPA-regressed m parameter.
      if (hasUmrcpaMc) {
        super.setAttractiveTerm(22);
      } else {
        super.setAttractiveTerm(1);
        getAttractiveTerm().setm(mCPA);
      }
    } else {
      // Non-associating compounds use the five-parameter Mathias-Copeman alpha of the UMR-CPA
      // model (Tasios et al., Fluid Phase Equilibria 2025) when the dedicated UMRCPA_MC
      // coefficients are available. When no UMR-CPA fit exists for the component, the model
      // reduces to the UMR-PRU-new alpha (term 19), which is the identical Mathias-Copeman
      // functional form seeded with the UMR-PRU coefficients (MCPR1..MCPR3). Both terms (19 and
      // 22) are accepted by the GE reference phase (PhaseGEUnifacUMRPRU), which rebuilds the
      // attractive term from the term number, so consistency between the main and reference
      // phases is preserved in either case.
      if (hasUmrcpaMc) {
        // Install the five-parameter Mathias-Copeman UMR-CPA term (term 22).
        super.setAttractiveTerm(22);
      } else {
        // No dedicated UMR-CPA fit: reduce to UMR-PRU-new (term 19) for this non-associating
        // component instead of the generic requested attractive term.
        super.setAttractiveTerm(19);
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void seta(double a) {
    aCPA = a;
  }

  /** {@inheritDoc} */
  @Override
  public void setb(double a) {
    bCPA = a;
  }

  /** {@inheritDoc} */
  @Override
  public double calca() {
    if (hasCpaPhysicalParameters()) {
      return aCPA;
    }
    return super.calca();
  }

  /** {@inheritDoc} */
  @Override
  public double calcb() {
    if (hasCpaPhysicalParameters()) {
      return bCPA;
    }
    return super.calcb();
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
          + dFCPAdNdT(phase, numberOfComponents, temperature, pressure);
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
          + dFCPAdNdV(phase, numberOfComponents, temperature, pressure);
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
          + dFCPAdNdN(j, phase, numberOfComponents, temperature, pressure);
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
      tot2 += calc_lngi(phase) * (1.0 - ((ComponentUMRCPA) phase.getComponent(j)).getXsite()[i]);
    }
    double tot1 = 1.0 / 2.0 * tot2;

    double tot4 = 0.0;
    tot4 = 0.5 * ((PhaseCPAInterface) phase).getHcpatot() * calc_lngij(j, phase);
    double tot10 = 0.0;
    for (int kk = 0; kk < phase.getNumberOfComponents(); kk++) {
      for (int k = 0; k < phase.getComponent(kk).getNumberOfAssociationSites(); k++) {
        tot10 += -phase.getComponent(kk).getNumberOfMolesInPhase()
            * ((ComponentUMRCPA) phase.getComponent(kk)).getXsitedni(k, j);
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

    double[] tempar = ((PhaseUMRCPA) phase).getdFdNtemp();
    // double temp = calc_lngi(phase);
    // double temp2 = calc_lngidV(phase);
    /*
     * double tot1 = 0.0, tot2 = 0.0, tot3 = 0.0, tot4 = 0.0, temp, temp2; for (int k = 0; k <
     * phase.getNumberOfComponents(); k++) { tot2 = 0.0; tot3 = 0.0; temp = calc_lngi(phase); temp2 =
     * calc_lngidV(phase); for (int i = 0; i < phase.getComponent(k).getNumberOfAssociationSites(); i++) { tot2 -= temp
     * * ((ComponentSrkCPA) phase.getComponent(k)).getXsitedV()[i]; tot3 += (1.0 - ((ComponentSrkCPA)
     * phase.getComponent(k)).getXsite()[i]) * temp2; } tot1 += 1.0 / 2.0 * tot2 *
     * phase.getComponent(k).getNumberOfMolesInPhase(); tot4 += 0.5 * phase.getComponent(k).getNumberOfMolesInPhase() *
     * tot3; }
     */
    // System.out.println("dFCPAdndV " + (xi - tot1 - tot4));
    return xi + tempar[0] * calc_lngi(phase) + tempar[1] * calc_lngidV(phase); // - tot1 - tot4;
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
        tot2 -= ((ComponentUMRCPA) phase.getComponent(k)).getXsitedT()[i];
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
    double denom = temp1 * temp2;
    // B changes with the moles of j both through Bi and through the density dependence of g.
    double dBdnj = ((ComponentEosInterface) phase.getComponent(j)).getBi();
    double tempj = dBdnj * (temp3 * (temp1 + temp2) - denom) / (denom * denom);
    return 2.0 * (getBij(j) * temp3 / denom + getBi() * tempj);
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
   * Returns the second volume derivatives of the association-site fractions.
   *
   * @return site-fraction second volume derivatives
   */
  public double[] getXsitedVdV() {
    return this.xsitedVdV;
  }

  /**
   * Sets one second volume derivative of an association-site fraction.
   *
   * @param i association-site index
   * @param xsitedVdV second volume derivative
   */
  public void setXsitedVdV(int i, double xsitedVdV) {
    this.xsitedVdV[i] = xsitedVdV;
  }

  /**
   * Returns the third volume derivatives of the association-site fractions.
   *
   * @return site-fraction third volume derivatives
   */
  public double[] getXsitedVdVdV() {
    return this.xsitedVdVdV;
  }

  /**
   * Sets one third volume derivative of an association-site fraction.
   *
   * @param i association-site index
   * @param xsitedVdVdV third volume derivative
   */
  public void setXsitedVdVdV(int i, double xsitedVdVdV) {
    this.xsitedVdVdV[i] = xsitedVdVdV;
  }

  /**
   * Returns the mixed temperature-volume derivatives of the association-site fractions.
   *
   * @return site-fraction mixed temperature-volume derivatives
   */
  public double[] getXsitedTdV() {
    return this.xsitedTdV;
  }

  /**
   * Sets one mixed temperature-volume derivative of an association-site fraction.
   *
   * @param i association-site index
   * @param xsitedTdV mixed temperature-volume derivative
   */
  public void setXsitedTdV(int i, double xsitedTdV) {
    this.xsitedTdV[i] = xsitedTdV;
  }

  /**
   * Ensure that the xsitedni array has capacity for the specified number of components.
   *
   * @param numComp desired number of components
   */
  public void resizeXsitedni(int numComp) {
    if (numberOfAssociationSites == 0) {
      xsitedni = new double[0][0];
      return;
    }
    if (xsitedni.length != numberOfAssociationSites || (xsitedni.length > 0 && xsitedni[0].length != numComp)) {
      double[][] newArr = new double[numberOfAssociationSites][numComp];
      for (int i = 0; i < Math.min(xsitedni.length, numberOfAssociationSites); i++) {
        System.arraycopy(xsitedni[i], 0, newArr[i], 0, Math.min(xsitedni[i].length, numComp));
      }
      xsitedni = newArr;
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
