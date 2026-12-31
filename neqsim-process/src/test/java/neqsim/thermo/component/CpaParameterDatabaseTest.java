package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrCPA;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * Checks that the CPA columns of the component database hold values for the component itself, and not a copy of water,
 * H2S, an acid or propylbenzene. Zero means that CPA uses the ordinary SRK or PR parameters.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CpaParameterDatabaseTest {
  /**
   * Names that may share a CPA set with another substance. Water, methanol and MEG have aliases. Ammonia gets its own
   * published set in {@link ComponentSrkCPAs}. NaCl and CaCl2 are salts. The other names have the critical temperature
   * of acetic acid in their row, so SRK and CPA are both wrong for them.
   */
  private static final Set<String> KNOWN_SHARED = new HashSet<>(
      Arrays.asList("seawater", "NaCl", "CaCl2", "methanolPVTsim", "ammonia", "MEGPVTsim18", "MEGPVTsim19", "N2O5",
          "N2O3", "S", "HNO2", "NH4NO3", "NH4HSO4", "NH2OH"));

  /**
   * Calculates the bubble point pressure of a pure component.
   *
   * @param fluid empty fluid at the wanted temperature and a start pressure
   * @param name component name
   * @param mixingRule mixing rule number
   * @return vapour pressure in bara
   * @throws Exception if the calculation fails
   */
  private static double vapourPressure(SystemInterface fluid, String name, int mixingRule) throws Exception {
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule(mixingRule);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    return fluid.getPressure();
  }

  /**
   * No neutral substance has the SRK-CPA parameters of another one, except the named rows.
   *
   * @throws Exception if the database cannot be read
   */
  @Test
  void parametersAreNotCopiedBetweenSubstances() throws Exception {
    Set<String> seen = new HashSet<>();
    List<String> copies = new ArrayList<>();
    int rows = 0;
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet row = database
            .getResultSet("SELECT NAME,ACPA_SRK,BCPA_SRK,MCPA_SRK FROM COMP WHERE COMPTYPE<>'ion' ORDER BY ID")) {
      while (row.next()) {
        String name = row.getString(1);
        // Two names in the file are damaged and hold characters outside ASCII. They belong to the acetic acid group.
        boolean readable = name.chars().allMatch(character -> character < 128);
        if (row.getDouble(2) == 0.0 || KNOWN_SHARED.contains(name) || !readable) {
          continue;
        }
        rows++;
        if (!seen.add(row.getDouble(2) + "/" + row.getDouble(3) + "/" + row.getDouble(4))) {
          copies.add(name);
        }
      }
    }
    assertTrue(rows > 25, "too few components with CPA parameters: " + rows);
    assertTrue(copies.isEmpty(), "components with the CPA parameters of another substance: " + copies);
  }

  /**
   * At its normal boiling point a pure component has a vapour pressure of 1.013 bara. This reference does not depend on
   * the critical data in the database. With the copied parameters these components were wrong by a factor of 4 to 33,
   * and COS stopped with an error.
   *
   * @param name component name
   * @param boilingPoint normal boiling point in K
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"ethylene,169.4", "cumene,425.6", "acetic acid,391.0", "formic acid,373.8", "R134a,247.1", "N2O,184.7",
      "nitric acid,356.0", "COS,222.9", "1-pentene,303.1", "mesitylene,437.9", "butylbenzene,456.5"})
  void vapourPressureIsRightAtTheNormalBoilingPoint(String name, double boilingPoint) throws Exception {
    assertEquals(1.013, vapourPressure(new SystemSrkCPAstatoil(boilingPoint, 1.0), name, 10), 0.10);
  }

  /**
   * SRK-CPA equals SRK for a component without CPA parameters.
   *
   * @param name component name
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @ValueSource(strings = {"COS", "nC25", "propene", "SF6", "1,2,4-trimethylbenzene", "hydrochloric acid"})
  void zeroParametersGiveTheSrkResult(String name) throws Exception {
    SystemInterface probe = new SystemSrkEos(300.0, 1.0);
    probe.addComponent(name, 1.0);
    ComponentInterface component = probe.getComponent(0);
    double temperature = 0.7 * component.getTC();
    double start = 0.8 * component.getPC() * Math.pow(10.0, -1.0 - component.getAcentricFactor());
    double srk = vapourPressure(new SystemSrkEos(temperature, start), name, 2);
    assertEquals(srk, vapourPressure(new SystemSrkCPAstatoil(temperature, start), name, 10), 1.0e-4 * srk);
  }

  /**
   * PR-CPA had the same copies of water.
   *
   * @throws Exception if the calculation fails
   */
  @Test
  void prCpaVapourPressureOfCumeneIsRight() throws Exception {
    assertEquals(1.013, vapourPressure(new SystemPrCPA(425.6, 1.0), "cumene", 10), 0.10);
  }

  /**
   * Components that have their own CPA parameters keep them, and ethanol with water in PR-CPA keeps its hydrogen bonds.
   *
   * @throws Exception if the calculation fails
   */
  @Test
  void fittedParametersAreKept() throws Exception {
    assertEquals(1.013, vapourPressure(new SystemSrkCPAstatoil(373.15, 1.0), "water", 10), 0.03);
    assertEquals(1.013, vapourPressure(new SystemSrkCPAstatoil(561.5, 1.0), "TEG", 10), 0.15);
    assertEquals(1.013, vapourPressure(new SystemSrkCPAstatoil(518.0, 1.0), "DEG", 10), 0.05);
    SystemInterface azeotrope = new SystemPrCPA(351.3, 1.0);
    azeotrope.addComponent("ethanol", 0.894);
    azeotrope.addComponent("water", 0.106);
    azeotrope.setMixingRule(10);
    new ThermodynamicOperations(azeotrope).bubblePointPressureFlash(false);
    assertEquals(1.013, azeotrope.getPressure(), 0.05);
  }

  /**
   * Gas, aromatic oil and water give three phases, and the aromatic does not dissolve in the water.
   *
   * @param name hydrocarbon that had the parameters of another substance
   */
  @ParameterizedTest
  @ValueSource(strings = {"1,2,4-trimethylbenzene", "nC25", "cumene"})
  void oilAndWaterSplit(String name) {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 5.0);
    fluid.addComponent("methane", 0.4);
    fluid.addComponent(name, 0.2);
    fluid.addComponent("water", 0.4);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(3, fluid.getNumberOfPhases());
    assertTrue(fluid.hasPhaseType("oil"));
    assertTrue(fluid.getPhase("aqueous").getComponent(name).getx() < 1.0e-4);
  }

  /**
   * These rows had the critical temperature and CPA parameters of acetic acid. NO, for example, had a critical
   * temperature of 631 K in place of 180 K, and was dissolved in liquid CO2 as a heavy component.
   *
   * @param name component name
   * @param criticalTemperature critical temperature in K
   * @param boilingPoint normal boiling point in K
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"NO, 180.0, 121.41", "SO3, 491.0, 317.65", "HCN, 456.8, 298.78", "CS2, 552.0, 319.35",
      "CH2O, 408.0, 254.05", "N2H4, 653.0, 386.70", "C2H4O, 468.92, 283.66", "C2H4, 282.35, 169.38"})
  void smallMoleculesHaveTheirOwnCriticalTemperature(String name, double criticalTemperature, double boilingPoint)
      throws Exception {
    SystemInterface srk = new SystemSrkEos(boilingPoint, 1.0);
    double srkPressure = vapourPressure(srk, name, 2);
    assertEquals(criticalTemperature, srk.getComponent(name).getTC(), 0.01);
    assertEquals(1.013, srkPressure, 0.25);
    assertEquals(srkPressure, vapourPressure(new SystemSrkCPAstatoil(boilingPoint, 1.0), name, 10), 0.01);
  }

  /** A trace of NO must not condense out of CO2 gas, and it collects in the gas above liquid CO2. */
  @Test
  void nitricOxideIsMoreVolatileThanCarbonDioxide() {
    // The gas is just above its dew point. 100 ppm NO gave a liquid phase here before.
    assertEquals(1, carbonDioxideWithTraceOfNitricOxide(20.0).getNumberOfPhases());
    SystemInterface fluid = carbonDioxideWithTraceOfNitricOxide(26.0);
    assertEquals(2, fluid.getNumberOfPhases());
    double gas = fluid.getPhase(0).getComponent("NO").getx();
    double liquid = fluid.getPhase(1).getComponent("NO").getx();
    assertTrue(gas > 2.0 * liquid, "NO in the gas " + gas + ", in the liquid " + liquid);
  }

  /**
   * Flashes CO2 with 5 % nitrogen and 100 ppm NO at -20 °C.
   *
   * @param pressure pressure in bara
   * @return the fluid after the flash
   */
  private static SystemInterface carbonDioxideWithTraceOfNitricOxide(double pressure) {
    SystemInterface fluid = new SystemSrkEos(253.15, pressure);
    fluid.addComponent("CO2", 0.95);
    fluid.addComponent("nitrogen", 0.05);
    fluid.addComponent("NO", 1.0e-4);
    fluid.setMixingRule(2);
    new ThermodynamicOperations(fluid).TPflash();
    return fluid;
  }

  /**
   * Checks DEA against the NIST WebBook Antoine correlation (CAS 111-42-2, 464 to 582.4 K).
   * These temperatures were excluded from the three-point pressure fit.
   *
   * @param temperature temperature in K
   * @throws Exception if the bubble point calculation fails
   */
  @ParameterizedTest
  @ValueSource(doubles = {470.0, 490.0, 510.0, 530.0, 550.0, 570.0})
  void deaVapourPressureFollowsAntoine(double temperature) throws Exception {
    double pressure = Math.pow(10.0, 5.26458 - 2328.56 / (temperature - 98.751));
    assertEquals(pressure, vapourPressure(new SystemSrkEos(temperature, pressure), "DEA", 2), 0.03 * pressure);
    assertEquals(pressure, vapourPressure(new SystemSrkCPAstatoil(temperature, pressure), "DEA", 10), 0.03 * pressure);
  }

  /**
   * Pure acetone, MEA and DEA against their reference equations of state. Acetone had the acentric factor and CPA set
   * of methanol, MEA had the CPA set of the twice as large MDEA, and DEA had the critical data of ethanol. The SRK
   * vapour pressure of DEA at 323 K was 22,000 times too high, and CPA with DEA stopped with an index error.
   *
   * @param name component name
   * @param temperature temperature in K
   * @param pressure reference vapour pressure in bara
   * @param density reference density of the saturated liquid in kg/m3
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"acetone, 273.15, 0.09299, 812.2", "acetone, 329.22, 1.0131, 749.0", "acetone, 423.15, 11.423, 619.2",
      "MEA, 303.15, 8.587E-4, 1008.4", "MEA, 353.15, 0.023828, 967.7", "MEA, 443.56, 1.0131, 885.6",
      "DEA, 323.15, 1.283E-5, 1077.2", "DEA, 400.0, 3.686E-3, 1022.3", "DEA, 541.23, 1.0131, 905.4"})
  void acetoneAndAminesFollowTheirReferenceEquations(String name, double temperature, double pressure, double density)
      throws Exception {
    double calculated = vapourPressure(new SystemSrkCPAstatoil(temperature, 0.9 * pressure), name, 10);
    assertEquals(pressure, calculated, 0.015 * pressure);

    SystemInterface liquid = new SystemSrkCPAstatoil(temperature, 1.5 * pressure);
    liquid.addComponent(name, 1.0);
    liquid.setMixingRule(10);
    new ThermodynamicOperations(liquid).TPflash();
    assertEquals(density, liquid.getPhase(0).getDensity(), 0.03 * density);
  }

  /**
   * SRK, PR and PR-CPA use the critical data of the row. They must give the boiling point too.
   *
   * @param name component name
   * @param boilingPoint normal boiling point in K
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"acetone, 329.22", "MEA, 443.56", "DEA, 541.23"})
  void cubicEquationsGiveTheBoilingPointOfAcetoneAndAmines(String name, double boilingPoint) throws Exception {
    assertEquals(1.013, vapourPressure(new SystemSrkEos(boilingPoint, 1.0), name, 2), 0.05);
    assertEquals(1.013, vapourPressure(new SystemPrEos(boilingPoint, 1.0), name, 2), 0.12);
    assertEquals(1.013, vapourPressure(new SystemPrCPA(boilingPoint, 1.0), name, 10), 0.12);
  }

  /**
   * Total pressure above MEA and water, measured by Belabbaci et al. (2009), doi:10.1021/je800530u. The binary
   * interaction parameter was adjusted to these data. Before, the pressure at 0.27 mole fraction was 1.9 times too
   * high.
   *
   * @param moleFraction liquid mole fraction of MEA
   * @param temperature temperature in K
   * @param pressure measured pressure in kPa
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"0.0527, 303.15, 3.9488", "0.119, 303.15, 3.6387", "0.274, 303.15, 2.6291", "0.119, 343.15, 26.9824",
      "0.2023, 343.15, 23.6113", "0.3759, 343.15, 15.7391"})
  void vapourPressureOfWaterAndMeaIsRight(double moleFraction, double temperature, double pressure) throws Exception {
    SystemInterface fluid = bubblePoint("MEA", moleFraction, temperature, pressure / 100.0);
    assertEquals(pressure, 100.0 * fluid.getPressure(), 0.10 * pressure);
  }

  /**
   * MEA in the gas above its solution in water, measured by Kim et al. (2008), doi:10.1021/je800290k. These data were
   * not used in the fit. The calculated content was about 14 times too low before.
   *
   * @param moleFraction liquid mole fraction of MEA
   * @param temperature temperature in K
   * @param gasFraction measured mole fraction of MEA in the gas
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"0.3966, 333.23, 0.0192", "0.4190, 353.11, 0.0301", "0.4310, 373.13, 0.0490"})
  void meaInTheGasAboveWaterHasTheRightSize(double moleFraction, double temperature, double gasFraction)
      throws Exception {
    double calculated = bubblePoint("MEA", moleFraction, temperature, 0.3).getPhase(0).getComponent("MEA").getx();
    assertTrue(calculated > gasFraction / 1.5 && calculated < gasFraction * 1.5, "MEA in the gas " + calculated);
  }

  /**
   * Acetone, MEA and DEA mix with water in all proportions. DEA had an interaction parameter of 1 with water, which
   * removes the attraction between the two.
   *
   * @param name component name
   */
  @ParameterizedTest
  @ValueSource(strings = {"acetone", "MEA", "DEA"})
  void acetoneAndAminesMixWithWater(String name) {
    for (double moleFraction : new double[] {0.02, 0.1, 0.3, 0.5, 0.8}) {
      SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 5.0);
      fluid.addComponent(name, moleFraction);
      fluid.addComponent("water", 1.0 - moleFraction);
      fluid.setMixingRule(10);
      fluid.setMultiPhaseCheck(true);
      new ThermodynamicOperations(fluid).TPflash();
      assertEquals(1, fluid.getNumberOfPhases(), name + " at mole fraction " + moleFraction);
    }
  }

  /**
   * Calculates the bubble point of a component in water with SRK-CPA.
   *
   * @param name component name
   * @param moleFraction liquid mole fraction of the component
   * @param temperature temperature in K
   * @param startPressure start pressure in bara
   * @return the fluid at its bubble point, with the gas as phase 0
   * @throws Exception if the calculation fails
   */
  private static SystemInterface bubblePoint(String name, double moleFraction, double temperature, double startPressure)
      throws Exception {
    SystemInterface fluid = new SystemSrkCPAstatoil(temperature, startPressure);
    fluid.addComponent(name, moleFraction);
    fluid.addComponent("water", 1.0 - moleFraction);
    fluid.setMixingRule(10);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    return fluid;
  }

  /**
   * The extended database had the CPA set of water for about 76,000 components. The standard components and components
   * with their own values, such as glucose, are not changed.
   *
   * @throws Exception if the calculation fails
   */
  @Test
  void extendedDatabaseHasNoCopiesOfWater() throws Exception {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      try (NeqSimDataBase database = new NeqSimDataBase();
          ResultSet row = database
              .getResultSet("SELECT COUNT(*) FROM COMP WHERE CAST(BCPA_SRK AS DOUBLE)=1.4515 AND COMPTYPE<>'ion'")) {
        assertTrue(row.next());
        assertTrue(row.getInt(1) <= 4, "rows with the CPA parameters of water: " + row.getInt(1));
      }
      SystemInterface fluid = new SystemSrkCPAstatoil(300.0, 1.0);
      fluid.addComponent("glucose", 1.0);
      fluid.addComponent("water", 1.0);
      assertTrue(fluid.getComponent("glucose").getNumberOfAssociationSites() > 0);
      assertEquals(4, fluid.getComponent("water").getNumberOfAssociationSites());
      // Normal boiling point of 1-decene
      assertEquals(1.013, vapourPressure(new SystemSrkCPAstatoil(443.7, 1.0), "1-decene", 10), 0.10);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }
}
