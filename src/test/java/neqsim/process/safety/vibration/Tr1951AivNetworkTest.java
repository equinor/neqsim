package neqsim.process.safety.vibration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link Tr1951AivNetwork} against the Equinor TR1951 AIV spreadsheet (Rev. 2.00), base case of the Statfjord C
 * PSV20001A-D tail pipes and 18 inch sub-header.
 */
class Tr1951AivNetworkTest {
  /**
   * Builds the spreadsheet network: four PSV sources into 12 inch tail pipes, weldolets into the 18 inch sub-header and
   * the 20 inch header. Duration 60 min everywhere except the PSV20001D weldolet, as in the sheet.
   *
   * @param flowKgh mass flow per PSV, kg/h
   * @param p2 PSV outlet pressures A-D, bara
   * @return network
   */
  static Tr1951AivNetwork statfjordSheet(double flowKgh, double[] p2) {
    Tr1951AivNetwork net = new Tr1951AivNetwork();
    String[] psv = {"A", "B", "C", "D"};
    double[] weldoletLength = {2475, 2479, 2483, 2487};
    for (int i = 0; i < 4; i++) {
      String s = String.valueOf(i + 1);
      net.addSegment("PSV-20001" + psv[i] + " n/s expander", s + "01", s + "02", 323.9, 6.35, 1814)
          .setSource(32.28, p2[i], 51.77, flowKgh, 20.2135).setShortTerm(true).setDurationMinutes(60);
      Tr1951AivNetwork.Segment w = net.addSegment("weldolet", s + "02", s, 323.9, 6.35, weldoletLength[i])
          .setShortTerm(true);
      if (i < 3) {
        w.setDurationMinutes(60);
      }
    }
    net.addSegment("tee (PSV2001A)", "1", "2", 457.2, 7.92, 1526).setShortTerm(true).setDurationMinutes(60);
    net.addSegment("tee (PSV2001B)", "2", "3", 457.2, 7.92, 1193).setShortTerm(true).setDurationMinutes(60);
    net.addSegment("tee (PSV2001C)", "3", "4", 457.2, 7.92, 1187).setShortTerm(true).setDurationMinutes(60);
    net.addSegment("tee (PSV2001D)", "4", "4012", 457.2, 7.92, 23942).setShortTerm(true).setDurationMinutes(60);
    net.addSegment("other sources (CD2002)", "4012", "1002", 508.0, 9.53, 4625).setShortTerm(true)
        .setDurationMinutes(60);
    return net;
  }

  @Test
  void reproducesTheSpreadsheetBaseCase() {
    List<Map<String, Object>> rows = statfjordSheet(135000.0, new double[] {10.87, 10.81, 10.61, 10.26}).evaluate();
    // columns W, X, Y, Z of the sheet (rows 7, 8, 10, 11, 13, 14, 16, 17, 19, 20, 21, 24, 27)
    double[][] sheet = {{165.6348, 179.0351, 165.2851, 174.0351}, {165.2851, 174.0351, 164.8079, 174.0351},
        {165.6786, 179.0351, 165.3288, 174.0351}, {165.3288, 174.0351, 164.8509, 174.0351},
        {165.8236, 179.0351, 165.4738, 174.0351}, {165.4738, 174.0351, 164.9951, 174.0351},
        {166.0741, 179.0351, 165.7243, 174.0351}, {165.7243, 167.474, 165.2448, 167.474},
        {164.8079, 173.1952, 164.6005, 173.1952}, {167.7378, 173.1952, 167.5756, 173.1952},
        {169.4846, 173.1952, 169.3232, 173.1952}, {170.7564, 173.1952, 167.5017, 173.1952},
        {167.5017, 173.7479, 166.9341, 173.7479}};
    String[] keys = {"pwlStart", "limitStart", "pwlEnd", "limitEnd"};
    assertEquals(sheet.length, rows.size());
    for (int i = 0; i < sheet.length; i++) {
      for (int k = 0; k < 4; k++) {
        assertEquals(sheet[i][k], (Double) rows.get(i).get(keys[k]), 1e-3, rows.get(i).get("item") + " " + keys[k]);
      }
      assertTrue((Boolean) rows.get(i).get("pass"));
    }
    assertEquals("source", rows.get(0).get("upstream"));
    assertEquals("2", rows.get(9).get("upstream"));
  }

  @Test
  void shortDurationMarginFollowsTheTwoSlopeCurve() {
    // 60 min at 2000 Hz is below the knee, 12 h is above it: 4 log10(1.728) + 6.667 log10(6.944)
    assertEquals(6.5611, Tr1951AivNetwork.shortDurationMarginDb(60, 2000, 3, 5, 5e7), 1e-4);
    assertEquals(0.0, Tr1951AivNetwork.shortDurationMarginDb(720.5, 2000, 3, 5, 5e7), 0.0);
    assertEquals(0.0, Tr1951AivNetwork.shortDurationMarginDb(Double.NaN, 2000, 3, 5, 5e7), 0.0);
    // whole range above the knee: slope 5 only
    assertEquals(20.0 / 5 * Math.log10(720.0 / 600.0), Tr1951AivNetwork.shortDurationMarginDb(600, 2000, 3, 5, 5e7),
        1e-12);
  }

  @Test
  void higherFlowFailsWhereTheDurationCreditIsMissing() {
    // 2.5 x the base flow at base back pressure: +8 dB at every source
    Tr1951AivNetwork net = statfjordSheet(337500.0, new double[] {10.87, 10.81, 10.61, 10.26});
    assertTrue(net.worstMarginDb() > 0.0);
    List<Map<String, Object>> rows = net.evaluate();
    // PSV20001D weldolet has no duration credit in the sheet and fails first
    assertFalse((Boolean) rows.get(7).get("pass"));
    assertEquals(rows.get(7).get("limitStart"), rows.get(7).get("acceptanceBasic"));
  }

  @Test
  void docExampleRuns() {
    Tr1951AivNetwork net = new Tr1951AivNetwork();
    net.addSegment("PSV-A n/s expander", "101", "102", 323.9, 6.35, 1814)
        .setSource(32.28, 10.87, 51.77, 135000.0, 20.2135).setShortTerm(true).setDurationMinutes(60);
    net.addSegment("weldolet", "102", "1", 323.9, 6.35, 2475).setShortTerm(true).setDurationMinutes(60);
    for (Map<String, Object> row : net.evaluate()) {
      assertTrue((Boolean) row.get("pass"));
    }
    // rows 7 and 8 of the sheet: the worst check is the weldolet Start, 165.2851 against 174.0351
    assertEquals(165.2851 - 174.0351, net.worstMarginDb(), 1e-3);
  }

  @Test
  void segmentListChangesDoNotRemoveSourcesFromTheNetwork() {
    Tr1951AivNetwork network = new Tr1951AivNetwork();
    Tr1951AivNetwork.Segment source = network.addSegment("source", "1", "2", 100, 5, 100).setSource(10, 5, 20, 1000,
        20);
    List<Tr1951AivNetwork.Segment> snapshot = network.getSegments();
    snapshot.clear();
    assertEquals(1, network.evaluate().size());
    double initialLevel = (Double) network.evaluate().get(0).get("pwlStart");
    source.updateSource(2000, 5);
    assertTrue((Double) network.evaluate().get(0).get("pwlStart") > initialLevel);
    assertThrows(IllegalArgumentException.class, () -> network.addSegment("invalid", "2", "3", 10, 5, 100));
    assertEquals(1, network.getSegments().size());
  }

  @Test
  void mixedUpstreamImprovementCreditsAreIndependentOfSegmentOrder() {
    for (boolean firstImproved : new boolean[] {true, false}) {
      Tr1951AivNetwork network = new Tr1951AivNetwork();
      network.addSegment("first", "1", "3", 100, 5, 100).setSource(10, 5, 20, 1000, 20)
          .setImprovementAtEnd(firstImproved);
      Tr1951AivNetwork.Segment second = network.addSegment("second", "2", "3", 100, 5, 100)
          .setSource(10, 5, 20, 1000, 20).setImprovementAtEnd(!firstImproved);
      Tr1951AivNetwork.Segment header = network.addSegment("header", "3", "4", 125, 5, 100).setShortTerm(true);
      assertEquals(header.getBasicAcceptanceDb(), (Double) network.evaluate().get(2).get("limitStart"), 0.0);
      network.getSegments().get(0).setImprovementAtEnd(true);
      second.setImprovementAtEnd(true);
      assertEquals(header.getBasicAcceptanceDb() + 5.0, (Double) network.evaluate().get(2).get("limitStart"), 0.0);
    }
  }

  @Test
  void unconnectedSegmentWithoutSourceIsRejected() {
    Tr1951AivNetwork net = new Tr1951AivNetwork();
    net.addSegment("pipe", "9", "10", 323.9, 6.35, 1000);
    assertThrows(IllegalStateException.class, net::evaluate);
  }
}
