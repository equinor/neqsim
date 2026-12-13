package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.mcp.runners.Validator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * Process files with light ends, water and measured petroleum fractions.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class InlinePetroleumProcessTest {
  private static final String MODEL = "{fluid:{model:'PR',temperature:350,pressure:50,multiPhaseCheck:true,"
      + "components:{methane:0.55,water:0.10},"
      + "tbpFractions:[{name:'C9',moleFraction:0.1,molarMass_kg_mol:0.128,density_g_cm3:0.75}],"
      + "plusFraction:{name:'C10+',moleFraction:0.25,molarMass_kg_mol:0.317,density_g_cm3:0.87,groups:6},"
      + "binaryInteractionParameters:[{comp1:'methane',comp2:'C9',kij:0.025}]},"
      + "process:[{name:'feed',type:'Stream',properties:{flowRate:[1000,'kg/hr']}},"
      + "{name:'separator',type:'ThreePhaseSeparator',inlet:'feed'}]}";

  /** Replay both cubic and associating cases with six additional groups. */
  @Test
  void inlineCases() {
    for (String spec : new String[] {MODEL, MODEL.replace("'PR'", "'CPA',mixingRule:10")}) {
      String json = JsonParser.parseString(spec).toString();
      String validation = Validator.validate(json);
      assertFalse(validation.contains("COMPOSITION_SUM"), validation);
      SimulationResult built = JsonProcessBuilder.buildAndRun(json);
      assertTrue(built.isSuccess(), built.toJson());
      SystemInterface fluid = ((StreamInterface) built.getProcessSystem().getUnit("feed")).getFluid();
      assertEquals(9, fluid.getNumberOfComponents());
      assertEquals(0.1, fluid.getComponent("water").getz(), 1e-7);
      double kij = ((neqsim.thermo.phase.PhaseEos) fluid.getPhase(0)).getMixingRule().getBinaryInteractionParameter(
          fluid.getComponent("methane").getComponentNumber(), fluid.getComponent("C9_PC").getComponentNumber());
      assertEquals(0.025, kij, 1e-10);
      JsonObject response = JsonParser.parseString(ProcessRunner.run(json)).getAsJsonObject();
      assertEquals("success", response.get("status").getAsString(), response.toString());
    }
  }

  /** A missing interaction must not be silently dropped. */
  @Test
  void rejectsMissingCut() {
    String json = JsonParser.parseString(MODEL.replace("comp2:'C9'", "comp2:'missing'")).toString();
    assertFalse(JsonProcessBuilder.buildAndRun(json).isSuccess());
  }
}
