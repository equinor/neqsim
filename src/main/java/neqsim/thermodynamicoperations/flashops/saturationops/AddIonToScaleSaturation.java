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

  private static final double SATURATION_TOLERANCE = 1e-6;
  private static final int MAX_DOSE_TRIALS = 36;
  String scaleSaltName = "";
  String nameOfIonToBeAdded = "";
  private final int phaseNumber;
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
            String first = salt.getString("ion1").trim();
            String second = salt.getString("ion2").trim();
            PhaseInterface phase = system.getPhase(currentPhase);
            if (phase.hasComponent(first) && phase.hasComponent(second)) {
              currentPhase = adjustIonDose(first, second, salt.getDouble("stoc1"), salt.getDouble("stoc2"),
                  solubilityProduct(salt, phase.getTemperature()));
            }
          }
        }
      }
      // All salts must describe the same final feed, including those listed before the selected salt.
      try (ResultSet salts = database.getResultSet("SELECT * FROM compsalt")) {
        PhaseInterface phase = system.getPhase(currentPhase);
        int row = 0;
        while (salts.next()) {
          String first = salts.getString("ion1").trim();
          String second = salts.getString("ion2").trim();
          if (phase.hasComponent(first) && phase.hasComponent(second)) {
            row++;
            if (row == resultTable.length) {
              resultTable = Arrays.copyOf(resultTable, row + 1);
            }
            double ksp = solubilityProduct(salts, phase.getTemperature());
            double ratio = saturationRatio(phase, first, second, salts.getDouble("stoc1"), salts.getDouble("stoc2"),
                ksp);
            resultTable[row] = new String[] {first + " " + second, Double.toString(ratio), Double.toString(ksp)};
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
   * Read the temperature correlation used by the single-ion dosing operation.
   *
   * @param salt current COMPSALT row
   * @param temperature temperature in kelvin
   * @return solubility product
   * @throws SQLException if the correlation cannot be read
   */
  private static double solubilityProduct(ResultSet salt, double temperature) throws SQLException {
    if ("NaCl".equals(salt.getString("SaltName").trim())) {
      return 92.78 - 0.407 * temperature + 0.000747 * temperature * temperature;
    }
    return Math.exp(salt.getDouble("Kspwater") / temperature + salt.getDouble("Kspwater2")
        + Math.log(temperature) * salt.getDouble("Kspwater3") + temperature * salt.getDouble("Kspwater4")
        + salt.getDouble("Kspwater5") / (temperature * temperature));
  }

  /**
   * Evaluate the ion activity product on the molality basis used by this operation.
   *
   * @param phase aqueous phase
   * @param first first ion
   * @param second second ion
   * @param firstPower first stoichiometric coefficient
   * @param secondPower second stoichiometric coefficient
   * @param ksp solubility product
   * @return activity product divided by the solubility product
   */
  private static double saturationRatio(PhaseInterface phase, String first, String second, double firstPower,
      double secondPower, double ksp) {
    int water = phase.getComponent("water").getComponentNumber();
    double solvent = phase.getComponent(water).getx() * phase.getComponent(water).getMolarMass();
    double a1 = phase.getActivityCoefficient(phase.getComponent(first).getComponentNumber(), water)
        * phase.getComponent(first).getx() / solvent;
    double a2 = phase.getActivityCoefficient(phase.getComponent(second).getComponentNumber(), water)
        * phase.getComponent(second).getx() / solvent;
    return Math.pow(a1, firstPower) * Math.pow(a2, secondPower) / ksp;
  }

  /**
   * Bracket a signed ion dose on independent copies of the original feed. A discontinuous reactive flash may straddle
   * unity without attaining saturation. In that case retain the closest finite trial on the starting side of saturation
   * and report its achieved ratio.
   *
   * @param first first salt ion
   * @param second second salt ion
   * @param firstPower first stoichiometric coefficient
   * @param secondPower second stoichiometric coefficient
   * @param ksp solubility product
   * @return index of the dosed phase after equilibration
   */
  private int adjustIonDose(String first, String second, double firstPower, double secondPower, double ksp) {
    PhaseInterface phase = system.getPhase(phaseNumber);
    PhaseType phaseType = phase.getType();
    double initial = saturationRatio(phase, first, second, firstPower, secondPower, ksp);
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
      double ratio = trial.hasPhaseType(phaseType)
          ? saturationRatio(trial.getPhase(trial.getPhaseNumberOfPhase(phaseType)), first, second, firstPower,
              secondPower, ksp)
          : Double.NaN;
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
    double achieved = saturationRatio(system.getPhase(finalPhase), first, second, firstPower, secondPower, ksp);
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
