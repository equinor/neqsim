package neqsim.process.util.monitor;

import neqsim.process.equipment.compressor.Compressor;
import neqsim.process.util.report.ReportConfig;
import neqsim.process.util.report.ReportConfig.DetailLevel;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * CompressorResponse class.
 *
 * @author asmund
 * @version $Id: $Id
 */
public class CompressorResponse extends BaseResponse {
  public Double suctionTemperature;
  public Double dischargeTemperature;
  public Double suctionPressure;
  public Double dischargePressure;
  /**
   * Outlet pressure in bara that was set for a compressor with a map and a fixed speed, where the map decides the
   * pressure. Compare it with {@link #dischargePressure}. Null in all other cases.
   */
  public Double requestedDischargePressure;
  public Double polytropicHead;
  public Double polytropicEfficiency;
  public Double power;
  public Double suctionVolumeFlow;
  public Double internalVolumeFlow;
  public Double dischargeVolumeFlow;
  public Double molarMass;
  public Double suctionMassDensity;
  public Double dischargeMassDensity;
  public Double massflow;
  public Double stdFlow;
  public Double speed;
  /** Whether an operating compression state was calculated, rather than a zero-flow bypass. */
  public Boolean compressionStateAvailable;

  /**
   * Constructor for CompressorResponse.
   */
  public CompressorResponse() {
  }

  /**
   * Constructor for CompressorResponse.
   *
   * @param inputCompressor a {@link neqsim.process.equipment.compressor.Compressor} object
   */
  public CompressorResponse(Compressor inputCompressor) {
    super(inputCompressor);
    molarMass = inputCompressor.getInletStream().getFluid().getMolarMass();
    suctionMassDensity = inputCompressor.getInletStream().getFluid().getDensity("kg/m3");
    dischargeMassDensity = inputCompressor.getOutletStream().getFluid().getDensity("kg/m3");
    massflow = inputCompressor.getInletStream().getFluid().getFlowRate("kg/hr");
    stdFlow = inputCompressor.getInletStream().getFluid().getFlowRate("Sm3/hr");
    suctionVolumeFlow = inputCompressor.getInletStream().getFluid().getFlowRate("m3/hr");
    dischargeVolumeFlow = inputCompressor.getOutletStream().getFluid().getFlowRate("m3/hr");
    suctionPressure = inputCompressor.getInletStream().getPressure("bara");
    suctionTemperature = inputCompressor.getInletStream().getTemperature("C");
    dischargeTemperature = inputCompressor.getOutletStream().getTemperature("C");
    dischargePressure = inputCompressor.getOutletStream().getPressure("bara");
    double requestedPressure = inputCompressor.getRequestedOutletPressure("bara");
    if (inputCompressor.isOutletPressureSetByMap() && Double.isFinite(requestedPressure)) {
      requestedDischargePressure = requestedPressure;
    }
    polytropicHead = inputCompressor.getPolytropicFluidHead();
    polytropicEfficiency = inputCompressor.getPolytropicEfficiency();
    power = inputCompressor.getPower("kW");
    speed = inputCompressor.getSpeed();
    compressionStateAvailable = inputCompressor.isActive();
    if (!compressionStateAvailable && massflow == 0.0) {
      // The suction state is intensive: flash a reference amount without changing the actual
      // stream. No compression state was calculated, so the discharge state remains absent.
      suctionMassDensity = referenceSuctionDensity(inputCompressor);
      dischargeMassDensity = null;
      dischargeTemperature = null;
      suctionVolumeFlow = 0.0;
      dischargeVolumeFlow = 0.0;
    } else if (inputCompressor.getAntiSurge().isActive()) {
      internalVolumeFlow = inputCompressor.getCompressorChart().getSurgeCurve().getSurgeFlow(polytropicHead);
    }
  }

  /**
   * Evaluates an intensive suction density for a zero-flow stream without mutating the flowsheet.
   *
   * @param compressor compressor with a zero-flow inlet
   * @return density in kg/m3, or null when the reference flash does not provide a valid density
   */
  private static Double referenceSuctionDensity(Compressor compressor) {
    try {
      SystemInterface reference = compressor.getInletStream().getFluid().clone();
      reference.setTotalFlowRate(1.0, "kg/hr");
      new ThermodynamicOperations(reference).TPflash();
      reference.initProperties();
      double density = reference.getDensity("kg/m3");
      return Double.isFinite(density) && density > 0.0 ? density : null;
    } catch (RuntimeException ex) {
      return null;
    }
  }

  /** {@inheritDoc} */
  @Override
  public void applyConfig(ReportConfig cfg) {
    DetailLevel level = getDetailLevel(cfg);
    if (level == DetailLevel.SUMMARY) {
      polytropicHead = null;
      polytropicEfficiency = null;
      internalVolumeFlow = null;
      speed = null;
    } else if (level == DetailLevel.MINIMUM) {
      polytropicHead = null;
      polytropicEfficiency = null;
      internalVolumeFlow = null;
      speed = null;
      suctionTemperature = null;
      dischargeTemperature = null;
      suctionVolumeFlow = null;
      dischargeVolumeFlow = null;
      molarMass = null;
      suctionMassDensity = null;
      dischargeMassDensity = null;
      massflow = null;
      stdFlow = null;
    }
  }
}
