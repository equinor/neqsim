package neqsim.process.safety.risk.fta;

import java.io.Serializable;
import java.util.List;
import java.util.Set;

/**
 * Fault Tree Analysis (FTA) — top-event probability and minimal cut sets, with optional common-cause β-factor.
 *
 * <p>
 * Build a tree of {@link FaultTreeNode} objects (basic events with probabilities and gates AND / OR / VOTING(k-of-n))
 * and call {@link #topEventProbability(FaultTreeNode)} or {@link #minimalCutSets(FaultTreeNode, int)}.
 *
 * <p>
 * <b>Basic events with the same name are the same part.</b> A part that is used in several places, for example a power
 * supply for two transmitters, is counted as one part. Give different parts different names.
 *
 * <p>
 * Common-cause failures (CCF) can be applied at all gates using the β-factor model (IEC 61508-6): P_gate = (1 − β) ·
 * P_independent + β · max(P_input). For AND and voting gates this normally increases the probability, because one cause
 * takes out several redundant parts. For OR gates it reduces it.
 *
 * <p>
 * Both methods throw {@link IllegalArgumentException} for a tree that has no clear meaning: a gate without inputs, a
 * voting gate that needs less than one or more than all of its inputs, a gate that is an input to itself, a basic event
 * without a name, or two basic events with the same name and different probabilities.
 *
 * <p>
 * <b>References:</b>
 * <ul>
 * <li>ISO 31010 §B.17 — Fault tree analysis</li>
 * <li>IEC 61508-6 — Common-cause failures</li>
 * <li>NUREG-0492 — Fault Tree Handbook</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.1
 */
public class FaultTreeAnalyzer implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Logical gate types for non-leaf nodes. */
  public enum GateType {
    /** Logical AND — top fails only if all inputs fail. */
    AND,
    /** Logical OR — top fails if any input fails. */
    OR,
    /** k-of-n voting — top fails if at least k inputs fail. */
    VOTING
  }

  /**
   * Compute the top-event probability.
   *
   * <p>
   * The result is exact when no β-factor is used, also when parts are shared. The tree is calculated with each shared
   * part failed and working, and the two answers are weighted with the probability of the part.
   *
   * <p>
   * With a β-factor, the formula in the class description is used for each combination of failed and working shared
   * parts. If the inputs of the gate do not share the same parts, this can give a higher probability than the
   * formula for the gate alone. To avoid it, use the same gate object in each place.
   *
   * @param node root fault tree node
   * @return probability in [0, 1]
   * @throws IllegalArgumentException if the tree is not valid
   * @throws IllegalStateException if a gate depends on more than 20 shared parts, which would take too long
   */
  public double topEventProbability(FaultTreeNode node) {
    return new FaultTreeModel(node).topEventProbability();
  }

  /**
   * Find the minimal cut sets, the smallest sets of basic events whose simultaneous failure causes the top event.
   *
   * <p>
   * Common cause is not a basic event, so the β-factor has no influence on the cut sets.
   *
   * @param root root fault tree node
   * @param maxCardinality largest number of basic events in a cut set; larger sets are left out
   * @return set of cut sets, each as a sorted list of basic-event names, with the smallest cut sets first
   * @throws IllegalArgumentException if the tree is not valid
   * @throws IllegalStateException if there are too many cut sets; use a lower {@code maxCardinality}
   */
  public Set<List<String>> minimalCutSets(FaultTreeNode root, int maxCardinality) {
    return new FaultTreeModel(root).minimalCutSets(maxCardinality);
  }
}
