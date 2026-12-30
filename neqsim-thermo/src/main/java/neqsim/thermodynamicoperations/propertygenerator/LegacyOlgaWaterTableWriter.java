package neqsim.thermodynamicoperations.propertygenerator;

import java.io.IOException;
import java.io.Writer;
import java.util.function.Consumer;
import neqsim.thermodynamicoperations.propertygenerator.LegacyOlgaWaterTableSupport.Property;

/**
 * Writes the fixed-format OLGA water table header and property blocks. Generators retain control over the destination,
 * logging and error handling of their public writers.
 *
 * @author NeqSim
 * @version 1.0
 */
final class LegacyOlgaWaterTableWriter {
  private static final int VALUES_PER_LINE = 5;

  /** Prevents instantiation. */
  private LegacyOlgaWaterTableWriter() {
  }

  /**
   * Writes the grid sizes, water fraction, axes and saturation curves.
   *
   * @param writer output for the legacy table
   * @param pressures pressure axis, defining the number of pressure points
   * @param secondAxis temperature or enthalpy axis, defining the number of points on the second axis
   * @param waterMassFraction total feed water mass fraction
   * @param pressuresPa pressures in Pa
   * @param secondAxisValues temperatures in Celsius or enthalpy values
   * @param bubblePressuresPa bubble pressures in Pa
   * @param dewPressuresPa dew pressures in Pa
   * @throws IOException if writing fails
   */
  static void writeHeader(Writer writer, double[] pressures, double[] secondAxis, double waterMassFraction,
      double[] pressuresPa, double[] secondAxisValues, double[] bubblePressuresPa, double[] dewPressuresPa)
      throws IOException {
    writer.write("'WATER-OPTION ENTROPY NONEQ '\n");
    writer.write(pressures.length + "   " + secondAxis.length + "    " + waterMassFraction + "\n");
    writeValues(writer, pressuresPa, pressures.length);
    writeValues(writer, secondAxisValues, secondAxis.length);
    writeValues(writer, bubblePressuresPa, secondAxis.length);
    writeValues(writer, dewPressuresPa, secondAxis.length);
  }

  /**
   * Writes all 29 blocks in the fixed legacy order, with fixed headings.
   *
   * @param writer output for the legacy table
   * @param pressureCount number of pressure rows per block
   * @param axisCount number of values per pressure row
   * @param props values indexed by property, pressure and temperature or enthalpy
   * @throws IOException if writing fails
   */
  static void writeOrderedProperties(Writer writer, int pressureCount, int axisCount, double[][][] props)
      throws IOException {
    for (Property column : Property.values()) {
      writer.write(column.label + " (" + column.unit + ")\n");
      writePropertyRows(writer, pressureCount, axisCount, props, column.index);
    }
  }

  /**
   * Writes populated blocks in array order, using the labels assigned during generation.
   *
   * @param writer output for the legacy table
   * @param pressureCount number of pressure rows per block
   * @param axisCount number of values per pressure row
   * @param props values indexed by property, pressure and temperature or enthalpy
   * @param propertyCount number of property slots to check for a heading
   * @param names per-slot labels, null for unwritten properties
   * @param units per-slot units
   * @param onProperty receives the label before each block is written, for optional logging
   * @throws IOException if writing fails
   */
  static void writeIndexedProperties(Writer writer, int pressureCount, int axisCount, double[][][] props,
      int propertyCount, String[] names, String[] units, Consumer<String> onProperty) throws IOException {
    for (int k = 0; k < propertyCount; k++) {
      if (names[k] == null) {
        continue;
      }
      onProperty.accept(names[k]);
      writer.write(names[k] + " (" + units[k] + ")\n");
      writePropertyRows(writer, pressureCount, axisCount, props, k);
    }
  }

  /**
   * Writes the rows of one property block, restarting the line count for each pressure.
   *
   * @param writer output for the legacy table
   * @param pressureCount number of pressure rows
   * @param axisCount number of values per pressure row
   * @param props values indexed by property, pressure and temperature or enthalpy
   * @param property slot of the property to write
   * @throws IOException if writing fails
   */
  private static void writePropertyRows(Writer writer, int pressureCount, int axisCount, double[][][] props,
      int property) throws IOException {
    for (int i = 0; i < pressureCount; i++) {
      double[] row = axisCount == 0 ? null : props[property][i];
      writeValues(writer, row, axisCount);
    }
  }

  /**
   * Writes one axis or pressure row with the original whitespace and numeric formatting.
   *
   * @param writer output for the legacy table
   * @param values values to write
   * @param count number of values from the corresponding grid axis
   * @throws IOException if writing fails
   */
  private static void writeValues(Writer writer, double[] values, int count) throws IOException {
    for (int i = 0; i < count; i++) {
      if (i > 0 && i % VALUES_PER_LINE == 0) {
        writer.write("\n");
      }
      writer.write(values[i] + "    ");
    }
    writer.write("\n");
  }
}
