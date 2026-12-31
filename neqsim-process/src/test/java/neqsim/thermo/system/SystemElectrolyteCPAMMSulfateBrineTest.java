package neqsim.thermo.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities;
import neqsim.pvtsimulation.flowassurance.ScaleBrineActivities.Model;
import neqsim.thermo.phase.PhaseElectrolyteCPAMM.IonSolventModel;
import neqsim.thermo.util.constants.IonParametersMM;

/**
 * Strontium, barium and sulfate in the short-range form of CPA-MM, and the list of ions without checked parameters
 * (EvenSol/NeqSim-Colab issue 985).
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SystemElectrolyteCPAMMSulfateBrineTest extends neqsim.NeqSimTest {
  private static final double WATER_MOLAR_MASS = 0.01801528;
  private static final double PRESSURE = 1.01325;

  /**
   * Compares with measured osmotic coefficients at 298.15 K: the NBS recommended values for SrCl2 and the isopiestic
   * values tabulated by Goldberg (1981) for Na2SO4. Before the refit SrCl2 gave -0.227 and Na2SO4 1.393 at the highest
   * molality.
   *
   * @param cation cation name
   * @param cations cations per formula unit
   * @param anion anion name
   * @param anions anions per formula unit
   * @param molality salt molality in mol/kg water
   * @param measured measured osmotic coefficient
   */
  @ParameterizedTest
  @CsvSource({"Sr++, 1, Cl-, 2, 0.1, 0.844", "Sr++, 1, Cl-, 2, 1.0, 1.004", "Sr++, 1, Cl-, 2, 2.0, 1.284",
      "Sr++, 1, Cl-, 2, 3.0, 1.616", "Na+, 2, SO4--, 1, 0.098, 0.794", "Na+, 2, SO4--, 1, 0.96, 0.643",
      "Na+, 2, SO4--, 1, 2.009, 0.626", "Na+, 2, SO4--, 1, 3.11, 0.676"})
  void osmoticCoefficientFollowsMeasurements(String cation, int cations, String anion, int anions, double molality,
      double measured) {
    Map<String, Double> brine = brine(cation, cations * molality, anion, anions * molality);
    assertEquals(measured, osmoticCoefficient(Model.ELECTROLYTE_CPA, 298.15, brine), 0.10);
  }

  /**
   * Compares BaCl2 at 298.15 K with the equation of Pitzer and Mayorga (1973). The pitzer.dat row is not used, because
   * its osmotic coefficient falls above 1 mol/kg where the measured one rises.
   */
  @Test
  void bariumChlorideFollowsPitzerAndMayorga() {
    for (double molality : new double[] {0.1, 0.25, 0.5, 1.0, 1.5}) {
      Map<String, Double> brine = brine("Ba++", molality, "Cl-", 2.0 * molality);
      assertEquals(bariumChlorideOsmoticCoefficient(molality), osmoticCoefficient(Model.ELECTROLYTE_CPA, 298.15, brine),
          0.10, "BaCl2 at " + molality + " mol/kg");
    }
  }

  /** Temperatures outside the two fitted isotherms, 298.15 and 323.15 K, against full Pitzer. */
  @Test
  void otherTemperaturesFollowPitzer() {
    for (double temperature : new double[] {278.15, 348.15, 373.15}) {
      for (double molality : new double[] {0.1, 0.5, 1.0, 2.0}) {
        for (Map<String, Double> brine : Arrays.asList(brine("Sr++", molality, "Cl-", 2.0 * molality),
            brine("Na+", 2.0 * molality, "SO4--", molality))) {
          assertEquals(osmoticCoefficient(Model.PITZER, temperature, brine),
              osmoticCoefficient(Model.ELECTROLYTE_CPA, temperature, brine), 0.11, temperature + " K " + brine);
        }
      }
    }
  }

  /**
   * Mineral saturation in a NaCl brine depends on the product of the two ion coefficients. None of these mixtures was
   * part of the fit. Before it, log10 of the product was up to 1.2 too low.
   *
   * @param cation mineral cation
   * @param temperature temperature in kelvin
   * @param sodiumChloride NaCl molality in mol/kg water
   * @param limit largest accepted difference in log10 units, which is the error of the saturation index
   */
  @ParameterizedTest
  @CsvSource({"Ba++, 298.15, 1.0, 0.10", "Ba++, 298.15, 3.0, 0.25", "Ba++, 353.15, 1.0, 0.10",
      "Sr++, 298.15, 1.0, 0.10", "Sr++, 298.15, 3.0, 0.30", "Sr++, 353.15, 1.0, 0.10", "Ca++, 298.15, 1.0, 0.10",
      "Ca++, 298.15, 3.0, 0.25", "Ca++, 353.15, 1.0, 0.10"})
  void saturationIndexInSodiumChlorideFollowsPitzer(String cation, double temperature, double sodiumChloride,
      double limit) {
    Map<String, Double> brine = brine("Na+", sodiumChloride, "Cl-", sodiumChloride);
    brine.put(cation, 0.001);
    brine.put("SO4--", 0.001);
    assertEquals(logIonProduct(Model.PITZER, cation, temperature, brine),
        logIonProduct(Model.ELECTROLYTE_CPA, cation, temperature, brine), limit);
  }

  /** Every spelling of an ion must have the same parameters, and only the compared ions count as checked. */
  @Test
  void aliasesShareParameters() {
    for (String[] names : new String[][] {{"Sr++", "Sr2+"}, {"Ba++", "Ba2+"}, {"SO4--", "SO4-2", "SO42-"}}) {
      for (String name : names) {
        assertEquals(IonParametersMM.getInteractionEnergy(names[0], 350.0),
            IonParametersMM.getInteractionEnergy(name, 350.0), 0.0, name);
        assertTrue(IonParametersMM.isShortRangeCheckedAgainstData(name), name);
      }
    }
    assertFalse(IonParametersMM.isShortRangeCheckedAgainstData("HCO3-"));
    assertFalse(IonParametersMM.isShortRangeCheckedAgainstData("no such ion"));
    assertFalse(IonParametersMM.isShortRangeCheckedAgainstData(null));
  }

  /** The list of unchecked ions follows the ion-solvent form and the components of the fluid. */
  @Test
  void uncheckedIonsAreListed() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, PRESSURE);
    fluid.addComponent("water", 55.508);
    assertTrue(fluid.getUncheckedShortRangeIons().isEmpty(), "no ions");
    fluid.addComponent("Na+", 1.0);
    fluid.addComponent("Cl-", 1.0);
    assertEquals(IonSolventModel.HURON_VIDAL, fluid.getIonSolventModel());
    assertTrue(fluid.getUncheckedShortRangeIons().isEmpty(), "Huron-Vidal form");

    fluid.addComponent("Ba++", 0.001);
    fluid.addComponent("SO4--", 0.001);
    assertEquals(IonSolventModel.SHORT_RANGE, fluid.getIonSolventModel());
    assertTrue(fluid.getUncheckedShortRangeIons().isEmpty(), "checked short-range ions");

    fluid.addComponent("Br-", 0.0);
    fluid.addComponent("HCO3-", 0.001);
    assertEquals(Arrays.asList("Br-", "HCO3-"), fluid.getUncheckedShortRangeIons());
    assertEquals(Arrays.asList("Br-", "HCO3-"), fluid.clone().getUncheckedShortRangeIons());
    fluid.setMixingRule(10);
    fluid.init(0);
    fluid.init(1);
    assertEquals(Arrays.asList("Br-", "HCO3-"), fluid.getUncheckedShortRangeIons(), "after initialization");
    fluid.removeComponent("Br-");
    assertEquals(Collections.singletonList("HCO3-"), fluid.getUncheckedShortRangeIons());
  }

  /** A fluid with unchecked ions is reported once per ion combination, and a fluid with checked ions never. */
  @Test
  void uncheckedIonsAreReportedOnce() {
    List<String> messages = Collections.synchronizedList(new ArrayList<>());
    AbstractAppender appender = new AbstractAppender("unchecked-ions", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        messages.add(event.getMessage().getFormattedMessage());
      }
    };
    appender.start();
    Logger logger = (Logger) LogManager.getLogger(SystemElectrolyteCPAMM.class);
    Level originalLevel = logger.getLevel();
    // Adding an appender resets the level to that of the configuration, so the level is set afterwards.
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      // The zero amounts give an ion combination that no other test in the same process uses.
      for (int repeat = 0; repeat < 2; repeat++) {
        initialized("Na+", "SO4--", "Ba++", "Sr++");
        initialized("Na+", "I-", "F-", "NO3-");
      }
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(originalLevel);
      appender.stop();
    }
    assertEquals(1, messages.size(), messages.toString());
    assertTrue(messages.get(0).contains("[I-, F-, NO3-]"), messages.get(0));
  }

  /**
   * NeqSim switches logging off by default, so the shipped configuration must enable this warning by name.
   *
   * @throws IOException if the configuration cannot be read
   */
  @Test
  void shippedLoggingConfigurationShowsTheWarning() throws IOException {
    Properties configuration = new Properties();
    try (InputStream stream = Files
        .newInputStream(Paths.get("neqsim-process", "src", "main", "resources", "log4j2.properties"))) {
      configuration.load(stream);
    }
    assertEquals(SystemElectrolyteCPAMM.class.getName(), configuration.getProperty("logger.cpammions.name"));
    assertEquals("WARN", configuration.getProperty("logger.cpammions.level"));
  }

  /** Selecting Huron-Vidal explicitly still refuses sulfate instead of calculating without parameters. */
  @Test
  void huronVidalFormStillRefusesSulfate() {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, PRESSURE);
    fluid.addComponent("water", 55.508);
    fluid.addComponent("Na+", 2.0);
    fluid.addComponent("SO4--", 1.0);
    assertThrows(IllegalStateException.class, () -> fluid.setIonSolventModel(IonSolventModel.HURON_VIDAL));
    assertEquals(IonSolventModel.SHORT_RANGE, fluid.getIonSolventModel());
  }

  /**
   * Initializes a solution of 1 mol of the first two ions, and zero moles of the others, in 1 kg water.
   *
   * @param ions ion names in the order they are added
   */
  private static void initialized(String... ions) {
    SystemElectrolyteCPAMM fluid = new SystemElectrolyteCPAMM(298.15, PRESSURE);
    fluid.addComponent("water", 55.508);
    for (int i = 0; i < ions.length; i++) {
      fluid.addComponent(ions[i], i < 2 ? 1.0 : 0.0);
    }
    fluid.setMixingRule(10);
    fluid.init(0);
  }

  /**
   * Builds a composition of two ions.
   *
   * @param first first ion
   * @param firstMolality molality of the first ion in mol/kg water
   * @param second second ion
   * @param secondMolality molality of the second ion in mol/kg water
   * @return modifiable map of molalities
   */
  private static Map<String, Double> brine(String first, double firstMolality, String second, double secondMolality) {
    Map<String, Double> brine = new LinkedHashMap<>();
    brine.put(first, firstMolality);
    brine.put(second, secondMolality);
    return brine;
  }

  /**
   * Calculates the osmotic coefficient from the water activity, {@code φ = -ln(a_w) / (M_w Σ m)}.
   *
   * @param model activity model
   * @param temperature temperature in kelvin
   * @param brine ion molalities in mol/kg water
   * @return osmotic coefficient
   */
  private static double osmoticCoefficient(Model model, double temperature, Map<String, Double> brine) {
    double totalMolality = brine.values().stream().mapToDouble(Double::doubleValue).sum();
    double waterActivity = ScaleBrineActivities.evaluate(model, temperature, PRESSURE, brine).getWaterActivity();
    return -Math.log(waterActivity) / (WATER_MOLAR_MASS * totalMolality);
  }

  /**
   * Calculates log10 of the activity coefficient product of a sulfate mineral.
   *
   * @param model activity model
   * @param cation mineral cation
   * @param temperature temperature in kelvin
   * @param brine ion molalities in mol/kg water
   * @return log10 of the product of the two molal activity coefficients
   */
  private static double logIonProduct(Model model, String cation, double temperature, Map<String, Double> brine) {
    ScaleBrineActivities activities = ScaleBrineActivities.evaluate(model, temperature, PRESSURE, brine);
    return Math.log10(activities.getActivityCoefficient(cation) * activities.getActivityCoefficient("SO4--"));
  }

  /**
   * Osmotic coefficient of BaCl2 at 298.15 K from Pitzer and Mayorga (1973), with the coefficients stored in
   * {@code PitzerParameters.csv}.
   *
   * @param molality BaCl2 molality in mol/kg water, at most 1.8
   * @return osmotic coefficient
   */
  private static double bariumChlorideOsmoticCoefficient(double molality) {
    double rootIonicStrength = Math.sqrt(3.0 * molality);
    double electrostatic = -2.0 * 0.3915 * rootIonicStrength / (1.0 + 1.2 * rootIonicStrength);
    double secondVirial = 0.2628 + 1.4963 * Math.exp(-2.0 * rootIonicStrength);
    double thirdVirial = 2.0 * Math.pow(2.0, 1.5) / 3.0 * -0.01938;
    return 1.0 + electrostatic + 4.0 / 3.0 * molality * secondVirial + molality * molality * thirdVirial;
  }
}
