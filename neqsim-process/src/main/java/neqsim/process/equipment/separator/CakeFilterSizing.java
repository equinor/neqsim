package neqsim.process.equipment.separator;

import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.equipment.stream.StreamInterface;

/**
 * Process area sizing for batch pressure and continuous vacuum filters on a measured net filtrate flux basis.
 *
 * @author Even Solbraa
 * @version 1.0
 */
public interface CakeFilterSizing extends ProcessEquipmentInterface {
  /**
   * Gets the filtered liquid.
   *
   * @return solved filtrate stream
   */
  StreamInterface getLiquidOutStream();

  /**
   * Applies the surface area to the equipment.
   *
   * @param area filter area in square metres
   */
  void setFilterArea(double area);

  /**
   * Sizes the filter from net liquid production divided by tested full-cycle flux. The flux must include cake build-up,
   * drying, cake discharge and wash time for the selected operating conditions.
   *
   * @param netFluxM3PerM2Hour measured filtrate flow per total cloth area and elapsed cycle time (m3/m2/h)
   * @return required active cloth area in m2
   */
  default double sizeForFiltrateFlux(double netFluxM3PerM2Hour) {
    if (!Double.isFinite(netFluxM3PerM2Hour) || netFluxM3PerM2Hour <= 0.0) {
      throw new IllegalArgumentException("Net filtrate flux must be finite and positive in m3/m2/h");
    }
    if (getCalculationIdentifier() == null || getLiquidOutStream() == null) {
      throw new IllegalStateException("Run the filter before sizing its cloth area");
    }
    neqsim.thermo.system.SystemInterface filtrate = getLiquidOutStream().getThermoSystem();
    if (filtrate.getNumberOfPhases() != 1 || filtrate.hasPhaseType("gas")) {
      throw new IllegalStateException("Filter area sizing requires a single liquid filtrate phase");
    }
    double area = getLiquidOutStream().getFlowRate("m3/hr") / netFluxM3PerM2Hour;
    if (!Double.isFinite(area) || area <= 0.0) {
      throw new IllegalStateException("A positive liquid filtrate duty is required");
    }
    setFilterArea(area);
    return area;
  }
}
