package neqsim.thermodynamicoperations.flashops.saturationops;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * checkScalePotential class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class CheckScalePotential extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(CheckScalePotential.class);

  /** Name of the salt being evaluated. */
  String saltName;

  /** Index of the thermodynamic phase used for the scale evaluation. */
  int phaseNumber = 1;

  /** Tabulated scale-potential results. */
  String[][] resultTable = null;

  /**
   * Constructor for checkScalePotential.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param phaseNumber a int
   */
  public CheckScalePotential(SystemInterface system, int phaseNumber) {
    super(system);
    this.phaseNumber = phaseNumber;
    logger.info("ok ");
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    double numberOfMolesMEG = 0.0;

    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase();
        java.sql.ResultSet dataSet = database.getResultSet("SELECT * FROM compsalt")) {
      if (system.getPhase(phaseNumber).hasComponent("MEG")) {
        numberOfMolesMEG = system.getPhase(phaseNumber).getComponent("MEG").getNumberOfMolesInPhase();
        system.addComponent("MEG", -numberOfMolesMEG * 0.9999, phaseNumber);
        system.addComponent("water", numberOfMolesMEG, phaseNumber);
        system.init(1);
        if (system.isChemicalSystem()) {
          system.getChemicalReactionOperations().solveChemEq(phaseNumber, 1);
        }
      }

      // Count rows first to size the result table dynamically
      java.util.List<String[]> results = new java.util.ArrayList<String[]>();
      results.add(new String[] {"Salt", "relative solubility", ""});

      PhaseInterface phase = system.getPhase(phaseNumber);
      while (dataSet.next()) {
        ScaleSaltEquilibrium salt = new ScaleSaltEquilibrium(dataSet);
        if (salt.applicable(phase)) {
          double ratio = salt.saturationRatio(phase, salt.solubilityProduct(phase));
          if (Double.isFinite(ratio)) {
            results.add(new String[] {salt.name, Double.toString(ratio), ""});
          }
        }
      }

      // Convert dynamic list to fixed array
      resultTable = results.toArray(new String[0][]);

    } catch (Exception ex) {
      logger.error("failed ", ex);
    } finally {
      // Always restore MEG if it was removed
      if (numberOfMolesMEG > 0.0 && system.getPhase(phaseNumber).hasComponent("MEG")) {
        system.addComponent("MEG", numberOfMolesMEG * 0.9999, phaseNumber);
        system.addComponent("water", -numberOfMolesMEG, phaseNumber);
        system.init(1);
        if (system.isChemicalSystem()) {
          system.getChemicalReactionOperations().solveChemEq(phaseNumber, 1);
        }
      }
    }
  }

  /** {@inheritDoc} */
  @Override
  public void printToFile(String name) {
  }

  /** {@inheritDoc} */
  @Override
  public String[][] getResultTable() {
    return resultTable;
  }
}
