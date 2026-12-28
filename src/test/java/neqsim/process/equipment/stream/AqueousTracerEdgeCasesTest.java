package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.process.equipment.mixer.Mixer;
import neqsim.process.equipment.mixer.StaticMixer;
import neqsim.process.equipment.separator.Separator;
import neqsim.process.equipment.separator.ThreePhaseSeparator;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.process.util.tracer.AqueousTracerProcessSupport;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermo.tracer.AqueousTracerBalance;

/** Zero-carrier, coverage, dilution and whole-process identity regressions. */
class AqueousTracerEdgeCasesTest extends neqsim.NeqSimTest {
  /**
   * Creates pure water with an independent molecular EOS carrier.
   *
   * @param name stream name
   * @param flow kg/hr water
   * @return initialized aqueous stream
   */
  private Stream water(String name, double flow) {
    SystemInterface fluid = new SystemSrkCPAstatoil(298.15, 5.0);
    fluid.addComponent("water", 1.0);
    fluid.setMixingRule(10);
    Stream stream = new Stream(name, fluid);
    stream.setFlowRate(flow, "kg/hr");
    stream.run();
    return stream;
  }

  @Test
  void pureWaterDilutionAndLegacyStaticMixerUseNativeAddition() {
    Stream concentrate = water("concentrate", 100.0);
    concentrate.setAqueousTracer("salt", 1.0);
    Stream dilution = water("wash", 300.0);
    StaticMixer mixer = new StaticMixer("mixer");
    mixer.setOutTemperature(298.15);
    mixer.addStream(concentrate);
    mixer.addStream(dilution);
    mixer.run();
    assertEquals(1.0, mixer.getOutletStream().getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertEquals(400.0, mixer.getOutletStream().getFlowRate("kg/hr"), 1e-10);
    assertEquals(2500.0, mixer.getOutletStream().getAqueousTracerReport().getMgPerKgWholeCarrier("salt"), 1e-8);
    assertEquals(10000.0, concentrate.getAqueousTracerReport().getMgPerKgWholeCarrier("salt"), 1e-8);
    assertEquals(10000.0, concentrate.getAqueousTracerReport().getMgPerKgAqueousCarrier("salt"), 1e-8);
  }

  @Test
  void exactZeroCarrierReportsUndefinedRatiosAndKeepsAnExplicitZeroIdentity() {
    Stream empty = water("zero", 100.0);
    empty.setAqueousTracer("salt", 0.0);
    empty.setFlowRate(0.0, "kg/hr");
    AqueousTracerReport report = empty.getAqueousTracerReport(288.15, 101325.0);
    assertNull(report.getMgPerKgWholeCarrier("salt"));
    assertNull(report.getMgPerKgAqueousCarrier("salt"));
    assertNull(report.getPtb("salt"));
    assertTrue(report.getTracers().getTracers().containsKey("salt"));
  }

  @Test
  void unqualifiedOverridesAndDynamicVesselsAreExplicitlyRejectedByPreflight() {
    ProcessSystem process = new ProcessSystem("preflight");
    Mixer custom = new Mixer("custom override") {
      private static final long serialVersionUID = 1L;
    };
    process.add(custom);
    assertEquals(1, AqueousTracerProcessSupport.coverageIssues(process).size());
    assertThrows(UnsupportedOperationException.class, () -> AqueousTracerProcessSupport.requireSupported(process));
    ProcessSystem dynamic = new ProcessSystem("dynamic");
    Separator separator = new Separator("dynamic vessel", water("inlet", 100.0));
    separator.setCalculateSteadyState(false);
    dynamic.add(separator);
    assertTrue(AqueousTracerProcessSupport.coverageIssues(dynamic).get(0).contains("residence time"));
    assertThrows(UnsupportedOperationException.class,
        () -> AqueousTracerProcessSupport.coverageIssues(dynamic).clear());
  }

  @Test
  void gasOnlyNonvolatileResidueIsRetainedButItsSeparationIsUnqualified() {
    SystemInterface gas = new SystemSrkEos(350.0, 5.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    Stream stream = new Stream("vapor with unresolved residue", gas);
    stream.run();
    stream.setAqueousTracer("salt", 1.0);
    assertEquals("NO_FREE_LIQUID_RESIDUE", stream.getAqueousTracerReport().getDisposition());
    assertNull(stream.getAqueousTracerReport().getMgPerKgAqueousCarrier("salt"));
    assertEquals(1.0 / 3600.0, stream.getFluid().phaseToSystem("gas").getAqueousTracerState().getMassKg("salt"));
    Separator separator = new Separator("unqualified separator", stream);
    assertThrows(UnsupportedOperationException.class, separator::run);
    assertEquals(1.0, stream.getAqueousTracer("salt", "kg/hr"));
  }

  @Test
  void serializingAnEntireProcessRetainsWrapperAndPortIdentityWithoutSharingLiveMaterial() throws Exception {
    Stream inlet = water("feed", 100.0);
    inlet.setAqueousTracer("salt", 2.0);
    Stream wrapper = new Stream("feed alias", inlet);
    Mixer mixer = new Mixer("mixer");
    mixer.addStream(wrapper);
    ProcessSystem process = new ProcessSystem("serialized graph");
    process.add(inlet);
    process.add(wrapper);
    process.add(mixer);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(process);
    }
    ProcessSystem restored;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (ProcessSystem) input.readObject();
    }
    Stream restoredInlet = (Stream) restored.getUnit("feed");
    Stream restoredAlias = (Stream) restored.getUnit("feed alias");
    restoredAlias.setAqueousTracer("salt", 5.0);
    assertEquals(5.0, restoredInlet.getAqueousTracer("salt", "kg/hr"));
    assertEquals(2.0, inlet.getAqueousTracer("salt", "kg/hr"));
    restored.run();
    assertEquals(5.0, ((Mixer) restored.getUnit("mixer")).getOutletStream().getAqueousTracer("salt", "kg/hr"));
  }

  @Test
  void balanceSnapshotSurvivesLaterRunsAndSerialization() throws Exception {
    Stream inlet = water("feed", 100.0);
    inlet.setAqueousTracer("salt", 2.0);
    ThreePhaseSeparator separator = new ThreePhaseSeparator("separator", inlet);
    separator.run();
    AqueousTracerBalance old = separator.getAqueousTracerBalance();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(old);
    }
    inlet.setAqueousTracer("salt", 6.0);
    separator.run();
    assertEquals(2.0 / 3600.0, old.getInlet().getMassKg("salt"));
    assertEquals(6.0 / 3600.0, separator.getAqueousTracerBalance().getInlet().getMassKg("salt"), 1e-17);
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      AqueousTracerBalance restored = (AqueousTracerBalance) input.readObject();
      assertEquals(old.getOutlets(), restored.getOutlets());
      assertEquals(0.0, restored.getTracerResidualKg("salt"), 1e-14);
    }
    assertThrows(UnsupportedOperationException.class, () -> old.getOutlets().clear());
    assertFalse(old.getInlet().getTracers().get("salt").getSources().isEmpty());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void failedTracerSeparationCannotCacheStaleProductsAndRecoversOnValidMaterial(boolean threePhase) {
    Stream inlet = water("feed", 100.0);
    inlet.setAqueousTracer("salt", 2.0);
    Separator separator = threePhase ? new ThreePhaseSeparator("vessel", inlet) : new Separator("vessel", inlet);
    separator.run();
    AqueousTracerBalance completed = separator.getAqueousTracerBalance();
    SystemInterface gas = new SystemSrkEos(350.0, 5.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule(2);
    inlet.replaceFluidPreservingAqueousTracers(gas);
    inlet.run();
    assertThrows(UnsupportedOperationException.class, separator::run);
    assertNull(separator.getAqueousTracerBalance());
    assertThrows(UnsupportedOperationException.class, separator::run);
    assertNull(separator.getAqueousTracerBalance());
    assertEquals(2.0 / 3600.0, completed.getInlet().getMassKg("salt"), 1e-17);
    inlet.replaceFluidPreservingAqueousTracers(water("restored carrier", 100.0).getFluid());
    inlet.run();
    separator.run();
    assertEquals(0.0, separator.getAqueousTracerBalance().getTracerResidualKg("salt"), 1e-15);
  }

}
