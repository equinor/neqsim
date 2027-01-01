package neqsim.physicalproperties.interfaceproperties.surfacetension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * Checks that the parachors in the component database belong to the component, for the cubic and the CPA models, and
 * that a missing parachor is reported.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class ParachorDatabaseTest {
  /**
   * Calculates the surface tension of a pure component at its bubble point.
   *
   * @param fluid empty fluid at the wanted temperature
   * @param name component name
   * @param mixingRule mixing rule number
   * @return surface tension in mN/m
   * @throws Exception if the calculation fails
   */
  private static double pureTension(SystemInterface fluid, String name, int mixingRule) throws Exception {
    fluid.addComponent(name, 1.0);
    fluid.setMixingRule(mixingRule);
    new ThermodynamicOperations(fluid).bubblePointPressureFlash(false);
    fluid.initProperties();
    return fluid.getInterfacialTension(0, 1) * 1000.0;
  }

  /**
   * Calculates the gas-liquid surface tension of a mixture at 40 °C and 60 bara.
   *
   * @param fluid empty fluid
   * @param mixingRule mixing rule number
   * @param composition component names and mole amounts, alternating
   * @return surface tension in mN/m
   */
  private static double mixtureTension(SystemInterface fluid, int mixingRule, Object... composition) {
    for (int i = 0; i < composition.length; i += 2) {
      fluid.addComponent((String) composition[i], ((Number) composition[i + 1]).doubleValue());
    }
    fluid.setMixingRule(mixingRule);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(2, fluid.getNumberOfPhases());
    return fluid.getInterfacialTension(0, 1) * 1000.0;
  }

  /**
   * Counts rows of the component table.
   *
   * @param condition SQL condition
   * @return number of rows
   * @throws Exception if the database cannot be read
   */
  private static int count(String condition) throws Exception {
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet row = database.getResultSet("SELECT COUNT(*) FROM COMP WHERE " + condition)) {
      assertTrue(row.next());
      return row.getInt(1);
    }
  }

  /**
   * SRK against measured surface tension (Jasper 1972, or the reference correlation in CoolProp 8.2.0).
   *
   * @param name component name
   * @param temperature temperature in kelvin
   * @param expected surface tension in mN/m
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"M-cy-C6,298.15,23.29", "224-TM-C5,298.15,18.33", "23-DM-C5,298.15,19.47", "33-DM-C5,298.15,19.10",
      "ethylcyclohexane,298.15,25.15", "propylbenzene,298.15,28.44", "nC6-Benzene,298.15,29.87", "nC15,298.15,26.64",
      "c-C4,298.15,19.42", "naphthalene,298.15,40.91", "cis-butene,298.15,14.04", "iso-butene,298.15,11.73",
      "MDEA,303.15,38.74", "MEA,298.15,48.32", "DEG,298.15,44.80", "acetone,298.15,22.71", "SO2,298.15,21.65",
      "R134a,280.66,10.38", "neon,33.37,2.81"})
  void srkSurfaceTensionIsRight(String name, double temperature, double expected) throws Exception {
    assertEquals(expected, pureTension(new SystemSrkEos(temperature, 1.0), name, 2), 0.30 * expected);
  }

  /**
   * SRK-CPA against measured surface tension.
   *
   * @param name component name
   * @param temperature temperature in kelvin
   * @param expected surface tension in mN/m
   * @throws Exception if the calculation fails
   */
  @ParameterizedTest
  @CsvSource({"toluene,298.15,27.91", "hydrogen,24.85825,1.149", "argon,113.01525,6.541", "oxygen,115.949542,7.030",
      "CO,99.644921,5.789", "ethylene,211.7625,9.421", "propene,273.158252,10.177", "ethanol,298.15,21.88",
      "1-propanol,298.15,23.32", "i-propanol,298.15,20.93", "DEG,298.15,44.80", "MDEA,303.15,38.74",
      "ammonia,298.15,20.49", "CS2,298.15,31.58"})
  void cpaSurfaceTensionIsRight(String name, double temperature, double expected) throws Exception {
    assertEquals(expected, pureTension(new SystemSrkCPAstatoil(temperature, 1.0), name, 10), 0.30 * expected);
  }

  /** The cubic and the CPA model must not disagree by several times for the same hydrocarbon mixture. */
  @Test
  void modelsAgreeForMixtures() {
    Object[] refinery = {"methane", 0.6, "hydrogen", 0.2, "toluene", 0.3};
    double srk = mixtureTension(new SystemSrkEos(313.15, 60.0), 2, refinery);
    double cpa = mixtureTension(new SystemSrkCPAstatoil(313.15, 60.0), 10, refinery);
    assertEquals(srk, cpa, 0.15 * srk);
    // It was 0.06 mN/m for methane over methylcyclohexane.
    assertTrue(mixtureTension(new SystemSrkEos(313.15, 60.0), 2, "methane", 0.6, "M-cy-C6", 0.3) > 10.0);
  }

  /** The placeholder values must not come back in rows of neutral components. */
  @Test
  void neutralComponentsHaveNoPlaceholders() throws Exception {
    // Ions and salts still hold placeholders.
    String neutral = "COMPTYPE NOT IN ('ion','salt') AND NAME NOT LIKE '%-' AND NAME NOT LIKE '%+' AND NAME<>'default' ";
    assertTrue(count(neutral) > 250, "the query must find the neutral rows");
    for (String column : new String[] {"PARACHOR", "PARACHOR_CPA"}) {
      String value = "AND CAST(" + column + " AS DOUBLE)";
      assertEquals(0, count(neutral + value + "=207.0"), column);
      assertEquals(0, count(neutral + value + "=77.3 AND NAME<>'methane'"), column);
      assertEquals(0, count(neutral + value + "=80.1 AND NAME<>'H2S'"), column);
      assertEquals(0, count(neutral + value + " BETWEEN 52.4 AND 52.9 AND NAME NOT IN ('water','seawater','ice')"),
          column);
    }
    // A component is unknown for both models or for none.
    String unknownInOneColumn = "AND (CAST(PARACHOR AS DOUBLE)=0) <> (CAST(PARACHOR_CPA AS DOUBLE)=0)";
    assertEquals(0, count(neutral + unknownInOneColumn));
  }

  /** Extended rows that held the parachor of water are read as unknown, and water keeps its value. */
  @Test
  void extendedDatabaseHasNoParachorOfWater() throws Exception {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      assertEquals(0, count("COMPTYPE<>'ion' AND PARACHOR='52.8786226' AND NAME NOT IN ('water','seawater','ice')"));
      assertTrue(count("NAME='water' AND PARACHOR='52.8786226'") > 0);
      assertTrue(count("NAME='1-decene' AND CAST(PARACHOR AS DOUBLE)=0") > 0);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }

  /** The warning names the component, comes once, and is left out for a trace amount. */
  @Test
  void missingParachorIsReportedOnce() {
    List<String> messages = new ArrayList<String>();
    AbstractAppender appender = new AbstractAppender("parachor", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        messages.add(event.getMessage().getFormattedMessage());
      }
    };
    appender.start();
    Logger logger = (Logger) LogManager.getLogger(ParachorSurfaceTension.class);
    Level level = logger.getLevel();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      double trace = tensionWithoutParachor("n-nonane", 1.0e-5);
      assertTrue(trace > 5.0);
      assertEquals(0, messages.size());
      double main = tensionWithoutParachor("n-nonane", 0.3);
      assertTrue(main < trace);
      tensionWithoutParachor("n-nonane", 0.3);
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(level);
    }
    assertEquals(1, messages.size());
    assertTrue(messages.get(0).contains("n-nonane"), messages.get(0));
    assertTrue(messages.get(0).contains("surface tension is incomplete"), messages.get(0));
  }

  /** Omitting a signed contribution can increase the fourth power even at the same equilibrium state. */
  @Test
  void missingHydrogenParachorCanIncreaseTension() {
    SystemInterface fluid = new SystemSrkEos(323.15, 150.0);
    fluid.addComponent("hydrogen", 0.7);
    fluid.addComponent("nC10", 0.3);
    fluid.setMixingRule(2);
    new ThermodynamicOperations(fluid).TPflash();
    assertEquals(2, fluid.getNumberOfPhases());
    fluid.initProperties();

    ParachorSurfaceTension model = new ParachorSurfaceTension(fluid);
    double complete = model.calcSurfaceTension(0, 1);
    assertTrue(complete > 0.0);
    for (int phase = 0; phase < fluid.getNumberOfPhases(); phase++) {
      fluid.getPhase(phase).getComponent("hydrogen").setParachorParameter(0.0);
    }

    double incomplete = model.calcSurfaceTension(0, 1);
    assertTrue(incomplete > complete, "Omitting hydrogen at fixed equilibrium can increase surface tension");
  }

  /**
   * Calculates the surface tension of methane and n-heptane with one more component that has no parachor.
   *
   * @param name component without parachor
   * @param moles amount of that component
   * @return surface tension in mN/m
   */
  private static double tensionWithoutParachor(String name, double moles) {
    SystemInterface fluid = new SystemSrkEos(313.15, 60.0);
    fluid.addComponent("methane", 0.6);
    fluid.addComponent("n-heptane", 0.3);
    fluid.addComponent(name, moles);
    fluid.setMixingRule(2);
    for (int phase = 0; phase < fluid.getMaxNumberOfPhases(); phase++) {
      fluid.getPhase(phase).getComponent(name).setParachorParameter(0.0);
    }
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid.getInterfacialTension(0, 1) * 1000.0;
  }

  /**
   * NeqSim logging is off by default, so the warning needs its own entry in the shipped configuration.
   *
   * @throws IOException if the configuration cannot be read
   */
  @Test
  void warningIsEnabledInShippedConfiguration() throws IOException {
    Properties configuration = new Properties();
    try (InputStream stream = ParachorSurfaceTension.class.getResourceAsStream("/log4j2.properties")) {
      configuration.load(stream);
    }
    assertEquals(ParachorSurfaceTension.class.getName(), configuration.getProperty("logger.parachor.name"));
    assertEquals("WARN", configuration.getProperty("logger.parachor.level"));
  }
}
