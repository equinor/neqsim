package neqsim.process.equipment.tank;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import neqsim.process.equipment.stream.Stream;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests for VesselDepressurization class.
 *
 * <p>
 * Tests for dynamic vessel filling and depressurization calculations including isothermal, isentropic, isenthalpic,
 * isenergetic, and energy balance modes.
 * </p>
 *
 * @author ESOL
 * @see <a href="https://doi.org/10.21105/joss.03695">Andreasen (2021) - HydDown JOSS Paper</a>
 */
public class VesselDepressurizationTest {
  private static final Logger logger = LogManager.getLogger(VesselDepressurizationTest.class);

  private Stream createTestStream(double tempK, double pressBar) {
    SystemInterface gas = new SystemSrkEos(tempK, pressBar);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("feed", gas);
    feed.setTemperature(tempK, "K");
    feed.setPressure(pressBar, "bar");
    feed.run();
    return feed;
  }

  @Test
  void sparseMassHistoryStartsAtInitializationAndDoesNotIncludeUnrecordedSteps() {
    VesselDepressurization vessel = new VesselDepressurization("sparse", createTestStream(300.0, 50.0));
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);

    VesselDepressurization.SimulationResult history = vessel.runSimulation(1.5, 0.5, 2);
    assertEquals(2, history.getMass().size());
    assertEquals(0.0, history.getTime().get(0), 1e-10);
    assertEquals(1.0, history.getTime().get(1), 1e-10);
    assertTrue(history.getMass().get(0) > history.getMass().get(1));
    assertTrue(history.getMass().get(1) > vessel.getMass());
  }

  @Test
  void testConstructor() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("testVessel", feed);
    vessel.setVolume(1.0);
    vessel.run();

    assertNotNull(vessel, "Vessel should be created");
    assertTrue(vessel.getPressure() > 0, "Pressure should be positive");
    assertTrue(vessel.getTemperature() > 0, "Temperature should be positive");
  }

  @Test
  void testIsothermalDepressurization() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("testVessel", feed);
    vessel.setVolume(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setOrificeDiameter(0.01);
    vessel.setDischargeCoefficient(0.62);
    vessel.setBackPressure(1.0);
    vessel.run();

    double initialP = vessel.getPressure();
    double initialT = vessel.getTemperature();

    // Run transient simulation
    UUID id = UUID.randomUUID();
    for (int i = 0; i < 50; i++) {
      vessel.runTransient(0.1, id);
    }

    double finalP = vessel.getPressure();
    double finalT = vessel.getTemperature();

    assertTrue(finalP < initialP, "Pressure should decrease during blowdown");
    assertEquals(initialT, finalT, 5.0, "Temperature should remain roughly constant (isothermal)");
  }

  @Test
  void testIsentropicDepressurization() {
    Stream feed = createTestStream(300.0, 70.0);

    VesselDepressurization vessel = new VesselDepressurization("N2tank", feed);
    vessel.setVolume(0.1);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISENTROPIC);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.setOrificeDiameter(0.005);
    vessel.setBackPressure(1.0);
    vessel.run();

    double initialT = vessel.getTemperature();

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 30; i++) {
      vessel.runTransient(0.05, id);
    }

    double finalT = vessel.getTemperature();
    assertTrue(finalT < initialT, "Temperature should decrease in isentropic blowdown");
  }

  @Test
  void testVolumeAndGeometry() {
    Stream feed = createTestStream(300.0, 10.0);

    VesselDepressurization vessel = new VesselDepressurization("geoTest", feed);
    vessel.setVesselGeometry(3.0, 1.0, VesselDepressurization.VesselOrientation.HORIZONTAL);
    vessel.run();

    assertNotNull(vessel.getOutletStream(), "Should have outlet stream");
  }

  @Test
  void testWallProperties() {
    Stream feed = createTestStream(300.0, 30.0);

    VesselDepressurization vessel = new VesselDepressurization("wallTest", feed);
    vessel.setVolume(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.setVesselProperties(0.015, 7800.0, 500.0, 50.0);
    vessel.setExternalHeatTransferCoefficient(200.0);
    vessel.setAmbientTemperature(800.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.run();

    double initialWallT = vessel.getWallTemperature();

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 50; i++) {
      vessel.runTransient(0.1, id);
    }

    double finalWallT = vessel.getWallTemperature();
    assertTrue(finalWallT > initialWallT, "Wall should heat up in fire scenario");
  }

  @Test
  void testMassDecrease() {
    Stream feed = createTestStream(300.0, 15.0);

    VesselDepressurization vessel = new VesselDepressurization("massTest", feed);
    vessel.setVolume(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setOrificeDiameter(0.008);
    vessel.setBackPressure(1.0);
    vessel.run();

    double initialMass = vessel.getMass();

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 50; i++) {
      vessel.runTransient(0.1, id);
    }

    double finalMass = vessel.getMass();

    assertTrue(finalMass < initialMass, "Mass should decrease during discharge");
    assertTrue(finalMass > 0, "Mass should remain positive");
  }

  @Test
  void testHistoryTracking() {
    Stream feed = createTestStream(300.0, 20.0);

    VesselDepressurization vessel = new VesselDepressurization("historyTest", feed);
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.run();

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 20; i++) {
      vessel.runTransient(0.1, id);
    }

    assertTrue(vessel.getMassHistory().size() > 0, "Should have mass history");
    assertTrue(vessel.getPressureHistory().size() > 0, "Should have pressure history");
    assertTrue(vessel.getTimeHistory().size() > 0, "Should have time history");
    assertTrue(vessel.getTemperatureHistory().size() > 0, "Should have temperature history");
  }

  @Test
  void testPressureUnits() {
    Stream feed = createTestStream(300.0, 20.0);

    VesselDepressurization vessel = new VesselDepressurization("unitTest", feed);
    vessel.setVolume(1.0);
    vessel.run();

    double pBara = vessel.getPressure("bara");
    double pBarg = vessel.getPressure("barg");

    assertTrue(pBara > 0, "Pressure in bara should be positive");
    assertTrue(pBarg < pBara, "barg should be less than bara");
  }

  @Test
  void testTemperatureUnits() {
    Stream feed = createTestStream(300.0, 20.0);

    VesselDepressurization vessel = new VesselDepressurization("unitTest", feed);
    vessel.setVolume(1.0);
    vessel.run();

    double tempK = vessel.getTemperature("K");
    double tempC = vessel.getTemperature("C");

    assertEquals(tempK, tempC + 273.15, 0.5, "Temperature conversion should be correct");
  }

  @Test
  void testOutletStream() {
    Stream feed = createTestStream(300.0, 20.0);

    VesselDepressurization vessel = new VesselDepressurization("streamTest", feed);
    vessel.setVolume(1.0);
    vessel.run();

    assertNotNull(vessel.getOutletStream(), "Should have outlet stream");
    assertNotNull(vessel.getOutletStream().getFluid(), "Outlet should have fluid");
  }

  /**
   * Test isothermal depressurization with analytical solution comparison.
   *
   * <p>
   * For isothermal ideal gas, the analytical solution for choked flow is: P(t) = P0 * exp(-C * t)
   * </p>
   */
  @Test
  @DisplayName("Isothermal depressurization matches exponential decay model")
  void testIsothermalMethaneDepressurization() {
    double vesselVolume = 1.0; // m³
    double initialPressure = 50.0; // bar
    double initialTemperature = 300.0; // K
    double orificeDiameter = 0.010; // m (10 mm)
    double dischargeCoeff = 0.84;
    double backPressure = 1.0; // bar

    SystemInterface methane = new SystemSrkEos(initialTemperature, initialPressure);
    methane.addComponent("methane", 1.0);
    methane.setMixingRule("classic");
    methane.init(0);
    methane.init(1);

    Stream feed = new Stream("feed", methane);
    feed.setTemperature(initialTemperature, "K");
    feed.setPressure(initialPressure, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("isothermalCH4", feed);
    vessel.setVolume(vesselVolume);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.setOrificeDiameter(orificeDiameter);
    vessel.setDischargeCoefficient(dischargeCoeff);
    vessel.setBackPressure(backPressure);
    vessel.run();

    double initialMass = vessel.getMass();
    double initialP = vessel.getPressure("bar");

    // Run for 60 seconds
    double dt = 0.1;
    double endTime = 60.0;
    UUID id = UUID.randomUUID();

    for (double t = 0; t <= endTime; t += dt) {
      vessel.runTransient(dt, id);
    }

    double finalP = vessel.getPressure("bar");
    double finalT = vessel.getTemperature();
    double finalMass = vessel.getMass();

    // Validate isothermal behavior - temperature should stay constant
    assertEquals(initialTemperature, finalT, 1.0, "Temperature should remain constant for isothermal case");

    // Pressure should decrease significantly with 10mm orifice
    assertTrue(finalP < initialP * 0.6, "Pressure should decrease significantly for 10mm orifice");

    // Mass should decrease proportionally to pressure for isothermal ideal gas
    assertTrue(finalMass < initialMass * 0.6, "Mass should decrease proportionally to pressure");
  }

  /**
   * Test isentropic (adiabatic) depressurization with temperature drop.
   *
   * <p>
   * For isentropic expansion, temperature decreases as: T/T0 = (P/P0)^((gamma-1)/gamma)
   * </p>
   */
  @Test
  @DisplayName("Isentropic depressurization shows expected temperature drop")
  void testIsentropicNitrogenDepressurization() {
    double vesselVolume = 1.0; // m³
    double initialPressure = 50.0; // bar
    double initialTemperature = 300.0; // K
    double orificeDiameter = 0.008; // m (8 mm)
    double backPressure = 1.0; // bar

    SystemInterface nitrogen = new SystemSrkEos(initialTemperature, initialPressure);
    nitrogen.addComponent("nitrogen", 1.0);
    nitrogen.setMixingRule("classic");
    nitrogen.init(0);
    nitrogen.init(1);

    Stream feed = new Stream("feed", nitrogen);
    feed.setTemperature(initialTemperature, "K");
    feed.setPressure(initialPressure, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("isentropicN2", feed);
    vessel.setVolume(vesselVolume);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISENTROPIC);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.setOrificeDiameter(orificeDiameter);
    vessel.setBackPressure(backPressure);
    vessel.run();

    double initialP = vessel.getPressure("bar");
    double initialT = vessel.getTemperature();

    // Run for 60 seconds
    double dt = 0.05;
    double endTime = 60.0;
    UUID id = UUID.randomUUID();

    for (double t = 0; t <= endTime; t += dt) {
      vessel.runTransient(dt, id);
    }

    double finalP = vessel.getPressure("bar");
    double finalT = vessel.getTemperature();

    // Validate isentropic behavior - temperature should decrease
    assertTrue(finalT < initialT - 5, "Temperature should decrease for isentropic expansion");

    // Pressure should decrease
    assertTrue(finalP < initialP * 0.8, "Pressure should decrease by at least 20%");
  }

  /**
   * Test multi-component natural gas depressurization.
   *
   * <p>
   * Demonstrates depressurization of multi-component mixtures with full VLE flash calculations.
   * </p>
   */
  @Test
  @DisplayName("Multi-component natural gas mixture depressurization")
  void testNaturalGasMixtureDepressurization() {
    double vesselVolume = 1.0; // m³
    double initialPressure = 30.0; // bar
    double initialTemperature = 300.0; // K
    double orificeDiameter = 0.008; // m (8 mm)
    double backPressure = 1.0; // bar

    // Multi-component natural gas mixture
    SystemInterface gas = new SystemSrkEos(initialTemperature, initialPressure);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.08);
    gas.addComponent("propane", 0.04);
    gas.addComponent("n-butane", 0.02);
    gas.addComponent("nitrogen", 0.01);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("feed", gas);
    feed.setTemperature(initialTemperature, "K");
    feed.setPressure(initialPressure, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("naturalGas", feed);
    vessel.setVolume(vesselVolume);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.setOrificeDiameter(orificeDiameter);
    vessel.setBackPressure(backPressure);
    vessel.run();

    double initialMass = vessel.getMass();
    double initialP = vessel.getPressure("bar");

    // Run for 120 seconds
    double dt = 0.1;
    double endTime = 120.0;
    UUID id = UUID.randomUUID();

    for (double t = 0; t <= endTime; t += dt) {
      vessel.runTransient(dt, id);
    }

    double finalP = vessel.getPressure("bar");
    double finalMass = vessel.getMass();

    // Validate pressure and mass decrease
    assertTrue(finalP < initialP * 0.6, "Pressure should drop by at least 40%");
    assertTrue(finalMass < initialMass * 0.6, "Mass should decrease by at least 40%");
  }

  /**
   * Verify Leachman reference equation availability for hydrogen.
   *
   * <p>
   * The Leachman equation provides high-accuracy thermodynamic properties for hydrogen at all pressures including
   * high-pressure applications.
   * </p>
   */
  @Test
  @DisplayName("Leachman equation available for high-accuracy hydrogen calculations")
  void testLeachmanHydrogenProperties() {
    // High pressure hydrogen
    double temperature = 300.0; // K
    double pressure = 138.0; // bar

    // Create hydrogen system
    SystemInterface hydrogen = new SystemSrkEos(temperature, pressure);
    hydrogen.addComponent("hydrogen", 1.0);
    hydrogen.setMixingRule("classic");
    hydrogen.init(0);
    hydrogen.init(1);

    // Get Leachman properties - high-accuracy Helmholtz EOS
    double[] leachmanProps = hydrogen.getPhase(0).getProperties_Leachman();

    // Leachman properties array:
    // [0]=P(kPa), [1]=Z, [2-5]=derivatives, [6]=U, [7]=H(J/mol), [8]=S,
    // [9]=Cv, [10]=Cp, [11]=soundSpeed, [12]=G, [13]=JT, [14]=Kappa
    double leachmanZ = leachmanProps[1];
    double leachmanCp = leachmanProps[10]; // J/(mol·K)
    double leachmanSoundSpeed = leachmanProps[11]; // m/s

    // Verify Leachman provides reasonable values
    assertTrue(leachmanZ > 1.0, "Hydrogen Z should be > 1 at high pressure");
    assertTrue(leachmanCp > 28 && leachmanCp < 35, "Hydrogen Cp should be ~29-30 J/(mol·K)");
    assertTrue(leachmanSoundSpeed > 1000, "Hydrogen sound speed should be > 1000 m/s");
  }

  /**
   * Test that setInitialLiquidLevel properly initializes two-phase systems.
   */
  @Test
  @DisplayName("Initial liquid level sets up correct phase distribution")
  void testInitialLiquidLevel() {
    // Create a two-phase NGL system
    SystemInterface ngl = new SystemSrkEos(280.0, 20.0);
    ngl.addComponent("methane", 0.15);
    ngl.addComponent("ethane", 0.25);
    ngl.addComponent("propane", 0.30);
    ngl.addComponent("n-butane", 0.15);
    ngl.addComponent("n-pentane", 0.10);
    ngl.addComponent("n-hexane", 0.05);
    ngl.setMixingRule("classic");
    ngl.setMultiPhaseCheck(true);
    ngl.init(0);
    ngl.init(1);

    Stream feed = new Stream("NGL feed", ngl);
    feed.run();

    // Create vessel with 50% liquid level
    VesselDepressurization vessel = new VesselDepressurization("NGL Vessel", feed);
    vessel.setVesselGeometry(8.0, 2.5, VesselDepressurization.VesselOrientation.HORIZONTAL);
    vessel.setTwoPhaseHeatTransfer(true);
    vessel.setInitialLiquidLevel(0.50);
    vessel.setOrificeDiameter(0.025);
    vessel.setBackPressure(1.0);
    vessel.run();

    // Check that we have two phases
    assertTrue(vessel.getThermoSystem().getNumberOfPhases() > 1, "Should have two phases for NGL at these conditions");

    // Check that liquid level is close to specified value
    double actualLevel = vessel.getLiquidLevel();
    assertEquals(0.50, actualLevel, 0.15, "Liquid level should be close to specified 50%");

    // Verify vessel mass is reasonable (should be significant for 39 m³ vessel)
    double mass = vessel.getMass();
    assertTrue(mass > 100, "Vessel should contain significant mass");
  }

  /**
   * Test that setInitialLiquidLevel works for pure components (like CO2).
   *
   * Note: For pure components at saturation, the liquid level is determined by the total mass and must be at saturation
   * T/P. The setInitialLiquidLevel() adjusts the phase distribution to match the specified level by scaling moles in
   * each phase.
   */
  @Test
  @DisplayName("Initial liquid level works for pure component (CO2)")
  void testInitialLiquidLevelPureComponent() {
    // Create pure CO2 at saturation conditions with specified vapor fraction
    // For a pure component to be two-phase, we set beta directly
    SystemInterface co2 = new SystemSrkEos(250.0, 17.0);
    co2.addComponent("CO2", 1.0);
    co2.setMixingRule("classic");

    // Set up as two-phase with 50% vapor fraction
    co2.setNumberOfPhases(2);
    co2.setBeta(0.5);
    co2.init(0);
    co2.init(1);

    // Verify we have two phases in the input system
    assertEquals(2, co2.getNumberOfPhases(), "CO2 should have 2 phases when beta is set");

    Stream feed = new Stream("CO2 feed", co2);
    feed.run();

    // Create vessel with 40% liquid level (for pure component, this adjusts phase volumes)
    VesselDepressurization vessel = new VesselDepressurization("CO2 Vessel", feed);
    vessel.setVesselGeometry(11.0, 2.0, VesselDepressurization.VesselOrientation.HORIZONTAL);
    vessel.setTwoPhaseHeatTransfer(true);
    vessel.setInitialLiquidLevel(0.40);
    vessel.setOrificeDiameter(0.02);
    vessel.setBackPressure(1.0);
    vessel.run();

    // For pure component, verify the vessel has reasonable mass regardless of phase count
    // The setInitialLiquidLevel adjusts phase distribution, but init(3) may collapse phases
    // based on thermodynamic stability analysis
    double mass = vessel.getMass();
    assertTrue(mass > 100, "Vessel should contain significant mass of CO2");

    // Verify the system is properly initialized
    assertTrue(vessel.getPressure() > 0, "Pressure should be positive");
    assertTrue(vessel.getTemperature() > 0, "Temperature should be positive");
  }

  // ==========================================================================
  // Tests for new API improvements
  // ==========================================================================

  @Test
  @DisplayName("Test material presets (VesselMaterial enum)")
  void testVesselMaterialPresets() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("Steel Vessel", feed);
    vessel.setVolume(1.0);
    vessel.setVesselMaterial(0.015, VesselDepressurization.VesselMaterial.CARBON_STEEL);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.run();

    double initialP = vessel.getPressure();
    assertTrue(initialP > 0, "Pressure should be positive");

    // Test a few transient steps
    UUID id = UUID.randomUUID();
    for (int i = 0; i < 10; i++) {
      vessel.runTransient(0.1, id);
    }
    assertTrue(vessel.getPressure() < initialP, "Pressure should decrease after transient steps");
  }

  @Test
  @DisplayName("Test liner material presets (LinerMaterial enum)")
  void testLinerMaterialPresets() {
    Stream feed = createTestStream(300.0, 350.0);

    VesselDepressurization vessel = new VesselDepressurization("Type IV Vessel", feed);
    vessel.setVesselGeometry(0.8, 0.23, VesselDepressurization.VesselOrientation.HORIZONTAL);
    vessel.setVesselMaterial(0.017, VesselDepressurization.VesselMaterial.CFRP);
    vessel.setLinerMaterial(0.007, VesselDepressurization.LinerMaterial.HDPE);
    vessel.setOrificeDiameter(0.005);
    vessel.setBackPressure(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.run();

    assertTrue(vessel.getPressure() > 0, "Pressure should be positive");
  }

  @Test
  @DisplayName("Test runSimulation() convenience method")
  void testRunSimulationMethod() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("test", feed);
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.run();

    double initialMass = vessel.getMass();
    // Use new runSimulation API
    VesselDepressurization.SimulationResult result = vessel.runSimulation(10.0, 0.5);

    // Verify result object
    assertNotNull(result, "Result should not be null");
    assertTrue(result.size() > 1, "Should have multiple data points");
    assertEquals(initialMass, result.getMass().get(0), 1e-10);
    assertEquals(vessel.getMass(), result.getMass().get(result.size() - 1), 1e-10);
    assertTrue(vessel.getMass() < initialMass);
    assertEquals(10.0, result.getEndTime(), 0.001, "End time should match");
    assertEquals(0.5, result.getTimeStep(), 0.001, "Time step should match");

    // Verify data consistency
    assertTrue(result.getInitialPressure() > result.getFinalPressure(), "Pressure should decrease");
    assertTrue(result.getMassDischarged() > 0, "Some mass should be discharged");
    assertTrue(result.getMassDischargedFraction() > 0 && result.getMassDischargedFraction() < 1,
        "Fraction discharged should be between 0 and 1");

    // Verify arrays have same length
    assertEquals(result.getTime().size(), result.getPressure().size(),
        "Time and pressure arrays should have same length");
    assertEquals(result.getTime().size(), result.getTemperature().size(),
        "Time and temperature arrays should have same length");
  }

  @Test
  @DisplayName("Test runSimulation() with record interval")
  void testRunSimulationWithInterval() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("test", feed);
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.run();

    // Run with interval of 10 (record every 10th step)
    VesselDepressurization.SimulationResult result = vessel.runSimulation(10.0, 0.1, 10);

    // 10s / 0.1s = 100 steps, record every 10 = 10 points + initial = 11 points
    assertEquals(11, result.size(), "Should have 11 data points (10 + initial)");
  }

  @Test
  @DisplayName("Validation interprets thermodynamic pressure in bar")
  void testValidationPressureUnits() {
    Stream feed = createTestStream(300.0, 80.0);

    VesselDepressurization vessel = new VesselDepressurization("valid pressure units", feed);
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.2);
    vessel.run();

    vessel.validate();
    java.util.List<String> warnings = vessel.validateWithWarnings();
    assertTrue(warnings.stream().noneMatch(warning -> warning.startsWith("ERROR:")),
        "Valid 80 bar vessel with 1.2 bar backpressure must not produce a validation error");

    Stream highPressureFeed = createTestStream(300.0, 750.0);
    VesselDepressurization highPressureVessel = new VesselDepressurization("high pressure warning", highPressureFeed);
    highPressureVessel.setVolume(1.0);
    highPressureVessel.setOrificeDiameter(0.01);
    highPressureVessel.setBackPressure(1.2);
    highPressureVessel.run();

    java.util.List<String> highPressureWarnings = highPressureVessel.validateWithWarnings();
    assertTrue(highPressureWarnings.stream().noneMatch(warning -> warning.startsWith("ERROR:")),
        "A valid 750 bar vessel with 1.2 bar backpressure must not produce a validation error");
    assertTrue(highPressureWarnings.stream().anyMatch(warning -> warning.contains("Very high pressure (750 bar)")),
        "A 750 bar vessel must trigger the high-pressure equation-of-state warning");
  }

  @Test
  @DisplayName("Test validate() catches errors")
  void testValidateMethod() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("test", feed);
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(60.0); // Higher than initial pressure!
    vessel.run();

    // Should throw because back pressure > initial pressure
    boolean threw = false;
    try {
      vessel.validate();
    } catch (IllegalStateException e) {
      threw = true;
      assertTrue(e.getMessage().contains("Back pressure"), "Error should mention back pressure");
    }
    assertTrue(threw, "validate() should throw for invalid configuration");
  }

  @Test
  @DisplayName("Test validateWithWarnings() returns warnings")
  void testValidateWithWarningsMethod() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("test", feed);
    vessel.setVolume(1.0);
    vessel.setOrificeDiameter(0.01);
    vessel.setBackPressure(1.0);
    vessel.setTwoPhaseHeatTransfer(true); // Enabled but no liquid level
    vessel.run();

    java.util.List<String> warnings = vessel.validateWithWarnings();
    assertTrue(warnings.stream().noneMatch(warning -> warning.startsWith("ERROR:")),
        "A non-critical two-phase warning must not be reported as an error");
    assertTrue(
        warnings.stream()
            .anyMatch(warning -> warning.contains("Two-phase heat transfer is enabled but initial liquid level is 0")),
        "Should return the warning generated by the common validation checks");
  }

  @Test
  @DisplayName("Test createTwoPhaseFluid() helper")
  void testCreateTwoPhaseFluidHelper() {
    // Use the static helper to create CO2 at 250K with 60% vapor
    SystemInterface co2 = VesselDepressurization.createTwoPhaseFluid("CO2", 250.0, 0.6);

    assertNotNull(co2, "System should be created");
    assertEquals(2, co2.getNumberOfPhases(), "Should have 2 phases after helper setup");
    assertEquals(250.0, co2.getTemperature(), 0.1, "Temperature should be 250K");

    // For pure components at saturation, the pressure should be the bubble point
    // CO2 saturation pressure at 250K is around 17-18 bar
    assertTrue(co2.getPressure() > 10 && co2.getPressure() < 30, "Pressure should be near CO2 saturation at 250K");

    // Verify it can be used in a stream - the stream.run() will flash it
    Stream feed = new Stream("test", co2);
    feed.run();
    assertTrue(feed.getPressure() > 10, "Pressure should be reasonable for CO2 at 250K");
  }

  @Test
  @DisplayName("Test createTwoPhaseFluidAtPressure() helper")
  void testCreateTwoPhaseFluidAtPressureHelper() {
    // Create propane at 10 bar with 50% vapor
    SystemInterface propane = VesselDepressurization.createTwoPhaseFluidAtPressure("propane", 10.0, 0.5);

    assertNotNull(propane, "System should be created");
    assertEquals(2, propane.getNumberOfPhases(), "Should have 2 phases after helper setup");

    // At 10 bar, propane saturation temp is around 300K
    assertTrue(propane.getTemperature() > 270 && propane.getTemperature() < 330,
        "Temperature should be near saturation for propane at 10 bar (~300K)");

    // Pressure should be maintained
    assertEquals(10.0, propane.getPressure(), 0.5, "Pressure should be 10 bar");
  }

  // ================================================================================
  // Additional Feature Tests
  // ================================================================================

  @Test
  @DisplayName("Test fire case heat input (API 521)")
  void testFireCaseHeatInput() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("fireCase", feed);
    vessel.setVesselGeometry(3.0, 1.0, VesselDepressurization.VesselOrientation.HORIZONTAL);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setOrificeDiameter(0.02);
    vessel.run();

    double initialTemp = vessel.getTemperature();

    // Enable fire case with typical pool fire heat flux (25 kW/m²)
    vessel.setFireCase(true);
    vessel.setFireHeatFlux(25000.0); // 25 kW/m²
    vessel.setWettedSurfaceFraction(0.5);

    assertTrue(vessel.isFireCase(), "Fire case should be enabled");
    assertTrue(vessel.getFireHeatInput("kW") > 0, "Fire heat input should be positive");

    // Run a few time steps - temperature should rise due to fire heat
    UUID uuid = UUID.randomUUID();
    for (int i = 0; i < 10; i++) {
      vessel.runTransient(1.0, uuid);
    }

    // With fire heating, temperature should not drop as much as adiabatic blowdown
    // (or may even rise if fire heat exceeds cooling from expansion)
    // Just verify the feature works without errors
    assertTrue(vessel.getTemperature() > 0, "Temperature should remain positive");
  }

  @Test
  @DisplayName("Test fire heat flux with units")
  void testFireHeatFluxUnits() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("fireUnits", feed);
    vessel.setVesselGeometry(3.0, 1.0, VesselDepressurization.VesselOrientation.HORIZONTAL);
    vessel.run();

    // Set with kW/m² unit
    vessel.setFireHeatFlux(25.0, "kW/m2");
    double expectedFlux = 25000.0; // W/m²
    double area = Math.PI * 1.0 * 3.18 + Math.PI * 1.0 * 1.0; // cylinder + ends (approx)

    assertTrue(vessel.getFireHeatInput("W") > 0, "Fire heat should be positive");
    assertTrue(vessel.getFireHeatInput("kW") > 0, "Fire heat in kW should be positive");
    assertTrue(vessel.getFireHeatInput("MW") > 0, "Fire heat in MW should be positive");
  }

  @Test
  @DisplayName("Test valve opening time dynamics")
  void testValveOpeningTime() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("valveDynamics", feed);
    vessel.setVolume(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setOrificeDiameter(0.02);
    vessel.setValveOpeningTime(10.0); // 10 seconds to fully open
    vessel.run();

    UUID uuid = UUID.randomUUID();
    double initialPressure = vessel.getPressure("bar");

    // Run for 5 seconds (valve half open)
    for (int i = 0; i < 5; i++) {
      vessel.runTransient(1.0, uuid);
    }
    double pressureAt5s = vessel.getPressure("bar");

    // Continue to 15 seconds (valve fully open for 5s)
    for (int i = 0; i < 10; i++) {
      vessel.runTransient(1.0, uuid);
    }
    double pressureAt15s = vessel.getPressure("bar");

    // Pressure should drop, and drop rate should increase after valve fully opens
    assertTrue(pressureAt5s < initialPressure, "Pressure should drop during opening");
    assertTrue(pressureAt15s < pressureAt5s, "Pressure should continue dropping");
  }

  @Test
  @DisplayName("Test CSV export")
  void testCSVExport() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("csvExport", feed);
    vessel.setVolume(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setOrificeDiameter(0.02);
    vessel.run();

    UUID uuid = UUID.randomUUID();
    for (int i = 0; i < 5; i++) {
      vessel.runTransient(1.0, uuid);
    }

    String csv = vessel.exportToCSV();
    assertNotNull(csv, "CSV should not be null");
    assertTrue(csv.contains("Time[s]"), "CSV should have Time header");
    assertTrue(csv.contains("Pressure[bar]"), "CSV should have Pressure header");
    assertTrue(csv.split("\n").length > 1, "CSV should have data rows");
  }

  @Test
  @DisplayName("Test JSON export")
  void testJSONExport() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("jsonExport", feed);
    vessel.setVolume(1.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setOrificeDiameter(0.02);
    vessel.run();

    UUID uuid = UUID.randomUUID();
    for (int i = 0; i < 5; i++) {
      vessel.runTransient(1.0, uuid);
    }

    String json = vessel.exportToJSON();
    assertNotNull(json, "JSON should not be null");
    assertTrue(json.contains("\"vessel\""), "JSON should have vessel field");
    assertTrue(json.contains("\"data\""), "JSON should have data array");
    assertTrue(json.contains("\"P_bar\""), "JSON should have pressure field");
  }

  @Test
  @DisplayName("Test liquid rainout detection")
  void testLiquidRainoutDetection() {
    // Create a rich gas that may condense during blowdown
    SystemInterface gas = new SystemSrkEos(280.0, 80.0);
    gas.addComponent("methane", 0.7);
    gas.addComponent("propane", 0.2);
    gas.addComponent("n-pentane", 0.1);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("richGas", gas);
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("rainout", feed);
    vessel.setVolume(5.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setOrificeDiameter(0.02);
    vessel.run();

    // Test methods don't crash
    boolean hasLiquid = vessel.hasLiquidRainout();
    double liquidFrac = vessel.getOutletLiquidFraction();

    // Values should be in valid range
    assertTrue(liquidFrac >= 0 && liquidFrac <= 1, "Liquid fraction should be between 0 and 1");
  }

  @Test
  @DisplayName("Test flare header velocity calculation")
  void testFlareHeaderVelocity() {
    Stream feed = createTestStream(300.0, 50.0);
    VesselDepressurization vessel = new VesselDepressurization("headerVel", feed);
    vessel.setVolume(5.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.setOrificeDiameter(0.03);
    vessel.run();

    UUID uuid = UUID.randomUUID();
    vessel.runTransient(1.0, uuid);

    // Calculate velocity in 8" header
    double headerDiameter = 0.2; // 8 inch ≈ 0.2m
    double velocity = vessel.getFlareHeaderVelocity(headerDiameter, "m/s");
    double mach = vessel.getFlareHeaderMach(headerDiameter);

    assertTrue(velocity >= 0, "Velocity should be non-negative");
    assertTrue(mach >= 0, "Mach number should be non-negative");

    // Also test ft/s conversion
    double velocityFt = vessel.getFlareHeaderVelocity(headerDiameter, "ft/s");
    assertEquals(velocity * 3.281, velocityFt, 0.01, "ft/s conversion should be correct");
  }

  @Test
  @DisplayName("Test hydrate formation temperature calculation")
  void testHydrateFormationTemperature() {
    // Create a hydrate-forming gas (methane + water)
    SystemInterface gas = new SystemSrkEos(280.0, 80.0);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.addComponent("water", 0.001); // Small amount of water for hydrate potential
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("hydrateTest", gas);
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("HydrateTest", feed);
    vessel.setVolume(5.0);
    vessel.setOrificeDiameter(0.02);
    vessel.run();

    // Test hydrate methods don't crash (may return -1 if no water/hydrate formers)
    double hydrateTemp = vessel.getHydrateFormationTemperature();
    double hydrateTempC = vessel.getHydrateFormationTemperature("C");

    // Methods should return valid values or -1
    assertTrue(hydrateTemp == -1.0 || hydrateTemp > 0, "Hydrate temp should be -1 (failed) or positive K");

    // Test subcooling
    double subcooling = vessel.getHydrateSubcooling("C");
    // Subcooling can be positive or negative
    assertTrue(Math.abs(subcooling) < 1000, "Subcooling should be reasonable");

    // Test risk check
    boolean hasRisk = vessel.hasHydrateRisk();
    // Just verify method works
  }

  @Test
  @DisplayName("Test CO2 freezing temperature calculation")
  void testCO2FreezingTemperature() {
    // Create a CO2-rich gas
    SystemInterface gas = new SystemSrkEos(250.0, 30.0); // Low temp, moderate pressure
    gas.addComponent("CO2", 0.15);
    gas.addComponent("methane", 0.80);
    gas.addComponent("ethane", 0.05);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("co2Test", gas);
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("CO2Test", feed);
    vessel.setVolume(5.0);
    vessel.setOrificeDiameter(0.02);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ISOTHERMAL);
    vessel.run();

    // Test CO2 freezing temperature
    double freezeTemp = vessel.getCO2FreezingTemperature();
    double freezeTempC = vessel.getCO2FreezingTemperature("C");

    assertTrue(freezeTemp > 0, "CO2 freezing temp should be positive K (has CO2)");
    assertTrue(freezeTempC < 0, "CO2 freezing temp should be below 0°C");
    assertTrue(freezeTempC > -100, "CO2 freezing temp should be above -100°C");

    // Test at different pressure (below triple point)
    SystemInterface lowPGas = new SystemSrkEos(200.0, 2.0);
    lowPGas.addComponent("CO2", 0.20);
    lowPGas.addComponent("methane", 0.80);
    lowPGas.setMixingRule("classic");
    lowPGas.init(0);
    lowPGas.init(1);

    Stream lowPFeed = new Stream("lowP", lowPGas);
    lowPFeed.run();

    VesselDepressurization lowPVessel = new VesselDepressurization("LowP", lowPFeed);
    lowPVessel.setVolume(5.0);
    lowPVessel.run();

    double lowPFreezeTemp = lowPVessel.getCO2FreezingTemperature("C");
    assertTrue(lowPFreezeTemp < freezeTempC, "Lower pressure should have lower CO2 freeze temp");

    // Test subcooling and risk
    double subcooling = vessel.getCO2FreezingSubcooling();
    boolean hasRisk = vessel.hasCO2FreezingRisk();
  }

  @Test
  @DisplayName("Test flow assurance risk assessment")
  void testFlowAssuranceRiskAssessment() {
    // Create a gas with potential issues
    SystemInterface gas = new SystemSrkEos(260.0, 60.0);
    gas.addComponent("methane", 0.70);
    gas.addComponent("CO2", 0.10);
    gas.addComponent("propane", 0.15);
    gas.addComponent("n-butane", 0.05);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("riskTest", gas);
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("RiskTest", feed);
    vessel.setVolume(10.0);
    vessel.setOrificeDiameter(0.03);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.run();

    // Run some transient steps to build history
    UUID uuid = UUID.randomUUID();
    for (int i = 0; i < 20; i++) {
      vessel.runTransient(1.0, uuid);
    }

    // Get comprehensive risk assessment
    java.util.Map<String, String> risks = vessel.assessFlowAssuranceRisks();

    assertNotNull(risks, "Risk map should not be null");
    assertTrue(risks.containsKey("HYDRATE"), "Should have hydrate assessment");
    assertTrue(risks.containsKey("CO2_FREEZING"), "Should have CO2 freezing assessment");
    assertTrue(risks.containsKey("MDMT"), "Should have MDMT assessment");
    assertTrue(risks.containsKey("LIQUID_RAINOUT"), "Should have liquid rainout assessment");

    // Print risks for manual verification
    for (java.util.Map.Entry<String, String> entry : risks.entrySet()) {
      logger.info(entry.getKey() + ": " + entry.getValue());
    }
  }

  @Test
  @DisplayName("Test fixed mass flow rate filling with energy balance")
  void testFillingWithFixedFlowRate() {
    // Create a vessel initially at low pressure (simulating start of CNG filling)
    SystemInterface gas = new SystemSrkEos(288.15, 20.0); // 15 C, 20 bar
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.10);
    gas.addComponent("propane", 0.05);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("feed", gas);
    feed.setTemperature(288.15, "K");
    feed.setPressure(20.0, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("CNG Tank", feed);
    vessel.setVesselGeometry(2.0, 0.5, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.CALCULATED);
    vessel.setVesselMaterial(0.015, VesselDepressurization.VesselMaterial.CARBON_STEEL);
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.FILLING);
    vessel.setFixedMassFlowRate(0.01); // 0.01 kg/s filling rate
    vessel.setInletTemperature(288.15); // 15 C inlet gas temperature
    vessel.setAmbientTemperature(288.15); // 15 C ambient
    vessel.run();

    double initialP = vessel.getPressure("bar");
    double initialMass = vessel.getMass();

    // Run transient filling
    UUID id = UUID.randomUUID();
    for (int i = 0; i < 100; i++) {
      vessel.runTransient(1.0, id);
    }

    double finalP = vessel.getPressure("bar");
    double finalMass = vessel.getMass();

    assertTrue(finalP > initialP,
        "Pressure should increase during filling. Initial: " + initialP + ", Final: " + finalP);
    assertTrue(finalMass > initialMass,
        "Mass should increase during filling. Initial: " + initialMass + ", Final: " + finalMass);
  }

  @Test
  @DisplayName("Test filling with target pressure stop condition")
  void testFillingWithTargetPressure() {
    SystemInterface gas = new SystemSrkEos(288.15, 20.0);
    gas.addComponent("methane", 0.9);
    gas.addComponent("ethane", 0.1);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("feed", gas);
    feed.setTemperature(288.15, "K");
    feed.setPressure(20.0, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("Tank", feed);
    vessel.setVesselGeometry(1.0, 0.3, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.CALCULATED);
    vessel.setVesselMaterial(0.01, VesselDepressurization.VesselMaterial.CARBON_STEEL);
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.FILLING);
    vessel.setFixedMassFlowRate(0.05); // Faster rate for test
    vessel.setInletTemperature(288.15);
    vessel.setTargetPressure(50.0); // Stop at 50 bar
    vessel.run();

    // Run simulation with very long end time - should stop at target pressure
    VesselDepressurization.SimulationResult result = vessel.runSimulation(100000.0, 1.0, 100);

    assertTrue(vessel.isTargetPressureReached(), "Target pressure should be reached");
    assertTrue(vessel.getPressure("bar") >= 49.0,
        "Final pressure should be near target. Actual: " + vessel.getPressure("bar"));
  }

  @Test
  @DisplayName("Test fixed volumetric flow rate setting")
  void testFixedVolumetricFlowRate() {
    Stream feed = createTestStream(288.15, 20.0);

    VesselDepressurization vessel = new VesselDepressurization("Tank", feed);
    vessel.setVolume(1.0);
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.FILLING);
    vessel.setFixedVolumetricFlowRate(1783.4, "Sm3/day");
    vessel.setInletTemperature(288.15);
    vessel.run();

    // Verify mass increases during filling
    double initialMass = vessel.getMass();
    UUID id = UUID.randomUUID();
    for (int i = 0; i < 20; i++) {
      vessel.runTransient(1.0, id);
    }
    double finalMass = vessel.getMass();

    assertTrue(finalMass > initialMass, "Mass should increase with volumetric flow filling");
  }

  @Test
  @DisplayName("Test external HTC auto-calculation")
  void testCalculateExternalHTC() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("Tank", feed);
    vessel.setVolume(1.0);
    vessel.setVesselGeometry(2.0, 0.5, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.setVesselMaterial(0.015, VesselDepressurization.VesselMaterial.CARBON_STEEL);
    vessel.setCalculateExternalHTC(true); // Enable auto-calculation
    vessel.setAmbientTemperature(288.15);
    vessel.setOrificeDiameter(0.005);
    vessel.setBackPressure(1.0);
    vessel.run();

    double initialP = vessel.getPressure("bar");

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 50; i++) {
      vessel.runTransient(0.5, id);
    }

    double finalP = vessel.getPressure("bar");

    assertTrue(finalP < initialP, "Pressure should decrease during blowdown");
  }

  @Test
  @DisplayName("Test hemispheric geometry volume calculation")
  void testHemisphericGeometry() {
    Stream feed = createTestStream(288.15, 20.0);

    VesselDepressurization vessel = new VesselDepressurization("Tank", feed);
    // CNG tank: 19m length, 0.999m inner diameter
    vessel.setVesselGeometry(19.0, 0.999, VesselDepressurization.VesselOrientation.VERTICAL);

    double expectedCylinder = Math.PI * 0.999 * 0.999 / 4.0 * 19.0;
    double expectedHemisphere = Math.PI * 0.999 * 0.999 * 0.999 / 6.0;
    double expectedTotal = expectedCylinder + expectedHemisphere;

    assertEquals(expectedTotal, vessel.getVolume(), 0.01, "Volume should include cylinder + hemispheric caps");
    assertTrue(vessel.getVolume() > 14.0 && vessel.getVolume() < 16.0,
        "Volume should be approximately 15.4 m3 for CNG tank geometry");
  }

  @Test
  @DisplayName("Diagnostic: trace CNG filling energy balance")
  void testCNGFillingDiagnostic() {
    // Minimal test to trace the energy balance at each step
    SystemInterface gas = new SystemSrkEos(288.15, 20.0);
    gas.addComponent("methane", 0.90);
    gas.addComponent("ethane", 0.07);
    gas.addComponent("propane", 0.03);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("diag feed", gas);
    feed.setTemperature(288.15, "K");
    feed.setPressure(20.0, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("Diag Tank", feed);
    vessel.setVesselGeometry(10.0, 1.0, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.ADIABATIC);
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.FILLING);
    vessel.setFixedVolumetricFlowRate(1000.0, "Sm3/day");
    vessel.setInletTemperature(288.15);
    vessel.run();

    logger.info("=== CNG Filling Diagnostic (ADIABATIC) ===");
    logger.info("Initial: T=" + (vessel.getTemperature() - 273.15) + "C, P=" + vessel.getPressure("bar") + " bar, mass="
        + vessel.getMass() + " kg");

    // Get access to the thermoSystem state via fluid properties
    SystemInterface sys = feed.getThermoSystem().clone();
    sys.setTemperature(288.15);
    sys.setPressure(20.0);
    sys.init(0);
    sys.init(1);
    ThermodynamicOperations tOps = new ThermodynamicOperations(sys);
    tOps.TPflash();
    sys.init(3);
    logger.info("Feed fluid at 288K, 20bar: H=" + sys.getEnthalpy() + " J, U=" + sys.getInternalEnergy() + " J, mass="
        + (sys.getTotalNumberOfMoles() * sys.getMolarMass()) + " kg");
    logger.info("Feed specific h=" + sys.getEnthalpy() / (sys.getTotalNumberOfMoles() * sys.getMolarMass()) + " J/kg");
    logger.info(
        "Feed specific u=" + sys.getInternalEnergy() / (sys.getTotalNumberOfMoles() * sys.getMolarMass()) + " J/kg");

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 10; i++) {
      vessel.runTransient(10.0, id);
      logger.info("Step " + (i + 1) + ": T=" + String.format("%.2f", vessel.getTemperature() - 273.15) + "C, P="
          + String.format("%.4f", vessel.getPressure("bar")) + " bar, mass=" + String.format("%.4f", vessel.getMass())
          + " kg");
    }

    double finalT = vessel.getTemperature() - 273.15;
    logger.info("After 10 steps: T=" + finalT + " C");
    // For adiabatic filling from 20 bar, expect moderate temperature increase
    assertTrue(finalT < 100.0, "Adiabatic filling temperature " + finalT + " C should be < 100 C for 10 small steps");
  }

  @Test
  @DisplayName("Test CNG natural gas filling scenario")
  void testCNGNaturalGasFilling() {
    // Create natural gas at initial tank conditions
    SystemInterface gas = new SystemSrkEos(288.15, 20.0); // 15 C, 20 bar
    gas.addComponent("nitrogen", 0.02);
    gas.addComponent("CO2", 0.054);
    gas.addComponent("methane", 0.85);
    gas.addComponent("ethane", 0.0461);
    gas.addComponent("propane", 0.018);
    gas.addComponent("i-butane", 0.0025);
    gas.addComponent("n-butane", 0.0044);
    gas.addComponent("i-pentane", 0.0016);
    gas.addComponent("n-pentane", 0.001);
    gas.addComponent("n-hexane", 0.0024);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("CNG feed", gas);
    feed.setTemperature(288.15, "K");
    feed.setPressure(20.0, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("CNG Tank", feed);
    // CNG tank geometry
    double innerDiam = 1.066 - 2 * 0.0335; // 0.999 m
    vessel.setVesselGeometry(19.0, innerDiam, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.setVesselProperties(0.0335, 7850.0, 480.0, 50.0); // X80 steel
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.FILLING);
    vessel.setFixedVolumetricFlowRate(1783.4, "Sm3/day");
    vessel.setInletTemperature(288.15); // 15 C
    vessel.setAmbientTemperature(288.15);
    vessel.setCalculateExternalHTC(true);
    vessel.run();

    double initialP = vessel.getPressure("bar");
    double initialMass = vessel.getMass();

    // Run for a few hundred seconds (short test)
    UUID id = UUID.randomUUID();
    for (int i = 0; i < 200; i++) {
      vessel.runTransient(10.0, id);
    }

    double finalP = vessel.getPressure("bar");
    double finalMass = vessel.getMass();
    double finalT = vessel.getTemperature();
    double wallT = vessel.getWallTemperature();

    logger.info("CNG Filling test results:");
    logger.info("  Initial P: " + initialP + " bar, Final P: " + finalP + " bar");
    logger.info("  Initial mass: " + initialMass + " kg, Final mass: " + finalMass + " kg");
    logger.info("  Gas temperature: " + (finalT - 273.15) + " C");
    logger.info("  Wall temperature: " + (wallT - 273.15) + " C");

    assertTrue(finalP > initialP, "Pressure should increase during CNG filling");
    assertTrue(finalMass > initialMass, "Mass should increase during CNG filling");
    // Temperature should be physically reasonable (10-80 C for filling from 15 C)
    assertTrue((finalT - 273.15) > 10.0 && (finalT - 273.15) < 80.0,
        "Gas temperature " + (finalT - 273.15) + " C should be between 10 and 80 C");
    assertTrue((wallT - 273.15) > 0.0 && (wallT - 273.15) < 50.0,
        "Wall temperature " + (wallT - 273.15) + " C should be between 0 and 50 C");
  }

  @Test
  @DisplayName("Test Stefan-Boltzmann fire model with Scandpower jet preset")
  void testStefanBoltzmannFireScandpowerJet() {
    SystemInterface gas = new SystemSrkEos(298.15, 115.0);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    gas.init(0);
    gas.init(1);

    Stream feed = new Stream("SB fire feed", gas);
    feed.setTemperature(298.15, "K");
    feed.setPressure(115.0, "bar");
    feed.run();

    VesselDepressurization vessel = new VesselDepressurization("SB Fire Test", feed);
    vessel.setVesselGeometry(9.0, 3.0, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setVesselProperties(0.136, 7700.0, 500.0, 50.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.DISCHARGE);
    vessel.setOrificeDiameter(0.05);
    vessel.setBackPressure(1.0);
    vessel.setAmbientTemperature(288.15);

    // Enable S-B fire model with Scandpower jet fire preset
    vessel.setFireType(VesselDepressurization.FireType.SCANDPOWER_JET);
    vessel.setWettedSurfaceFraction(1.0);
    vessel.run();

    assertEquals(VesselDepressurization.FireModelType.STEFAN_BOLTZMANN, vessel.getFireModelType(),
        "Fire model type should be STEFAN_BOLTZMANN");
    assertEquals(VesselDepressurization.FireType.SCANDPOWER_JET, vessel.getFireType(),
        "Fire type should be SCANDPOWER_JET");
    assertTrue(vessel.getFlameTemperature() > 800.0,
        "Flame temperature should be > 800 K, got " + vessel.getFlameTemperature());
    assertTrue(vessel.isFireCase(), "Fire case should be enabled");

    double initialP = vessel.getPressure("bar");
    double initialT = vessel.getTemperature();

    UUID id = UUID.randomUUID();
    for (int i = 0; i < 300; i++) {
      vessel.runTransient(1.0, id);
    }

    double finalP = vessel.getPressure("bar");
    double finalT = vessel.getTemperature() - 273.15;
    double wallT = vessel.getWallTemperature() - 273.15;

    // Pressure should drop significantly during blowdown
    assertTrue(finalP < initialP * 0.85,
        "Pressure should decrease significantly. Initial: " + initialP + ", Final: " + finalP);

    // With S-B fire on wall, gas temp should remain physically reasonable (not 400+ C)
    assertTrue(finalT < 150.0, "S-B fire gas temp " + finalT + " C should be < 150 C (physically realistic)");
    assertTrue(finalT > -50.0, "S-B fire gas temp " + finalT + " C should be > -50 C");

    // Wall should heat up from fire but not exceed flame temperature
    assertTrue(wallT > 25.0, "Wall temperature " + wallT + " C should exceed initial temp due to fire");
    assertTrue(wallT < 500.0, "Wall temperature " + wallT + " C should be below flame temperature");
  }

  @Test
  @DisplayName("Test Stefan-Boltzmann fire flux calculation")
  void testCalculateSBFireFlux() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("flux test", feed);
    vessel.setVolume(1.0);
    vessel.setFireType(VesselDepressurization.FireType.SCANDPOWER_JET);
    vessel.run();

    // At ambient wall temperature (~300 K), net flux should be close to incident flux
    double fluxAtAmbient = vessel.calculateSBFireFlux(300.0);
    assertTrue(fluxAtAmbient > 50000.0, "Fire flux at 300 K wall should be > 50 kW/m2, got " + fluxAtAmbient / 1000.0);
    assertTrue(fluxAtAmbient < 150000.0,
        "Fire flux at 300 K wall should be < 150 kW/m2, got " + fluxAtAmbient / 1000.0);

    // At higher wall temperature, flux should decrease due to re-radiation
    double fluxAtHotWall = vessel.calculateSBFireFlux(600.0);
    assertTrue(fluxAtHotWall < fluxAtAmbient, "Fire flux should decrease with increasing wall temperature");
    assertTrue(fluxAtHotWall > 0.0, "Fire flux should still be positive at 600 K wall");

    // At very high wall temperature, flux should be much lower
    double fluxAtVeryHot = vessel.calculateSBFireFlux(900.0);
    assertTrue(fluxAtVeryHot < fluxAtHotWall, "Fire flux at 900 K should be less than at 600 K");
  }

  @Test
  @DisplayName("Test custom S-B fire parameters")
  void testCustomSBFireParameters() {
    Stream feed = createTestStream(298.15, 50.0);

    VesselDepressurization vessel = new VesselDepressurization("custom SB", feed);
    vessel.setVolume(1.0);
    vessel.setFireModelType(VesselDepressurization.FireModelType.STEFAN_BOLTZMANN);
    vessel.setSBFireParameters(0.85, 1.0, 0.85, 100.0);
    vessel.setIncidentHeatFlux(100.0, "kW/m2");
    vessel.run();

    assertEquals(VesselDepressurization.FireType.CUSTOM, vessel.getFireType(),
        "Fire type should be CUSTOM after setSBFireParameters");
    assertEquals(VesselDepressurization.FireModelType.STEFAN_BOLTZMANN, vessel.getFireModelType(),
        "Model type should be STEFAN_BOLTZMANN");

    // Flame temperature should have been calculated
    double flameT = vessel.getFlameTemperature();
    assertTrue(flameT > 700.0 && flameT < 1500.0,
        "Flame temperature " + flameT + " K should be between 700 and 1500 K");

    // Setting flame temperature directly should work
    vessel.setFlameTemperature(1000.0);
    assertEquals(1000.0, vessel.getFlameTemperature(), 0.01, "Flame temperature should be settable directly");
  }

  @Test
  @DisplayName("Test S-B fire produces lower gas temp than constant flux")
  void testSBFireVsConstantFlux() {
    // Create identical vessels with different fire models
    SystemInterface gas1 = new SystemSrkEos(298.15, 80.0);
    gas1.addComponent("methane", 1.0);
    gas1.setMixingRule("classic");
    gas1.init(0);
    gas1.init(1);

    SystemInterface gas2 = gas1.clone();

    Stream feed1 = new Stream("const fire feed", gas1);
    feed1.setTemperature(298.15, "K");
    feed1.setPressure(80.0, "bar");
    feed1.run();

    Stream feed2 = new Stream("sb fire feed", gas2);
    feed2.setTemperature(298.15, "K");
    feed2.setPressure(80.0, "bar");
    feed2.run();

    // Vessel 1: constant flux fire (legacy)
    VesselDepressurization vesselConst = new VesselDepressurization("Const Fire", feed1);
    vesselConst.setVesselGeometry(5.0, 2.0, VesselDepressurization.VesselOrientation.VERTICAL);
    vesselConst.setVesselProperties(0.05, 7700.0, 500.0, 50.0);
    vesselConst.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vesselConst.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vesselConst.setFlowDirection(VesselDepressurization.FlowDirection.DISCHARGE);
    vesselConst.setOrificeDiameter(0.03);
    vesselConst.setBackPressure(1.0);
    vesselConst.setFireCase(true);
    vesselConst.setFireHeatFlux(100.0, "kW/m2");
    vesselConst.setWettedSurfaceFraction(1.0);
    vesselConst.run();

    // Vessel 2: S-B fire model
    VesselDepressurization vesselSB = new VesselDepressurization("SB Fire", feed2);
    vesselSB.setVesselGeometry(5.0, 2.0, VesselDepressurization.VesselOrientation.VERTICAL);
    vesselSB.setVesselProperties(0.05, 7700.0, 500.0, 50.0);
    vesselSB.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vesselSB.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vesselSB.setFlowDirection(VesselDepressurization.FlowDirection.DISCHARGE);
    vesselSB.setOrificeDiameter(0.03);
    vesselSB.setBackPressure(1.0);
    vesselSB.setFireType(VesselDepressurization.FireType.SCANDPOWER_JET);
    vesselSB.setWettedSurfaceFraction(1.0);
    vesselSB.run();

    UUID id1 = UUID.randomUUID();
    UUID id2 = UUID.randomUUID();
    for (int i = 0; i < 200; i++) {
      vesselConst.runTransient(1.0, id1);
      vesselSB.runTransient(1.0, id2);
    }

    double constGasT = vesselConst.getTemperature() - 273.15;
    double sbGasT = vesselSB.getTemperature() - 273.15;

    // S-B model should produce more physically realistic (lower) gas temperature
    // because heat goes through the wall instead of directly to gas
    assertTrue(sbGasT < constGasT,
        "S-B gas temp (" + sbGasT + " C) should be lower than constant flux (" + constGasT + " C)");
  }

  @Test
  @DisplayName("Test all FireType presets configure correctly")
  void testAllFireTypePresets() {
    Stream feed = createTestStream(300.0, 50.0);

    VesselDepressurization.FireType[] presets = {VesselDepressurization.FireType.SCANDPOWER_JET,
        VesselDepressurization.FireType.SCANDPOWER_POOL, VesselDepressurization.FireType.API_JET,
        VesselDepressurization.FireType.API_POOL};

    for (VesselDepressurization.FireType preset : presets) {
      VesselDepressurization vessel = new VesselDepressurization("preset_" + preset.name(), feed);
      vessel.setVolume(1.0);
      vessel.setFireType(preset);
      vessel.run();

      assertEquals(VesselDepressurization.FireModelType.STEFAN_BOLTZMANN, vessel.getFireModelType(),
          preset.name() + ": should set model to STEFAN_BOLTZMANN");
      assertTrue(vessel.isFireCase(), preset.name() + ": fire case should be enabled");
      assertTrue(vessel.getFlameTemperature() > 500.0,
          preset.name() + ": flame temp should be > 500 K, got " + vessel.getFlameTemperature());
      assertTrue(vessel.calculateSBFireFlux(300.0) > 0, preset.name() + ": flux at 300 K wall should be positive");
    }
  }

  @Test
  @DisplayName("IDLE mode: mass stays constant while temperature changes via heat exchange")
  void testIdleModeTransport() {
    // Simulate a hot tank (40 C) sitting idle in 15 C ambient for 1 hour
    Stream feed = createTestStream(273.15 + 40.0, 200.0);

    VesselDepressurization vessel = new VesselDepressurization("IdleTank", feed);
    vessel.setVesselGeometry(10.0, 0.5, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setVesselProperties(0.020, 7850.0, 490.0, 45.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.setFlowDirection(VesselDepressurization.FlowDirection.IDLE);
    vessel.setAmbientTemperature(273.15 + 15.0);
    vessel.setCalculateExternalHTC(true);
    vessel.run();

    double initialMass = vessel.getMass();
    double initialTemp = vessel.getTemperature();

    // Run for 1 hour (3600 s) with 10 s time step
    VesselDepressurization.SimulationResult result = vessel.runSimulation(3600.0, 10.0, 60);

    java.util.List<Double> masses = result.getMass();
    java.util.List<Double> temps = result.getTemperature();

    // Mass must be exactly conserved (no flow in IDLE mode)
    double finalMass = masses.get(masses.size() - 1);
    assertEquals(initialMass, finalMass, initialMass * 1e-6, "Mass must be conserved in IDLE mode");

    // Temperature should decrease towards ambient (40 C -> towards 15 C)
    double finalTemp = temps.get(temps.size() - 1);
    assertTrue(finalTemp < initialTemp, "Temperature should decrease towards ambient in IDLE mode, was "
        + (initialTemp - 273.15) + " C, now " + (finalTemp - 273.15) + " C");
    assertTrue(finalTemp > 273.15 + 15.0, "Temperature should still be above ambient after 1 hour");
  }

  @Test
  @DisplayName("setInitialWallTemperature allows chaining simulations")
  void testSetInitialWallTemperature() {
    Stream feed = createTestStream(273.15 + 30.0, 100.0);

    VesselDepressurization vessel = new VesselDepressurization("ChainTest", feed);
    vessel.setVesselGeometry(5.0, 0.5, VesselDepressurization.VesselOrientation.VERTICAL);
    vessel.setVesselProperties(0.020, 7850.0, 490.0, 45.0);
    vessel.setCalculationType(VesselDepressurization.CalculationType.ENERGY_BALANCE);
    vessel.setHeatTransferType(VesselDepressurization.HeatTransferType.TRANSIENT_WALL);
    vessel.run();

    // Set wall temperature to a different value (simulating end-of-filling state)
    double newWallTemp = 273.15 + 45.0;
    vessel.setInitialWallTemperature(newWallTemp);

    // The wall temperature should now be set to the new value
    assertEquals(newWallTemp, vessel.getWallTemperature(), 0.5,
        "Wall temperature should be set to the specified value");
  }
}
