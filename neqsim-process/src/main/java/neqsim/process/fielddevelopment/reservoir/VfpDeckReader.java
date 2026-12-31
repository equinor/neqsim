package neqsim.process.fielddevelopment.reservoir;

import java.util.ArrayList;
import java.util.List;

/**
 * Legacy VFP reader retained for existing clients.
 *
 * @author ESOL
 * @version 1.0
 */
public final class VfpDeckReader {
  /**
   * Legacy parsed table. Its collections and arrays remain mutable for compatibility.
   *
   * @author ESOL
   * @version 1.0
   */
  public static final class ParsedTable {
    private boolean injection;
    private int tableNumber;
    private double datumDepth;
    private final List<String> definitions = new ArrayList<String>();
    private double[][] axes;
    private double[][][][][] bhp;

    /** Creates an empty parsed table, as supported by the original API. */
    public ParsedTable() {
    }

    /**
     * Tells whether the table is an injection table.
     *
     * @return true for VFPINJ
     */
    public boolean isInjection() {
      return injection;
    }

    /**
     * Gets the table number.
     *
     * @return table number
     */
    public int getTableNumber() {
      return tableNumber;
    }

    /**
     * Gets the datum depth.
     *
     * @return datum depth in deck units
     */
    public double getDatumDepth() {
      return datumDepth;
    }

    /**
     * Gets the mutable header definitions.
     *
     * @return definition strings
     */
    public List<String> getDefinitions() {
      return definitions;
    }

    /**
     * Gets the mutable axes.
     *
     * @return axes in deck units
     */
    public double[][] getAxes() {
      return axes;
    }

    /**
     * Gets the mutable pressure array.
     *
     * @return pressures in deck units
     */
    public double[][][][][] getBhp() {
      return bhp;
    }
  }

  /** Utility class; not instantiable. */
  private VfpDeckReader() {
  }

  /**
   * Parses the first VFP table in a deck.
   *
   * @param text deck text
   * @return legacy parsed table
   * @throws IllegalArgumentException if no keyword is found or the records are inconsistent
   */
  public static ParsedTable parse(String text) {
    neqsim.process.equipment.pipeline.VfpDeckReader.ParsedTable source = neqsim.process.equipment.pipeline.VfpDeckReader
        .parse(text);
    ParsedTable result = new ParsedTable();
    result.injection = source.isInjection();
    result.tableNumber = source.getTableNumber();
    result.datumDepth = source.getDatumDepth();
    result.definitions.addAll(source.getDefinitions());
    result.axes = source.getAxes();
    result.bhp = source.getBhp();
    return result;
  }
}
