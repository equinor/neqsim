package neqsim.process.safety.risk.fta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checked copy of a fault tree that knows which parts are used in more than one place.
 *
 * <p>
 * Basic events with the same name are one physical part. A gate can also be used in several places, for example the
 * power supply of two instruments. Multiplying the probabilities of two branches is only right when the branches have
 * nothing in common, so each gate gets a list of what its inputs share.
 *
 * <p>
 * The model is built for one calculation and is not thread safe.
 *
 * @author ESOL
 * @version 1.0
 */
final class FaultTreeModel {
  /**
   * Most shared parts that can be conditioned on inside each other. Each one doubles the run time, so 20 gives about
   * one million evaluations.
   */
  static final int MAX_NESTED_SHARED_PARTS = 20;
  /** Most cut sets that are kept for one gate, to avoid running out of memory. */
  static final int MAX_CUT_SETS = 500_000;
  /** Most combinations of cut sets that are tried in one calculation, to avoid a calculation that never ends. */
  static final long MAX_CUT_SET_COMBINATIONS = 50_000_000L;

  /** All parts and gates, with the inputs of a gate always before the gate itself. */
  private final List<Element> elements = new ArrayList<>();
  private final Element root;
  /** What is assumed about each shared element while its gate is calculated; {@code null} when nothing is assumed. */
  private final Boolean[] assumedFailed;
  /** Probability of each self-contained gate, or NaN until it is calculated. */
  private final double[] knownProbability;
  private int nestedSharedParts;
  private long cutSetCombinations;

  /**
   * Checks and copies a fault tree.
   *
   * @param rootNode top of the fault tree
   * @throws IllegalArgumentException if the tree is not valid, see {@link FaultTreeAnalyzer}
   */
  FaultTreeModel(FaultTreeNode rootNode) {
    root = new Builder().build(rootNode);
    markSelfContainedGates();
    findSharedInputs();
    assumedFailed = new Boolean[elements.size()];
    knownProbability = new double[elements.size()];
    Arrays.fill(knownProbability, Double.NaN);
  }

  /**
   * Calculates the probability that the top event happens.
   *
   * @return probability in [0, 1]
   * @throws IllegalStateException if too many parts are shared
   */
  double topEventProbability() {
    return probabilityOf(root);
  }

  /**
   * Calculates the probability of an element with the current assumptions about shared elements.
   *
   * @param element basic event or gate
   * @return probability in [0, 1]
   */
  private double probabilityOf(Element element) {
    Boolean failed = assumedFailed[element.id];
    if (failed != null) {
      return failed ? 1.0 : 0.0;
    }
    if (element.isBasic()) {
      return element.probability;
    }
    if (!element.selfContained) {
      return gateProbability(element, 0);
    }
    // Nothing outside the gate can change its probability, so one calculation is enough.
    if (Double.isNaN(knownProbability[element.id])) {
      knownProbability[element.id] = gateProbability(element, 0);
    }
    return knownProbability[element.id];
  }

  /**
   * Calculates a gate by conditioning on everything its inputs share.
   *
   * <p>
   * For a shared element with probability p, the law of total probability gives P(gate) = p P(gate | failed) + (1 - p)
   * P(gate | works). When all shared elements are fixed, the inputs have nothing left in common and can be combined as
   * independent events. This is exact.
   *
   * @param gate gate to calculate
   * @param firstShared index of the first shared element that is not yet handled
   * @return probability in [0, 1]
   */
  private double gateProbability(Element gate, int firstShared) {
    int index = firstShared;
    // A gate higher up may already have fixed some of the elements.
    while (index < gate.sharedInputs.length && assumedFailed[gate.sharedInputs[index]] != null) {
      index++;
    }
    if (index == gate.sharedInputs.length) {
      return combineIndependentInputs(gate);
    }
    Element shared = elements.get(gate.sharedInputs[index]);
    double sharedProbability = probabilityOf(shared);
    if (nestedSharedParts == MAX_NESTED_SHARED_PARTS) {
      throw new IllegalStateException("Gate '" + gate.name + "' depends on more than " + MAX_NESTED_SHARED_PARTS
          + " basic events or gates that are used in several places, which takes too long to calculate exactly."
          + " Move shared parts closer to the top of the tree, or group them in one gate that is reused.");
    }
    nestedSharedParts++;
    double result = 0.0;
    // A case that can not happen is skipped, which also halves the time.
    if (sharedProbability > 0.0) {
      assumedFailed[shared.id] = Boolean.TRUE;
      result += sharedProbability * gateProbability(gate, index + 1);
    }
    if (sharedProbability < 1.0) {
      assumedFailed[shared.id] = Boolean.FALSE;
      result += (1.0 - sharedProbability) * gateProbability(gate, index + 1);
    }
    assumedFailed[shared.id] = null;
    nestedSharedParts--;
    return result;
  }

  /**
   * Combines inputs that have nothing in common, and adds the common cause.
   *
   * @param gate gate to calculate
   * @return probability in [0, 1]
   */
  private double combineIndependentInputs(Element gate) {
    double[] inputProbabilities = new double[gate.inputs.length];
    double largest = 0.0;
    for (int i = 0; i < inputProbabilities.length; i++) {
      inputProbabilities[i] = probabilityOf(gate.inputs[i]);
      largest = Math.max(largest, inputProbabilities[i]);
    }
    double independent = probabilityOfAtLeast(gate.failuresNeeded, inputProbabilities);
    return (1.0 - gate.commonCauseFraction) * independent + gate.commonCauseFraction * largest;
  }

  /**
   * Calculates the probability that at least a number of independent events happen.
   *
   * <p>
   * The events are added one at a time. {@code exactly[j]} is the probability of j events so far, and the last element
   * collects "enough events". Only positive numbers are added, so very small probabilities keep their accuracy, and the
   * time grows with the number of events and not with the number of combinations.
   *
   * @param needed number of events needed, at least 1
   * @param probabilities probability of each event
   * @return probability in [0, 1]
   */
  static double probabilityOfAtLeast(int needed, double[] probabilities) {
    double[] exactly = new double[needed + 1];
    exactly[0] = 1.0;
    for (double probability : probabilities) {
      exactly[needed] += exactly[needed - 1] * probability;
      for (int j = needed - 1; j > 0; j--) {
        exactly[j] = exactly[j] * (1.0 - probability) + exactly[j - 1] * probability;
      }
      exactly[0] *= 1.0 - probability;
    }
    return Math.min(1.0, exactly[needed]);
  }

  /**
   * Finds the smallest combinations of basic events that give the top event.
   *
   * <p>
   * The cut sets are built from the bottom of the tree. Each gate combines the cut sets of its inputs and drops every
   * set that contains a smaller one. Sets above the size limit are dropped at once, since they can only grow.
   *
   * @param maxCardinality largest number of basic events in a cut set
   * @return cut sets with sorted names, the smallest sets first
   * @throws IllegalStateException if there are too many cut sets
   */
  Set<List<String>> minimalCutSets(int maxCardinality) {
    List<Collection<BitSet>> cutSetsOfElement = new ArrayList<>(elements.size());
    for (Element element : elements) {
      if (element.isBasic()) {
        cutSetsOfElement
            .add(maxCardinality < 1 ? Collections.emptyList() : Collections.singletonList(bitSetOf(element.id)));
      } else {
        cutSetsOfElement.add(gateCutSets(element, cutSetsOfElement, maxCardinality));
      }
    }
    return toSortedNames(cutSetsOfElement.get(root.id));
  }

  /**
   * Builds the minimal cut sets of one gate.
   *
   * <p>
   * {@code atLeast.get(j)} holds the sets that make at least j of the inputs so far fail. A new input either is not
   * needed, or one of its cut sets is added to a set for j - 1 failures.
   *
   * @param gate gate to handle
   * @param cutSetsOfElement cut sets of all elements before the gate
   * @param maxCardinality largest number of basic events in a cut set
   * @return minimal cut sets of the gate
   */
  private Collection<BitSet> gateCutSets(Element gate, List<Collection<BitSet>> cutSetsOfElement, int maxCardinality) {
    List<Set<BitSet>> atLeast = new ArrayList<>();
    atLeast.add(Collections.singleton(new BitSet()));
    for (int j = 1; j <= gate.failuresNeeded; j++) {
      atLeast.add(new HashSet<>());
    }
    for (int i = 0; i < gate.inputs.length; i++) {
      Collection<BitSet> inputCutSets = cutSetsOfElement.get(gate.inputs[i].id);
      // From high to low, so that the same input is not counted twice.
      for (int j = Math.min(i + 1, gate.failuresNeeded); j > 0; j--) {
        addCombinations(gate, atLeast.get(j - 1), inputCutSets, maxCardinality, atLeast.get(j));
      }
    }
    return dropNonMinimalSets(atLeast.get(gate.failuresNeeded));
  }

  /**
   * Adds the union of each pair of sets to a result.
   *
   * @param gate gate that is handled, used in the error message
   * @param first first group of sets
   * @param second second group of sets
   * @param maxCardinality largest set to keep
   * @param result collection that receives the unions
   */
  private void addCombinations(Element gate, Collection<BitSet> first, Collection<BitSet> second, int maxCardinality,
      Set<BitSet> result) {
    cutSetCombinations += (long) first.size() * second.size();
    if (cutSetCombinations > MAX_CUT_SET_COMBINATIONS) {
      throw tooManyCutSets(gate);
    }
    for (BitSet firstSet : first) {
      for (BitSet secondSet : second) {
        BitSet union = (BitSet) firstSet.clone();
        union.or(secondSet);
        if (union.cardinality() <= maxCardinality && result.add(union) && result.size() > MAX_CUT_SETS) {
          throw tooManyCutSets(gate);
        }
      }
    }
  }

  /**
   * Makes the error for a tree with too many cut sets.
   *
   * @param gate gate where the limit was reached
   * @return exception to throw
   */
  private static IllegalStateException tooManyCutSets(Element gate) {
    return new IllegalStateException(
        "Too many cut sets at gate '" + gate.name + "'. Use a lower maxCardinality or analyse parts of the tree.");
  }

  /**
   * Removes each set that contains another set.
   *
   * <p>
   * The sets are handled from small to large. A set can only contain a kept set whose lowest element it also has, so
   * the kept sets are stored by their lowest element and only a few must be compared.
   *
   * @param candidates sets without duplicates
   * @return minimal sets, the smallest first
   */
  private Collection<BitSet> dropNonMinimalSets(Set<BitSet> candidates) {
    List<BitSet> bySize = new ArrayList<>(candidates);
    bySize.sort(Comparator.comparingInt(BitSet::cardinality));
    List<BitSet> minimal = new ArrayList<>();
    Map<Integer, List<BitSet>> keptByLowestElement = new HashMap<>();
    for (BitSet candidate : bySize) {
      if (!containsAnyOf(candidate, keptByLowestElement)) {
        minimal.add(candidate);
        keptByLowestElement.computeIfAbsent(candidate.nextSetBit(0), key -> new ArrayList<>()).add(candidate);
      }
    }
    return minimal;
  }

  /**
   * Checks if a set contains one of the kept sets.
   *
   * @param candidate set to check
   * @param keptByLowestElement kept sets, stored by their lowest element
   * @return true if a kept set is part of the candidate
   */
  private static boolean containsAnyOf(BitSet candidate, Map<Integer, List<BitSet>> keptByLowestElement) {
    for (int element = candidate.nextSetBit(0); element >= 0; element = candidate.nextSetBit(element + 1)) {
      for (BitSet kept : keptByLowestElement.getOrDefault(element, Collections.emptyList())) {
        BitSet missing = (BitSet) kept.clone();
        missing.andNot(candidate);
        if (missing.isEmpty()) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Replaces element numbers with names.
   *
   * @param cutSets cut sets as element numbers
   * @return cut sets as sorted names, ordered by size and then by name
   */
  private Set<List<String>> toSortedNames(Collection<BitSet> cutSets) {
    List<List<String>> named = new ArrayList<>(cutSets.size());
    for (BitSet cutSet : cutSets) {
      List<String> names = new ArrayList<>();
      cutSet.stream().forEach(id -> names.add(elements.get(id).name));
      Collections.sort(names);
      named.add(names);
    }
    named.sort(Comparator.<List<String>>comparingInt(List::size).thenComparing(names -> String.join("\n", names)));
    return new LinkedHashSet<>(named);
  }

  /**
   * Finds the gates that share nothing with the rest of the tree.
   *
   * <p>
   * A gate is self-contained when everything below it is only used below it. Its probability is then one number, also
   * when the gate itself is used in several places.
   */
  private void markSelfContainedGates() {
    for (Element gate : elements) {
      if (gate.isBasic()) {
        continue;
      }
      // Count how often each element is used below the gate, and compare with the whole tree.
      Map<Element, Integer> usesBelow = new IdentityHashMap<>();
      List<Element> toVisit = new ArrayList<>();
      toVisit.add(gate);
      while (!toVisit.isEmpty()) {
        Element current = toVisit.remove(toVisit.size() - 1);
        for (Element input : current.inputs) {
          if (usesBelow.merge(input, 1, Integer::sum) == 1 && !input.isBasic()) {
            toVisit.add(input);
          }
        }
      }
      gate.selfContained = usesBelow.entrySet().stream().allMatch(use -> use.getKey().uses == use.getValue());
    }
  }

  /** Lists, for each gate, the elements that can be reached through more than one of its inputs. */
  private void findSharedInputs() {
    // What a gate depends on. A self-contained gate counts as one element, like a basic event. No gate above it then
    // makes assumptions about the parts inside it, so its probability can be calculated once and kept.
    BitSet[] dependsOn = new BitSet[elements.size()];
    for (Element element : elements) {
      BitSet seen = new BitSet();
      BitSet shared = new BitSet();
      for (Element input : element.inputs) {
        BitSet alsoSeen = (BitSet) dependsOn[input.id].clone();
        alsoSeen.and(seen);
        shared.or(alsoSeen);
        seen.or(dependsOn[input.id]);
      }
      element.sharedInputs = shared.stream().toArray();
      dependsOn[element.id] = element.isBasic() || element.selfContained ? bitSetOf(element.id) : seen;
    }
  }

  /**
   * Makes a set with one element.
   *
   * @param id element number
   * @return set with the element
   */
  private static BitSet bitSetOf(int id) {
    BitSet set = new BitSet();
    set.set(id);
    return set;
  }

  /** Basic event or gate. A part or gate that is used in several places is one element. */
  private static final class Element {
    private static final Element[] NO_INPUTS = new Element[0];

    private final int id;
    private final String name;
    /** Probability of a basic event; not used for gates. */
    private double probability;
    private Element[] inputs = NO_INPUTS;
    /** Number of inputs that must fail before the gate fails. */
    private int failuresNeeded;
    /** The beta factor of the gate. */
    private double commonCauseFraction;
    /** Number of places in the tree where the element is an input. */
    private int uses;
    /** True for a gate when nothing below it is used elsewhere. */
    private boolean selfContained;
    /** Numbers of the elements that more than one input depends on. */
    private int[] sharedInputs;

    /**
     * Creates an element.
     *
     * @param id position in the list of elements
     * @param name name in the fault tree
     */
    private Element(int id, String name) {
      this.id = id;
      this.name = name;
    }

    /**
     * Tells if the element is a basic event.
     *
     * @return true for a basic event, false for a gate
     */
    private boolean isBasic() {
      return inputs.length == 0;
    }
  }

  /** Copies the nodes to elements and checks them. */
  private final class Builder {
    private final Map<String, Element> basicEvents = new HashMap<>();
    /** Finished gates. The value is {@code null} while the inputs of a gate are read, which reveals a loop. */
    private final Map<FaultTreeNode, Element> gates = new IdentityHashMap<>();

    /**
     * Copies a node and everything below it.
     *
     * @param node node to copy
     * @return the element for the node
     */
    private Element build(FaultTreeNode node) {
      if (node == null) {
        throw new IllegalArgumentException("The fault tree has a node that is null");
      }
      if (node.isBasic()) {
        return buildBasicEvent(node);
      }
      if (gates.containsKey(node)) {
        Element finished = gates.get(node);
        if (finished == null) {
          throw new IllegalArgumentException("Gate '" + node.name + "' is an input to itself");
        }
        return finished;
      }
      gates.put(node, null);
      Element gate = buildGate(node);
      gates.put(node, gate);
      return gate;
    }

    /**
     * Copies a basic event, or finds the one that already has the name.
     *
     * @param node basic event
     * @return the element for the part
     */
    private Element buildBasicEvent(FaultTreeNode node) {
      if (node.name == null || node.name.trim().isEmpty()) {
        throw new IllegalArgumentException("Each basic event needs a name, because the name tells which part it is");
      }
      Element event = basicEvents.get(node.name);
      if (event == null) {
        event = add(node.name);
        event.probability = node.basicProbability;
        basicEvents.put(node.name, event);
      } else if (Double.compare(event.probability, node.basicProbability) != 0) {
        throw new IllegalArgumentException("Basic event '" + node.name + "' has two probabilities, " + event.probability
            + " and " + node.basicProbability + ". Events with the same name are the same part;"
            + " give different parts different names.");
      }
      return event;
    }

    /**
     * Copies a gate after its inputs.
     *
     * @param node gate
     * @return the element for the gate
     */
    private Element buildGate(FaultTreeNode node) {
      int inputCount = node.children.size();
      if (inputCount == 0) {
        throw new IllegalArgumentException("Gate '" + node.name + "' has no inputs");
      }
      if (!(node.betaCCF >= 0.0 && node.betaCCF <= 1.0)) {
        throw new IllegalArgumentException(
            "Gate '" + node.name + "' has beta factor " + node.betaCCF + ", which is not between 0 and 1");
      }
      Element[] inputs = new Element[inputCount];
      for (int i = 0; i < inputCount; i++) {
        inputs[i] = build(node.children.get(i));
        inputs[i].uses++;
      }
      Element gate = add(node.name);
      gate.inputs = inputs;
      gate.failuresNeeded = failuresNeeded(node);
      gate.commonCauseFraction = node.betaCCF;
      return gate;
    }

    /**
     * Finds how many inputs must fail. OR needs one, AND needs all and a voting gate has its own number.
     *
     * @param node gate
     * @return number of inputs that must fail
     */
    private int failuresNeeded(FaultTreeNode node) {
      int inputCount = node.children.size();
      switch (node.gate) {
      case AND:
        return inputCount;
      case OR:
        return 1;
      case VOTING:
        if (node.kOfN < 1 || node.kOfN > inputCount) {
          throw new IllegalArgumentException(
              "Voting gate '" + node.name + "' needs " + node.kOfN + " failures but has " + inputCount + " inputs");
        }
        return node.kOfN;
      default:
        throw new IllegalStateException("Unknown gate: " + node.gate);
      }
    }

    /**
     * Adds an element to the model.
     *
     * @param name name in the fault tree
     * @return new element
     */
    private Element add(String name) {
      Element element = new Element(elements.size(), name);
      elements.add(element);
      return element;
    }
  }
}
