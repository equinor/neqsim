package neqsim.util.serialization;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.thoughtworks.xstream.security.AbstractSecurityException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies that {@link NeqSimXtream} refuses to instantiate types outside the NeqSim model graph.
 *
 * <p>
 * A .neqsim file is exchanged like a document, so opening one must never be equivalent to running an executable the
 * sender supplied. XStream's type-permission list is the only control that enforces this; these tests fail if that list
 * stops restricting types (CWE-502).
 * </p>
 *
 * @author NeqSim contributors
 * @version 1.0
 */
class NeqSimXtreamDeserializationSecurityTest {
  /**
   * Builds a .neqsim container holding the supplied XStream document.
   *
   * <p>
   * The metadata entry is deliberately omitted, which is what {@code NeqSimXtream.LoadReport.isLegacyFormat()} keys on,
   * so the legacy repair path is exercised as well.
   * </p>
   *
   * @param directory the directory to write into
   * @param processXml the document to store as the process entry
   * @return the written file
   * @throws IOException if the file cannot be written
   */
  private static File writeContainer(File directory, String processXml) throws IOException {
    File file = new File(directory, "crafted.neqsim");
    ZipOutputStream zout = new ZipOutputStream(new FileOutputStream(file));
    try {
      zout.putNextEntry(new ZipEntry(NeqSimXtream.PROCESS_ENTRY));
      Writer writer = new OutputStreamWriter(zout, "UTF-8");
      writer.write(processXml);
      writer.flush();
      zout.closeEntry();
    } finally {
      zout.close();
    }
    return file;
  }

  /**
   * Builds the command element list for a marker-creating shell command.
   *
   * @param marker the file the command would create if it ran
   * @return the XStream command elements
   */
  private static String markerCommand(File marker) {
    String path = marker.getAbsolutePath().replace("&", "&amp;").replace("<", "&lt;");
    if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
      return "<string>cmd</string><string>/c</string><string>type nul &gt; \"" + path + "\"</string>";
    }
    return "<string>/bin/sh</string><string>-c</string><string>touch '" + path + "'</string>";
  }

  /**
   * Asserts that loading the container is refused by the type allowlist and that no command ran.
   *
   * <p>
   * {@code ProcessBuilder.start()} returns before the launched program finishes, so the marker is polled for a short
   * while; checking it once immediately would let a successful exploit pass unnoticed.
   * </p>
   *
   * @param container the crafted .neqsim file
   * @param marker the file the command would create if it ran
   * @throws InterruptedException if interrupted while waiting for the marker
   */
  private static void assertRefusedWithoutExecution(final File container, File marker) throws InterruptedException {
    IOException refused = assertThrows(IOException.class, new Executable() {
      @Override
      public void execute() throws Throwable {
        NeqSimXtream.openNeqsim(container.getAbsolutePath());
      }
    }, "A crafted proxy document must be refused, not deserialized");
    assertTrue(refused.getCause() instanceof AbstractSecurityException,
        "The document must be refused by the type allowlist before instantiation, but failed with: " + refused);

    for (int i = 0; i < 20 && !marker.exists(); i++) {
      Thread.sleep(50);
    }
    assertFalse(marker.exists(), "Deserializing a crafted .neqsim file executed an external command (CWE-502)");
  }

  /**
   * A crafted dynamic proxy bound to a commons-lang3 invocation handler must not execute a command.
   *
   * <p>
   * commons-lang3 is a direct NeqSim dependency and loads in the unnamed module, so no {@code --add-opens} setting
   * governs whether its private fields can be populated. Only the type permission list stands between a crafted file
   * and {@code ProcessBuilder.start()}.
   * </p>
   *
   * @param tempDir a per-test scratch directory
   * @throws IOException if the crafted container cannot be written
   * @throws InterruptedException if interrupted while waiting for the marker
   */
  @Test
  void commonsLangInvocationHandlerMustBeRejected(@TempDir File tempDir) throws IOException, InterruptedException {
    File marker = new File(tempDir, "executed.marker");
    String xml = "<sorted-set>\n  <string>aaa</string>\n  <dynamic-proxy>\n"
        + "    <interface>java.lang.Comparable</interface>\n" + "    <handler class=\"org.apache.commons.lang3.event."
        + "EventUtils$EventBindingInvocationHandler\">\n"
        + "      <target class=\"java.lang.ProcessBuilder\">\n        <command>" + markerCommand(marker)
        + "</command>\n      </target>\n" + "      <methodName>start</methodName>\n"
        + "      <eventTypes class=\"java.util.HashSet\"/>\n" + "    </handler>\n  </dynamic-proxy>\n</sorted-set>\n";
    assertRefusedWithoutExecution(writeContainer(tempDir, xml), marker);
  }

  /**
   * The legacy {@code java.beans.EventHandler} gadget must not execute a command either.
   *
   * <p>
   * This gadget needs {@code java.desktop/java.beans} to be open, which is the case on Java 8, the platform this
   * project targets. The assertion must hold on every platform regardless.
   * </p>
   *
   * @param tempDir a per-test scratch directory
   * @throws IOException if the crafted container cannot be written
   * @throws InterruptedException if interrupted while waiting for the marker
   */
  @Test
  void beansEventHandlerGadgetMustBeRejected(@TempDir File tempDir) throws IOException, InterruptedException {
    File marker = new File(tempDir, "executed.marker");
    String xml = "<sorted-set>\n  <string>aaa</string>\n  <dynamic-proxy>\n"
        + "    <interface>java.lang.Comparable</interface>\n" + "    <handler class=\"java.beans.EventHandler\">\n"
        + "      <target class=\"java.lang.ProcessBuilder\">\n        <command>" + markerCommand(marker)
        + "</command>\n      </target>\n" + "      <action>start</action>\n"
        + "    </handler>\n  </dynamic-proxy>\n</sorted-set>\n";
    assertRefusedWithoutExecution(writeContainer(tempDir, xml), marker);
  }
}
