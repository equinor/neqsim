package neqsim.physicalproperties.methods.liquidphysicalproperties.viscosity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemPrEos;

/**
 * Reference points excluded from the pure-liquid viscosity fits in the component database guide.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class PureLiquidViscosityDataTest {
  /**
   * Exercise the public polynomial selector on a pure liquid phase at its reference state. The n-heptane measurements
   * are from Michailidou et al. (2014), Reference Correlation of the Viscosity of n-Heptane from the Triple Point to
   * 600 K and up to 248 MPa, DOI 10.1063/1.4875930, Appendix 6. Convert MPa to bar by multiplying by 10 and microPa s
   * to mPa s by dividing by 1000.
   *
   * @param name database component name
   * @param temperature temperature in K
   * @param pressure absolute pressure in bar
   * @param reference measured or reference-correlation viscosity in mPa s
   */
  @ParameterizedTest
  @CsvSource({"acetone,298.15,1.008,0.302", "ethanol,288.15,1.008,1.309", "ethanolPVTsim,298.15,1.008,1.084",
      "methanolPVTsim,298.15,1.008,0.549", "1-propanol,308.15,0.98,1.5543", "i-propanol,298.15,1.01325,2.089",
      "ammonia,220,0.33731,0.34727", "ammonia,300,10.611,0.125", "ammonia,340,30.792,0.08503",
      "H2O2,285.05,1.01325,1.456", "H2O2,292.75,1.01325,1.272", "n-heptane,298.30,1,0.38750",
      "n-heptane,298.30,25,0.39870", "n-heptane,298.30,50,0.40870", "n-heptane,350.10,1,0.23810",
      "n-heptane,350.10,25,0.24560"})
  void pureLiquidMatchesReference(String name, double temperature, double pressure, double reference) {
    SystemPrEos fluid = new SystemPrEos(temperature, pressure);
    fluid.addComponent(name, 1.0);
    fluid.init(0);
    PhaseInterface liquid = fluid.getPhase(1);
    liquid.getPhysicalProperties().setViscosityModel("polynom");
    liquid.initPhysicalProperties(PhysicalPropertyType.DYNAMIC_VISCOSITY);
    assertEquals(reference, liquid.getViscosity("cP"), 0.02 * reference);
  }
}
