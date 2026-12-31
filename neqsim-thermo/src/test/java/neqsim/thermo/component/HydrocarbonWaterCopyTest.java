package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.ResultSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.system.SystemSrkMathiasCopeman;
import neqsim.thermo.system.SystemSrkTwuCoonParamEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * Checks that hydrocarbons do not use the volume shift, parachor and fitted alpha functions of water.
 *
 * <p>
 * The rows of 130 branched, cyclic and unsaturated hydrocarbons were once made from the row of water. The critical data
 * were right, so the phase split looked right, but the liquid density and the surface tension were not.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class HydrocarbonWaterCopyTest {
  /** Rackett factor of water. */
  private static final double WATER_RACKETT = 0.235662374;

  /**
   * Calculates the bubble point of a pure component with all physical properties.
   *
   * @param fluid empty fluid at the wanted temperature and a start pressure
   * @param name component name
   * @return the same fluid at its bubble point
   * @throws Exception if the calculation fails
   */
  private static SystemInterface bubblePoint(SystemInterface fluid, String name) throws Exception {
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule(2);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.initProperties();
    return fluid;
  }

  /**
   * Counts the hydrocarbon rows that satisfy a condition.
   *
   * @param condition SQL condition
   * @return number of rows
   * @throws Exception if the database cannot be read
   */
  private static int countHydrocarbons(String condition) throws Exception {
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet row = database
            .getResultSet("SELECT COUNT(*) FROM COMP WHERE COMPTYPE IN ('HC','GEN') AND " + condition)) {
      assertTrue(row.next());
      return row.getInt(1);
    }
  }

  @Test
  void noHydrocarbonHasTheValuesOfWater() throws Exception {
    assertTrue(countHydrocarbons("NAME<>''") > 200, "the query must find the hydrocarbon rows");
    assertEquals(0, countHydrocarbons("CAST(RACKETZ AS DOUBLE)=" + WATER_RACKETT));
    assertEquals(0, countHydrocarbons("CAST(PARACHOR AS DOUBLE) BETWEEN 52.8 AND 52.9"));
    assertEquals(0, countHydrocarbons("CAST(PARACHOR_CPA AS DOUBLE) BETWEEN 52.4 AND 52.5"));
    assertEquals(0, countHydrocarbons("CAST(MC1 AS DOUBLE)=1.087"));
    assertEquals(0, countHydrocarbons("CAST(TWUCOON1 AS DOUBLE)=0.168272437"));
    // Water itself keeps its values.
    SystemInterface water = new SystemSrkEos(298.15, 1.0);
    water.addComponent("water", 1.0);
    assertEquals(WATER_RACKETT, water.getComponent("water").getRacketZ(), 1.0e-12);
  }

  /**
   * The reference is the liquid density at 15.6 °C in the database, which these rows had right.
   *
   * @param name component name
   * @param expected liquid density in kg/m3
   */
  @ParameterizedTest
  @CsvSource({"1-hexene, 671.7", "1-heptene, 695.6", "2-methyl-2-butene, 666.1", "3-ethylpentane, 701.2",
      "cyclopentene, 776.5", "'1,2,4-trimethylbenzene', 879.7", "cumene, 864.8", "butylbenzene, 863.2",
      "1-methylnaphthalene, 1024.0", "'3,4-dimethylheptane', 762.1", "trans-3-heptene, 701.9"})
  void liquidDensityIsRight(String name, double expected) {
    SystemInterface fluid = new SystemSrkEos(288.71, 5.0);
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule(2);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(expected, fluid.getDensity("kg/m3"), 0.07 * expected);
  }

  /**
   * Compares with measured surface tension at 25 °C (Jasper 1972, linear fits). It was 0.02 to 0.3 mN/m before.
   *
   * @param name component name
   * @param expected surface tension in mN/m
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"1-pentene, 15.45", "1-hexene, 17.90", "1-heptene, 19.80", "2-methyl-2-butene, 16.52",
      "cis-2-pentene, 16.78", "cyclopentene, 22.20", "'1,2,4-trimethylbenzene', 29.20", "mesitylene, 27.55",
      "cumene, 27.69", "butylbenzene, 28.72", "1-methylnaphthalene, 37.62"})
  void surfaceTensionIsRight(String name, double expected) throws Exception {
    SystemInterface fluid = bubblePoint(new SystemSrkEos(298.15, 1.0), name);
    assertEquals(expected, fluid.getInterfacialTension(0, 1) * 1000.0, 0.20 * expected);
  }

  /**
   * Without fitted alpha parameters the models with a fitted alpha function give the same vapour pressure as SRK.
   * Benzene has no Twu-Coon parameters, and its vapour pressure was 5.3 times too high.
   *
   * @param name component name
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @ValueSource(strings = {"cyclopentene", "2-methyl-1-butene", "pentamethylbenzene", "benzene"})
  void alphaFunctionWithoutParametersIsThatOfSrk(String name) throws Exception {
    double srk = bubblePoint(new SystemSrkEos(320.0, 1.0), name).getPressure();
    double twuCoon = bubblePoint(new SystemSrkTwuCoonParamEos(320.0, 1.0), name).getPressure();
    assertEquals(srk, twuCoon, 1.0e-6 * srk);
    if (!"benzene".equals(name)) {
      double mathiasCopeman = bubblePoint(new SystemSrkMathiasCopeman(320.0, 1.0), name).getPressure();
      // The Mathias-Copeman class uses slightly rounded constants for the same function of the acentric factor.
      assertEquals(srk, mathiasCopeman, 2.0e-3 * srk);
    }
  }

  @Test
  void fittedTwuCoonParametersAreStillUsed() throws Exception {
    double srk = bubblePoint(new SystemSrkEos(300.0, 5.0), "propane").getPressure();
    double twuCoon = bubblePoint(new SystemSrkTwuCoonParamEos(300.0, 5.0), "propane").getPressure();
    assertTrue(Math.abs(twuCoon - srk) > 1.0e-4 * srk);
    assertEquals(srk, twuCoon, 0.05 * srk);
  }

  @Test
  void isomerIsCountedAsOil() {
    SystemInterface fluid = new SystemSrkEos(288.71, 5.0);
    fluid.addComponent("3,4-dimethylhexane", 1.0);
    fluid.setMixingRule(2);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertTrue(fluid.getComponent("3,4-dimethylhexane").isHydrocarbon());
    assertTrue(fluid.hasPhaseType("oil"));
    // The viscosity was 1.127 cP, that of water.
    assertTrue(fluid.getPhase(0).getViscosity("cP") < 0.8);
  }

  @Test
  void extendedDatabaseHasNoCopiesOfWater() throws Exception {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      assertEquals(0, countHydrocarbons("CAST(RACKETZ AS DOUBLE)=" + WATER_RACKETT));
      SystemInterface fluid = new SystemSrkEos(288.71, 5.0);
      fluid.addComponent("1-decene", 1.0);
      fluid.addComponent("water", 1.0e-6);
      fluid.setMixingRule(2);
      new ThermodynamicOperations(fluid).TPflash();
      fluid.initProperties();
      assertEquals(745.0, fluid.getDensity("kg/m3"), 0.07 * 745.0);
      assertEquals(WATER_RACKETT, fluid.getComponent("water").getRacketZ(), 1.0e-12);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }
}
