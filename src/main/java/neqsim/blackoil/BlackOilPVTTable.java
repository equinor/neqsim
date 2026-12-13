package neqsim.blackoil;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToDoubleFunction;
import neqsim.pvtsimulation.util.BlackOilTableValidator;

/**
 * Black-Oil PVT table with linear interpolation in pressure. Units (recommended): P: bar (or Pa, but be consistent
 * across inputs!) Rs: Sm3 gas / Sm3 oil Rv: Sm3 oil / Sm3 gas (often 0.0) Bo, Bg, Bw: reservoir m3 per standard m3 (rm3
 * / Sm3) mu_*: Pa·s
 *
 * @author esol
 * @version 1.0
 */
public class BlackOilPVTTable implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /**
   * Record class to hold PVT data for a specific pressure.
   */
  public static final class Record implements Serializable {
    /** Serialization version UID. */
    private static final long serialVersionUID = 1000L;

    public final double p;
    public final double Rs;
    public final double Bo;
    public final double mu_o;
    public final double Bg;
    public final double mu_g;
    public final double Rv;
    public final double Bw;
    public final double mu_w;

    /**
     * Constructor for Record.
     *
     * @param p a double
     * @param Rs a double
     * @param Bo a double
     * @param mu_o a double
     * @param Bg a double
     * @param mu_g a double
     * @param Rv a double
     * @param Bw a double
     * @param mu_w a double
     */
    public Record(double p, double Rs, double Bo, double mu_o, double Bg, double mu_g, double Rv, double Bw,
        double mu_w) {
      this.p = p;
      this.Rs = Rs;
      this.Bo = Bo;
      this.mu_o = mu_o;
      this.Bg = Bg;
      this.mu_g = mu_g;
      this.Rv = Rv;
      this.Bw = Bw;
      this.mu_w = mu_w;
    }
  }

  private final List<Record> recs = new ArrayList<>();
  private final double bubblePointP;

  /**
   * Constructor for BlackOilPVTTable.
   *
   * @param records a {@link java.util.List} object
   * @param bubblePointP a double
   */
  public BlackOilPVTTable(List<Record> records, double bubblePointP) {
    this.recs.addAll(records);
    this.recs.sort(Comparator.comparingDouble(r -> r.p));
    if (this.recs.isEmpty()) {
      throw new IllegalArgumentException("Empty PVT table");
    }
    this.bubblePointP = bubblePointP;
  }

  /**
   * Check a live-oil table on the pressure grid actually stored, including a refined bubble point. The saturated and
   * undersaturated branches have different Bo trends.
   *
   * @return validation report for dry-gas export
   */
  public BlackOilTableValidator.ValidationResult validateLiveOil() {
    double[] p = recs.stream().mapToDouble(r -> r.p).toArray();
    BlackOilTableValidator.ValidationResult result = BlackOilTableValidator.validate(p,
        recs.stream().mapToDouble(r -> r.Bo).toArray(), recs.stream().mapToDouble(r -> r.Rs).toArray(),
        recs.stream().mapToDouble(r -> r.Bg).toArray(), recs.stream().mapToDouble(r -> r.mu_o).toArray(),
        recs.stream().mapToDouble(r -> r.mu_g).toArray());
    if (!(p[0] < bubblePointP && bubblePointP < p[p.length - 1])
        || java.util.Arrays.binarySearch(p, bubblePointP) < 0) {
      result.addError("Include the bubble point and at least one pressure on each side in bara");
    }
    Record previous = null;
    for (Record row : recs) {
      if (!(row.p > 0 && row.Bo > 0 && row.Bg > 0 && row.Rs >= 0 && row.mu_o > 0 && row.mu_g > 0)
          || !Double.isFinite(row.p + row.Bo + row.Bg + row.Rs + row.mu_o + row.mu_g)) {
        result.addError("Invalid pressure, Rs, Bo, Bg or viscosity at " + row.p + " bara");
      }
      if (previous != null) {
        if (row.p <= previous.p) {
          result.addError("Duplicate pressure at " + row.p + " bara");
        } else if (row.p <= bubblePointP) {
          if (row.Rs <= previous.Rs || row.Bo < previous.Bo || row.Bg >= previous.Bg) {
            result.addError("Expected rising Rs, nondecreasing Bo and falling Bg through saturation at " + row.p);
          }
        } else if (Math.abs(row.Rs - previous.Rs) > 1e-7 || row.Bo > previous.Bo + 1e-8) {
          result.addError("Expected constant Rs and nonincreasing Bo above saturation at " + row.p);
        }
      }
      previous = row;
    }
    return result;
  }

  /**
   * Write a METRIC Eclipse PROPS include for live oil and dry gas. The final PVTO branch contains the actual
   * undersaturated samples. PVDG stops at saturation because the converter holds the last gas point above it. Vaporised
   * oil is explicitly neglected.
   *
   * @param oilDensity stock-tank oil density in kg/m3
   * @param gasDensity surface gas density in kg/m3
   * @param waterDensity water density at standard conditions in kg/m3
   * @param waterPressure reference pressure in bara
   * @param bw water formation volume factor at reference pressure
   * @param cw water compressibility per bar
   * @param waterViscosity water viscosity in Pa s
   * @param cv water viscosibility per bar
   * @return METRIC include text
   */
  public String toEclipseDeck(double oilDensity, double gasDensity, double waterDensity, double waterPressure,
      double bw, double cw, double waterViscosity, double cv) {
    BlackOilTableValidator.ValidationResult check = validateLiveOil();
    if (!check.isValid()) {
      throw new IllegalArgumentException(check.getReport());
    }
    if (!(oilDensity > gasDensity && gasDensity > 0 && waterDensity > 0 && waterPressure > 0 && bw > 0 && cw >= 0
        && waterViscosity > 0)
        || !Double.isFinite(oilDensity + gasDensity + waterDensity + waterPressure + bw + cw + waterViscosity + cv)) {
      throw new IllegalArgumentException("Supply physical standard densities and a complete PVTW reference");
    }
    StringBuilder deck = new StringBuilder(
        "-- METRIC live oil + dry gas screening. Rv omitted. Pressure in bara, viscosity in cP.\n");
    deck.append("DENSITY\n ").append(oilDensity).append(' ').append(waterDensity).append(' ').append(gasDensity)
        .append(" /\nPVTO\n");
    for (Record row : recs) {
      if (row.p <= bubblePointP) {
        deck.append(row.Rs).append(' ');
      }
      deck.append(row.p).append(' ').append(row.Bo).append(' ').append(row.mu_o * 1000.0);
      deck.append(row.p < bubblePointP ? " /\n" : "\n");
    }
    deck.append("/\n/\nPVDG\n");
    for (Record row : recs) {
      if (row.p <= bubblePointP) {
        deck.append(row.p).append(' ').append(row.Bg).append(' ').append(row.mu_g * 1000.0).append('\n');
      }
    }
    return deck.append("/\nPVTW\n ").append(waterPressure).append(' ').append(bw).append(' ').append(cw).append(' ')
        .append(1000.0 * waterViscosity).append(' ').append(cv).append(" /\n").toString();
  }

  /**
   * Getter for the field <code>bubblePointP</code>.
   *
   * @return a double
   */
  public double getBubblePointP() {
    return bubblePointP;
  }

  /**
   * Getter for the field <code>recs</code>.
   *
   * @param p
   * @param f
   * @return
   */
  private double lin(double p, ToDoubleFunction<Record> f) {
    if (p <= recs.get(0).p) {
      return f.applyAsDouble(recs.get(0));
    }
    if (p >= recs.get(recs.size() - 1).p) {
      return f.applyAsDouble(recs.get(recs.size() - 1));
    }
    for (int i = 0; i < recs.size() - 1; i++) {
      Record a = recs.get(i);
      Record b = recs.get(i + 1);
      if (p >= a.p && p <= b.p) {
        double t = (p - a.p) / (b.p - a.p);
        return f.applyAsDouble(a) * (1.0 - t) + f.applyAsDouble(b) * t;
      }
    }
    return f.applyAsDouble(recs.get(recs.size() - 1));
  }

  /**
   * Rs.
   *
   * @param p a double
   * @return a double
   */
  public double Rs(double p) {
    return lin(p, r -> r.Rs);
  }

  /**
   * Bo.
   *
   * @param p a double
   * @return a double
   */
  public double Bo(double p) {
    return lin(p, r -> r.Bo);
  }

  /**
   * mu_o.
   *
   * @param p a double
   * @return a double
   */
  public double mu_o(double p) {
    return lin(p, r -> r.mu_o);
  }

  /**
   * Bg.
   *
   * @param p a double
   * @return a double
   */
  public double Bg(double p) {
    return lin(p, r -> r.Bg);
  }

  /**
   * mu_g.
   *
   * @param p a double
   * @return a double
   */
  public double mu_g(double p) {
    return lin(p, r -> r.mu_g);
  }

  /**
   * Rv.
   *
   * @param p a double
   * @return a double
   */
  public double Rv(double p) {
    return lin(p, r -> r.Rv);
  }

  /**
   * Bw.
   *
   * @param p a double
   * @return a double
   */
  public double Bw(double p) {
    return lin(p, r -> r.Bw);
  }

  /**
   * mu_w.
   *
   * @param p a double
   * @return a double
   */
  public double mu_w(double p) {
    return lin(p, r -> r.mu_w);
  }

  /**
   * Above Pb, keep Rs constant at Rs(Pb) (simple Black-Oil rule).
   *
   * @param p a double
   * @return a double
   */
  public double RsEffective(double p) {
    return (p > bubblePointP) ? Rs(bubblePointP) : Rs(p);
  }
}
