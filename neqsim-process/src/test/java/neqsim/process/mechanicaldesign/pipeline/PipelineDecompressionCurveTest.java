package neqsim.process.mechanicaldesign.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;
import neqsim.NeqSimTest;
import neqsim.process.equipment.heatexchanger.Heater;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Independent analytic, equilibrium, ownership and scope checks for the decompression path.
 *
 * @author NeqSim
 * @version 1.0
 */
class PipelineDecompressionCurveTest extends NeqSimTest {
  /** Verifies the constant-gamma ideal-gas limit using low-pressure monatomic helium. */
  @Test
  void approachesIndependentIdealGasSimpleWave() {
    SystemInterface fluid = gas("helium", 300.0, 1.0);
    PipelineDecompressionCurve curve = PipelineDecompressionCurve.calculate(fluid, 10000.0, 96);
    double gamma = 5.0 / 3.0;
    double sound0 = Math.sqrt(gamma * 8.31446261815324 * 300.0 / 0.004002602);
    assertTrue(curve.hasReachedSonicState());
    for (PipelineDecompressionCurve.Point point : curve.getPoints()) {
      double temperature = 300.0 * Math.pow(point.getPressurePa() / 1.0e5, (gamma - 1.0) / gamma);
      double sound = sound0 * Math.sqrt(temperature / 300.0);
      double velocity = 2.0 * (sound0 - sound) / (gamma - 1.0);
      assertEquals(temperature, point.getTemperatureK(), temperature * 0.003);
      assertEquals(sound, point.getSoundSpeedMPerS(), sound * 0.003);
      assertEquals(velocity, point.getOutflowVelocityMPerS(), 1.2);
      assertEquals(point.getSoundSpeedMPerS() - point.getOutflowVelocityMPerS(), point.getWaveSpeedMPerS(), 0.0);
      assertEquals(1.0, point.getPhaseMoleFractions().get(0), 1.0e-12);
    }
    assertTrue(curve.getMaximumEntropyDeviationJPerKgK() < 0.01);
  }

  /** Checks that quadrature refinement reduces the independent ideal-gas outflow error. */
  @Test
  void pressureGridRefinementImprovesQuadrature() {
    SystemInterface fluid = gas("helium", 300.0, 0.1);
    double coarse = outflowError(PipelineDecompressionCurve.calculate(fluid, 5000.0, 8));
    double refined = outflowError(PipelineDecompressionCurve.calculate(fluid, 5000.0, 128));
    assertTrue(refined < coarse, "Pressure refinement should reduce the trapezoidal integration error");
    assertTrue(refined < 0.1);
  }

  /**
   * Compares the last unsaturated pressure-grid state against an analytic helium simple wave.
   *
   * @param curve curve stopping at a fixed pressure above its sonic state
   * @return absolute outflow error in m/s
   */
  private static double outflowError(PipelineDecompressionCurve curve) {
    PipelineDecompressionCurve.Point point = curve.getPoints().get(curve.getPoints().size() - 1);
    double gamma = 5.0 / 3.0;
    double sound0 = Math.sqrt(gamma * 8.31446261815324 * 300.0 / 0.004002602);
    double sound = sound0 * Math.pow(point.getPressurePa() / 10000.0, (gamma - 1.0) / (2.0 * gamma));
    return Math.abs(point.getOutflowVelocityMPerS() - 2.0 * (sound0 - sound) / (gamma - 1.0));
  }

  /** Independently reflashes a two-phase CO2 state and differentiates its equilibrium density. */
  @Test
  void twoPhaseAcousticsUseTheWholeEquilibriumIsentrope() {
    SystemInterface source = gas("CO2", 293.15, 80.0);
    SystemInterface basis = source.clone();
    basis.setMultiPhaseCheck(true);
    new ThermodynamicOperations(basis).TPflash();
    basis.init(3);
    double entropy = basis.getEntropy();
    PipelineDecompressionCurve curve = PipelineDecompressionCurve.calculate(source, 1.0e6, 80);
    assertNotNull(curve.getFirstTwoPhaseLowerPressurePa());
    assertTrue(curve.getFirstTwoPhaseUpperPressurePa() >= curve.getFirstTwoPhaseLowerPressurePa());
    PipelineDecompressionCurve.Point twoPhase = null;
    for (PipelineDecompressionCurve.Point point : curve.getPoints()) {
      double sum = 0.0;
      for (double fraction : point.getPhaseMoleFractions()) {
        assertTrue(fraction >= 0.0 && fraction <= 1.0);
        sum += fraction;
      }
      assertEquals(1.0, sum, 1.0e-10);
      if (point.getNumberOfPhases() == 2) {
        twoPhase = point;
      }
    }
    assertNotNull(twoPhase);
    double pressure = twoPhase.getPressurePa();
    SystemInterface low = isentropic(basis, entropy, pressure * (1.0 - 2.0e-5));
    SystemInterface high = isentropic(basis, entropy, pressure * (1.0 + 2.0e-5));
    double derivativeSound = Math.sqrt(
        pressure * 4.0e-5 / (high.getMass("kg") / high.getVolume("m3") - low.getMass("kg") / low.getVolume("m3")));
    assertEquals(derivativeSound, twoPhase.getSoundSpeedMPerS(), derivativeSound * 0.01);
    assertEquals(entropy, low.getEntropy(), Math.max(1.0, Math.abs(entropy)) * 1.0e-6);
    assertEquals(entropy, high.getEntropy(), Math.max(1.0, Math.abs(entropy)) * 1.0e-6);
  }

  /**
   * Performs an independent PS calculation for an acoustic reference.
   *
   * @param basis private initial state
   * @param entropy reference total entropy in J/K
   * @param pressure target absolute pressure in Pa
   * @return initialized equilibrium state
   */
  private static SystemInterface isentropic(SystemInterface basis, double entropy, double pressure) {
    SystemInterface state = basis.clone();
    state.setPressure(pressure, "Pa");
    new ThermodynamicOperations(state).PSflash(entropy);
    state.init(3);
    return state;
  }

  /**
   * Confirms that source fluids and immutable snapshots have distinct state ownership.
   *
   * @throws Exception if serialization fails
   */
  @Test
  void doesNotMutateSourceAndSerializesWithoutLiveReferences() throws Exception {
    SystemInterface source = gas("methane", 315.0, 40.0);
    double originalTemperature = source.getTemperature();
    double originalPressure = source.getPressure();
    boolean originalMultiPhase = source.doMultiPhaseCheck();
    PipelineDecompressionCurve curve = PipelineDecompressionCurve.calculate(source, 5.0e5, 32);
    assertEquals(originalTemperature, source.getTemperature(), 0.0);
    assertEquals(originalPressure, source.getPressure(), 0.0);
    assertEquals(originalMultiPhase, source.doMultiPhaseCheck());
    assertThrows(UnsupportedOperationException.class, () -> curve.getPoints().clear());
    assertThrows(UnsupportedOperationException.class, () -> curve.getInitialMoleFractions().clear());
    assertThrows(UnsupportedOperationException.class, () -> curve.getPoints().get(0).getPhaseMoleFractions().clear());
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(curve);
    }
    PipelineDecompressionCurve restored;
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      restored = (PipelineDecompressionCurve) input.readObject();
    }
    assertEquals(curve.toMap(), restored.toMap());
    source.setTemperature(350.0);
    assertEquals(315.0, curve.getPoints().get(0).getTemperatureK(), 1.0e-8);
  }

  /** Verifies actual endpoint states and the separately requested synthetic design envelope. */
  @Test
  void endpointCandidatesPreserveCoexistingCompositionPressureAndTemperature() {
    Stream feed = new Stream("inlet", gas("methane", 320.0, 40.0));
    feed.run();
    Heater pipe = new Heater("endpoint fixture", feed);
    pipe.setOutTemperature(300.0);
    pipe.setOutPressure(30.0);
    pipe.run();
    // Deliberately distinct outlet composition verifies that the candidate helper does not copy inlet composition.
    SystemInterface outlet = gas("nitrogen", 300.0, 30.0);
    pipe.getOutletStream().setFluid(outlet);
    List<PipelineDecompressionCurve> candidates = PipelineDecompressionCurve.forPipeEndpoints(pipe, 5.0e5, 16);
    assertEquals(320.0, candidates.get(0).getPoints().get(0).getTemperatureK(), 1.0e-8);
    assertEquals(4.0e6, candidates.get(0).getPoints().get(0).getPressurePa(), 1.0e-6);
    assertEquals(300.0, candidates.get(1).getPoints().get(0).getTemperatureK(), 1.0e-8);
    assertEquals(3.0e6, candidates.get(1).getPoints().get(0).getPressurePa(), 1.0e-6);
    assertTrue(candidates.get(0).getInitialMoleFractions().containsKey("methane"));
    assertTrue(candidates.get(1).getInitialMoleFractions().containsKey("nitrogen"));
    assertEquals("ACTUAL_PIPE_OUTLET_STATE", candidates.get(1).getInitialStateSelection());
    PipelineDecompressionCurve envelope = PipelineDecompressionCurve.forPipeEnvelope(pipe, 5.0e5, 16);
    assertEquals(4.0e6, envelope.getPoints().get(0).getPressurePa(), 1.0e-6);
    assertEquals(300.0, envelope.getPoints().get(0).getTemperatureK(), 1.0e-8);
    assertTrue(envelope.getInitialStateSelection().startsWith("EXPLICIT_"));
    assertEquals(3.0e6, outlet.getPressure("Pa"), 1.0e-6);
  }

  /** Rejects unsupported phase models and malformed grids without accepting partial results. */
  @Test
  void rejectsInvalidInputsAndHonorsCooperativeBudget() {
    SystemInterface fluid = gas("methane", 315.0, 40.0);
    assertThrows(IllegalArgumentException.class, () -> PipelineDecompressionCurve.calculate(fluid, 5.0e5, 7));
    assertThrows(IllegalArgumentException.class, () -> PipelineDecompressionCurve.calculate(fluid, 4.0e6, 16));
    assertThrows(IllegalArgumentException.class,
        () -> PipelineDecompressionCurve.calculate(fluid, 5.0e5, 16, Double.NaN));
    assertThrows(CancellationException.class,
        () -> PipelineDecompressionCurve.calculateBounded(fluid, 5.0e5, 16, 1.0e-4, System.nanoTime() - 1L));
    PipelineDecompressionCurve truncated = PipelineDecompressionCurve.calculate(fluid, 3.8e6, 8);
    assertFalse(truncated.hasReachedSonicState());
    fluid.setHydrateCheck(true);
    assertThrows(UnsupportedOperationException.class, () -> PipelineDecompressionCurve.calculate(fluid, 5.0e5, 16));
  }

  /**
   * Creates an explicitly configured pure-component EOS fixture.
   *
   * @param component database component name
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @return private fluid without a prior flash
   */
  static SystemInterface gas(String component, double temperature, double pressure) {
    SystemInterface fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent(component, 1.0);
    fluid.setMixingRule(2);
    return fluid;
  }
}
