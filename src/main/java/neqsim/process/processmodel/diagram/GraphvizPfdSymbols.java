package neqsim.process.processmodel.diagram;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import neqsim.process.equipment.ProcessEquipmentInterface;
import neqsim.process.processmodel.diagram.NativeEngineeringDiagramRenderer.Command;
import neqsim.process.processmodel.diagram.NativeEngineeringDiagramRenderer.Page;
import neqsim.process.processmodel.diagram.ProfessionalPidSymbolLibrary.Family;

/**
 * Bridges Graphviz layout to the native vector catalogue. DOT retains short equipment codes as a portable fallback.
 *
 * @author NeqSim
 * @version 1.0
 */
final class GraphvizPfdSymbols {
  // Match only our marked node's first ellipse and code. Keep the title, external label and edge geometry intact.
  private static final Pattern SYMBOL = Pattern.compile("(<g [^>]*class=\"node pfd_([A-Z_]+)\"[^>]*>\\s*"
      + "<title>[^<]*</title>\\s*)<ellipse [^>]*cx=\"([-0-9.]+)\" cy=\"([-0-9.]+)\""
      + " rx=\"([0-9.]+)\" ry=\"([0-9.]+)\"\\s*/>\\s*<text [^>]*>[A-Z]+</text>"
      + "(\\s*<text text-anchor=\"middle\" x=\")[-0-9.]+\" y=\"[-0-9.]+\"");

  /** Prevents construction. */
  private GraphvizPfdSymbols() {
  }

  /**
   * Reserves a fixed footprint independent of tag length.
   *
   * @param equipment source unit
   * @param label DOT-escaped equipment label
   * @return DOT attributes or an empty string for an unsupported unit
   */
  static String attributes(ProcessEquipmentInterface equipment, String label) {
    Family family = ProfessionalPidSymbolLibrary.family(equipment);
    String code;
    int width = 44;
    int height = 44;
    switch (family) {
    case VERTICAL_VESSEL:
      code = "V";
      height = 80;
      break;
    case HORIZONTAL_VESSEL:
      code = "V";
      width = 80;
      break;
    case COMPRESSOR:
      code = "K";
      break;
    case PUMP:
      code = "P";
      break;
    case HEAT_EXCHANGER:
      code = "E";
      break;
    case CHECK_VALVE:
    case CONTROL_VALVE:
    case SHUTDOWN_VALVE:
      code = "VLV";
      width = 36;
      height = 48;
      break;
    default:
      return "";
    }
    return "shape=ellipse, fixedsize=true, class=\"pfd_" + family + "\", width=" + width / 72.0 + ", height="
        + height / 72.0 + ", label=\"" + code + "\", xlabel=\"" + label + "\"";
  }

  /**
   * Inserts the catalogue geometry into Graphviz's local coordinate system, preserving unrecognised output.
   *
   * @param svg Graphviz SVG document
   * @return self-contained diagram
   */
  static String decorate(String svg) {
    Matcher match = SYMBOL.matcher(svg);
    StringBuffer result = new StringBuffer();
    while (match.find()) {
      Family family = Family.valueOf(match.group(2));
      double width = Double.parseDouble(match.group(5));
      double radius = Double.parseDouble(match.group(6));
      double height = radius;
      // Leave clearance for the actuator above the inline valve body.
      if (family == Family.CONTROL_VALVE || family == Family.SHUTDOWN_VALVE || family == Family.CHECK_VALVE) {
        height = 12;
      }
      Page page = new Page("pfd", width, height);
      ProfessionalPidSymbolLibrary.draw(page, family, 0, 0, width, height, "");
      StringBuilder group = new StringBuilder(match.group(1));
      group.append("<g transform=\"translate(").append(match.group(3)).append(' ').append(match.group(4))
          .append(") scale(2)\" stroke-linejoin=\"round\">");
      for (Command command : page.commands) {
        group.append(command.toSvg());
      }
      // Centre the equipment tag under the symbol rather than beside the upstream stream data.
      double baseline = Double.parseDouble(match.group(4)) + radius + 13;
      group.append("</g>").append(match.group(7)).append(match.group(3)).append("\" y=\"").append(baseline).append('"');
      match.appendReplacement(result, Matcher.quoteReplacement(group.toString()));
    }
    return match.appendTail(result).toString();
  }
}
