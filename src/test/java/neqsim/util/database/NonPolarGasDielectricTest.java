package neqsim.util.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.util.zip.GZIPInputStream;
import org.h2.tools.Csv;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.component.ComponentSrk;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;

/**
 * Guards the dielectric data used by the electrolyte equations of state.
 *
 * <p>
 * Oxygen, nitrogen, n-butane and ammonia once carried a corrupted copy of the water polynomial, and the light olefins
 * carried coefficients that were not dielectric data, giving relative permittivities of 1e5 to 1e7. A trace of such a
 * component dominated the solvent permittivity of brine, its aqueous fugacity coefficient fell to about 1e-85 and the
 * restored-ion phase split cycled without converging.
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class NonPolarGasDielectricTest {
  /**
   * The repaired components use the constant permittivity of the other light gases in both database modes.
   *
   * @param extended whether the extended component database is loaded
   */
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void lightNonPolarGasesUseTheLightGasPermittivity(boolean extended) {
    try {
      NeqSimDataBase.useExtendedComponentDatabase(extended);
      for (String name : new String[] {"oxygen", "nitrogen", "i-butane", "n-butane", "nbutanePVTsim", "ethylene",
          "propene", "cis-butene", "trans-butene", "iso-butene"}) {
        ComponentSrk component = new ComponentSrk(name, 1.0, 1.0, 0);
        for (double temperature : new double[] {250.0, 273.15, 298.15, 350.0}) {
          assertEquals(2.0, component.getDielectricConstant(temperature), 0.0, name);
          assertEquals(0.0, component.getDielectricConstantdT(temperature), 0.0, name);
          assertEquals(0.0, component.getDielectricConstantdTdT(temperature), 0.0, name);
        }
      }
      for (String name : new String[] {"hydrogen", "para-hydrogen", "ortho-hydrogen"}) {
        assertEquals(1.228, new ComponentSrk(name, 1.0, 1.0, 0).getDielectricConstant(298.15), 0.0, name);
      }
      assertEquals(1.50, new ComponentSrk("argon", 1.0, 1.0, 0).getDielectricConstant(298.15), 0.0);
      assertEquals(1.05, new ComponentSrk("helium", 1.0, 1.0, 0).getDielectricConstant(298.15), 0.0);
      // Liquid ammonia: 22.4 at 239.8 K and 16.9 at 298.15 K.
      ComponentSrk ammonia = new ComponentSrk("ammonia", 1.0, 1.0, 0);
      assertEquals(22.4, ammonia.getDielectricConstant(239.8), 0.01);
      assertEquals(16.9, ammonia.getDielectricConstant(298.15), 0.01);
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }

  /**
   * Every component with a dielectric correlation gives a screening-plausible permittivity at 298.15 K.
   *
   * <p>
   * The limits 1 and 1000 are those of the community dielectric component audit. Ions have no correlation and are
   * skipped.
   * </p>
   *
   * @param resource component table on the class path
   * @throws Exception if the table cannot be read
   */
  @ParameterizedTest
  @ValueSource(strings = {"data/COMP.csv", "data/COMP_EXT.csv.gz"})
  void everyCorrelationIsPlausibleAtRoomTemperature(String resource) throws Exception {
    double temperature = 298.15;
    InputStream stream = getClass().getClassLoader().getResourceAsStream(resource);
    assertNotNull(stream, resource);
    if (resource.endsWith(".gz")) {
      try {
        stream = new GZIPInputStream(stream);
      } catch (Exception ex) {
        stream.close();
        throw ex;
      }
    }
    int checked = 0;
    try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
        ResultSet rows = new Csv().read(reader, null)) {
      while (rows.next()) {
        double[] p = new double[5];
        boolean defined = false;
        for (int i = 0; i < p.length; i++) {
          String value = rows.getString("DIELECTRICPARAMETER" + (i + 1));
          p[i] = value == null || value.trim().isEmpty() ? 0.0 : Double.parseDouble(value);
          defined |= p[i] != 0.0;
        }
        if (!defined) {
          continue;
        }
        double epsilon = p[0] + p[1] / temperature + p[2] * temperature + p[3] * temperature * temperature
            + p[4] * Math.pow(temperature, 3.0);
        assertTrue(epsilon >= 1.0 && epsilon <= 1000.0, rows.getString("NAME") + " in " + resource + ": " + epsilon);
        checked++;
      }
    }
    assertTrue(checked > 100, resource);
  }

  /**
   * A dissolved gas in brine keeps a concentration-independent fugacity coefficient at infinite dilution.
   *
   * @param gas component name
   */
  @ParameterizedTest
  @ValueSource(strings = {"n-butane", "nitrogen", "propane"})
  void traceGasFugacityInBrineIsFiniteAndDiluteLimited(String gas) {
    double dilute = aqueousLnFugacityCoefficient(gas, 1.0e-8);
    double trace = aqueousLnFugacityCoefficient(gas, 1.0e-5);
    assertEquals(dilute, trace, 0.05, gas);
    assertEquals(aqueousLnFugacityCoefficient(gas, 0.0), dilute, 1.0, gas);
  }

  /**
   * Returns the natural logarithm of a gas fugacity coefficient in a 3.5 wt% NaCl aqueous phase at 273 K and 100 bara.
   *
   * @param gas component name
   * @param moleFraction amount of the gas
   * @return ln fugacity coefficient of the gas; salt-free when {@code moleFraction} is zero
   */
  private static double aqueousLnFugacityCoefficient(String gas, double moleFraction) {
    SystemInterface fluid = new SystemElectrolyteCPAstatoil(273.0, 100.0);
    fluid.addComponent("methane", 0.003);
    fluid.addComponent("water", 0.975);
    fluid.addComponent(gas, moleFraction > 0.0 ? moleFraction : 1.0e-6);
    if (moleFraction > 0.0) {
      fluid.addComponent("Na+", 0.0109);
      fluid.addComponent("Cl-", 0.0109);
    }
    fluid.setMixingRule(10);
    fluid.setMaxNumberOfPhases(1);
    fluid.setNumberOfPhases(1);
    fluid.setForcePhaseTypes(true);
    fluid.setPhaseType(0, PhaseType.AQUEOUS);
    fluid.init(0);
    fluid.init(1);
    return Math.log(fluid.getPhase(0).getComponent(gas).getFugacityCoefficient());
  }
}
