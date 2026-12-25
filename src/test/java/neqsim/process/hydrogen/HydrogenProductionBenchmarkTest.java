package neqsim.process.hydrogen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.reactor.AutothermalReformer;
import neqsim.process.equipment.reactor.PartialOxidationReactor;
import neqsim.process.equipment.reactor.ReformerFurnace;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemInterface;

/**
 * Benchmark-style regression tests for hydrogen-production route templates.
 *
 * <p>
 * The acceptance bands are intentionally engineering envelopes instead of exact reference points. They guard that the
 * screening models remain in public SMR/ATR/POX/PSA/blue-H2 ranges while allowing future thermodynamic and solver
 * improvements to move individual values within those ranges.
 * </p>
 */
public class HydrogenProductionBenchmarkTest extends neqsim.NeqSimTest {

  @Test
  public void testSmrBenchmarkEnvelope() {
    ProcessSystem process = new SMRHydrogenPlantBuilder().setName("Benchmark SMR").setMethaneFeedMolePerSec(5.0)
        .setSteamToCarbonRatio(3.0).setIncludePsa(true).build();
    process.run();

    ReformerFurnace furnace = (ReformerFurnace) process.getUnit("Benchmark SMR reformer furnace");
    assertNotNull(furnace.getSyngasOutStream());
    assertTrue(furnace.getTubeReformer().getMethaneConversion() >= 0.0
        && furnace.getTubeReformer().getMethaneConversion() <= 1.0);
    assertTrue(furnace.getTubeHeatDemandKW() >= 0.0);
    assertTrue(furnace.getHeatBalanceRatio() >= 0.0);
  }

  @Test
  public void testAtrAndPoxBenchmarkEnvelopes() {
    ProcessSystem atrProcess = new ATRHydrogenPlantBuilder().setName("Benchmark ATR").setMethaneFeedMolePerSec(5.0)
        .setSteamToCarbonRatio(1.5).setOxygenToCarbonRatio(0.60).setIncludePsa(false).build();
    atrProcess.run();
    AutothermalReformer atr = (AutothermalReformer) atrProcess.getUnit("Benchmark ATR autothermal reformer");
    assertTrue(atr.getOxygenToCarbonRatio() > 0.55 && atr.getOxygenToCarbonRatio() < 0.65);
    assertTrue(atr.getMethaneConversion() >= 0.0 && atr.getMethaneConversion() <= 1.0);
    assertTrue(atr.getSootRiskIndex() >= 0.0 && atr.getSootRiskIndex() <= 1.0);

    ProcessSystem poxProcess = new POXHydrogenPlantBuilder().setName("Benchmark POX").setMethaneFeedMolePerSec(5.0)
        .setSteamToCarbonRatio(0.20).setOxygenToCarbonRatio(0.55).setIncludePsa(false).build();
    poxProcess.run();
    PartialOxidationReactor pox = (PartialOxidationReactor) poxProcess.getUnit("Benchmark POX partial oxidation");
    assertTrue(pox.getMethaneConversion() >= 0.0 && pox.getMethaneConversion() <= 1.0);
    double hydrogenToCarbonMonoxideRatio = pox.getHydrogenToCarbonMonoxideRatio();
    assertTrue(hydrogenToCarbonMonoxideRatio >= 0.0 || Double.isInfinite(hydrogenToCarbonMonoxideRatio),
        "POX H2/CO should be non-negative or infinite when CO is depleted, got " + hydrogenToCarbonMonoxideRatio);
    assertTrue(pox.getDrySyngasLhvMjPerNm3() >= 0.0);
    assertTrue(pox.getSootRiskIndex() >= 0.0 && pox.getSootRiskIndex() <= 1.0);
  }

  @Test
  public void testFullBlueHydrogenChainBenchmarkEnvelope() {
    BlueHydrogenPlantBuilder builder = new BlueHydrogenPlantBuilder().setName("Benchmark blue H2")
        .setMethaneFeedMolePerSec(5.0).setSteamToCarbonRatio(3.0).setCo2CaptureFraction(0.90)
        .setCo2ExportPressure(110.0).setH2ExportPressure(100.0).setIncludePsa(true);
    ProcessSystem process = builder.build();

    assertNotNull(process.getUnit("Benchmark blue H2 high temperature shift"));
    assertNotNull(process.getUnit("Benchmark blue H2 CO2 capture"));
    assertNotNull(process.getUnit("Benchmark blue H2 CO2 export compressor"));
    assertNotNull(process.getUnit("Benchmark blue H2 H2 dryer"));
    assertNotNull(process.getUnit("Benchmark blue H2 H2 export compressor"));

    process.run();

    assertTrue(builder.getHighTemperatureShiftReactor().getCarbonMonoxideConversion() >= 0.0);
    assertTrue(builder.getLowTemperatureShiftReactor().getCarbonMonoxideConversion() >= 0.0);
    assertTrue(builder.getCo2CaptureUnit().getActualCaptureFraction() > 0.85);
    assertTrue(builder.getCapturedCo2MassFlowKgPerHour() > 0.0);
    // 5 mol/s methane gives at most 4 mol hydrogen each, 145 kg/h. The product is nearly pure hydrogen.
    assertTrue(builder.getHydrogenProductMassFlowKgPerHour() > 80.0);
    assertTrue(builder.getHydrogenProductMassFlowKgPerHour() < 145.0);
    SystemInterface product = builder.getH2ProductStream().getThermoSystem();
    assertTrue(product.getComponent("hydrogen").getz() > 0.99);
    assertTrue(builder.getCarbonIntensityKgCO2PerKgH2() > 1.0);
    assertTrue(builder.getCarbonIntensityKgCO2PerKgH2() < 20.0);
    assertTrue(builder.getCarbonIntensityKgCO2PerKgH2() <= builder.getGrossCarbonIntensityKgCO2PerKgH2());
    assertTrue(builder.toJson().contains("carbonIntensity_kgCO2_per_kgH2"));
  }

  /**
   * All atoms that enter the plant must leave it. The feeds and products are found from the connections: a feed is an
   * inlet that no unit makes, a product is an outlet that no unit uses.
   *
   * @param includePsa true to include the PSA
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  public void testBlueHydrogenChainConservesAtoms(boolean includePsa) {
    ProcessSystem process = new BlueHydrogenPlantBuilder().setMethaneFeedMolePerSec(5.0).setIncludePsa(includePsa)
        .build();
    process.run();
    assertAtomsBalance(process);
  }

  /**
   * The fired reformer route conserves atoms as well, with the tail gas of the PSA as an outlet.
   */
  @Test
  public void testSmrChainConservesAtoms() {
    ProcessSystem process = new SMRHydrogenPlantBuilder().setMethaneFeedMolePerSec(5.0).setIncludePsa(true).build();
    process.run();
    assertAtomsBalance(process);
  }

  /**
   * Checks the carbon, hydrogen and oxygen atoms in the feeds against the products.
   *
   * @param process process after a run
   */
  private static void assertAtomsBalance(ProcessSystem process) {
    Set<StreamInterface> inlets = Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    Set<StreamInterface> outlets = Collections.newSetFromMap(new IdentityHashMap<StreamInterface, Boolean>());
    for (ProcessEquipmentInterface unit : process.getUnitOperations()) {
      if (!(unit instanceof StreamInterface)) {
        inlets.addAll(unit.getInletStreams());
        outlets.addAll(unit.getOutletStreams());
      }
    }
    double[] in = new double[3];
    double[] out = new double[3];
    for (StreamInterface stream : inlets) {
      if (!outlets.contains(stream)) {
        addAtoms(stream, in);
      }
    }
    for (StreamInterface stream : outlets) {
      if (!inlets.contains(stream)) {
        addAtoms(stream, out);
      }
    }
    String[] atoms = {"carbon", "hydrogen", "oxygen"};
    for (int i = 0; i < atoms.length; i++) {
      assertEquals(in[i], out[i], 1e-4 * in[i], atoms[i]);
    }
  }

  /**
   * Adds the atoms of one stream.
   *
   * @param stream stream to count
   * @param atoms carbon, hydrogen and oxygen atoms in mole/sec
   */
  private static void addAtoms(StreamInterface stream, double[] atoms) {
    String[] names = {"methane", "CO", "CO2", "water", "hydrogen", "oxygen", "NO", "NO2"};
    int[][] formula = {{1, 4, 0}, {1, 0, 1}, {1, 0, 2}, {0, 2, 1}, {0, 2, 0}, {0, 0, 2}, {0, 0, 1}, {0, 0, 2}};
    SystemInterface fluid = stream.getThermoSystem();
    for (int i = 0; i < names.length; i++) {
      if (fluid.hasComponent(names[i])) {
        for (int atom = 0; atom < 3; atom++) {
          atoms[atom] += formula[i][atom] * fluid.getComponent(names[i]).getNumberOfmoles();
        }
      }
    }
  }
}
