package neqsim.process.equipment.flare;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.process.mechanicaldesign.flare.FlareMechanicalDesign;

/**
 * FlareStack: Combusts relief gas and computes heat release, emissions, radiation and tip backpressure.
 *
 * <p>
 * Combustion: an open flare takes its air from the surroundings, so the heat release is the net heating value (ISO
 * 6976) of the gas times the burning efficiency. Assist air does not limit it, unless
 * {@link #setCombustionLimitedByAssistAir(boolean)} is used. Gases that do not burn, such as nitrogen and CO2, add no
 * heat.
 * </p>
 *
 * <p>
 * Radiation models. Both spread the same radiated power, chi_r * Q, and assume a receiver that faces the flame:
 * <ul>
 * <li>POINT_SOURCE: q = chi_r * Q / (4 pi R^2), with all heat at the tip</li>
 * <li>CHAMBERLAIN: line source along a flame that is tilted by the wind, with optional atmospheric attenuation</li>
 * </ul>
 *
 * <p>
 * Tip ΔP/backpressure:
 * <ul>
 * <li>ΔP_tip = K_tip * 0.5 * rho_exit * u_exit^2</li>
 * </ul>
 *
 * <p>
 * NOTES:
 * <ul>
 * <li>Coefficients for the line source are exposed so you can calibrate to your standard/vendor.</li>
 * <li>This is an engineering model; validate before use for regulatory work.</li>
 * </ul>
 *
 * @author esol
 */
public class FlareStack extends ProcessEquipmentBaseClass {
  private static final long serialVersionUID = 1L;
  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(FlareStack.class);

  /** Retains sizing inputs and results across plant reports and design runs. */
  private FlareMechanicalDesign mechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public void initMechanicalDesign() {
    getMechanicalDesign();
  }

  /** {@inheritDoc} */
  @Override
  public FlareMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> mechanicalDesign,
        () -> mechanicalDesign = new FlareMechanicalDesign(this));
  }

  // Connections
  private StreamInterface reliefInlet; // gas to be flared
  private StreamInterface airAssist; // optional
  private StreamInterface steamAssist; // optional

  // Tip/stack geometry
  private double tipDiameter_m = 0.3; // m
  private double tipElevation_m = 40.0; // m (centerline)

  // Ambient
  private double ambientTempK = 288.15;
  private double ambientPressBar = 1.01325;
  private double windSpeed10m = 2.0; // m/s (neutral stability)

  // Combustion parameters
  private double burningEfficiency = 0.985; // fraction of fuel oxidized
  private double radiantFraction = 0.18; // used in POINT_SOURCE
  private double so2Conversion = 1.0; // fraction S → SO2
  private double unburnedTHCFraction = 0.005; // mass fraction of C to THC
  private double coFraction = 0.003; // mass fraction of C to CO
  private double excessAirFrac = 0.0; // additional O2 in airAssist
  /** True for a closed flare that gets no other air than the assist air. */
  private boolean combustionLimitedByAssistAir = false;
  /**
   * NOx factor in g per MJ of gross heat. 0.068 lb per million Btu for elevated flares, US EPA AP-42 section 13.5,
   * table 13.5-1.
   */
  private double noxEmissionFactor = 0.0292;

  // Cached values from the last run for mass balance reporting
  private double inletMassKgPerSec = Double.NaN;
  private double airAssistMassKgPerSec = 0.0;
  private double steamAssistMassKgPerSec = 0.0;
  /** Oxygen the flame takes from the surroundings, in addition to the assist air. */
  private double ambientOxygenMassKgPerSec = 0.0;
  private double outletMassKgPerSec = Double.NaN;

  // Tip loss / backpressure model
  private double tipLossK = 1.0; // dimensionless K for tip
  private double tipBackpressureBar = 1.03; // computed each run()

  // Radiation model selection
  public enum RadiationModel {
    POINT_SOURCE, CHAMBERLAIN
  }

  private RadiationModel radiationModel = RadiationModel.POINT_SOURCE;

  // --- Line source coefficients (tunable) ---
  // Emissive power (kW/m2): EP = epC * (Q_MW)^epA (typical epA ~ 0.12..0.2, epC ~ 140..220)
  private double ch_epC_kWm2 = 160.0;
  private double ch_epA = 0.12;

  // Flame length (m): L = lfC * (Q_MW)^lfA / (Dt_m)^lfB. The default is the correlation in API 521,
  // L = 0.00326 Q^0.478 with Q in W, as in Api537FlareFlameModel: 0.00326 * (1e6)^0.478 = 2.405.
  private double ch_lfC = 2.405;
  private double ch_lfA = 0.478;
  private double ch_lfB = 0.0;

  // Tilt angle (rad): tan(theta) = kTilt * U / Vexit (kTilt ~ O(1))
  private double ch_kTilt = 1.3;

  // Atmospheric transmissivity: tau = exp(-ka * R). Zero gives no loss, which is on the safe side.
  private double ch_kAtten = 0.0;

  // Line integration segments for radiation
  private int ch_lineSegments = 30;

  // Results
  private double heatReleaseMW = 0.0;
  private Map<String, Double> emissionsKgPerHr = new HashMap<>();
  /** Components in the last run that may burn, but count as gas that does not. */
  private List<String> componentsWithoutCombustionData = Collections.emptyList();

  /**
   * Constructor for FlareStack.
   *
   * @param name a {@link java.lang.String} object
   */
  public FlareStack(String name) {
    super(name);
  }

  // --- Connections ---
  /**
   * Setter for the field <code>reliefInlet</code>.
   *
   * @param s a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setReliefInlet(StreamInterface s) {
    this.reliefInlet = s;
  }

  /**
   * Getter for the field <code>reliefInlet</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getReliefInlet() {
    return reliefInlet;
  }

  /**
   * Setter for the field <code>airAssist</code>.
   *
   * @param s a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setAirAssist(StreamInterface s) {
    this.airAssist = s;
  }

  /**
   * Getter for the field <code>airAssist</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getAirAssist() {
    return airAssist;
  }

  /**
   * Setter for the field <code>steamAssist</code>.
   *
   * @param s a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public void setSteamAssist(StreamInterface s) {
    this.steamAssist = s;
  }

  /**
   * Getter for the field <code>steamAssist</code>.
   *
   * @return a {@link neqsim.process.equipment.stream.StreamInterface} object
   */
  public StreamInterface getSteamAssist() {
    return steamAssist;
  }

  // --- Config setters ---
  /**
   * setTipDiameter.
   *
   * @param m a double
   */
  public void setTipDiameter(double m) {
    this.tipDiameter_m = m;
  }

  /**
   * setTipElevation.
   *
   * @param m a double
   */
  public void setTipElevation(double m) {
    this.tipElevation_m = m;
  }

  /**
   * Setter for the field <code>burningEfficiency</code>.
   *
   * @param eff a double
   */
  public void setBurningEfficiency(double eff) {
    this.burningEfficiency = clamp01(eff);
  }

  /**
   * Setter for the field <code>radiantFraction</code>.
   *
   * @param f a double
   */
  public void setRadiantFraction(double f) {
    this.radiantFraction = clamp01(f);
  }

  /**
   * setSO2Conversion.
   *
   * @param f a double
   */
  public void setSO2Conversion(double f) {
    this.so2Conversion = clamp01(f);
  }

  /**
   * Setter for the field <code>unburnedTHCFraction</code>.
   *
   * @param f a double
   */
  public void setUnburnedTHCFraction(double f) {
    this.unburnedTHCFraction = Math.max(0.0, f);
  }

  /**
   * setCOFraction.
   *
   * @param f a double
   */
  public void setCOFraction(double f) {
    this.coFraction = Math.max(0.0, f);
  }

  /**
   * Sets additional oxygen, as a fraction of the oxygen in the assist air. It is only used when the combustion is
   * limited by the assist air.
   *
   * @param f fraction, zero or greater
   * @see #setCombustionLimitedByAssistAir(boolean)
   */
  public void setExcessAirFrac(double f) {
    this.excessAirFrac = Math.max(0.0, f);
  }

  /**
   * Selects if the assist air is the only air the flame gets. This is false for an open flare, which takes air from the
   * surroundings. Use true for a closed flare. The part of the gas that burns is then not larger than the oxygen in the
   * assist air allows.
   *
   * @param limited true when there is no other air than the assist air
   */
  public void setCombustionLimitedByAssistAir(boolean limited) {
    this.combustionLimitedByAssistAir = limited;
  }

  /**
   * Tells if the assist air is the only air the flame gets.
   *
   * @return true when the combustion is limited by the assist air
   */
  public boolean isCombustionLimitedByAssistAir() {
    return combustionLimitedByAssistAir;
  }

  /**
   * Sets the NOx emission factor. The default is 0.0292 g/MJ, which is 0.068 lb per million Btu in US EPA AP-42, table
   * 13.5-1, for elevated flares.
   *
   * @param gramPerMJ NOx in g per MJ of heat, on the higher (gross) heating value
   * @throws IllegalArgumentException if the factor is negative or not finite
   */
  public void setNOxEmissionFactor(double gramPerMJ) {
    if (!Double.isFinite(gramPerMJ) || gramPerMJ < 0.0) {
      throw new IllegalArgumentException("NOx emission factor must be finite and not negative, got " + gramPerMJ);
    }
    this.noxEmissionFactor = gramPerMJ;
  }

  /**
   * Gets the NOx emission factor.
   *
   * @return NOx in g per MJ of heat, on the higher (gross) heating value
   */
  public double getNOxEmissionFactor() {
    return noxEmissionFactor;
  }

  /**
   * setAmbient.
   *
   * @param tempK a double
   * @param pressBar a double
   */
  public void setAmbient(double tempK, double pressBar) {
    this.ambientTempK = tempK;
    this.ambientPressBar = pressBar;
  }

  /**
   * Gets the ambient temperature. It is information only. The heating value has a fixed reference temperature.
   *
   * @return ambient temperature in K
   */
  public double getAmbientTemperature() {
    return ambientTempK;
  }

  /**
   * Setter for the field <code>windSpeed10m</code>.
   *
   * @param u a double
   */
  public void setWindSpeed10m(double u) {
    this.windSpeed10m = Math.max(0.0, u);
  }

  /**
   * Setter for the field <code>tipLossK</code>.
   *
   * @param k a double
   */
  public void setTipLossK(double k) {
    this.tipLossK = Math.max(0.0, k);
  }

  /**
   * Setter for the field <code>radiationModel</code>.
   *
   * @param m a {@link neqsim.process.equipment.flare.FlareStack.RadiationModel} object
   */
  public void setRadiationModel(RadiationModel m) {
    this.radiationModel = m;
  }

  // Chamberlain tuners
  /**
   * Sets the emissive power of the flame surface, EP = epC * Q^epA with Q in MW. It decides the width of the flame, see
   * {@link #getChamberlainFlameWidth()}. It does not change the heat flux at the ground, because the radiated power is
   * given by the radiant fraction.
   *
   * @param epC_kWm2 emissive power at 1 MW, in kW/m2
   * @param epA exponent on the heat release
   */
  public void setChamberlainEmissivePower(double epC_kWm2, double epA) {
    this.ch_epC_kWm2 = epC_kWm2;
    this.ch_epA = epA;
  }

  /**
   * Sets the flame length, L = lfC * Q^lfA / D^lfB with L and the tip diameter D in m and Q in MW. The default (2.405,
   * 0.478, 0) is the correlation in API 521.
   *
   * @param lfC flame length at 1 MW and 1 m tip diameter, in m
   * @param lfA exponent on the heat release
   * @param lfB exponent on the tip diameter
   */
  public void setChamberlainFlameLength(double lfC, double lfA, double lfB) {
    this.ch_lfC = lfC;
    this.ch_lfA = lfA;
    this.ch_lfB = lfB;
  }

  /**
   * setChamberlainTilt.
   *
   * @param kTilt a double
   */
  public void setChamberlainTilt(double kTilt) {
    this.ch_kTilt = kTilt;
  }

  /**
   * Sets the loss of radiation in the air, tau = exp(-kAtten * R) for a distance R in m. The default is zero, no loss.
   *
   * @param kAtten_1_per_m attenuation in 1/m, zero or greater
   */
  public void setChamberlainAttenuation(double kAtten_1_per_m) {
    this.ch_kAtten = Math.max(0.0, kAtten_1_per_m);
  }

  /**
   * setChamberlainSegments.
   *
   * @param n a int
   */
  public void setChamberlainSegments(int n) {
    this.ch_lineSegments = Math.max(5, n);
  }

  // --- Public results ---
  /**
   * Getter for the field <code>heatReleaseMW</code>.
   *
   * @return a double
   */
  public double getHeatReleaseMW() {
    return heatReleaseMW;
  }

  /**
   * Gets the emissions of the last run. The names are CO2_kg_h, H2O_kg_h, SO2_kg_h, NOx_kg_h, CO_kg_h and THC_kg_h. THC
   * is the unburnt gas, given as methane with the same amount of carbon. CO2 and water in the gas to the flare are
   * included.
   *
   * @return emissions in kg/hr by name
   */
  public Map<String, Double> getEmissionsKgPerHr() {
    return emissionsKgPerHr;
  }

  /**
   * Gets the components in the last run that may burn, but have no combustion data. They count as gas that does not
   * burn, so heat and CO2 are too low when this list is not empty.
   *
   * @return names of the components
   */
  public List<String> getComponentsWithoutCombustionData() {
    return componentsWithoutCombustionData;
  }

  /**
   * Getter for the field <code>tipBackpressureBar</code>.
   *
   * @return a double
   */
  public double getTipBackpressureBar() {
    return tipBackpressureBar;
  }

  /** {@inheritDoc} */
  @Override
  public void run(UUID id) {
    if (reliefInlet == null) {
      throw new RuntimeException("FlareStack: relief inlet not connected.");
    }

    if (coFraction + unburnedTHCFraction > 1.0) {
      throw new IllegalStateException("FlareStack: the CO and unburned THC fractions add up to more than one: "
          + coFraction + " and " + unburnedTHCFraction);
    }

    // 1) Mass and molar rates
    double mdot_kg_s = safeRate(reliefInlet.getFlowRate("kg/sec"));
    double gasKmolPerSec = safeRate(reliefInlet.getFlowRate("mole/sec")) / 1000.0;
    airAssistMassKgPerSec = airAssist != null ? safeRate(airAssist.getFlowRate("kg/sec")) : 0.0;
    steamAssistMassKgPerSec = steamAssist != null ? safeRate(steamAssist.getFlowRate("kg/sec")) : 0.0;
    inletMassKgPerSec = mdot_kg_s + airAssistMassKgPerSec + steamAssistMassKgPerSec;

    // 2) Heating value and atoms of the gas
    FlareGasCombustion gas = new FlareGasCombustion(reliefInlet);
    componentsWithoutCombustionData = gas.componentsWithoutData;
    if (!componentsWithoutCombustionData.isEmpty()) {
      logger.warn("{}: no combustion data for {}. They count as gas that does not burn, so heat and CO2 are too low.",
          getName(), componentsWithoutCombustionData);
    }

    // 3) The part of the fuel that burns, and the heat it gives
    double assistOxygenKmolPerSec = assistOxygenKmolPerSec();
    double efficiency = burningEfficiency
        * oxygenLimit(gas.fuel.getOxygenDemand() * gasKmolPerSec, assistOxygenKmolPerSec);
    this.heatReleaseMW = efficiency * gasKmolPerSec * 1000.0 * gas.lowerHeatingValue * 1.0e-6;

    // 4) Emissions
    FlareEmissions emissions = new FlareEmissions(gas, gasKmolPerSec, efficiency, unburnedTHCFraction, coFraction,
        so2Conversion, noxEmissionFactor);
    this.emissionsKgPerHr = emissions.toMapKgPerHr();

    // 5) Oxygen comes from the assist air first, and the rest from the surroundings
    double oxygenUsedKgPerSec = emissions.getOxygenUsedKgPerSec();
    double assistOxygenUsedKgPerSec = Math.min(oxygenUsedKgPerSec, assistOxygenKmolPerSec * FlareEmissions.O2_MASS);
    ambientOxygenMassKgPerSec = oxygenUsedKgPerSec - assistOxygenUsedKgPerSec;
    this.outletMassKgPerSec = emissions.getTotalMassKgPerSec() + airAssistMassKgPerSec - assistOxygenUsedKgPerSec
        + steamAssistMassKgPerSec;

    // 6) Tip ΔP/backpressure
    // Exit density & velocity from RELIEF STREAM (pre-flame), using its current T/P/comp.
    // The upstream unit may intentionally leave physical properties lazy.
    reliefInlet.getThermoSystem().initPhysicalProperties(PhysicalPropertyType.MASS_DENSITY);
    double rho_exit = Math.max(0.1, reliefInlet.getThermoSystem().getDensity("kg/m3"));
    double area = Math.PI * tipDiameter_m * tipDiameter_m / 4.0;
    double u_exit = (rho_exit > 1e-9 && area > 1e-9) ? mdot_kg_s / (rho_exit * area) : 0.0;

    double deltaP_bar = tipLossK * 0.5 * rho_exit * u_exit * u_exit / 1.0e5; // Pa→bar
    this.tipBackpressureBar = ambientPressBar + deltaP_bar;

    setCalculationIdentifier(id);
  }

  /**
   * Gives the oxygen in the assist air.
   *
   * @return oxygen in kmol/s, zero without assist air
   */
  private double assistOxygenKmolPerSec() {
    if (airAssist == null || !airAssist.getThermoSystem().hasComponent("oxygen")) {
      return 0.0;
    }
    double airKmolPerSec = safeRate(airAssist.getFlowRate("mole/sec")) / 1000.0;
    return airKmolPerSec * airAssist.getThermoSystem().getComponent("oxygen").getz();
  }

  /**
   * Finds the part of the fuel that has enough oxygen. An open flare has no limit, since it takes air from the
   * surroundings.
   *
   * @param demandKmolPerSec oxygen needed to burn all fuel, kmol/s
   * @param assistKmolPerSec oxygen in the assist air, kmol/s
   * @return part of the fuel that can burn, 0 to 1
   */
  private double oxygenLimit(double demandKmolPerSec, double assistKmolPerSec) {
    if (!combustionLimitedByAssistAir || demandKmolPerSec <= 0.0) {
      return 1.0;
    }
    if (airAssist == null) {
      throw new IllegalStateException(
          "FlareStack: combustion is limited by the assist air, but no assist air is connected. Use setAirAssist.");
    }
    return Math.min(1.0, assistKmolPerSec * (1.0 + excessAirFrac) / demandKmolPerSec);
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Oxygen that the flame takes from the surroundings counts as a feed. NOx is left out, because it is made from air.
   * </p>
   */
  @Override
  public double getMassBalance(String unit) {
    if (Double.isNaN(inletMassKgPerSec) || Double.isNaN(outletMassKgPerSec)) {
      return Double.NaN;
    }
    double balanceKgPerSec = outletMassKgPerSec - inletMassKgPerSec - ambientOxygenMassKgPerSec;
    return "kg/hr".equals(unit) ? balanceKgPerSec * 3600.0 : balanceKgPerSec;
  }

  // ========================= Radiation APIs =========================

  /**
   * Heat flux at ground point located downwind distance R (m) from the flare base. Uses the currently selected
   * radiation model.
   *
   * @param groundRange_m a double
   * @return a double
   */
  public double heatFlux_W_m2(double groundRange_m) {
    switch (radiationModel) {
    case CHAMBERLAIN:
      return chamberlainHeatFlux(groundRange_m);
    case POINT_SOURCE:
    default:
      return pointSourceHeatFlux(groundRange_m);
    }
  }

  /**
   * Simple point-source radiation from flame centroid at height tipElevation.
   *
   * @param groundRange_m a double
   * @return a double
   */
  public double pointSourceHeatFlux(double groundRange_m) {
    double Qdot = heatReleaseMW * 1e6;
    double R = Math.sqrt(groundRange_m * groundRange_m + tipElevation_m * tipElevation_m);
    return radiantFraction * Qdot / (4.0 * Math.PI * R * R);
  }

  /**
   * Heat flux from a flame that is tilted by the wind, for a receiver at ground level downwind of the stack.
   *
   * <p>
   * The radiated power, radiant fraction times heat release, is spread evenly along the flame. Each short piece of the
   * flame is a point source with its own distance to the receiver, and the fluxes are added. The radiated power is
   * kept, so the result approaches {@link #pointSourceHeatFlux(double)} far away. The receiver faces the flame.
   * </p>
   *
   * @param groundRange_m distance downwind from the stack in m
   * @return heat flux in W/m2
   */
  public double chamberlainHeatFlux(double groundRange_m) {
    if (heatReleaseMW <= 1e-9) {
      return 0.0;
    }
    double radiatedPerPieceW = radiantFraction * heatReleaseMW * 1.0e6 / ch_lineSegments;
    double pieceLength = getChamberlainFlameLength() / ch_lineSegments;
    double tilt = flameTiltRad();

    double heatFlux = 0.0;
    for (int i = 0; i < ch_lineSegments; i++) {
      double distanceAlongFlame = (i + 0.5) * pieceLength;
      double dx = groundRange_m - distanceAlongFlame * Math.sin(tilt);
      double dz = tipElevation_m + distanceAlongFlame * Math.cos(tilt);
      double distanceSquared = dx * dx + dz * dz;
      double transmissivity = Math.exp(-ch_kAtten * Math.sqrt(distanceSquared));
      heatFlux += transmissivity * radiatedPerPieceW / (4.0 * Math.PI * distanceSquared);
    }
    return heatFlux;
  }

  /**
   * Gets the flame length that the line source uses.
   *
   * @return flame length in m, zero without heat release
   */
  public double getChamberlainFlameLength() {
    if (heatReleaseMW <= 1e-9) {
      return 0.0;
    }
    return ch_lfC * Math.pow(heatReleaseMW, ch_lfA) / Math.pow(Math.max(1e-6, tipDiameter_m), ch_lfB);
  }

  /**
   * Gets the width of a cylindrical flame with the emissive power from
   * {@link #setChamberlainEmissivePower(double, double)}. The side of the cylinder, pi times width times length, sends
   * out the radiated power.
   *
   * @return flame width in m, zero without heat release
   */
  public double getChamberlainFlameWidth() {
    if (heatReleaseMW <= 1e-9) {
      return 0.0;
    }
    double emissivePowerWm2 = ch_epC_kWm2 * 1.0e3 * Math.pow(heatReleaseMW, ch_epA);
    return radiantFraction * heatReleaseMW * 1.0e6 / (Math.PI * getChamberlainFlameLength() * emissivePowerWm2);
  }

  /**
   * Calculates how far the wind tilts the flame, from the ratio of the wind speed and the gas speed in the tip.
   *
   * @return angle from the vertical in radians, at most 65 degrees
   */
  private double flameTiltRad() {
    double massFlow = safeRate(reliefInlet.getFlowRate("kg/sec"));
    double density = Math.max(0.1, reliefInlet.getThermoSystem().getDensity("kg/m3"));
    double area = Math.PI * tipDiameter_m * tipDiameter_m / 4.0;
    double exitVelocity = area > 1e-9 ? massFlow / (density * area) : 0.0;
    double tilt = Math.atan(ch_kTilt * windSpeed10m / Math.max(0.5, exitVelocity));
    return Math.min(tilt, Math.toRadians(65.0));
  }

  // ========================= Helpers =========================

  private static double clamp01(double v) {
    return Math.max(0.0, Math.min(1.0, v));
  }

  private static double safeRate(double v) {
    return Double.isFinite(v) ? Math.max(0.0, v) : 0.0;
  }
}
