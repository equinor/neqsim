package neqsim.process.equipment.distillation;

import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.Stream;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Short-cut distillation column using the Fenske-Underwood-Gilliland (FUG) method.
 *
 * <p>
 * This class provides rapid conceptual design estimates for distillation columns without requiring full rigorous
 * tray-by-tray calculations. It calculates:
 * </p>
 * <ul>
 * <li>Minimum number of stages (Fenske equation)</li>
 * <li>Minimum reflux ratio (Underwood equations)</li>
 * <li>Actual number of stages for a given reflux ratio (Gilliland correlation)</li>
 * <li>Optimal feed tray location (Kirkbride equation)</li>
 * <li>Condenser and reboiler duties</li>
 * </ul>
 *
 * <p>
 * The user must specify the light key component, heavy key component, and desired recoveries or product compositions.
 * Products are saturated vapor from a partial condenser and saturated liquid from a reboiler. Their pressures default
 * to the feed pressure. Duties are enthalpy-balance estimates without heat losses. Relative volatilities use the feed
 * EOS vapor-liquid equilibrium: the flashed phases for a two-phase feed, its bubble-point equilibrium for a subcooled
 * liquid, or its dew-point equilibrium for a superheated vapor, all at the feed pressure. Single-phase sensible
 * heating/cooling is included in the approximate Underwood feed quality. This is a feed-based shortcut, not a rigorous
 * column or a condenser/reboiler-average volatility guarantee.
 * </p>
 *
 * @author NeqSim
 * @version 1.0
 */
public class ShortcutDistillationColumn extends ProcessEquipmentBaseClass implements DistillationInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(ShortcutDistillationColumn.class);

  /** Feed stream. */
  private StreamInterface feedStream;

  /** Light key component name. */
  private String lightKey;

  /** Heavy key component name. */
  private String heavyKey;

  /** Recovery of light key in distillate (molar fraction, 0 to 1). */
  private double lightKeyRecoveryDistillate = 0.99;

  /** Recovery of heavy key in bottoms (molar fraction, 0 to 1). */
  private double heavyKeyRecoveryBottoms = 0.99;

  /** Reflux ratio multiplier (actual / minimum). */
  private double refluxRatioMultiplier = 1.2;

  /** Condenser pressure in bara. */
  private double condenserPressure = -1.0;

  /** Reboiler pressure in bara (default = feed pressure). */
  private double reboilerPressure = -1.0;

  // --- Results ---
  /** Minimum number of theoretical stages (Fenske). */
  private double nMin = 0.0;

  /** Minimum reflux ratio (Underwood). */
  private double rMin = 0.0;

  /** Actual number of theoretical stages (Gilliland). */
  private double nActual = 0.0;

  /** Actual reflux ratio. */
  private double rActual = 0.0;

  /** Optimal feed tray number from top (Kirkbride). */
  private int feedTrayNumber = 0;

  /** Condenser duty in Watts. */
  private volatile double condenserDuty = 0.0;

  /** Reboiler duty in Watts. */
  private volatile double reboilerDuty = 0.0;

  /** Relative volatility of light key to heavy key. */
  private double alphaLKHK = 0.0;

  /** Equilibrium state used for the component relative volatilities. */
  private volatile String volatilityBasis;

  /** Underwood feed quality (liquid fraction at saturation, enthalpy correction outside). */
  private volatile double feedQuality = Double.NaN;

  /** Distillate stream. */
  private StreamInterface distillateStream;

  /** Bottoms stream. */
  private StreamInterface bottomsStream;

  /** Flag indicating if the column has been solved. */
  private boolean solved = false;

  /**
   * Constructor for ShortcutDistillationColumn.
   *
   * @param name column name
   */
  public ShortcutDistillationColumn(String name) {
    super(name);
  }

  /**
   * Constructor for ShortcutDistillationColumn.
   *
   * @param name column name
   * @param feedStream the feed stream
   */
  public ShortcutDistillationColumn(String name, StreamInterface feedStream) {
    super(name);
    this.feedStream = feedStream;
  }

  /**
   * Set the feed stream.
   *
   * @param feedStream the feed stream
   */
  public void setFeedStream(StreamInterface feedStream) {
    this.feedStream = feedStream;
  }

  /**
   * Set the light key component.
   *
   * @param componentName light key component name
   */
  public void setLightKey(String componentName) {
    this.lightKey = componentName;
  }

  /**
   * Set the heavy key component.
   *
   * @param componentName heavy key component name
   */
  public void setHeavyKey(String componentName) {
    this.heavyKey = componentName;
  }

  /**
   * Set the recovery of light key in the distillate (mole fraction 0 to 1).
   *
   * @param recovery light key recovery in distillate (default 0.99)
   */
  public void setLightKeyRecoveryDistillate(double recovery) {
    this.lightKeyRecoveryDistillate = recovery;
  }

  /**
   * Set the recovery of heavy key in the bottoms (mole fraction 0 to 1).
   *
   * @param recovery heavy key recovery in bottoms (default 0.99)
   */
  public void setHeavyKeyRecoveryBottoms(double recovery) {
    this.heavyKeyRecoveryBottoms = recovery;
  }

  /**
   * Set the reflux ratio multiplier (R_actual / R_minimum). Default is 1.2.
   *
   * @param multiplier ratio of actual to minimum reflux (must be &gt; 1.0)
   * @throws IllegalArgumentException if the multiplier is non-finite or not greater than one
   */
  public void setRefluxRatioMultiplier(double multiplier) {
    if (!Double.isFinite(multiplier) || multiplier <= 1.0) {
      throw new IllegalArgumentException("Reflux ratio multiplier must be finite and greater than 1.0: " + multiplier);
    }
    this.refluxRatioMultiplier = multiplier;
  }

  /**
   * Set the condenser pressure.
   *
   * @param pressure condenser pressure in bara
   */
  public void setCondenserPressure(double pressure) {
    this.condenserPressure = pressure;
  }

  /**
   * Set the condenser pressure with units.
   *
   * @param pressure condenser pressure
   * @param unit pressure unit (e.g., "bara", "barg")
   */
  public void setCondenserPressure(double pressure, String unit) {
    if ("barg".equals(unit)) {
      this.condenserPressure = pressure + 1.01325;
    } else {
      this.condenserPressure = pressure;
    }
  }

  /**
   * Set the reboiler pressure.
   *
   * @param pressure reboiler pressure in bara
   */
  public void setReboilerPressure(double pressure) {
    this.reboilerPressure = pressure;
  }

  /** {@inheritDoc} */
  @Override
  public void setNumberOfTrays(int number) {
    // Not used directly — number of trays is calculated
    logger.info("ShortcutDistillationColumn calculates stages; setNumberOfTrays ignored.");
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    solved = false;
    nActual = 0.0;
    nMin = 0.0;
    rMin = 0.0;
    rActual = 0.0;
    alphaLKHK = 0.0;
    volatilityBasis = null;
    feedQuality = Double.NaN;
    feedTrayNumber = 0;
    condenserDuty = 0.0;
    reboilerDuty = 0.0;
    distillateStream = null;
    bottomsStream = null;
    // Recheck stored input for systems restored from older serialized configurations.
    if (!Double.isFinite(refluxRatioMultiplier) || refluxRatioMultiplier <= 1.0) {
      throw new IllegalArgumentException(
          "Reflux ratio multiplier must be finite and greater than 1.0: " + refluxRatioMultiplier);
    }
    if (feedStream == null) {
      throw new IllegalStateException("Feed stream not set for " + getName());
    }
    if (lightKey == null || heavyKey == null) {
      throw new IllegalStateException("Light key and heavy key must be set for " + getName());
    }

    SystemInterface feedFluid = feedStream.getFluid().clone();
    double feedPressure = feedFluid.getPressure();

    if (condenserPressure < 0) {
      condenserPressure = feedPressure;
    }
    if (reboilerPressure < 0) {
      reboilerPressure = feedPressure;
    }

    // Run a TP flash on the feed to get equilibrium K-values
    ThermodynamicOperations feedOps = new ThermodynamicOperations(feedFluid);
    feedOps.TPflash();
    feedFluid.init(2);

    // Get feed composition and K-values
    int lkIdx = feedFluid.getPhase(0).getComponent(lightKey).getComponentNumber();
    int hkIdx = feedFluid.getPhase(0).getComponent(heavyKey).getComponentNumber();
    int numComponents = feedFluid.getNumberOfComponents();

    // Use a real EOS vapor-liquid equilibrium on either side of each saturation boundary.
    // Do not change the feed state or silently substitute Wilson estimates for a missing phase.
    SystemInterface equilibrium = feedFluid;
    int gasPhaseIndex = findPhaseIndex(feedFluid, "gas");
    int liquidPhaseIndex = findLiquidPhaseIndex(feedFluid);
    if (gasPhaseIndex >= 0 && liquidPhaseIndex >= 0 && gasPhaseIndex != liquidPhaseIndex) {
      volatilityBasis = "FEED_VLE";
      feedQuality = computeFeedQuality(feedFluid);
    } else if (feedFluid.getNumberOfPhases() == 1) {
      boolean vaporFeed = feedFluid.getPhase(0).getType() == PhaseType.GAS;
      equilibrium = feedFluid.clone();
      saturate(equilibrium, vaporFeed, "feed volatility reference");
      gasPhaseIndex = findPhaseIndex(equilibrium, "gas");
      liquidPhaseIndex = findLiquidPhaseIndex(equilibrium);
      feedQuality = computeSinglePhaseFeedQuality(feedFluid, equilibrium, vaporFeed);
      volatilityBasis = vaporFeed ? "FEED_DEW_POINT" : "FEED_BUBBLE_POINT";
    } else {
      throw new IllegalStateException("Shortcut column requires a vapor-liquid equilibrium basis for " + getName());
    }
    if (gasPhaseIndex < 0 || liquidPhaseIndex < 0 || gasPhaseIndex == liquidPhaseIndex) {
      throw new IllegalStateException("Missing equilibrium phases for shortcut volatility for " + getName());
    }
    double[] kValues = new double[numComponents];
    for (int i = 0; i < numComponents; i++) {
      double yi = equilibrium.getPhase(gasPhaseIndex).getComponent(i).getx();
      double xi = equilibrium.getPhase(liquidPhaseIndex).getComponent(i).getx();
      kValues[i] = (xi > 1.0e-20) ? yi / xi : 1.0e10;
    }

    double kLK = kValues[lkIdx];
    double kHK = kValues[hkIdx];
    alphaLKHK = kLK / kHK;

    if (!Double.isFinite(alphaLKHK) || alphaLKHK <= 1.0) {
      logger.error("Relative volatility alpha_LK/HK <= 1.0 (" + alphaLKHK
          + "). Light key is less volatile than heavy key. Check key assignment.");
      solved = false;
      return;
    }

    // Relative volatilities for all components
    double[] alpha = new double[numComponents];
    for (int i = 0; i < numComponents; i++) {
      alpha[i] = kValues[i] / kHK;
    }

    // Feed composition (mole fractions)
    double[] zFeed = new double[numComponents];
    for (int i = 0; i < numComponents; i++) {
      zFeed[i] = feedFluid.getPhase(0).getComponent(i).getz();
    }

    // ============================
    // 1. FENSKE — Minimum Stages
    // ============================
    // Nmin = ln[(xLK_D/xHK_D) * (xHK_B/xLK_B)] / ln(alpha_LK/HK)
    double xLK_D = boundedSplitFraction(lightKeyRecoveryDistillate);
    double xHK_D = boundedSplitFraction(1.0 - heavyKeyRecoveryBottoms);
    double xLK_B = boundedSplitFraction(1.0 - lightKeyRecoveryDistillate);
    double xHK_B = boundedSplitFraction(heavyKeyRecoveryBottoms);

    nMin = Math.log((xLK_D / xHK_D) * (xHK_B / xLK_B)) / Math.log(alphaLKHK);

    // ============================
    // 2. UNDERWOOD — Minimum Reflux
    // ============================
    // Solve for theta: sum(alpha_i * z_i / (alpha_i - theta)) = 1 - q
    // where q = feed quality (1.0 for saturated liquid, 0.0 for saturated vapor)
    double q = feedQuality;

    // Find theta between 1 and alpha_LK/HK using bisection
    double theta = solveUnderwood(alpha, zFeed, q, numComponents);

    // Calculate Rmin from: Rmin + 1 = sum(alpha_i * xD_i / (alpha_i - theta))
    // Estimate distillate composition for Underwood
    double[] xD = estimateDistillateComposition(zFeed, alpha, numComponents, lkIdx, hkIdx);

    double rMinPlusOne = 0.0;
    for (int i = 0; i < numComponents; i++) {
      if (xD[i] > 1.0e-15 && Math.abs(alpha[i] - theta) > 1.0e-10) {
        rMinPlusOne += alpha[i] * xD[i] / (alpha[i] - theta);
      }
    }
    rMin = Math.max(rMinPlusOne - 1.0, 0.0);

    // ============================
    // 3. GILLILAND — Actual Stages
    // ============================
    rActual = rMin * refluxRatioMultiplier;

    double X = (rActual - rMin) / (rActual + 1.0);
    // Molokanov correlation (improved Gilliland)
    if (!Double.isFinite(rActual) || !Double.isFinite(X) || X <= 0.0 || X > 1.0) {
      throw new IllegalStateException(
          "Operating reflux must be finite and above the calculated minimum reflux for " + getName());
    }
    double Y = 1.0 - Math.exp((1.0 + 54.4 * X) / (11.0 + 117.2 * X) * (X - 1.0) / Math.sqrt(X));
    if (!Double.isFinite(Y) || Y < 0.0 || Y >= 1.0) {
      throw new IllegalStateException("Gilliland stage count is not representable for " + getName()
          + "; increase the operating reflux above minimum reflux.");
    }

    // Y = (N - Nmin) / (N + 1), solve for N
    double stages = (Y + nMin) / (1.0 - Y);
    if (!Double.isFinite(stages) || stages <= 0.0 || stages > Integer.MAX_VALUE - 1.0) {
      throw new IllegalStateException("Gilliland stage count exceeds the supported tray range for " + getName()
          + "; increase the operating reflux above minimum reflux.");
    }
    nActual = stages;

    // ============================
    // 4. KIRKBRIDE — Feed Tray
    // ============================
    double zLK_F = zFeed[lkIdx];
    double zHK_F = zFeed[hkIdx];
    double B_over_D = computeBottomsToDistillateRatio(zFeed, alpha, numComponents, lkIdx, hkIdx);
    // Convert key amounts per feed mole to normalized product mole fractions.
    double distillateFraction = 1.0 / (1.0 + B_over_D);
    double bottomsFraction = B_over_D * distillateFraction;
    double xHK_distillate = xHK_D * zHK_F / distillateFraction;
    double xLK_bottoms = xLK_B * zLK_F / bottomsFraction;

    double kirkbrideRatio = 0.0;
    if (xLK_bottoms > 1.0e-15 && B_over_D > 1.0e-15) {
      // Kirkbride: N_rectifying / N_stripping; the composition ratio is squared.
      double compositionRatio = xLK_bottoms / xHK_distillate;
      kirkbrideRatio = Math.pow((zHK_F / zLK_F) * compositionRatio * compositionRatio * B_over_D, 0.206);
    }

    double nRectifying = nActual * kirkbrideRatio / (1.0 + kirkbrideRatio);
    if (!Double.isFinite(nRectifying) || nRectifying < 0.0 || nRectifying > nActual) {
      throw new IllegalStateException("Kirkbride feed tray is outside the calculated stage range for " + getName());
    }
    feedTrayNumber = (int) Math.round(nRectifying) + 1;

    // ============================
    // 5. CONDENSER & REBOILER DUTY
    // ============================
    try {
      calculateProductsAndDuties(feedFluid, alpha, numComponents, lkIdx, hkIdx);
    } catch (RuntimeException failure) {
      nActual = 0.0;
      feedTrayNumber = 0;
      throw failure;
    }

    solved = true;
  }

  /**
   * Estimate the Underwood liquid feed quality outside the two-phase region. The usual enthalpy definition q = (hV -
   * hF) / (hV - hL) uses the two limiting phase molar enthalpies at the feed saturation point (J/mol). The saturated
   * phase matching the feed composition is liquid at the bubble point and vapor at the dew point. Consequently q tends
   * to one and zero, respectively, as the single-phase feed approaches saturation. The difference of the incipient
   * equilibrium phase enthalpies is a local latent-heat approximation for a mixture.
   *
   * @param feedFluid flashed single-phase feed at its actual temperature
   * @param saturation validated feed-composition saturation at the same pressure
   * @param vaporFeed true for a vapor feed referenced to the dew point
   * @return finite, unclipped Underwood feed quality (may be above one or below zero)
   */
  private double computeSinglePhaseFeedQuality(SystemInterface feedFluid, SystemInterface saturation,
      boolean vaporFeed) {
    // saturate() initializes the two distinct equilibrium roots before we read their molar enthalpies.
    double liquidEnthalpy = saturation.getPhase(1).getEnthalpy("J/mol");
    double vaporEnthalpy = saturation.getPhase(0).getEnthalpy("J/mol");
    double latentEnthalpy = vaporEnthalpy - liquidEnthalpy;
    double feedEnthalpy = feedFluid.getEnthalpy("J/mol");
    if (!Double.isFinite(latentEnthalpy) || latentEnthalpy <= 0.0 || !Double.isFinite(feedEnthalpy)) {
      throw new IllegalStateException("Invalid feed reference enthalpy for shortcut column " + getName());
    }
    double sensibleEnthalpy = (vaporFeed ? vaporEnthalpy : liquidEnthalpy) - feedEnthalpy;
    double quality = (vaporFeed ? 0.0 : 1.0) + sensibleEnthalpy / latentEnthalpy;
    if (!Double.isFinite(quality)) {
      throw new IllegalStateException("Invalid feed quality for shortcut column " + getName());
    }
    return quality;
  }

  /**
   * Compute feed quality parameter q. q = 1 for saturated liquid, q = 0 for saturated vapor.
   *
   * @param feedFluid the feed fluid after flash
   * @return feed quality q
   */
  private double computeFeedQuality(SystemInterface feedFluid) {
    if (feedFluid.getNumberOfPhases() == 1) {
      if (feedFluid.getPhase(0).getType() == PhaseType.GAS) {
        return 0.0; // Saturated vapor
      } else {
        return 1.0; // Saturated liquid
      }
    }
    int gasPhaseIndex = findPhaseIndex(feedFluid, "gas");
    int liquidPhaseIndex = findLiquidPhaseIndex(feedFluid);
    if (gasPhaseIndex >= 0 && liquidPhaseIndex >= 0 && gasPhaseIndex != liquidPhaseIndex) {
      double vaporMoles = Math.max(0.0, feedFluid.getPhase(gasPhaseIndex).getNumberOfMolesInPhase());
      double liquidMoles = Math.max(0.0, feedFluid.getPhase(liquidPhaseIndex).getNumberOfMolesInPhase());
      double totalMoles = vaporMoles + liquidMoles;
      if (totalMoles > 1.0e-20) {
        return liquidMoles / totalMoles;
      }
    }
    return 1.0 - feedFluid.getBeta();
  }

  /**
   * Find a phase by phase type name.
   *
   * @param system thermodynamic system to inspect
   * @param phaseTypeName phase type name to find
   * @return phase index, or {@code -1} if absent
   */
  private int findPhaseIndex(SystemInterface system, String phaseTypeName) {
    for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
      if (phaseTypeName.equals(system.getPhase(phaseIndex).getPhaseTypeName())) {
        return phaseIndex;
      }
    }
    return -1;
  }

  /**
   * Find a liquid-like phase index.
   *
   * @param system thermodynamic system to inspect
   * @return liquid-like phase index, or {@code -1} if absent
   */
  private int findLiquidPhaseIndex(SystemInterface system) {
    for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
      String phaseTypeName = system.getPhase(phaseIndex).getPhaseTypeName();
      if ("liquid".equals(phaseTypeName) || "oil".equals(phaseTypeName) || "aqueous".equals(phaseTypeName)) {
        return phaseIndex;
      }
    }
    for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
      if (!"gas".equals(system.getPhase(phaseIndex).getPhaseTypeName())) {
        return phaseIndex;
      }
    }
    return -1;
  }

  /**
   * Solve the Underwood equation for theta using bisection.
   *
   * @param alpha relative volatilities
   * @param zFeed feed composition
   * @param q feed quality
   * @param n number of components
   * @return theta value
   */
  private double solveUnderwood(double[] alpha, double[] zFeed, double q, int n) {
    // theta is between alpha_HK (=1.0) and alpha_LK
    double thetaLow = 1.0 + 1.0e-6;
    double thetaHigh = alphaLKHK - 1.0e-6;

    for (int iter = 0; iter < 200; iter++) {
      double thetaMid = 0.5 * (thetaLow + thetaHigh);
      double fMid = underwoodFunction(alpha, zFeed, thetaMid, q, n);

      if (Math.abs(fMid) < 1.0e-10 || (thetaHigh - thetaLow) < 1.0e-12) {
        return thetaMid;
      }

      double fLow = underwoodFunction(alpha, zFeed, thetaLow, q, n);
      if (fLow * fMid < 0.0) {
        thetaHigh = thetaMid;
      } else {
        thetaLow = thetaMid;
      }
    }
    return 0.5 * (thetaLow + thetaHigh);
  }

  /**
   * Evaluate the Underwood function: sum(alpha_i * z_i / (alpha_i - theta)) - (1 - q).
   *
   * @param alpha relative volatilities
   * @param zFeed feed composition
   * @param theta current theta estimate
   * @param q feed quality
   * @param n number of components
   * @return function value
   */
  private double underwoodFunction(double[] alpha, double[] zFeed, double theta, double q, int n) {
    double sum = 0.0;
    for (int i = 0; i < n; i++) {
      if (Math.abs(alpha[i] - theta) > 1.0e-10) {
        sum += alpha[i] * zFeed[i] / (alpha[i] - theta);
      }
    }
    return sum - (1.0 - q);
  }

  /**
   * Estimate distillate composition based on key component recoveries.
   *
   * @param zFeed feed composition
   * @param alpha relative volatilities
   * @param n number of components
   * @param lkIdx light key index
   * @param hkIdx heavy key index
   * @return estimated distillate mole fractions (normalized)
   */
  private double[] estimateDistillateComposition(double[] zFeed, double[] alpha, int n, int lkIdx, int hkIdx) {
    double[] xD = new double[n];
    double[] distillateFractions = estimateDistillateFractions(alpha, n, lkIdx, hkIdx);
    double totalD = 0.0;

    for (int i = 0; i < n; i++) {
      xD[i] = zFeed[i] * distillateFractions[i];
      totalD += xD[i];
    }

    // Normalize
    if (totalD > 0.0) {
      for (int i = 0; i < n; i++) {
        xD[i] /= totalD;
      }
    }
    return xD;
  }

  /**
   * Compute bottoms to distillate molar ratio.
   *
   * @param zFeed feed composition
   * @param alpha relative volatilities
   * @param n number of components
   * @param lkIdx light key index
   * @param hkIdx heavy key index
   * @return B/D ratio
   */
  private double computeBottomsToDistillateRatio(double[] zFeed, double[] alpha, int n, int lkIdx, int hkIdx) {
    double[] distillateFractions = estimateDistillateFractions(alpha, n, lkIdx, hkIdx);
    double totalD = 0.0;
    double totalB = 0.0;
    for (int i = 0; i < n; i++) {
      double distFrac = distillateFractions[i];
      totalD += zFeed[i] * distFrac;
      totalB += zFeed[i] * (1.0 - distFrac);
    }
    return (totalD > 1.0e-15) ? totalB / totalD : 1.0;
  }

  /**
   * Estimate component split fractions to the distillate product.
   *
   * @param alpha relative volatilities
   * @param n number of components
   * @param lkIdx light key index
   * @param hkIdx heavy key index
   * @return fraction of each feed component recovered in the distillate
   */
  private double[] estimateDistillateFractions(double[] alpha, int n, int lkIdx, int hkIdx) {
    double[] distillateFractions = new double[n];
    for (int i = 0; i < n; i++) {
      if (i == lkIdx) {
        distillateFractions[i] = lightKeyRecoveryDistillate;
      } else if (i == hkIdx) {
        distillateFractions[i] = 1.0 - heavyKeyRecoveryBottoms;
      } else if (alpha[i] > alphaLKHK) {
        distillateFractions[i] = 0.999;
      } else if (alpha[i] < 1.0) {
        distillateFractions[i] = 0.001;
      } else {
        double recovery = 1.0 / (1.0
            + Math.pow(alpha[i] / alphaLKHK, -nMin) * (1.0 - lightKeyRecoveryDistillate) / lightKeyRecoveryDistillate);
        distillateFractions[i] = recovery;
      }
      distillateFractions[i] = boundedSplitFraction(distillateFractions[i]);
    }
    return distillateFractions;
  }

  /**
   * Bound a component split fraction away from singular zero and one values.
   *
   * @param splitFraction split fraction to bound
   * @return finite split fraction between zero and one
   */
  private double boundedSplitFraction(double splitFraction) {
    if (!Double.isFinite(splitFraction)) {
      return 0.5;
    }
    return Math.max(1.0e-12, Math.min(1.0 - 1.0e-12, splitFraction));
  }

  /**
   * Flash a saturated product and require separate vapor and liquid roots.
   *
   * @param fluid product composition and pressure
   * @param dew true for vapor, false for liquid
   * @param location stream to identify if the flash fails
   */
  private void saturate(SystemInterface fluid, boolean dew, String location) {
    ThermodynamicOperations operations = new ThermodynamicOperations(fluid);
    try {
      if (dew) {
        operations.dewPointTemperatureFlash();
      } else {
        operations.bubblePointTemperatureFlash();
      }
      fluid.init(2);
    } catch (neqsim.util.exception.IsNaNException | RuntimeException failure) {
      throw new IllegalStateException(
          "Cannot calculate " + location + " saturation at " + fluid.getPressure() + " bara for " + getName(), failure);
    }
    if (fluid.getNumberOfPhases() != 2 || fluid.getPhase(0).getType() != PhaseType.GAS
        || !(fluid.getPhase(0).getMolarVolume() > fluid.getPhase(1).getMolarVolume() * 1.000001)
        || !Double.isFinite(fluid.getEnthalpy())) {
      throw new IllegalStateException("Invalid " + location + " saturation state for " + getName());
    }
    // A temperature step can stagnate near coalescing roots before the phase fugacities match.
    PhaseInterface gas = fluid.getPhase(0);
    PhaseInterface liquid = fluid.getPhase(1);
    double residual = 0.0;
    for (int i = 0; i < fluid.getNumberOfComponents(); i++) {
      residual += Math.abs(gas.getComponent(i).getx() * gas.getComponent(i).getFugacityCoefficient()
          - liquid.getComponent(i).getx() * liquid.getComponent(i).getFugacityCoefficient());
    }
    if (!Double.isFinite(residual) || residual > 1.0e-5) {
      throw new IllegalStateException("Unresolved " + location + " fugacity balance at " + fluid.getPressure()
          + " bara for " + getName() + ", normalized residual " + residual);
    }
  }

  /**
   * Balance a partial condenser with saturated inlet vapor, vapor product and equilibrium liquid reflux.
   *
   * @param feedFluid flashed column feed
   * @param alpha relative volatility array
   * @param n number of components
   * @param lkIdx light key index
   * @param hkIdx heavy key index
   */
  private void calculateProductsAndDuties(SystemInterface feedFluid, double[] alpha, int n, int lkIdx, int hkIdx) {
    double[] feedComponentMoles = getComponentMoles(feedFluid);
    double[] distillateFractions = estimateDistillateFractions(alpha, n, lkIdx, hkIdx);
    double[] distComp = new double[n];
    double[] botComp = new double[n];
    for (int i = 0; i < n; i++) {
      distComp[i] = Math.max(0.0, feedComponentMoles[i] * distillateFractions[i]);
      botComp[i] = Math.max(0.0, feedComponentMoles[i] - distComp[i]);
    }

    SystemInterface distFluid = feedFluid.clone();
    distFluid.setMolarFlowRates(distComp);
    if (condenserPressure > 0) {
      distFluid.setPressure(condenserPressure);
    }
    saturate(distFluid, true, "distillate");
    distFluid.initProperties();

    SystemInterface botFluid = feedFluid.clone();
    botFluid.setMolarFlowRates(botComp);
    if (reboilerPressure > 0) {
      botFluid.setPressure(reboilerPressure);
    }
    saturate(botFluid, false, "bottoms");
    botFluid.initProperties();

    // Combine the distillate and its incipient liquid at L/D = R to reconstruct the entering vapor.
    double refluxFlow = rActual * distFluid.getTotalNumberOfMoles();
    double[] vaporFlow = new double[n];
    for (int i = 0; i < n; i++) {
      vaporFlow[i] = distComp[i] + refluxFlow * distFluid.getPhase(1).getComponent(i).getx();
    }
    SystemInterface vapor = distFluid.clone();
    vapor.setMolarFlowRates(vaporFlow);
    saturate(vapor, true, "condenser inlet");
    double refluxEnthalpy = refluxFlow * distFluid.getPhase(1).getEnthalpy("J/mol");
    double cooling = distFluid.getEnthalpy() + refluxEnthalpy - vapor.getEnthalpy();
    double heating = distFluid.getEnthalpy() + botFluid.getEnthalpy() - feedFluid.getEnthalpy() - cooling;
    if (!Double.isFinite(cooling) || cooling > 0.0 || !Double.isFinite(heating)) {
      throw new IllegalStateException("Invalid shortcut heat balance for " + getName());
    }

    distillateStream = new Stream(getName() + " distillate", distFluid);
    bottomsStream = new Stream(getName() + " bottoms", botFluid);
    condenserDuty = cooling;
    reboilerDuty = heating;
  }

  /**
   * Get component mole amounts from all phases in a system.
   *
   * @param system thermodynamic system to inspect
   * @return component mole amounts
   */
  private double[] getComponentMoles(SystemInterface system) {
    double[] componentMoles = new double[system.getNumberOfComponents()];
    for (int componentIndex = 0; componentIndex < componentMoles.length; componentIndex++) {
      double componentTotal = 0.0;
      for (int phaseIndex = 0; phaseIndex < system.getNumberOfPhases(); phaseIndex++) {
        componentTotal += system.getPhase(phaseIndex).getComponent(componentIndex).getNumberOfMolesInPhase();
      }
      if (componentTotal <= 0.0) {
        componentTotal = system.getPhase(0).getComponent(componentIndex).getNumberOfmoles();
      }
      componentMoles[componentIndex] = Math.max(0.0, componentTotal);
    }
    return componentMoles;
  }

  /**
   * Get the minimum number of theoretical stages (Fenske).
   *
   * @return minimum number of stages
   */
  public double getMinimumNumberOfStages() {
    return nMin;
  }

  /**
   * Get the minimum reflux ratio (Underwood).
   *
   * @return minimum reflux ratio
   */
  public double getMinimumRefluxRatio() {
    return rMin;
  }

  /**
   * Get the actual number of theoretical stages (Gilliland).
   *
   * @return actual number of stages
   */
  public double getActualNumberOfStages() {
    return nActual;
  }

  /**
   * Get the actual reflux ratio.
   *
   * @return actual reflux ratio
   */
  public double getActualRefluxRatio() {
    return rActual;
  }

  /**
   * Get the estimated feed tray number, one-based from the top. The Kirkbride rectifying-to-stripping stage ratio
   * partitions the Gilliland stage count; the returned tray is the rounded rectifying count plus one.
   *
   * @return feed tray number
   */
  public int getFeedTrayNumber() {
    return feedTrayNumber;
  }

  /**
   * Get the condenser duty in Watts.
   *
   * @return condenser duty (negative = heat removed)
   */
  public double getCondenserDuty() {
    return condenserDuty;
  }

  /**
   * Get the reboiler duty in Watts.
   *
   * @return reboiler duty (positive = heat added)
   */
  public double getReboilerDuty() {
    return reboilerDuty;
  }

  /**
   * Get the relative volatility of light key to heavy key.
   *
   * @return alpha_LK/HK
   */
  public double getRelativeVolatility() {
    return alphaLKHK;
  }

  /**
   * Get the EOS equilibrium basis used for the shortcut volatility estimate.
   *
   * @return FEED_VLE, FEED_BUBBLE_POINT or FEED_DEW_POINT, or UNAVAILABLE before a reference is calculated
   */
  public String getVolatilityBasis() {
    return volatilityBasis == null ? "UNAVAILABLE" : volatilityBasis;
  }

  /**
   * Get the Underwood liquid feed quality. For two phases it is the liquid molar fraction; for a single phase it
   * includes the approximate sensible enthalpy correction.
   *
   * @return dimensionless quality, or NaN before calculation
   */
  public double getFeedQuality() {
    return volatilityBasis == null ? Double.NaN : feedQuality;
  }

  /**
   * Get the distillate (overhead) stream.
   *
   * @return distillate stream
   */
  public StreamInterface getDistillateStream() {
    return distillateStream;
  }

  /**
   * Get the bottoms stream.
   *
   * @return bottoms stream
   */
  public StreamInterface getBottomsStream() {
    return bottomsStream;
  }

  /**
   * Check if the column has been solved.
   *
   * @return true if solved
   */
  public boolean isSolved() {
    return solved;
  }

  /**
   * Get a complete results summary as JSON string.
   *
   * @return JSON string with all FUG results
   */
  public String getResultsJson() {
    JsonObject results = new JsonObject();
    results.addProperty("name", getName());
    results.addProperty("method", "Fenske-Underwood-Gilliland (FUG)");
    results.addProperty("lightKey", lightKey);
    results.addProperty("heavyKey", heavyKey);
    results.addProperty("lightKeyRecoveryDistillate", lightKeyRecoveryDistillate);
    results.addProperty("heavyKeyRecoveryBottoms", heavyKeyRecoveryBottoms);
    results.addProperty("relativeVolatility_LK_HK", alphaLKHK);
    results.addProperty("volatilityBasis", getVolatilityBasis());
    results.addProperty("feedQuality_Underwood", Double.isFinite(getFeedQuality()) ? feedQuality : null);
    results.addProperty("minimumStages_Fenske", nMin);
    results.addProperty("minimumRefluxRatio_Underwood", rMin);
    results.addProperty("actualRefluxRatio", rActual);
    results.addProperty("refluxRatioMultiplier", refluxRatioMultiplier);
    results.addProperty("actualStages_Gilliland", nActual);
    results.addProperty("feedTrayFromTop_Kirkbride", feedTrayNumber);
    results.addProperty("condenserDuty_W", condenserDuty);
    results.addProperty("reboilerDuty_W", reboilerDuty);
    results.addProperty("condenserPressure_bara", condenserPressure);
    results.addProperty("reboilerPressure_bara", reboilerPressure);
    results.addProperty("solved", solved);

    return new GsonBuilder().setPrettyPrinting().serializeSpecialFloatingPointValues().create().toJson(results);
  }

  /** {@inheritDoc} */
  @Override
  public String toJson() {
    return getResultsJson();
  }
}
