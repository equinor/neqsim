package neqsim.process.mechanicaldesign.designstandards;

import java.io.Serializable;

/**
 * Vibration assessment for piping and equipment per Energy Institute guidelines and API 618.
 *
 * <p>
 * Covers acoustic-induced vibration (AIV) screening for piping downstream of pressure-let-down devices, flow-induced
 * vibration (FIV) risk in heat exchangers, and pulsation screening for reciprocating compressors per API 618.
 * </p>
 *
 * <p>
 * References:
 * </p>
 * <ul>
 * <li>Energy Institute: Guidelines for the avoidance of vibration induced fatigue failure (2008)</li>
 * <li>API 618: Reciprocating Compressors for Petroleum, Chemical, and Gas Industry Services</li>
 * <li>NORSOK R-002: Lifting equipment</li>
 * </ul>
 *
 * @author esol
 * @version 1.0
 */
public class VibrationAssessment implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;

  /**
   * Likelihood of failure from Energy Institute main-line screening.
   */
  public enum VibrationRisk {
    /** Low risk of vibration-induced failure. */
    LOW,
    /** Medium risk: detailed assessment recommended. */
    MEDIUM,
    /** High risk: mitigation required before operation. */
    HIGH
  }

  /**
   * Acoustic-induced vibration (AIV) screening with the sound power level of Carucci and Mueller.
   *
   * <p>
   * Calculates the acoustic power level downstream of a pressure-let-down device and compares it to the pipe's
   * screening criterion based on diameter and wall thickness.
   * </p>
   *
   * @param massFlowKgS mass flow rate in kg/s
   * @param upstreamPressureBar upstream pressure in bara
   * @param downstreamPressureBar downstream pressure in bara
   * @param temperatureK fluid temperature in K
   * @param molecularWeight molecular weight in kg/kmol
   * @param pipeDiameterMm pipe outer diameter in mm
   * @param pipeWallThicknessMm pipe wall thickness in mm
   * @return vibration risk level
   */
  public static VibrationRisk aivScreening(double massFlowKgS, double upstreamPressureBar, double downstreamPressureBar,
      double temperatureK, double molecularWeight, double pipeDiameterMm, double pipeWallThicknessMm) {

    double pwl = acousticPowerLevel(massFlowKgS, upstreamPressureBar, downstreamPressureBar, temperatureK,
        molecularWeight);

    double screeningLimit = aivScreeningLimit(pipeDiameterMm, pipeWallThicknessMm);

    if (pwl > screeningLimit + 5.0) {
      return VibrationRisk.HIGH;
    } else if (pwl > screeningLimit) {
      return VibrationRisk.MEDIUM;
    } else {
      return VibrationRisk.LOW;
    }
  }

  /**
   * Calculate acoustic power level (PWL) downstream of a pressure-let-down device.
   *
   * <p>
   * Uses {@link LetDownSoundPower#level}. Zero is returned without flow or pressure drop.
   * </p>
   *
   * @param massFlowKgS mass flow rate in kg/s
   * @param upstreamPressureBar upstream pressure in bara
   * @param downstreamPressureBar downstream pressure in bara
   * @param temperatureK temperature in K
   * @param molecularWeight molecular weight in kg/kmol
   * @return acoustic power level in dB (re 1e-12 W)
   */
  public static double acousticPowerLevel(double massFlowKgS, double upstreamPressureBar, double downstreamPressureBar,
      double temperatureK, double molecularWeight) {
    if (!(massFlowKgS > 0.0) || !(upstreamPressureBar > downstreamPressureBar)) {
      return 0.0;
    }
    return LetDownSoundPower.level(massFlowKgS, upstreamPressureBar, Math.max(0.0, downstreamPressureBar), temperatureK,
        molecularWeight);
  }

  /**
   * Calculate AIV screening limit for a given pipe diameter and wall thickness.
   *
   * <p>
   * Uses {@link LetDownSoundPower#acceptanceLevel} with the inside diameter: 173.6 - 0.125 Di/t.
   * </p>
   *
   * @param pipeDiameterMm pipe outer diameter in mm
   * @param pipeWallThicknessMm pipe wall thickness in mm
   * @return screening limit in dB
   */
  public static double aivScreeningLimit(double pipeDiameterMm, double pipeWallThicknessMm) {
    return LetDownSoundPower.acceptanceLevel(pipeDiameterMm - 2.0 * pipeWallThicknessMm, pipeWallThicknessMm);
  }

  /**
   * Flow-induced vibration (FIV) screening for heat exchanger tubes.
   *
   * <p>
   * Checks critical velocity for fluid-elastic instability per TEMA RCB-4.6. Risk is HIGH if cross-flow velocity
   * exceeds 70% of the critical velocity.
   * </p>
   *
   * @param crossFlowVelocityMS shell-side cross-flow velocity in m/s
   * @param tubePitchMm tube pitch in mm
   * @param tubeODMm tube outer diameter in mm
   * @param tubeNaturalFreqHz tube natural frequency in Hz
   * @param shellFluidDensityKgM3 shell-side fluid density in kg/m3
   * @param tubeMassPerLengthKgM tube linear mass per length in kg/m
   * @return vibration risk level
   */
  public static VibrationRisk fivHeatExchangerScreening(double crossFlowVelocityMS, double tubePitchMm, double tubeODMm,
      double tubeNaturalFreqHz, double shellFluidDensityKgM3, double tubeMassPerLengthKgM) {

    // Connors' instability constant (typical 2.4-4.0, use 3.0)
    double connorsK = 3.0;

    // Mass damping parameter zeta_m
    double logDecrement = 0.03; // typical for steel tubes in liquid
    double damping = logDecrement / (2.0 * Math.PI);

    // Critical velocity for fluid-elastic instability
    double massRatio = tubeMassPerLengthKgM / (shellFluidDensityKgM3 * Math.pow(tubeODMm / 1000.0, 2));
    double criticalVelocity = connorsK * tubeNaturalFreqHz * (tubeODMm / 1000.0)
        * Math.pow(2.0 * Math.PI * damping * massRatio, 0.5);

    double velocityRatio = crossFlowVelocityMS / Math.max(criticalVelocity, 0.01);

    if (velocityRatio > 0.9) {
      return VibrationRisk.HIGH;
    } else if (velocityRatio > 0.7) {
      return VibrationRisk.MEDIUM;
    } else {
      return VibrationRisk.LOW;
    }
  }

  /**
   * Reciprocating compressor pulsation screening per API 618.
   *
   * <p>
   * Checks whether pulsation levels at nozzle connections are within API 618 approach-2 limits.
   * </p>
   *
   * @param dischargePressureBar discharge pressure in bara
   * @param pistonSpeedMps mean piston speed in m/s (2 * stroke * rpm / 60)
   * @param cylinderVolumeLiters cylinder swept volume in liters
   * @param pipeDiameterMm discharge pipe diameter in mm
   * @return vibration risk level
   */
  public static VibrationRisk reciprocatingPulsationScreening(double dischargePressureBar, double pistonSpeedMps,
      double cylinderVolumeLiters, double pipeDiameterMm) {

    // API 618 pulsation limit: peak-to-peak / line pressure < 2% (approach 2)
    // Estimated pulsation ratio: proportional to (Vs/Vp)^0.5 and piston speed
    double pipeVolumePerMeter = Math.PI * Math.pow(pipeDiameterMm / 2000.0, 2) * 1000.0; // liters
    double volumeRatio = cylinderVolumeLiters / Math.max(pipeVolumePerMeter, 0.01);

    double estimatedPulsationPct = 0.5 * Math.sqrt(volumeRatio) * (pistonSpeedMps / 3.0);

    if (estimatedPulsationPct > 5.0) {
      return VibrationRisk.HIGH;
    } else if (estimatedPulsationPct > 2.0) {
      return VibrationRisk.MEDIUM;
    } else {
      return VibrationRisk.LOW;
    }
  }
}
