package neqsim.process.chemistry.flocculation;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Mechanistic breakdown of one evaluation of the flocculant response equations.
 *
 * <p>
 * The result is the bare output of the equations for one parameter set. It says nothing about whether the parameters
 * are calibrated; use {@link FlocculationPrediction} for a result that carries the calibration status and the
 * uncertainty band.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculationResult implements Serializable {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Active concentration in the water in mg/L. */
  private final double activeDoseMgL;

  /** Active dose per particle surface area in mg/m2. */
  private final double surfaceDoseMgPerM2;

  /** Fraction of the particle surface covered by polymer. */
  private final double surfaceCoverage;

  /** Collision efficiency relative to the efficiency at optimum dose. */
  private final double relativeCollisionEfficiency;

  /** Fraction of the primary particles that is not incorporated in flocs after mixing. */
  private final double unflocculatedFraction;

  /** Floc diameter in micrometre. */
  private final double flocDiameterUm;

  /** Settling or rise velocity of the flocs in m/s. */
  private final double flocVelocityMPerS;

  /** Fraction of the unflocculated primary particles removed in the separation zone. */
  private final double primaryRemovalFraction;

  /** Fraction of the flocs removed in the separation zone. */
  private final double flocRemovalFraction;

  /** Outlet concentration divided by inlet concentration. */
  private final double residualFraction;

  /** Outlet concentration in mg/L. */
  private final double outletConcentrationMgL;

  /** Particle Reynolds number of the flocs. */
  private final double flocReynoldsNumber;

  /**
   * Creates a result.
   *
   * @param activeDoseMgL active concentration in the water in mg/L
   * @param surfaceDoseMgPerM2 active dose per particle surface area in mg/m2
   * @param surfaceCoverage fraction of the particle surface covered by polymer
   * @param relativeCollisionEfficiency collision efficiency relative to the efficiency at optimum dose
   * @param unflocculatedFraction fraction of the primary particles not incorporated in flocs
   * @param flocDiameterUm floc diameter in micrometre
   * @param flocVelocityMPerS settling or rise velocity of the flocs in m/s
   * @param primaryRemovalFraction fraction of the unflocculated primary particles removed
   * @param flocRemovalFraction fraction of the flocs removed
   * @param residualFraction outlet concentration divided by inlet concentration
   * @param outletConcentrationMgL outlet concentration in mg/L
   * @param flocReynoldsNumber particle Reynolds number of the flocs
   */
  FlocculationResult(double activeDoseMgL, double surfaceDoseMgPerM2, double surfaceCoverage,
      double relativeCollisionEfficiency, double unflocculatedFraction, double flocDiameterUm, double flocVelocityMPerS,
      double primaryRemovalFraction, double flocRemovalFraction, double residualFraction, double outletConcentrationMgL,
      double flocReynoldsNumber) {
    this.activeDoseMgL = activeDoseMgL;
    this.surfaceDoseMgPerM2 = surfaceDoseMgPerM2;
    this.surfaceCoverage = surfaceCoverage;
    this.relativeCollisionEfficiency = relativeCollisionEfficiency;
    this.unflocculatedFraction = unflocculatedFraction;
    this.flocDiameterUm = flocDiameterUm;
    this.flocVelocityMPerS = flocVelocityMPerS;
    this.primaryRemovalFraction = primaryRemovalFraction;
    this.flocRemovalFraction = flocRemovalFraction;
    this.residualFraction = residualFraction;
    this.outletConcentrationMgL = outletConcentrationMgL;
    this.flocReynoldsNumber = flocReynoldsNumber;
  }

  /**
   * Returns the active concentration in the water.
   *
   * @return active dose in mg/L
   */
  public double getActiveDoseMgL() {
    return activeDoseMgL;
  }

  /**
   * Returns the active dose per particle surface area.
   *
   * @return surface dose in mg/m2
   */
  public double getSurfaceDoseMgPerM2() {
    return surfaceDoseMgPerM2;
  }

  /**
   * Returns the fraction of the particle surface covered by polymer.
   *
   * @return surface coverage, 0 to 1
   */
  public double getSurfaceCoverage() {
    return surfaceCoverage;
  }

  /**
   * Returns the collision efficiency relative to the efficiency at optimum dose.
   *
   * @return relative collision efficiency, 0 to 1
   */
  public double getRelativeCollisionEfficiency() {
    return relativeCollisionEfficiency;
  }

  /**
   * Returns the fraction of the primary particles that is not incorporated in flocs after mixing.
   *
   * @return unflocculated fraction, 0 to 1
   */
  public double getUnflocculatedFraction() {
    return unflocculatedFraction;
  }

  /**
   * Returns the floc diameter.
   *
   * @return floc diameter in micrometre
   */
  public double getFlocDiameterUm() {
    return flocDiameterUm;
  }

  /**
   * Returns the settling or rise velocity of the flocs.
   *
   * @return floc velocity in m/s
   */
  public double getFlocVelocityMPerS() {
    return flocVelocityMPerS;
  }

  /**
   * Returns the fraction of the unflocculated primary particles removed in the separation zone.
   *
   * @return primary particle removal, 0 to 1
   */
  public double getPrimaryRemovalFraction() {
    return primaryRemovalFraction;
  }

  /**
   * Returns the fraction of the flocs removed in the separation zone.
   *
   * @return floc removal, 0 to 1
   */
  public double getFlocRemovalFraction() {
    return flocRemovalFraction;
  }

  /**
   * Returns the outlet concentration divided by the inlet concentration.
   *
   * @return residual fraction, 0 to 1
   */
  public double getResidualFraction() {
    return residualFraction;
  }

  /**
   * Returns the removal efficiency.
   *
   * @return one minus the residual fraction
   */
  public double getRemovalFraction() {
    return 1.0 - residualFraction;
  }

  /**
   * Returns the outlet concentration.
   *
   * @return outlet concentration in mg/L
   */
  public double getOutletConcentrationMgL() {
    return outletConcentrationMgL;
  }

  /**
   * Returns the particle Reynolds number of the flocs.
   *
   * @return Reynolds number based on the floc diameter and velocity
   */
  public double getFlocReynoldsNumber() {
    return flocReynoldsNumber;
  }

  /**
   * Tells whether the flocs settle in the Stokes regime the velocity equation assumes.
   *
   * @return true when the floc Reynolds number is at most 1
   */
  public boolean isStokesRegime() {
    return flocReynoldsNumber <= 1.0;
  }

  /**
   * Exports the result.
   *
   * @return ordered map of the result
   */
  public Map<String, Object> toMap() {
    Map<String, Object> map = new LinkedHashMap<String, Object>();
    map.put("activeDoseMgL", Double.valueOf(activeDoseMgL));
    map.put("surfaceDoseMgPerM2", Double.valueOf(surfaceDoseMgPerM2));
    map.put("surfaceCoverage", Double.valueOf(surfaceCoverage));
    map.put("relativeCollisionEfficiency", Double.valueOf(relativeCollisionEfficiency));
    map.put("unflocculatedFraction", Double.valueOf(unflocculatedFraction));
    map.put("flocDiameterUm", Double.valueOf(flocDiameterUm));
    map.put("flocVelocityMPerS", Double.valueOf(flocVelocityMPerS));
    map.put("flocReynoldsNumber", Double.valueOf(flocReynoldsNumber));
    map.put("primaryRemovalFraction", Double.valueOf(primaryRemovalFraction));
    map.put("flocRemovalFraction", Double.valueOf(flocRemovalFraction));
    map.put("residualFraction", Double.valueOf(residualFraction));
    map.put("outletConcentrationMgL", Double.valueOf(outletConcentrationMgL));
    return map;
  }
}
