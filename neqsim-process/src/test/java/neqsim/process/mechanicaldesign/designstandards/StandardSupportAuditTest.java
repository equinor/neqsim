package neqsim.process.mechanicaldesign.designstandards;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Tests the published implementation evidence for catalogued design standards. */
class StandardSupportAuditTest {
  private static final String MATRIX_BEGIN = "<!-- BEGIN GENERATED STANDARD SUPPORT MATRIX -->";
  private static final String MATRIX_END = "<!-- END GENERATED STANDARD SUPPORT MATRIX -->";

  @Test
  void testEveryStandardHasSupportInformation() {
    List<StandardSupport> support = StandardSupportAudit.getAllSupport();

    assertEquals(StandardType.values().length, support.size());
    for (int index = 0; index < StandardType.values().length; index++) {
      assertEquals(StandardType.values()[index], support.get(index).getStandardType());
    }
  }

  @Test
  void testEvidenceLevelsExposeCurrentImplementationBoundary() {
    StandardSupport pumpSupport = StandardSupportAudit.getSupport(StandardType.API_610);
    assertEquals(StandardSupportLevel.SCREENING, pumpSupport.getSupportLevel());
    assertEquals("DesignStandard", pumpSupport.getRegistryImplementation());
    assertEquals("PumpApi610DesignKernel", pumpSupport.getCalculationImplementation());
    assertTrue(pumpSupport.isRegistryConnected());

    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.API_660).getSupportLevel());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.API_650).getSupportLevel());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.API_521).getSupportLevel());
    assertEquals("Api521ReliefDesignKernel",
        StandardSupportAudit.getSupport(StandardType.API_521).getCalculationImplementation());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.API_526).getSupportLevel());
    assertEquals("Api526OrificeSelectionKernel",
        StandardSupportAudit.getSupport(StandardType.API_526).getCalculationImplementation());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.ASME_VIII_DIV1).getSupportLevel());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.API_12J).getSupportLevel());
    assertEquals("Api617CompressorDesignKernel",
        StandardSupportAudit.getSupport(StandardType.API_617).getCalculationImplementation());
    assertEquals("Api12JSeparatorDesignKernel",
        StandardSupportAudit.getSupport(StandardType.API_12J).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.API_12J).isRegistryConnected());
    assertEquals("NorsokM506CorrosionDesignKernel",
        StandardSupportAudit.getSupport(StandardType.NORSOK_M_506).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.NORSOK_M_506).isRegistryConnected());
    assertEquals(StandardSupportLevel.CATALOGUED,
        StandardSupportAudit.getSupport(StandardType.ISO_5167_1).getSupportLevel());
    assertEquals("Iso5167OrificeMeteringKernel",
        StandardSupportAudit.getSupport(StandardType.ISO_5167_2).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.ISO_5167_2).isRegistryConnected());
    assertEquals("DnvRpC203FatigueDesignKernel",
        StandardSupportAudit.getSupport(StandardType.DNV_RP_C203).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.DNV_RP_C203).isRegistryConnected());
    assertEquals("DnvRpF105FreeSpanScreeningKernel",
        StandardSupportAudit.getSupport(StandardType.DNV_RP_F105).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.DNV_RP_F105).isRegistryConnected());
    assertEquals("DnvRpF101CorrodedPipelineScreeningKernel",
        StandardSupportAudit.getSupport(StandardType.DNV_RP_F101).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.DNV_RP_F101).isRegistryConnected());
    assertEquals("DnvRpF104Co2PipelineEnvelopeScreeningKernel",
        StandardSupportAudit.getSupport(StandardType.DNV_RP_F104).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.DNV_RP_F104).isRegistryConnected());
    assertEquals("DnvRpF110GlobalBucklingResponseScreeningKernel",
        StandardSupportAudit.getSupport(StandardType.DNV_RP_F110).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.DNV_RP_F110).isRegistryConnected());
    assertEquals("DnvRpF114PipeSoilInteractionScreeningKernel",
        StandardSupportAudit.getSupport(StandardType.DNV_RP_F114).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.DNV_RP_F114).isRegistryConnected());
    assertEquals("Api2000TankVentingScreeningKernel",
        StandardSupportAudit.getSupport(StandardType.API_2000).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.API_2000).isRegistryConnected());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.ASME_B31_4).getSupportLevel());
    assertEquals("AsmeB314PipelineDesignKernel",
        StandardSupportAudit.getSupport(StandardType.ASME_B31_4).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.ASME_B31_4).isRegistryConnected());
    assertEquals(StandardSupportLevel.SCREENING,
        StandardSupportAudit.getSupport(StandardType.ASME_B31_8).getSupportLevel());
    assertEquals("AsmeB318PipelineDesignKernel",
        StandardSupportAudit.getSupport(StandardType.ASME_B31_8).getCalculationImplementation());
    assertTrue(StandardSupportAudit.getSupport(StandardType.ASME_B31_8).isRegistryConnected());
    assertTrue(StandardSupportAudit.getSupport(StandardType.ASME_B31_8).getLimitation()
        .contains("licensed factor-table verification"));
    assertFalse(StandardSupportAudit.getSupport(StandardType.API_660).isRegistryConnected());
    assertTrue(StandardSupportAudit.getSupport(StandardType.API_660).getCalculationImplementation()
        .startsWith("StandardRequirementPackRegistry"));
  }

  @Test
  void testFactoryMappingCanBeInspectedWithoutCreatingStandard() {
    assertEquals(PressureVesselDesignStandard.class,
        StandardRegistry.getMappedImplementationClass(StandardType.ASME_VIII_DIV1));
    assertEquals(SeparatorDesignStandard.class, StandardRegistry.getMappedImplementationClass(StandardType.API_12J));
    assertEquals(DesignStandard.class, StandardRegistry.getMappedImplementationClass(StandardType.API_610));
    assertEquals(DesignStandard.class, StandardRegistry.getMappedImplementationClass(StandardType.API_660));
    assertEquals(ValveDesignStandard.class, StandardRegistry.getMappedImplementationClass(StandardType.API_521));
    assertEquals(ValveDesignStandard.class, StandardRegistry.getMappedImplementationClass(StandardType.API_526));
    assertThrows(IllegalArgumentException.class, () -> StandardRegistry.getMappedImplementationClass(null));
  }

  @Test
  void testNullStandardIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> StandardSupportAudit.getSupport(null));
  }

  @Test
  void testGeneratedMatrixContainsEveryStandard() {
    String table = StandardSupportAudit.generateMarkdownTable();

    for (StandardType standardType : StandardType.values()) {
      assertTrue(table.contains("| " + standardType.getCode() + " |"));
    }
  }

  @Test
  void testLineEndingNormalization() {
    assertEquals("header\nrow\n", normalizeLineEndings("header\r\nrow\r"));
  }

  @Test
  @Tag("documentation")
  void testPublishedMatrixMatchesGeneratedAudit() throws IOException {
    Path documentation = Paths.get("docs", "process", "mechanical_design_standards.md");
    String contents = new String(Files.readAllBytes(documentation), StandardCharsets.UTF_8);
    int begin = contents.indexOf(MATRIX_BEGIN);
    int end = contents.indexOf(MATRIX_END);

    assertTrue(begin >= 0, "Generated matrix start marker is missing");
    assertTrue(end > begin, "Generated matrix end marker is missing");

    String published = normalizeLineEndings(contents.substring(begin + MATRIX_BEGIN.length(), end)).trim();
    String generated = normalizeLineEndings(StandardSupportAudit.generateMarkdownTable()).trim();
    assertEquals(generated, published);
  }

  private static String normalizeLineEndings(String value) {
    return value.replace("\r\n", "\n").replace('\r', '\n');
  }
}
