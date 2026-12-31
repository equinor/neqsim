package neqsim.thermo.phase;

import java.util.ArrayList;
import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.atomelement.UNIFACgroup;
import neqsim.thermo.component.ComponentGEUnifac;
import neqsim.thermo.component.ComponentGEUniquac;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;

/**
 * PhaseGEUnifac class.
 *
 * @author Even Solbraa
 * @version $Id: $Id
 */
public class PhaseGEUnifac extends PhaseGEUniquac {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(PhaseGEUnifac.class);

  double[][] aij = new double[1][1];
  double[][] bij = new double[1][1];
  double[][] cij = new double[1][1];
  boolean checkedGroups = false;

  /**
   * Constructor for PhaseGEUnifac.
   */
  public PhaseGEUnifac() {
    componentArray = new ComponentGEUnifac[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  }

  /**
   * Constructor for PhaseGEUnifac.
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param alpha an array of type double
   * @param Dij an array of type double
   * @param mixRule an array of {@link java.lang.String} objects
   * @param intparam an array of type double
   */
  public PhaseGEUnifac(PhaseInterface phase, double[][] alpha, double[][] Dij, String[][] mixRule,
      double[][] intparam) {
    super(phase, alpha, Dij, mixRule, intparam);
    if (!this.getClass().equals(PhaseGEUnifac.class)) {
      // PSRK and UMR-PRU rebuild componentArray from their own group table straight after this
      // constructor returns. Building the classic components here would discard them again while
      // forcing every component to also carry a row in UNIFACcomp.csv.
      return;
    }
    componentArray = new ComponentGEUnifac[alpha[0].length];
    for (int i = 0; i < alpha[0].length; i++) {
      componentArray[i] = new ComponentGEUnifac(phase.getComponent(i).getName(),
          phase.getComponent(i).getNumberOfmoles(), phase.getComponent(i).getNumberOfMolesInPhase(),
          phase.getComponent(i).getComponentNumber());
      // For pseudo-components (_PC), copy correct molar mass and reinitialize UNIFAC groups
      if (phase.getComponent(i).getName().contains("_PC")) {
        componentArray[i].setMolarMass(phase.getComponent(i).getMolarMass());
        ((ComponentGEUnifac) componentArray[i]).initPCUNIFACGroups();
      }
    }
  }

  /**
   * Copies the phase with its own components, groups and interaction tables.
   *
   * <p>
   * No database is read and no activity coefficient is calculated, so the copy holds the same results as this phase.
   * The classical mixing rule of the phase is not copied, because UNIFAC never uses it in a calculation.
   * </p>
   *
   * @return independent copy of the phase
   */
  @Override
  public PhaseGEUnifac clone() {
    PhaseGEUnifac copy = (PhaseGEUnifac) super.clone();
    copy.aij = copyTable(aij);
    copy.bij = copyTable(bij);
    copy.cij = copyTable(cij);
    return copy;
  }

  /**
   * Copies an interaction table.
   *
   * @param table table to copy
   * @return independent copy
   */
  private static double[][] copyTable(double[][] table) {
    double[][] copy = new double[table.length][];
    for (int row = 0; row < table.length; row++) {
      copy[row] = table[row].clone();
    }
    return copy;
  }

  /** {@inheritDoc} */
  @Override
  public void addComponent(String name, double moles, double molesInPhase, int compNumber) {
    super.addComponent(name, molesInPhase, compNumber);
    componentArray[compNumber] = new ComponentGEUnifac(name, moles, molesInPhase, compNumber);
  }

  /** {@inheritDoc} */
  @Override
  public void setMixingRule(MixingRuleTypeInterface mr) {
    super.setMixingRule(mr);
    if (!checkedGroups) {
      checkGroups();
    }
    logger.info("checking unifac groups...");
    calcaij();
  }

  /** {@inheritDoc} */
  @Override
  public void init(double totalNumberOfMoles, int numberOfComponents, int initType, PhaseType pt, double beta) {
    // if(type==0) calcaij();
    super.init(totalNumberOfMoles, numberOfComponents, initType, pt, beta);
    if (initType == 0) {
      super.init(totalNumberOfMoles, numberOfComponents, 1, pt, beta);
    }
  }

  /**
   * calcaij.
   */
  public void calcaij() {
    aij = new double[((ComponentGEUnifac) getComponent(0))
        .getNumberOfUNIFACgroups()][((ComponentGEUnifac) getComponent(0)).getNumberOfUNIFACgroups()];
    for (int i = 0; i < ((ComponentGEUnifac) getComponent(0)).getNumberOfUNIFACgroups(); i++) {
      for (int j = 0; j < ((ComponentGEUnifac) getComponent(0)).getNumberOfUNIFACgroups(); j++) {
        try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
          java.sql.ResultSet dataSet = null;
          try {
            dataSet = database.getResultSet(("SELECT * FROM unifacinterparam WHERE MainGroup="
                + ((ComponentGEUnifac) getComponent(0)).getUnifacGroup(i).getMainGroup() + ""));
            dataSet.next();
            dataSet.getClob("MainGroup");
          } catch (Exception ex) {
            logger.error(ex.getMessage(), ex);
            dataSet.close();
            dataSet = database.getResultSet(("SELECT * FROM unifacinterparam WHERE MainGroup="
                + ((ComponentGEUnifac) getComponent(0)).getUnifacGroup(i).getMainGroup() + ""));
            dataSet.next();
          }

          aij[i][j] = Double.parseDouble(
              dataSet.getString("n" + ((ComponentGEUnifac) getComponent(0)).getUnifacGroup(j).getMainGroup() + ""));
          if (Math.abs(aij[i][j]) < 1e-6) {
            logger.info(" i " + ((ComponentGEUnifac) getComponent(0)).getUnifacGroup(i).getMainGroup() + " j "
                + ((ComponentGEUnifac) getComponent(0)).getUnifacGroup(j).getMainGroup() + "  aij " + aij[i][j]);
          }
          dataSet.close();
        } catch (Exception ex) {
          logger.error(ex.getMessage(), ex);
        }
      }
    }
    logger.info("finished finding interaction coefficient...A");
  }

  /**
   * Align all components to the sorted union of their UNIFAC subgroups without changing group counts. Repeated calls
   * also reconcile lists edited through the legacy mutable group-list accessor.
   */
  public void checkGroups() {
    for (int i = 0; i < numberOfComponents; i++) {
      ComponentGEUnifac component = (ComponentGEUnifac) getComponent(i);
      component.setUnifacGroups(component.getUnifacGroups2());
    }
    ArrayList<neqsim.thermo.atomelement.UNIFACgroup> unifacGroups = new ArrayList<UNIFACgroup>();

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < ((ComponentGEUnifac) getComponent(i)).getNumberOfUNIFACgroups(); j++) {
        if (!unifacGroups.contains(((ComponentGEUnifac) getComponent(i)).getUnifacGroup(j))) {
          unifacGroups.add(((ComponentGEUnifac) getComponent(i)).getUnifacGroup(j));
        } else
          ; // System.out.println("no");
      }
    }

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < unifacGroups.size(); j++) {
        if (!((ComponentGEUnifac) getComponent(i)).getUnifacGroups2().contains(unifacGroups.get(j))) {
          ((ComponentGEUnifac) getComponent(i)).addUNIFACgroup(unifacGroups.get(j).getSubGroup(), 0);
        }
      }
    }

    for (int i = 0; i < numberOfComponents; i++) {
      neqsim.thermo.atomelement.UNIFACgroup[] array = ((ComponentGEUnifac) getComponent(i)).getUnifacGroups();
      java.util.Arrays.sort(array);
      ArrayList<UNIFACgroup> phaseList = new ArrayList<UNIFACgroup>(0);
      phaseList.addAll(Arrays.asList(array));
      ((ComponentGEUnifac) getComponent(i)).setUnifacGroups(phaseList);
    }

    for (int i = 0; i < numberOfComponents; i++) {
      for (int j = 0; j < ((ComponentGEUnifac) getComponent(i)).getNumberOfUNIFACgroups(); j++) {
        ((ComponentGEUnifac) getComponent(i)).getUnifacGroup(j).setGroupIndex(j);
        // System.out.println("i " + i + " " +
        // ((ComponentGEUnifac)getComponent(i)).getUnifacGroup(j).getSubGroup());
      }
    }
    checkedGroups = true;
  }

  /** {@inheritDoc} */
  @Override
  public double getExcessGibbsEnergy() {
    return getExcessGibbsEnergy(this, numberOfComponents, temperature, pressure, pt);
  }

  /** {@inheritDoc} */
  @Override
  public double getExcessGibbsEnergy(PhaseInterface phase, int numberOfComponents, double temperature, double pressure,
      PhaseType pt) {
    double GE = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      GE += phase.getComponent(i).getx() * Math
          .log(((ComponentGEUniquac) componentArray[i]).getGamma(phase, numberOfComponents, temperature, pressure, pt));
    }
    return R * phase.getTemperature() * phase.getNumberOfMolesInPhase() * GE;
  }

  /** {@inheritDoc} */
  @Override
  public double getGibbsEnergy() {
    double val = 0.0;
    for (int i = 0; i < numberOfComponents; i++) {
      val += getComponent(i).getNumberOfMolesInPhase() * (getComponent(i).getLogFugacityCoefficient());
    }
    return R * temperature * numberOfMolesInPhase * (val + Math.log(pressure));
  }

  /**
   * Getter for the field <code>aij</code>.
   *
   * @param i a int
   * @param j a int
   * @return a double
   */
  public double getAij(int i, int j) {
    return aij[i][j];
  }

  /**
   * Setter for the field <code>aij</code>.
   *
   * @param i a int
   * @param j a int
   * @param val a double
   */
  public void setAij(int i, int j, double val) {
    aij[i][j] = val;
  }

  /**
   * Getter for the field <code>bij</code>.
   *
   * @param i a int
   * @param j a int
   * @return a double
   */
  public double getBij(int i, int j) {
    return bij[i][j];
  }

  /**
   * Setter for the field <code>bij</code>.
   *
   * @param i a int
   * @param j a int
   * @param val a double
   */
  public void setBij(int i, int j, double val) {
    bij[i][j] = val;
  }

  /**
   * Getter for the field <code>cij</code>.
   *
   * @param i a int
   * @param j a int
   * @return a double
   */
  public double getCij(int i, int j) {
    return cij[i][j];
  }

  /**
   * Setter for the field <code>cij</code>.
   *
   * @param i a int
   * @param j a int
   * @param val a double
   */
  public void setCij(int i, int j, double val) {
    cij[i][j] = val;
  }
}
