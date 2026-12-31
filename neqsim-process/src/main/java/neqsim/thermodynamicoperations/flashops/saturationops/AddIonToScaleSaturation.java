package neqsim.thermodynamicoperations.flashops.saturationops;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * addIonToScaleSaturation class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class AddIonToScaleSaturation extends ConstantDutyTemperatureFlash {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(AddIonToScaleSaturation.class);

  /** Relative-solubility tolerance used to determine scale saturation. */
  private static final double SATURATION_TOLERANCE = 1e-6;
  /** Maximum number of trial ion doses. */
  private static final int MAX_DOSE_TRIALS = 36;

  /** Name of the scale-forming salt to evaluate. */
  String scaleSaltName = "";
  /** Name of the ion added to reach scale saturation. */
  String nameOfIonToBeAdded = "";
  /** Index of the aqueous phase used for the saturation calculation. */
  private final int phaseNumber;
  /** Tabular results from the scale-saturation calculation. */
  String[][] resultTable = null;

  /**
   * Constructor for addIonToScaleSaturation.
   *
   * @param system a {@link neqsim.thermo.system.SystemInterface} object
   * @param phaseNumber a int
   * @param scaleSaltName a {@link java.lang.String} object
   * @param nameOfIonToBeAdded a {@link java.lang.String} object
   */
  public AddIonToScaleSaturation(SystemInterface system, int phaseNumber, String scaleSaltName,
      String nameOfIonToBeAdded) {
    super(system);
    this.phaseNumber = phaseNumber;
    this.scaleSaltName = scaleSaltName;
    this.nameOfIonToBeAdded = nameOfIonToBeAdded;
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    system.init(1);
    resultTable = new String[10][3];
    for (String[] row : resultTable) {
      Arrays.fill(row, "");
    }
    resultTable[0] = new String[] {"Salt", "relative solubility", "Ksp"};

    int currentPhase = phaseNumber;
    double numberOfMolesMEG = 0.0;
    if (system.getPhase(currentPhase).hasComponent("MEG")) {
      numberOfMolesMEG = system.getPhase(currentPhase).getComponent("MEG").getNumberOfMolesInPhase();
      system.addComponent("MEG", -numberOfMolesMEG * 0.9999, currentPhase);
      system.addComponent("water", numberOfMolesMEG, currentPhase);
      system.init(1);
      if (system.isChemicalSystem()) {
        system.getChemicalReactionOperations().solveChemEq(currentPhase, 1);
      }
    }

    try (NeqSimDataBase database = new NeqSimDataBase()) {
      try (PreparedStatement target = database.getConnection()
          .prepareStatement("SELECT * FROM compsalt WHERE SaltName = ?")) {
        target.setString(1, scaleSaltName);
        try (ResultSet salt = target.executeQuery()) {
          if (salt.next()) {
            ScaleSaltEquilibrium mineral = new ScaleSaltEquilibrium(salt);
            if (mineral.applicable(system.getPhase(currentPhase))) {
              currentPhase = adjustIonDose(mineral);
            }
          }
        }
      }
      // All salts must describe the same final feed, including those listed before the selected salt.
      try (ResultSet salts = database.getResultSet("SELECT * FROM compsalt")) {
        PhaseInterface phase = system.getPhase(currentPhase);
        int row = 0;
        while (salts.next()) {
          ScaleSaltEquilibrium mineral = new ScaleSaltEquilibrium(salts);
          if (mineral.applicable(phase)) {
            row++;
            if (row == resultTable.length) {
              resultTable = Arrays.copyOf(resultTable, row + 1);
            }
            double ksp = mineral.solubilityProduct(phase);
            double ratio = mineral.saturationRatio(phase, ksp);
            resultTable[row] = new String[] {mineral.first + " " + mineral.second, Double.toString(ratio),
                Double.toString(ksp)};
          }
        }
      }
    } catch (SQLException ex) {
      throw new IllegalStateException("Failed to read ion-addition data for " + scaleSaltName, ex);
    } finally {
      if (numberOfMolesMEG > 0.0) {
        system.addComponent("MEG", numberOfMolesMEG * 0.9999, currentPhase);
        system.addComponent("water", -numberOfMolesMEG, currentPhase);
        system.init(1);
        if (system.isChemicalSystem()) {
          system.getChemicalReactionOperations().solveChemEq(currentPhase, 1);
        }
      }
    }
  }

  /**
   * Bracket a signed ion dose on independent copies of the original feed. A discontinuous reactive flash may straddle
   * unity without attaining saturation. In that case retain the closest finite trial on the starting side of saturation
   * and report its achieved ratio.
   *
   * @param mineral target mineral equilibrium
   * @return index of the dosed phase after equilibration
   */
  private int adjustIonDose(ScaleSaltEquilibrium mineral) {
    PhaseInterface phase = system.getPhase(phaseNumber);
    PhaseType phaseType = phase.getType();
    double initial = mineral.saturationRatio(phase, mineral.solubilityProduct(phase));
    if (!Double.isFinite(initial) || initial < 0.0 || Math.abs(initial - 1.0) <= SATURATION_TOLERANCE) {
      return phaseNumber;
    }
    double available = phase.hasComponent(nameOfIonToBeAdded)
        ? phase.getComponent(nameOfIonToBeAdded).getNumberOfMolesInPhase()
        : 0.0;
    double waterKg = phase.getComponent("water").getNumberOfMolesInPhase() * phase.getComponent("water").getMolarMass();
    boolean adding = initial < 1.0;
    double low = 0.0;
    double high = Double.NaN;
    double amount = adding ? Math.max(available, 1e-6 * waterKg) : available;
    double bestDose = 0.0;
    double bestError = Math.abs(Math.log(initial));
    for (int attempt = 0; attempt < MAX_DOSE_TRIALS && amount > 0.0; attempt++) {
      double dose = adding ? amount : -amount;
      SystemInterface trial = system.clone();
      trial.addComponent(nameOfIonToBeAdded, dose, phaseNumber);
      new ThermodynamicOperations(trial).TPflash();
      double ratio = Double.NaN;
      if (trial.hasPhaseType(phaseType)) {
        PhaseInterface trialPhase = trial.getPhase(trial.getPhaseNumberOfPhase(phaseType));
        ratio = mineral.saturationRatio(trialPhase, mineral.solubilityProduct(trialPhase));
      }
      if (Double.isFinite(ratio) && ratio > 0.0 && (adding ? ratio <= 1.0 : ratio >= 1.0)
          && Math.abs(Math.log(ratio)) < bestError) {
        bestDose = dose;
        bestError = Math.abs(Math.log(ratio));
      }
      if (Math.abs(ratio - 1.0) <= SATURATION_TOLERANCE) {
        bestDose = dose;
        break;
      }
      if (!Double.isFinite(ratio) || ratio < 0.0 || (adding ? ratio > 1.0 : ratio < 1.0)) {
        high = amount;
      } else {
        low = amount;
      }
      if (Double.isFinite(high)) {
        amount = low + 0.5 * (high - low);
        if (amount <= low || amount >= high) {
          break;
        }
      } else if (adding) {
        amount *= 4.0;
      } else {
        break;
      }
    }
    int finalPhase = phaseNumber;
    if (bestDose != 0.0) {
      system.addComponent(nameOfIonToBeAdded, bestDose, phaseNumber);
      new ThermodynamicOperations(system).TPflash();
      if (!system.hasPhaseType(phaseType)) {
        throw new IllegalStateException("Dosed phase disappeared during ion addition for " + scaleSaltName);
      }
      finalPhase = system.getPhaseNumberOfPhase(phaseType);
    }
    PhaseInterface finalAqueous = system.getPhase(finalPhase);
    double achieved = mineral.saturationRatio(finalAqueous, mineral.solubilityProduct(finalAqueous));
    if (!Double.isFinite(achieved) || Math.abs(achieved - 1.0) > SATURATION_TOLERANCE) {
      logger.warn("Ion dosing for {} did not reach saturation: dose {} mol, IAP/Ksp {}", scaleSaltName, bestDose,
          achieved);
    }
    return finalPhase;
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
