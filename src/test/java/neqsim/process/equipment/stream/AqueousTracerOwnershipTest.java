package neqsim.process.equipment.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.tracer.AqueousTracerState;

/** Native ownership, basis and zero/trace regressions for Colab 583 and core 6174. */
class AqueousTracerOwnershipTest extends neqsim.NeqSimTest {
  /** @return independently composed aqueous carrier */
  private Stream feed() {
    SystemInterface fluid = new SystemSrkCPAstatoil(303.15, 10.0);
    fluid.addComponent("methane", 0.2);
    fluid.addComponent("nC10", 1.0);
    fluid.addComponent("water", 2.0);
    fluid.setMixingRule(10);
    fluid.setMultiPhaseCheck(true);
    Stream result = new Stream("feed", fluid);
    result.run();
    return result;
  }

  @Test
  void validatesUnitsIdentityProvenanceAndExplicitZeroWithoutEosSpecies() {
    Stream stream = feed();
    int species = stream.getFluid().getNumberOfComponents();
    double carrier = stream.getFlowRate("kg/hr");
    stream.setAqueousTracer("salt", 3.6, "g/s", "laboratory sample A");
    stream.setAqueousTracer("zero", 0.0, "kg/hr", "explicit zero control");
    assertEquals(12.96, stream.getAqueousTracer("salt", "kg/hr"), 1e-12);
    assertEquals(3600.0, stream.getAqueousTracer("salt", "mg/s"), 1e-8);
    assertTrue(stream.getFluid().getAqueousTracerState().getTracers().containsKey("zero"));
    assertEquals(0.0, stream.getAqueousTracer("absent", "kg/hr"));
    assertEquals(species, stream.getFluid().getNumberOfComponents());
    assertEquals(carrier, stream.getFlowRate("kg/hr"), 0.0);
    assertThrows(IllegalArgumentException.class, () -> stream.setAqueousTracer("salt", -1.0));
    assertThrows(IllegalArgumentException.class, () -> stream.setAqueousTracer("salt", Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> stream.setAqueousTracer(" ", 1.0));
    assertThrows(IllegalArgumentException.class, () -> stream.setAqueousTracer("salt", 1.0, "mol/s", "sample"));
    assertThrows(IllegalArgumentException.class, () -> stream.setAqueousTracer("salt", 1.0, "kg/hr", " "));
    assertThrows(UnsupportedOperationException.class,
        () -> stream.getFluid().getAqueousTracerState().getTracers().clear());
    stream.removeAqueousTracer("zero");
    assertFalse(stream.getFluid().getAqueousTracerState().getTracers().containsKey("zero"));
  }

  @Test
  void cloneFluidReplacementAndAliasHaveExplicitMaterialOwnership() {
    Stream stream = feed();
    stream.setAqueousTracer("salt", 4.0);
    Stream alias = new Stream("alias", stream);
    alias.setAqueousTracer("salt", 8.0);
    assertEquals(8.0, stream.getAqueousTracer("salt", "kg/hr"));
    Stream copied = stream.clone("copy");
    assertTrue(stream.getFluid().equals(copied.getFluid()));
    copied.setAqueousTracer("salt", 2.0);
    assertFalse(stream.getFluid().equals(copied.getFluid()));
    assertEquals(8.0, stream.getAqueousTracer("salt", "kg/hr"));
    SystemInterface replacement = feed().getFluid();
    alias.replaceFluidPreservingAqueousTracers(replacement);
    assertNotSame(replacement, stream.getFluid());
    assertTrue(replacement.getAqueousTracerState().isEmpty());
    assertEquals(8.0, stream.getAqueousTracer("salt", "kg/hr"));
    alias.setFluid(replacement);
    assertTrue(stream.getFluid().getAqueousTracerState().isEmpty());
    stream.setThermoSystem(copied.getFluid().clone());
    assertEquals(2.0, alias.getAqueousTracer("salt", "kg/hr"));
  }

  @Test
  void scalarFlowsScaleAllMaterialAndCompositionChangesPreservePassiveAmount() {
    Stream stream = feed();
    stream.setAqueousTracer("salt", 1e-18);
    stream.setFlowRate(3.0 * stream.getFlowRate("kg/hr"), "kg/hr");
    assertEquals(3e-18, stream.getAqueousTracer("salt", "kg/hr"), 1e-32);
    SystemInterface fluid = stream.getFluid();
    fluid.setTotalNumberOfMoles(fluid.getTotalNumberOfMoles() * 0.25);
    assertEquals(0.75e-18, stream.getAqueousTracer("salt", "kg/hr"), 1e-32);
    fluid.setMolarComposition(new double[] {0.1, 0.7, 0.2});
    assertEquals(0.75e-18, stream.getAqueousTracer("salt", "kg/hr"), 1e-32);
    fluid.setMolarFlowRates(new double[] {1.0, 2.0, 3.0});
    assertEquals(0.75e-18, stream.getAqueousTracer("salt", "kg/hr"), 1e-32);
    fluid.setComponentFlowRates(new double[] {2.0, 3.0, 4.0}, "mol/sec");
    assertEquals(0.75e-18, stream.getAqueousTracer("salt", "kg/hr"), 1e-32);
    assertEquals(0.0, fluid.getEmptySystemClone().getAqueousTracerState().getMassKg("salt"));
    stream.setFlowRate(0.0, "kg/hr");
    assertEquals(0.0, stream.getAqueousTracer("salt", "kg/hr"));
    assertTrue(stream.getFluid().getAqueousTracerState().getTracers().containsKey("salt"));
    assertThrows(IllegalStateException.class, () -> stream.setAqueousTracer("salt", 1.0));
    stream.clearAqueousTracers();
    assertTrue(stream.getFluid().getAqueousTracerState().isEmpty());
  }

  @Test
  void nativeFluidAdditionAndPhaseExtractionConserveWithoutMutableSharing() {
    Stream first = feed();
    first.setAqueousTracer("salt", 3.0, "kg/hr", "A");
    Stream second = feed();
    second.setAqueousTracer("salt", 2.0, "kg/hr", "B");
    SystemInterface combined = first.getFluid().clone();
    combined.addFluid(second.getFluid());
    assertEquals(5.0 / 3600.0, combined.getAqueousTracerState().getMassKg("salt"), 1e-16);
    assertEquals(2, combined.getAqueousTracerState().getTracers().get("salt").getSources().size());
    assertEquals(3.0, first.getAqueousTracer("salt", "kg/hr"));
    SystemInterface source = first.getFluid();
    double sum = 0.0;
    for (int phase = 0; phase < source.getNumberOfPhases(); phase++) {
      SystemInterface product = source.phaseToSystem(phase);
      sum += product.getAqueousTracerState().getMassKg("salt");
    }
    assertEquals(3.0 / 3600.0, sum, 1e-16);
    assertEquals(0.0, source.phaseToSystem("gas").getAqueousTracerState().getMassKg("salt"));
  }

  @Test
  void serializationAndRollbackRestoreIndependentStateAndCacheEvidence() throws Exception {
    Stream source = feed();
    source.setAqueousTracer("salt", 6.0);
    source.run();
    assertFalse(source.needRecalculation());
    Stream.TransientState snapshot = source.captureTransientState();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(source);
    }
    Stream restored;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (Stream) input.readObject();
    }
    assertEquals(source.getTransientStateIdentity(), restored.getTransientStateIdentity());
    restored.setAqueousTracer("salt", 10.0);
    assertTrue(restored.needRecalculation());
    assertEquals(6.0, source.getAqueousTracer("salt", "kg/hr"));
    source.setAqueousTracer("salt", 7.0);
    assertTrue(source.needRecalculation());
    source.restoreTransientState(snapshot);
    assertEquals(6.0, source.getAqueousTracer("salt", "kg/hr"));
    assertFalse(source.needRecalculation());
  }

  @Test
  void reportsExplicitConcentrationAndReferenceVolumeWithoutMutatingSource() {
    Stream source = feed();
    source.setAqueousTracer("salt", 2.0);
    AqueousTracerReport report = source.getAqueousTracerReport();
    assertEquals(2.0 / source.getFlowRate("kg/hr") * 1e6, report.getMgPerKgWholeCarrier("salt"), 1e-10);
    assertEquals(2.0 / source.getFluid().getPhase("aqueous").getFlowRate("kg/hr") * 1e6,
        report.getMgPerKgAqueousCarrier("salt"), 1e-9);
    assertNull(report.getPtb("salt"));
    double pressure = source.getPressure();
    double temperature = source.getTemperature();
    AqueousTracerReport referenced = source.getAqueousTracerReport(303.15, 1e6);
    double volume = source.getFluid().getPhase("oil").getMass()
        / source.getFluid().getPhase("oil").getPhysicalProperties().getDensity();
    double expected = (2.0 / 3600.0 / 0.45359237) / (volume / 0.158987294928 / 1000.0);
    assertEquals(expected, referenced.getPtb("salt"), expected * 1e-6);
    assertEquals(pressure, source.getPressure(), 0.0);
    assertEquals(temperature, source.getTemperature(), 0.0);
    source.setAqueousTracer("salt", 5.0);
    assertEquals(2.0 / 3600.0, report.getTracers().getMassKg("salt"));
    assertThrows(IllegalArgumentException.class, () -> source.getAqueousTracerReport(0.0, 1e5));
  }

  @Test
  void immutableStateRetainsNamedZeroAndRejectsOverflow() {
    AqueousTracerState zero = AqueousTracerState.empty().with("salt", 0.0, "zero");
    assertFalse(zero.isEmpty());
    assertFalse(zero.hasPositiveMass());
    assertTrue(zero.scaled(0.0).getTracers().containsKey("salt"));
    assertThrows(IllegalArgumentException.class,
        () -> AqueousTracerState.empty().with("salt", Double.MAX_VALUE, "a").scaled(2.0));
    assertThrows(IllegalArgumentException.class,
        () -> AqueousTracerState.empty().with("salt", Double.POSITIVE_INFINITY, "a"));
  }

  @Test
  void preFieldSerializedFluidLoadsWithoutInventingTracerAndSupportsNewCopies() throws Exception {
    try (InputStream resource = getClass().getResourceAsStream("/process/aqueous-tracer-pre-state-16cd5f2.ser");
        ObjectInputStream input = new ObjectInputStream(resource)) {
      SystemInterface legacy = (SystemInterface) input.readObject();
      assertTrue(legacy.getAqueousTracerState().isEmpty());
      assertEquals(1001.0, legacy.getFlowRate("kg/hr"), 1e-10);
      Stream stream = new Stream("legacy", legacy);
      stream.setAqueousTracer("salt", 3.0);
      assertEquals(3.0, stream.clone("new copy").getAqueousTracer("salt", "kg/hr"), 1e-12);
    }
  }

}
