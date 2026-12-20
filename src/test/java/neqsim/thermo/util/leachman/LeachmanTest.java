package neqsim.thermo.util.leachman;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.netlib.util.StringW;
import org.netlib.util.doubleW;
import org.netlib.util.intW;
import neqsim.thermo.phase.PhaseLeachmanEos;
import neqsim.thermo.phase.PhaseSolidHelmholtzEos;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemLeachmanEos;
import neqsim.thermo.util.solid.ParaHydrogenSolidHelmholtzEquation;

/**
 * @author victorigi99
 */
public class LeachmanTest {
  private static final Logger logger = LogManager.getLogger(LeachmanTest.class);

  private Leachman Leachman;

  @BeforeEach
  public void setUp() {
    Leachman = new Leachman();
  }

  /** Verifies that the solid-enabled Leachman system initializes every configured phase. */
  @Test
  void testSolidEnabledSystemConstruction() {
    SystemInterface system = new neqsim.thermo.system.SystemLeachmanEos(13.8033, 0.07041, true);

    assertEquals(5, system.getNumberOfPhases());
    for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
      assertTrue(system.getPhase(phaseIndex) != null);
    }
    assertEquals(PhaseType.SOLID, system.getPhase(system.getNumberOfPhases() - 1).getType());
  }

  /** Verifies para-hydrogen solid reference calibration at the triple point. */
  @Test
  void testParaHydrogenTriplePointCalibration() {
    SystemInterface system = new SystemLeachmanEos(ParaHydrogenSolidHelmholtzEquation.TRIPLE_POINT_TEMPERATURE,
        ParaHydrogenSolidHelmholtzEquation.TRIPLE_POINT_PRESSURE, "para-hydrogen", true);
    system.init(2);

    int liquidPhaseIndex = 1;
    int solidPhaseIndex = system.getNumberOfPhases() - 1;
    assertEquals("para-hydrogen", system.getPhase(0).getComponent(0).getComponentName());
    assertTrue(system.getPhase(solidPhaseIndex) instanceof PhaseSolidHelmholtzEos);
    assertEquals(76.9773, system.getPhase(liquidPhaseIndex).getDensity(), 1.0e-3);
    assertEquals(system.getPhase(liquidPhaseIndex).getGibbsEnergy(), system.getPhase(solidPhaseIndex).getGibbsEnergy(),
        1.0e-6);
    assertEquals(ParaHydrogenSolidHelmholtzEquation.TRIPLE_POINT_ENTHALPY_OF_FUSION,
        system.getPhase(liquidPhaseIndex).getEnthalpy() - system.getPhase(solidPhaseIndex).getEnthalpy(), 1.0e-6);
  }

  /** Verifies that an explicitly liquid phase selects the stable dense Leachman root. */
  @Test
  void testParaHydrogenTriplePointLiquidRoot() {
    PhaseLeachmanEos liquid = new PhaseLeachmanEos();
    liquid.setTemperature(ParaHydrogenSolidHelmholtzEquation.TRIPLE_POINT_TEMPERATURE);
    liquid.setPressure(ParaHydrogenSolidHelmholtzEquation.TRIPLE_POINT_PRESSURE);
    liquid.addComponent("para-hydrogen", 1.0, 1.0, 0);
    liquid.init(1.0, 1, 2, PhaseType.LIQUID, 1.0);

    NeqSimLeachman liquidProperties = new NeqSimLeachman(liquid, "para");
    double[] properties = liquidProperties.propertiesLeachman();

    assertEquals(38.1854658027, liquidProperties.getMolarDensity(), 1.0e-8);
    assertEquals(76.9773, liquid.getDensity(), 1.0e-3);
    assertEquals(-108.3372921, liquid.getEnthalpy(), 1.0e-5);
    assertTrue(properties[2] > 0.0, "The liquid root must be mechanically stable.");
  }

  @Test
  void testDensityLeachman_normal() {
    Leachman.SetupLeachman("normal");
    int iFlag = 0;
    double T = 300.0;
    double P = 1000.0;
    doubleW D = new doubleW(0.0);
    intW ierr = new intW(0);
    StringW herr = new StringW("");
    Leachman.DensityLeachman(iFlag, T, P, D, ierr, herr);
    assertEquals(0, ierr.val);
    assertTrue(D.val > 0);
    assertEquals(0.39857173642364424, D.val, 1e-5);
  }

  @Test
  void testDensityLeachman_para() {
    Leachman.SetupLeachman("para");
    int iFlag = 0;
    double T = 300.0;
    double P = 1000.0;
    doubleW D = new doubleW(0.0);
    intW ierr = new intW(0);
    StringW herr = new StringW("");
    Leachman.DensityLeachman(iFlag, T, P, D, ierr, herr);
    assertEquals(0, ierr.val);
    assertTrue(D.val > 0);
    assertEquals(0.39857317089888866, D.val, 1e-5);
  }

  @Test
  void testDensityLeachman_ortho() {
    Leachman.SetupLeachman("ortho");
    int iFlag = 0;
    double T = 300.0;
    double P = 1000.0;
    doubleW D = new doubleW(0.0);
    intW ierr = new intW(0);
    StringW herr = new StringW("");
    Leachman.DensityLeachman(iFlag, T, P, D, ierr, herr);
    assertEquals(0, ierr.val);
    assertTrue(D.val > 0);
    assertEquals(0.39858158583647507, D.val, 1e-5);
  }

  @Test
  void testPropertiesLeachman() {
    Leachman.SetupLeachman("normal");

    double T = 300.0;
    int iFlag = 0;
    intW ierr = new intW(0);
    StringW herr = new StringW("");
    doubleW D = new doubleW(30);
    doubleW P = new doubleW(1000.0d);
    doubleW Z = new doubleW(0.0);
    doubleW dPdD = new doubleW(0.0);
    doubleW d2PdD2 = new doubleW(0.0);
    doubleW d2PdTD = new doubleW(0.0);
    doubleW dPdT = new doubleW(0.0);
    doubleW U = new doubleW(0.0);
    doubleW H = new doubleW(0.0);
    doubleW S = new doubleW(0.0);
    doubleW Cv = new doubleW(0.0);
    doubleW Cp = new doubleW(0.0);
    doubleW W = new doubleW(0.0);
    doubleW G = new doubleW(0.0);
    doubleW JT = new doubleW(0.0);
    doubleW Kappa = new doubleW(0.0);
    doubleW A = new doubleW(0.0);

    Leachman.DensityLeachman(iFlag, T, P.val, D, ierr, herr);

    Leachman.propertiesLeachman(T, D.val, P, Z, dPdD, d2PdD2, d2PdTD, dPdT, U, H, S, Cv, Cp, W, G, JT, Kappa, A);
    assertTrue(P.val > 0);
    assertTrue(Z.val > 0);
    assertTrue(U.val != 0);
    assertTrue(H.val != 0);
    assertTrue(S.val != 0);
    assertTrue(Cv.val != 0);
    assertTrue(Cp.val != 0);
    assertTrue(W.val != 0);
    assertTrue(G.val != 0);
    assertTrue(JT.val != 0);
    assertTrue(Kappa.val != 0);
    assertTrue(A.val != 0);
    assertEquals(1.0058554805933522, Z.val, 1e-5);
  }

  @Test
  void testThermoLeachman() {
    SystemInterface Leachmanfluid = new neqsim.thermo.system.SystemLeachmanEos(298.15, 10.0);
    SystemInterface SRKfluid = new neqsim.thermo.system.SystemSrkEos(298.15, 10.0);
    Leachmanfluid.init(0);
    Leachmanfluid.init(1);
    Leachmanfluid.init(2);
    Leachmanfluid.init(3);

    SRKfluid.addComponent("hydrogen", 1.0);
    SRKfluid.init(0);
    SRKfluid.init(1);
    SRKfluid.init(2);
    SRKfluid.init(3);
    // ThermodynamicOperations ops = new ThermodynamicOperations(Leachmanfluid);
    // ops.TPflash();
    // double densitygas = Leachmanfluid.getPhase("gas").getDensity("kg/m3");
    // assertEquals(1.607, densitygas, 1e-3);
    // Leachmanfluid.init(2);

    // Leachmanfluid.setP

    double enthalpgas = Leachmanfluid.getPhase("gas").getEnthalpy("J/mol");
    assertEquals(Leachmanfluid.getPhase("gas").getDensity(), SRKfluid.getPhase("gas").getDensity_Leachman(), 1e-9);
    assertEquals(SRKfluid.getPhase("gas").getProperties_Leachman()[7], enthalpgas, 1e-9);

    Leachmanfluid.setNumberOfPhases(1);
    Leachmanfluid.setMaxNumberOfPhases(1);
    Leachmanfluid.setForcePhaseTypes(true);
    Leachmanfluid.setPhaseType(0, "GAS");
    Leachmanfluid.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");
    Leachmanfluid.getPhase("gas").initPhysicalProperties();
    // Leachmanfluid.getPhase("gas").getPhysicalProperties().setViscosityModel("KTA_mod");
    // Leachmanfluid.getPhase("gas").initPhysicalProperties();

    SRKfluid.setNumberOfPhases(1);
    SRKfluid.setMaxNumberOfPhases(1);
    SRKfluid.setForcePhaseTypes(true);
    SRKfluid.setPhaseType(0, "GAS");
    SRKfluid.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");
    SRKfluid.getPhase("gas").initPhysicalProperties();

    neqsim.process.equipment.stream.Stream gasstream = new neqsim.process.equipment.stream.Stream("gas", Leachmanfluid);
    gasstream.setFlowRate(10000.0, "kg/hr");
    gasstream.run();

    neqsim.process.equipment.stream.Stream gasstream_SKR = new neqsim.process.equipment.stream.Stream("gas", SRKfluid);
    gasstream_SKR.setFlowRate(10000.0, "kg/hr");
    gasstream_SKR.run();

    neqsim.process.equipment.compressor.Compressor compressor = new neqsim.process.equipment.compressor.Compressor(
        "compressor 1", gasstream);
    // compressor.setUseLeachman(true);
    compressor.setOutletPressure(20.0);
    compressor.setPolytropicMethod("schultz");
    compressor.run();

    neqsim.process.equipment.compressor.Compressor compressor_SRK = new neqsim.process.equipment.compressor.Compressor(
        "compressor 2", gasstream_SKR);
    compressor_SRK.setUseLeachman(true);
    compressor_SRK.setOutletPressure(20.0);
    compressor_SRK.run();

    assertEquals(compressor_SRK.getOutletStream().getTemperature("C"), compressor.getOutletStream().getTemperature("C"),
        1e-5);

    neqsim.process.equipment.pipeline.PipeBeggsAndBrills pipeline = new neqsim.process.equipment.pipeline.PipeBeggsAndBrills(
        "pipe 1", compressor.getOutletStream());
    pipeline.setLength(5000.0);
    pipeline.setDiameter(0.2);
    pipeline.setElevation(0);
    pipeline.run();

    assertEquals(pipeline.getOutletPressure(), 6.3214331678194, 3.0);
  }

  @Test
  void testLeachmanCompressor() {
    SystemInterface Leachmanfluid = new neqsim.thermo.system.SystemLeachmanEos(298.15, 10.0);
    Leachmanfluid.init(0);
    Leachmanfluid.init(1);

    Leachmanfluid.setNumberOfPhases(1);
    Leachmanfluid.setMaxNumberOfPhases(1);
    Leachmanfluid.setForcePhaseTypes(true);
    Leachmanfluid.setPhaseType(0, "GAS");
    Leachmanfluid.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");

    SystemInterface SRKfluid = new neqsim.thermo.system.SystemSrkEos(298.15, 10.0);

    SRKfluid.addComponent("hydrogen", 1.0);
    SRKfluid.init(0);
    SRKfluid.init(1);

    SRKfluid.setNumberOfPhases(1);
    SRKfluid.setMaxNumberOfPhases(1);
    SRKfluid.setForcePhaseTypes(true);
    SRKfluid.setPhaseType(0, "GAS");
    SRKfluid.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");

    neqsim.process.equipment.stream.Stream Leachmanstream = new neqsim.process.equipment.stream.Stream("gas",
        Leachmanfluid);
    Leachmanstream.setFlowRate(130.0, "MSm3/day");
    Leachmanstream.run();

    neqsim.process.equipment.stream.Stream SRKstream = new neqsim.process.equipment.stream.Stream("gas", SRKfluid);
    SRKstream.setFlowRate(130.0, "MSm3/day");
    SRKstream.run();

    neqsim.process.equipment.compressor.Compressor Leachmancompressor = new neqsim.process.equipment.compressor.Compressor(
        "compressor 1", Leachmanstream);
    Leachmancompressor.setOutletPressure(20.0, "bara");
    Leachmancompressor.setPolytropicEfficiency(0.75);
    Leachmancompressor.run();

    neqsim.process.equipment.compressor.Compressor SRKcompressor = new neqsim.process.equipment.compressor.Compressor(
        "compressor 2", SRKstream);
    SRKcompressor.setOutletPressure(20.0, "bara");
    SRKcompressor.setPolytropicEfficiency(0.75);
    SRKcompressor.setUseLeachman(true);
    SRKcompressor.run();

    assertEquals(Leachmancompressor.getOutletStream().getTemperature("C"),
        SRKcompressor.getOutletStream().getTemperature("C"), 1e-5);
    assertEquals(Leachmancompressor.getPower("MW"), SRKcompressor.getPower("MW"), 1e-8);
    // Both runs use the default unit isentropic efficiency. Head must match specific work,
    // allowing the same 1e-8 MW residual as the independent power comparison above.
    double massRate = Leachmanstream.getFlowRate("kg/sec");
    double headTolerance = 1e-8 * 1000.0 / massRate;
    double specificWork = Leachmancompressor.getPower("kW") / massRate;
    assertTrue(specificWork > 0.0);
    assertEquals(specificWork, Leachmancompressor.getPolytropicHead(), headTolerance);
    assertEquals(specificWork, SRKcompressor.getPolytropicHead(), headTolerance);
    assertEquals(Leachmancompressor.getPolytropicHead(), SRKcompressor.getPolytropicHead(), headTolerance);
  }

  @Test
  void CompressorSchultz() {
    SystemInterface Leachmanfluid = new neqsim.thermo.system.SystemLeachmanEos(298.15, 90.0);
    Leachmanfluid.init(0);
    Leachmanfluid.init(1);
    Leachmanfluid.init(2);
    Leachmanfluid.init(3);

    Leachmanfluid.setNumberOfPhases(1);
    Leachmanfluid.setMaxNumberOfPhases(1);
    Leachmanfluid.setForcePhaseTypes(true);
    Leachmanfluid.setPhaseType(0, "GAS");
    // Leachmanfluid.getPhase("gas").getPhysicalProperties().setViscosityModel("PFCT");
    Leachmanfluid.getPhase("gas").initPhysicalProperties();

    neqsim.process.equipment.stream.Stream gasstream_Leachman = new neqsim.process.equipment.stream.Stream("gas",
        Leachmanfluid);
    gasstream_Leachman.setFlowRate(60.0, "MSm3/day");
    gasstream_Leachman.run();

    neqsim.process.equipment.compressor.Compressor compressor_Leachman = new neqsim.process.equipment.compressor.Compressor(
        "compressor 1", gasstream_Leachman);
    compressor_Leachman.setOutletPressure(120.0);
    compressor_Leachman.setPolytropicEfficiency(0.77);
    compressor_Leachman.run();

    neqsim.process.equipment.compressor.Compressor compressor_Schultz = new neqsim.process.equipment.compressor.Compressor(
        "compressor 2", gasstream_Leachman);
    compressor_Schultz.setOutletPressure(120.0);
    compressor_Schultz.setPolytropicEfficiency(0.77);
    compressor_Schultz.setUsePolytropicCalc(true);
    compressor_Schultz.setPolytropicMethod("schultz");
    compressor_Schultz.run();

    logger.info("Density before compressor " + Leachmanfluid.getDensity("kg/m3"));
    logger.info("-----------------Normal-----------------");
    logger.info("Temperature out of Compr." + compressor_Leachman.getOutletStream().getTemperature("C"));
    logger.info("Power out of Compr." + compressor_Leachman.getPower("MW"));
    System.out.println("Polytropic Head out of Compr." + compressor_Leachman.getPolytropicHead("kJ/kg"));

    logger.info("-----------------Schultz-----------------");
    logger.info("Temperature out of Compr." + compressor_Schultz.getOutletStream().getTemperature("C"));
    logger.info("Power out of Compr." + compressor_Schultz.getPower("MW"));
    System.out.println("Polytropic Head out of Compr." + compressor_Schultz.getPolytropicHead("kJ/kg"));
  }
}
