package neqsim.process.util.monitor;

import java.util.HashMap;
import neqsim.process.equipment.pump.ESPPump;
import neqsim.process.equipment.pump.Pump;
import neqsim.thermo.util.readwrite.Value;

/**
 * PumpResponse class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class PumpResponse extends BaseResponse {
  public HashMap<String, Value> data = new HashMap<String, Value>();
  public Double suctionTemperature;
  public Double dischargeTemperature;
  public Double suctionPressure;
  public Double dischargePressure;
  // public Double polytropicHead;
  // public Double polytropicEfficiency;
  public Double power;
  public Double duty;
  public Double suctionVolumeFlow;
  public Double internalVolumeFlow;
  public Double dischargeVolumeFlow;
  public Double molarMass;
  public Double suctionMassDensity;
  /** ESP liquid-mixture density used for head, in kg/m3; absent when no head calculation was made. */
  public Double liquidDensityForHead;
  public Double dischargeMassDensity;
  public Double massflow;
  public Integer speed;

  /**
   * Constructor for PumpResponse.
   *
   * @param inputPump a {@link neqsim.process.equipment.pump.Pump} object
   */
  public PumpResponse(Pump inputPump) {
    super(inputPump);
    molarMass = inputPump.getInletStream().getFluid().getMolarMass();
    suctionMassDensity = inputPump.getInletStream().getFluid().getDensity("kg/m3");
    dischargeMassDensity = inputPump.getOutletStream().getFluid().getDensity("kg/m3");
    massflow = inputPump.getInletStream().getFluid().getFlowRate("kg/hr");
    suctionVolumeFlow = inputPump.getInletStream().getFluid().getFlowRate("m3/hr");
    dischargeVolumeFlow = inputPump.getOutletStream().getFluid().getFlowRate("m3/hr");
    suctionPressure = inputPump.getInletStream().getPressure("bara");
    suctionTemperature = inputPump.getInletStream().getTemperature("C");
    dischargeTemperature = inputPump.getOutletStream().getTemperature("C");
    dischargePressure = inputPump.getOutletStream().getPressure("bara");

    // polytropicHead = inputCompressor.getPolytropicFluidHead();
    // polytropicEfficiency =inputCompressor.getPolytropicEfficiency();
    power = inputPump.getPower("W"); // "kW");
    duty = power;
    // speed = inputPump.getSpeed();
    // if(inputCompressor.getAntiSurge().isActive()){
    // internalVolumeFlow =
    // inputCompressor.getCompressorChart().getSurgeCurve().getSurgeFlow(polytropicHead);
    // }

    data.put("suction temperature",
        new Value(Double.toString(suctionTemperature), neqsim.util.unit.Units.getSymbol("temperature")));
    data.put("discharge temperature",
        new Value(Double.toString(dischargeTemperature), neqsim.util.unit.Units.getSymbol("temperature")));
    data.put("suction pressure",
        new Value(Double.toString(suctionPressure), neqsim.util.unit.Units.getSymbol("pressure")));
    data.put("discharge pressure",
        new Value(Double.toString(dischargePressure), neqsim.util.unit.Units.getSymbol("pressure")));
    data.put("mass flow", new Value(Double.toString(massflow), neqsim.util.unit.Units.getSymbol("mass flow")));
    data.put("duty", new Value(Double.toString(duty), neqsim.util.unit.Units.getSymbol("duty")));
    data.put("power", new Value(Double.toString(power), "W"));
    if (inputPump instanceof ESPPump) {
      double density = ((ESPPump) inputPump).getLiquidDensityForHead();
      if (Double.isFinite(density)) {
        liquidDensityForHead = density;
        data.put("liquid density for head", new Value(Double.toString(density), "kg/m3"));
      }
    }
  }
}
