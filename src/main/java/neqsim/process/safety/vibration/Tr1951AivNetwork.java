package neqsim.process.safety.vibration;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import neqsim.process.equipment.flare.network.FlareHeaderNetwork;
import neqsim.process.equipment.flare.network.FlareNetworkPipe;
import neqsim.process.equipment.flare.network.FlareNetworkSource;

/**
 * Acoustic-induced vibration (AIV) check of a piping network per Equinor TR1951 section 7, set up as the Equinor AIV
 * calculation spreadsheet ("Acoustic fatigue evaluation acc. to TR1951 (sonic velocity included)", Rev. 2.00).
 *
 * <p>
 * The network is a list of segments between numbered locations ("Start" and "End"). A segment whose Start is not the
 * End of any other segment is a source (relief valve, control valve, orifice) and gets its sound power level from
 * TR1951 equation (a). A segment with one upstream segment takes the level at the End of that segment; a segment with
 * two or more takes their energy sum (equation (d)). Along each segment the level falls by 0.06 L/Di (equation (b)),
 * plus 6 dB if the flow is sonic at the End.
 * </p>
 *
 * <p>
 * The level is checked at both ends of each segment against the acceptance level 173.6 - 0.125 Di/t (equation (e)),
 * raised by:
 * </p>
 * <ul>
 * <li>5 dB at a location where design improvements apply on a segment marked as short-term (relief valve or
 * maloperation case). At the Start this applies to each source. A downstream Start receives the credit only when every
 * incoming End declares improvements. End limits use the local improvement declaration.</li>
 * <li>a short-duration margin when the cumulative duration of the event is below 12 hours, from the ratio of the stress
 * ranges on a two-slope S-N curve (see {@link #shortDurationMarginDb(double, double, double, double, double)}).</li>
 * </ul>
 *
 * @author ESOL
 * @version 1.0
 */
public class Tr1951AivNetwork implements Serializable {
  private static final long serialVersionUID = 1L;

  /** Small term added inside the logarithm of equation (a) so that a zero pressure drop gives a finite level. */
  public static final double ZERO_DROP_TERM = 2.45e-12;

  private final List<Segment> segments = new ArrayList<Segment>();
  private double frequencyHz = 2000.0;
  private double slopeBelowKnee = 3.0;
  private double slopeAboveKnee = 5.0;
  private double kneeCycles = 5.0e7;

  /**
   * One pipe segment between two locations.
   *
   * @author ESOL
   * @version 1.0
   */
  public static final class Segment implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String item;
    private final String start;
    private final String end;
    private final double outsideDiameterMm;
    private final double wallMm;
    private final double lengthMm;
    private boolean source;
    private double upstreamPressureBara;
    private double downstreamPressureBara;
    private double upstreamTemperatureC;
    private double massFlowKgPerH;
    private double molarMass;
    private boolean improvementAtEnd;
    private boolean sonicAtEnd;
    private boolean shortTerm;
    private double localAttenuationDb;
    private double durationMinutes = Double.NaN;

    /**
     * Creates a segment.
     *
     * @param item description of the item at the Start location
     * @param start Start location id
     * @param end End location id
     * @param outsideDiameterMm outside diameter, mm
     * @param wallMm wall thickness, mm
     * @param lengthMm length from Start to End, mm
     */
    Segment(String item, String start, String end, double outsideDiameterMm, double wallMm, double lengthMm) {
      if (outsideDiameterMm <= 2.0 * wallMm || wallMm <= 0.0 || lengthMm < 0.0) {
        throw new IllegalArgumentException("need outsideDiameter > 2 wall > 0 and length >= 0 for " + item);
      }
      this.item = item;
      this.start = start;
      this.end = end;
      this.outsideDiameterMm = outsideDiameterMm;
      this.wallMm = wallMm;
      this.lengthMm = lengthMm;
    }

    /**
     * Sets the process data of a source segment (TR1951 equation (a)).
     *
     * @param p1Bara upstream pressure of the source, bara
     * @param p2Bara downstream pressure of the source, bara
     * @param t1C upstream temperature, C
     * @param massFlowKgh gas mass flow, kg/h
     * @param mw molar mass, g/mol
     * @return this segment
     */
    public Segment setSource(double p1Bara, double p2Bara, double t1C, double massFlowKgh, double mw) {
      if (p1Bara <= 0.0 || p2Bara < 0.0 || p2Bara > p1Bara || massFlowKgh < 0.0 || mw <= 0.0) {
        throw new IllegalArgumentException("invalid source data for " + item);
      }
      this.source = true;
      this.upstreamPressureBara = p1Bara;
      this.downstreamPressureBara = p2Bara;
      this.upstreamTemperatureC = t1C;
      this.massFlowKgPerH = massFlowKgh;
      this.molarMass = mw;
      return this;
    }

    /**
     * Marks the segment as short-term (relief valve or maloperation case), which allows the 5 dB design-improvement
     * credit.
     *
     * @param value true for short-term
     * @return this segment
     */
    public Segment setShortTerm(boolean value) {
      this.shortTerm = value;
      return this;
    }

    /**
     * Declares design improvements per TR1951 section 7.4 at the End location.
     *
     * @param value true if improvements apply at the End
     * @return this segment
     */
    public Segment setImprovementAtEnd(boolean value) {
      this.improvementAtEnd = value;
      return this;
    }

    /**
     * Declares sonic velocity at the End location (adds 6 dB to the End level).
     *
     * @param value true if sonic at the End
     * @return this segment
     */
    public Segment setSonicAtEnd(boolean value) {
      this.sonicAtEnd = value;
      return this;
    }

    /**
     * Sets a local attenuation at the End location, passed on to downstream segments only.
     *
     * @param db attenuation, dB
     * @return this segment
     */
    public Segment setLocalAttenuationDb(double db) {
      this.localAttenuationDb = db;
      return this;
    }

    /**
     * Sets the cumulative duration of the event over plant life, which raises the acceptance level when below 720
     * minutes.
     *
     * @param minutes duration, minutes (NaN for none)
     * @return this segment
     */
    public Segment setDurationMinutes(double minutes) {
      this.durationMinutes = minutes;
      return this;
    }

    /**
     * Updates the mass flow and downstream pressure of a source segment, for example for a new trial rate.
     *
     * @param massFlowKgh gas mass flow, kg/h
     * @param p2Bara downstream pressure, bara
     * @return this segment
     */
    public Segment updateSource(double massFlowKgh, double p2Bara) {
      return setSource(upstreamPressureBara, p2Bara, upstreamTemperatureC, massFlowKgh, molarMass);
    }

    /**
     * Returns the item description.
     *
     * @return item at the Start location
     */
    public String getItem() {
      return item;
    }

    /**
     * Returns the Start location id.
     *
     * @return Start id
     */
    public String getStart() {
      return start;
    }

    /**
     * Returns the End location id.
     *
     * @return End id
     */
    public String getEnd() {
      return end;
    }

    /**
     * Returns the inside diameter.
     *
     * @return inside diameter, mm
     */
    public double getInsideDiameterMm() {
      return outsideDiameterMm - 2.0 * wallMm;
    }

    /**
     * Returns the basic acceptance level, TR1951 equation (e).
     *
     * @return acceptance level, dB
     */
    public double getBasicAcceptanceDb() {
      return 173.6 - 0.125 * getInsideDiameterMm() / wallMm;
    }
  }

  /**
   * Adds a segment between two locations.
   *
   * @param item description of the item at the Start location
   * @param start Start location id
   * @param end End location id
   * @param outsideDiameterMm outside diameter, mm
   * @param wallMm wall thickness, mm
   * @param lengthMm length from Start to End, mm
   * @return the new segment
   */
  public Segment addSegment(String item, String start, String end, double outsideDiameterMm, double wallMm,
      double lengthMm) {
    Segment s = new Segment(item, start, end, outsideDiameterMm, wallMm, lengthMm);
    segments.add(s);
    return s;
  }

  /**
   * Builds the AIV network of a solved flare header network: one segment per pipe that carries flow, between the nodes
   * of the pipe. The tail pipe of each relieving source becomes a source segment with the upstream pressure, the solved
   * back pressure, the upstream temperature, the mass flow and the molar mass of the source. A pipe that is choked at
   * its outlet is marked as sonic at its End.
   *
   * <p>
   * Design improvements, local attenuation and event duration are not known to the flare network; set them on the
   * returned segments ({@link #getSegments()}) before {@link #evaluate()}. Where a header divides, both outlet pipes
   * take the full level of the inlet pipe, so the level is counted twice where they join again (conservative).
   * </p>
   *
   * @param network flare header network that has been run
   * @param shortTerm true if the case is a relief or maloperation case (TR1951 short-term operation)
   * @return AIV network with the same pipe names as items
   * @throws IllegalArgumentException if the network is null or a pipe with flow has no wall thickness
   * @throws IllegalStateException if the network has not been run, or the back pressure of a relieving source is not
   * below its upstream pressure
   */
  public static Tr1951AivNetwork fromFlareNetwork(FlareHeaderNetwork network, boolean shortTerm) {
    if (network == null) {
      throw new IllegalArgumentException("network must not be null");
    }
    if (!network.isSolved()) {
      throw new IllegalStateException("run the flare network before building the AIV network");
    }
    Map<String, FlareNetworkSource> sourceAtNode = new HashMap<String, FlareNetworkSource>();
    for (FlareNetworkSource source : network.getSources()) {
      if (source.getMassFlow() > 0.0 && !Double.isNaN(source.getMolarMass())) {
        if (source.getBackPressure() >= source.getUpstreamPressure()) {
          throw new IllegalStateException(
              "source " + source.getName() + " cannot relieve: back pressure " + source.getBackPressure()
                  + " bara is not below its upstream pressure " + source.getUpstreamPressure() + " bara");
        }
        sourceAtNode.put(source.getNode(), source);
      }
    }
    Tr1951AivNetwork aiv = new Tr1951AivNetwork();
    for (FlareNetworkPipe pipe : network.getPipes()) {
      if (!(pipe.getMassFlow() > 0.0)) {
        continue;
      }
      double wallMm = 1000.0 * pipe.getWallThickness();
      if (!(wallMm > 0.0)) {
        throw new IllegalArgumentException(
            "pipe " + pipe.getName() + " has no wall thickness: set it with setWallThickness");
      }
      Segment segment = aiv.addSegment(pipe.getName(), pipe.getInletNode(), pipe.getOutletNode(),
          1000.0 * pipe.getInsideDiameter() + 2.0 * wallMm, wallMm, 1000.0 * pipe.getLength());
      segment.setShortTerm(shortTerm).setSonicAtEnd(pipe.isChoked());
      FlareNetworkSource source = sourceAtNode.get(pipe.getInletNode());
      if (source != null) {
        segment.setSource(source.getUpstreamPressure(), source.getBackPressure(),
            source.getUpstreamTemperature() - 273.15, 3600.0 * source.getMassFlow(), source.getMolarMass());
      }
    }
    return aiv;
  }

  /**
   * Returns a snapshot of the segment list in input order. The segments themselves can be updated for a new trial.
   *
   * @return a new list containing the configured segments
   */
  public List<Segment> getSegments() {
    return new ArrayList<Segment>(segments);
  }

  /**
   * Sets the S-N curve and response frequency used for the short-duration margin (spreadsheet defaults: 2000 Hz, slopes
   * 3 and 5, knee at 5e7 cycles, PD 5500 class F shape).
   *
   * @param frequencyHz assumed AIV response frequency, Hz
   * @param slopeBelowKnee S-N slope m1 below the knee
   * @param slopeAboveKnee S-N slope m2 above the knee
   * @param kneeCycles knee point N0, cycles
   */
  public void setFatigueCurve(double frequencyHz, double slopeBelowKnee, double slopeAboveKnee, double kneeCycles) {
    if (frequencyHz <= 0.0 || slopeBelowKnee <= 0.0 || slopeAboveKnee <= 0.0 || kneeCycles <= 0.0) {
      throw new IllegalArgumentException("fatigue curve parameters must be positive");
    }
    this.frequencyHz = frequencyHz;
    this.slopeBelowKnee = slopeBelowKnee;
    this.slopeAboveKnee = slopeAboveKnee;
    this.kneeCycles = kneeCycles;
  }

  /**
   * Additional acceptance margin for a cumulative event duration below 12 hours. The allowed stress range at the number
   * of cycles in the duration is compared with that at 12 hours on a two-slope S-N curve; sound power scales with the
   * square of the stress range.
   *
   * @param durationMinutes cumulative duration, minutes (no margin above 720 or for NaN)
   * @param frequencyHz response frequency, Hz
   * @param slopeBelowKnee S-N slope below the knee
   * @param slopeAboveKnee S-N slope above the knee
   * @param kneeCycles knee point, cycles
   * @return margin, dB
   */
  public static double shortDurationMarginDb(double durationMinutes, double frequencyHz, double slopeBelowKnee,
      double slopeAboveKnee, double kneeCycles) {
    if (Double.isNaN(durationMinutes) || durationMinutes > 720.0) {
      return 0.0;
    }
    if (durationMinutes <= 0.0) {
      throw new IllegalArgumentException("durationMinutes must be positive");
    }
    double nDur = durationMinutes * 60.0 * frequencyHz;
    double n12 = 12.0 * 3600.0 * frequencyHz;
    if (nDur > kneeCycles) {
      return 20.0 / slopeAboveKnee * Math.log10(n12 / nDur);
    }
    if (n12 < kneeCycles) {
      return 20.0 / slopeBelowKnee * Math.log10(n12 / nDur);
    }
    return 20.0 / slopeAboveKnee * Math.log10(n12 / kneeCycles) + 20.0 / slopeBelowKnee * Math.log10(kneeCycles / nDur);
  }

  /**
   * Source sound power level, TR1951 equation (a) as in the spreadsheet.
   *
   * @param p1Bara upstream pressure, bara
   * @param p2Bara downstream pressure, bara
   * @param t1C upstream temperature, C
   * @param massFlowKgh mass flow, kg/h
   * @param mw molar mass, g/mol
   * @return sound power level, dB
   */
  public static double sourcePwlDb(double p1Bara, double p2Bara, double t1C, double massFlowKgh, double mw) {
    double x = (p1Bara - p2Bara) / p1Bara;
    double w = massFlowKgh / 3600.0;
    return 10.0 * Math.log10(ZERO_DROP_TERM + Math.pow(x, 3.6) * w * w * Math.pow((t1C + 273.15) / mw, 1.2)) + 126.1;
  }

  /**
   * Evaluates every segment.
   *
   * @return one map per segment in input order with keys item, start, end, upstream (source, single or a count),
   * acceptanceBasic, pwlStart, limitStart, pwlEnd, limitEnd, marginStart and marginEnd (level minus limit, dB, positive
   * fails) and pass
   * @throws IllegalStateException if a segment is not connected to a source or the network has a loop
   */
  public List<Map<String, Object>> evaluate() {
    Map<String, List<Segment>> byEnd = new HashMap<String, List<Segment>>();
    for (Segment s : segments) {
      List<Segment> l = byEnd.get(s.end);
      if (l == null) {
        l = new ArrayList<Segment>();
        byEnd.put(s.end, l);
      }
      l.add(s);
    }
    Map<Segment, double[]> memo = new HashMap<Segment, double[]>();
    List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
    for (Segment s : segments) {
      double[] lv = levels(s, byEnd, memo, 0);
      List<Segment> up = byEnd.get(s.start);
      boolean isSource = up == null;
      boolean impStart = isSource || up.stream().allMatch(segment -> segment.improvementAtEnd);
      double sn = shortDurationMarginDb(s.durationMinutes, frequencyHz, slopeBelowKnee, slopeAboveKnee, kneeCycles);
      double basic = s.getBasicAcceptanceDb();
      double limitStart = basic + (s.shortTerm && impStart ? 5.0 : 0.0) + sn;
      double limitEnd = basic + (s.shortTerm && s.improvementAtEnd ? 5.0 : 0.0) + sn;
      Map<String, Object> r = new LinkedHashMap<String, Object>();
      r.put("item", s.item);
      r.put("start", s.start);
      r.put("end", s.end);
      r.put("upstream", isSource ? "source" : up.size() == 1 ? "single" : String.valueOf(up.size()));
      r.put("acceptanceBasic", basic);
      r.put("shortDurationMargin", sn);
      r.put("pwlStart", lv[0]);
      r.put("limitStart", limitStart);
      r.put("pwlEnd", lv[1]);
      r.put("limitEnd", limitEnd);
      r.put("marginStart", lv[0] - limitStart);
      r.put("marginEnd", lv[1] - limitEnd);
      r.put("pass", lv[0] <= limitStart && lv[1] <= limitEnd);
      out.add(r);
    }
    return out;
  }

  /**
   * Worst margin (level minus limit) over all Start and End checks.
   *
   * @return worst margin, dB (positive fails)
   */
  public double worstMarginDb() {
    double worst = Double.NEGATIVE_INFINITY;
    for (Map<String, Object> r : evaluate()) {
      worst = Math.max(worst, Math.max((Double) r.get("marginStart"), (Double) r.get("marginEnd")));
    }
    return worst;
  }

  /**
   * Returns the level at the Start and at the End of a segment (before local attenuation).
   *
   * @param s segment
   * @param byEnd segments indexed by End location
   * @param memo computed levels
   * @param depth recursion depth, for loop detection
   * @return {level at Start, level at End}, dB
   */
  private double[] levels(Segment s, Map<String, List<Segment>> byEnd, Map<Segment, double[]> memo, int depth) {
    double[] known = memo.get(s);
    if (known != null) {
      return known;
    }
    if (depth > segments.size()) {
      throw new IllegalStateException("loop in the AIV network at " + s.item);
    }
    List<Segment> up = byEnd.get(s.start);
    double start;
    if (up == null) {
      if (!s.source) {
        throw new IllegalStateException("segment " + s.item + " has no upstream segment and no source data");
      }
      start = sourcePwlDb(s.upstreamPressureBara, s.downstreamPressureBara, s.upstreamTemperatureC, s.massFlowKgPerH,
          s.molarMass);
    } else {
      double sum = 0.0;
      for (Segment u : up) {
        sum += Math.pow(10.0, (levels(u, byEnd, memo, depth + 1)[1] - u.localAttenuationDb) / 10.0);
      }
      start = 10.0 * Math.log10(sum);
    }
    double end = start - 0.06 * s.lengthMm / s.getInsideDiameterMm() + (s.sonicAtEnd ? 6.0 : 0.0);
    double[] r = new double[] {start, end};
    memo.put(s, r);
    return r;
  }
}
