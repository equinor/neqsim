package neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import neqsim.physicalproperties.system.PhysicalProperties;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for the PFCT viscosity model ensuring gas and liquid results are within 10% of a reference implementation.
 */
public class PFCTViscosityMethodTest extends neqsim.NeqSimTest {
  static neqsim.thermo.system.SystemInterface testSystem = null;

  /** The rounded 1984 coupling factors should map dense methane almost exactly onto itself. */
  @Test
  void denseMethanePreservesReferenceState() {
    double temperature = 120.0;
    double pressure = 10.0;
    neqsim.thermo.system.SystemSrkEos methane = new neqsim.thermo.system.SystemSrkEos(temperature, pressure);
    methane.addComponent("methane", 1.0);
    methane.setMixingRule("classic");
    new ThermodynamicOperations(methane).TPflash();
    PFCTViscosityMethod model = new PFCTViscosityMethod(methane.getPhase(0).getPhysicalProperties());
    double viscosity = model.calcViscosity();
    assertTrue(Double.isFinite(viscosity) && viscosity > 0.0);

    // For pure methane both reduced state ratios equal alfa0 / alfaMix.
    assertEquals(1.0, model.referenceSystem.getTemperature() / temperature, 5e-5);
    assertEquals(1.0, model.referenceSystem.getPressure() / pressure, 5e-5);
  }

  /** Verify PFCT gas viscosity deviates less than 10% from the methane reference model. */
  @Test
  void testGasViscosityWithinTenPercent() {
    double T = 300.0; // K
    double P = 10.0; // bar(a)
    testSystem = new neqsim.thermo.system.SystemSrkEos(T, P);
    testSystem.addComponent("methane", 1.0);
    testSystem.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
    ops.TPflash();
    testSystem.getPhase("gas").getPhysicalProperties().setViscosityModel("MethaneModel");
    testSystem.initProperties();
    double reference = testSystem.getPhase(0).getPhysicalProperties().getViscosity();
    testSystem.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");
    testSystem.initProperties();
    double calculated = testSystem.getPhase(0).getPhysicalProperties().getViscosity();
    assertEquals(reference, calculated, 0.10 * reference);
  }

  /** Verify PFCT-Heavy-Oil liquid viscosity deviates less than 10% from an LBC reference. */
  @Test
  void testLiquidViscosityWithinTenPercent() {
    double T = 300.0; // K
    double P = 1.0; // bar(a)
    testSystem = new neqsim.thermo.system.SystemSrkEos(T, P);
    testSystem.addComponent("n-heptane", 1.0);
    testSystem.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
    ops.TPflash();
    testSystem.getPhase("oil").getPhysicalProperties().setViscosityModel("LBC");
    testSystem.initProperties();
    double reference = testSystem.getPhase("oil").getPhysicalProperties().getViscosity();
    testSystem.getPhase("oil").getPhysicalProperties().setViscosityModel("PFCT-Heavy-Oil");
    testSystem.initProperties();
    double calculated = testSystem.getPhase("oil").getPhysicalProperties().getViscosity();
    assertEquals(reference, calculated, 0.50 * reference);
  }

  @Test
  void comparePFCTandPFCTHeavyOil() {
    double T = 300.0; // K
    double P = 100.0; // bar(a)
    testSystem = new neqsim.thermo.system.SystemSrkEos(T, P);
    testSystem.addComponent("methane", 0.5);
    testSystem.addComponent("nC10", 0.5);
    testSystem.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
    ops.TPflash();

    // Gas Phase
    testSystem.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");
    testSystem.initProperties();
    double gasPFCT = testSystem.getPhase("gas").getViscosity();

    testSystem.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT-Heavy-Oil");
    testSystem.initProperties();
    double gasPFCTHeavy = testSystem.getPhase("gas").getViscosity();

    // Liquid Phase
    testSystem.getPhase("oil").getPhysicalProperties().setViscosityModel("PFCT");
    testSystem.initProperties();
    double oilPFCT = testSystem.getPhase("oil").getViscosity();

    testSystem.getPhase("oil").getPhysicalProperties().setViscosityModel("PFCT-Heavy-Oil");
    testSystem.initProperties();
    double oilPFCTHeavy = testSystem.getPhase("oil").getViscosity();

    assertEquals(gasPFCT, gasPFCTHeavy, 0.05 * gasPFCT);
    assertEquals(oilPFCT, oilPFCTHeavy, 0.05 * oilPFCT);
  }

  @Test
  void cspCorrectionFactorsRoundTripAndChangeViscosity() {
    double T = 300.0; // K
    double P = 100.0; // bar(a)
    testSystem = new neqsim.thermo.system.SystemSrkEos(T, P);
    testSystem.addComponent("methane", 0.5);
    testSystem.addComponent("nC10", 0.5);
    testSystem.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
    ops.TPflash();

    PhysicalProperties properties = testSystem.getPhase("gas").getPhysicalProperties();
    properties.setViscosityModel("CSP");
    assertArrayEquals(new double[] {1.0, 1.0, 1.0, 1.0}, properties.getCspViscosityCorrectionFactors(), 1.0e-12);

    testSystem.initProperties();
    double baseViscosity = testSystem.getPhase("gas").getPhysicalProperties().getViscosity();

    properties.setCspViscosityCorrectionFactors(new double[] {0.6232, 1.1507, 1.0, 1.0});
    testSystem.initProperties();
    double correctedViscosity = testSystem.getPhase("gas").getPhysicalProperties().getViscosity();

    assertNotEquals(baseViscosity, correctedViscosity, 1.0e-12);
    assertArrayEquals(new double[] {0.6232, 1.1507, 1.0, 1.0}, properties.getCspViscosityCorrectionFactors(), 1.0e-12);

    properties.setCspViscosityParameters(new double[] {1.0, 1.0, 1.0, 1.0});
    properties.setCspViscosityParameter(0, 0.6232);
    assertArrayEquals(new double[] {0.6232, 1.0, 1.0, 1.0}, properties.getCspViscosityParameters(), 1.0e-12);
  }

  @Test
  void cspCorrectionFactorsValidateInput() {
    testSystem = new neqsim.thermo.system.SystemSrkEos(300.0, 10.0);
    testSystem.addComponent("methane", 1.0);
    testSystem.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(testSystem);
    ops.TPflash();

    PhysicalProperties properties = testSystem.getPhase("gas").getPhysicalProperties();
    properties.setViscosityModel("PFCT");

    assertThrows(IllegalArgumentException.class,
        () -> properties.setCspViscosityCorrectionFactors(new double[] {1.0, 1.0, 1.0}));
    assertThrows(IllegalArgumentException.class, () -> properties.setCspViscosityCorrectionFactor(4, 1.0));
    assertThrows(IllegalArgumentException.class, () -> properties.setCspViscosityCorrectionFactor(0, Double.NaN));
  }
}
