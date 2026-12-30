package neqsim.mcp.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Small XY chart that is written as SVG, with several series, rounded axis values, limit lines and points.
 *
 * <p>
 * The colors can be told apart by color-blind readers, and each series also has its own line pattern for black and
 * white print.
 * </p>
 *
 * @author NeqSim development team
 * @version 1.0
 */
public final class SvgChart {
  /** Width of the picture. */
  private static final int WIDTH = 720;

  /** Height of the plot area. */
  private static final int PLOT_HEIGHT = 320;

  /** Left edge of the plot area. */
  private static final int LEFT = 80;

  /** Right edge of the plot area. */
  private static final int RIGHT = WIDTH - 25;

  /** Top edge of the plot area. */
  private static final int TOP = 45;

  /** Colors of the series (Okabe and Ito). */
  private static final String[] COLORS = {"#0072B2", "#D55E00", "#009E73", "#CC79A7", "#56B4E9", "#E69F00", "#000000"};

  /** Line patterns of the series. */
  private static final String[] PATTERNS = {"none", "8,4", "3,3", "10,3,2,3", "14,4", "2,5", "6,2"};

  /** Chart title. */
  private final String title;

  /** Title of the horizontal axis. */
  private final String xLabel;

  /** Title of the vertical axis. */
  private final String yLabel;

  /** Line series. */
  private final List<Series> lines = new ArrayList<>();

  /** Single points. */
  private final List<Series> points = new ArrayList<>();

  /** Limit lines. */
  private final List<Series> limits = new ArrayList<>();

  /** Text below the chart. */
  private String footer = "";

  /**
   * Creates a chart.
   *
   * @param title chart title
   * @param xLabel title of the horizontal axis, with unit
   * @param yLabel title of the vertical axis, with unit
   */
  public SvgChart(String title, String xLabel, String yLabel) {
    this.title = title;
    this.xLabel = xLabel;
    this.yLabel = yLabel;
  }

  /**
   * Adds a line. Non-finite coordinate pairs mark gaps rather than interpolated segments.
   *
   * @param name name in the legend
   * @param x horizontal values
   * @param y vertical values
   */
  public void addLine(String name, double[] x, double[] y) {
    if (x.length != y.length) {
      throw new IllegalArgumentException(
          "Series " + name + " has " + x.length + " x values and " + y.length + " y values");
    }
    Series series = new Series(name);
    boolean hasFinitePair = false;
    for (int i = 0; i < x.length; i++) {
      double[] pair = {x[i], y[i]};
      series.values.add(pair);
      hasFinitePair |= finitePair(pair);
    }
    if (hasFinitePair) {
      lines.add(series);
    }
  }

  /**
   * Adds a point.
   *
   * @param name name in the legend
   * @param x horizontal value
   * @param y vertical value
   */
  public void addPoint(String name, double x, double y) {
    if (!Double.isFinite(x) || !Double.isFinite(y)) {
      throw new IllegalArgumentException("Point " + name + " needs finite coordinates");
    }
    Series series = new Series(name);
    series.values.add(new double[] {x, y});
    points.add(series);
  }

  /**
   * Adds a limit line across the chart.
   *
   * @param name text at the line
   * @param axis axis that has the value, "x" or "y"
   * @param value position on the axis
   */
  public void addLimit(String name, String axis, double value) {
    if (!"x".equals(axis) && !"y".equals(axis)) {
      throw new IllegalArgumentException("Limit " + name + " needs axis x or y, not " + axis);
    }
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Limit " + name + " needs a finite value");
    }
    Series series = new Series(name);
    series.values.add("x".equals(axis) ? new double[] {value, Double.NaN} : new double[] {Double.NaN, value});
    limits.add(series);
  }

  /**
   * Sets the text below the chart, for example model and version.
   *
   * @param text footer text
   */
  public void setFooter(String text) {
    footer = text;
  }

  /**
   * Checks for content.
   *
   * @return true when there is no line and no point
   */
  public boolean isEmpty() {
    return lines.isEmpty() && points.isEmpty();
  }

  /**
   * Writes the chart.
   *
   * @return SVG text
   */
  public String toSvg() {
    double[] xTicks = ticks(range(0));
    double[] yTicks = ticks(range(1));
    int bottom = TOP + PLOT_HEIGHT;
    int entries = lines.size() + points.size();
    int legendRows = entries < 2 && points.isEmpty() ? 0 : (entries + 2) / 3;
    int height = bottom + 50 + 18 * legendRows + (footer.isEmpty() ? 5 : 20);

    StringBuilder svg = new StringBuilder(4096);
    svg.append("<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 ").append(WIDTH).append(' ').append(height)
        .append("' width='").append(WIDTH).append("' height='").append(height)
        .append("' font-family='Arial, sans-serif'>\n<rect width='100%' height='100%' fill='white'/>\n");
    text(svg, WIDTH / 2.0, 24, "middle", 15, "black", title);
    for (double tick : xTicks) {
      double x = place(tick, xTicks, LEFT, RIGHT);
      line(svg, x, TOP, x, bottom, "#dddddd", "none", 1);
      text(svg, x, bottom + 16, "middle", 11, "black", format(tick, xTicks));
    }
    for (double tick : yTicks) {
      double y = place(tick, yTicks, bottom, TOP);
      line(svg, LEFT, y, RIGHT, y, "#dddddd", "none", 1);
      text(svg, LEFT - 6, y + 4, "end", 11, "black", format(tick, yTicks));
    }
    line(svg, LEFT, TOP, LEFT, bottom, "black", "none", 1.2);
    line(svg, LEFT, bottom, RIGHT, bottom, "black", "none", 1.2);
    text(svg, (LEFT + RIGHT) / 2.0, bottom + 36, "middle", 12, "black", xLabel);
    svg.append("<text transform='rotate(-90,18,").append((TOP + bottom) / 2).append(")' x='18' y='")
        .append((TOP + bottom) / 2).append("' text-anchor='middle' font-size='12'>").append(escape(yLabel))
        .append("</text>\n");

    for (Series limit : limits) {
      double[] value = limit.values.get(0);
      if (Double.isNaN(value[0])) {
        double y = place(value[1], yTicks, bottom, TOP);
        line(svg, LEFT, y, RIGHT, y, "#B00020", "7,4", 1.5);
        text(svg, RIGHT - 4, y - 5, "end", 11, "#B00020", limit.name);
      } else {
        double x = place(value[0], xTicks, LEFT, RIGHT);
        line(svg, x, TOP, x, bottom, "#B00020", "7,4", 1.5);
        text(svg, x, TOP - 5, "middle", 11, "#B00020", limit.name);
      }
    }
    for (int i = 0; i < lines.size(); i++) {
      List<double[]> values = lines.get(i).values;
      int first = 0;
      while (first < values.size()) {
        if (!finitePair(values.get(first))) {
          first++;
          continue;
        }
        int end = first + 1;
        while (end < values.size() && finitePair(values.get(end))) {
          end++;
        }
        drawSegment(svg, values.subList(first, end), i, xTicks, yTicks, bottom);
        first = end;
      }
    }
    for (int i = 0; i < points.size(); i++) {
      double[] value = points.get(i).values.get(0);
      marker(svg, i, place(value[0], xTicks, LEFT, RIGHT), place(value[1], yTicks, bottom, TOP));
    }
    if (legendRows > 0) {
      for (int i = 0; i < entries; i++) {
        double x = LEFT + (i % 3) * 210.0;
        double y = bottom + 56 + 18.0 * (i / 3);
        if (i < lines.size()) {
          line(svg, x, y - 4, x + 26, y - 4, COLORS[i % COLORS.length], PATTERNS[i % PATTERNS.length], 2);
          text(svg, x + 32, y, "start", 11, "black", lines.get(i).name);
        } else {
          marker(svg, i - lines.size(), x + 13, y - 4);
          text(svg, x + 32, y, "start", 11, "black", points.get(i - lines.size()).name);
        }
      }
    }
    if (!footer.isEmpty()) {
      text(svg, RIGHT, height - 6, "end", 9, "#555555", footer);
    }
    return svg.append("</svg>").toString();
  }

  /**
   * Returns the numeric inputs represented by the SVG, including nulls at line gaps.
   *
   * @return chart type, title, unit-bearing axis labels, line series, points and limits
   */
  public JsonObject toChartData() {
    JsonObject data = new JsonObject();
    data.addProperty("kind", "xy");
    data.addProperty("title", title);
    data.addProperty("xLabel", xLabel);
    data.addProperty("yLabel", yLabel);
    JsonArray seriesData = new JsonArray();
    for (Series item : lines) {
      JsonObject series = new JsonObject();
      series.addProperty("name", item.name);
      JsonArray x = new JsonArray();
      JsonArray y = new JsonArray();
      for (double[] pair : item.values) {
        addCoordinate(x, pair[0]);
        addCoordinate(y, pair[1]);
      }
      series.add("x", x);
      series.add("y", y);
      seriesData.add(series);
    }
    data.add("series", seriesData);
    JsonArray pointData = new JsonArray();
    for (Series item : points) {
      JsonObject point = new JsonObject();
      point.addProperty("label", item.name);
      point.addProperty("x", item.values.get(0)[0]);
      point.addProperty("y", item.values.get(0)[1]);
      pointData.add(point);
    }
    data.add("points", pointData);
    JsonArray limitData = new JsonArray();
    for (Series item : limits) {
      JsonObject limit = new JsonObject();
      double[] pair = item.values.get(0);
      boolean vertical = Double.isFinite(pair[0]);
      limit.addProperty("label", item.name);
      limit.addProperty("axis", vertical ? "x" : "y");
      limit.addProperty("value", vertical ? pair[0] : pair[1]);
      limitData.add(limit);
    }
    data.add("limits", limitData);
    return data;
  }

  /**
   * Writes a coordinate, preserving unavailable data as JSON null.
   *
   * @param coordinates series coordinate array
   * @param value coordinate
   */
  private static void addCoordinate(JsonArray coordinates, double value) {
    if (Double.isFinite(value)) {
      coordinates.add(value);
    } else {
      coordinates.add(JsonNull.INSTANCE);
    }
  }

  /**
   * Checks if both coordinates are available.
   *
   * @param pair x and y coordinates
   * @return whether the pair can be drawn
   */
  private static boolean finitePair(double[] pair) {
    return Double.isFinite(pair[0]) && Double.isFinite(pair[1]);
  }

  /**
   * Draws a contiguous finite part of a line without bridging missing data.
   *
   * @param svg text to extend
   * @param segment contiguous finite pairs
   * @param index series index
   * @param xTicks horizontal ticks
   * @param yTicks vertical ticks
   * @param bottom bottom edge of plot
   */
  private static void drawSegment(StringBuilder svg, List<double[]> segment, int index, double[] xTicks,
      double[] yTicks, int bottom) {
    String color = COLORS[index % COLORS.length];
    if (segment.size() == 1) {
      double[] pair = segment.get(0);
      svg.append("<circle class='isolated-sample' cx='").append(number(place(pair[0], xTicks, LEFT, RIGHT)))
          .append("' cy='").append(number(place(pair[1], yTicks, bottom, TOP))).append("' r='3' fill='").append(color)
          .append("'/>\n");
      return;
    }
    svg.append("<polyline fill='none' stroke='").append(color).append("' stroke-width='2' stroke-dasharray='")
        .append(PATTERNS[index % PATTERNS.length]).append("' points='");
    for (double[] pair : segment) {
      svg.append(number(place(pair[0], xTicks, LEFT, RIGHT))).append(',')
          .append(number(place(pair[1], yTicks, bottom, TOP))).append(' ');
    }
    svg.append("'/>\n");
  }

  /**
   * Finds the lowest and highest value of an axis using only drawable data and limits.
   *
   * @param axis 0 for horizontal and 1 for vertical
   * @return minimum and maximum
   */
  private double[] range(int axis) {
    double minimum = Double.POSITIVE_INFINITY;
    double maximum = Double.NEGATIVE_INFINITY;
    List<Series> all = new ArrayList<>(lines);
    all.addAll(points);
    for (Series item : all) {
      for (double[] pair : item.values) {
        if (finitePair(pair)) {
          minimum = Math.min(minimum, pair[axis]);
          maximum = Math.max(maximum, pair[axis]);
        }
      }
    }
    for (Series limit : limits) {
      double value = limit.values.get(0)[axis];
      if (Double.isFinite(value)) {
        minimum = Math.min(minimum, value);
        maximum = Math.max(maximum, value);
      }
    }
    return new double[] {minimum, maximum};
  }

  /**
   * Finds rounded axis values that cover a range.
   *
   * @param range lowest and highest value
   * @return axis values
   */
  public static double[] ticks(double[] range) {
    double low = range[0];
    double span = range[1] - low;
    if (!(span > 1.0e-12 * Math.max(1.0, Math.abs(low)))) {
      span = low == 0.0 ? 1.0 : Math.abs(low) * 0.2;
      low -= 0.5 * span;
    }
    double raw = span / 5.0;
    double power = Math.pow(10.0, Math.floor(Math.log10(raw)));
    double step = 10.0 * power;
    for (double factor : new double[] {1.0, 2.0, 2.5, 5.0}) {
      if (factor * power >= raw * (1.0 - 1.0e-9)) {
        step = factor * power;
        break;
      }
    }
    long first = (long) Math.floor(low / step + 1.0e-9);
    long last = (long) Math.ceil((low + span) / step - 1.0e-9);
    double[] values = new double[(int) (last - first) + 1];
    for (int i = 0; i < values.length; i++) {
      values[i] = (first + i) * step;
    }
    return values;
  }

  /**
   * Places a value between two edges.
   *
   * @param value value on the axis
   * @param ticks axis values
   * @param from position of the first axis value
   * @param to position of the last axis value
   * @return position in the picture
   */
  private static double place(double value, double[] ticks, double from, double to) {
    return from + (value - ticks[0]) / (ticks[ticks.length - 1] - ticks[0]) * (to - from);
  }

  /**
   * Writes an axis value with the decimals that its step needs.
   *
   * @param value axis value
   * @param ticks axis values
   * @return text
   */
  public static String format(double value, double[] ticks) {
    double step = ticks[1] - ticks[0];
    double largest = Math.max(Math.abs(ticks[0]), Math.abs(ticks[ticks.length - 1]));
    if (largest >= 1.0e7 || largest < 1.0e-4) {
      return String.format(Locale.US, "%.3g", value);
    }
    int decimals = 0;
    while (decimals < 6 && Math.abs(step * Math.pow(10, decimals) - Math.rint(step * Math.pow(10, decimals))) > 1e-6) {
      decimals++;
    }
    return String.format(Locale.US, "%." + decimals + "f", value + 0.0);
  }

  /**
   * Writes a line.
   *
   * @param svg text to extend
   * @param x1 start, horizontal
   * @param y1 start, vertical
   * @param x2 end, horizontal
   * @param y2 end, vertical
   * @param color line color
   * @param pattern dash pattern or "none"
   * @param width line width
   */
  private static void line(StringBuilder svg, double x1, double y1, double x2, double y2, String color, String pattern,
      double width) {
    svg.append("<line x1='").append(number(x1)).append("' y1='").append(number(y1)).append("' x2='").append(number(x2))
        .append("' y2='").append(number(y2)).append("' stroke='").append(color).append("' stroke-width='").append(width)
        .append("' stroke-dasharray='").append(pattern).append("'/>\n");
  }

  /**
   * Writes a text.
   *
   * @param svg text to extend
   * @param x horizontal position
   * @param y vertical position
   * @param anchor start, middle or end
   * @param size font size
   * @param color text color
   * @param content text
   */
  private static void text(StringBuilder svg, double x, double y, String anchor, int size, String color,
      String content) {
    svg.append("<text x='").append(number(x)).append("' y='").append(number(y)).append("' text-anchor='").append(anchor)
        .append("' font-size='").append(size).append("' fill='").append(color).append("'>").append(escape(content))
        .append("</text>\n");
  }

  /**
   * Writes a point as circle, square or diamond.
   *
   * @param svg text to extend
   * @param index number of the point
   * @param x horizontal position
   * @param y vertical position
   */
  private static void marker(StringBuilder svg, int index, double x, double y) {
    String color = COLORS[(COLORS.length - 1 - index % COLORS.length)];
    if (index % 3 == 0) {
      svg.append("<circle cx='").append(number(x)).append("' cy='").append(number(y)).append("' r='5' fill='")
          .append(color).append("'/>\n");
    } else {
      svg.append("<rect x='").append(number(x - 4.5)).append("' y='").append(number(y - 4.5))
          .append("' width='9' height='9' fill='").append(color).append("'");
      if (index % 3 == 2) {
        svg.append(" transform='rotate(45,").append(number(x)).append(',').append(number(y)).append(")'");
      }
      svg.append("/>\n");
    }
  }

  /**
   * Writes a position.
   *
   * @param value position
   * @return text with one decimal
   */
  private static String number(double value) {
    return String.format(Locale.US, "%.1f", value);
  }

  /**
   * Escapes the special characters of XML.
   *
   * @param text text, can be null
   * @return escaped text
   */
  private static String escape(String text) {
    return text == null ? ""
        : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;").replace("\"",
            "&quot;");
  }

  /** Name and values of a line, point or limit. */
  private static final class Series {
    /** Name in the legend. */
    private final String name;

    /** Pairs of x and y. */
    private final List<double[]> values = new ArrayList<>();

    /**
     * Creates an empty series.
     *
     * @param name name in the legend
     */
    private Series(String name) {
      this.name = name;
    }
  }
}
