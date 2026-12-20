package neqsim.thermo.util.readwrite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import neqsim.thermo.component.ComponentEosInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemPrEos;
import neqsim.thermo.system.SystemPrEos1978;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Verifies that writing a characterised fluid to Eclipse E300 and reading it back reproduces the liquid density.
 *
 * <p>
 * Characterised TBP and plus fractions take their Peneloux volume translation from the Rackett compressibility of the
 * characterisation rather than from an explicitly set volume-shift constant. Exporting the constant therefore wrote
 * SSHIFT = 0 and dropped the translation, which left the condensate density of the exported model roughly 14 % too
 * high.
 * </p>
 *
 * @author esol
 * @version $Id: $Id
 */
public class EclipseFluidReadWriteVolumeShiftTest {
  /**
   * Build a gas condensate with characterised heavy ends.
   *
   * @return an initialised fluid
   */
  private SystemInterface createGasCondensate() {
    SystemInterface fluid = new SystemPrEos1978(273.15 + 80.0, 100.0);
    fluid.getCharacterization().setTBPModel("PedersenPR");
    fluid.addComponent("CO2", 7.0);
    fluid.addComponent("methane", 85.0);
    fluid.addComponent("ethane", 4.0);
    fluid.addComponent("propane", 1.5);
    fluid.addTBPfraction("C7", 1.0, 96.0 / 1000.0, 0.727);
    fluid.addTBPfraction("C10", 0.9, 134.0 / 1000.0, 0.782);
    fluid.addTBPfraction("C20", 0.6, 275.0 / 1000.0, 0.866);
    fluid.setMixingRule("classic");
    fluid.setMultiPhaseCheck(true);
    fluid.init(0);
    return fluid;
  }

  /**
   * The written SSHIFT must reproduce the volume translation, so both phase densities survive the round trip.
   *
   * @param tempDir temporary directory supplied by JUnit
   * @throws IOException if the E300 file cannot be written
   */
  @Test
  void testVolumeShiftSurvivesE300RoundTrip(@TempDir Path tempDir) throws IOException {
    SystemInterface fluid = createGasCondensate();
    Path file = tempDir.resolve("gascondensate.e300");
    EclipseFluidReadWrite.write(fluid, file.toString(), 80.0);
    assertTrue(Files.exists(file));

    SystemInterface back = EclipseFluidReadWrite.read(file.toString());
    back.setMultiPhaseCheck(true);

    // The heavy pseudo-components must carry a non-zero translation on both sides.
    // The file stores SSHIFT with six decimals, so the tolerance is file precision.
    double shift = fluid.getComponent(6).getVolumeCorrection();
    assertTrue(Math.abs(shift) > 1.0e-6, "characterisation must produce a volume translation");
    assertEquals(shift, back.getComponent(6).getVolumeCorrection(), 1.0e-4 * Math.abs(shift));

    flashToStandardConditions(fluid);
    flashToStandardConditions(back);
    assertEquals(2, fluid.getNumberOfPhases());
    assertEquals(fluid.getNumberOfPhases(), back.getNumberOfPhases());

    for (int i = 0; i < fluid.getNumberOfPhases(); i++) {
      double expected = fluid.getPhase(i).getDensity("kg/m3");
      assertEquals(expected, back.getPhase(i).getDensity("kg/m3"), 0.005 * expected,
          "phase " + fluid.getPhase(i).getPhaseTypeName() + " density must survive the round trip");
    }
  }

  /**
   * Writes the four-component oil from issue 5532, with adjacent slash-terminated keyword records.
   *
   * @param path destination file
   * @param eos SRK or PR
   * @param shifts optional literal shift records including any SSHIFTS override
   * @return path to the file
   * @throws IOException if the file cannot be written
   */
  private String writeOil(Path path, String eos, String shifts) throws IOException {
    String deck = "METRIC\nNCOMPS\n4 /\nEOS\n" + eos + " /\nCNAMES\nC1\nC3\nPS1\nPS2 /\n"
        + "TCRIT\n190.6 369.8 620 800 /\nPCRIT\n46 42.5 21 13 /\nACF\n0.0115 0.1524 0.49 1.1 /\n"
        + "MW\n16.043 44.097 142 350 /\nTBOIL\n111.6 231.1 447 700 /\nVCRIT\n0.099 0.203 0.6 1.3 /\n" + shifts
        + "PARACHOR\n77 150.3 430 900 /\nZI\n0.01 0.04 0.55 0.4 /\nBIC\n0\n0 0\n0 0 0 /";
    Files.write(path, deck.getBytes(StandardCharsets.UTF_8));
    return path.toString();
  }

  /**
   * Flashes the oil at the reporter's liquid density condition.
   *
   * @param fluid imported oil
   * @return liquid density in kg/m3
   */
  private double oilDensity(SystemInterface fluid) {
    fluid.setTemperature(293.15);
    fluid.setPressure(5.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    assertEquals(1, fluid.getNumberOfPhases());
    return fluid.getPhase(0).getDensity("kg/m3");
  }

  /**
   * Exercises explicit zero and the approach to zero on PR and SRK alongside the omitted-keyword Rackett fallback.
   *
   * @param dir temporary directory
   * @throws IOException if a fixture cannot be written
   */
  @Test
  void explicitZeroIsContinuousWithSmallShift(@TempDir Path dir) throws IOException {
    for (String eos : new String[] {"SRK", "PR"}) {
      String file = writeOil(dir.resolve(eos + "-zero.e300"), eos, "SSHIFT\n0 0 0 0 /\n");
      SystemInterface zero = EclipseFluidReadWrite.read(file);
      double rho = oilDensity(zero);
      assertEquals(zero.getPhase(0).getDensity(), rho, 1e-8);
      if ("SRK".equals(eos)) {
        assertEquals(686.7, rho, 0.1);
      }
      for (int phase = 0; phase < zero.getMaxNumberOfPhases(); phase++) {
        for (int i = 0; i < 4; i++) {
          assertEquals(0.0, zero.getPhase(phase).getComponent(i).getVolumeCorrection(), 0.0);
        }
      }
      SystemInterface tiny = EclipseFluidReadWrite
          .read(writeOil(dir.resolve(eos + "-tiny.e300"), eos, "SSHIFT\n1e-6 1e-6 1e-6 1e-6 /\n"));
      assertEquals(rho, oilDensity(tiny), 0.002);
      SystemInterface omitted = EclipseFluidReadWrite.read(writeOil(dir.resolve(eos + "-omitted.e300"), eos, ""));
      assertTrue(Math.abs(omitted.getComponent(3).getVolumeCorrection()) > 1.0);
      assertTrue(Math.abs(oilDensity(omitted) - rho) > 1.0);
    }
  }

  /**
   * Verifies signed and tiny surface shifts in every replicated block and identifies invalid shift records.
   *
   * @param dir temporary directory
   * @throws IOException if a fixture cannot be written
   */
  @Test
  void replicatedSurfaceShiftsAndInvalidArrays(@TempDir Path dir) throws IOException {
    String file = writeOil(dir.resolve("mixed.e300"), "SRK",
        "SSHIFT\n0.05 0.05 0.05 0.05 /\nSSHIFTS\n0 -0.02 1e-12 0.05 /\n");
    double[] shifts = {0.0, -0.02, 1e-12, 0.05};
    SystemInterface mixed = EclipseFluidReadWrite.read(file, new String[] {"one", "two"});
    for (int phase = 0; phase < mixed.getMaxNumberOfPhases(); phase++) {
      for (int i = 0; i < 8; i++) {
        ComponentEosInterface component = (ComponentEosInterface) mixed.getPhase(phase).getComponent(i);
        assertEquals(component.getb() * shifts[i % 4], component.getVolumeCorrection(), 1e-16);
      }
    }
    file = writeOil(dir.resolve("omitted.e300"), "SRK", "");
    SystemInterface omitted = EclipseFluidReadWrite.read(file, new String[] {"one"});
    assertTrue(Math.abs(omitted.getComponent(3).getVolumeCorrection()) > 1.0);
    for (String record : new String[] {"SSHIFT\n /\n", "SSHIFT\n0 0 0 /\n", "SSHIFT\n0 0 bad 0 /\n",
        "SSHIFT\n0 0 NaN 0 /\n"}) {
      String bad = writeOil(dir.resolve("bad.e300"), "SRK", record);
      assertTrue(assertThrows(IllegalArgumentException.class, () -> EclipseFluidReadWrite.read(bad)).getMessage()
          .contains("SSHIFT"));
    }
  }

  /**
   * Explicit water shifts use the deck value in both SRK readers. Omitting the keywords preserves database water.
   *
   * @param dir temporary directory
   * @throws IOException if a fixture cannot be written
   */
  @Test
  void explicitWaterShiftAndDefault(@TempDir Path dir) throws IOException {
    String water = "EOS\nSRK /\nCNAMES\nwater /\nTCRIT\n647.1 /\nPCRIT\n220.6 /\nACF\n0.344 /\n"
        + "MW\n18.015 /\nZI\n1 /\n";
    Path zero = dir.resolve("water-zero.e300");
    Files.write(zero, (water + "SSHIFT\n0 /").getBytes(StandardCharsets.UTF_8));
    assertEquals(0.0, EclipseFluidReadWrite.read(zero.toString()).getComponent(0).getVolumeCorrection(), 0.0);
    assertEquals(0.0, EclipseFluidReadWrite.readE300File(zero.toString()).getComponent(0).getVolumeCorrection(), 0.0);
    Path omitted = dir.resolve("water-omitted.e300");
    Files.write(omitted, water.getBytes(StandardCharsets.UTF_8));
    SystemInterface defaults = new neqsim.thermo.system.SystemSrkEos(288.15, 1.01325);
    defaults.addComponent("water", 1.0);
    defaults.setMixingRule("classic");
    defaults.init(0);
    assertEquals(defaults.getComponent(0).getVolumeCorrection(),
        EclipseFluidReadWrite.read(omitted.toString()).getComponent(0).getVolumeCorrection(), 1e-12);
  }

  /**
   * Flash a fluid to 15 C and 1.01325 bara and initialise its physical properties.
   *
   * @param fluid the fluid to flash
   */
  private void flashToStandardConditions(SystemInterface fluid) {
    fluid.setTemperature(288.15);
    fluid.setPressure(1.01325);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
  }

  @Test
  void uninitializedTbpExportsTheSameShiftsAsInitializedFluid(@TempDir Path tempDir) throws IOException {
    SystemInterface fluid = new SystemPrEos(343.15, 60.0);
    for (String component : new String[] {"nitrogen", "CO2", "methane", "ethane", "propane"}) {
      fluid.addComponent(component, 1.0);
    }
    fluid.addTBPfraction("C7", 1.0, 0.098, 0.718);
    fluid.setMixingRule("classic");
    double originalB = ((ComponentEosInterface) fluid.getComponent(5)).getb();
    SystemInterface reference = fluid.clone();
    reference.init(0);
    String expected = EclipseFluidReadWrite.toE300String(reference, 112.3);
    Path output = tempDir.resolve("fresh.e300");
    EclipseFluidReadWrite.write(fluid, output, 112.3);
    String file = new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
    String inline = EclipseFluidReadWrite.toE300String(fluid, 112.3);
    for (String keyword : new String[] {"SSHIFT", "SSHIFTS"}) {
      String shifts = shiftBlock(expected, keyword);
      assertEquals(shifts, shiftBlock(file, keyword));
      assertEquals(shifts, shiftBlock(inline, keyword));
    }
    SystemInterface restored = EclipseFluidReadWrite.read(output.toString());
    assertEquals(6, restored.getNumberOfComponents());
    assertEquals(reference.getComponent(5).getVolumeCorrection(), restored.getComponent(5).getVolumeCorrection(),
        1.0e-5);
    assertEquals(originalB, ((ComponentEosInterface) fluid.getComponent(5)).getb(), 0.0);
  }

  private static String shiftBlock(String deck, String keyword) {
    int start = deck.indexOf("\n" + keyword + "\n");
    assertTrue(start >= 0);
    return deck.substring(start, deck.indexOf('/', start));
  }
}
