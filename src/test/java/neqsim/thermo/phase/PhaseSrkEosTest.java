package neqsim.thermo.phase;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

public class PhaseSrkEosTest {
  private static final Logger logger = LogManager.getLogger(PhaseSrkEosTest.class);

  static PhaseSrkEos p;

  @BeforeEach
  void setUp() {
    p = new PhaseSrkEos();
  }

  /**
   * Check the homogeneous methane/CO2 feed of issue 6015 directly, before a flash can change its composition. At 30
   * bara the two mechanical roots are distinct. Above the bubble pressure both trials reach the same dense root.
   * Heating and compressing gives a gas with a similar molar volume on a supercritical isotherm.
   */
  @Test
  void methaneCarbonDioxideLabelsFollowTheSolvedRoot() {
    SystemSrkEos fluid = new SystemSrkEos(200.56, 30.0);
    fluid.addComponent("methane", 0.695);
    fluid.addComponent("CO2", 0.305);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1, 0);
    PhaseSrkEos phase = (PhaseSrkEos) fluid.getPhase(0);
    double gasVolume = phase.getMolarVolume();
    Assertions.assertEquals(PhaseType.GAS, phase.getType());
    fluid.setPhaseType(0, PhaseType.LIQUID);
    fluid.init(1, 0);
    Assertions.assertTrue(phase.getMolarVolume() < gasVolume);
    Assertions.assertEquals(PhaseType.OIL, phase.getType());

    fluid.setPressure(44.45);
    fluid.init(1, 0);
    double denseVolume = phase.getMolarVolume();
    double logPhi = phase.getComponent(0).getLogFugacityCoefficient();
    Assertions.assertEquals(PhaseType.OIL, phase.getType());
    fluid.setPhaseType(0, PhaseType.GAS);
    fluid.init(3, 0);
    Assertions.assertEquals(denseVolume, phase.getMolarVolume(), 1.0e-9);
    Assertions.assertEquals(logPhi, phase.getComponent(0).getLogFugacityCoefficient(), 1.0e-9);
    Assertions.assertEquals(PhaseType.OIL, phase.getType());

    fluid.setTemperature(250.0);
    fluid.setPressure(300.0);
    fluid.init(1, 0);
    Assertions.assertTrue(phase.getMolarVolume() < denseVolume);
    Assertions.assertEquals(PhaseType.GAS, phase.getType());
  }

  /**
   * Check the single-phase label against a centered difference of the Helmholtz energy. The majority component is
   * deliberately in the third slot. Both states have a single mechanical root with a monotone SRK isotherm.
   *
   * @param temperature temperature in K
   * @param expected diagnostic type from the sign of the reference-volume curvature
   */
  @ParameterizedTest
  @CsvSource({"301.60,OIL", "302.00,GAS"})
  void majorityComponentCurvatureLabelsDenseMixture(double temperature, PhaseType expected) {
    SystemSrkEos fluid = new SystemSrkEos(temperature, 80.96);
    fluid.addComponent("nitrogen", 0.015);
    fluid.addComponent("hydrogen", 0.015);
    fluid.addComponent("CO2", 0.96);
    fluid.addComponent("methane", 0.01);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1);
    PhaseSrkEos phase = (PhaseSrkEos) fluid.getPhase(0);
    double step = 1.0e-4;
    double curvature = (referenceHelmholtz(phase, step) + referenceHelmholtz(phase, -step)
        - 2.0 * referenceHelmholtz(phase, 0.0)) / (step * step);
    Assertions.assertTrue(expected == PhaseType.OIL ? curvature < -1.0e-4 : curvature > 1.0e-4);
    Assertions.assertEquals(expected, phase.getType());
    fluid.initProperties();
    Assertions.assertEquals(expected, fluid.getPhase(0).getType());

    // The dry branch test must not classify a water-bearing mixture from a hydrocarbon trial.
    fluid.addComponent("water", 1.0e-7);
    fluid.setMixingRule("classic");
    fluid.init(0);
    fluid.init(1, 0);
    Assertions.assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
  }

  /**
   * Rebuild the classic SRK Helmholtz energy per RT for a one-mole reference, omitting terms linear in mole amounts.
   * Hold V* = n_CO2 b_CO2 / (cbrt(2) - 1) fixed while varying CO2. This checks the adaptation of the fixed-T,V
   * stability matrix in Heidemann and Khalil (1980), doi:10.1002/aic.690260510, without using mixing derivatives.
   *
   * @param phase initialized mixture at the unperturbed composition
   * @param increment change in CO2 moles
   * @return Helmholtz energy divided by RT, up to affine terms
   */
  private static double referenceHelmholtz(PhaseSrkEos phase, double increment) {
    ComponentEosInterface co2 = (ComponentEosInterface) phase.getComponent(2);
    double volume = co2.getx() * co2.getb() / (Math.cbrt(2.0) - 1.0);
    double covolume = 0.0;
    double attraction = 0.0;
    double ideal = 0.0;
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentEosInterface first = (ComponentEosInterface) phase.getComponent(i);
      double ni = first.getx() + (i == 2 ? increment : 0.0);
      ideal += ni * Math.log(ni);
      covolume += ni * first.getb();
      for (int j = 0; j < phase.getNumberOfComponents(); j++) {
        ComponentEosInterface second = (ComponentEosInterface) phase.getComponent(j);
        double nj = second.getx() + (j == 2 ? increment : 0.0);
        double interaction = phase.getMixingRule().getBinaryInteractionParameter(i, j);
        attraction += ni * nj * Math.sqrt(first.getaT() * second.getaT()) * (1.0 - interaction);
      }
    }
    double rt = ThermodynamicConstantsInterface.R * phase.getTemperature();
    return ideal - (1.0 + increment) * Math.log(volume - covolume)
        - attraction * Math.log1p(covolume / volume) / (covolume * rt);
  }

  /**
   * Verify both root labels and the phase-specific GERG lookup in the pure CO2 pressure sweep.
   *
   * @param temperature temperature in K
   * @param pressure pressure in bara
   * @param expected expected SRK phase type
   * @param srkDensity expected SRK density in kg/m3
   * @param gergDensity expected density on the corresponding GERG branch in kg/m3
   */
  @ParameterizedTest
  @CsvSource({"287.45,55,OIL,742.859,837.080", "287.45,58,OIL,751.707,842.466", "293.15,55,GAS,170.432,172.930",
      "293.15,57.5,GAS,191.566,196.606", "293.15,58,OIL,663.092,775.832", "293.15,59,OIL,668.555,779.260",
      "293.15,60,OIL,673.696,782.509", "293.15,61,OIL,678.559,785.599", "293.15,62.5,OIL,685.409,789.974",
      "293.15,70,OIL,714.005,808.453"})
  void carbonDioxideRootSurvivesInitialization(double temperature, double pressure, PhaseType expected,
      double srkDensity, double gergDensity) {
    SystemSrkEos fluid = new SystemSrkEos(temperature, pressure);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    new ThermodynamicOperations(fluid).TPflash();
    Assertions.assertEquals(1, fluid.getNumberOfPhases());
    Assertions.assertEquals(expected, fluid.getPhase(0).getType());
    double z = fluid.getZ();
    double phi = fluid.getPhase(0).getComponent(0).getFugacityCoefficient();
    fluid.initThermoProperties();
    Assertions.assertEquals(expected, fluid.getPhase(0).getType());
    fluid.initProperties();
    PhaseInterface phase = fluid.getPhase(0);
    Assertions.assertEquals(expected, phase.getType());
    Assertions.assertEquals(z, fluid.getZ(), 1.0e-8);
    Assertions.assertEquals(phi, phase.getComponent(0).getFugacityCoefficient(), 1.0e-8);
    Assertions.assertEquals(pressure, ((PhaseEosInterface) phase).calcPressure(), 1.0e-6);
    Assertions.assertEquals(srkDensity, fluid.getDensity("kg/m3"), 0.02);
    Assertions.assertEquals(gergDensity, phase.getDensity_GERG2008(), 0.02);
  }

  /**
   * Compare against the SRK coexistence curve instead of prescribing a fixed pressure cutoff.
   *
   * @throws Exception if the independent pressure flash fails
   */
  @Test
  void pureCarbonDioxideStraddlesSaturation() throws Exception {
    for (double temperature : new double[] {260.0, 293.15, 304.0}) {
      SystemSrkEos saturation = new SystemSrkEos(temperature, 1.0);
      saturation.addComponent("CO2", 1.0);
      saturation.setMixingRule("classic");
      new ThermodynamicOperations(saturation).bubblePointPressureFlash(false);
      for (double factor : new double[] {0.9999, 1.0001}) {
        SystemSrkEos sample = new SystemSrkEos(temperature, saturation.getPressure() * factor);
        sample.addComponent("CO2", 1.0);
        sample.setMixingRule("classic");
        new ThermodynamicOperations(sample).TPflash();
        sample.initProperties();
        Assertions.assertEquals(1, sample.getNumberOfPhases());
        Assertions.assertEquals(factor < 1.0 ? PhaseType.GAS : PhaseType.OIL, sample.getPhase(0).getType());
      }
    }
  }

  /** Check that a previously dense fluid can return to the vapor branch and leave the subcritical region. */
  @Test
  void carbonDioxideRootFollowsStateChanges() {
    SystemSrkEos fluid = new SystemSrkEos(293.15, 60.0);
    fluid.addComponent("CO2", 1.0);
    fluid.setMixingRule("classic");
    ThermodynamicOperations ops = new ThermodynamicOperations(fluid);
    for (double pressure : new double[] {60.0, 55.0, 70.0, 55.0}) {
      fluid.setPressure(pressure);
      ops.TPflash();
      fluid.initProperties();
      Assertions.assertEquals(pressure == 55.0 ? PhaseType.GAS : PhaseType.OIL, fluid.getPhase(0).getType());
    }
    fluid.setTemperature(310.0);
    fluid.setPressure(95.0);
    ops.TPflash();
    fluid.initProperties();
    Assertions.assertEquals(PhaseType.GAS, fluid.getPhase(0).getType());
  }

  @Test
  void testAddcomponent() {
    Assertions.assertEquals(0, p.getNumberOfComponents());
    Assertions.assertFalse(p.hasComponent("ethane"));

    p.addComponent("ethane", 0, 0, 0);
    Assertions.assertEquals(1, p.getNumberOfComponents());

    Assertions.assertTrue(p.hasComponent("ethane"));

    // Expects True because C2 normalized -> ethane
    Assertions.assertTrue(p.hasComponent("C2"));
    // Expects True because was created as ethane
    Assertions.assertTrue(p.hasComponent("ethane", false));
    // expects False because C2 is not equal to ethane
    Assertions.assertFalse(p.hasComponent("C2", false));

    try {
      p.addComponent("methane", 0, 0, 0);
    } catch (Exception e) {
      // Do nothing.
    }
    Assertions.assertEquals(1, p.getNumberOfComponents());

    p.addComponent("methane", 0, 0, 1);
    Assertions.assertEquals(2, p.getNumberOfComponents());
    String[] d = p.getComponentNames();
    Assertions.assertTrue(d[0].equals("ethane"));
    Assertions.assertTrue(d[1].equals("methane"));
  }

  @Test
  void testClone() {
    PhaseSrkEos p2 = null;

    for (PhaseType pt : PhaseType.values()) {
      // logger.info("Set phase type to " + pt);
      p.setType(pt);
      p2 = p.clone();
      Assertions.assertEquals(p.getType(), p2.getType());
    }

    p.setType(PhaseType.GAS);
    p2.setType(PhaseType.LIQUID);

    Assertions.assertNotEquals(p.getType(), p2.getType());
  }
}
