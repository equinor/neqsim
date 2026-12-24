package neqsim.process.fielddevelopment.tieback;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import neqsim.process.fielddevelopment.concept.FieldConcept;
import neqsim.process.fielddevelopment.concept.InfrastructureInput;
import neqsim.process.fielddevelopment.concept.ReservoirInput;
import neqsim.process.fielddevelopment.concept.WellsInput;
import neqsim.process.fielddevelopment.reporting.FieldDevelopmentReportExporter;

/**
 * Tests that a comparison of tie-back hosts uses the right rate, distance and volume.
 *
 * <p>
 * All fields and hosts are invented. The discovery is at 61.0 N, 3.0 E, with one host 20 km and one host 90 km to the
 * north.
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
class TiebackHostComparisonTest {
  private static final double DISCOVERY_LATITUDE = 61.0;
  private static final double DISCOVERY_LONGITUDE = 3.0;

  /**
   * Creates a host with 10 MSm3/d free gas capacity and 20,000 bbl/d free oil capacity.
   *
   * @param name host name
   * @param latitude latitude in degrees
   * @return host facility
   */
  private static HostFacility host(String name, double latitude) {
    return HostFacility.builder(name).location(latitude, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
        .spareOilCapacity(20000.0).minTieInPressure(60.0).build();
  }

  /**
   * Creates the near and the far host.
   *
   * @return list with the two hosts
   */
  private static List<HostFacility> nearAndFar() {
    return Arrays.asList(host("Near", 61.18), host("Far", 61.81));
  }

  /**
   * Creates a concept with four wells.
   *
   * @param reservoir reservoir builder with the fluid type and volume
   * @param rate rate per well
   * @param unit rate unit
   * @param tiebackKm tie-back length in the concept in km
   * @return field concept
   */
  private static FieldConcept concept(ReservoirInput.Builder reservoir, double rate, String unit, double tiebackKm) {
    return FieldConcept.builder("Find")
        .reservoir(reservoir.reservoirPressure(350.0).reservoirTemperature(90.0).build())
        .wells(WellsInput.builder().producerCount(4).ratePerWell(rate, unit).tubeheadPressure(180.0).build())
        .infrastructure(InfrastructureInput.subseaTieback().tiebackLength(tiebackKm).waterDepth(350.0).build()).build();
  }

  /**
   * Creates a rich gas reservoir with 70 % recovery.
   *
   * @param volume volume in place
   * @param unit volume unit
   * @return reservoir builder
   */
  private static ReservoirInput.Builder gas(double volume, String unit) {
    return ReservoirInput.richGas().resourceEstimate(volume, unit).recoveryFactor(0.7);
  }

  /**
   * Evaluates the concept against the near host only.
   *
   * @param concept field concept
   * @return evaluated option
   */
  private static TiebackOption evaluateNear(FieldConcept concept) {
    return new TiebackAnalyzer().evaluateSingleTieback(concept, host("Near", 61.18), DISCOVERY_LATITUDE,
        DISCOVERY_LONGITUDE);
  }

  @Test
  void sameGasRateInTwoUnitsGivesTheSameValue() {
    TiebackOption sm3 = evaluateNear(concept(gas(30.0, "GSm3"), 1.5e6, "Sm3/d", 0.0));
    TiebackOption msm3 = evaluateNear(concept(gas(30.0, "GSm3"), 1.5, "MSm3/day", 0.0));

    assertEquals(6.0, msm3.getMaxProductionRate(), 1.0e-12);
    assertEquals(21.0, msm3.getRecoverableReserves(), 1.0e-9);
    assertEquals(sm3.getNpvMusd(), msm3.getNpvMusd(), 1.0e-6);
    assertEquals(sm3.getTotalCapexMusd(), msm3.getTotalCapexMusd(), 1.0e-9);
    assertEquals(sm3.getArrivalPressureBara(), msm3.getArrivalPressureBara(), 1.0e-6);
    assertEquals(sm3.getPipelineDiameterInches(), msm3.getPipelineDiameterInches(), 0.0);
  }

  @Test
  void sameOilRateInTwoUnitsGivesTheSameValue() {
    TiebackOption barrels = evaluateNear(concept(ReservoirInput.blackOil(), 5000.0, "bbl/d", 0.0));
    TiebackOption cubicMetres = evaluateNear(concept(ReservoirInput.blackOil(), 5000.0 * 0.158987, "Sm3/d", 0.0));

    // The rate is exactly the free capacity of the host, so the conversion must not add a rounding error.
    assertTrue(barrels.isFeasible(), barrels.getInfeasibilityReason());
    assertEquals(20000.0, barrels.getMaxProductionRate(), 0.0);
    assertEquals(20000.0, cubicMetres.getMaxProductionRate(), 1.0e-6);
    assertEquals(36.0, barrels.getRecoverableReserves(), 1.0e-9);
  }

  @Test
  void unknownRateUnitIsRefused() {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
        () -> evaluateNear(concept(gas(30.0, "GSm3"), 50.0, "MMscf/d", 0.0)));
    assertTrue(error.getMessage().contains("MMscf/d"));
    // An oil rate says nothing about how much gas a gas field delivers.
    assertThrows(IllegalArgumentException.class,
        () -> evaluateNear(concept(gas(30.0, "GSm3"), 5000.0, "bbl/d", 0.0)));
    assertThrows(IllegalArgumentException.class,
        () -> evaluateNear(concept(ReservoirInput.blackOil(), 5.0, "kbbl/d", 0.0)));
    assertThrows(IllegalArgumentException.class,
        () -> evaluateNear(concept(ReservoirInput.blackOil(), 5000.0, null, 0.0)));
  }

  @Test
  void rateAboveFreeCapacityIsNotFeasibleInBothUnits() {
    TiebackOption sm3 = evaluateNear(concept(gas(30.0, "GSm3"), 3.0e6, "Sm3/d", 0.0));
    TiebackOption msm3 = evaluateNear(concept(gas(30.0, "GSm3"), 3.0, "MSm3/d", 0.0));

    assertFalse(sm3.isFeasible());
    assertFalse(msm3.isFeasible());
    assertTrue(msm3.getInfeasibilityReason().contains("capacity"));
    assertEquals("-", msm3.getHydraulicStatus());
  }

  @Test
  void severalHostsGetTheirOwnDistance() {
    TiebackReport report = new TiebackAnalyzer().analyze(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 30.0), nearAndFar(),
        DISCOVERY_LATITUDE, DISCOVERY_LONGITUDE);

    TiebackOption near = report.getOptionByHost("Near");
    TiebackOption far = report.getOptionByHost("Far");
    assertEquals(20.0, near.getDistanceKm(), 0.1);
    assertEquals(90.1, far.getDistanceKm(), 0.1);
    assertEquals("coordinates", near.getDistanceBasis());
    assertTrue(near.getNpvMusd() > far.getNpvMusd());
    assertEquals("Near", report.getBestFeasibleOption().getHostName());
  }

  @Test
  void singleHostKeepsTheTiebackLengthOfTheConcept() {
    TiebackReport report = new TiebackAnalyzer().analyze(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 30.0),
        Collections.singletonList(host("Near", 61.18)), DISCOVERY_LATITUDE, DISCOVERY_LONGITUDE);

    assertEquals(30.0, report.getBestOption().getDistanceKm(), 0.0);
    assertEquals("tie-back length in the concept", report.getBestOption().getDistanceBasis());
  }

  @Test
  void hostWithoutLocationUsesTheConceptLengthAndSaysSo() {
    HostFacility unplaced = HostFacility.builder("Unplaced").waterDepth(300.0).spareGasCapacity(10.0).build();
    List<HostFacility> hosts = new ArrayList<HostFacility>(nearAndFar());
    hosts.add(unplaced);

    TiebackOption option = new TiebackAnalyzer()
        .analyze(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 30.0), hosts, DISCOVERY_LATITUDE, DISCOVERY_LONGITUDE)
        .getOptionByHost("Unplaced");

    assertEquals(30.0, option.getDistanceKm(), 0.0);
    assertTrue(option.getDistanceBasis().contains("location is missing"));

    // The same holds when no host has a location and the discovery location is not given either.
    TiebackReport unplacedOnly = new TiebackAnalyzer().analyze(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 30.0),
        Arrays.asList(unplaced, HostFacility.builder("Also unplaced").spareGasCapacity(10.0).build()));
    for (TiebackOption unplacedOption : unplacedOnly.getOptions()) {
      assertEquals(30.0, unplacedOption.getDistanceKm(), 0.0);
    }
  }

  @Test
  void assumedDiscoveryLocationIsReported() {
    TiebackReport report = new TiebackAnalyzer().analyze(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 30.0),
        nearAndFar());

    // The discovery is assumed 30 km north of the first host, which is 40 km south of the second.
    assertEquals(30.0, report.getOptionByHost("Near").getDistanceKm(), 1.0e-6);
    assertEquals(40.05, report.getOptionByHost("Far").getDistanceKm(), 0.05);
    assertTrue(report.getSummary().contains("assumed discovery location"));
  }

  @Test
  void productionStopsAtTheRecoverableVolume() {
    TiebackOption small = evaluateNear(concept(gas(5.0, "GSm3"), 1.5, "MSm3/d", 0.0));
    TiebackOption large = evaluateNear(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 0.0));
    TiebackOption oilEquivalent = evaluateNear(concept(gas(30.0 * 6.28981, "MMboe"), 1.5, "MSm3/d", 0.0));

    assertEquals(3.5, small.getRecoverableReserves(), 1.0e-9);
    assertEquals(21.0, large.getRecoverableReserves(), 1.0e-9);
    assertTrue(small.getNpvMusd() < large.getNpvMusd());
    assertTrue(small.getFieldLifeYears() < large.getFieldLifeYears());
    assertEquals("limited by the recoverable volume", small.getProductionBasis());
    assertEquals(large.getRecoverableReserves(), oilEquivalent.getRecoverableReserves(), 1.0e-9);
    assertEquals(large.getNpvMusd(), oilEquivalent.getNpvMusd(), 1.0e-6);
  }

  @Test
  void productionBasisTellsWhenTheVolumeDoesNotLimit() {
    TiebackOption rateLimited = evaluateNear(concept(gas(300.0, "GSm3"), 1.5, "MSm3/d", 0.0));
    assertTrue(rateLimited.getRecoverableReserves() < 210.0);
    assertTrue(rateLimited.getProductionBasis().startsWith("limited by the well rate"));

    // A gas volume does not tell how much oil there is, so it must not be used as barrels.
    TiebackOption wrongVolumeUnit = evaluateNear(
        concept(ReservoirInput.blackOil().resourceEstimate(25.0, "GSm3"), 5000.0, "bbl/d", 0.0));
    assertTrue(wrongVolumeUnit.getRecoverableReserves() > 1.0);
    assertTrue(wrongVolumeUnit.getProductionBasis().contains("GSm3 is not an oil volume"));
  }

  @Test
  void nothingToProduceIsNotFeasible() {
    TiebackOption noVolume = evaluateNear(concept(gas(0.0, "GSm3"), 1.5, "MSm3/d", 0.0));
    TiebackOption noRate = evaluateNear(concept(gas(30.0, "GSm3"), 0.0, "MSm3/d", 0.0));
    TiebackOption unknownRate = evaluateNear(concept(gas(30.0, "GSm3"), Double.NaN, "MSm3/d", 0.0));

    for (TiebackOption option : Arrays.asList(noVolume, noRate, unknownRate)) {
      assertFalse(option.isFeasible());
      assertTrue(option.getInfeasibilityReason().startsWith("No production"));
    }
  }

  @Test
  void failedHydraulicCheckIsShownInEveryTable() {
    TiebackReport report = new TiebackAnalyzer().analyze(concept(gas(30.0, "GSm3"), 1.5, "MSm3/d", 0.0), nearAndFar(),
        DISCOVERY_LATITUDE, DISCOVERY_LONGITUDE);
    TiebackOption far = report.getOptionByHost("Far");

    assertTrue(far.isFeasible());
    assertFalse(far.isHydraulicFeasible());
    assertEquals("PASS", report.getOptionByHost("Near").getHydraulicStatus());
    assertEquals("CHECK", far.getHydraulicStatus());
    assertTrue(report.getSummary().contains("hydraulic check: " + far.getHydraulicInfeasibilityReason()));
    assertTrue(report.toCsv().contains(",CHECK,coordinates,limited by the recoverable volume"));
    assertTrue(report.toMarkdownTable().contains("| CHECK |"));
    assertTrue(new FieldDevelopmentReportExporter().exportTiebackOptionsMarkdown(report).contains("| CHECK |"));

    TiebackReport farOnly = new TiebackReport("Find", Collections.singletonList(far), DISCOVERY_LATITUDE,
        DISCOVERY_LONGITUDE);
    assertTrue(farOnly.getRecommendation().contains("did not pass the hydraulic check"));
  }

  @Test
  void npvRangeIsRightWhenAllOptionsLoseMoney() {
    TiebackOption first = new TiebackOption("Find", "First");
    first.setNpvMusd(-300.0);
    TiebackOption second = new TiebackOption("Find", "Second");
    second.setNpvMusd(-100.0);

    double[] range = new TiebackReport("Find", Arrays.asList(first, second), 0.0, 0.0).getNpvRange();
    assertEquals(-300.0, range[0], 0.0);
    assertEquals(-100.0, range[1], 0.0);
  }

  @Test
  void recoverableVolumeIsConvertedFromTheResourceUnit() {
    assertEquals(21.0e9, gas(30.0, "GSm3").build().getRecoverableGasSm3(), 1.0);
    assertEquals(21.0e9, gas(30000.0, " msm3 ").build().getRecoverableGasSm3(), 1.0);
    assertEquals(21.0e9, gas(30.0e9, "Sm3").build().getRecoverableGasSm3(), 1.0);
    assertEquals(21.0e9, gas(188.6943, "MMboe").build().getRecoverableGasSm3(), 1.0);
    assertTrue(Double.isNaN(gas(30.0, "MMbbl").build().getRecoverableGasSm3()));
    assertTrue(Double.isNaN(gas(30.0, null).build().getRecoverableGasSm3()));

    assertEquals(70.0e6, gas(100.0, "MMbbl").build().getRecoverableOilBarrels(), 1.0e-3);
    assertEquals(70.0e6, gas(100.0, "MMboe").build().getRecoverableOilBarrels(), 1.0e-3);
    assertEquals(70.0, gas(100.0, "bbl").build().getRecoverableOilBarrels(), 1.0e-9);
    assertEquals(70.0e6 * 6.28981, gas(100.0, "MSm3").build().getRecoverableOilBarrels(), 1.0e-3);
    assertEquals(70.0 * 6.28981, gas(100.0, "Sm3").build().getRecoverableOilBarrels(), 1.0e-9);
    assertTrue(Double.isNaN(gas(30.0, "GSm3").build().getRecoverableOilBarrels()));
  }

  /** Runs the example in DECISION_ENGINE_WORKFLOWS.md and in the field development and subsea skills. */
  @Test
  void documentedHostComparisonRuns() {
    FieldConcept discovery = FieldConcept.builder("Satellite")
        .reservoir(ReservoirInput.richGas().resourceEstimate(30.0, "GSm3").recoveryFactor(0.70).build())
        .wells(WellsInput.builder().producerCount(4).ratePerWell(1.5, "MSm3/d").tubeheadPressure(180.0).build())
        .infrastructure(InfrastructureInput.subseaTieback().waterDepth(350.0).build()).build();

    List<HostFacility> hosts = Arrays.asList(
        HostFacility.builder("Platform A").location(61.18, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
            .minTieInPressure(60.0).build(),
        HostFacility.builder("Platform B").location(61.81, 3.0).waterDepth(300.0).spareGasCapacity(10.0)
            .minTieInPressure(60.0).build());

    TiebackReport report = new TiebackAnalyzer().analyze(discovery, hosts, 61.0, 3.0);
    TiebackOption best = report.getBestFeasibleOption();
    String table = report.getSummary();

    assertEquals("Platform A", best.getHostName());
    assertEquals(21.0, best.getRecoverableReserves(), 1.0e-9);
    assertTrue(table.contains("Hydraulics"));
  }
}
