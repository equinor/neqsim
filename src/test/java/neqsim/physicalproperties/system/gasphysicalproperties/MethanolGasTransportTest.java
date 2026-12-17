package neqsim.physicalproperties.system.gasphysicalproperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.conductivity.PFCTConductivityMethodMod86;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.PFCTViscosityMethodHeavyOil;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Methanol vapour transport regressions for EvenSol/NeqSim-Colab issue 495.
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class MethanolGasTransportTest extends neqsim.NeqSimTest {
  /**
   * Flash and initialize properties as in the notebook.
   *
   * @param system system at the desired temperature and pressure
   * @return initialized phase
   */
  private PhaseInterface flash(SystemInterface system) {
    system.addComponent("methanol", 1.0);
    if (system instanceof SystemSrkCPAstatoil) {
      system.setMixingRule(10);
    } else {
      system.setMixingRule("classic");
    }
    new ThermodynamicOperations(system).TPflash();
    system.initProperties();
    return system.getPhase(0);
  }

  /** Check both EOS against independent CoolProp 8.1.0 HEOS values in K, microPa s and mW/(m K). */
  @Test
  void matchesAtmosphericVapour() {
    double[][] reference = {{375, 12.107, 22.779}, {400, 12.966, 25.566}, {450, 14.683, 31.624}, {500, 16.399, 38.234}};
    for (double[] row : reference) {
      for (SystemInterface system : new SystemInterface[] {new SystemSrkEos(row[0], 1.01325),
          new SystemSrkCPAstatoil(row[0], 1.01325)}) {
        PhaseInterface gas = flash(system);
        assertEquals(PhaseType.GAS, gas.getType());
        assertEquals(row[1], gas.getViscosity("kg/msec") * 1e6, 0.002 * row[1]);
        assertEquals(row[2], gas.getThermalConductivity("W/mK") * 1e3, 0.002 * row[2]);
      }
    }
  }

  /** Exercise the density terms away from the atmospheric isobar (HEOS at 450 K, 10 bar). */
  @Test
  void includesInitialDensityDependence() {
    PhaseInterface gas = flash(new SystemSrkEos(450, 10));
    assertEquals(PhaseType.GAS, gas.getType());
    assertEquals(14.3494, gas.getViscosity("kg/msec") * 1e6, 0.05);
    assertEquals(33.67119, gas.getThermalConductivity("W/mK") * 1e3, 0.15);
  }

  /** Keep liquid and mixed phases outside the pure-vapour default. */
  @Test
  void preservesLiquidAndMixture() {
    PhaseInterface liquid = flash(new SystemSrkCPAstatoil(298.15, 1.01325));
    assertTrue(liquid.getType() != PhaseType.GAS);
    assertEquals(0.544, liquid.getViscosity("kg/msec") * 1e3, 0.01);
    SystemInterface mixture = new SystemSrkEos(400, 1);
    mixture.addComponent("methane", 0.01);
    PhysicalProperties props = flash(mixture).getPhysicalProperties();
    assertEquals(PFCTViscosityMethodHeavyOil.class, props.getViscosityModel().getClass());
    assertEquals(PFCTConductivityMethodMod86.class, props.getConductivityModel().getClass());
  }

  /** Explicit method selection and user-supplied CSP calibration take precedence. */
  @Test
  void respectsModelOverrides() {
    PhysicalProperties props = flash(new SystemSrkEos(400, 1.01325)).getPhysicalProperties();
    props.setCspViscosityCorrectionFactor(0, 1.05);
    PFCTViscosityMethodHeavyOil tuned = new PFCTViscosityMethodHeavyOil(props);
    tuned.setCspViscosityCorrectionFactor(0, 1.05);
    assertEquals(tuned.calcViscosity(), props.getViscosityModel().calcViscosity(), 1e-14);
    props.setViscosityModel("PFCT-Heavy-Oil");
    props.setConductivityModel("PFCT");
    assertEquals(10.267, props.getViscosityModel().calcViscosity() * 1e6, 0.002);
    assertEquals(24.51, props.getConductivityModel().calcConductivity() * 1e3, 0.01);
  }

  /** Guard against a narrow transition producing a dip in conductivity with rising gas pressure. */
  @Test
  void conductivityRisesThroughDensityTransition() {
    double previous = 0.0;
    for (double pressure : new double[] {10, 20, 30, 40, 50, 60, 80, 100, 120, 150}) {
      PhaseInterface phase = flash(new SystemSrkEos(550, pressure));
      double conductivity = phase.getThermalConductivity("W/mK");
      assertTrue(conductivity > previous, "Conductivity at " + pressure + " bar");
      previous = conductivity;
    }
  }

  /** Check the hot end of the blend and the dense gas fallback directly against the original methods. */
  @Test
  void recoversPfctOutsideGasRange() {
    for (SystemInterface system : new SystemInterface[] {new SystemSrkEos(1200, 1), new SystemSrkEos(550, 200)}) {
      PhysicalProperties props = flash(system).getPhysicalProperties();
      assertEquals(new PFCTViscosityMethodHeavyOil(props).calcViscosity(), props.getViscosityModel().calcViscosity(),
          1e-14);
      assertEquals(new PFCTConductivityMethodMod86(props).calcConductivity(),
          props.getConductivityModel().calcConductivity(), 1e-12);
    }
  }
}
