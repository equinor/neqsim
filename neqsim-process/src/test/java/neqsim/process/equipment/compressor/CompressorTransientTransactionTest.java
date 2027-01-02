package neqsim.process.equipment.compressor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.commons.lang3.SerializationUtils;
import org.junit.jupiter.api.Test;
import neqsim.process.dynamics.TransientStepTransaction;
import neqsim.process.equipment.stream.EnergyStream;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.processmodel.ProcessSystem;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Verifies accepted pressure commands and discharge state across compressor trials.
 *
 * @author Even Solbraa
 * @version 1.0
 */
class CompressorTransientTransactionTest extends neqsim.NeqSimTest {
  /**
   * Builds a single-phase reference point with the pressure ratio and efficiency of the production train.
   *
   * @return initialized methane compressor at 35 to 70 bara
   */
  private Compressor compressor() {
    SystemSrkEos gas = new SystemSrkEos(303.15, 35.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    Stream feed = new Stream("suction", gas);
    feed.setFlowRate(6.0, "kg/sec");
    feed.run();
    Compressor compressor = new Compressor("export", feed);
    compressor.setOutletPressure(70.0);
    compressor.setIsentropicEfficiency(0.78);
    compressor.run();
    return compressor;
  }

  /** Rollback must retain the previous flash and an outstanding pressure request in a different unit. */
  @Test
  void rejectionRestoresBothBoundariesAndPendingCommand() {
    Compressor unit = compressor();
    ProcessSystem area = new ProcessSystem();
    area.setAutomaticInitialStateSnapshotEnabled(false);
    area.add(unit);
    UUID accepted = UUID.randomUUID();
    area.runTransient(0.5, accepted);
    var inlet = unit.getInletStream();
    var outlet = unit.getOutletStream();
    EnergyStream shaft = unit.getEnergyStream();
    // The port stores the requested PH duty. getPower recomputes the difference after the flash.
    double duty = shaft.getDuty();
    double work = unit.getPower();
    assertEquals(work, duty, 1.0e-3);
    double head = unit.getPolytropicFluidHead();
    double exponent = unit.getPolytropicExponent();
    double efficiency = unit.getPolytropicEfficiency();
    assertTrue(work > 0.0);
    assertFalse(unit.needRecalculation());
    unit.setOutletPressure(7200.0, "kPa");
    assertTrue(unit.needRecalculation());
    try (TransientStepTransaction trial = area.beginTransientStepTransaction()) {
      inlet.setPressure(30.0);
      inlet.run();
      unit.setOutletPressure(30.0, "bara");
      unit.setIsentropicEfficiency(0.65);
      area.runTransient(1.0, UUID.randomUUID());
      assertEquals(0.0, shaft.getDuty());
      assertEquals(0.0, unit.getPolytropicFluidHead());
      trial.rollback();
    }
    assertSame(inlet, unit.getInletStream());
    assertSame(outlet, unit.getOutletStream());
    assertSame(outlet.getFluid(), unit.getThermoSystem());
    assertSame(shaft, unit.getEnergyStream());
    assertEquals(35.0, inlet.getPressure(), 1.0e-9);
    assertEquals(70.0, outlet.getPressure(), 1.0e-9);
    assertEquals(72.0, unit.getRequestedOutletPressure("bara"), 1.0e-9);
    assertEquals(0.78, unit.getIsentropicEfficiency(), 1.0e-10);
    assertEquals(2.0, unit.getActualCompressionRatio(), 1.0e-9);
    assertEquals(head, unit.getPolytropicFluidHead());
    assertEquals(exponent, unit.getPolytropicExponent());
    assertEquals(efficiency, unit.getPolytropicEfficiency());
    assertEquals(duty, shaft.getDuty());
    assertEquals(work, unit.getPower(), 1.0e-6);
    assertEquals(accepted, unit.getCalculationIdentifier());
    assertEquals(0.5, unit.getTime());
    assertEquals(0.5, area.getTime());
    assertTrue(unit.needRecalculation());

    area.runTransientTransactional(0.25, UUID.randomUUID());
    assertEquals(72.0, outlet.getPressure(), 1.0e-9);
    assertTrue(unit.getPower() > work);
    assertEquals(outlet.getFluid().getEnthalpy() - inlet.getFluid().getEnthalpy(), shaft.getDuty(), 1.0e-3);
    assertFalse(unit.needRecalculation());
  }

  /** Restart restores the physical step ID and can recover from a rejected pressure specification. */
  @Test
  void failedTrialCanBeRetriedAfterRestart() {
    Compressor unit = compressor();
    UUID id = UUID.randomUUID();
    unit.runTransient(0.5, id);
    Compressor.Snapshot checkpoint = SerializationUtils.clone(unit.captureTransientState());
    Compressor restarted = SerializationUtils.clone(unit);
    restarted.setOutletPressure(74.0);
    restarted.runTransient(1.0, UUID.randomUUID());
    restarted.restoreTransientState(checkpoint);
    restarted.runTransient(0.5, id);
    assertEquals(0.5, restarted.getTime());
    assertEquals(unit.getPower(), restarted.getPower(), 1.0e-5);
    assertFalse(restarted.needRecalculation());
    restarted.setOutletPressure(-1.0);
    assertThrows(IllegalArgumentException.class, () -> restarted.runTransient(0.5, UUID.randomUUID()));
    restarted.restoreTransientState(checkpoint);
    restarted.run();
    assertEquals(70.0, restarted.getOutletStream().getPressure(), 1.0e-9);
    assertEquals(unit.getPower(), restarted.getPower(), 1.0e-5);
  }

  /** Reject state that the algebraic checkpoint cannot own before any trial is executed. */
  @Test
  void refusesMapsControllersAndForeignConnections() {
    Compressor unit = compressor();
    Compressor.Snapshot state = unit.captureTransientState();
    Compressor other = compressor();
    assertThrows(IllegalArgumentException.class, () -> other.restoreTransientState(state));
    unit.setCalculateSteadyState(false);
    assertThrows(IllegalStateException.class, unit::captureTransientState);
    unit.setCalculateSteadyState(true);
    unit.getAntiSurge().setActive(true);
    assertThrows(IllegalStateException.class, unit::captureTransientState);
    unit.getAntiSurge().setActive(false);
    unit.getCompressorChart().setUseCompressorChart(true);
    assertThrows(IllegalStateException.class, unit::captureTransientState);
    unit.getCompressorChart().setUseCompressorChart(false);
    unit.setEnergyStream(new EnergyStream("external driver"));
    assertThrows(IllegalStateException.class, unit::captureTransientState);
    assertThrows(IllegalStateException.class, () -> unit.restoreTransientState(state));
  }
}
