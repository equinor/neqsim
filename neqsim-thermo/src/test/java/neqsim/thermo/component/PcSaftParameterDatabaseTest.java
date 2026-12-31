package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPCSAFT;
import neqsim.thermo.system.SystemPCSAFTa;
import neqsim.thermo.system.SystemSAFTVRMie;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * Checks the PC-SAFT segment parameters in the component database, and that a component without them is refused.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class PcSaftParameterDatabaseTest {
  /**
   * Calculates the density after a TP flash.
   *
   * @param fluid fluid with components, but without a mixing rule
   * @return density in kg/m3
   */
  private static double flashDensity(SystemInterface fluid) {
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid.getDensity("kg/m3");
  }

  /**
   * Creates a pure PC-SAFT fluid.
   *
   * @param name component name
   * @param temperatureC temperature in degrees Celsius
   * @param pressure pressure in bara
   * @return fluid without a mixing rule
   */
  private static SystemInterface pure(String name, double temperatureC, double pressure) {
    SystemInterface fluid = new SystemPCSAFT(273.15 + temperatureC, pressure);
    fluid.addComponent(name, 1.0);
    return fluid;
  }

  /**
   * The density of CO2 agrees with the Span-Wagner equation (CoolProp 7.2) as gas, liquid and dense fluid.
   *
   * @param temperatureC temperature in degrees Celsius
   * @param pressure pressure in bara
   * @param reference reference density in kg/m3
   */
  @ParameterizedTest
  @CsvSource({"25,100,817.6", "-20,50,1044.8", "0,100,974.1", "40,80,277.9", "60,200,723.7", "25,20,39.8"})
  void co2DensityFollowsReferenceEquation(double temperatureC, double pressure, double reference) {
    assertEquals(reference, flashDensity(pure("CO2", temperatureC, pressure)), 0.06 * reference);
  }

  /**
   * The liquid density of components with newly added parameters agrees with reference equations (CoolProp 7.2) at 25
   * degrees Celsius and 20 bara. The value for 1-hexene is a handbook density.
   *
   * @param name component name
   * @param reference reference density in kg/m3
   */
  @ParameterizedTest
  @CsvSource({"propene,509.1", "1-butene,591.3", "o-Xylene,877.4", "p-Xylene,858.2", "chlorine,1396.5", "1-hexene,670"})
  void addedParametersGiveLiquidDensity(String name, double reference) {
    assertEquals(reference, flashDensity(pure(name, 25.0, 20.0)), 0.03 * reference);
  }

  /**
   * No two different substances share all three parameters. Such a pair means that one row was copied from the other.
   *
   * @throws Exception if the database cannot be read
   */
  @Test
  void parametersAreNotCopiedBetweenSubstances() throws Exception {
    List<String> names = new ArrayList<>();
    List<String> casNumbers = new ArrayList<>();
    List<double[]> parameters = new ArrayList<>();
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet row = database.getResultSet("SELECT NAME,CASNUMBER,MSAFT,SIGMASAFT,EPSIKSAFT FROM COMP")) {
      while (row.next()) {
        double[] values = {row.getDouble(3), row.getDouble(4), row.getDouble(5)};
        // The row "default" is a starting point for petroleum cuts and uses the values of i-pentane.
        if (values[0] > 0.0 && !"default".equals(row.getString(1))) {
          names.add(row.getString(1));
          casNumbers.add(row.getString(2));
          parameters.add(values);
        }
      }
    }
    assertTrue(names.size() > 60, "too few components with PC-SAFT parameters: " + names.size());
    List<String> copies = new ArrayList<>();
    for (int i = 0; i < names.size(); i++) {
      for (int j = 0; j < i; j++) {
        if (!casNumbers.get(i).equals(casNumbers.get(j)) && nearlyEqual(parameters.get(i), parameters.get(j))) {
          copies.add(names.get(j) + " = " + names.get(i));
        }
      }
    }
    assertTrue(copies.isEmpty(), "components with the same PC-SAFT parameters: " + copies);
  }

  /**
   * Checks if two parameter sets are the same within 0.5 percent.
   *
   * @param first first parameter set
   * @param second second parameter set
   * @return true if all values agree
   */
  private static boolean nearlyEqual(double[] first, double[] second) {
    for (int i = 0; i < first.length; i++) {
      if (Math.abs(first[i] - second[i]) > 0.005 * second[i]) {
        return false;
      }
    }
    return true;
  }

  /**
   * A component without parameters stops the calculation and is named, both pure and in a mixture.
   *
   * @param name component without PC-SAFT parameters
   */
  @ParameterizedTest
  @ValueSource(strings = {"cumene", "mercury", "COS", "NaCl", "nC27"})
  void missingParametersAreRefused(String name) {
    SystemInterface mixture = pure("n-hexane", 25.0, 10.0);
    mixture.addComponent(name, 0.1);
    SystemInterface associating = new SystemPCSAFTa(298.15, 10.0);
    associating.addComponent("n-hexane", 0.9);
    associating.addComponent(name, 0.1);
    SystemInterface mie = new SystemSAFTVRMie(298.15, 10.0);
    mie.addComponent("n-hexane", 0.9);
    mie.addComponent(name, 0.1);
    assertAll(() -> assertRefused(pure(name, 25.0, 10.0), name), () -> assertRefused(mixture, name),
        () -> assertRefused(associating, name), () -> assertRefused(mie, name));
  }

  /**
   * Checks that a flash stops with a message that names the component.
   *
   * @param fluid fluid to flash
   * @param name component that must be named
   */
  private static void assertRefused(SystemInterface fluid, String name) {
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> flashDensity(fluid));
    assertTrue(error.getMessage().contains("no segment parameters") && error.getMessage().contains(name),
        error.getMessage());
    assertFalse(error.getMessage().contains("n-hexane"), error.getMessage());
  }

  /**
   * One bad parameter is enough to stop the calculation.
   *
   * @param segmentNumber segment number
   * @param energy segment energy in K
   */
  @ParameterizedTest
  @CsvSource({"0,200", "-1,200", "NaN,200", "2.5,0", "2.5,Infinity"})
  void invalidParametersAreRefused(double segmentNumber, double energy) {
    SystemInterface fluid = pure("propane", 25.0, 20.0);
    setParameters(fluid, "propane", segmentNumber, 3.6, energy);
    assertRefused(fluid, "propane");
  }

  /**
   * Parameters set by the user are used. The values for cumene are from Esper et al., Ind. Eng. Chem. Res. 62 (2023)
   * 15300, and the density of cumene at 25 degrees Celsius is 858 kg/m3.
   */
  @Test
  void parametersFromTheUserAreAccepted() {
    SystemInterface fluid = pure("cumene", 25.0, 1.0);
    setParameters(fluid, "cumene", 3.25816, 3.88643, 287.70609);
    assertEquals(858.0, flashDensity(fluid), 0.03 * 858.0);
  }

  /**
   * Sets the segment parameters in every phase.
   *
   * @param fluid fluid to change
   * @param name component name
   * @param segmentNumber segment number
   * @param diameter segment diameter in angstrom
   * @param energy segment energy in K
   */
  private static void setParameters(SystemInterface fluid, String name, double segmentNumber, double diameter,
      double energy) {
    for (int i = 0; i < fluid.getMaxNumberOfPhases(); i++) {
      ComponentInterface component = fluid.getPhase(i).getComponent(name);
      component.setmSAFTi(segmentNumber);
      component.setSigmaSAFTi(diameter * 1.0e-10);
      component.setEpsikSAFT(energy);
    }
  }

  /**
   * A component that is listed with zero moles does not change or stop the calculation.
   */
  @Test
  void componentWithZeroMolesIsAllowed() {
    double expected = flashDensity(pure("n-hexane", 25.0, 10.0));
    SystemInterface fluid = pure("n-hexane", 25.0, 10.0);
    fluid.addComponent("cumene", 0.0);
    assertEquals(expected, flashDensity(fluid), 1.0e-6 * expected);
  }

  /**
   * The extended database has no PC-SAFT parameters of its own, but keeps those of the standard database.
   */
  @Test
  void extendedDatabaseHasOnlyReviewedParameters() {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      assertRefused(pure("1-decene", 25.0, 10.0), "1-decene");
      assertEquals(817.6, flashDensity(pure("CO2", 25.0, 100.0)), 0.06 * 817.6);
      SystemInterface water = pure("water", 25.0, 10.0);
      assertEquals(1.0656, water.getComponent(0).getmSAFTi(), 1.0e-10);
      assertTrue(water.getComponent(0).getAssociationEnergySAFT() > 0.0);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }
}
