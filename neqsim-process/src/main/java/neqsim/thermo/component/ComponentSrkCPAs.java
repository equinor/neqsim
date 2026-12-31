package neqsim.thermo.component;

import neqsim.thermo.phase.PhaseInterface;

/**
 * ComponentSrkCPAs class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class ComponentSrkCPAs extends ComponentSrkCPA {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Constructor for ComponentSrkCPAs.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public ComponentSrkCPAs(String name, double moles, double molesInPhase, int compIndex, PhaseInterface phase) {
    super(name, moles, molesInPhase, compIndex, phase);
    if (getClass() == ComponentSrkCPAs.class && "ammonia".equals(name) && hasLegacyMethanolParameters()) {
      // Aasen et al., Fluid Phase Equilibria 584 (2024) 114125, doi:10.1016/j.fluid.2024.114125.
      // Simplified radial distribution and two sites (2B). With internal volume in 1e-5 m3/mol
      // and pressure in bar, multiply both SI a0 and b by 1e5. Keep epsilon in J/mol.
      aCPA = 21956.0;
      bCPA = 2.0137;
      mCPA = 1.0899;
      associationEnergy = 5823.0;
      associationVolume = 0.71921;
      a = aCPA;
      b = bCPA;
      getAttractiveTerm().setm(mCPA);
    }
  }

  /**
   * The stock ammonia row duplicates the methanol fit. Match the whole set so an independently fitted database row is
   * preserved. The shared association energy also serves other EOS families.
   *
   * @return true for the original methanol parameters and site scheme
   */
  private boolean hasLegacyMethanolParameters() {
    return numberOfAssociationSites == 2 && "2B".equals(getAssociationScheme()) && Double.compare(aCPA, 40531.0) == 0
        && Double.compare(bCPA, 3.0978) == 0 && Double.compare(mCPA, 0.43102) == 0
        && Double.compare(associationEnergy, 24591.0) == 0 && Double.compare(associationVolume, 0.0161) == 0;
  }

  /**
   * Constructor for ComponentSrkCPAs.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public ComponentSrkCPAs(int number, double TC, double PC, double M, double a, double moles, PhaseInterface phase) {
    super(number, TC, PC, M, a, moles, phase);
  }

  /** {@inheritDoc} */
  @Override
  public ComponentSrkCPAs clone() {
    ComponentSrkCPAs clonedComponent = null;
    try {
      clonedComponent = (ComponentSrkCPAs) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }

    return clonedComponent;
  }
  /*
   * public double calc_lngi2(PhaseInterface phase) { return 0.475 / (1.0 - 0.475 * phase.getB() /
   * phase.getTotalVolume()) * getBi() / phase.getTotalVolume(); }
   */

  /** {@inheritDoc} */
  @Override
  public double calc_lngi(PhaseInterface phase) {
    return 0.475 * getBi() / (phase.getTotalVolume() - 0.475 * phase.getB());
  }
  /*
   * public double calc_lngi(PhaseInterface phase) { double nbet = phase.getB() / 4.0 / phase.getVolume(); double dlngdb
   * = 1.9 / (1.0 - 1.9 * nbet); double nbeti = nbet / phase.getB() * getBi(); return dlngdb * nbeti; }
   */

  /** {@inheritDoc} */
  @Override
  public double calc_lngidV(PhaseInterface phase) {
    double temp = phase.getTotalVolume() - 0.475 * phase.getB();
    return -0.475 * getBi() / (temp * temp);
  }

  /** {@inheritDoc} */
  @Override
  public double calc_lngij(int j, PhaseInterface phase) {
    double V = phase.getTotalVolume();
    double B = phase.getB();
    double temp = V - 0.475 * B;
    double temp2 = temp * temp;
    // System.out.println("B " + phase.getB() + " Bi " + getBi() + " bij " +
    // getBij(j));
    // return 0.475 * getBij(j) * 0 / (phase.getTotalVolume() - 0.475 * phase.getB())
    // - 0.475 * getBi() * 1.0 / (temp * temp)
    // * (-0.475 * ((ComponentEosInterface) phase.getComponent(j)).getBi())
    // akis
    return (0.475 * getBij(j) * temp
        + 0.475 * ((ComponentEosInterface) phase.getComponent(j)).getBi() * 0.475 * getBi()) / temp2;
  }
}
