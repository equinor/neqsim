package neqsim.chemicalreactions.chemicalreaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.thermo.system.SystemElectrolyteCPAMM;
import neqsim.thermo.system.SystemElectrolyteCPAstatoil;
import neqsim.thermo.system.SystemInterface;

/**
 * Checks that a fluid tells which amine reactions with acid gas it lacks.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class AmineReactionCoverageTest {
  private static final String MEA_PROTONATION = "MEA protonation (MEA+)";
  private static final String MEA_CARBAMATE = "MEA carbamate (MEACOO-)";

  /**
   * Initializes the reactions of an aqueous fluid.
   *
   * @param fluid empty fluid
   * @param solutes components besides water
   * @return the same fluid
   */
  private static SystemInterface initialize(SystemInterface fluid, String... solutes) {
    for (String solute : solutes) {
      fluid.addComponent(solute, 0.1);
    }
    fluid.addComponent("water", 1.0);
    fluid.chemicalReactionInit();
    return fluid;
  }

  /**
   * Lists the missing reactions of an electrolyte CPA fluid.
   *
   * @param solutes components besides water
   * @return missing reactions
   */
  private static List<String> missing(String... solutes) {
    return initialize(new SystemElectrolyteCPAstatoil(313.15, 1.0), solutes).getChemicalReactionOperations()
        .getMissingAmineReactions();
  }

  /** The case of the issue: neither reaction of MEA is active. */
  @Test
  void co2WithMeaLacksBothReactions() {
    assertEquals(Arrays.asList(MEA_PROTONATION, MEA_CARBAMATE), missing("CO2", "MEA"));
  }

  /** H2S needs only the protonation, since it forms no carbamate. */
  @Test
  void h2sWithMeaLacksProtonation() {
    assertEquals(Collections.singletonList(MEA_PROTONATION), missing("H2S", "MEA"));
  }

  /** The protonation of DEA is active, but its carbamate is not. Piperazine has no active reactions. */
  @Test
  void otherCarbamateAminesAreReported() {
    assertEquals(Collections.singletonList("DEA carbamate (DEACOO-)"), missing("CO2", "DEA"));
    assertEquals(Collections.emptyList(), missing("H2S", "DEA"));
    assertEquals(Arrays.asList("Piperazine protonation (Piperazine+)", "Piperazine carbamate (PZCOO-)"),
        missing("CO2", "MDEA", "Piperazine"));
  }

  /**
   * Fluids with all their reactions, or without acid gas or amine, are not reported.
   *
   * @param solutes components besides water, separated by a space
   */
  @ParameterizedTest
  @ValueSource(strings = {"CO2 MDEA", "H2S MDEA", "CO2 H2S MDEA", "MEA", "CO2", "CO2 MEG"})
  void completeFluidsAreNotReported(String solutes) {
    assertEquals(Collections.emptyList(), missing(solutes.split(" ")));
  }

  /** Another electrolyte model has its own reaction table and is checked against that. */
  @Test
  void otherElectrolyteModelIsChecked() {
    assertEquals(Arrays.asList(MEA_PROTONATION, MEA_CARBAMATE),
        initialize(new SystemElectrolyteCPAMM(313.15, 1.0), "CO2", "MEA").getChemicalReactionOperations()
            .getMissingAmineReactions());
  }

  /** Ions that the user adds do not replace a reaction. */
  @Test
  void addedIonsDoNotCountAsReactions() {
    assertEquals(Arrays.asList(MEA_PROTONATION, MEA_CARBAMATE), missing("CO2", "MEA", "MEA+", "MEACOO-"));
  }

  /**
   * An active reaction that forms the ion is no longer reported, so the check follows the reaction table.
   *
   * @param ion ion formed by the active reaction
   * @param stillMissing reaction that remains
   */
  @ParameterizedTest
  @CsvSource({"MEA+, MEA carbamate (MEACOO-)", "MEACOO-, MEA protonation (MEA+)"})
  void activeReactionIsNotReported(String ion, String stillMissing) {
    ChemicalReaction active = new ChemicalReaction("test", new String[] {"MEA", ion}, new double[] {-1.0, 1.0},
        new double[4], 1.0, 1.0, 298.15);
    assertEquals(Collections.singletonList(stillMissing),
        AmineReactionCoverage.findMissing(Arrays.asList("CO2", "MEA", "water"), Collections.singletonList(active)));
  }

  /** A copy keeps the answer, and the warning is logged only once for the same missing reactions. */
  @Test
  void warningIsLoggedOnce() {
    List<String> messages = new ArrayList<String>();
    AbstractAppender appender = new AbstractAppender("amine-reactions", null, null, true, Property.EMPTY_ARRAY) {
      @Override
      public void append(LogEvent event) {
        messages.add(event.getMessage().getFormattedMessage());
      }
    };
    appender.start();
    Logger logger = (Logger) LogManager.getLogger(AmineReactionCoverage.class);
    Level level = logger.getLevel();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
    try {
      // This combination is not used in other tests, so it is not reported before.
      SystemInterface fluid = initialize(new SystemElectrolyteCPAstatoil(313.15, 1.0), "CO2", "MEA", "DEA");
      assertEquals(3, fluid.clone().getChemicalReactionOperations().getMissingAmineReactions().size());
      initialize(new SystemElectrolyteCPAstatoil(333.15, 1.0), "CO2", "MEA", "DEA");
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(level);
    }
    assertEquals(1, messages.size());
    assertTrue(messages.get(0).contains(MEA_CARBAMATE), messages.get(0));
  }

  /**
   * NeqSim logging is off by default, so the warning needs its own entry in the shipped configuration.
   *
   * @throws IOException if the configuration cannot be read
   */
  @Test
  void warningIsEnabledInShippedConfiguration() throws IOException {
    Properties configuration = new Properties();
    try (InputStream stream = AmineReactionCoverage.class.getResourceAsStream("/log4j2.properties")) {
      configuration.load(stream);
    }
    assertEquals(AmineReactionCoverage.class.getName(), configuration.getProperty("logger.aminereactions.name"));
    assertEquals("WARN", configuration.getProperty("logger.aminereactions.level"));
  }
}
