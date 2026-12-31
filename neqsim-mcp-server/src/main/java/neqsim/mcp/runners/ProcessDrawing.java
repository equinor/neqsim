package neqsim.mcp.runners;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neqsim.process.processmodel.diagram.DrawioPfdExporter;

/**
 * Checks every process sheet before returning a strict drawing or an explicitly requested review copy.
 *
 * @author Even Solbraa
 * @version 1.0
 */
final class ProcessDrawing {
  /**
   * Prevents instantiation of this utility class.
   */
  private ProcessDrawing() {
  }

  /**
   * Checks the final solved model's process sheets. Tabular data is available in the process report.
   *
   * @param exporter exporter bound to the already calculated process or process model
   * @param solved whether the process completed its solution
   * @param allowWarnings whether to return a marked review copy for warning-only layouts
   * @return layout verdict, diagnostics and any eligible compressed drawing
   */
  static JsonObject export(DrawioPfdExporter exporter, boolean solved, boolean allowWarnings) {
    JsonObject response = new JsonObject();
    response.addProperty("status", "UNAVAILABLE");
    if (!solved) {
      response.addProperty("message", "The process must be run and converged before drawing export.");
      return response;
    }
    try (InputStream checker = ProcessDrawing.class.getResourceAsStream("/neqsim/mcp/pfd_layout_check.py")) {
      if (checker == null) {
        response.addProperty("message", "The MCP server layout checker is missing.");
        return response;
      }
      Path directory = Files.createTempDirectory("neqsim-pfd-");
      try {
        Path script = directory.resolve("pfd_layout_check.py");
        Files.copy(checker, script);
        return checkAndEncode(exporter, directory, allowWarnings);
      } finally {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
          for (Path file : files) {
            Files.deleteIfExists(file);
          }
        }
        Files.deleteIfExists(directory);
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      response.addProperty("message", "Layout check interrupted.");
    } catch (IOException | RuntimeException failed) {
      response.addProperty("message", "Layout export or check failed. Verify Python 3 is available on the server.");
    }
    return response;
  }

  /**
   * Runs the canonical layout check on the geometry of every returned diagram.
   *
   * @param exporter exporter for the live process
   * @param directory private working directory containing the trusted checker
   * @param allowWarnings whether to distinguish warning-only reports from failed checks
   * @return per-sheet results and optional diagram
   * @throws IOException if local checking or serialization fails
   * @throws InterruptedException if interrupted waiting for the checker
   */
  private static JsonObject checkAndEncode(DrawioPfdExporter exporter, Path directory, boolean allowWarnings)
      throws IOException, InterruptedException {
    String xml = exporter.setSelfCheck(true).setIncludeOverview(false).setIncludeStreamTables(false).toXml();
    List<Path> specs = exporter.exportLayoutSpecs(directory, "process");
    if (specs.isEmpty()) {
      throw new IOException("No process sheets to check");
    }
    String python = System.getProperty("neqsim.mcp.pfdPython", "python3");
    // The packaged checker returns 0 for PASS, 1 for WARN and 2 for FAIL. Its strict mode
    // maps WARN to 2 as well. Only the explicit review path requests distinct exit codes.
    ProcessBuilder command = new ProcessBuilder(python, "-I", "pfd_layout_check.py", "process-*.layout.json", "--quiet",
        "--json", "review.json");
    if (!allowWarnings) {
      command.command().add("--strict");
    }
    Process child = command.directory(directory.toFile()).redirectErrorStream(true)
        .redirectOutput(directory.resolve("checker.log").toFile()).start();
    int exit;
    try {
      if (!child.waitFor(60, TimeUnit.SECONDS)) {
        throw new IOException("Layout checker timeout");
      }
      exit = child.exitValue();
    } finally {
      child.destroyForcibly();
    }
    JsonArray sheets = new JsonArray();
    try (Reader reader = Files.newBufferedReader(directory.resolve("review.json"), StandardCharsets.UTF_8)) {
      JsonElement checked = JsonParser.parseReader(reader);
      if (checked.isJsonArray()) {
        sheets = checked.getAsJsonArray();
      } else {
        sheets.add(checked);
      }
    }
    boolean complete = sheets.size() == specs.size() && exporter.getWarnings().isEmpty();
    boolean checkerWarning = false;
    boolean valid = true;
    JsonArray results = new JsonArray();
    for (JsonElement entry : sheets) {
      JsonObject checked = entry.getAsJsonObject();
      JsonObject row = new JsonObject();
      row.add("name", checked.get("name"));
      row.add("status", checked.get("status"));
      row.add("counts", checked.get("counts"));
      String status = checked.get("status").getAsString();
      JsonObject counts = checked.getAsJsonObject("counts");
      int warnings = counts.get("WARN").getAsInt();
      valid &= counts.get("ERROR").getAsInt() == 0
          && (("PASS".equals(status) && warnings == 0) || ("WARN".equals(status) && warnings > 0));
      checkerWarning |= "WARN".equals(status);
      if (!"PASS".equals(status)) {
        row.add("findings", checked.get("findings"));
      }
      results.add(row);
    }
    JsonObject response = new JsonObject();
    boolean passed = complete && valid && exit == 0 && !checkerWarning && !exporter.hasLayoutDefects();
    boolean review = allowWarnings && !passed && complete && valid && exit == (checkerWarning ? 1 : 0)
        && !exporter.hasBlockingLayoutDefects();
    response.addProperty("status", passed ? "PASS" : review ? "WARN" : "FAIL");
    response.add("sheets", results);
    Gson gson = new Gson();
    response.add("nativeReview", gson.toJsonTree(exporter.getQualityReport()));
    response.add("warnings", gson.toJsonTree(exporter.getWarnings()));
    if (review) {
      response.addProperty("reviewOnly", true);
      response.addProperty("message",
          "Review copy only. Resolve layout warnings and rerun strict review before issue.");
    }
    if (passed || review) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
        gzip.write(xml.getBytes(StandardCharsets.UTF_8));
      }
      response.addProperty("fileName", review ? "process-review.drawio" : "process.drawio");
      response.addProperty("encoding", "gzip+base64");
      response.addProperty("content", Base64.getEncoder().encodeToString(bytes.toByteArray()));
    }
    return response;
  }
}
