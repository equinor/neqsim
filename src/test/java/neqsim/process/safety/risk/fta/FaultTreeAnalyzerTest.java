package neqsim.process.safety.risk.fta;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FaultTreeAnalyzerTest {

  @Test
  void andGateIsProductOfBasics() {
    FaultTreeNode a = FaultTreeNode.basic("A", 0.1);
    FaultTreeNode b = FaultTreeNode.basic("B", 0.2);
    FaultTreeNode and = FaultTreeNode.and("Both fail", a, b);
    FaultTreeAnalyzer fa = new FaultTreeAnalyzer();
    assertEquals(0.02, fa.topEventProbability(and), 1.0e-9);
  }

  @Test
  void orGateIsRareEventComplement() {
    FaultTreeNode a = FaultTreeNode.basic("A", 0.1);
    FaultTreeNode b = FaultTreeNode.basic("B", 0.2);
    FaultTreeNode or = FaultTreeNode.or("Either fail", a, b);
    FaultTreeAnalyzer fa = new FaultTreeAnalyzer();
    // 1 - (1-0.1)*(1-0.2) = 1 - 0.72 = 0.28
    assertEquals(0.28, fa.topEventProbability(or), 1.0e-9);
  }

  @Test
  void votingTwoOfThree() {
    FaultTreeNode a = FaultTreeNode.basic("A", 0.1);
    FaultTreeNode b = FaultTreeNode.basic("B", 0.1);
    FaultTreeNode c = FaultTreeNode.basic("C", 0.1);
    FaultTreeNode g = FaultTreeNode.voting("2oo3", 2, a, b, c);
    FaultTreeAnalyzer fa = new FaultTreeAnalyzer();
    // P(>=2 of 3) = 3*0.01*0.9 + 0.001 = 0.028
    assertEquals(0.028, fa.topEventProbability(g), 1.0e-9);
  }

  @Test
  void betaFactorChangesORProbability() {
    // β-factor model on an OR gate decomposes the failure rate into independent and
    // common-mode contributions. For an OR (single-failure) configuration the resulting
    // probability is a convex combination of the independent disjunction and the
    // common-mode (basic) probability — i.e. it is always lower than pure independent
    // disjunction. The test verifies that CCF measurably alters the result.
    FaultTreeNode a = FaultTreeNode.basic("A", 0.01);
    FaultTreeNode b = FaultTreeNode.basic("B", 0.01);
    FaultTreeAnalyzer fa = new FaultTreeAnalyzer();
    double pInd = fa.topEventProbability(FaultTreeNode.or("any", a, b));
    double pCcf = fa.topEventProbability(FaultTreeNode.or("any", a, b).withCCF(0.10));
    assertTrue(Math.abs(pCcf - pInd) > 1.0e-6);
  }

  @Test
  void minimalCutSets() {
    FaultTreeNode a = FaultTreeNode.basic("A", 0.1);
    FaultTreeNode b = FaultTreeNode.basic("B", 0.1);
    FaultTreeNode c = FaultTreeNode.basic("C", 0.1);
    // top = (A AND B) OR C → cut sets {C}, {A, B}
    FaultTreeNode top = FaultTreeNode.or("top", FaultTreeNode.and("ab", a, b), c);
    FaultTreeAnalyzer fa = new FaultTreeAnalyzer();
    Set<List<String>> cs = fa.minimalCutSets(top, 3);
    assertEquals(2, cs.size());
  }

  private static final double P = 0.01;
  private static final double BETA = 0.1;
  private final FaultTreeAnalyzer analyzer = new FaultTreeAnalyzer();

  @Test
  void commonCauseIsUsedForAndGate() {
    FaultTreeNode valves = FaultTreeNode.and("fail to close", event("ESV-1"), event("ESV-2")).withCCF(BETA);
    // (1 - 0.1) * 0.01^2 + 0.1 * 0.01
    assertEquals(0.00109, analyzer.topEventProbability(valves), 1.0e-12);
  }

  @Test
  void commonCauseIsUsedForVotingGate() {
    FaultTreeNode votes = FaultTreeNode.voting("2oo3", 2, event("PT-1"), event("PT-2"), event("PT-3")).withCCF(BETA);
    // (1 - 0.1) * 0.000298 + 0.1 * 0.01
    assertEquals(0.0012682, analyzer.topEventProbability(votes), 1.0e-12);
  }

  @Test
  void commonCauseLimitsAreIndependentAndFullyDependent() {
    FaultTreeNode strong = FaultTreeNode.basic("strong", 0.02);
    FaultTreeNode weak = FaultTreeNode.basic("weak", 0.05);
    assertEquals(0.001, analyzer.topEventProbability(FaultTreeNode.and("g", strong, weak).withCCF(0.0)), 1.0e-15);
    assertEquals(0.05, analyzer.topEventProbability(FaultTreeNode.and("g", strong, weak).withCCF(1.0)), 1.0e-15);
  }

  @Test
  void sharedPowerSupplyIsOnePart() {
    // Two separate objects with the same name are the same power supply.
    FaultTreeNode first = FaultTreeNode.or("PT-1 out", event("PT-1"), event("Power"));
    FaultTreeNode second = FaultTreeNode.or("PT-2 out", event("PT-2"), event("Power"));
    FaultTreeNode top = FaultTreeNode.and("no signal", first, second);
    assertEquals(P + (1.0 - P) * P * P, analyzer.topEventProbability(top), 1.0e-15);
    assertEquals(Arrays.asList(Arrays.asList("Power"), Arrays.asList("PT-1", "PT-2")),
        new ArrayList<>(analyzer.minimalCutSets(top, 3)));
  }

  @Test
  void samePartTwiceInOneGateIsOnePart() {
    assertEquals(P, analyzer.topEventProbability(FaultTreeNode.and("and", event("A"), event("A"))), 1.0e-15);
    assertEquals(P, analyzer.topEventProbability(FaultTreeNode.or("or", event("A"), event("A"))), 1.0e-15);
    // Two of the three votes come from A, so A alone is enough and B alone is not.
    assertEquals(P, analyzer.topEventProbability(FaultTreeNode.voting("vote", 2, event("A"), event("A"), event("B"))),
        1.0e-15);
  }

  @Test
  void commonCauseAndSharedPartTogetherFollowTheFormula() {
    FaultTreeNode top = FaultTreeNode.and("no signal", FaultTreeNode.or("1", event("PT-1"), event("Power")),
        FaultTreeNode.or("2", event("PT-2"), event("Power"))).withCCF(BETA);
    double independent = P + (1.0 - P) * P * P;
    double oneTransmitter = 1.0 - (1.0 - P) * (1.0 - P);
    assertEquals((1.0 - BETA) * independent + BETA * oneTransmitter, analyzer.topEventProbability(top), 1.0e-15);
  }

  @Test
  void reusedGateWithCommonCauseKeepsItsOwnProbability() {
    FaultTreeNode power = FaultTreeNode.and("no power", event("Feed A"), event("Feed B")).withCCF(BETA);
    FaultTreeNode top = FaultTreeNode.and("no signal", FaultTreeNode.or("1", event("PT-1"), power),
        FaultTreeNode.or("2", event("PT-2"), power));
    double noPower = 0.00109;
    assertEquals(noPower + (1.0 - noPower) * P * P, analyzer.topEventProbability(top), 1.0e-15);
  }

  @Test
  void commonCauseWithPartsSharedOutsideTheGateIsNeverTooLow() {
    // The valve pair is written twice instead of reused, and each valve is also used alone.
    FaultTreeNode pair = FaultTreeNode.and("pair", event("V1"), event("V2")).withCCF(BETA);
    FaultTreeNode samePair = FaultTreeNode.and("same pair", event("V1"), event("V2")).withCCF(BETA);
    double probability = analyzer.topEventProbability(FaultTreeNode.or("top", pair, samePair));
    assertTrue(probability >= 0.00109, "too low: " + probability);
    assertTrue(probability <= 2.0 * P, "above the probability that any of the valves fails: " + probability);
  }

  @Test
  void randomTreesAgreeWithCountOverAllCombinations() {
    Random random = new Random(820);
    for (int run = 0; run < 2000; run++) {
      FaultTreeNode[] events = new FaultTreeNode[7];
      for (int i = 0; i < events.length; i++) {
        double probability = random.nextInt(10) == 0 ? random.nextInt(2) : random.nextDouble();
        events[i] = FaultTreeNode.basic("E" + i, probability);
      }
      List<FaultTreeNode> gates = new ArrayList<>();
      FaultTreeNode top = randomGate(random, events, gates, 3);
      String message = "random tree " + run;
      assertEquals(countedProbability(top, events), analyzer.topEventProbability(top), 1.0e-12, message);
      for (int size = 0; size <= events.length; size += 3) {
        assertEquals(countedCutSets(top, events, size), analyzer.minimalCutSets(top, size), message);
      }
    }
  }

  @Test
  void cutSetsAreFoundForMoreThanThirtyEvents() {
    for (int number : new int[] {24, 31, 32, 33, 70}) {
      FaultTreeNode[] events = new FaultTreeNode[number];
      for (int i = 0; i < number; i++) {
        events[i] = event("E" + i);
      }
      Set<List<String>> cutSets = assertTimeoutPreemptively(Duration.ofSeconds(10),
          () -> analyzer.minimalCutSets(FaultTreeNode.or("any", events), 2));
      assertEquals(number, cutSets.size());
      assertEquals(number * (number - 1) / 2,
          analyzer.minimalCutSets(FaultTreeNode.voting("two", 2, events), 2).size());
      // At least one of n events, 1 - 0.99^n, for a gate with more inputs than an int has bits.
      assertEquals(1.0 - Math.pow(1.0 - P, number),
          analyzer.topEventProbability(FaultTreeNode.voting("one", 1, events)), 1.0e-12);
    }
  }

  @Test
  void verySmallProbabilitiesAreNotRoundedToZero() {
    FaultTreeNode top = FaultTreeNode.or("any", FaultTreeNode.basic("A", 1.0e-18), FaultTreeNode.basic("B", 2.0e-18));
    assertEquals(3.0e-18, analyzer.topEventProbability(top), 1.0e-30);
  }

  @Test
  void twentySharedPartsAreCalculatedAndMoreGiveAnError() {
    // Both sides need all shared parts to work, so each side fails when any of them fails.
    assertEquals(1.0 - Math.pow(1.0 - P, 20),
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> analyzer.topEventProbability(treeWithSharedParts(20))),
        1.0e-12);
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> analyzer.topEventProbability(treeWithSharedParts(21)));
    assertTrue(error.getMessage().contains("more than 20"), error.getMessage());
  }

  @Test
  void tooManyCutSetsGiveAnError() {
    FaultTreeNode[] events = new FaultTreeNode[40];
    for (int i = 0; i < events.length; i++) {
      events[i] = event("E" + i);
    }
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> analyzer.minimalCutSets(FaultTreeNode.voting("half", 20, events), 40));
    assertTrue(error.getMessage().contains("maxCardinality"), error.getMessage());
  }

  @Test
  void treesWithoutClearMeaningAreRefused() {
    assertRefused("two probabilities",
        FaultTreeNode.and("top", FaultTreeNode.basic("A", 0.1), FaultTreeNode.basic("A", 0.2)));
    assertRefused("no inputs", FaultTreeNode.and("empty"));
    assertRefused("needs 0 failures", FaultTreeNode.voting("vote", 0, event("A"), event("B")));
    assertRefused("needs 3 failures", FaultTreeNode.voting("vote", 3, event("A"), event("B")));
    assertRefused("needs a name", FaultTreeNode.or("top", event(" "), event("B")));
    assertRefused("null", FaultTreeNode.or("top", event("A"), null));
    FaultTreeNode loop = FaultTreeNode.or("loop", event("A"));
    loop.children.add(FaultTreeNode.and("inner", event("B"), loop));
    assertRefused("input to itself", loop);
    FaultTreeNode badBeta = FaultTreeNode.and("beta", event("A"), event("B"));
    badBeta.betaCCF = 1.5;
    assertRefused("beta factor", badBeta);
    assertThrows(IllegalArgumentException.class, () -> FaultTreeNode.basic("A", Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> FaultTreeNode.or("top", event("A")).withCCF(Double.NaN));
  }

  /** The fault tree example in docs/safety/event_fault_trees.md. */
  @Test
  void documentationExample() {
    FaultTreeNode power = FaultTreeNode.basic("Power supply", 1.0e-3);
    FaultTreeNode sensors = FaultTreeNode.voting("2oo3 PT", 2, FaultTreeNode.basic("PT-1", 1.0e-2),
        FaultTreeNode.basic("PT-2", 1.0e-2), FaultTreeNode.basic("PT-3", 1.0e-2)).withCCF(0.10);
    FaultTreeNode valves = FaultTreeNode
        .and("Valves stay open", FaultTreeNode.basic("ESV-1", 5.0e-3), FaultTreeNode.basic("ESV-2", 5.0e-3))
        .withCCF(0.10);
    FaultTreeNode top = FaultTreeNode.or("ESD fails", FaultTreeNode.or("No signal", sensors, power),
        FaultTreeNode.or("No closing", valves, power));

    double probability = analyzer.topEventProbability(top);
    Set<List<String>> cutSets = analyzer.minimalCutSets(top, 3);

    double expected = 1.0 - (1.0 - 1.0e-3) * (1.0 - 0.0012682) * (1.0 - (0.9 * 2.5e-5 + 0.1 * 5.0e-3));
    assertEquals(expected, probability, 1.0e-12);
    assertEquals(2.788e-3, probability, 1.0e-6);
    assertEquals(5, cutSets.size());
    assertEquals(Arrays.asList("Power supply"), cutSets.iterator().next());
  }

  /** The fault tree example in the skill neqsim-hazid-fmea-eta-fta. */
  @Test
  void skillExample() {
    FaultTreeNode bothFail = FaultTreeNode
        .and("Both PSVs fail", FaultTreeNode.basic("PSV-A fails", 0.005), FaultTreeNode.basic("PSV-B fails", 0.005))
        .withCCF(0.10);
    assertEquals(5.225e-4, analyzer.topEventProbability(bothFail), 1.0e-12);
    assertEquals(1, analyzer.minimalCutSets(bothFail, 4).size());
  }

  private static FaultTreeNode event(String name) {
    return FaultTreeNode.basic(name, P);
  }

  private void assertRefused(String expectedText, FaultTreeNode tree) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> analyzer.topEventProbability(tree));
    assertTrue(error.getMessage().contains(expectedText), error.getMessage());
    assertThrows(IllegalArgumentException.class, () -> analyzer.minimalCutSets(tree, 3));
  }

  private static FaultTreeNode treeWithSharedParts(int number) {
    FaultTreeNode[] events = new FaultTreeNode[number];
    for (int i = 0; i < number; i++) {
      events[i] = event("E" + i);
    }
    return FaultTreeNode.and("top", FaultTreeNode.or("left", events), FaultTreeNode.or("right", events));
  }

  /** Makes a gate with random inputs. Earlier gates are sometimes used again. */
  private static FaultTreeNode randomGate(Random random, FaultTreeNode[] events, List<FaultTreeNode> gates,
      int levels) {
    FaultTreeNode[] inputs = new FaultTreeNode[1 + random.nextInt(4)];
    for (int i = 0; i < inputs.length; i++) {
      if (levels == 0 || random.nextInt(3) == 0) {
        inputs[i] = events[random.nextInt(events.length)];
      } else if (!gates.isEmpty() && random.nextInt(3) == 0) {
        inputs[i] = gates.get(random.nextInt(gates.size()));
      } else {
        inputs[i] = randomGate(random, events, gates, levels - 1);
      }
    }
    FaultTreeNode gate;
    switch (random.nextInt(3)) {
    case 0:
      gate = FaultTreeNode.and("and", inputs);
      break;
    case 1:
      gate = FaultTreeNode.or("or", inputs);
      break;
    default:
      gate = FaultTreeNode.voting("vote", 1 + random.nextInt(inputs.length), inputs);
      break;
    }
    gates.add(gate);
    return gate;
  }

  /** Adds the probability of each combination of failed and working events that gives the top event. */
  private static double countedProbability(FaultTreeNode top, FaultTreeNode[] events) {
    double total = 0.0;
    for (int combination = 0; combination < 1 << events.length; combination++) {
      if (happens(top, namesIn(combination, events))) {
        double probability = 1.0;
        for (int i = 0; i < events.length; i++) {
          boolean failed = (combination >> i & 1) == 1;
          probability *= failed ? events[i].basicProbability : 1.0 - events[i].basicProbability;
        }
        total += probability;
      }
    }
    return total;
  }

  /** Finds the combinations that give the top event, and where each single event is needed. */
  private static Set<List<String>> countedCutSets(FaultTreeNode top, FaultTreeNode[] events, int maxCardinality) {
    Set<List<String>> cutSets = new HashSet<>();
    for (int combination = 1; combination < 1 << events.length; combination++) {
      List<String> names = namesIn(combination, events);
      boolean minimal = names.size() <= maxCardinality && happens(top, names);
      for (int i = 0; minimal && i < names.size(); i++) {
        List<String> oneLess = new ArrayList<>(names);
        oneLess.remove(i);
        minimal = !happens(top, oneLess);
      }
      if (minimal) {
        cutSets.add(names);
      }
    }
    return cutSets;
  }

  private static List<String> namesIn(int combination, FaultTreeNode[] events) {
    List<String> names = new ArrayList<>();
    for (int i = 0; i < events.length; i++) {
      if ((combination >> i & 1) == 1) {
        names.add(events[i].name);
      }
    }
    return names;
  }

  private static boolean happens(FaultTreeNode node, List<String> failed) {
    if (node.isBasic()) {
      return failed.contains(node.name);
    }
    int count = 0;
    for (FaultTreeNode child : node.children) {
      count += happens(child, failed) ? 1 : 0;
    }
    switch (node.gate) {
    case AND:
      return count == node.children.size();
    case OR:
      return count > 0;
    default:
      return count >= node.kOfN;
    }
  }
}
