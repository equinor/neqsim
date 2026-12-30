package neqsim.process.util.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests for MonteCarloSimulator uncertainty analysis.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class MonteCarloSimulatorTest extends neqsim.NeqSimTest {

  private static ProcessSystem process;

  @BeforeAll
  public static void setUp() {
    SystemInterface fluid = new SystemSrkEos(273.15 + 25.0, 60.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.10);
    fluid.setMixingRule("classic");

    Stream feed = new Stream("Feed", fluid);
    feed.setFlowRate(10000.0, "kg/hr");

    Compressor comp = new Compressor("Comp", feed);
    comp.setOutletPressure(100.0);

    process = new ProcessSystem();
    process.add(feed);
    process.add(comp);
    process.run();
  }

  @Test
  public void testBasicMonteCarlo() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 20);
    mc.setSeed(42);

    mc.addTriangularParameter("Outlet Pressure", 80.0, 100.0, 130.0, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    mc.setOutputExtractor("Compressor Power (kW)", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();

    assertNotNull(result);
    assertTrue(result.getP50() > 0, "P50 power should be positive");
    assertTrue(result.getP10() <= result.getP50(), "P10 <= P50");
    assertTrue(result.getP50() <= result.getP90(), "P50 <= P90");
    assertTrue(result.getMean() > 0, "Mean should be positive");
    assertTrue(result.getStdDev() >= 0, "StdDev should be non-negative");
  }

  @Test
  public void testMultipleParameters() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 15);
    mc.setSeed(123);

    mc.addTriangularParameter("Outlet Pressure", 80.0, 100.0, 120.0, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    mc.addUniformParameter("Feed Flow", 8000.0, 12000.0, (proc, val) -> {
      Stream s = (Stream) proc.getUnit("Feed");
      s.setFlowRate(val, "kg/hr");
    });

    mc.setOutputExtractor("Power", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();

    assertNotNull(result);
    assertTrue(result.getP10() <= result.getP90());
  }

  @Test
  public void testProbabilityBelow() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 20);
    mc.setSeed(42);

    mc.addTriangularParameter("Pressure", 80.0, 100.0, 120.0, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    mc.setOutputExtractor("Power", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();

    double probBelow = result.getProbabilityBelow(result.getP90() + 1e6);
    assertTrue(probBelow >= 0.0 && probBelow <= 1.0, "Probability should be 0-1");
  }

  @Test
  public void testToJson() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.setSeed(99);

    mc.addTriangularParameter("Pressure", 80.0, 100.0, 120.0, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    mc.setOutputExtractor("Power", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();
    String json = result.toJson();

    assertNotNull(json);
    assertFalse(json.isEmpty());
    assertTrue(json.contains("P10"), "JSON should contain P10");
    assertTrue(json.contains("P50"), "JSON should contain P50");
    assertTrue(json.contains("P90"), "JSON should contain P90");
    assertTrue(json.contains("tornado"), "JSON should contain tornado");
    assertTrue(json.contains("inputParameters"), "JSON should contain input params");
  }

  @Test
  public void testTornadoData() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.setSeed(42);

    mc.addTriangularParameter("Pressure", 80.0, 100.0, 120.0, (proc, val) -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      c.setOutletPressure(val);
    });

    mc.addUniformParameter("Flow", 8000.0, 12000.0, (proc, val) -> {
      Stream s = (Stream) proc.getUnit("Feed");
      s.setFlowRate(val, "kg/hr");
    });

    mc.setOutputExtractor("Power", proc -> {
      Compressor c = (Compressor) proc.getUnit("Comp");
      return c.getPower("kW");
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();

    assertNotNull(result.getTornado());
    assertEquals(2, result.getTornado().size(), "Should have tornado entries for 2 parameters");

    // Tornado should be sorted by swing descending
    if (result.getTornado().size() >= 2) {
      assertTrue(result.getTornado().get(0).swing >= result.getTornado().get(1).swing,
          "Tornado should be sorted by swing descending");
    }
  }

  /** Non-finite values and thrown failures must not be included in percentile ranks or moments. */
  @Test
  public void excludesNonFiniteAndFailedOutputsFromAllStatistics() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.addUniformParameter("unused", 0.0, 1.0, (proc, val) -> {
    });
    double[] samples = {1.0, 2.0, Double.NaN, 3.0, Double.POSITIVE_INFINITY, 4.0, Double.NEGATIVE_INFINITY, 5.0, 0.0,
        6.0};
    AtomicInteger index = new AtomicInteger();
    mc.setOutputExtractor("output", proc -> {
      int i = index.getAndIncrement();
      if (i == 8) {
        throw new IllegalStateException("synthetic extraction failure");
      }
      return i < samples.length ? samples[i] : 0.0;
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();
    assertEquals(1.5, result.getP10(), 1.0e-12);
    assertEquals(3.5, result.getP50(), 1.0e-12);
    assertEquals(5.5, result.getP90(), 1.0e-12);
    assertEquals(3.5, result.getMean(), 1.0e-12);
    assertEquals(Math.sqrt(3.5), result.getStdDev(), 1.0e-12);
    assertEquals(0.5, result.getProbabilityBelow(4.0), 1.0e-12);
    JsonObject json = JsonParser.parseString(result.toJson()).getAsJsonObject();
    assertEquals(10, json.get("totalIterations").getAsInt());
    assertEquals(6, json.get("successCount").getAsInt());
    assertEquals(4, json.get("failCount").getAsInt());
    assertEquals(3, json.get("nonFiniteCount").getAsInt());
    assertEquals(1, result.getTornado().size());
  }

  /** An all-invalid sample has no quantiles or moments, and the tornado failure is separate. */
  @Test
  public void reportsEmptyFiniteSampleAndUnavailableTornado() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.addUniformParameter("unused", 0.0, 1.0, (proc, val) -> {
    });
    mc.setOutputExtractor("output", proc -> Double.NaN);
    MonteCarloSimulator.MonteCarloResult result = mc.run();

    assertTrue(Double.isNaN(result.getP10()));
    assertTrue(Double.isNaN(result.getP50()));
    assertTrue(Double.isNaN(result.getP90()));
    assertTrue(Double.isNaN(result.getMean()));
    assertTrue(Double.isNaN(result.getStdDev()));
    assertTrue(Double.isNaN(result.getProbabilityBelow(0.0)));
    assertTrue(result.getTornado().isEmpty());
    JsonObject json = JsonParser.parseString(result.toJson()).getAsJsonObject();
    assertEquals(0, json.get("successCount").getAsInt());
    assertEquals(10, json.get("failCount").getAsInt());
    assertEquals(10, json.get("nonFiniteCount").getAsInt());
    assertEquals(1, json.get("tornadoFailureCount").getAsInt());
    for (String statistic : new String[] {"P10", "P50", "P90", "mean", "stdDev"}) {
      assertTrue(json.get(statistic).isJsonNull(), statistic);
    }
  }

  /** An otherwise finite sample may have an invalid tornado endpoint, without changing sample counts. */
  @Test
  public void excludesInvalidTornadoWithoutChangingSamplingCounts() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.addUniformParameter("pressure", 80.0, 120.0,
        (proc, val) -> ((Compressor) proc.getUnit("Comp")).setOutletPressure(val));
    AtomicInteger index = new AtomicInteger();
    mc.setOutputExtractor("power", proc -> index.getAndIncrement() == 11 ? Double.POSITIVE_INFINITY
        : ((Compressor) proc.getUnit("Comp")).getPower("kW"));

    MonteCarloSimulator.MonteCarloResult result = mc.run();
    assertTrue(Double.isFinite(result.getMean()));
    assertTrue(result.getTornado().isEmpty());
    JsonObject json = JsonParser.parseString(result.toJson()).getAsJsonObject();
    assertEquals(10, json.get("successCount").getAsInt());
    assertEquals(0, json.get("failCount").getAsInt());
    assertEquals(0, json.get("nonFiniteCount").getAsInt());
    assertEquals(1, json.get("tornadoFailureCount").getAsInt());
  }

  /** Reproduce the reported lean-gas compressor at seed 42 and compare to the actual finite outputs. */
  @Test
  public void reproducesCompressorEfficiencySampleWithoutPercentileBias() {
    SystemInterface fluid = new SystemSrkEos(298.15, 15.0);
    fluid.addComponent("methane", 0.90);
    fluid.addComponent("ethane", 0.07);
    fluid.addComponent("propane", 0.03);
    fluid.setMixingRule(2);
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(50000.0, "kg/hr");
    Compressor compressor = new Compressor("K-101", feed);
    compressor.setOutletPressure(60.0);
    compressor.setPolytropicEfficiency(0.78);
    compressor.setUsePolytropicCalc(true);
    ProcessSystem compression = new ProcessSystem();
    compression.add(feed);
    compression.add(compressor);
    compression.run();

    MonteCarloSimulator mc = new MonteCarloSimulator(compression, 500).setSeed(42);
    mc.addTriangularParameter("efficiency", 0.70, 0.78, 0.82,
        (proc, val) -> ((Compressor) proc.getUnit("K-101")).setPolytropicEfficiency(val));
    AtomicInteger sampled = new AtomicInteger();
    List<Double> finitePowers = new ArrayList<>();
    mc.setOutputExtractor("power_kW", proc -> {
      Compressor c = (Compressor) proc.getUnit("K-101");
      double output = c.getPolytropicEfficiency() > 0.805 ? Double.NaN : c.getPower("kW");
      if (sampled.getAndIncrement() < 500 && Double.isFinite(output)) {
        finitePowers.add(output);
      }
      return output;
    });

    MonteCarloSimulator.MonteCarloResult result = mc.run();
    // The random sample contains 22 invalid outputs. A further NaN comes from the distinct high tornado endpoint.
    assertEquals(478, finitePowers.size(), "seed-controlled finite samples");
    assertEquals(502, sampled.get(), "500 random attempts plus two tornado endpoints");
    Collections.sort(finitePowers);
    assertEquals(referencePercentile(finitePowers, 0.1), result.getP10(), 1.0e-8);
    assertEquals(referencePercentile(finitePowers, 0.5), result.getP50(), 1.0e-8);
    assertEquals(referencePercentile(finitePowers, 0.9), result.getP90(), 1.0e-8);
    assertEquals(finitePowers.stream().mapToDouble(Double::doubleValue).average().orElseThrow(), result.getMean(),
        1.0e-8);
    JsonObject json = JsonParser.parseString(result.toJson()).getAsJsonObject();
    assertEquals(478, json.get("successCount").getAsInt());
    assertEquals(22, json.get("failCount").getAsInt());
    assertEquals(22, json.get("nonFiniteCount").getAsInt());
    assertEquals(1, json.get("tornadoFailureCount").getAsInt());
  }

  /** Exactly one accepted value has defined quantiles and mean but no sample standard deviation. */
  @Test
  public void handlesSingleFiniteOutputWithExplicitCounts() {
    MonteCarloSimulator mc = new MonteCarloSimulator(process, 10);
    mc.addUniformParameter("unused", 0.0, 1.0, (proc, val) -> {
    });
    AtomicInteger index = new AtomicInteger();
    mc.setOutputExtractor("output", proc -> index.getAndIncrement() == 0 ? 7.0 : Double.NEGATIVE_INFINITY);
    MonteCarloSimulator.MonteCarloResult result = mc.run();
    assertEquals(10, result.getTotalIterations());
    assertEquals(1, result.getSuccessCount());
    assertEquals(9, result.getFailCount());
    assertEquals(9, result.getNonFiniteCount());
    assertEquals(1, result.getTornadoFailureCount());
    assertEquals(7.0, result.getP10(), 0.0);
    assertEquals(7.0, result.getP50(), 0.0);
    assertEquals(7.0, result.getP90(), 0.0);
    assertEquals(7.0, result.getMean(), 0.0);
    assertTrue(Double.isNaN(result.getStdDev()));
    assertTrue(JsonParser.parseString(result.toJson()).getAsJsonObject().get("stdDev").isJsonNull());
  }

  /**
   * Calculate a linearly interpolated quantile from the independently retained finite sample list.
   *
   * @param sorted ordered sample list
   * @param fraction quantile as a fraction
   * @return interpolated quantile
   */
  private static double referencePercentile(List<Double> sorted, double fraction) {
    double rank = fraction * (sorted.size() - 1);
    int low = (int) rank;
    int high = Math.min(low + 1, sorted.size() - 1);
    return sorted.get(low) * (1.0 - (rank - low)) + sorted.get(high) * (rank - low);
  }

}
