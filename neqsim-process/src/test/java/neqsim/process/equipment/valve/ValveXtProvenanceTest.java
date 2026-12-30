package neqsim.process.equipment.valve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Map;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.mechanicaldesign.valve.ValveMechanicalDesign;
import neqsim.thermo.system.SystemSrkEos;

/**
 * Tests the gas-valve xT provenance on report, restore and serialization paths.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class ValveXtProvenanceTest {
  /** A restored default must not become a vendor-specified factor. */
  @Test
  void restoreKeepsUntouchedLegacyFactor() {
    ThrottlingValve valve = gasValve();
    ValveMechanicalDesign design = valve.getMechanicalDesign();
    Map<String, Object> before = design.calcValveSize();
    ThrottlingValve.TransientState snapshot = valve.captureTransientState();
    design.setxT(0.75);
    valve.restoreTransientState(snapshot);
    Map<String, Object> after = design.calcValveSize();
    assertEquals(before.get("Cv"), after.get("Cv"));
    assertEquals(true, after.get("xTFromDefault"));
    assertTrue(after.containsKey("xTWarning"));
  }

  /**
   * The same numeric factor provided explicitly must remain explicit through a serialized checkpoint.
   *
   * @throws Exception on serialization failure
   */
  @Test
  void serializedSnapshotDistinguishesExplicitLegacyNumber() throws Exception {
    ThrottlingValve valve = gasValve();
    ValveMechanicalDesign design = valve.getMechanicalDesign();
    design.setxT(0.137);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(valve.captureTransientState());
    }
    design.setxT(0.75);
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      valve.restoreTransientState((ThrottlingValve.TransientState) input.readObject());
    }
    Map<String, Object> result = design.calcValveSize();
    assertEquals(0.137, result.get("xT"));
    assertEquals(false, result.get("xTFromDefault"));
    assertFalse(result.containsKey("xTWarning"));
  }

  /** Both report paths expose the current calculation basis without recalculating valve dimensions. */
  @Test
  void gasValveReportsNameCurrentFactor() {
    ThrottlingValve valve = gasValve();
    ValveMechanicalDesign design = valve.getMechanicalDesign();
    design.calcDesign();
    JsonObject direct = JsonParser.parseString(design.toJson()).getAsJsonObject();
    JsonObject sizing = JsonParser.parseString(valve.getSizingReportJson()).getAsJsonObject();
    assertNotNull(direct.getAsJsonObject("currentIecGasSizingBasis"));
    assertEquals(0.137, direct.getAsJsonObject("currentIecGasSizingBasis").get("xT").getAsDouble(), 0.0);
    JsonObject basis = sizing.getAsJsonObject("currentIecGasSizingBasis");
    assertTrue(basis.get("xTFromDefault").getAsBoolean());
    assertTrue(basis.get("xTWarning").getAsString().contains("vendor"));
    design.setxT(0.75);
    basis = JsonParser.parseString(valve.getSizingReportJson()).getAsJsonObject()
        .getAsJsonObject("currentIecGasSizingBasis");
    assertFalse(basis.get("xTFromDefault").getAsBoolean());
    assertFalse(basis.has("xTWarning"));
  }

  /**
   * Creates a basic IEC gas valve with a positive pressure drop and flow.
   *
   * @return the solved valve
   */
  private static ThrottlingValve gasValve() {
    SystemSrkEos fluid = new SystemSrkEos(298.15, 80.0);
    fluid.addComponent("methane", 0.9);
    fluid.addComponent("ethane", 0.1);
    fluid.setMixingRule("classic");
    Stream feed = new Stream("feed", fluid);
    feed.setFlowRate(120000.0, "kg/hr");
    feed.run();
    ThrottlingValve valve = new ThrottlingValve("PCV", feed);
    valve.setOutletPressure(40.0, "bara");
    valve.setPercentValveOpening(100.0);
    valve.getMechanicalDesign().setValveSizingStandard("IEC 60534");
    valve.run();
    return valve;
  }
}
