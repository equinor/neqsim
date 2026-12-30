package neqsim.process.util.monitor;

import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.process.equipment.membrane.MembraneSeparator;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.util.readwrite.Value;
import neqsim.util.unit.Units;

/**
 * Report of a membrane separator.
 *
 * @author NeqSim development team
 * @version 1.0
 */
public class MembraneResponse extends BaseResponse {
  /** Results by name. */
  public Map<String, Value> data = new LinkedHashMap<String, Value>();

  /**
   * Reads the results of a membrane separator after a run.
   *
   * @param membrane membrane separator
   */
  public MembraneResponse(MembraneSeparator membrane) {
    super(membrane);
    if (membrane.getInletStream() == null) {
      return;
    }
    addStream("feed", membrane.getInletStream());
    addStream("permeate", membrane.getPermeateStream());
    addStream("retentate", membrane.getRetentateStream());
    data.put("membrane area", new Value(Double.toString(membrane.getMembraneArea()), "m2"));
    data.put("stage cut", new Value(Double.toString(membrane.getStageCut()), ""));
    for (String component : membrane.getInletStream().getFluid().getComponentNames()) {
      data.put("permeate recovery " + component,
          new Value(Double.toString(membrane.getPermeateRecovery(component)), ""));
    }
  }

  /**
   * Adds flow, temperature and pressure of a stream.
   *
   * @param name name of the stream in the report
   * @param stream stream
   */
  private void addStream(String name, StreamInterface stream) {
    String flowUnit = Units.getSymbol("mass flow");
    String temperatureUnit = Units.getSymbol("temperature");
    String pressureUnit = Units.getSymbol("pressure");
    data.put(name + " mass flow", new Value(Double.toString(stream.getFlowRate(flowUnit)), flowUnit));
    data.put(name + " temperature",
        new Value(Double.toString(stream.getTemperature(temperatureUnit)), temperatureUnit));
    data.put(name + " pressure", new Value(Double.toString(stream.getPressure(pressureUnit)), pressureUnit));
  }
}
