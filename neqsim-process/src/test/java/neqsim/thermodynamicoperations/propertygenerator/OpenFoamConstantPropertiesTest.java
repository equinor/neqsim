package neqsim.thermodynamicoperations.propertygenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.propertygenerator.OpenFoamConstantProperties.PhaseProperties;

/**
 * Check constant-property VOF dictionaries against separate flashes through the public fluid API.
 *
 * @author NeqSim
 * @version 1.0
 */
class OpenFoamConstantPropertiesTest {
  /** A number as Java writes it and OpenFOAM reads it. */
  private static final String NUMBER = " ([-+.0-9E]+);";

  /**
   * Synthetic gas condensate at 40 C and 45 bara, as in the documentation.
   *
   * @return fluid before any flash
   */
  private static SystemInterface condensate() {
    SystemInterface feed = new SystemSrkEos(313.15, 45.0);
    feed.addComponent("methane", 0.70);
    feed.addComponent("ethane", 0.08);
    feed.addComponent("propane", 0.05);
    feed.addComponent("n-heptane", 0.10);
    feed.addComponent("nC10", 0.07);
    feed.setMixingRule("classic");
    return feed;
  }

  /**
   * Flash a fluid and calculate its physical properties without the exporter.
   *
   * @param fluid fluid to flash in place
   * @return the same fluid
   */
  private static SystemInterface flash(SystemInterface fluid) {
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    return fluid;
  }

  /**
   * Read one entry from a dictionary.
   *
   * @param text dictionary, or the part of it after a phase name
   * @param key entry name
   * @return first value of the entry
   */
  private static double read(String text, String key) {
    Matcher matcher = Pattern.compile("\\b" + key + NUMBER).matcher(text);
    assertTrue(matcher.find(), key);
    return Double.parseDouble(matcher.group(1));
  }

  /**
   * Both file sets must hold the values of an independent flash in SI units, with the chosen phase first.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void writesValuesOfAnIndependentFlash(@TempDir Path dir) throws IOException {
    SystemInterface feed = condensate();
    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(feed);
    assertEquals(Set.of("gas", "oil"), properties.getPhases().keySet());
    properties.writeOpenCfd(dir.resolve("opencfd"), "oil", "gas");
    properties.writeFoundation(dir.resolve("foundation"), "oil", "gas");

    SystemInterface reference = flash(condensate());
    String transport = Files.readString(dir.resolve("opencfd/transportProperties"));
    String pair = Files.readString(dir.resolve("foundation/phaseProperties"));
    assertTrue(transport.contains("phases (oil gas);"));
    assertTrue(pair.contains("phases (oil gas);"));
    for (String name : new String[] {"oil", "gas"}) {
      double rho = reference.getPhase(name).getDensity("kg/m3");
      double nu = reference.getPhase(name).getViscosity("kg/msec") / rho;
      String block = transport.substring(transport.indexOf("\n" + name + "\n"));
      String single = Files.readString(dir.resolve("foundation/physicalProperties." + name));
      assertTrue(single.contains("object physicalProperties." + name + ";"));
      assertTrue(single.contains("viscosityModel constant;"));
      for (String text : new String[] {block, single}) {
        assertEquals(rho, read(text, "rho"), 1e-6 * rho, name);
        assertEquals(nu, read(text, "nu"), 1e-6 * nu, name);
      }
    }
    double sigma = reference.getInterfacialTension("gas", "oil");
    assertTrue(sigma > 0.001 && sigma < 0.03, "sigma " + sigma);
    assertEquals(sigma, read(transport, "sigma"), 1e-6 * sigma);
    assertEquals(sigma, read(pair, "sigma"), 1e-6 * sigma);
  }

  /** The feed is not changed, and the volume fractions and densities give back the mass of the feed. */
  @Test
  void volumeFractionsConserveMass() {
    SystemInterface feed = condensate();
    Map<String, PhaseProperties> phases = OpenFoamConstantProperties.fromFeed(feed).getPhases();
    assertEquals(45.0, feed.getPressure(), 1e-12);
    assertEquals(313.15, feed.getTemperature(), 1e-12);
    PhaseProperties gas = phases.get("gas");
    PhaseProperties oil = phases.get("oil");
    assertEquals(1.0, gas.volumeFraction() + oil.volumeFraction(), 1e-12);
    SystemInterface reference = flash(condensate());
    double oilMass = reference.getPhase("oil").getNumberOfMolesInPhase() * reference.getPhase("oil").getMolarMass();
    double gasMass = reference.getPhase("gas").getNumberOfMolesInPhase() * reference.getPhase("gas").getMolarMass();
    assertEquals(oilMass / gasMass, oil.volumeFraction() * oil.density() / (gas.volumeFraction() * gas.density()),
        1e-6);
  }

  /**
   * Every pair of a three-phase split has its own interfacial tension, independent of the order of the names.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void threePhases(@TempDir Path dir) throws IOException {
    SystemInterface feed = new SystemSrkEos(310, 30);
    feed.addComponent("methane", 0.65);
    feed.addComponent("n-decane", 0.25);
    feed.addComponent("water", 0.10);
    feed.setMixingRule("classic");
    feed.setMultiPhaseCheck(true);
    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(feed);
    assertEquals(Set.of("gas", "oil", "aqueous"), properties.getPhases().keySet());
    flash(feed);
    String[][] pairs = {{"gas", "oil"}, {"gas", "aqueous"}, {"oil", "aqueous"}};
    for (String[] pair : pairs) {
      double expected = feed.getInterfacialTension(pair[0], pair[1]);
      assertTrue(expected > 0);
      assertEquals(expected, properties.getInterfacialTension(pair[0], pair[1]), 1e-6 * expected);
      assertEquals(expected, properties.getInterfacialTension(pair[1], pair[0]), 1e-6 * expected);
    }
    properties.writeOpenCfd(dir, "aqueous", "oil");
    String text = Files.readString(dir.resolve("transportProperties"));
    assertEquals(properties.getInterfacialTension("oil", "aqueous"), read(text, "sigma"), 0.0);
  }

  /** The window check must find the change that a separate calculation of the gas gives. */
  @Test
  void findsChangeInsideTheWindow() {
    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(condensate());
    Map<String, Map<String, Double>> none = properties.largestChangeWithin(45e5, 45e5, 313.15, 313.15);
    assertEquals(0.0, none.get("gas").get("rho"), 1e-9);
    assertEquals(0.0, none.get("oil").get("mu"), 1e-9);

    Map<String, Map<String, Double>> wide = properties.largestChangeWithin(30e5, 45e5, 313.15, 313.15);
    SystemInterface gas = flash(condensate()).phaseToSystem("gas");
    double before = flash(gas).getPhase(0).getDensity("kg/m3");
    gas.setPressure(30.0);
    double after = flash(gas).getPhase(0).getDensity("kg/m3");
    assertEquals(1 - after / before, wide.get("gas").get("rho"), 1e-6);
    assertTrue(wide.get("gas").get("rho") > 0.3);
    assertTrue(wide.get("oil").get("rho") < 0.01);

    // The constants themselves must not move when other states are calculated.
    assertEquals(before, properties.getPhases().get("gas").density(), 1e-6 * before);
    assertThrows(IllegalArgumentException.class, () -> properties.largestChangeWithin(45e5, 30e5, 300, 310));
    assertThrows(IllegalArgumentException.class, () -> properties.largestChangeWithin(30e5, 45e5, Double.NaN, 310));
  }

  /**
   * A measured value replaces the model for both orders of the names, and values without meaning are refused.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void measuredInterfacialTension(@TempDir Path dir) throws IOException {
    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(condensate());
    properties.setInterfacialTension("gas", "oil", 0.0125);
    properties.writeOpenCfd(dir, "oil", "gas");
    assertEquals(0.0125, read(Files.readString(dir.resolve("transportProperties")), "sigma"), 0.0);
    for (double bad : new double[] {0.0, -0.01, Double.NaN, Double.POSITIVE_INFINITY}) {
      assertThrows(IllegalArgumentException.class, () -> properties.setInterfacialTension("gas", "oil", bad));
    }
  }

  /**
   * A feed with one phase, a wrong name and an existing file all stop without writing or changing a file.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void refusesMissingPhasesAndExistingFiles(@TempDir Path dir) throws IOException {
    SystemInterface gas = new SystemSrkEos(310, 30);
    gas.addComponent("methane", 1.0);
    gas.setMixingRule("classic");
    OpenFoamConstantProperties single = OpenFoamConstantProperties.fromFeed(gas);
    Exception missing = assertThrows(IllegalArgumentException.class,
        () -> single.writeOpenCfd(dir.resolve("none"), "oil", "gas"));
    assertTrue(missing.getMessage().contains("[gas]"), missing.getMessage());
    assertFalse(Files.exists(dir.resolve("none")));

    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(condensate());
    assertThrows(IllegalArgumentException.class, () -> properties.writeFoundation(dir, "gas", "gas"));
    Files.writeString(dir.resolve("physicalProperties.gas"), "mine");
    assertThrows(FileAlreadyExistsException.class, () -> properties.writeFoundation(dir, "oil", "gas"));
    assertEquals("mine", Files.readString(dir.resolve("physicalProperties.gas")));
    assertFalse(Files.exists(dir.resolve("phaseProperties")));
    assertFalse(Files.exists(dir.resolve("physicalProperties.oil")));
  }

  /**
   * Without any parachor the model gives no interfacial tension. That must stop the export until a value is set.
   *
   * @param dir output directory
   * @throws IOException on file error
   */
  @Test
  void refusesMissingInterfacialTension(@TempDir Path dir) throws IOException {
    SystemInterface feed = condensate();
    for (int phase = 0; phase < feed.getMaxNumberOfPhases(); phase++) {
      for (int i = 0; i < feed.getNumberOfComponents(); i++) {
        feed.getPhase(phase).getComponent(i).setParachorParameter(0.0);
      }
    }
    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(feed);
    assertEquals(0.0, properties.getInterfacialTension("gas", "oil"), 0.0);
    assertThrows(IllegalStateException.class, () -> properties.writeOpenCfd(dir, "oil", "gas"));
    assertThrows(IllegalStateException.class, () -> properties.writeFoundation(dir, "oil", "gas"));
    try (Stream<Path> files = Files.list(dir)) {
      assertEquals(0, files.count());
    }
    properties.setInterfacialTension("oil", "gas", 0.013);
    properties.writeOpenCfd(dir, "oil", "gas");
    assertTrue(Files.exists(dir.resolve("transportProperties")));
  }

  /** The numbers in docs/integration/openfoam_property_tables.md, from the same feed and window. */
  @Test
  void documentedExample() {
    OpenFoamConstantProperties properties = OpenFoamConstantProperties.fromFeed(condensate());
    PhaseProperties gas = properties.getPhases().get("gas");
    PhaseProperties oil = properties.getPhases().get("oil");
    assertEquals(35.27, gas.density(), 0.01);
    assertEquals(650.6, oil.density(), 0.1);
    assertEquals(3.534e-7, gas.kinematicViscosity(), 1e-10);
    assertEquals(4.894e-7, oil.kinematicViscosity(), 1e-10);
    assertEquals(0.01278, properties.getInterfacialTension("gas", "oil"), 1e-5);
    Map<String, Map<String, Double>> change = properties.largestChangeWithin(44e5, 46e5, 308.15, 318.15);
    assertEquals(0.048, change.get("gas").get("rho"), 1e-3);
    assertEquals(0.008, change.get("oil").get("rho"), 1e-3);
    assertEquals(0.013, change.get("gas").get("mu"), 1e-3);
    assertEquals(0.053, change.get("oil").get("mu"), 1e-3);
  }
}
