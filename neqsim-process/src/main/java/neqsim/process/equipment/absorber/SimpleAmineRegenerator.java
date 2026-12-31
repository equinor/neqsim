package neqsim.process.equipment.absorber;

import neqsim.process.mechanicaldesign.absorber.AbsorberMechanicalDesign;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.process.equipment.ProcessEquipmentBaseClass;
import neqsim.process.equipment.stream.StreamInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.util.SolventDegradationCheck;
import neqsim.thermo.util.amines.PitzerAmineEquilibrium;
import neqsim.thermodynamicoperations.ThermodynamicOperations;

/**
 * Simple amine regenerator (stripper) model for solvent regeneration.
 *
 * <p>
 * Models the thermal regeneration of a rich amine solvent that has picked up acid gas (CO2 and H2S) in an absorber.
 * This is the counterpart of {@link SimpleAmineAbsorber}: it takes a rich amine inlet stream and produces a lean amine
 * outlet stream (returned to the absorber) and an acid gas overhead stream (CO2/H2S sent to compression or vent).
 * </p>
 *
 * <p>
 * The model uses a robust lumped acid-gas mass balance rather than a rigorous rate-based stripping calculation. The
 * amount of acid gas stripped is governed by a target lean loading and a regeneration efficiency by default.
 * {@link #setPitzerEquilibrium(double, double)} alternatively sets the reboiler equilibrium boundary. Reboiler duty is
 * estimated from three physically meaningful contributions:
 * </p>
 * <ul>
 * <li><b>Heat of desorption</b> of CO2 and H2S from the amine (from
 * {@link neqsim.thermo.util.amines.AmineHeatOfAbsorption});</li>
 * <li><b>Sensible heat</b> to raise the rich amine from its inlet temperature to the reboiler temperature;</li>
 * <li><b>Stripping steam</b> latent heat needed to generate the stripping vapour.</li>
 * </ul>
 *
 * <p>
 * The sensible heat is needed whenever solvent flows, also when no acid gas is stripped. Water that leaves with the
 * acid gas is taken from the lean amine, so each component balances over the unit. A closed solvent loop therefore
 * needs make-up water, or {@link #setOverheadWaterMolRatio(double)} set to zero for a condenser that returns all water.
 * </p>
 *
 * <h2>Design Parameters</h2>
 * <ul>
 * <li><b>Lean loading target:</b> residual mol acid gas per mol amine after regeneration (typically 0.01-0.20)</li>
 * <li><b>Reboiler temperature:</b> typically 110-125 degC for MDEA, limited by amine degradation. A higher value is
 * calculated with a warning, see {@link #getDegradationFinding()}. A value below the rich amine temperature is
 * refused.</li>
 * <li><b>Regeneration efficiency:</b> fraction of the strippable acid gas actually removed</li>
 * </ul>
 *
 * @author NeqSim
 * @version 1.0
 */
public class SimpleAmineRegenerator extends ProcessEquipmentBaseClass {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000L;

  /** Logger object for class. */
  private static final Logger logger = LogManager.getLogger(SimpleAmineRegenerator.class);

  /** Molar mass of CO2 in kg/mol. */
  private static final double CO2_MOLAR_MASS_KG_PER_MOL = 0.04401;

  /** Molar mass of H2S in kg/mol. */
  private static final double H2S_MOLAR_MASS_KG_PER_MOL = 0.03408;

  /** Latent heat of vaporization of water in kJ/mol (approximate, near reboiler conditions). */
  private static final double WATER_LATENT_HEAT_KJ_PER_MOL = 40.7;

  /** Rich amine may be this much warmer than the reboiler, in K, because of rounding between K and degC. */
  private static final double TEMPERATURE_TOLERANCE_K = 0.01;

  /** Representative specific heat capacity of aqueous amine solution in kJ/(kg K). */
  private static final double AMINE_CP_KJ_PER_KG_K = 3.8;

  // ============================================================================
  // STREAM REFERENCES
  // ============================================================================

  /** Rich amine inlet stream (acid-gas loaded solvent from the absorber). */
  private StreamInterface richAmineInStream;

  /** Cached project packing and mechanical sizing basis. */
  private AbsorberMechanicalDesign packedMechanicalDesign;

  /** {@inheritDoc} */
  @Override
  public AbsorberMechanicalDesign getMechanicalDesign() {
    return getOrCreateMechanicalDesign(() -> packedMechanicalDesign,
        () -> packedMechanicalDesign = new AbsorberMechanicalDesign(this));
  }

  /** Lean amine outlet stream (regenerated solvent returned to the absorber). */
  private StreamInterface leanAmineOutStream;

  /** Acid gas overhead outlet stream (stripped CO2/H2S). */
  private StreamInterface acidGasOutStream;

  // ============================================================================
  // DESIGN PARAMETERS
  // ============================================================================

  /** Amine type: "MDEA", "DEA", "MEA", or "AMDEA". */
  private String amineType = "MDEA";

  /** Amine weight percent concentration in the solvent (typically 30-50 wt%). */
  private double amineConcentrationWtPct = 50.0;

  /** Target lean amine loading after regeneration (mol acid gas / mol amine). */
  private double leanLoadingTarget = 0.01;

  /** Regeneration efficiency (0.0-1.0): fraction of strippable acid gas removed. */
  private double regenerationEfficiency = 0.95;

  /** Total regeneration pressure in bara, zero for the default fixed target and efficiency model. */
  private double pitzerPressureBar;

  /** Imposed CO2 fugacity in the stripping vapour, bar. */
  private double pitzerFugacityBar;

  /** CO2-free solvent concentration of the last equilibrium feed in weight percent. */
  private double pitzerWtPct = Double.NaN;

  /** Reboiler temperature (degrees C). Limited by amine thermal degradation. */
  private double reboilerTemperatureC = 120.0;

  /** Overhead condenser temperature (degrees C) for the acid gas stream. */
  private double condenserTemperatureC = 50.0;

  /** Moles of stripping steam generated per mole of acid gas (CO2 and H2S) stripped. */
  private double strippingSteamMolRatio = 1.5;

  /** Moles of water vapour carried overhead per mole of acid gas (CO2 and H2S) stripped. */
  private double overheadWaterMolRatio = 0.10;

  // ============================================================================
  // CALCULATED RESULTS
  // ============================================================================

  /** Calculated rich amine loading (mol acid gas / mol amine). */
  private double richLoading = 0.0;

  /** Calculated lean amine loading after regeneration (mol acid gas / mol amine). */
  private double leanLoading = 0.0;

  /** Moles of CO2 stripped (system-mole basis). */
  private double strippedCO2Moles = 0.0;

  /** Reboiler duty contribution from heat of desorption (kW). */
  private double desorptionDutyKW = 0.0;

  /** Reboiler duty contribution from sensible heating (kW). */
  private double sensibleDutyKW = 0.0;

  /** Reboiler duty contribution from stripping steam (kW). */
  private double strippingDutyKW = 0.0;

  /** Total reboiler duty (kW). */
  private double reboilerDutyKW = 0.0;

  /** Specific reboiler duty (MJ per kg CO2 stripped), NaN when no CO2 is stripped. */
  private double specificReboilerDutyMJperKgCO2 = 0.0;

  /** Specific reboiler duty (MJ per kg CO2 and H2S stripped), NaN when nothing is stripped. */
  private double specificReboilerDutyMJperKgAcidGas = 0.0;

  // ============================================================================
  // CONSTRUCTORS
  // ============================================================================

  /**
   * Creates a simple amine regenerator.
   *
   * @param name equipment name
   */
  public SimpleAmineRegenerator(String name) {
    super(name);
  }

  /**
   * Creates a simple amine regenerator with a rich amine feed stream.
   *
   * @param name equipment name
   * @param richAmineStream rich amine inlet stream
   */
  public SimpleAmineRegenerator(String name, StreamInterface richAmineStream) {
    super(name);
    setRichAmineInStream(richAmineStream);
  }

  // ============================================================================
  // STREAM CONFIGURATION
  // ============================================================================

  /**
   * Sets the rich amine inlet stream.
   *
   * <p>
   * The lean amine and acid gas outlet streams are created as clones of the rich amine input.
   * </p>
   *
   * @param stream rich amine stream loaded with acid gas
   */
  public void setRichAmineInStream(StreamInterface stream) {
    this.richAmineInStream = stream;
    this.leanAmineOutStream = stream.clone();
    this.leanAmineOutStream.setName(getName() + " lean amine out");
    this.acidGasOutStream = stream.clone();
    this.acidGasOutStream.setName(getName() + " acid gas out");
  }

  /**
   * Gets the rich amine inlet stream.
   *
   * @return rich amine inlet stream
   */
  public StreamInterface getRichAmineInStream() {
    return richAmineInStream;
  }

  /**
   * Gets the lean amine outlet stream.
   *
   * @return lean amine outlet stream
   */
  public StreamInterface getLeanAmineOutStream() {
    return leanAmineOutStream;
  }

  /**
   * Gets the acid gas overhead outlet stream.
   *
   * @return acid gas outlet stream
   */
  public StreamInterface getAcidGasOutStream() {
    return acidGasOutStream;
  }

  // ============================================================================
  // DESIGN PARAMETERS
  // ============================================================================

  /**
   * Sets the amine type.
   *
   * @param type amine type identifier ("MDEA", "DEA", "MEA", "AMDEA"), upper or lower case
   * @throws IllegalArgumentException if there is no data for the amine
   */
  public void setAmineType(String type) {
    this.amineType = AmineSolvent.fromName(type).name();
  }

  /**
   * Gets the amine type.
   *
   * @return amine type string
   */
  public String getAmineType() {
    return amineType;
  }

  /**
   * Sets the amine weight percent concentration in the solvent.
   *
   * @param wtPct weight percent (typically 30-50 for MDEA)
   */
  public void setAmineConcentrationWtPct(double wtPct) {
    this.amineConcentrationWtPct = Math.min(60.0, Math.max(10.0, wtPct));
  }

  /**
   * Gets the amine weight percent concentration.
   *
   * @return amine concentration in wt%
   */
  public double getAmineConcentrationWtPct() {
    return pitzerPressureBar > 0.0 ? pitzerWtPct : amineConcentrationWtPct;
  }

  /**
   * Calculates the residual CO2 loading at the reboiler temperature and a specified stripping vapour CO2 fugacity. Use
   * apparent MEA or MDEA, water and CO2, and set {@link #setOverheadWaterMolRatio(double)} to zero for full water
   * reflux. There is no absorption from the stripping vapour if the rich feed is already below this loading. Target
   * loading and regeneration efficiency are ignored. Both outlets are at the specified pressure. Duty remains a
   * shortcut estimate, excluding any pressure letdown or flashing upstream of the reboiler.
   *
   * @param pressureBar total reboiler pressure in bara
   * @param co2FugacityBar imposed CO2 fugacity in bar before overhead condensation, from zero to total pressure
   * @throws IllegalArgumentException for invalid pressure or fugacity
   */
  public void setPitzerEquilibrium(double pressureBar, double co2FugacityBar) {
    if (!Double.isFinite(pressureBar) || pressureBar <= 0.0 || !Double.isFinite(co2FugacityBar) || co2FugacityBar < 0.0
        || co2FugacityBar > pressureBar) {
      throw new IllegalArgumentException("Supply positive pressure and CO2 fugacity between zero and pressure in bar");
    }
    pitzerPressureBar = pressureBar;
    pitzerFugacityBar = co2FugacityBar;
  }

  /** Returns to the specified target loading and regeneration efficiency model. */
  public void clearPitzerEquilibrium() {
    pitzerPressureBar = 0.0;
    pitzerFugacityBar = 0.0;
  }

  /**
   * Reads the equilibrium pressure specification.
   *
   * @return total pressure in bara, zero for the fixed loading model
   */
  public double getPitzerPressureBar() {
    return pitzerPressureBar;
  }

  /**
   * Reads the stripping vapour boundary condition.
   *
   * @return specified CO2 fugacity in bar, zero for the fixed loading model
   */
  public double getPitzerFugacityBar() {
    return pitzerFugacityBar;
  }

  /**
   * Sets the target lean amine loading after regeneration. The target limits how much CO2 is stripped. H2S is stripped
   * with the regeneration efficiency alone.
   *
   * @param loading mol CO2 per mol amine in the regenerated solvent
   */
  public void setLeanLoadingTarget(double loading) {
    this.leanLoadingTarget = Math.max(0.0, loading);
  }

  /**
   * Gets the target lean amine loading.
   *
   * @return mol acid gas per mol amine in the regenerated solvent
   */
  public double getLeanLoadingTarget() {
    return leanLoadingTarget;
  }

  /**
   * Sets the regeneration efficiency.
   *
   * @param efficiency fraction of strippable acid gas removed (0.0-1.0)
   */
  public void setRegenerationEfficiency(double efficiency) {
    this.regenerationEfficiency = Math.min(1.0, Math.max(0.0, efficiency));
  }

  /**
   * Gets the regeneration efficiency.
   *
   * @return regeneration efficiency (0.0-1.0)
   */
  public double getRegenerationEfficiency() {
    return regenerationEfficiency;
  }

  /**
   * Sets the reboiler temperature. It must not be below the temperature of the rich amine, which is checked in the run.
   *
   * @param temperatureC reboiler temperature in degrees Celsius
   * @throws IllegalArgumentException if the temperature is not a finite number above absolute zero
   */
  public void setReboilerTemperatureC(double temperatureC) {
    if (!Double.isFinite(temperatureC) || temperatureC <= -273.15) {
      throw new IllegalArgumentException(
          "Reboiler temperature must be a finite number above -273.15 degC, got " + temperatureC);
    }
    this.reboilerTemperatureC = temperatureC;
  }

  /**
   * Gets the reboiler temperature.
   *
   * @return reboiler temperature in degrees Celsius
   */
  public double getReboilerTemperatureC() {
    return reboilerTemperatureC;
  }

  /**
   * Compares the reboiler temperature with the limit of the amine type. The model has no degradation reactions, so
   * loadings and duty look normal also far above the limit.
   *
   * @return the amine, the temperature and the limit, or empty when the reboiler is within the limit
   */
  public Optional<SolventDegradationCheck.Finding> getDegradationFinding() {
    return AmineSolvent.fromName(amineType).degradationAt(reboilerTemperatureC);
  }

  /**
   * Sets the overhead condenser temperature for the acid gas stream.
   *
   * @param temperatureC condenser temperature in degrees Celsius
   */
  public void setCondenserTemperatureC(double temperatureC) {
    this.condenserTemperatureC = temperatureC;
  }

  /**
   * Gets the overhead condenser temperature.
   *
   * @return condenser temperature in degrees Celsius
   */
  public double getCondenserTemperatureC() {
    return condenserTemperatureC;
  }

  /**
   * Sets the stripping steam to acid gas molar ratio.
   *
   * @param ratio moles of stripping steam per mole of acid gas (CO2 and H2S) stripped
   */
  public void setStrippingSteamMolRatio(double ratio) {
    this.strippingSteamMolRatio = Math.max(0.0, ratio);
  }

  /**
   * Gets the stripping steam to acid gas molar ratio.
   *
   * @return moles of stripping steam per mole of acid gas (CO2 and H2S) stripped
   */
  public double getStrippingSteamMolRatio() {
    return strippingSteamMolRatio;
  }

  /**
   * Sets how much water leaves with the acid gas. The water is taken from the lean amine.
   *
   * @param ratio moles of water per mole of acid gas (CO2 and H2S) stripped, zero when all water is returned
   * @throws IllegalArgumentException if the ratio is negative or not a finite number
   */
  public void setOverheadWaterMolRatio(double ratio) {
    if (!Double.isFinite(ratio) || ratio < 0.0) {
      throw new IllegalArgumentException("Overhead water ratio must be zero or a positive number, got " + ratio);
    }
    this.overheadWaterMolRatio = ratio;
  }

  /**
   * Gets how much water leaves with the acid gas.
   *
   * @return moles of water per mole of acid gas (CO2 and H2S) stripped
   */
  public double getOverheadWaterMolRatio() {
    return overheadWaterMolRatio;
  }

  // ============================================================================
  // CALCULATED RESULTS
  // ============================================================================

  /**
   * Gets the calculated rich amine loading, with CO2 and H2S counted together.
   *
   * @return rich amine loading (mol acid gas / mol amine)
   */
  public double getRichLoading() {
    return richLoading;
  }

  /**
   * Gets the calculated lean amine loading after regeneration, with CO2 and H2S counted together.
   *
   * @return lean amine loading (mol acid gas / mol amine)
   */
  public double getLeanLoading() {
    return leanLoading;
  }

  /**
   * Gets the reboiler duty contribution from heat of desorption.
   *
   * @return desorption duty in kW
   */
  public double getDesorptionDutyKW() {
    return desorptionDutyKW;
  }

  /**
   * Gets the reboiler duty contribution from sensible heating.
   *
   * @return sensible duty in kW
   */
  public double getSensibleDutyKW() {
    return sensibleDutyKW;
  }

  /**
   * Gets the reboiler duty contribution from stripping steam.
   *
   * @return stripping duty in kW
   */
  public double getStrippingDutyKW() {
    return strippingDutyKW;
  }

  /**
   * Gets the total reboiler duty.
   *
   * @return reboiler duty in kW
   */
  public double getReboilerDutyKW() {
    return reboilerDutyKW;
  }

  /**
   * Gets the specific reboiler duty per unit mass of CO2 stripped.
   *
   * @return specific reboiler duty in MJ per kg CO2, or NaN when no CO2 is stripped
   */
  public double getSpecificReboilerDutyMJperKgCO2() {
    return specificReboilerDutyMJperKgCO2;
  }

  /**
   * Gets the specific reboiler duty per unit mass of CO2 and H2S stripped.
   *
   * @return specific reboiler duty in MJ per kg acid gas, or NaN when nothing is stripped
   */
  public double getSpecificReboilerDutyMJperKgAcidGas() {
    return specificReboilerDutyMJperKgAcidGas;
  }

  // ============================================================================
  // INTERNAL HELPERS
  // ============================================================================

  /**
   * Stops when the reboiler is colder than the rich amine. Such a reboiler would have to cool the solvent, and the
   * heating duty would be reported as zero.
   *
   * @throws IllegalStateException if the reboiler is colder than the rich amine
   */
  private void requireReboilerAboveFeed() {
    double feedTemperatureC = richAmineInStream.getThermoSystem().getTemperature() - 273.15;
    if (reboilerTemperatureC < feedTemperatureC - TEMPERATURE_TOLERANCE_K) {
      throw new IllegalStateException(String.format(Locale.ROOT,
          "%s: the reboiler at %.1f degC is colder than the rich amine at %.1f degC. "
              + "Set a higher reboiler temperature or cool the rich amine.",
          getName(), reboilerTemperatureC, feedTemperatureC));
    }
  }

  /**
   * Counts the total moles of molecular amine present in the system.
   *
   * @param system thermodynamic system to inspect
   * @return total moles of amine (MDEA, DEA, MEA, AMDEA, Piperazine)
   */
  private double countAmineMoles(SystemInterface system) {
    String[] amineComps = {"MDEA", "DEA", "MEA", "AMDEA", "Piperazine"};
    double total = 0.0;
    for (int i = 0; i < amineComps.length; i++) {
      if (system.hasComponent(amineComps[i])) {
        total += system.getPhase(0).getComponent(amineComps[i]).getNumberOfmoles();
      }
    }
    return total;
  }

  /**
   * Calculates the reboiler duty from the desorption, sensible and stripping contributions.
   *
   * <p>
   * The amounts come on the mole basis of the inlet fluid and are scaled to flows with the inlet stream rate. The
   * sensible heat does not depend on the acid gas, so it is calculated for any solvent flow.
   * </p>
   *
   * @param co2Moles CO2 stripped, on the mole basis of the inlet fluid
   * @param h2sMoles H2S stripped, on the mole basis of the inlet fluid
   * @param co2Loading CO2 loading of the rich amine in mol/mol, for the heat of absorption of CO2
   */
  private void calcReboilerDuty(double co2Moles, double h2sMoles, double co2Loading) {
    desorptionDutyKW = 0.0;
    sensibleDutyKW = 0.0;
    strippingDutyKW = 0.0;
    reboilerDutyKW = 0.0;
    specificReboilerDutyMJperKgCO2 = Double.NaN;
    specificReboilerDutyMJperKgAcidGas = Double.NaN;

    SystemInterface richSystem = richAmineInStream.getThermoSystem();
    double totalSystemMoles = richSystem.getTotalNumberOfMoles();
    double molarFlowMolPerSec = richAmineInStream.getFlowRate("mole/sec");
    if (!(totalSystemMoles > 0.0) || !(molarFlowMolPerSec > 0.0)) {
      return;
    }
    double flowPerSystemMole = molarFlowMolPerSec / totalSystemMoles;
    double co2MolPerSec = co2Moles * flowPerSystemMole;
    double h2sMolPerSec = h2sMoles * flowPerSystemMole;

    // 1) Heat of desorption: the heat that was released when the same gas was absorbed.
    double reboilerTemperatureK = reboilerTemperatureC + 273.15;
    double heatLoading = pitzerPressureBar > 0.0 ? 0.5 * (leanLoading + richLoading)
        : Math.max(leanLoadingTarget, co2Loading);
    desorptionDutyKW = AmineSolvent.fromName(amineType).heatOfAbsorption(co2MolPerSec, h2sMolPerSec,
        getAmineConcentrationWtPct() / 100.0, heatLoading, reboilerTemperatureK);

    // 2) Sensible heat to raise the rich amine to the reboiler temperature.
    double heatingK = Math.max(0.0, reboilerTemperatureK - richSystem.getTemperature());
    sensibleDutyKW = richAmineInStream.getFlowRate("kg/sec") * AMINE_CP_KJ_PER_KG_K * heatingK;

    // 3) Stripping steam latent heat.
    strippingDutyKW = strippingSteamMolRatio * WATER_LATENT_HEAT_KJ_PER_MOL * (co2MolPerSec + h2sMolPerSec);

    reboilerDutyKW = desorptionDutyKW + sensibleDutyKW + strippingDutyKW;

    double co2KgPerSec = co2MolPerSec * CO2_MOLAR_MASS_KG_PER_MOL;
    double acidGasKgPerSec = co2KgPerSec + h2sMolPerSec * H2S_MOLAR_MASS_KG_PER_MOL;
    specificReboilerDutyMJperKgCO2 = specificDuty(reboilerDutyKW, co2KgPerSec);
    specificReboilerDutyMJperKgAcidGas = specificDuty(reboilerDutyKW, acidGasKgPerSec);
  }

  /**
   * Divides a duty by the mass flow it is spent on.
   *
   * @param dutyKW duty in kW
   * @param massFlowKgPerSec mass flow in kg/s
   * @return specific duty in MJ/kg, or NaN when there is no mass flow
   */
  private static double specificDuty(double dutyKW, double massFlowKgPerSec) {
    // kW (kJ/s) divided by kg/s gives kJ/kg; divide by 1000 for MJ/kg.
    return massFlowKgPerSec > 0.0 ? dutyKW / massFlowKgPerSec / 1000.0 : Double.NaN;
  }

  // ============================================================================
  // STREAM INTROSPECTION
  // ============================================================================

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getInletStreams() {
    List<StreamInterface> inlets = new ArrayList<>();
    if (richAmineInStream != null) {
      inlets.add(richAmineInStream);
    }
    return Collections.unmodifiableList(inlets);
  }

  /** {@inheritDoc} */
  @Override
  public List<StreamInterface> getOutletStreams() {
    List<StreamInterface> outlets = new ArrayList<>();
    if (leanAmineOutStream != null) {
      outlets.add(leanAmineOutStream);
    }
    if (acidGasOutStream != null) {
      outlets.add(acidGasOutStream);
    }
    return Collections.unmodifiableList(outlets);
  }

  // ============================================================================
  // RUN
  // ============================================================================

  /**
   * Strips only the CO2 above the equilibrium capacity of the remaining liquid. With complete water reflux the unloaded
   * amine concentration is constant through this balance.
   *
   * @param rich inlet solvent inventory
   * @return mol/s of CO2 released
   * @throws IllegalStateException when overhead water is not fully returned
   * @throws IllegalArgumentException when the solvent or operating conditions are unsupported
   */
  private double equilibriumRelease(SystemInterface rich) {
    if (overheadWaterMolRatio != 0.0) {
      throw new IllegalStateException(
          "Pitzer regeneration requires full water reflux. Call setOverheadWaterMolRatio(0.0)");
    }
    PitzerAmineFeed feed = PitzerAmineFeed.from(amineType, rich);
    double temperatureK = reboilerTemperatureC + 273.15;
    double richFugacity = PitzerAmineEquilibrium
        .calculate(feed.type(), temperatureK, pitzerPressureBar, feed.fraction(), feed.loading()).co2FugacityBar();
    pitzerWtPct = 100.0 * feed.fraction();
    if (pitzerFugacityBar >= richFugacity) {
      return 0.0;
    }
    double target = PitzerAmineEquilibrium.loadingAtFugacity(feed.type(), temperatureK, pitzerPressureBar,
        feed.fraction(), pitzerFugacityBar);
    return Math.max(0.0, AmineSolvent.componentMoles(rich, "CO2") - feed.amineMoles() * target);
  }

  /**
   * {@inheritDoc}
   *
   * @throws IllegalStateException if the reboiler is colder than the rich amine
   */
  @Override
  public void run(UUID id) {
    if (richAmineInStream == null) {
      if (pitzerPressureBar > 0.0) {
        throw new IllegalStateException("Connect a rich solvent feed for Pitzer regeneration");
      }
      setCalculationIdentifier(id);
      return;
    }
    requireReboilerAboveFeed();
    getDegradationFinding().ifPresent(finding -> logger.warn("{}: {}", getName(), finding.describe()));

    SystemInterface richSystem = richAmineInStream.getThermoSystem().clone();
    richSystem.init(0);

    double amineMoles = countAmineMoles(richSystem);
    double co2Moles = richSystem.hasComponent("CO2") ? richSystem.getPhase(0).getComponent("CO2").getNumberOfmoles()
        : 0.0;
    double h2sMoles = richSystem.hasComponent("H2S") ? richSystem.getPhase(0).getComponent("H2S").getNumberOfmoles()
        : 0.0;

    double co2ToStrip = 0.0;
    if (pitzerPressureBar > 0.0) {
      co2ToStrip = equilibriumRelease(richSystem);
    } else if (amineMoles > 0.0 && co2Moles > 0.0) {
      double targetCO2Moles = leanLoadingTarget * amineMoles;
      co2ToStrip = Math.max(0.0, co2Moles - targetCO2Moles) * regenerationEfficiency;
    }
    double h2sToStrip = h2sMoles * regenerationEfficiency;
    double acidGasToStrip = co2ToStrip + h2sToStrip;

    // Water that follows the acid gas comes from the solvent, which cannot give more than it has.
    double waterOverhead = Math.min(acidGasToStrip * overheadWaterMolRatio,
        AmineSolvent.componentMoles(richSystem, "water"));

    strippedCO2Moles = co2ToStrip;
    double acidGasMoles = co2Moles + h2sMoles;
    richLoading = amineMoles > 0.0 ? acidGasMoles / amineMoles : 0.0;
    leanLoading = amineMoles > 0.0 ? (acidGasMoles - acidGasToStrip) / amineMoles : 0.0;

    // --- Lean amine outlet: rich solvent with acid gas removed, heated to reboiler temperature ---
    SystemInterface leanSystem = richSystem.clone();
    if (leanSystem.hasComponent("CO2") && co2ToStrip > 0.0) {
      leanSystem.addComponent("CO2", -co2ToStrip);
    }
    if (leanSystem.hasComponent("H2S") && h2sToStrip > 0.0) {
      leanSystem.addComponent("H2S", -h2sToStrip);
    }
    if (waterOverhead > 0.0) {
      leanSystem.addComponent("water", -waterOverhead);
    }
    leanSystem.setTemperature(reboilerTemperatureC + 273.15);
    if (pitzerPressureBar > 0.0) {
      leanSystem.setPressure(pitzerPressureBar);
      // Keep the remaining apparent CO2 in the liquid. Its ionic speciation was resolved by the Pitzer model.
      leanSystem.setForceSinglePhase(PhaseType.AQUEOUS);
    }
    leanSystem.init(0);
    ThermodynamicOperations leanOps = new ThermodynamicOperations(leanSystem);
    try {
      leanOps.TPflash();
      leanSystem.initProperties();
    } catch (Exception ex) {
      if (pitzerPressureBar > 0.0) {
        throw new IllegalStateException("Failed to initialize the regenerated Pitzer solvent", ex);
      }
      logger.error("Flash failed for lean amine in regenerator", ex);
    }

    // --- Acid gas overhead: stripped CO2/H2S plus some water vapour ---
    SystemInterface acidSystem = richAmineInStream.getThermoSystem().clone();
    if (acidSystem.getForcedSinglePhaseType() != null) {
      // Only the solvent is held as liquid. The stripped gas leaves as vapour.
      acidSystem.setForcePhaseTypes(false);
    }
    acidSystem.setEmptyFluid();
    if (acidSystem.hasComponent("CO2") && co2ToStrip > 0.0) {
      acidSystem.addComponent("CO2", co2ToStrip);
    }
    if (acidSystem.hasComponent("H2S") && h2sToStrip > 0.0) {
      acidSystem.addComponent("H2S", h2sToStrip);
    }
    if (waterOverhead > 0.0) {
      acidSystem.addComponent("water", waterOverhead);
    }
    acidSystem.setTemperature(condenserTemperatureC + 273.15);
    if (pitzerPressureBar > 0.0) {
      acidSystem.setPressure(pitzerPressureBar);
    }
    if (acidGasToStrip > 0.0 || pitzerPressureBar == 0.0) {
      acidSystem.init(0);
      ThermodynamicOperations acidOps = new ThermodynamicOperations(acidSystem);
      try {
        acidOps.TPflash();
        acidSystem.initProperties();
      } catch (Exception ex) {
        if (pitzerPressureBar > 0.0) {
          throw new IllegalStateException("Failed to initialize the stripped CO2 stream", ex);
        }
        logger.error("Flash failed for acid gas in regenerator", ex);
      }
    }
    leanAmineOutStream.setThermoSystem(leanSystem);
    leanAmineOutStream.setCalculationIdentifier(id);
    acidGasOutStream.setThermoSystem(acidSystem);
    acidGasOutStream.setCalculationIdentifier(id);

    // --- Reboiler duty estimate ---
    calcReboilerDuty(co2ToStrip, h2sToStrip, amineMoles > 0.0 ? co2Moles / amineMoles : 0.0);

    setCalculationIdentifier(id);
  }

  /**
   * Gets a summary of the regenerator design and performance.
   *
   * @return design summary string
   */
  public String getDesignSummary() {
    StringBuilder sb = new StringBuilder();
    sb.append("Amine Regenerator Design Summary\n");
    sb.append("=================================\n");
    sb.append(String.format("Amine type: %s at %.1f wt%%\n", amineType, getAmineConcentrationWtPct()));
    sb.append(String.format("Reboiler temperature: %.1f degC\n", reboilerTemperatureC));
    getDegradationFinding().ifPresent(finding -> sb.append("WARNING: ").append(finding.describe()).append('\n'));
    sb.append(String.format("Rich amine loading: %.3f mol/mol\n", richLoading));
    sb.append(String.format("Lean amine loading: %.3f mol/mol\n", leanLoading));
    if (pitzerPressureBar > 0.0) {
      sb.append(String.format("Pitzer equilibrium at %.3f bara, CO2 fugacity %.4g bar, estimated duty\n",
          pitzerPressureBar, pitzerFugacityBar));
    } else {
      sb.append(String.format("Regeneration efficiency: %.1f%%\n", regenerationEfficiency * 100.0));
    }
    sb.append(String.format("Reboiler duty: %.1f kW\n", reboilerDutyKW));
    sb.append(String.format("Specific reboiler duty: %.2f MJ/kg CO2\n", specificReboilerDutyMJperKgCO2));
    sb.append(String.format("Specific reboiler duty: %.2f MJ/kg acid gas\n", specificReboilerDutyMJperKgAcidGas));
    return sb.toString();
  }
}
