package neqsim.thermo.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.util.database.NeqSimDataBase;

/**
 * Checks the ideal gas heat capacity in the component database (NeqSim-Colab issue 843).
 *
 * @author Even Solbraa
 * @version 1.0
 */
class IdealGasHeatCapacityDataTest {
  /**
   * Neutral rows without heat capacity: the template row for petroleum fractions, and a solid acid without gas data.
   */
  private static final List<String> WITHOUT_DATA = Arrays.asList("default", "NH2SO3H");

  /** Column separator; some names contain a comma and stand in quotes. */
  private static final Pattern COMMA_OUTSIDE_QUOTES = Pattern.compile(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");

  /**
   * Creates a flashed fluid with one or more components.
   *
   * @param cpa true for CPA, false for SRK
   * @param temperatureC temperature in Celsius
   * @param namesAndMoles component names and moles in turn
   * @return fluid with physical properties
   */
  private static SystemInterface fluid(boolean cpa, double temperatureC, Object... namesAndMoles) {
    SystemInterface fluid = cpa ? new SystemSrkCPAstatoil(temperatureC + 273.15, 5.0)
        : new SystemSrkEos(temperatureC + 273.15, 5.0);
    for (int i = 0; i < namesAndMoles.length; i += 2) {
      fluid.addComponent((String) namesAndMoles[i], (Double) namesAndMoles[i + 1]);
    }
    fluid.setMixingRule(cpa ? 10 : 2);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * No neutral row may have five zeros, since all duties with that component are then too low.
   *
   * @throws IOException if the database cannot be read
   */
  @Test
  void everyNeutralComponentHasHeatCapacity() throws IOException {
    List<String> missing = new ArrayList<>();
    int rows = 0;
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(
        Component.class.getClassLoader().getResourceAsStream("data/COMP.csv"), StandardCharsets.UTF_8))) {
      List<String> header = Arrays.asList(reader.readLine().replace("\"", "").split(","));
      int first = header.indexOf("CPA");
      for (String line = reader.readLine(); line != null; line = reader.readLine()) {
        String[] fields = COMMA_OUTSIDE_QUOTES.split(line.trim(), -1);
        for (int i = 0; i < fields.length; i++) {
          fields[i] = fields[i].replace("\"", "");
        }
        String name = fields[header.indexOf("NAME")];
        boolean ion = Arrays.asList("ion", "salt", "ice").contains(fields[header.indexOf("COMPTYPE")])
            || Double.parseDouble(fields[header.indexOf("IONICCHARGE")]) != 0.0;
        boolean allZero = Arrays.stream(fields, first, first + 5).allMatch(value -> Double.parseDouble(value) == 0.0);
        if (!ion && allZero && !WITHOUT_DATA.contains(name)) {
          missing.add(name);
        }
        rows++;
      }
    }
    assertTrue(rows > 300, "Read only " + rows + " rows");
    assertTrue(missing.isEmpty(), "No ideal gas heat capacity: " + missing);
  }

  /**
   * The polynomials follow the reference values for the ideal gas.
   *
   * @param name component name
   * @param at298 reference at 298.15 K in J/molK
   * @param at600 reference at 600 K in J/molK
   */
  @ParameterizedTest
  @CsvSource({"COS, 41.50, 51.25", "SF6, 96.96, 136.07", "H2O2, 43.12, 55.69", "MEA, 83.81, 135.84",
      "DEA, 168.43, 299.61", "3-m-C5, 140.1, 248.9", "3-M-C6, 163.58, 289.50", "3-E-C6, 189.61, 328.31",
      "234-TM-C5, 191.58, 334.39", "11-DM-cy-C5, 133.70, 261.08", "3-M-C8, 209.12, 368.44", "2.2-DM-C7, 211.60, 374.42",
      "2.6-DM-C7, 209.77, 371.53", "o-E-toluene, 154.70, 273.05", "nC5-Benzene, 196.48, 356.16",
      "nC10-Benzene, 309.74, 553.91", "nC10-cy-C5, 340.49, 587.76", "nC14-cy-C5, 443.61, 751.37"})
  void idealGasValueFollowsReference(String name, double at298, double at600) {
    ComponentInterface component = fluid(false, 25.0, name, 1.0).getPhase(0).getComponent(0);
    assertEquals(at298, component.getCp0(298.15), 0.02 * at298);
    assertEquals(at600, component.getCp0(600.0), 0.02 * at600);
    double previous = 0.0;
    for (double temperature = 200.0; temperature <= 1200.0; temperature += 50.0) {
      assertTrue(component.getCp0(temperature) > previous, name + " does not rise at " + temperature + " K");
      previous = component.getCp0(temperature);
    }
  }

  /**
   * The liquid at 40 °C is near the measured heat capacity. The equation of state is the largest part of the error.
   *
   * @param name component name
   * @param cpa true for CPA, false for SRK
   * @param measured measured value in kJ/kgK
   * @param tolerance relative tolerance
   */
  @ParameterizedTest
  @CsvSource({"MDEA, true, 2.34, 0.05", "MEA, true, 2.77, 0.05", "DEA, false, 2.51, 0.05", "DEA, true, 2.51, 0.05",
      "3-M-C6, false, 2.21, 0.05", "234-TM-C5, false, 2.17, 0.05", "2.2-DM-C7, false, 2.21, 0.05"})
  void liquidHeatCapacityIsNearMeasuredValue(String name, boolean cpa, double measured, double tolerance) {
    assertEquals(measured, fluid(cpa, 40.0, name, 1.0).getCp("kJ/kgK"), tolerance * measured);
  }

  /** The measured value is 95.1 J/molK, which is 3.46 kJ/kgK. The model gave 2.77 without data for the amines. */
  @Test
  void amineBlendIsNearMeasuredValue() {
    double cp = fluid(true, 30.05, "MDEA", 0.08, "Piperazine", 0.02, "water", 0.90).getCp("kJ/kgK");
    assertEquals(3.46, cp, 0.05 * 3.46);
  }

  /** Copies with another name give the same ideal gas heat capacity as the normal component. */
  @Test
  void copiesHaveTheValuesOfTheNormalComponent() {
    String[][] copies = {{"methanolPVTsim", "methanol"}, {"ethanolPVTsim", "ethanol"}, {"propanePVTsim", "propane"},
        {"nbutanePVTsim", "n-butane"}, {"MEGPVTsim18", "MEG"}, {"MEGPVTsim19", "MEG"}};
    for (String[] copy : copies) {
      SystemInterface pair = new SystemSrkEos(298.15, 1.0);
      pair.addComponent(copy[0], 1.0);
      pair.addComponent(copy[1], 1.0);
      assertEquals(pair.getComponent(1).getCp0(350.0), pair.getComponent(0).getCp0(350.0), 1.0e-9, copy[0]);
    }
  }

  /** The extended database gives the same values for amines and their ions. */
  @Test
  void extendedDatabaseHasTheSameValues() {
    NeqSimDataBase.useExtendedComponentDatabase(true);
    try {
      amineIonsHaveTheValuesOfTheirAmine();
    } finally {
      NeqSimDataBase.useExtendedComponentDatabase(false);
    }
  }

  /** The protonated amine must carry the same sensible heat, or the reaction heat would change with temperature. */
  @Test
  void amineIonsHaveTheValuesOfTheirAmine() {
    String[][] ions = {{"MDEA+", "MDEA"}, {"MEA+", "MEA"}, {"MEACOO-", "MEA"}, {"DEA+", "DEA"}, {"DEACOO-", "DEA"},
        {"Piperazine+", "Piperazine"}, {"PZCOO-", "Piperazine"}};
    for (String[] ion : ions) {
      SystemInterface pair = new SystemSrkEos(298.15, 1.0);
      pair.addComponent(ion[0], 1.0);
      pair.addComponent(ion[1], 1.0);
      assertEquals(pair.getComponent(1).getHID(383.15), pair.getComponent(0).getHID(383.15), 1.0e-6, ion[0]);
      assertTrue(pair.getComponent(1).getHID(383.15) > 1000.0, ion[1]);
    }
  }
}
