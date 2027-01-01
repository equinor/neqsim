package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentCPAInterface;
import neqsim.thermo.component.ComponentPCSAFTa;
import neqsim.thermo.mixingrule.CPAMixingRuleHandler;
import neqsim.thermo.mixingrule.CPAMixingRulesInterface;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;

/**
 * PhasePCSAFTa class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhasePCSAFTa extends PhasePCSAFT implements PhaseCPAInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhasePCSAFTa.class);

  public CPAMixingRuleHandler cpaSelect = new CPAMixingRuleHandler();
  public CPAMixingRulesInterface cpamix;
  double hcpatot = 0.0;
  double hcpatotdT = 0.0;
  double hcpatotdTdT = 0.0;
  int cpaon = 1;
  int totalNumberOfAccociationSites = 0;
  double gcpav = 0.0;
  double lngcpa = 0.0;
  double gcpavv = 1.0;
  double gcpavvv = 0.0;
  double gcpa = 0.0;

  int[][][] selfAccociationScheme = null;
  int[][][][] crossAccociationScheme = null;

  /**
   * Constructor for PhasePCSAFTa.
   */
  public PhasePCSAFTa() {
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if a required part of the clone cannot be copied
   */
  @Override
  public PhasePCSAFTa clone() {
    PhasePCSAFTa clonedPhase = null;
    try {
      clonedPhase = (PhasePCSAFTa) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
      throw new IllegalStateException("Unable to complete clone of PhasePCSAFTa", ex);
    }
    // clonedPhase.cpaSelect = (CPAMixing) cpaSelect.clone();

    return clonedPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRule(MixingRuleTypeInterface mr) {
    // NB! Sets EOS mixing rule in parent class PhaseEos
    super.setMixingRule(mr);
    // Clones share the handler, so a clone must not load its parameters into the handler of its source.
    cpaSelect = new CPAMixingRuleHandler();
    // NB! Ignores input mr, uses CPA
    cpamix = cpaSelect.getMixingRule(3, this);
  }

  /** {@inheritDoc} */
  @Override
  void extendMixingRule() {
    super.extendMixingRule();
    cpaSelect = cpaSelect.withAddedComponents(this);
    cpamix = cpaSelect.getMixingRule(3);
  }

  /** {@inheritDoc} */
  @Override
  public void volInit() {
    super.volInit();
    gcpa = getGhsSAFT();
    lngcpa = Math.log(getGhsSAFT());
    gcpav = 1.0 / getGhsSAFT() * getDgHSSAFTdN() * getDnSAFTdV();
    gcpavv = -1.0 / Math.pow(getGhsSAFT(), 2.0) * dgHSSAFTdN * dgHSSAFTdN * getDnSAFTdV() * getDnSAFTdV()
        + 1.0 / getGhsSAFT() * dgHSSAFTdNdN * getDnSAFTdV() * getDnSAFTdV()
        + 1.0 / getGhsSAFT() * getDgHSSAFTdN() * dnSAFTdVdV;
    gcpavvv = 0.0;
    // Component derivatives also call volInit on perturbed clones, including preliminary
    // calls before the parent phase has assigned a physical volume.
    if (getNSAFT() > 0.0 && getNSAFT() < 1.0 && !solveX()) {
      throw new IllegalStateException("PC-SAFT association site fractions did not converge");
    }
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    if (initType == 0 || selfAccociationScheme == null || selfAccociationScheme.length != numberOfComponents) {
      totalNumberOfAccociationSites = 0;
      selfAccociationScheme = new int[numberOfComponents][0][0];
      crossAccociationScheme = new int[numberOfComponents][numberOfComponents][0][0];
      for (int i = 0; i < numberOfComponents; i++) {
        totalNumberOfAccociationSites += getComponent(i).getNumberOfAssociationSites();
        selfAccociationScheme[i] = cpaSelect.setAssociationScheme(i, this);
        for (int j = 0; j < numberOfComponents; j++) {
          crossAccociationScheme[i][j] = cpaSelect.setCrossAssociationScheme(i, j, this);
        }
      }
    }
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, moles, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentPCSAFTa(name, moles, molesInPhase, compNumber);
  }

  /** {@inheritDoc} */
  @Override
  public double getF() {
    return super.getF() + cpaon * FCPA();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdT() {
    return super.dFdT() + cpaon * dFCPAdT();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdV() {
    return super.dFdTdV() + cpaon * dFCPAdTdV();
  }

  /**
   * Computes the cross-derivative of the CPA association Helmholtz energy contribution with respect to temperature and
   * volume using numerical central difference in volume.
   *
   * @return the CPA contribution to d2F/dTdV
   */
  public double dFCPAdTdV() {
    double totalV = getTotalVolume();
    double h = totalV * 1.0e-6;
    if (h < 1.0e-10) {
      h = 1.0e-10;
    }
    // Perturb volume up
    PhasePCSAFTa plus = this.clone();
    double molarVolPlus = (totalV + h) / numberOfMolesInPhase;
    plus.setConstantPhaseVolume(false);
    plus.setMolarVolume(molarVolPlus);
    plus.volInit();
    plus.hcpatotdT = plus.calc_hCPAdT();
    double dFdTplus = plus.dFCPAdT();

    // Perturb volume down
    PhasePCSAFTa minus = this.clone();
    double molarVolMinus = (totalV - h) / numberOfMolesInPhase;
    minus.setConstantPhaseVolume(false);
    minus.setMolarVolume(molarVolMinus);
    minus.volInit();
    minus.hcpatotdT = minus.calc_hCPAdT();
    double dFdTminus = minus.dFCPAdT();

    return (dFdTplus - dFdTminus) / (2.0 * h);
  }

  /** {@inheritDoc} */
  @Override
  public double dFdV() {
    double dv2 = dFCPAdV();
    // System.out.println("dv " + dv + " dvcpa " + dv2);
    return super.dFdV() + cpaon * dv2;
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdV() {
    return super.dFdVdV() + cpaon * dFCPAdVdV();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdVdVdV() {
    return super.dFdVdVdV() + cpaon * dFCPAdVdVdV();
  }

  /** {@inheritDoc} */
  @Override
  public double dFdTdT() {
    return super.dFdTdT() + cpaon * dFCPAdTdT();
  }

  /**
   * FCPA.
   *
   * @return a double
   */
  public double FCPA() {
    double tot = 0.0;
    double ans = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      tot = 0.0;
      for (int j = 0; j < getComponent(i).getNumberOfAssociationSites(); j++) {
        double xai = ((ComponentPCSAFTa) getComponent(i)).getXsite()[j];
        tot += (Math.log(xai) - 1.0 / 2.0 * xai + 1.0 / 2.0);
      }
      ans += getComponent(i).getNumberOfMolesInPhase() * tot;
    }
    return ans;
  }

  /**
   * dFCPAdV.
   *
   * @return a double
   */
  public double dFCPAdV() {
    return 1.0 / (2.0 * getTotalVolume()) * (1.0 - getTotalVolume() * gcpav * 1.0E-5) * hcpatot;
  }

  /**
   * dFCPAdVdV.
   *
   * @return a double
   */
  public double dFCPAdVdV() {
    return -1.0 / getTotalVolume() * dFCPAdV()
        + hcpatot / (2.0 * getTotalVolume()) * (-gcpav * 1.0E-5 - getTotalVolume() * gcpavv * 1.0E-10);
  }

  /**
   * dFCPAdVdVdV.
   *
   * @return a double
   */
  public double dFCPAdVdVdV() {
    return -1.0 / getTotalVolume() * dFCPAdVdV() + 1.0 / Math.pow(getTotalVolume(), 2.0) * dFCPAdV()
        - hcpatot / (2.0 * Math.pow(getTotalVolume(), 2.0)) * (-gcpav * 1.0E-5 - getTotalVolume() * gcpavv * 1.0E-10)
        + hcpatot / (2.0 * getTotalVolume())
            * (-gcpavv * 1.0E-10 - getTotalVolume() * gcpavvv * 1.0E-10 - gcpavv * 1.0E-10);
  }

  /**
   * dFCPAdT.
   *
   * @return a double
   */
  public double dFCPAdT() {
    return -1.0 / 2.0 * hcpatotdT;
  }

  /**
   * dFCPAdTdT.
   *
   * @return a double
   */
  public double dFCPAdTdT() {
    return -1.0 / 2.0 * hcpatotdTdT;
  }

  /**
   * calc_hCPA.
   *
   * @return a double
   */
  @Override
  public double calc_hCPA() {
    double htot = 0.0;
    double tot = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      htot = 0.0;
      for (int j = 0; j < getComponent(i).getNumberOfAssociationSites(); j++) {
        htot += (1.0 - ((ComponentPCSAFTa) getComponent(i)).getXsite()[j]);
      }
      tot += getComponent(i).getNumberOfMolesInPhase() * htot;
    }
    // System.out.println("tot " +tot );
    return tot;
  }

  /**
   * calc_hCPAdT.
   *
   * @return a double
   */
  public double calc_hCPAdT() {
    double htot = 0.0;
    double tot = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      for (int k = 0; k < numberOfComponents; k++) {
        htot = 0.0;
        for (int j = 0; j < getComponent(i).getNumberOfAssociationSites(); j++) {
          for (int l = 0; l < getComponent(k).getNumberOfAssociationSites(); l++) {
            htot += ((ComponentPCSAFTa) getComponent(i)).getXsite()[j]
                * ((ComponentPCSAFTa) getComponent(k)).getXsite()[l]
                * cpamix.calcDeltadT(j, l, i, k, this, temperature, pressure, numberOfComponents);
          }
        }

        tot += getComponent(i).getNumberOfMolesInPhase() * getComponent(k).getNumberOfMolesInPhase() * htot;
      }
    }
    // System.out.println("tot " +tot );
    return tot / getTotalVolume();
  }

  /**
   * calc_hCPAdTdT.
   *
   * @return a double
   */
  public double calc_hCPAdTdT() {
    double htot = 0.0;
    double tot = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      for (int k = 0; k < numberOfComponents; k++) {
        htot = 0.0;
        for (int j = 0; j < getComponent(i).getNumberOfAssociationSites(); j++) {
          for (int l = 0; l < getComponent(k).getNumberOfAssociationSites(); l++) {
            htot += ((ComponentPCSAFTa) getComponent(i)).getXsite()[j]
                * ((ComponentPCSAFTa) getComponent(k)).getXsite()[l]
                * cpamix.calcDeltadTdT(j, l, i, k, this, temperature, pressure, numberOfComponents);
          }
        }

        tot += getComponent(i).getNumberOfMolesInPhase() * getComponent(k).getNumberOfMolesInPhase() * htot;
      }
    }
    // System.out.println("tot " +tot );
    return tot / getTotalVolume();
  }

  /**
   * Solve mass action simultaneously to preserve equivalent donor and acceptor fractions. Half steps in log space damp
   * oscillations in strongly associating liquids.
   *
   * @return true when all site balances converge
   */
  public boolean solveX() {
    if (totalNumberOfAccociationSites == 0) {
      hcpatot = 0.0;
      return true;
    }
    double[] next = new double[totalNumberOfAccociationSites];
    for (int iter = 0; iter < 100; iter++) {
      double err = 0.0;
      int index = 0;
      for (int i = 0; i < numberOfComponents; i++) {
        for (int j = 0; j < getComponent(i).getNumberOfAssociationSites(); j++) {
          double old = ((ComponentPCSAFTa) getComponent(i)).getXsite()[j];
          double target = cpamix.calcXi(selfAccociationScheme, crossAccociationScheme, j, i, this, temperature,
              pressure, numberOfComponents);
          if (!(target > 0.0 && target <= 1.0)) {
            return false;
          }
          next[index++] = Math.sqrt(old * target);
          err = Math.max(err, Math.abs(old / target - 1.0));
        }
      }
      if (err < 1e-12) {
        hcpatot = calc_hCPA();
        return true;
      }
      index = 0;
      for (int i = 0; i < numberOfComponents; i++) {
        for (int j = 0; j < getComponent(i).getNumberOfAssociationSites(); j++) {
          ((ComponentCPAInterface) getComponent(i)).setXsite(j, next[index++]);
        }
      }
    }
    return false;
  }

  /** {@inheritDoc} */
  @Override
  public double getHcpatot() {
    return hcpatot;
  }

  /**
   * Setter for property hcpatot.
   *
   * @param hcpatot New value of property hcpatot.
   */
  public void setHcpatot(double hcpatot) {
    this.hcpatot = hcpatot;
  }

  /** {@inheritDoc} */
  @Override
  public double getGcpa() {
    return gcpa;
  }

  /**
   * calc_lngni.
   *
   * @param comp a int
   * @return a double
   */
  public double calc_lngni(int comp) {
    return 0;
  }

  /** {@inheritDoc} */
  @Override
  public double molarVolume(double pressure, double temperature, double A, double B, PhaseType pt)
      throws neqsim.util.exception.IsNaNException, neqsim.util.exception.TooManyIterationsException {
    if (totalNumberOfAccociationSites == 0) {
      return super.molarVolume(pressure, temperature, A, B, pt);
    }
    // Strong association can remove the gas root. Search from the requested side and
    // bracket in packing fraction rather than stepping through negative volumes.
    double packedVolume = Math.PI / 6.0 * avagadroNumber * calcdSAFT() * 1e5;
    double lower = 0.0;
    double upper = 0.95;
    boolean gas = pt == PhaseType.GAS;
    double eta = gas ? Math.min(0.1, packedVolume * pressure / (R * temperature)) : 0.6;
    boolean bracketed = false;
    int maxIterations = 500;
    for (int iter = 0; iter < maxIterations; iter++) {
      setMolarVolume(packedVolume / eta);
      volInit();
      double residual = calcPressure() - pressure;
      if (!Double.isFinite(residual)) {
        throw new neqsim.util.exception.IsNaNException(this, "molarVolume", "Pressure residual");
      }
      if (Math.abs(residual) < 1e-10 * Math.max(1.0, pressure)) {
        Z = pressure * getMolarVolume() / (R * temperature);
        return getMolarVolume();
      }
      if (residual > 0.0) {
        upper = eta;
        bracketed |= gas;
      } else {
        lower = eta;
        bracketed |= !gas;
      }
      if (bracketed) {
        eta = (lower + upper) / 2.0;
      } else {
        eta = gas ? Math.min(upper, eta * 1.1) : eta / 1.1;
      }
    }
    throw new neqsim.util.exception.TooManyIterationsException(this, "molarVolume", maxIterations);
  }

  /** {@inheritDoc} */
  @Override
  public double getGcpav() {
    return gcpav;
  }

  /** {@inheritDoc} */
  @Override
  public CPAMixingRulesInterface getCpaMixingRule() {
    return cpamix;
  }

  /** {@inheritDoc} */
  @Override
  public int getCrossAssosiationScheme(int comp1, int comp2, int site1, int site2) {
    if (comp1 == comp2) {
      return selfAccociationScheme[comp1][site1][site2];
    }
    return crossAccociationScheme[comp1][comp2][site1][site2];
  }

  /** {@inheritDoc} */
  @Override
  public int getTotalNumberOfAccociationSites() {
    return totalNumberOfAccociationSites;
  }

  /** {@inheritDoc} */
  @Override
  public void setTotalNumberOfAccociationSites(int totalNumberOfAccociationSites) {
    this.totalNumberOfAccociationSites = totalNumberOfAccociationSites;
  }
}
