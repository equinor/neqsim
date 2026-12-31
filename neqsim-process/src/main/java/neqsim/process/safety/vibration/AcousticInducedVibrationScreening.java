package neqsim.process.safety.vibration;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import neqsim.process.mechanicaldesign.designstandards.LetDownSoundPower;

/**
 * Acoustic-induced vibration (AIV) screening calculator for piping downstream of pressure-reducing devices (relief
 * valves, control valves, restriction orifices, blowdown valves).
 *
 * <p>
 * Implements the Carucci &amp; Mueller (1982) sound power level (PWL) correlation together with the Carucci &amp;
 * Mueller "design line" allowable PWL as a function of pipe diameter-to-thickness ratio (D/t). The screening margin
 * between the computed PWL and the allowable PWL is mapped to a Likelihood Of Failure (LOF) band, consistent with the
 * Energy Institute "Guidelines for the Avoidance of Vibration Induced Fatigue Failure in Process Pipework" (AVIFF).
 * </p>
 *
 * <p>
 * The sound power level is computed from:
 * </p>
 *
 * <pre>
 * PWL = 10 log10[ (dP/P1)^3.6 * W^2 * (T/MW)^1.2 ] + 126.1
 * </pre>
 *
 * <p>
 * where W is mass flow in kg/s and T is in K. This is the form in the Energy Institute guideline and in Equinor TR1951
 * v7.03 section 7.2 equation (a), and both screening methods of this class use it. The allowable design-line PWL is:
 * </p>
 *
 * <pre>
 * PWL_allowable = 173.6 - 0.125 * (D / t)
 * </pre>
 *
 * <p>
 * Results are intended for screening - a {@link PipingFivLikelihood#HIGH} or {@link PipingFivLikelihood#VERY_HIGH}
 * outcome triggers a detailed acoustic-fatigue assessment (small-bore connection management, wall-thickness increase,
 * source treatment).
 * </p>
 *
 * @author ESOL
 * @version 1.0
 */
public class AcousticInducedVibrationScreening implements Serializable {

  /** Serialization version UID. */
  private static final long serialVersionUID = 1L;

  /**
   * Prevents instantiation of this static screening utility.
   */
  private AcousticInducedVibrationScreening() {
    // utility class
  }

  /**
   * Performs AIV screening for a gas service circuit downstream of a pressure-reducing device.
   *
   * @param circuitName circuit identifier
   * @param massFlow gas mass flow, kg/s (must be &gt; 0)
   * @param upstreamPressure upstream absolute pressure P1, bara (must be &gt; 0)
   * @param downstreamPressure downstream absolute pressure P2, bara (must be &ge; 0 and &lt; P1)
   * @param temperature gas temperature upstream of the device, K (must be &gt; 0)
   * @param molecularWeight gas molecular weight, g/mol (must be &gt; 0)
   * @param outsideDiameter pipe OD, m (must be &gt; 0)
   * @param wallThickness pipe wall thickness, m (must be &gt; 0)
   * @return AIV screening result
   */
  public static AcousticInducedVibrationResult screen(String circuitName, double massFlow, double upstreamPressure,
      double downstreamPressure, double temperature, double molecularWeight, double outsideDiameter,
      double wallThickness) {
    if (massFlow <= 0.0) {
      throw new IllegalArgumentException("massFlow must be positive");
    }
    if (upstreamPressure <= 0.0) {
      throw new IllegalArgumentException("upstreamPressure must be positive");
    }
    if (downstreamPressure < 0.0 || downstreamPressure >= upstreamPressure) {
      throw new IllegalArgumentException("downstreamPressure must be in [0, upstreamPressure)");
    }
    if (temperature <= 0.0) {
      throw new IllegalArgumentException("temperature must be positive");
    }
    if (molecularWeight <= 0.0) {
      throw new IllegalArgumentException("molecularWeight must be positive");
    }
    if (outsideDiameter <= 0.0 || wallThickness <= 0.0) {
      throw new IllegalArgumentException("outsideDiameter and wallThickness must be positive");
    }

    double dOverT = outsideDiameter / wallThickness;
    double pwlDb = LetDownSoundPower.level(massFlow, upstreamPressure, downstreamPressure, temperature,
        molecularWeight);
    double allowablePwlDb = LetDownSoundPower.acceptanceLevel(outsideDiameter, wallThickness);
    double marginDb = pwlDb - allowablePwlDb;

    Map<String, Double> factors = new LinkedHashMap<String, Double>();
    factors.put("pressureDropRatio", (upstreamPressure - downstreamPressure) / upstreamPressure);
    factors.put("massFlow_kgPerSec", massFlow);
    factors.put("temperature_K", temperature);
    factors.put("DoverT", dOverT);
    factors.put("pwl_dB", pwlDb);
    factors.put("allowablePwl_dB", allowablePwlDb);
    factors.put("margin_dB", marginDb);

    PipingFivLikelihood band = bandFor(marginDb);
    return new AcousticInducedVibrationResult(circuitName, pwlDb, allowablePwlDb, marginDb, band, factors,
        recommendation(band));
  }

  /**
   * Sound power level of a pressure let-down source per Equinor TR1951 v7.03 section 7.2, equation (a) (SR-12749).
   *
   * <pre>
   * PWL = 10 log10[ ((P1 - P2)/P1)^3.6 * (W/3600)^2 * ((T1 + 273)/M)^1.2 ] + 126.1
   * </pre>
   *
   * <p>
   * TR1951 has W in kg/h, so W/3600 is kg/s, and T1 in degrees C, so T1+273 is K.
   * </p>
   *
   * @param massFlowKgPerS gas mass flow, kg/s (must be &gt; 0)
   * @param upstreamPressure upstream absolute pressure P1 of the let-down source, bara
   * @param downstreamPressure downstream absolute pressure P2, bara (&lt; P1)
   * @param upstreamTemperatureK upstream temperature T1, K
   * @param molecularWeight gas molecular weight, g/mol
   * @return sound power level, dB
   */
  public static double pwlTr1951(double massFlowKgPerS, double upstreamPressure, double downstreamPressure,
      double upstreamTemperatureK, double molecularWeight) {
    return LetDownSoundPower.level(massFlowKgPerS, upstreamPressure, downstreamPressure, upstreamTemperatureK,
        molecularWeight);
  }

  /**
   * Acceptance level for acoustic fatigue per TR1951 v7.03 section 7.3, equation (e) (SR-12754).
   *
   * <pre>
   * PWL_A = 173.6 - 0.125 * (Di / t)   (+5 dB for a PSV operating &le; 12 h in plant life when design improvements
   * per section 7.4 are applied)
   * </pre>
   *
   * @param insideDiameter pipe inside diameter Di, any length unit (same as wall thickness)
   * @param wallThickness pipe wall thickness t, same unit as insideDiameter
   * @param pressureReliefCredit true to add the 5 dB allowed for a PSV or relieving device operating 12 hours or less
   * cumulatively over plant life (requires design improvements)
   * @return acceptance sound power level, dB
   */
  public static double acceptanceLevelTr1951(double insideDiameter, double wallThickness,
      boolean pressureReliefCredit) {
    return LetDownSoundPower.acceptanceLevel(insideDiameter, wallThickness) + (pressureReliefCredit ? 5.0 : 0.0);
  }

  /**
   * Attenuation of sound power along the pipe per TR1951 v7.03 section 7.2 equation (b) (SR-12751).
   *
   * @param distanceFromSource distance L from the source along the pipe, same unit as insideDiameter
   * @param insideDiameter pipe inside diameter Di
   * @return attenuation, dB (0.06 L/Di)
   */
  public static double attenuationTr1951(double distanceFromSource, double insideDiameter) {
    if (distanceFromSource < 0.0 || insideDiameter <= 0.0) {
      throw new IllegalArgumentException("distance must be >= 0 and insideDiameter > 0");
    }
    return 0.06 * distanceFromSource / insideDiameter;
  }

  /**
   * Energy sum of sound power levels from several sources at a pipe junction per TR1951 v7.03 equation (d) (SR-14744).
   *
   * @param pwlDb sound power levels of the sources at the junction, dB
   * @return combined level, dB
   */
  public static double sumPwlTr1951(double... pwlDb) {
    double s = 0.0;
    for (double p : pwlDb) {
      s += Math.pow(10.0, p / 10.0);
    }
    return 10.0 * Math.log10(s);
  }

  /**
   * Largest gas mass flow that keeps the TR1951 sound power level at distance L at or below the acceptance level minus
   * a margin, for fixed pressures. This is the closed-form inversion of equation (a) with (b) and (e).
   *
   * @param upstreamPressure P1, bara
   * @param downstreamPressure P2, bara (&lt; P1)
   * @param upstreamTemperatureK T1, K
   * @param molecularWeight molecular weight, g/mol
   * @param insideDiameter pipe inside diameter Di, mm
   * @param wallThickness pipe wall thickness t, mm
   * @param pressureReliefCredit true to include the +5 dB PSV credit
   * @param distanceFromSourceMm distance from the source to the evaluation point, mm (0 = immediately downstream)
   * @param marginDb additional safety margin subtracted from the acceptance level, dB
   * @return maximum mass flow, kg/s
   */
  public static double maxMassFlowTr1951(double upstreamPressure, double downstreamPressure,
      double upstreamTemperatureK, double molecularWeight, double insideDiameter, double wallThickness,
      boolean pressureReliefCredit, double distanceFromSourceMm, double marginDb) {
    if (downstreamPressure < 0.0 || downstreamPressure >= upstreamPressure) {
      throw new IllegalArgumentException("downstreamPressure must be in [0, upstreamPressure)");
    }
    double target = acceptanceLevelTr1951(insideDiameter, wallThickness, pressureReliefCredit) - marginDb
        + attenuationTr1951(distanceFromSourceMm, insideDiameter);
    // The level rises with 20 log10 of the flow.
    double levelAtOneKgPerS = LetDownSoundPower.level(1.0, upstreamPressure, downstreamPressure, upstreamTemperatureK,
        molecularWeight);
    return Math.pow(10.0, (target - levelAtOneKgPerS) / 20.0);
  }

  /**
   * Performs AIV screening per Equinor TR1951 v7.03 section 7 (equations a, b and e).
   *
   * @param circuitName circuit identifier
   * @param massFlow gas mass flow, kg/s
   * @param upstreamPressure P1 of the let-down source, bara
   * @param downstreamPressure P2 of the let-down source, bara
   * @param upstreamTemperatureK T1 of the let-down source, K
   * @param molecularWeight gas molecular weight, g/mol
   * @param insideDiameter pipe inside diameter, m
   * @param wallThickness pipe wall thickness, m
   * @param pressureReliefCredit true to apply the +5 dB credit for a PSV operating 12 hours or less in plant life
   * @param distanceFromSource distance from source to evaluation point along the pipe, m (0 = immediately downstream)
   * @return screening result; margin is PWL at L minus acceptance level (negative is acceptable)
   */
  public static AcousticInducedVibrationResult screenTr1951(String circuitName, double massFlow,
      double upstreamPressure, double downstreamPressure, double upstreamTemperatureK, double molecularWeight,
      double insideDiameter, double wallThickness, boolean pressureReliefCredit, double distanceFromSource) {
    double pwl = pwlTr1951(massFlow, upstreamPressure, downstreamPressure, upstreamTemperatureK, molecularWeight);
    double att = attenuationTr1951(distanceFromSource * 1000.0, insideDiameter * 1000.0);
    double pwlL = pwl - att;
    double allowable = acceptanceLevelTr1951(insideDiameter, wallThickness, pressureReliefCredit);
    double margin = pwlL - allowable;
    Map<String, Double> factors = new LinkedHashMap<String, Double>();
    factors.put("pressureDropRatio", (upstreamPressure - downstreamPressure) / upstreamPressure);
    factors.put("massFlow_kgPerS", massFlow);
    factors.put("DiOverT", insideDiameter / wallThickness);
    factors.put("pwlSource_dB", pwl);
    factors.put("attenuation_dB", att);
    factors.put("pwlAtL_dB", pwlL);
    factors.put("acceptance_dB", allowable);
    factors.put("margin_dB", margin);
    PipingFivLikelihood band = margin <= 0.0 ? PipingFivLikelihood.LOW : bandFor(margin);
    return new AcousticInducedVibrationResult(circuitName, pwlL, allowable, margin, band, factors,
        margin <= 0.0 ? "Within TR1951 acceptance level." : recommendation(band));
  }

  /**
   * Maps a screening margin (computed minus allowable PWL) to a likelihood band.
   *
   * @param marginDb margin, dB
   * @return likelihood band
   */
  public static PipingFivLikelihood bandFor(double marginDb) {
    if (marginDb < -10.0) {
      return PipingFivLikelihood.LOW;
    }
    if (marginDb < 0.0) {
      return PipingFivLikelihood.MEDIUM;
    }
    if (marginDb < 10.0) {
      return PipingFivLikelihood.HIGH;
    }
    return PipingFivLikelihood.VERY_HIGH;
  }

  /**
   * Returns the recommendation for a likelihood band.
   *
   * @param band likelihood band
   * @return recommendation text
   */
  public static String recommendation(PipingFivLikelihood band) {
    switch (band) {
    case LOW:
      return "Acceptable - no further AIV assessment.";
    case MEDIUM:
      return "Manage small-bore connections; verify branch and weld quality.";
    case HIGH:
      return "Detailed acoustic-fatigue assessment required (increase wall thickness, "
          + "remove unbraced branches, or treat the source).";
    case VERY_HIGH:
      return "Redesign required - reduce pressure-drop energy, stage the let-down, or "
          + "increase downstream pipe schedule.";
    default:
      return "Unknown";
    }
  }
}
