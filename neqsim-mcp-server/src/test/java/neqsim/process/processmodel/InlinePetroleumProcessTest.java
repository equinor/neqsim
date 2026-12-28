package neqsim.process.processmodel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.mcp.runners.ProcessRunner;
import neqsim.mcp.runners.Validator;
import neqsim.process.equipment.pipeline.TwoFluidPipe;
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

  /** Exporting a lumped fluid moves cuts out of components without losing their share of the feed. */
  @Test
  void exportedComposition() {
    for (String spec : new String[] {MODEL, MODEL.replace("'PR'", "'CPA',mixingRule:10")}) {
      JsonObject model = JsonParser.parseString(spec).getAsJsonObject();
      model.getAsJsonArray("process").set(1,
          JsonParser.parseString(
              "{type:'TwoFluidPipe',name:'pipe',inlet:'feed',properties:{length:1000,diameter:0.3,numberOfSections:4,"
                  + "sectionLengths:[200,250,300,250],elevationProfile:[0,-5,-4,10],heatTransferCoefficient:5,"
                  + "surfaceTemperature:[4,'C']}}"));
      SimulationResult first = new JsonProcessBuilder().build(model.toString());
      assertTrue(first.isSuccess(), first::toJson);
      String saved = first.getProcessSystem().toJson();
      String validation = Validator.validate(saved);
      assertTrue(JsonParser.parseString(validation).getAsJsonObject().get("valid").getAsBoolean(), validation);
      assertFalse(validation.contains("COMPOSITION_SUM"), validation);
      SimulationResult replay = new JsonProcessBuilder().build(saved);
      assertTrue(replay.isSuccess(), replay::toJson);
      TwoFluidPipe pipe = (TwoFluidPipe) replay.getProcessSystem().getUnit("pipe");
      assertArrayEquals(new double[] {0, -5, -4, 10}, pipe.getElevationProfile(), 1e-10);
      assertEquals(5.0, pipe.getHeatTransferCoefficient(), 1e-10);
      assertEquals(277.15, pipe.getSurfaceTemperature(), 1e-10);
      SystemInterface before = ((StreamInterface) first.getProcessSystem().getUnit("feed")).getFluid();
      SystemInterface after = ((StreamInterface) replay.getProcessSystem().getUnit("feed")).getFluid();
      assertEquals(before.getModelName(), after.getModelName());
      assertEquals(before.getMixingRule(), after.getMixingRule());
      assertEquals(before.getNumberOfComponents(), after.getNumberOfComponents());
      for (String name : before.getComponentNames()) {
        assertEquals(before.getComponent(name).getz(), after.getComponent(name).getz(), 1e-9, name);
      }
      double kij = ((neqsim.thermo.phase.PhaseEos) after.getPhase(0)).getMixingRule().getBinaryInteractionParameter(
          after.getComponent("methane").getComponentNumber(), after.getComponent("C9_PC").getComponentNumber());
      assertEquals(0.025, kij, 1e-10);
    }
  }

  /** Check the actual composition once, including the case with only petroleum fractions. */
  @Test
  void characterizedAmounts() {
    String spec = "{fluid:{components:{methane:0.35},characterizedComponents:[{name:'C7',moleFraction:0.65}],"
        + "componentProperties:[{name:'methane',moleFraction:0.35}]},process:[{name:'feed',type:'Stream'}]}";
    JsonObject request = JsonParser.parseString(spec).getAsJsonObject();
    JsonObject fluid = request.getAsJsonObject("fluid");
    JsonObject cut = fluid.getAsJsonArray("characterizedComponents").get(0).getAsJsonObject();
    assertFalse(Validator.validate(request.toString()).contains("COMPOSITION_SUM"));
    cut.addProperty("moleFraction", 0.55);
    assertTrue(Validator.validate(request.toString()).contains("COMPOSITION_SUM"));
    cut.addProperty("moleFraction", -0.1);
    assertTrue(Validator.validate(request.toString()).contains("INVALID_CUT"));
    cut.addProperty("moleFraction", 1.0);
    fluid.remove("componentProperties");
    fluid.getAsJsonObject("components").remove("methane");
    assertTrue(
        JsonParser.parseString(Validator.validate(request.toString())).getAsJsonObject().get("valid").getAsBoolean());
    cut.addProperty("moleFraction", 0.0);
    assertTrue(Validator.validate(request.toString()).contains("EMPTY_COMPONENTS"));
    cut.addProperty("moleFraction", 1.0);
    fluid.add("plusFraction", cut.deepCopy());
    assertTrue(Validator.validate(request.toString()).contains("INVALID_CUT"));
  }

  /** Few plus fraction groups after few TBP cuts are used as written. */
  @Test
  void fewGroupsAreUsedAsWritten() {
    for (int groups = 1; groups <= 3; groups++) {
      String json = JsonParser.parseString(MODEL.replace("groups:6", "groups:" + groups)).toString();
      SimulationResult built = JsonProcessBuilder.buildAndRun(json);
      assertTrue(built.isSuccess(), built.toJson());
      SystemInterface fluid = ((StreamInterface) built.getProcessSystem().getUnit("feed")).getFluid();
      assertEquals(3 + groups, fluid.getNumberOfComponents());
    }
  }

  /** A missing interaction must not be silently dropped. */
  @Test
  void rejectsMissingCut() {
    String json = JsonParser.parseString(MODEL.replace("comp2:'C9'", "comp2:'missing'")).toString();
    assertFalse(JsonProcessBuilder.buildAndRun(json).isSuccess());
  }
}
