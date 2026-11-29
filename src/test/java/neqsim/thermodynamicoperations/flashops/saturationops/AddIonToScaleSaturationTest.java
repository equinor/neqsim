package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.exception.IsNaNException;

/**
 * Regression tests for ion addition using the COMPSALT correlations.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AddIonToScaleSaturationTest {
  /**
   * Verifies that the siderite correlation is read and dissolved iron is increased in an undersaturated brine.
   *
   * @throws IsNaNException if the saturation operation fails
   */
  @Test
  void addsIronInUndersaturatedSideriteBrine() throws IsNaNException {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 10.0);
    brine.addComponent("methane", 90.0);
    brine.addComponent("CO2", 0.1);
    brine.addComponent("water", 1.0, "kg/sec");
    brine.addComponent("Na+", 4.0e-5);
    brine.addComponent("Cl-", 4.0e-5);
    brine.addComponent("OH-", 2.0e-6);
    brine.addComponent("Fe++", 1.0e-6);
    brine.chemicalReactionInit();
    brine.createDatabase(true);
    brine.setMixingRule(10);
    brine.setMultiPhaseCheck(true);
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    assertTrue(brine.hasPhaseType("aqueous"));
    int aqueousPhase = brine.getPhaseNumberOfPhase("aqueous");
    double initialIronMoles = brine.getPhase(aqueousPhase).getComponent("Fe++").getNumberOfMolesInPhase();

    operations.addIonToScaleSaturation(aqueousPhase, "CaF2", "F-");
    double initialRatio = Double.parseDouble(findIonPair(operations.getResultTable(), "Fe++ CO3--")[1]);
    assertTrue(initialRatio > 0.0 && initialRatio < 1.0);
    operations.addIonToScaleSaturation(aqueousPhase, "FeCO3", "Fe++");

    String[][] table = operations.getResultTable();
    assertEquals("Ksp", table[0][2]);
    String[] siderite = findIonPair(table, "Fe++ CO3--");
    double saturationRatio = Double.parseDouble(siderite[1]);
    assertTrue(saturationRatio > initialRatio && saturationRatio <= 1.0 + 1e-6,
        "Expected progress toward saturation, SR=" + saturationRatio);
    assertTrue(Double.parseDouble(siderite[2]) > 0.0);
    assertTrue(brine.getPhase("aqueous").getComponent("Fe++").getNumberOfMolesInPhase() > initialIronMoles);
  }

  /**
   * Reach fluorite saturation from either side and remeasure both the target and an earlier table row on the final
   * feed.
   *
   * @param initialFluoride moles of fluoride before dosing
   * @param adding true when the initial brine requires fluoride addition
   * @throws IsNaNException if the saturation operation fails
   */
  @ParameterizedTest
  @CsvSource({"1e-5, true", "1e-2, false"})
  void reachesFluoriteSaturation(double initialFluoride, boolean adding) throws IsNaNException {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 1.01325);
    brine.addComponent("water", 55.51);
    brine.addComponent("Ca++", 0.001);
    brine.addComponent("Cl-", 0.002);
    brine.addComponent("Na+", initialFluoride);
    brine.addComponent("F-", initialFluoride);
    brine.createDatabase(true);
    brine.setMixingRule(10);
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    int aqueous = brine.getPhaseNumberOfPhase("aqueous");
    double before = brine.getComponent("F-").getNumberOfmoles();
    operations.addIonToScaleSaturation(aqueous, "CaF2", "F-");
    String[][] achieved = operations.getResultTable();
    assertEquals(1.0, Double.parseDouble(findIonPair(achieved, "Ca++ F-")[1]), 1e-6);
    double after = brine.getComponent("F-").getNumberOfmoles();
    assertTrue(after > 0.0 && (adding ? after > before : after < before));
    operations.addIonToScaleSaturation(aqueous, "FeCO3", "Fe++");
    assertEquals(Double.parseDouble(findIonPair(operations.getResultTable(), "Na+ Cl-")[1]),
        Double.parseDouble(findIonPair(achieved, "Na+ Cl-")[1]), 1e-12);
  }

  /**
   * Verifies the PHREEQC solubility products and agreement with the screening operation for the new salts.
   *
   * @param temperatureK brine temperature in kelvin
   * @param fluoriteKsp reference fluorite Ksp from the PHREEQC analytical expression
   * @param thenarditeKsp reference thenardite Ksp from the PHREEQC analytical expression
   * @throws IsNaNException if a scale operation fails
   */
  @ParameterizedTest
  @CsvSource({"298.15, 2.434446320626e-11, 4.467947455438", "323.15, 3.154881881563e-11, 1.940086962980"})
  void reportsPhreeqcMineralData(double temperatureK, double fluoriteKsp, double thenarditeKsp) throws IsNaNException {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(temperatureK, 1.01325);
    brine.addComponent("water", 1.0, "kg/sec");
    brine.addComponent("Ca++", 0.005);
    brine.addComponent("F-", 0.01);
    brine.addComponent("Na+", 0.02);
    brine.addComponent("SO4--", 0.01);
    brine.createDatabase(true);
    brine.setMixingRule(10);
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    assertTrue(brine.hasPhaseType("aqueous"));
    int aqueousPhase = brine.getPhaseNumberOfPhase("aqueous");

    operations.addIonToScaleSaturation(aqueousPhase, "FeCO3", "Fe++");
    String[][] table = operations.getResultTable();
    String[] fluorite = findIonPair(table, "Ca++ F-");
    String[] thenardite = findIonPair(table, "Na+ SO4--");
    assertEquals(fluoriteKsp, Double.parseDouble(fluorite[2]), fluoriteKsp * 1.0e-9);
    assertEquals(thenarditeKsp, Double.parseDouble(thenardite[2]), thenarditeKsp * 1.0e-9);

    double fluoriteRatio = Double.parseDouble(fluorite[1]);
    double thenarditeRatio = Double.parseDouble(thenardite[1]);
    assertTrue(Double.isFinite(fluoriteRatio) && fluoriteRatio > 0.0);
    assertTrue(Double.isFinite(thenarditeRatio) && thenarditeRatio > 0.0);
    assertEquals(fluoriteRatio, operations.getRelativeScalePotential(aqueousPhase, "CaF2"), fluoriteRatio * 1.0e-9);
    double screeningThenarditeRatio = operations.getRelativeScalePotential(aqueousPhase, "Na2SO4");
    assertEquals(thenarditeRatio, screeningThenarditeRatio, thenarditeRatio * 1.0e-9);
  }

  /**
   * Finds the row reported for the requested ion pair.
   *
   * @param table ion-addition result table
   * @param ionPair ion names as displayed in the first column
   * @return the matching row
   */
  private String[] findIonPair(String[][] table, String ionPair) {
    for (String[] row : table) {
      if (ionPair.equals(row[0])) {
        return row;
      }
    }
    throw new AssertionError("Missing ion pair: " + ionPair);
  }
}
