package neqsim.thermodynamicoperations.flashops.saturationops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.pvtsimulation.flowassurance.ScalePredictionCalculator;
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
  @Tag("slow")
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
   * @param thenarditeKsp thenardite Ksp from the COMPSALT fit to the expression in pitzer.dat, within 0.2 % of it
   * @throws IsNaNException if a scale operation fails
   */
  @ParameterizedTest
  @CsvSource({"298.15, 2.434446320626e-11, 0.501221204051", "323.15, 3.154881881563e-11, 0.377846725789"})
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
   * Tests pressure corrections during dosing, and water activity for the hydrated sulfate.
   *
   * @param mineral COMPSALT mineral name
   * @param metal dosed ion
   * @param metalMoles initial metal amount
   * @param sulfateMoles initial sulfate amount
   * @throws IsNaNException if scale screening or dosing fails
   */
  @ParameterizedTest
  @CsvSource({"BaSO4, Ba++, 0.00001, 0.001", "CaSO4_G, Ca++, 0.05, 0.05"})
  void independentlyReachesSulfateSaturationAtPressure(String mineral, String metal, double metalMoles,
      double sulfateMoles) throws IsNaNException {
    SystemInterface brine = new SystemElectrolyteCPAstatoil(298.15, 400.0);
    brine.addComponent("water", 55.51);
    brine.addComponent(metal, metalMoles);
    brine.addComponent("SO4--", sulfateMoles);
    brine.addComponent("Na+", 2.0 * sulfateMoles);
    brine.addComponent("Cl-", 2.0 * metalMoles);
    brine.setMixingRule(10);
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    int aqueous = brine.getPhaseNumberOfPhase("aqueous");
    operations.addIonToScaleSaturation(aqueous, mineral, metal);
    assertEquals(1.0, operations.getRelativeScalePotential(aqueous, mineral), 1e-6);
  }

  /**
   * Compares the native celestite database correlation with the analytical calculation near the upper fit limit.
   *
   * @throws IsNaNException if scale screening fails
   */
  @Test
  void celestiteSolubilityAgreesAcrossScaleApisAt85C() throws IsNaNException {
    ScalePredictionCalculator calculator = new ScalePredictionCalculator();
    calculator.setTemperatureCelsius(85.0);
    calculator.setPressureBara(1.01325);
    SystemInterface brine = new SystemElectrolyteCPAstatoil(358.15, 1.01325);
    brine.addComponent("water", 55.51);
    brine.addComponent("Sr++", 0.001);
    brine.addComponent("SO4--", 0.001);
    brine.setMixingRule(10);
    ThermodynamicOperations operations = new ThermodynamicOperations(brine);
    operations.TPflash();
    int aqueous = brine.getPhaseNumberOfPhase("aqueous");
    operations.addIonToScaleSaturation(aqueous, "CaF2", "F-");
    double nativeKsp = Double.parseDouble(findIonPair(operations.getResultTable(), "Sr++ SO4--")[2]);
    assertEquals(1.03337602e-7, nativeKsp, 1e-14);
    assertEquals(calculator.getKspCelestite(), nativeKsp, 1e-14);
    assertTrue(operations.getRelativeScalePotential(aqueous, "SrSO4") > 1.0);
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
