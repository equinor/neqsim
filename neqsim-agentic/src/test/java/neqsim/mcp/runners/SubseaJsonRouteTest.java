package neqsim.mcp.runners;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;
import neqsim.process.equipment.subsea.SimpleFlowLine;
import neqsim.process.equipment.subsea.SubseaManifold;
import neqsim.process.processmodel.JsonProcessBuilder;
import neqsim.process.processmodel.SimulationResult;

/**
 * Verify early header binding and unit-aware subsea geometry.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class SubseaJsonRouteTest {
  private static final String MODEL = "{fluid:{model:'SRK',temperature:310,pressure:100,mixingRule:'classic',"
      + "components:{methane:1}},process:[" + "{type:'Stream',name:'W1',properties:{flowRate:[1000,'kg/hr']}},"
      + "{type:'Stream',name:'W2',properties:{flowRate:[2000,'kg/hr']}},"
      + "{type:'Stream',name:'W3',properties:{flowRate:[3000,'kg/hr']}},"
      + "{type:'SubseaManifold',name:'M',inlets:['W1','W2','W3'],properties:{numberOfSlots:3,"
      + "wellRouting:{W2:'test',W3:'shut'}}},"
      + "{type:'SimpleFlowLine',name:'line',inlet:'M.production',properties:{length:[1,'km'],diameter:[200,'mm']}},"
      + "{type:'PLEM',name:'end',inlets:['line','M.test']}]}";

  /** Feed the test and production headers to separate paths and recombine at the PLEM. */
  @Test
  void splitHeaders() {
    String request = JsonParser.parseString(MODEL).toString();
    SimulationResult result = JsonProcessBuilder.buildAndRun(request);
    assertTrue(result.isSuccess(), result.toJson());
    SubseaManifold manifold = (SubseaManifold) result.getProcessSystem().getUnit("M");
    assertEquals(1000, manifold.getProductionStream().getFlowRate("kg/hr"), 1e-6);
    assertEquals(2000, manifold.getTestStream().getFlowRate("kg/hr"), 1e-6);
    SimpleFlowLine line = (SimpleFlowLine) result.getProcessSystem().getUnit("line");
    assertEquals(1000, line.getPipeline().getLength(), 1e-6);
    assertEquals(0.2, line.getPipeline().getDiameter(), 1e-6);
    neqsim.process.equipment.subsea.PLEM end = (neqsim.process.equipment.subsea.PLEM) result.getProcessSystem()
        .getUnit("end");
    assertEquals(3000, end.getOutletStream().getFlowRate("kg/hr"), 1e-6);
    String response = ProcessRunner.run(request);
    assertEquals("success", JsonParser.parseString(response).getAsJsonObject().get("status").getAsString(), response);
  }
}
