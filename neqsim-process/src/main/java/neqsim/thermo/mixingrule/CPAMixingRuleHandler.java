/*
 * CPAMixingRuleHandler.java
 *
 * Created on 4. juni 2000, 12:38
 */

package neqsim.thermo.mixingrule;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.component.ComponentCPAInterface;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.component.ComponentSrkCPA;
import neqsim.thermo.component.ComponentUMRCPA;
import neqsim.thermo.phase.PhaseCPAInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.util.database.NeqSimDataBase;

/**
 * CPAMixingRules class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class CPAMixingRuleHandler extends MixingRuleHandler {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(CPAMixingRuleHandler.class);

  /** Association combining-rule type for each component pair. */
  int[][] assosSchemeType = null; // 0- ER - 1 - CR1
  /** Cross-association volume parameters for component pairs. */
  double[][] cpaBetaCross = null;
  /** Cross-association energy parameters for component pairs. */
  double[][] cpaEpsCross = null;
  /** Site selector signs for the 4C association scheme. */
  final int[] charge4C = {1, 1, -1, -1};
  /** Site selector signs for the 1A association scheme. */
  final int[] charge1A = {-1};
  /** Site selector signs for the 2A association scheme. */
  final int[] charge2A = {-1, -1};
  /** Site selector signs for the 2B association scheme. */
  final int[] charge2B = {1, -1};
  // P/N are association-site selector signs, not electrical charges.
  /** Site selector signs for the 4P association scheme. */
  final int[] charge4P = {1, 1, 1, 1};
  /** Site selector signs for the 4N association scheme. */
  final int[] charge4N = {-1, -1, -1, -1};

  /**
   * Constructor for CPAMixingRules.
   */
  public CPAMixingRuleHandler() {
    this.mixingRuleName = "CPA_Radoch";
  }

  /**
   * getMixingRule.
   *
   * @param mr a int
   * @return a {@link neqsim.thermo.mixingrule.CPAMixingRulesInterface} object
   */
  public CPAMixingRulesInterface getMixingRule(MixingRuleTypeInterface mr) {
    if (!CPAMixingRuleType.class.isInstance(mr)) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "setMixingRule", "mr"));
    }
    CPAMixingRuleType cmr = (CPAMixingRuleType) mr;
    switch (cmr) {
    case CPA_RADOCH:
      mixingRuleName = "CPA_Radoch";
      return new CPA_Radoch();
    case PCSAFTA_RADOCH:
      mixingRuleName = "PCSAFTa_Radoch";
      return new PCSAFTa_Radoch();
    default:
      return new CPA_Radoch();
    }
  }

  /**
   * getMixingRule.
   *
   * @param mr a int
   * @return a {@link neqsim.thermo.mixingrule.CPAMixingRulesInterface} object
   */
  public CPAMixingRulesInterface getMixingRule(int mr) {
    if (mr == 1) {
      mixingRuleName = "CPA_Radoch";
      return new CPA_Radoch();
    } else if (mr == 3) {
      mixingRuleName = "PCSAFTa_Radoch";
      return new PCSAFTa_Radoch();
    }
    throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "getMixingRule", "mr"));
  }

  /**
   * Sets explicit cross-association energy and volume between two components. Non-zero values switch the pair to the
   * explicit-parameter branch (scheme type 1); zero for both restores the default Elliott combining rule sqrt(Delta_ii
   * * Delta_jj). The arrays are rebuilt each time the mixing rule is set, so call this after {@code setMixingRule}.
   *
   * @param compnumb1 first component index
   * @param compnumb2 second component index
   * @param energy cross-association energy in J/mol (0 restores the combining rule)
   * @param volume cross-association volume, dimensionless (0 restores the combining rule)
   * @throws IllegalStateException if the CPA mixing rule has not been set
   */
  public void setCrossAssociationParameters(int compnumb1, int compnumb2, double energy, double volume) {
    if (cpaEpsCross == null || cpaBetaCross == null) {
      throw new IllegalStateException("Set the CPA mixing rule before setting cross-association parameters");
    }
    cpaEpsCross[compnumb1][compnumb2] = energy;
    cpaEpsCross[compnumb2][compnumb1] = energy;
    cpaBetaCross[compnumb1][compnumb2] = volume;
    cpaBetaCross[compnumb2][compnumb1] = volume;
    // Scheme type 0 uses the Elliott rule sqrt(Delta_ii * Delta_jj), which ignores explicit cross parameters and is
    // zero when one component does not self-associate. Type 1 uses the explicit (or CR-1) cross parameters.
    int type = (Math.abs(energy) > 1e-10 || Math.abs(volume) > 1e-10) ? 1 : 0;
    assosSchemeType[compnumb1][compnumb2] = type;
    assosSchemeType[compnumb2][compnumb1] = type;
  }

  /**
   * getMixingRule.
   *
   * @param mr a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a {@link neqsim.thermo.mixingrule.CPAMixingRulesInterface} object
   */
  public CPAMixingRulesInterface getMixingRule(int mr, PhaseInterface phase) {
    loadCrossAssociationParameters(phase, 0, NeqSimDataBase.createTemporaryTables());
    return getMixingRule(mr);
  }

  /**
   * Copy the cross-association data for a phase that has new components at the end of its component list. Only the
   * pairs with a new component are read from the database. The other pairs keep their values, including values from
   * {@link #setCrossAssociationParameters(int, int, double, double)}. A separate handler prevents a working clone from
   * modifying the data of the fluid that it was cloned from.
   *
   * @param phase phase with the configured components first, in unchanged order, and the new components after them
   * @return independent handler for all components of the phase
   */
  public CPAMixingRuleHandler withAddedComponents(PhaseInterface phase) {
    CPAMixingRuleHandler result = new CPAMixingRuleHandler();
    int configuredCount = assosSchemeType == null ? 0 : assosSchemeType.length;
    // Temporary tables hold only the components that existed when they were created, so they lack the new pairs.
    result.loadCrossAssociationParameters(phase, configuredCount, false);
    int size = phase.getNumberOfComponents();
    result.assosSchemeType = EosMixingRuleHandler.keepConfiguredPairs(assosSchemeType, result.assosSchemeType, size,
        int[]::new);
    result.cpaBetaCross = EosMixingRuleHandler.keepConfiguredPairs(cpaBetaCross, result.cpaBetaCross, size,
        double[]::new);
    result.cpaEpsCross = EosMixingRuleHandler.keepConfiguredPairs(cpaEpsCross, result.cpaEpsCross, size, double[]::new);
    return result;
  }

  /**
   * Tells whether a component can associate. An initialized phase sets the number of active sites to zero for a
   * component with no moles, but its parameters are needed when it gets an amount later.
   *
   * @param component component to check
   * @return true if the component has active sites or sites in its original parameter set
   */
  private static boolean canAssociate(ComponentInterface component) {
    return component.getNumberOfAssociationSites() != 0 || component.getOrginalNumberOfAssociationSites() != 0;
  }

  /**
   * Allocates the cross-association matrices for all components of a phase and reads the parameters of the pairs that
   * are not configured yet.
   *
   * @param phase phase with the components
   * @param configuredCount number of components at the start of the list whose mutual pairs are skipped; 0 reads all
   * @param useTemporaryTable true to read the temporary interaction table of the fluid, false to read the main table
   */
  private void loadCrossAssociationParameters(PhaseInterface phase, int configuredCount, boolean useTemporaryTable) {
    assosSchemeType = new int[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    cpaBetaCross = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];
    cpaEpsCross = new double[phase.getNumberOfComponents()][phase.getNumberOfComponents()];

    for (int k = 0; k < phase.getNumberOfComponents(); k++) {
      String component_name = phase.getComponent(k).getComponentName();
      java.sql.ResultSet dataSet = null;

      for (int l = Math.max(k, configuredCount); l < phase.getNumberOfComponents(); l++) {
        if (k == l || !canAssociate(phase.getComponent(l)) || !canAssociate(phase.getComponent(k))) {
        } else {
          try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
            // database = new util.database.NeqSimDataBase();
            if (useTemporaryTable) {
              dataSet = database.getResultSet("SELECT * FROM intertemp WHERE (comp1='" + component_name
                  + "' AND comp2='" + phase.getComponent(l).getComponentName() + "') OR (comp1='"
                  + phase.getComponent(l).getComponentName() + "' AND comp2='" + component_name + "')");
            } else {
              dataSet = database.getResultSet("SELECT * FROM inter WHERE (comp1='" + component_name + "' AND comp2='"
                  + phase.getComponent(l).getComponentName() + "') OR (comp1='"
                  + phase.getComponent(l).getComponentName() + "' AND comp2='" + component_name + "')");
            }
            if (dataSet.next()) {
              assosSchemeType[k][l] = Integer.parseInt(dataSet.getString("cpaAssosiationType").trim());
              assosSchemeType[l][k] = assosSchemeType[k][l];

              cpaBetaCross[k][l] = Double.parseDouble(dataSet.getString("cpaBetaCross").trim());
              cpaBetaCross[l][k] = cpaBetaCross[k][l];

              cpaEpsCross[k][l] = Double.parseDouble(dataSet.getString("cpaEpsCross").trim());
              cpaEpsCross[l][k] = cpaEpsCross[k][l];
            }
            // System.out.println("ass scheme " + assosSchemeType[l][k]);
            // System.out.println("cpaEpsCross[k][l] " + cpaEpsCross[k][l]);
          } catch (Exception ex) {
            logger.error(ex.getMessage(), ex);
          }
        }
      }
    }
  }

  /**
   * resetMixingRule.
   *
   * @param i a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a {@link neqsim.thermo.mixingrule.CPAMixingRulesInterface} object
   */
  public MixingRulesInterface resetMixingRule(int i, PhaseInterface phase) {
    return getMixingRule(i);
  }

  /** {@inheritDoc} */
  @Override
  public CPAMixingRuleHandler clone() {
    CPAMixingRuleHandler clonedSystem = null;
    try {
      clonedSystem = (CPAMixingRuleHandler) super.clone();
    } catch (Exception ex) {
      logger.error("Cloning failed.", ex);
    }

    return clonedSystem;
  }

  /** Base implementation of CPA association mixing-rule operations. */
  public abstract class CPA_Radoch_base implements CPAMixingRulesInterface {
    /**
     * Creates the base CPA association mixing rule using Radoch combining rules.
     */
    public CPA_Radoch_base() {
    }

    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** Default association energy used to initialize the site matrix. */
    double eps = 12000.76;
    /** Default association volume used to initialize the site matrix. */
    double beta = 0.03;
    /** Association energy matrix for four sites. */
    protected double[][] epsab = {{0, eps, eps, eps}, {eps, 0, eps, eps}, {eps, eps, 0, eps}, {eps, eps, eps, 0}};
    /** Association volume matrix for four sites. */
    protected double[][] betamat = {{0, beta, beta, beta}, {beta, 0, beta, beta}, {beta, beta, 0, beta},
        {beta, beta, beta, 0}};

    /**
     * Returns the base association-site fraction placeholder.
     *
     * @param siteNumber association site index
     * @param compnumb component index
     * @param phase phase containing the component
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return the base placeholder value, 1.0
     */
    public double calcXi(int siteNumber, int compnumb, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcXi(int[][][] assosScheme, int[][][][] assosScheme2, int siteNumber, int compnumb,
        PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDelta(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltaNog(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadN(int derivativeComp, int siteNumber1, int siteNumber2, int compnumb1, int compnumb2,
        PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadT(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadV(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadTdT(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return 1.0;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadTdV(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return 1.0;
    }
  }

  /** CPA association mixing rule using the Radoch combining rules. */
  public class CPA_Radoch extends CPA_Radoch_base {
    /**
     * Creates a CPA association mixing rule using the Radoch combining rules.
     */
    public CPA_Radoch() {
    }

    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** {@inheritDoc} */
    @Override
    public String getName() {
      return mixingRuleName;
    }

    /**
     * Returns the explicit cross-association energy or the arithmetic mean of the component energies.
     *
     * @param compnumb1 first component index
     * @param compnumb2 second component index
     * @param phase phase containing the components
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return cross-association energy in J/mol
     */
    public double getCrossAssociationEnergy(int compnumb1, int compnumb2, PhaseInterface phase, double temperature,
        double pressure, int numbcomp) {
      if (Math.abs(cpaEpsCross[compnumb1][compnumb2]) > 1e-10) {
        // double ec = (phase.getComponent(compnumb1).getAssociationEnergy() +
        // phase.getComponent(compnumb2).getAssociationEnergy()) / 2.0;

        // System.out.println("epscross " + ec + " .. " +
        // cpaEpsCross[compnumb1][compnumb2]);
        return cpaEpsCross[compnumb1][compnumb2];
      }
      return (phase.getComponent(compnumb1).getAssociationEnergy()
          + phase.getComponent(compnumb2).getAssociationEnergy()) / 2.0;
    }

    /**
     * Returns the explicit cross-association volume or the geometric mean of the component volumes.
     *
     * @param compnumb1 first component index
     * @param compnumb2 second component index
     * @param phase phase containing the components
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return dimensionless cross-association volume parameter
     */
    public double getCrossAssociationVolume(int compnumb1, int compnumb2, PhaseInterface phase, double temperature,
        double pressure, int numbcomp) {
      // System.out.println("ass vol " +
      // Math.sqrt(phase.getComponent(compnumb1).getAssociationVolume()*phase.getComponent(compnumb2).getAssociationVolume()));
      if (Math.abs(cpaBetaCross[compnumb1][compnumb2]) > 1e-10) {
        // System.out.println("betacorss here " + cpaBetaCross[compnumb1][compnumb2] +"
        // epscorss " + getCrossAssociationEnergy(siteNumber1, siteNumber2, compnumb1,
        // compnumb2, phase, temperature, pressure, numbcomp));
        return cpaBetaCross[compnumb1][compnumb2];
      }
      return Math.sqrt(
          phase.getComponent(compnumb1).getAssociationVolume() * phase.getComponent(compnumb2).getAssociationVolume());
    }

    /** {@inheritDoc} */
    @Override
    public double calcDelta(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      if (assosSchemeType[compnumb1][compnumb2] == 0) {
        double temp2 = 0;
        double temp1 = (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature())) - 1.0)
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        if (compnumb1 == compnumb2) {
          temp2 = temp1;
        } else {
          temp2 = (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature())) - 1.0)
              * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                  + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
              / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
              * ((PhaseCPAInterface) phase).getGcpa();
        }
        return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
            * Math.sqrt(temp1 * temp2);
      }
      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature())) - 1.0)
          * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
              + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
          / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpa();
    }

    /**
     * Calculates the component-pair association strength without a site selector.
     *
     * @param compnumb1 first component index
     * @param compnumb2 second component index
     * @param phase phase containing the components
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return component-pair association strength
     */
    public double calcDelta(int compnumb1, int compnumb2, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      if (assosSchemeType[compnumb1][compnumb2] == 0) {
        double temp2 = 0;
        double temp1 = (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature())) - 1.0)
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        if (compnumb1 == compnumb2) {
          temp2 = temp1;
        } else {
          temp2 = (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature())) - 1.0)
              * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                  + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
              / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
              * ((PhaseCPAInterface) phase).getGcpa();
        }
        return Math.sqrt(temp1 * temp2);
      }
      return (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          / (R * phase.getTemperature())) - 1.0)
          * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
              + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
          / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpa();
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltaNog(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      if (assosSchemeType[compnumb1][compnumb2] == 0) {
        double temp2 = 0;
        double temp1 = (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature())) - 1.0)
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp);
        if (compnumb1 == compnumb2) {
          temp2 = temp1;
        } else {
          temp2 = (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature())) - 1.0)
              * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                  + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
              / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp);
        }
        return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
            * Math.sqrt(temp1 * temp2);
      }
      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature())) - 1.0)
          * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
              + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
          / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp);
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadN(int derivativeComp, int siteNumber1, int siteNumber2, int compnumb1, int compnumb2,
        PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double logarithmicDerivative = phase.getComponent(derivativeComp) instanceof ComponentUMRCPA
          ? ((ComponentUMRCPA) phase.getComponent(derivativeComp)).calc_lngi(phase)
          : ((ComponentSrkCPA) phase.getComponent(derivativeComp)).calc_lngi(phase);
      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * calcDelta(compnumb1, compnumb2, phase, temperature, pressure, numbcomp) * logarithmicDerivative;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadT(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      if (assosSchemeType[compnumb1][compnumb2] == 0) {
        double derivative1 = -getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature() * phase.getTemperature())
            * (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())))
            * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        double temp1 = derivative1
            * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())) - 1.0)
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();

        double derivative2 = -getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature() * phase.getTemperature())
            * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())))
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        double temp2 = derivative2
            * (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())) - 1.0)
            * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
            * 0.5 / calcDelta(siteNumber1, siteNumber2, compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
            * (temp1 + temp2);
      }
      double derivative = -getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          / (R * phase.getTemperature() * phase.getTemperature());
      // d(exp(epsilon/RT) - 1)/dT contains exp(epsilon/RT), not exp(epsilon/RT) - 1.
      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * derivative
          * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature())))
          * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
              + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
          / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpa();
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadV(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * calcDelta(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpav();
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadTdV(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      if (assosSchemeType[compnumb1][compnumb2] == 0) {
        if (((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1,
            siteNumber2) == 1) {
          double tempDelta = calcDelta(compnumb2, compnumb2, phase, temperature, pressure, numbcomp);
          // double temp2 = calcDelta(compnumb2, compnumb2, phase, temperature, pressure,
          // numbcomp);
          return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
              * 0.5 * Math.pow(tempDelta, -1.0) * 2.0
              * calcDeltadT(siteNumber1, siteNumber2, compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              * tempDelta * ((PhaseCPAInterface) phase).getGcpav();
        } else {
          return 0.0;
        }
      }
      double derivative = -getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          / (R * phase.getTemperature() * phase.getTemperature());
      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * derivative
          * Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature()))
          * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
              + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
          / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpa() * ((PhaseCPAInterface) phase).getGcpav();
    }

    /** {@inheritDoc} */
    @Override
    public double calcDeltadTdT(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      if (assosSchemeType[compnumb1][compnumb2] == 0) {
        double deltaj = 0;
        double deltai = calcDelta(compnumb1, compnumb1, phase, temperature, pressure, numbcomp);
        if (compnumb1 == compnumb2) {
          deltaj = deltai;
        } else {
          deltaj = calcDelta(compnumb2, compnumb2, phase, temperature, pressure, numbcomp);
        }

        double dDeltaidT = -getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature() * phase.getTemperature())
            * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())))
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        double dDeltajdT = -getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature() * phase.getTemperature())
            * (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())))
            * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();

        double dDeltajdTdT = (2.0
            * getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature() * phase.getTemperature() * phase.getTemperature())
            * (Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())))
            + Math
                .pow(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
                    / (R * phase.getTemperature() * phase.getTemperature()), 2.0)
                * Math.exp(getCrossAssociationEnergy(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
                    / (R * phase.getTemperature())))
            * (((ComponentEosInterface) phase.getComponent(compnumb2)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb2, compnumb2, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();
        double dDeltaidTdT = (2.0
            * getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            / (R * phase.getTemperature() * phase.getTemperature() * phase.getTemperature())
            * (Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
                / (R * phase.getTemperature())))
            + Math
                .pow(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
                    / (R * phase.getTemperature() * phase.getTemperature()), 2.0)
                * Math.exp(getCrossAssociationEnergy(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
                    / (R * phase.getTemperature())))
            * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                + ((ComponentEosInterface) phase.getComponent(compnumb1)).getb())
            / 2.0 * getCrossAssociationVolume(compnumb1, compnumb1, phase, temperature, pressure, numbcomp)
            * ((PhaseCPAInterface) phase).getGcpa();

        double deltajjdeltaii = Math.pow(
            calcDelta(siteNumber1, siteNumber2, compnumb1, compnumb2, phase, temperature, pressure, numbcomp), 2.0);

        return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
            * (-1.0 / 4.0 * Math.pow(deltajjdeltaii, -3.0 / 2.0)
                * Math.pow(dDeltaidT * deltaj + dDeltajdT * deltai, 2.0)
                + 0.5 * Math.pow(deltajjdeltaii, -1.0 / 2.0)
                    * (dDeltaidTdT * deltaj + 2.0 * dDeltaidT * dDeltajdT + dDeltajdTdT * deltai));
      }

      double derivative1 = -getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          / (R * phase.getTemperature() * phase.getTemperature());
      double derivative2 = 2.0 * getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          / (R * phase.getTemperature() * phase.getTemperature() * phase.getTemperature());

      return ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
          * derivative1 * derivative1
          * Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              / (R * phase.getTemperature()))
          * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
              + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
          / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpa()
          + ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb1, compnumb2, siteNumber1, siteNumber2)
              * derivative2
              * Math.exp(getCrossAssociationEnergy(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
                  / (R * phase.getTemperature()))
              * (((ComponentEosInterface) phase.getComponent(compnumb1)).getb()
                  + ((ComponentEosInterface) phase.getComponent(compnumb2)).getb())
              / 2.0 * getCrossAssociationVolume(compnumb1, compnumb2, phase, temperature, pressure, numbcomp)
              * ((PhaseCPAInterface) phase).getGcpa();
    }
    // public double calcXi(int siteNumber, int compnumb, PhaseInterface phase,
    // double temperature, double pressure, int numbcomp) {
    // //System.out.println("scheme " +
    // phase.getComponent(compnumb).getAssociationScheme());

    // double Xi=0.0;
    // double temp=0.0, temp2=0.0;

    // try{
    // for(int i=0;i<phase.getNumberOfComponents();i++){
    // temp2=0.0;
    // assosScheme = setAssociationScheme(i,phase);

    // for(int j=0;j<phase.getComponent(i).getNumberOfAssociationSites();j++){
    // double delatSite = 0.0;
    // // if(assosScheme[siteNumber][j]==0 && compnumb==i && compnumb==i){}
    // if(compnumb==i){
    // delatSite = assosScheme[siteNumber][j]*calcDelta(siteNumber,j,
    // compnumb,i,phase,temperature,pressure,numbcomp);
    // } else{
    // assosScheme2= setCrossAssociationScheme(compnumb,i,phase);

    // // elloit rule
    // if(crossAccociationScheme==0){
    // double sum1 =1.0,sum2=1.0;
    // sum1 = assosScheme2[siteNumber][j]*calcDelta(siteNumber,j,
    // i,i,phase,temperature,pressure,numbcomp);
    // sum2 = assosScheme2[siteNumber][j]*calcDelta(siteNumber,j,
    // compnumb,compnumb,phase,temperature,pressure,numbcomp);
    // delatSite = Math.sqrt(sum1*sum2);
    // }
    // // CR-1
    // else if(crossAccociationScheme==1){
    // delatSite = assosScheme2[siteNumber][j]*calcDelta(siteNumber,j,
    // compnumb,i,phase,temperature,pressure,numbcomp);
    // } else{
    // System.out.println("invalid crossassociation scheme..");
    // }
    // }
    // temp2
    // +=((ComponentCPAInterface)phase.getComponent(i)).getXsite()[j]*delatSite;
    // }
    // temp +=phase.getComponent(i).getNumberOfMolesInPhase()*temp2;
    // }
    // Xi = 1.0/(1.0+1.0/phase.getTotalVolume()*temp);
    // } catch(Exception ex){
    // logger.error(ex.getMessage(), ex);
    // }
    // return Xi;
    // }
  }

  /** PC-SAFT association mixing rule using the Radoch combining rules. */
  public class PCSAFTa_Radoch extends CPA_Radoch {
    /**
     * Creates a PC-SAFT association mixing rule using the Radoch combining rules.
     */
    public PCSAFTa_Radoch() {
    }

    /** Serialization version UID. */
    private static final long serialVersionUID = 1000;

    /** {@inheritDoc} */
    @Override
    public double calcXi(int siteNumber, int compnumb, PhaseInterface phase, double temperature, double pressure,
        int numbcomp) {
      return calcXi(null, null, siteNumber, compnumb, phase, temperature, pressure, numbcomp);
    }

    /** {@inheritDoc} */
    @Override
    public double calcXi(int[][][] self, int[][][][] cross, int siteNumber, int compnumb, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      double sum = 0.0;
      for (int k = 0; k < numbcomp; k++) {
        ComponentCPAInterface partner = (ComponentCPAInterface) phase.getComponent(k);
        for (int l = 0; l < partner.getNumberOfAssociationSites(); l++) {
          int allowed = self == null ? ((PhaseCPAInterface) phase).getCrossAssosiationScheme(compnumb, k, siteNumber, l)
              : compnumb == k ? self[compnumb][siteNumber][l] : cross[compnumb][k][siteNumber][l];
          if (allowed != 0) {
            sum += partner.getNumberOfMolesInPhase() * partner.getXsite()[l]
                * calcDelta(siteNumber, l, compnumb, k, phase, temperature, pressure, numbcomp);
          }
        }
      }
      return 1.0 / (1.0 + sum / phase.getTotalVolume());
    }

    /**
     * Returns the arithmetic mean of the PC-SAFT component association energies.
     *
     * @param siteNumber1 first association site index
     * @param siteNumber2 second association site index
     * @param compnumb1 first component index
     * @param compnumb2 second component index
     * @param phase phase containing the components
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return cross-association energy
     */
    public double getCrossAssociationEnergy(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2,
        PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      return (phase.getComponent(compnumb1).getAssociationEnergySAFT()
          + phase.getComponent(compnumb2).getAssociationEnergySAFT()) / 2.0;
    }

    /**
     * Returns the PC-SAFT cross-association volume with the molecular-size correction.
     *
     * @param siteNumber1 first association site index
     * @param siteNumber2 second association site index
     * @param compnumb1 first component index
     * @param compnumb2 second component index
     * @param phase phase containing the components
     * @param temperature temperature in K
     * @param pressure pressure in bara
     * @param numbcomp number of components
     * @return cross-association volume parameter
     */
    public double getCrossAssociationVolume(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2,
        PhaseInterface phase, double temperature, double pressure, int numbcomp) {
      double extrwterm = Math.pow(
          Math.sqrt(((phase.getComponent(compnumb1).getSigmaSAFTi()) * phase.getComponent(compnumb2).getSigmaSAFTi()))
              / (0.5
                  * ((phase.getComponent(compnumb1).getSigmaSAFTi()) + phase.getComponent(compnumb2).getSigmaSAFTi())),
          3.0);
      // System.out.println("ass vol " +
      // Math.sqrt(phase.getComponent(compnumb1).getAssociationVolume()*phase.getComponent(compnumb2).getAssociationVolume()));
      return Math.sqrt(phase.getComponent(compnumb1).getAssociationVolumeSAFT()
          * phase.getComponent(compnumb2).getAssociationVolumeSAFT()) * extrwterm;
    }

    /** {@inheritDoc} */
    @Override
    public double calcDelta(int siteNumber1, int siteNumber2, int compnumb1, int compnumb2, PhaseInterface phase,
        double temperature, double pressure, int numbcomp) {
      // System.out.println("bsaft " +
      // Math.pow((((ComponentEosInterface)phase.getComponent(compnumb1)).getSigmaSAFTi()+((ComponentEosInterface)phase.getComponent(compnumb2)).getSigmaSAFTi())/2.0,3.0));
      // System.out.println("bcpa " +
      // (((ComponentEosInterface)phase.getComponent(compnumb1)).getb()+((ComponentEosInterface)phase.getComponent(compnumb2)).getb())/2.0);

      return (Math.exp(getCrossAssociationEnergy(siteNumber1, siteNumber2, compnumb1, compnumb2, phase, temperature,
          pressure, numbcomp) / (R * phase.getTemperature())) - 1.0)
          * Math.pow(
              (phase.getComponent(compnumb1).getSigmaSAFTi() + phase.getComponent(compnumb2).getSigmaSAFTi()) / 2.0,
              3.0)
          * 1.0e5 * avagadroNumber * getCrossAssociationVolume(siteNumber1, siteNumber2, compnumb1, compnumb2, phase,
              temperature, pressure, numbcomp)
          * ((PhaseCPAInterface) phase).getGcpa();
    }
  }

  /**
   * Build the self-association matrix. In the 1A and 2A schemes, equivalent sites on different molecules can associate;
   * donor/acceptor charge filtering would incorrectly suppress every bond. Cross-solvation between different components
   * retains the existing donor/acceptor selection in setCrossAssociationScheme.
   *
   * @param compnumb a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return an array of int objects
   */
  public int[][] setAssociationScheme(int compnumb, PhaseInterface phase) {
    if (phase.getComponent(compnumb).getAssociationScheme().equals("4C")) {
      return getInteractionMatrix(charge4C, charge4C);
    } else if (phase.getComponent(compnumb).getAssociationScheme().equals("4P")) {
      return getInteractionMatrix(charge4P, charge4P);
    } else if (phase.getComponent(compnumb).getAssociationScheme().equals("4N")) {
      return getInteractionMatrix(charge4N, charge4N);
    } else if (phase.getComponent(compnumb).getAssociationScheme().equals("2B")) {
      return getInteractionMatrix(charge2B, charge2B);
    } else if (phase.getComponent(compnumb).getAssociationScheme().equals("1A")) {
      return new int[][] {{1}};
    } else if (phase.getComponent(compnumb).getAssociationScheme().equals("2A")) {
      return new int[][] {{1, 1}, {1, 1}};
    } else {
      return new int[0][0];
    }
  }

  /**
   * setCrossAssociationScheme.
   *
   * @param compnumb a int
   * @param compnumb2 a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return an array of int objects
   */
  public int[][] setCrossAssociationScheme(int compnumb, int compnumb2, PhaseInterface phase) {
    if (compnumb == compnumb2) {
      return setAssociationScheme(compnumb, phase);
    }
    int[] comp1Scheme = new int[0];
    int[] comp2Scheme = new int[0];
    if (phase.getComponent(compnumb).getOrginalNumberOfAssociationSites()
        * phase.getComponent(compnumb2).getOrginalNumberOfAssociationSites() > 0) {
      if (phase.getComponent(compnumb).getAssociationScheme().equals("4C")) {
        comp1Scheme = charge4C;
      }
      if (phase.getComponent(compnumb).getAssociationScheme().equals("4P")) {
        comp1Scheme = charge4P;
      }
      if (phase.getComponent(compnumb).getAssociationScheme().equals("4N")) {
        comp1Scheme = charge4N;
      }
      if (phase.getComponent(compnumb).getAssociationScheme().equals("2A")) {
        comp1Scheme = charge2A;
      }
      if (phase.getComponent(compnumb).getAssociationScheme().equals("2B")) {
        comp1Scheme = charge2B;
      }
      if (phase.getComponent(compnumb).getAssociationScheme().equals("1A")) {
        comp1Scheme = charge1A;
      }

      if (phase.getComponent(compnumb2).getAssociationScheme().equals("4C")) {
        comp2Scheme = charge4C;
      }
      if (phase.getComponent(compnumb2).getAssociationScheme().equals("4P")) {
        comp2Scheme = charge4P;
      }
      if (phase.getComponent(compnumb2).getAssociationScheme().equals("4N")) {
        comp2Scheme = charge4N;
      }
      if (phase.getComponent(compnumb2).getAssociationScheme().equals("2A")) {
        comp2Scheme = charge2A;
      }
      if (phase.getComponent(compnumb2).getAssociationScheme().equals("2B")) {
        comp2Scheme = charge2B;
      }
      if (phase.getComponent(compnumb2).getAssociationScheme().equals("1A")) {
        comp2Scheme = charge1A;
      }
    } else {
      return new int[0][0];
    }
    return getInteractionMatrix(comp1Scheme, comp2Scheme);
  }

  /**
   * getInteractionMatrix.
   *
   * @param comp1Scheme an array of int objects
   * @param comp2Scheme an array of int objects
   * @return an array of int objects
   */
  public int[][] getInteractionMatrix(int[] comp1Scheme, int[] comp2Scheme) {
    int[][] intMatrix = new int[comp1Scheme.length][comp2Scheme.length];
    for (int i = 0; i < comp1Scheme.length; i++) {
      for (int j = 0; j < comp2Scheme.length; j++) {
        if (comp1Scheme[i] * comp2Scheme[j] < 0) {
          intMatrix[i][j] = 1;
        } else {
          intMatrix[i][j] = 0;
        }
      }
    }
    return intMatrix;
  }
}
