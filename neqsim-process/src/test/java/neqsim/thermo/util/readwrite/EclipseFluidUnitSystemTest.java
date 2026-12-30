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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import neqsim.physicalproperties.methods.commonphasephysicalproperties.viscosity.LBCViscosityMethod;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Tests that an E300 deck gives the same fluid in METRIC and FIELD units and that unusable units are refused.
 *
 * <p>
 * The FIELD numbers are written out by hand from the metric ones (R = 1.8 K, psia = bara / 0.0689476, ft3/lb-mole =
 * m3/kmol / 0.0624280), so the tests do not depend on the conversion factors in the reader.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
class EclipseFluidUnitSystemTest {
  /** Numbers of the test fluid in metric units, as TCRIT, PCRIT, TBOIL and VCRIT. */
  private static final String[] METRIC_NUMBERS = {"190.56 617.70 900.0", "45.99 21.10 13.0", "111.66 447.30 750.0",
      "0.0986 0.6240 2.5000"};

  /** The same numbers in degrees Rankine, psia and ft3/lb-mole. */
  private static final String[] FIELD_NUMBERS = {"343.008 1111.86 1620.0", "667.028 306.030 188.549",
      "200.988 805.14 1350.0", "1.57942 9.99551 40.0461"};

  /** Directory for the decks. */
  @TempDir
  Path directory;

  /**
   * Builds a deck of methane, n-decane and one heavy pseudo-component.
   *
   * @param header unit declaration, or an empty string
   * @param numbers TCRIT, PCRIT, TBOIL and VCRIT records
   * @param extra further keyword blocks
   * @return deck text
   */
  private static String deck(String header, String[] numbers, String extra) {
    return header + "\nNCOMPS\n3 /\nEOS\nPR /\nPRCORR\nCNAMES\nmethane\nnC10\nC30\n/\nTCRIT\n" + numbers[0]
        + " /\nPCRIT\n" + numbers[1] + " /\nACF\n0.0115 0.4884 1.1 /\nMW\n16.043 142.285 420.0 /\nTBOIL\n" + numbers[2]
        + " /\nVCRIT\n" + numbers[3] + " /\nPARACHOR\n77.0 440.0 1100.0 /\nSSHIFT\n-0.19 0.05 0.1 /\n"
        + "ZI\n0.6 0.3 0.1 /\nBIC\n0.042\n0.05 0.0 /\n" + extra;
  }

  /**
   * Writes a deck to a file.
   *
   * @param name file name
   * @param text deck text
   * @return path of the file
   * @throws IOException if the file cannot be written
   */
  private String write(String name, String text) throws IOException {
    Path file = directory.resolve(name);
    Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    return file.toString();
  }

  /**
   * Compares the component properties of two fluids in every phase.
   *
   * @param expected fluid from the metric deck
   * @param actual fluid from the FIELD deck
   */
  private static void assertSameComponents(SystemInterface expected, SystemInterface actual) {
    assertEquals(expected.getNumberOfComponents(), actual.getNumberOfComponents());
    for (int phase = 0; phase < expected.getMaxNumberOfPhases(); phase++) {
      for (int i = 0; i < expected.getNumberOfComponents(); i++) {
        double tc = expected.getPhase(phase).getComponent(i).getTC();
        double pc = expected.getPhase(phase).getComponent(i).getPC();
        double vc = expected.getPhase(phase).getComponent(i).getCriticalVolume();
        double tb = expected.getPhase(phase).getComponent(i).getNormalBoilingPoint();
        assertEquals(tc, actual.getPhase(phase).getComponent(i).getTC(), 1.0e-5 * tc);
        assertEquals(pc, actual.getPhase(phase).getComponent(i).getPC(), 1.0e-5 * pc);
        assertEquals(vc, actual.getPhase(phase).getComponent(i).getCriticalVolume(), 1.0e-5 * vc);
        assertEquals(tb, actual.getPhase(phase).getComponent(i).getNormalBoilingPoint(), 1.0e-5 * tb);
      }
    }
  }

  /**
   * Both unit systems give the metric input values, the same phase split, density and bubble point.
   *
   * @throws IOException if a deck cannot be written
   */
  @Test
  void fieldDeckGivesTheSameFluidAndFlashAsMetricDeck() throws IOException {
    SystemInterface metric = EclipseFluidReadWrite.read(write("m.e300", deck("METRIC", METRIC_NUMBERS, "")));
    SystemInterface field = EclipseFluidReadWrite.read(write("f.e300", deck("FIELD", FIELD_NUMBERS, "")));
    assertEquals(190.56, field.getComponent(0).getTC(), 0.01);
    assertEquals(45.99, field.getComponent(0).getPC(), 0.01);
    assertEquals(2500.0, field.getComponent(2).getCriticalVolume(), 0.1,
        "40 ft3/lb-mole must not be taken for a legacy cm3/mol value");
    assertSameComponents(metric, field);

    double[] expected = flash(metric);
    double[] actual = flash(field);
    for (int i = 0; i < expected.length; i++) {
      assertEquals(expected[i], actual[i], 1.0e-3 * expected[i]);
    }
  }

  /**
   * Flashes a fluid at 80 C and 100 bara and finds its bubble point.
   *
   * @param fluid fluid to flash
   * @return gas fraction, oil density in kg/m3 and bubble point pressure in bara
   */
  private static double[] flash(SystemInterface fluid) {
    fluid.setTemperature(353.15);
    fluid.setPressure(100.0);
    new ThermodynamicOperations(fluid).TPflash();
    fluid.initProperties();
    double gasFraction = fluid.getBeta();
    double oilDensity = fluid.getPhase("oil").getDensity("kg/m3");
    assertTrue(gasFraction > 0.0 && gasFraction < 1.0 && oilDensity > 500.0 && oilDensity < 900.0);
    SystemInterface saturated = fluid.clone();
    try {
      new ThermodynamicOperations(saturated).bubblePointPressureFlash(false);
    } catch (Exception ex) {
      throw new AssertionError("Bubble point failed", ex);
    }
    return new double[] {gasFraction, oilDensity, saturated.getPressure()};
  }

  /**
   * The replicated, process and simple readers convert FIELD decks in the same way as the ordinary reader.
   *
   * @throws IOException if a deck cannot be written
   */
  @Test
  void allReadersConvertFieldUnits() throws IOException {
    String metric = deck("METRIC", METRIC_NUMBERS, "");
    String field = deck("FIELD", FIELD_NUMBERS, "");
    String metricFile = write("m.e300", metric);
    String fieldFile = write("f.e300", field);
    String[] wells = {"north", "south"};
    assertSameComponents(EclipseFluidReadWrite.read(metricFile, wells), EclipseFluidReadWrite.read(fieldFile, wells));
    assertSameComponents(EclipseFluidReadWrite.readForProcess(metricFile),
        EclipseFluidReadWrite.readForProcess(fieldFile));
    assertSameComponents(EclipseFluidReadWrite.readForProcess(metric.getBytes(StandardCharsets.UTF_8)),
        EclipseFluidReadWrite.readForProcess(field.getBytes(StandardCharsets.UTF_8)));

    // readE300File only takes database names.
    SystemInterface simple = EclipseFluidReadWrite
        .readE300File(write("s.e300", "FIELD\nCNAMES\nmethane\nn-hexane\n/\nTCRIT\n343.008 913.5 /\nPCRIT\n"
            + "667.028 438.7 /\nACF\n0.0115 0.3013 /\nMW\n16.043 86.178 /\nZI\n0.5 0.5 /\n"));
    assertEquals(190.56, simple.getComponent(0).getTC(), 0.01);
    assertEquals(30.25, simple.getComponent(1).getPC(), 0.01);
  }

  /**
   * LBC critical volumes from VCRITVIS, or from VCRIT when it is absent, are converted too.
   *
   * @param explicit whether the deck has a VCRITVIS record
   * @throws IOException if a deck cannot be written
   */
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void viscosityVolumesAreConverted(boolean explicit) throws IOException {
    String lbc = "LBCCOEF\n0.1023 0.023364 0.058533 -0.040758 0.0093324 /\n";
    String visc = explicit ? "VCRITVIS\n1.60184 9.61107 38.4443 /\n" : "";
    double[] expected = explicit ? new double[] {100.0, 600.0, 2400.0} : new double[] {98.6, 624.0, 2500.0};
    String file = write("f.e300", deck("FIELD", FIELD_NUMBERS, lbc + visc));
    for (SystemInterface fluid : new SystemInterface[] {EclipseFluidReadWrite.read(file),
        EclipseFluidReadWrite.read(file, new String[] {"a", "b"})}) {
      LBCViscosityMethod model = (LBCViscosityMethod) fluid.getPhase(0).getPhysicalProperties().getViscosityModel();
      for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
        assertEquals(expected[i % 3], model.getCriticalVolume(i), 1.0e-4 * expected[i % 3]);
      }
    }
  }

  /**
   * Unit systems without a conversion stop the import in every reader.
   *
   * @param unitSystem unsupported unit keyword
   * @throws IOException if a deck cannot be written
   */
  @ParameterizedTest
  @ValueSource(strings = {"LAB", "PVT-M"})
  void unsupportedUnitSystemsAreRefused(String unitSystem) throws IOException {
    String file = write("x.e300", deck(unitSystem, METRIC_NUMBERS, ""));
    assertRefused("not supported", () -> EclipseFluidReadWrite.read(file));
    assertRefused("not supported", () -> EclipseFluidReadWrite.read(file, new String[] {"a"}));
    assertRefused("not supported", () -> EclipseFluidReadWrite.readForProcess(file));
    assertRefused("not supported", () -> EclipseFluidReadWrite.readE300File(file));
  }

  /**
   * A keyword that does not match the numbers, no keyword above FIELD numbers, and two keywords are refused.
   *
   * @throws IOException if a deck cannot be written
   */
  @Test
  void wrongOrContradictoryUnitKeywordsAreRefused() throws IOException {
    String fieldAsMetric = write("a.e300", deck("METRIC", FIELD_NUMBERS, ""));
    assertRefused("TCRIT of methane", () -> EclipseFluidReadWrite.read(fieldAsMetric));
    assertRefused("TCRIT of methane", () -> EclipseFluidReadWrite.read(fieldAsMetric, new String[] {"a"}));
    String metricAsField = write("b.e300", deck("FIELD", METRIC_NUMBERS, ""));
    assertRefused("TCRIT of methane", () -> EclipseFluidReadWrite.read(metricAsField));
    String undeclared = write("c.e300", deck("", FIELD_NUMBERS, ""));
    assertRefused("TCRIT of methane", () -> EclipseFluidReadWrite.read(undeclared));
    String both = write("d.e300", deck("METRIC\nFIELD", FIELD_NUMBERS, ""));
    assertRefused("both METRIC and FIELD", () -> EclipseFluidReadWrite.read(both));
    String[] psiaPressures = METRIC_NUMBERS.clone();
    psiaPressures[1] = FIELD_NUMBERS[1];
    String mixed = write("e.e300", deck("METRIC", psiaPressures, ""));
    assertRefused("PCRIT of methane", () -> EclipseFluidReadWrite.read(mixed));
  }

  /**
   * A deck without a keyword stays metric, comments after the keyword are allowed and tuned values are kept.
   *
   * @throws IOException if a deck cannot be written
   */
  @Test
  void validDeclarationsAndTunedValuesAreAccepted() throws IOException {
    SystemInterface undeclared = EclipseFluidReadWrite.read(write("a.e300", deck("", METRIC_NUMBERS, "")));
    assertEquals(190.56, undeclared.getComponent(0).getTC(), 1.0e-9);
    SystemInterface commented = EclipseFluidReadWrite
        .read(write("b.e300", deck("-- LAB\nFIELD STUDY A\nFIELD -- R, psia", FIELD_NUMBERS, "")));
    assertEquals(190.56, commented.getComponent(0).getTC(), 0.01);
    String[] tuned = METRIC_NUMBERS.clone();
    tuned[0] = "171.5 679.5 900.0";
    SystemInterface tunedFluid = EclipseFluidReadWrite.read(write("c.e300", deck("METRIC", tuned, "")));
    assertEquals(171.5, tunedFluid.getComponent(0).getTC(), 1.0e-9);
    assertEquals(679.5, tunedFluid.getComponent(1).getTC(), 1.0e-9);
  }

  /**
   * Checks that a read fails with a message that names the cause.
   *
   * @param cause text expected in the message
   * @param read read to run
   */
  private static void assertRefused(String cause, org.junit.jupiter.api.function.Executable read) {
    IllegalArgumentException error = assertThrows(IllegalArgumentException.class, read);
    assertTrue(error.getMessage().contains(cause), error.getMessage());
  }
}
