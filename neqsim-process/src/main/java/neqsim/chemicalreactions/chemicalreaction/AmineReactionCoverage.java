package neqsim.chemicalreactions.chemicalreaction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Finds amine reactions with CO2 and H2S that the reaction set of a fluid does not have.
 *
 * <p>
 * An amine binds acid gas in two ways. All amines take up a proton, which lets CO2 dissolve as bicarbonate and H2S as
 * bisulfide. MEA, DEA and piperazine also bind CO2 directly as a carbamate. The reaction tables hold rows for these
 * reactions, but some rows are switched off because they are not qualified. Without them the acid gas stays as
 * dissolved gas, and its calculated pressure can be many thousand times too high.
 * </p>
 *
 * <p>
 * The check compares the ions that each amine should form with the ions in the active reactions. It therefore follows
 * the reaction table: when a reaction is switched on, it is no longer reported.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public final class AmineReactionCoverage {
  /** Logger of the warning, enabled by name in log4j2.properties because NeqSim logging is off by default. */
  private static final Logger logger = LogManager.getLogger(AmineReactionCoverage.class);

  /** Reactions that each supported amine needs. */
  private static final List<AmineReaction> REQUIRED_REACTIONS = Collections
      .unmodifiableList(Arrays.asList(new AmineReaction("MEA", "MEA+", false),
          new AmineReaction("MEA", "MEACOO-", true), new AmineReaction("DEA", "DEA+", false),
          new AmineReaction("DEA", "DEACOO-", true), new AmineReaction("MDEA", "MDEA+", false),
          new AmineReaction("Piperazine", "Piperazine+", false), new AmineReaction("Piperazine", "PZCOO-", true)));

  /**
   * Missing reactions that are already reported. Shared by all fluids, because flashes copy the fluid and initialize
   * the reactions again many times.
   */
  private static final Set<List<String>> REPORTED = ConcurrentHashMap.newKeySet();

  /** Prevents creation of objects. */
  private AmineReactionCoverage() {
  }

  /** One reaction of an amine, identified by the ion that it forms. */
  private static final class AmineReaction {
    /** Neutral amine component name. */
    private final String amine;
    /** Ion component name formed by the reaction. */
    private final String ion;
    /** Whether the reaction forms a carbamate and consumes carbon dioxide. */
    private final boolean carbamate;

    /**
     * Stores the reaction.
     *
     * @param amine component name of the neutral amine
     * @param ion component name of the ion that is formed
     * @param carbamate true for a carbamate, which needs CO2, and false for protonation
     */
    private AmineReaction(String amine, String ion, boolean carbamate) {
      this.amine = amine;
      this.ion = ion;
      this.carbamate = carbamate;
    }

    /**
     * Describes the reaction for the user.
     *
     * @return amine, kind of reaction and ion
     */
    private String describe() {
      return amine + (carbamate ? " carbamate (" : " protonation (") + ion + ")";
    }
  }

  /**
   * Finds the reactions that the acid gas and the amines in a fluid need, but that are not active.
   *
   * @param componentNames names of the components in the fluid
   * @param activeReactions reactions that are used for the fluid
   * @return one text for each missing reaction, for example "MEA carbamate (MEACOO-)"; empty when nothing is missing or
   * when the fluid has no acid gas or no amine
   */
  public static List<String> findMissing(Collection<String> componentNames,
      Collection<ChemicalReaction> activeReactions) {
    Set<String> present = new HashSet<String>(componentNames);
    boolean hasCo2 = present.contains("CO2");
    if (!hasCo2 && !present.contains("H2S")) {
      return Collections.emptyList();
    }
    Set<String> reactingSpecies = new HashSet<String>();
    for (ChemicalReaction reaction : activeReactions) {
      reactingSpecies.addAll(Arrays.asList(reaction.getNames()));
    }
    List<String> missing = new ArrayList<String>();
    for (AmineReaction required : REQUIRED_REACTIONS) {
      boolean needed = present.contains(required.amine) && (hasCo2 || !required.carbamate);
      if (needed && !reactingSpecies.contains(required.ion)) {
        missing.add(required.describe());
      }
    }
    return Collections.unmodifiableList(missing);
  }

  /**
   * Logs a warning the first time a combination of missing reactions is found in this process.
   *
   * @param missing result of {@link #findMissing(Collection, Collection)}
   */
  public static void warnOnce(List<String> missing) {
    if (!missing.isEmpty() && REPORTED.add(missing)) {
      logger.warn(
          "These amine reactions are not in the model: {}. CO2 or H2S that they would bind stays as dissolved "
              + "gas, so the calculated acid gas pressure can be many times too high and the pH wrong. For the CO2 "
              + "pressure over MEA, use AmineSystem.getCO2PartialPressure() or AmineKentEisenberg.",
          String.join(", ", missing));
    }
  }
}
