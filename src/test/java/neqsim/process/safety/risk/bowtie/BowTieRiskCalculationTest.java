package neqsim.process.safety.risk.bowtie;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.safety.hazid.MahBowTieBuilder;
import neqsim.process.safety.hazid.MahCatalogue;
import neqsim.process.safety.hazid.MahType;
import neqsim.process.safety.risk.bowtie.BowTieModel.Barrier;
import neqsim.process.safety.risk.bowtie.BowTieModel.BarrierType;
import neqsim.process.safety.risk.bowtie.BowTieModel.Consequence;
import neqsim.process.safety.risk.bowtie.BowTieModel.Threat;
import neqsim.process.safety.risk.sis.SafetyInstrumentedFunction;

/**
 * Checks that a bow-tie gives credit for a barrier only on the paths where the barrier acts.
 *
 * @author NeqSim Development Team
 * @version 1.0
 */
class BowTieRiskCalculationTest {
  private static final double TOLERANCE = 1.0e-12;

  /**
   * Adds a barrier to a model.
   *
   * @param model the bow-tie
   * @param id barrier ID, also used as name
   * @param pfd probability of failure on demand
   * @param type side of the diagram where the barrier acts
   * @return the new barrier
   */
  private static Barrier addBarrier(BowTieModel model, String id, double pfd, BarrierType type) {
    Barrier barrier = new Barrier(id, id, pfd);
    barrier.setBarrierType(type);
    model.addBarrier(barrier);
    return barrier;
  }

  /**
   * Creates an invented overpressure case with three threats. The last threat has no barrier.
   *
   * @return bow-tie with links
   */
  private static BowTieModel createSeparatorCase() {
    BowTieModel model = new BowTieModel("H1", "Overpressure in separator");
    model.addThreat(new Threat("T1", "Blocked outlet", 0.1));
    model.addThreat(new Threat("T2", "External fire", 0.01));
    model.addThreat(new Threat("T3", "Corrosion leak", 0.02));
    model.addConsequence(new Consequence("C1", "Fire", 5));
    model.addConsequence(new Consequence("C2", "Pollution", 3));
    addBarrier(model, "HIPPS", 1.0e-3, BarrierType.PREVENTION);
    addBarrier(model, "PFP", 0.1, BarrierType.PREVENTION);
    addBarrier(model, "ESD", 0.05, BarrierType.MITIGATION);
    addBarrier(model, "Bund", 0.2, BarrierType.MITIGATION);
    model.linkBarrierToThreat("T1", "HIPPS");
    model.linkBarrierToThreat("T2", "PFP");
    model.linkBarrierToConsequence("C1", "ESD");
    model.linkBarrierToConsequence("C2", "Bund");
    return model;
  }

  @Test
  void eachThreatIsReducedOnlyByItsOwnBarriers() {
    BowTieModel model = createSeparatorCase();
    model.calculateRisk();

    assertEquals(0.13, model.getUnmitigatedFrequency(), TOLERANCE);
    assertEquals(0.0001, model.getMitigatedFrequencyForThreat("T1"), TOLERANCE);
    assertEquals(0.001, model.getMitigatedFrequencyForThreat("T2"), TOLERANCE);
    assertEquals(0.02, model.getMitigatedFrequencyForThreat("T3"), TOLERANCE);
    assertEquals(0.0211, model.getMitigatedFrequency(), TOLERANCE);
    assertEquals(0.13 / 0.0211, model.getTotalRRF(), 1.0e-9);
    assertTrue(model.getCalculationNotes().isEmpty());
  }

  @Test
  void eachConsequenceHasItsOwnFrequency() {
    BowTieModel model = createSeparatorCase();
    model.getConsequences().get(0).setProbability(0.5);
    model.calculateRisk();

    assertEquals(0.0211 * 0.5 * 0.05, model.getFrequencyForConsequence("C1"), TOLERANCE);
    assertEquals(0.0211 * 0.2, model.getFrequencyForConsequence("C2"), TOLERANCE);
  }

  @Test
  void barriersInSeriesAreMultipliedAndOnlyWorkingOnesCount() {
    BowTieModel model = new BowTieModel("H", "Hazard");
    model.addThreat(new Threat("T", "Threat", 0.5));
    Barrier first = addBarrier(model, "A", 0.1, BarrierType.PREVENTION);
    addBarrier(model, "B", 0.02, BarrierType.PREVENTION);
    model.linkBarrierToThreat("T", "A");
    model.linkBarrierToThreat("T", "B");
    model.linkBarrierToThreat("T", "B"); // the same link twice must not give credit twice

    model.calculateRisk();
    assertEquals(0.5 * 0.1 * 0.02, model.getMitigatedFrequency(), TOLERANCE);

    first.setFunctional(false);
    model.calculateRisk();
    assertEquals(0.5 * 0.02, model.getMitigatedFrequency(), TOLERANCE);

    model.getThreats().get(0).setActive(false);
    model.calculateRisk();
    assertEquals(0.0, model.getMitigatedFrequencyForThreat("T"), 0.0);
    assertEquals(0.0, model.getMitigatedFrequency(), 0.0);
    assertEquals(0.0, model.getTotalRRF(), 0.0);
  }

  @Test
  void barrierWithoutLinkActsEverywhereAndIsListed() {
    BowTieModel model = createSeparatorCase();
    addBarrier(model, "Procedure", 0.5, BarrierType.PREVENTION);
    model.calculateRisk();

    assertEquals(0.5 * 0.0211, model.getMitigatedFrequency(), TOLERANCE);
    assertEquals(1, model.getCalculationNotes().size());
    assertTrue(model.getCalculationNotes().get(0).startsWith("Barriers without a link"));
    assertTrue(model.getCalculationNotes().get(0).endsWith(": Procedure"));
    assertEquals(model.getCalculationNotes(), model.toMap().get("calculationNotes"));
    assertTrue(model.toVisualization().contains("Barriers without a link"));
    assertTrue(new BowTieSvgExporter(model).export().contains("Barriers without a link"));
  }

  @Test
  void barrierLinkedOnlyToTheOtherSideGetsNoCredit() {
    BowTieModel model = createSeparatorCase();
    addBarrier(model, "Deluge", 0.1, BarrierType.PREVENTION); // the type should have been MITIGATION
    model.linkBarrierToConsequence("C1", "Deluge");
    model.calculateRisk();

    assertEquals(0.0211, model.getMitigatedFrequency(), TOLERANCE);
    assertEquals(0.0211 * 0.05, model.getFrequencyForConsequence("C1"), TOLERANCE);
    assertTrue(model.getCalculationNotes().get(0).endsWith("not counted: Deluge"));
  }

  @Test
  void barrierOnBothSidesCountsOnceOnAPath() {
    BowTieModel model = new BowTieModel("H", "Hazard");
    model.addThreat(new Threat("T1", "With the barrier", 0.1));
    model.addThreat(new Threat("T2", "Without the barrier", 0.3));
    model.addConsequence(new Consequence("C", "Fire", 5));
    addBarrier(model, "ESD", 0.01, BarrierType.BOTH);
    model.linkBarrierToThreat("T1", "ESD");
    model.linkBarrierToConsequence("C", "ESD");
    model.calculateRisk();

    assertEquals(0.1 * 0.01 + 0.3, model.getMitigatedFrequency(), TOLERANCE);
    // On the path from T1 the barrier has already failed, so it can not also stop the fire.
    assertEquals(0.1 * 0.01 + 0.3 * 0.01, model.getFrequencyForConsequence("C"), TOLERANCE);
  }

  /**
   * Compares random bow-ties with a full count of all combinations of working and failed barriers. This check does not
   * use the multiplication rule of the model.
   */
  @Test
  void agreesWithCountOfAllBarrierStates() {
    Random random = new Random(780);
    for (int trial = 0; trial < 200; trial++) {
      BowTieModel model = new BowTieModel("H" + trial, "Random hazard");
      int barrierCount = 1 + random.nextInt(6);
      for (int i = 0; i < barrierCount; i++) {
        addBarrier(model, "B" + i, random.nextDouble(), BarrierType.values()[random.nextInt(3)])
            .setFunctional(random.nextInt(5) > 0);
      }
      for (int i = 0; i < 3; i++) {
        model.addThreat(new Threat("T" + i, "Threat", random.nextDouble()));
        model.addConsequence(new Consequence("C" + i, "Consequence", 1 + i));
        model.linkBarrierToThreat("T" + i, "B" + random.nextInt(barrierCount));
        model.linkBarrierToConsequence("C" + i, "B" + random.nextInt(barrierCount));
      }
      model.calculateRisk();

      double topEvent = 0.0;
      for (Threat threat : model.getThreats()) {
        topEvent += threat.getFrequency() * countFailures(model, threat.getLinkedBarrierIds(), null);
      }
      assertEquals(topEvent, model.getMitigatedFrequency(), TOLERANCE);
      for (Consequence consequence : model.getConsequences()) {
        double expected = 0.0;
        for (Threat threat : model.getThreats()) {
          expected += threat.getFrequency()
              * countFailures(model, threat.getLinkedBarrierIds(), consequence.getLinkedBarrierIds());
        }
        assertEquals(expected, model.getFrequencyForConsequence(consequence.getId()), TOLERANCE);
      }
    }
  }

  /**
   * Adds the probability of every combination of barrier states that lets a threat through.
   *
   * @param model bow-tie
   * @param threatLinks barriers linked to the threat
   * @param consequenceLinks barriers linked to the consequence, or null to stop at the top event
   * @return probability that no barrier stops the threat
   */
  private static double countFailures(BowTieModel model, List<String> threatLinks, List<String> consequenceLinks) {
    List<Barrier> barriers = model.getBarriers();
    double probability = 0.0;
    for (int state = 0; state < 1 << barriers.size(); state++) {
      double stateProbability = 1.0;
      boolean stopped = false;
      for (int i = 0; i < barriers.size(); i++) {
        Barrier barrier = barriers.get(i);
        boolean works = (state >> i & 1) == 1;
        stateProbability *= works ? 1.0 - barrier.getPfd() : barrier.getPfd();
        boolean before = barrier.getBarrierType() != BarrierType.MITIGATION && acts(model, barrier, threatLinks);
        boolean after = consequenceLinks != null && barrier.getBarrierType() != BarrierType.PREVENTION
            && acts(model, barrier, consequenceLinks);
        stopped |= works && barrier.isFunctional() && (before || after);
      }
      probability += stopped ? 0.0 : stateProbability;
    }
    return probability;
  }

  /**
   * Tells whether a barrier acts at one place in the diagram.
   *
   * @param model bow-tie
   * @param barrier the barrier
   * @param links barriers linked at this place
   * @return true if the barrier is linked here or nowhere
   */
  private static boolean acts(BowTieModel model, Barrier barrier, List<String> links) {
    String id = barrier.getId();
    boolean linked = model.getThreats().stream().anyMatch(threat -> threat.getLinkedBarrierIds().contains(id))
        || model.getConsequences().stream().anyMatch(item -> item.getLinkedBarrierIds().contains(id));
    return !linked || links.contains(id);
  }

  @ParameterizedTest
  @ValueSource(doubles = {-0.1, 1.0000001, 5.0, Double.NaN, Double.POSITIVE_INFINITY})
  void impossibleProbabilityIsRefused(double value) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> new Barrier("B1", "Barrier", value));
    assertTrue(error.getMessage().contains("PFD of barrier B1"));
    Barrier barrier = new Barrier("B1", "Barrier", 0.1);
    assertThrows(IllegalArgumentException.class, () -> barrier.setPfd(value));
    assertEquals(0.1, barrier.getPfd(), 0.0);
    Consequence consequence = new Consequence("C1", "Fire", 5);
    assertThrows(IllegalArgumentException.class, () -> consequence.setProbability(value));
  }

  @Test
  void impossibleFrequencyIsRefused() {
    assertThrows(IllegalArgumentException.class, () -> new Threat("T", "Threat", -1.0));
    Threat threat = new Threat("T", "Threat", 2.0);
    assertThrows(IllegalArgumentException.class, () -> threat.setFrequency(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> threat.setFrequency(Double.POSITIVE_INFINITY));
    assertEquals(2.0, threat.getFrequency(), 0.0);
  }

  @Test
  void unknownLinksAndDoubleIdsAreRefused() {
    BowTieModel model = createSeparatorCase();
    assertThrows(IllegalArgumentException.class, () -> model.linkBarrierToThreat("T9", "HIPPS"));
    assertThrows(IllegalArgumentException.class, () -> model.linkBarrierToThreat("T1", "HIPS"));
    assertThrows(IllegalArgumentException.class, () -> model.linkBarrierToConsequence("C9", "ESD"));
    assertThrows(IllegalArgumentException.class, () -> model.linkBarrierToConsequence("C1", "ESDD"));
    assertThrows(IllegalArgumentException.class, () -> model.addThreat(new Threat("T1", "Again", 0.1)));
    assertThrows(IllegalArgumentException.class, () -> model.addConsequence(new Consequence("C1", "Again", 1)));
    assertThrows(IllegalArgumentException.class, () -> model.addBarrier(new Barrier("ESD", "Again", 0.1)));

    // A link that is set directly on the threat is checked in the calculation.
    model.getThreats().get(2).linkBarrier("HIPS");
    IllegalStateException error = assertThrows(IllegalStateException.class, model::calculateRisk);
    assertTrue(error.getMessage().contains("Threat T3"));
    assertTrue(error.getMessage().contains("HIPS"));
  }

  @Test
  void resultsForOnePathNeedACalculationAndAKnownId() {
    BowTieModel model = createSeparatorCase();
    assertThrows(IllegalStateException.class, () -> model.getMitigatedFrequencyForThreat("T1"));
    assertThrows(IllegalStateException.class, () -> model.getFrequencyForConsequence("C1"));
    model.calculateRisk();
    assertThrows(IllegalArgumentException.class, () -> model.getMitigatedFrequencyForThreat("T9"));
    assertThrows(IllegalArgumentException.class, () -> model.getFrequencyForConsequence("C9"));
  }

  @Test
  void perfectBarrierGivesInfiniteRiskReduction() {
    BowTieModel model = new BowTieModel("H", "Hazard");
    model.addThreat(new Threat("T", "Threat", 0.1));
    addBarrier(model, "B", 0.0, BarrierType.PREVENTION);
    model.linkBarrierToThreat("T", "B");
    model.calculateRisk();
    assertEquals(0.0, model.getMitigatedFrequency(), 0.0);
    assertEquals(Double.POSITIVE_INFINITY, model.getTotalRRF(), 0.0);
    assertFalse(model.toJson().contains("Infinity"), "JSON cannot represent infinite risk reduction");
    assertTrue(new BowTieSvgExporter(model).export().contains("Risk Reduction: infinite<"));
  }

  @Test
  void smallRiskReductionIsShownWithOneDecimal() {
    BowTieModel model = createSeparatorCase();
    String svg = new BowTieSvgExporter(model).export();
    assertTrue(svg.contains("Mitigated Freq: 2.11e-02 /yr"));
    assertTrue(svg.contains("Risk Reduction: 6.2x"));
    assertTrue(model.toVisualization().contains("RRF: 6.2 "));
    assertEquals("10000", BowTieModel.formatRiskReduction(10000.0));
  }

  @ParameterizedTest
  @EnumSource(MahType.class)
  void readyMadeBowTieGivesNoFrequencyBeforeOwnValuesAreSet(MahType hazard) throws Exception {
    BowTieModel model = MahBowTieBuilder.build(hazard);
    model.calculateRisk();
    assertTrue(Double.isNaN(model.getUnmitigatedFrequency()));
    assertTrue(Double.isNaN(model.getMitigatedFrequency()));
    assertTrue(Double.isNaN(model.getTotalRRF()));
    assertTrue(Double.isNaN(model.getFrequencyForConsequence("C1")));
    assertTrue(model.getCalculationNotes().get(0).startsWith("Placeholder values"));
    assertEquals(MahCatalogue.mitigationBarriersFor(hazard).size(), model.getMitigationBarriers().size());
    assertTrue(MahCatalogue.barriersFor(hazard).containsAll(MahCatalogue.mitigationBarriersFor(hazard)));

    Map<?, ?> metrics = (Map<?, ?>) model.toMap().get("riskMetrics");
    assertNull(metrics.get("mitigatedFrequency"));
    assertFalse(model.toJson().contains("NaN"));
    String svg = new BowTieSvgExporter(model).export();
    assertTrue(svg.contains("Mitigated Freq: not calculated"));
    assertFalse(svg.contains("1.00e-03"));
    // Names with & or < must give valid XML also when they are shortened.
    DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));

    model.getThreats().forEach(threat -> threat.setFrequency(0.01));
    model.getBarriers().forEach(barrier -> barrier.setPfd(0.1));
    model.calculateRisk();
    double expected = 0.01 * model.getThreats().size() * Math.pow(0.1, model.getPreventionBarriers().size());
    assertEquals(expected, model.getMitigatedFrequency(), expected * 1.0e-9);
  }

  @Test
  void onlyResultsThatNeedAPlaceholderAreMissing() {
    BowTieModel model = createSeparatorCase();
    model.getBarriers().get(2).setPlaceholder(true); // ESD, acts only on C1
    model.calculateRisk();
    assertEquals(0.0211, model.getMitigatedFrequency(), TOLERANCE);
    assertTrue(Double.isNaN(model.getFrequencyForConsequence("C1")));
    assertEquals(0.0211 * 0.2, model.getFrequencyForConsequence("C2"), TOLERANCE);
  }

  @Test
  void shortenedNameWithAmpersandGivesValidXml() throws Exception {
    for (String name : new String[] {"Fire & gas detection", "Fire and g & x y z", "Pressure <100 & >50 bar"}) {
      BowTieModel model = new BowTieModel("H", name);
      model.addThreat(new Threat("T", name, 0.1));
      String svg = new BowTieSvgExporter(model).export();
      DocumentBuilderFactory.newInstance().newDocumentBuilder()
          .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    }
  }

  @Test
  void generatorDoesNotAddTheSameFunctionTwice() {
    ProcessSystem process = new ProcessSystem();
    process.add(new Separator("V-100"));
    BowTieAnalyzer analyzer = new BowTieAnalyzer("Study", process);
    analyzer.addAvailableSIF(SafetyInstrumentedFunction.builder().id("S1").name("HIPPS")
        .category(SafetyInstrumentedFunction.SIFCategory.HIPPS).sil(2).pfd(0.005).build());
    BowTieModel first = analyzer.autoGenerateFromProcess().get(0);
    analyzer.autoGenerateFromProcess();
    analyzer.calculateRisk();
    assertEquals(1, first.getBarriers().size());
    assertEquals(200.0, first.getTotalRRF(), 1.0e-9);
  }
}
