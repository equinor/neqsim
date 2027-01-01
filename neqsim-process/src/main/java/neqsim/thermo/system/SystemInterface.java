package neqsim.thermo.system;

import neqsim.chemicalreactions.ChemicalReactionOperations;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionConcentrationBasis;
import neqsim.chemicalreactions.chemicalreaction.ChemicalReactionDataSource;
import neqsim.physicalproperties.PhysicalPropertyType;
import neqsim.physicalproperties.interfaceproperties.InterphasePropertiesInterface;
import neqsim.physicalproperties.system.PhysicalPropertyModel;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.characterization.OilAssayCharacterisation;
import neqsim.thermo.characterization.PseudoComponentCombiner;
import neqsim.thermo.characterization.TbpClosure;
import neqsim.thermo.characterization.WaxModelInterface;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.mixingrule.EosMixingRuleType;
import neqsim.thermo.mixingrule.MixingRuleTypeInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.tracer.AqueousTracerState;
import neqsim.util.ExcludeFromJacocoGeneratedReport;
import neqsim.util.unit.TemperatureUnit;

/**
 * SystemInterface interface.
 *
 * @author asmund
 * @version $Id: $Id
 */
public interface SystemInterface extends Cloneable, java.io.Serializable {
  /** Preserves class tokens serialized by NeqSim 3.31.0. */
  long serialVersionUID = 7858167945950718241L;

  /**
   * Returns immutable passive aqueous tracer amounts on this fluid's extensive material basis.
   *
   * @return kilograms for an inventory, interpreted as kg/s by a process stream
   */
  default AqueousTracerState getAqueousTracerState() {
    return AqueousTracerState.empty();
  }

  /**
   * Replaces the complete passive tracer state without modifying any EOS species or properties.
   *
   * @param state nonnull immutable tracer state on the same extensive basis as this fluid
   * @throws UnsupportedOperationException if a custom fluid does not support nonempty tracer state
   */
  default void setAqueousTracerState(AqueousTracerState state) {
    if (state == null) {
      throw new IllegalArgumentException("Aqueous tracer state is required");
    }
    if (!state.isEmpty()) {
      throw new UnsupportedOperationException("This fluid implementation does not support aqueous tracers");
    }
  }

  /**
   * Transfers a phase fraction and reports the actual fraction of the donor inventory moved.
   *
   * <p>
   * This is the native mechanical transfer used for separator entrainment. Returning the actual donor fraction lets
   * passive material follow the same operation without reconstructing a small transfer by subtraction of two large
   * component inventories.
   * </p>
   *
   * @param fraction specified entrainment fraction
   * @param specification mole, mass or volume basis
   * @param specifiedStream feed or product interpretation
   * @param fromPhaseName donor phase name
   * @param toPhaseName receiving phase name
   * @return actual fraction of the donor phase transferred, or zero when no transfer occurred
   * @throws UnsupportedOperationException if the fluid does not expose a native transfer fraction
   */
  default double transferPhaseFractionToPhase(double fraction, String specification, String specifiedStream,
      String fromPhaseName, String toPhaseName) {
    throw new UnsupportedOperationException("This fluid does not expose native phase-transfer fractions");
  }

  /**
   * return two fluid added as a new fluid.
   *
   * @param addFluid1 first fluid to add
   * @param addFluid2 second fluid o add
   * @return new fluid
   */
  public static SystemInterface addFluids(SystemInterface addFluid1, SystemInterface addFluid2) {
    SystemInterface newFluid = addFluid1.clone();
    newFluid.addFluid(addFluid2);
    return newFluid;
  }

  /**
   * Combine fluids and redistribute pseudo components to a requested number.
   *
   * @param numberOfPseudoComponents target number of pseudo components
   * @param fluids fluids to combine
   * @return combined fluid
   */
  public static SystemInterface combineReservoirFluids(int numberOfPseudoComponents, SystemInterface... fluids) {
    return PseudoComponentCombiner.combineReservoirFluids(numberOfPseudoComponents, fluids);
  }

  /**
   * Characterize a fluid to match the pseudo component definition of a reference fluid.
   *
   * @param source fluid to characterize
   * @param reference fluid providing the pseudo component definition
   * @return characterized fluid with pseudo components aligned to the reference
   */
  public static SystemInterface characterizeToReference(SystemInterface source, SystemInterface reference) {
    return PseudoComponentCombiner.characterizeToReference(source, reference);
  }

  /**
   * addCapeOpenProperty.
   *
   * @param propertyName a {@link java.lang.String} object
   */
  public void addCapeOpenProperty(String propertyName);

  /**
   * addCharacterized.
   *
   * @param charNames an array of {@link java.lang.String} objects
   * @param charFlowrate an array of type double
   * @param molarMass an array of type double
   * @param relativedensity an array of type double
   */
  public void addCharacterized(String[] charNames, double[] charFlowrate, double[] molarMass, double[] relativedensity);

  /**
   * add a component to a fluid. If component already exists, the moles will be added to the existing component.
   *
   * @param inComponent Component object to add.
   */
  public void addComponent(ComponentInterface inComponent);

  /**
   * Changes the amount of a component that is already in the fluid.
   *
   * @param index Component number to add
   * @param moles number of moles (per second) of the component to be added to the fluid. A negative number removes the
   * component. Not more is removed than the fluid has, and a warning is logged if more was asked for.
   */
  public void addComponent(int index, double moles);

  /**
   * Change an existing component in one phase. A withdrawal is limited to that phase's available component inventory.
   * The phase, overall component and system totals all change by the amount actually applied.
   *
   * @param index component number
   * @param moles signed change in mol or mol/s, negative for withdrawal
   * @param phaseNumber logical phase number as in {@link #getPhase(int)}
   * @throws IllegalArgumentException if the amount is non-finite, the phase is invalid or a withdrawal targets an
   * inactive phase
   */
  public void addComponent(int index, double moles, int phaseNumber);

  /**
   * add a component to a fluid with no moles.
   *
   * @param name Name of the component to add. See NeqSim database for component in the database.
   */
  public default void addComponent(String name) {
    addComponent(name, 0);
  }

  /**
   * add a component to a fluid. If component already exists, the moles will be added to the existing component.
   *
   * <p>
   * A new component can be added after {@code setMixingRule(...)}. The next flash or {@code init(1)} reads the
   * interaction parameters of the new component from the database and keeps all other parameters, including fitted
   * values. Electrolyte models refuse this with an {@link IllegalStateException}; call {@code setMixingRule(...)} again
   * for them.
   * </p>
   *
   * @param name Name of the component to add. See NeqSim database for component in the database.
   * @param moles number of moles (per second) of the component to be added to the fluid. A negative number removes an
   * existing component. Not more is removed than the fluid has, and a warning is logged if more was asked for.
   */
  public void addComponent(String name, double moles);

  /**
   * Add a component with user supplied critical properties.
   *
   * <p>
   * If {@code name} is in the NeqSim database the database component is used and only Tc, Pc and the acentric factor
   * are overridden. If it is not (for example "C7P"), a placeholder component is created: its ideal-gas heat capacity
   * (CpA..CpE) is a generic default, not a value for the given substance, so Cp, enthalpy and temperature changes
   * (compressors, coolers, JT) are wrong even though density and phase equilibrium look correct. Use
   * {@link #addTBPfraction(String, double, double, double)} for hydrocarbon pseudo components, or set the coefficients
   * with {@code ComponentInterface.setCpA..setCpE}.
   * </p>
   *
   * @param name Name of the component to add. See NeqSim database for component in the database.
   * @param moles number of moles (per second) of the component to be added to the fluid
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param acs acentric factor
   */
  public void addComponent(String name, double moles, double TC, double PC, double acs);

  /**
   * Add a component to one phase or withdraw up to the amount of an existing component in that phase.
   *
   * @param name Name of the component to add. See NeqSim database for component in the database.
   * @param moles signed change in mol or mol/s, negative for withdrawal
   * @param phaseNumber logical phase number as in {@link #getPhase(int)}
   * @throws IllegalArgumentException if the amount is non-finite, the phase is invalid or a withdrawal targets an
   * inactive phase
   * @see #addComponent(int, double, int)
   */
  public void addComponent(String name, double moles, int phaseNumber);

  /**
   * add a component to a fluid. If component already exists, the amount will be added to the existing component.
   *
   * @param name Name of the component to add. See NeqSim database for component in the database.
   * @param value The amount.
   * @param unitName the unit of rate (sported units are kg/sec, mol/sec, Nlitre/min, kg/hr, Sm^3/hr, Sm^3/day,
   * MSm^3/day ..
   */
  public void addComponent(String name, double value, String unitName);

  /**
   * Change a component rate in one phase. The phase withdrawal limit applies after conversion to mol/s.
   *
   * @param name Name of the component to add. See NeqSim database for component in the database.
   * @param value signed component rate, negative for withdrawal
   * @param unitName the unit of the flow rate (eg. mol/sec, kg/sec, etc.)
   * @param phaseNumber logical phase number as in {@link #getPhase(int)}
   * @throws IllegalArgumentException if the rate is non-finite, the phase is invalid or a withdrawal targets an
   * inactive phase
   * @see #addComponent(String, double, int)
   */
  public void addComponent(String name, double value, String unitName, int phaseNumber);

  /**
   * Add named components to a System. Does nothing if components already exist in System.
   *
   * @param names Names of the components to be added. See NeqSim database for available components in the database.
   */
  public default void addComponents(String[] names) {
    for (int i = 0; i < names.length; i++) {
      addComponent(names[i], 0.0);
    }
  }

  /**
   * Add named components to a System with a number of moles. If component already exists, the moles will be added to
   * the component.
   *
   * @param names Names of the components to be added. See NeqSim database for available components in the database.
   * @param moles Number of moles to add per component.
   */
  public default void addComponents(String[] names, double[] moles) {
    for (int i = 0; i < names.length; i++) {
      addComponent(names[i], moles[i]);
    }
  }

  /**
   * addFluid.
   *
   * @param addSystem a {@link neqsim.thermo.system.SystemInterface} object
   * @return SystemInterface
   */
  public SystemInterface addFluid(SystemInterface addSystem);

  /**
   * addFluid.
   *
   * @param addSystem a {@link neqsim.thermo.system.SystemInterface} object
   * @param phaseNum phase number of phase to add fluid to
   * @return SystemInterface
   */
  public SystemInterface addFluid(SystemInterface addSystem, int phaseNum);

  /**
   * Transfer a fraction of phase zero to phase one. A single phase is left unchanged.
   *
   * @param fraction fraction of the gas to transfer
   */
  public void addGasToLiquid(double fraction);

  /**
   * Transfer a fraction of phase one to phase zero. A single phase is left unchanged.
   *
   * @param fraction fraction of the liquid to transfer
   */
  public void addLiquidToGas(double fraction);

  /**
   * addCharacterized.
   *
   * @param charNames an array of {@link java.lang.String} objects
   * @param charFlowrate an array of type double
   * @param molarMass an array of type double
   * @param relativedensity an array of type double
   * @param lastIsPlusFraction True if last fraction is a Plus fraction
   */
  public void addOilFractions(String[] charNames, double[] charFlowrate, double[] molarMass, double[] relativedensity,
      boolean lastIsPlusFraction);

  /**
   * addCharacterized.
   *
   * @param charNames an array of {@link java.lang.String} objects
   * @param charFlowrate an array of type double
   * @param molarMass an array of type double
   * @param relativedensity an array of type double
   * @param lastIsPlusFraction True if last fraction is a Plus fraction
   * @param lumpComponents True if component should be lumped
   * @param numberOfPseudoComponents number of pseudo components
   */
  public void addOilFractions(String[] charNames, double[] charFlowrate, double[] molarMass, double[] relativedensity,
      boolean lastIsPlusFraction, boolean lumpComponents, int numberOfPseudoComponents);

  /**
   * Add phase to SystemInterface object.
   */
  public void addPhase();

  /**
   * addPhaseFractionToPhase.
   *
   * @param fraction a double
   * @param specification a {@link java.lang.String} object
   * @param fromPhaseName a {@link java.lang.String} object
   * @param toPhaseName a {@link java.lang.String} object
   */
  public void addPhaseFractionToPhase(double fraction, String specification, String fromPhaseName, String toPhaseName);

  /**
   * addPhaseFractionToPhase.
   *
   * @param fraction a double
   * @param specification a {@link java.lang.String} object
   * @param specifiedStream a {@link java.lang.String} object
   * @param fromPhaseName a {@link java.lang.String} object
   * @param toPhaseName a {@link java.lang.String} object
   */
  public void addPhaseFractionToPhase(double fraction, String specification, String specifiedStream,
      String fromPhaseName, String toPhaseName);

  /**
   * addPlusFraction.
   *
   * @param componentName a {@link java.lang.String} object
   * @param numberOfMoles a double
   * @param molarMass a double
   * @param density a double
   */
  public void addPlusFraction(String componentName, double numberOfMoles, double molarMass, double density);

  /**
   * addSalt.
   *
   * @param componentName a {@link java.lang.String} object
   * @param value a double
   */
  public void addSalt(String componentName, double value);

  /**
   * addSolidComplexPhase.
   *
   * @param type a {@link java.lang.String} object
   */
  public void addSolidComplexPhase(String type);

  /**
   * Add a true boiling point (TBP) fraction.
   *
   * <p>
   * The density parameter is the <b>specific gravity</b> (relative density) of the fraction, which numerically equals
   * the density in g/cm3. Typical values for petroleum fractions range from 0.65 (light naphtha) to about 1.1 (heavy
   * residues). If a value greater than 1.5 is supplied (e.g. 738.0), it is assumed to be density in kg/m3 and is
   * automatically converted by dividing by 1000.
   * </p>
   *
   * @param componentName selected name of the component to be added
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass of the component in kg/mol
   * @param density specific gravity (relative density) of the component, i.e. density in g/cm3. Typical range: 0.65 to
   * 1.1. Values above 1.5 are auto-converted from kg/m3.
   * @throws UnsupportedOperationException if the selected TBP correlation requires an unsupported heavy-oil branch; use
   * the overload accepting independently validated critical properties for such fractions
   */
  public void addTBPfraction(String componentName, double numberOfMoles, double molarMass, double density);

  /**
   * Add a true boiling point (TBP) fraction with user-specified critical properties.
   *
   * <p>
   * The density parameter is the <b>specific gravity</b> (relative density) of the fraction, i.e. density in g/cm3.
   * Values above 1.5 are auto-converted from kg/m3.
   * </p>
   *
   * @param componentName name of the TBP fraction (e.g. "C7", "C10")
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol
   * @param density specific gravity (relative density), i.e. density in g/cm3. Typical range: 0.65 to 1.1. Values above
   * 1.5 are auto-converted from kg/m3.
   * @param criticalTemperature critical temperature in K
   * @param criticalPressure critical pressure in bara
   * @param acentricFactor independently validated acentric factor (dimensionless), retained without replacement by the
   * TBP m-parameter correlation; dependent critical volume and viscosity use the supplied critical properties
   */
  public void addTBPfraction(String componentName, double numberOfMoles, double molarMass, double density,
      double criticalTemperature, double criticalPressure, double acentricFactor);

  /**
   * Add a true boiling point (TBP) fraction defined by molar mass and normal boiling point.
   *
   * <p>
   * The specific gravity is obtained from the Riazi-Daubert (1980) correlation
   * <code>M = 4.5673e-5 * Tb^2.1962 * SG^-1.0164</code> (Tb in degrees Rankine, M in g/mol) inverted analytically for
   * SG, and the supplied boiling point is then used directly by the selected TBP model. Note that molar mass and
   * boiling point are not independent in this correlation, so the resulting specific gravity carries roughly the same
   * relative error as the supplied molar mass. If the pseudo-component's PNA character is known, prefer
   * {@link #calculateDensityFromBoilingPointAndWatsonK(double, double)} followed by
   * {@link #addTBPfraction(String, double, double, double)}, which is considerably more accurate.
   * </p>
   *
   * @param componentName selected name of the component to be added
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol. Correlation validated for 0.070 to 0.300 kg/mol.
   * @param boilingPoint normal boiling point in K. Correlation validated for 300 to 620 K.
   * @deprecated use {@link #addTBPfraction_Mw_Tb(String, double, double, double)}, whose name states which two
   * properties are supplied.
   */
  @Deprecated
  public void addTBPfraction2(String componentName, double numberOfMoles, double molarMass, double boilingPoint);

  /**
   * Add a fraction from its molar mass and a normal boiling point supplied with an explicit temperature unit. The
   * four-argument form takes the boiling point in kelvin.
   *
   * @param componentName name of the fraction
   * @param numberOfMoles number of moles to add
   * @param molarMass molar mass in kg/mol
   * @param boilingPoint normal boiling point in the supplied unit
   * @param unit absolute temperature unit K, C (or °C), F or R
   * @throws IllegalArgumentException if the unit is unsupported or the absolute temperature is nonfinite or nonpositive
   */
  default void addTBPfraction2(String componentName, double numberOfMoles, double molarMass, double boilingPoint,
      String unit) {
    double kelvin = TemperatureUnit.convert(boilingPoint, "°C".equals(unit) ? "C" : unit, "K");
    if (!Double.isFinite(kelvin) || kelvin <= 0.0) {
      throw new IllegalArgumentException("Normal boiling point must be finite and above absolute zero");
    }
    addTBPfraction2(componentName, numberOfMoles, molarMass, kelvin);
  }

  /**
   * Add a TBP fraction defined by molar mass and specific gravity.
   *
   * <p>
   * The named <code>addTBPfraction_*</code> family states in the method name which properties the caller supplies, in
   * the order the arguments appear. Canonical token order is <code>Mw</code>, <code>Sg</code>, <code>Tb</code>,
   * <code>Kw</code>, <code>Pna</code>, <code>Crit</code>, so there is never a question whether a method is
   * <code>_Tb_Mw</code> or <code>_Mw_Tb</code>. The correlation used to close the definition is selected with a
   * {@link neqsim.thermo.characterization.TbpClosure} argument rather than being encoded in the name.
   * </p>
   *
   * <p>
   * This is the fully determined case for the characterization models: the boiling point and critical properties follow
   * from molar mass and specific gravity with no closure needed. It is identical to
   * {@link #addTBPfraction(String, double, double, double)}.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol
   * @param density specific gravity (relative density), i.e. density in g/cm3
   */
  public void addTBPfraction_Mw_Sg(String componentName, double numberOfMoles, double molarMass, double density);

  /**
   * Add a TBP fraction defined by molar mass and normal boiling point.
   *
   * <p>
   * Uses {@link neqsim.thermo.characterization.TbpClosure#RIAZI_DAUBERT_1980} to obtain the specific gravity. That
   * closure is not the most accurate of the family, but it is the only one that is monotonic in specific gravity and
   * therefore the only one that can be inverted for it; see {@link neqsim.thermo.characterization.TbpClosure}. Because
   * molar mass and boiling point are not independent in the correlation, the resulting specific gravity carries roughly
   * the same relative error as the supplied molar mass.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol
   * @param boilingPoint normal boiling point in K
   */
  public void addTBPfraction_Mw_Tb(String componentName, double numberOfMoles, double molarMass, double boilingPoint);

  /**
   * Add a TBP fraction defined by molar mass and normal boiling point, with an explicit closure.
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol
   * @param boilingPoint normal boiling point in K
   * @param closure correlation used to obtain the specific gravity. Must satisfy
   * {@link neqsim.thermo.characterization.TbpClosure#supportsDensityFromMolarMass()}.
   */
  public void addTBPfraction_Mw_Tb(String componentName, double numberOfMoles, double molarMass, double boilingPoint,
      TbpClosure closure);

  /**
   * Add a TBP fraction defined by specific gravity and normal boiling point.
   *
   * <p>
   * Uses {@link neqsim.thermo.characterization.TbpClosure#RIAZI_DAUBERT_1987} to obtain the molar mass, which
   * reproduces the paraffins in the component database to about 1.7 % and is the most accurate closure available for
   * this direction.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param density specific gravity (relative density), i.e. density in g/cm3
   * @param boilingPoint normal boiling point in K
   */
  public void addTBPfraction_Sg_Tb(String componentName, double numberOfMoles, double density, double boilingPoint);

  /**
   * Add a TBP fraction defined by specific gravity and normal boiling point, with an explicit closure.
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param density specific gravity (relative density), i.e. density in g/cm3
   * @param boilingPoint normal boiling point in K
   * @param closure correlation used to obtain the molar mass
   */
  public void addTBPfraction_Sg_Tb(String componentName, double numberOfMoles, double density, double boilingPoint,
      TbpClosure closure);

  /**
   * Add a TBP fraction defined by normal boiling point and Watson characterization factor.
   *
   * <p>
   * The specific gravity follows exactly from the definition of the Watson factor,
   * <code>SG = (1.8*Tb)^(1/3) / Kw</code>, with no correlation error. Only the molar mass needs a closure, which
   * defaults to {@link neqsim.thermo.characterization.TbpClosure#RIAZI_DAUBERT_1987}.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param boilingPoint normal boiling point in K
   * @param watsonK Watson characterization factor. About 12.8 for paraffins, 11.0 for naphthenes and 10.1 for
   * aromatics.
   */
  public void addTBPfraction_Tb_Kw(String componentName, double numberOfMoles, double boilingPoint, double watsonK);

  /**
   * Add a TBP fraction defined by normal boiling point and Watson factor, with an explicit closure.
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param boilingPoint normal boiling point in K
   * @param watsonK Watson characterization factor
   * @param closure correlation used to obtain the molar mass
   */
  public void addTBPfraction_Tb_Kw(String componentName, double numberOfMoles, double boilingPoint, double watsonK,
      TbpClosure closure);

  /**
   * Add a TBP fraction defined by normal boiling point and PNA distribution.
   *
   * <p>
   * This is the overload for a cut characterized by a detailed hydrocarbon analysis, where the boiling point and the
   * paraffin / naphthene / aromatic split are measured but neither molar mass nor density is. The PNA fractions are
   * blended linearly into a Watson factor using the default family values of
   * {@link #calculateWatsonKFromPna(double, double, double)}, and the fraction is then added as if
   * {@link #addTBPfraction_Tb_Kw(String, double, double, double)} had been called.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param boilingPoint normal boiling point in K
   * @param paraffinFraction paraffin fraction, 0 to 1
   * @param naphtheneFraction naphthene fraction, 0 to 1
   * @param aromaticFraction aromatic fraction, 0 to 1. The three fractions must sum to 1.
   */
  public void addTBPfraction_Tb_Pna(String componentName, double numberOfMoles, double boilingPoint,
      double paraffinFraction, double naphtheneFraction, double aromaticFraction);

  /**
   * Add a TBP fraction defined by normal boiling point and PNA distribution, with explicit family Watson factors and
   * closure.
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param boilingPoint normal boiling point in K
   * @param paraffinFraction paraffin fraction, 0 to 1
   * @param naphtheneFraction naphthene fraction, 0 to 1
   * @param aromaticFraction aromatic fraction, 0 to 1. The three fractions must sum to 1.
   * @param paraffinWatsonK Watson factor representing a pure paraffin
   * @param naphtheneWatsonK Watson factor representing a pure naphthene
   * @param aromaticWatsonK Watson factor representing a pure aromatic
   * @param closure correlation used to obtain the molar mass
   */
  public void addTBPfraction_Tb_Pna(String componentName, double numberOfMoles, double boilingPoint,
      double paraffinFraction, double naphtheneFraction, double aromaticFraction, double paraffinWatsonK,
      double naphtheneWatsonK, double aromaticWatsonK, TbpClosure closure);

  /**
   * Add a TBP fraction with molar mass, specific gravity and normal boiling point all supplied.
   *
   * <p>
   * Nothing is correlated. The boiling point is applied to the selected TBP model for the duration of the call only; it
   * reaches the critical properties for the boiling-point-based models (Lee-Kesler, Twu, Cavett), while for the
   * Pedersen models it affects only the stored boiling point and the ideal gas heat capacity.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol
   * @param density specific gravity (relative density), i.e. density in g/cm3
   * @param boilingPoint normal boiling point in K
   */
  public void addTBPfraction_Mw_Sg_Tb(String componentName, double numberOfMoles, double molarMass, double density,
      double boilingPoint);

  /**
   * Add a TBP fraction with molar mass, specific gravity and measured critical properties.
   *
   * <p>
   * Nothing is correlated. Use this when the critical properties come from measurement or an external regression rather
   * than from a characterization correlation.
   * </p>
   *
   * @param componentName name of the fraction, e.g. "C7"
   * @param numberOfMoles number of moles to be added
   * @param molarMass molar mass in kg/mol
   * @param density specific gravity (relative density), i.e. density in g/cm3
   * @param criticalTemperature critical temperature in K
   * @param criticalPressure critical pressure in bara
   * @param acentricFactor acentric factor (dimensionless)
   */
  public void addTBPfraction_Mw_Sg_Crit(String componentName, double numberOfMoles, double molarMass, double density,
      double criticalTemperature, double criticalPressure, double acentricFactor);

  /**
   * Watson characterization factor of a cut from its PNA distribution.
   *
   * <p>
   * Uses the default family values derived from the pure components in the shipped component database: 12.8 for
   * paraffins, 11.0 for naphthenes and 10.1 for aromatics. The blend is linear in the supplied fractions; the Watson
   * factor is conventionally blended on a volume or mass basis, so mass or volume fractions are expected rather than
   * mole fractions.
   * </p>
   *
   * @param paraffinFraction paraffin fraction, 0 to 1
   * @param naphtheneFraction naphthene fraction, 0 to 1
   * @param aromaticFraction aromatic fraction, 0 to 1. The three fractions must sum to 1.
   * @return Watson characterization factor
   */
  public double calculateWatsonKFromPna(double paraffinFraction, double naphtheneFraction, double aromaticFraction);

  /**
   * Watson characterization factor of a cut from its PNA distribution and explicit family values.
   *
   * @param paraffinFraction paraffin fraction, 0 to 1
   * @param naphtheneFraction naphthene fraction, 0 to 1
   * @param aromaticFraction aromatic fraction, 0 to 1. The three fractions must sum to 1.
   * @param paraffinWatsonK Watson factor representing a pure paraffin
   * @param naphtheneWatsonK Watson factor representing a pure naphthene
   * @param aromaticWatsonK Watson factor representing a pure aromatic
   * @return Watson characterization factor
   */
  public double calculateWatsonKFromPna(double paraffinFraction, double naphtheneFraction, double aromaticFraction,
      double paraffinWatsonK, double naphtheneWatsonK, double aromaticWatsonK);

  /**
   * Calculate specific gravity from a normal boiling point and a Watson characterization factor.
   *
   * <p>
   * Inverts the definition <code>Kw = (1.8 * Tb)^(1/3) / SG</code>. Because the Watson factor encodes the paraffinic /
   * naphthenic / aromatic character of the cut directly, this route is typically accurate to better than 1 % when the
   * PNA split is known, against roughly 5 % for a molar-mass-based correlation. Indicative values: about 12.7 for
   * paraffinic cuts, 11.0 for naphthenic and 10.0 for aromatic.
   * </p>
   *
   * @param boilingPoint normal boiling point in K
   * @param watsonK Watson characterization factor, dimensionless. Typical range 9.5 to 13.5.
   * @return specific gravity (relative density), i.e. density in g/cm3
   */
  public double calculateDensityFromBoilingPointAndWatsonK(double boilingPoint, double watsonK);

  /**
   * Calculate density from boiling point and molar mass using TBP correlation.
   *
   * @param molarMass molar mass in kg/mol
   * @param boilingPoint boiling point in K
   * @return density in g/cm3
   */
  public double calculateDensityFromBoilingPoint(double molarMass, double boilingPoint);

  /**
   * Add to component names.
   *
   * @param name Component name to add
   */
  public void addToComponentNames(String name);

  /**
   * Getter for property allowPhaseShift.
   *
   * @return a boolean
   */
  public boolean allowPhaseShift();

  /**
   * Setter for property allowPhaseShift.
   *
   * @param allowPhaseShift a boolean
   */
  public void allowPhaseShift(boolean allowPhaseShift);

  /**
   * autoSelectMixingRule.
   */
  public void autoSelectMixingRule();

  /**
   * autoSelectModel.
   *
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface autoSelectModel();

  /**
   * calc_x_y.
   */
  public void calc_x_y();

  /**
   * calc_x_y_nonorm.
   */
  public void calc_x_y_nonorm();

  /**
   * Calculate the Henry's law constant of a component as fugacity over liquid mole fraction.
   *
   * <p>
   * The returned value is {@code H_x = f_i / x_i} in <b>bar per mole fraction</b>, evaluated between the first and the
   * second phase of the flashed system. Two phases must be present. For a concentration-based constant, which is what a
   * solubility calculation normally needs, use {@link #calcHenrysConstant(String, String)} rather than converting by
   * hand.
   * </p>
   *
   * @param component name of the component
   * @return Henry's law constant in bar per mole fraction
   * @throws java.lang.IllegalStateException if the system does not have exactly two phases
   */
  public double calcHenrysConstant(String component);

  /**
   * Calculate the Henry's law constant of a component in a requested unit.
   *
   * <p>
   * Supported units:
   * </p>
   *
   * <table>
   * <caption>Henry's law constant units</caption>
   * <tr>
   * <th>Unit string</th>
   * <th>Meaning</th>
   * </tr>
   * <tr>
   * <td>{@code bar}</td>
   * <td>{@code f_i / x_i}, bar per liquid mole fraction</td>
   * </tr>
   * <tr>
   * <td>{@code mol/m3/bar}</td>
   * <td>dissolved concentration per bar of fugacity</td>
   * </tr>
   * <tr>
   * <td>{@code mmol/L/bar}</td>
   * <td>numerically identical to {@code mol/m3/bar}</td>
   * </tr>
   * <tr>
   * <td>{@code mol/L/bar}</td>
   * <td>dissolved concentration per bar, molar basis</td>
   * </tr>
   * <tr>
   * <td>{@code mg/L/bar}</td>
   * <td>dissolved mass concentration per bar</td>
   * </tr>
   * </table>
   *
   * <p>
   * Note that one mol/m3 is identical to one mmol/L, so a constant in mol/(m3 bar) is also the dissolved concentration
   * in mmol/L per bar. Both spellings are accepted so that a caller does not have to convert, which is where unit
   * errors are normally introduced.
   * </p>
   *
   * @param component name of the component
   * @param unit requested unit; null or empty is treated as {@code bar}
   * @return Henry's law constant in the requested unit
   * @throws java.lang.IllegalStateException if the system does not have exactly two phases
   * @throws java.lang.IllegalArgumentException if the unit is not supported
   */
  public double calcHenrysConstant(String component, String unit);

  /**
   * calcInterfaceProperties.
   */
  public void calcInterfaceProperties();

  /**
   * calcKIJ.
   *
   * @param ok a boolean
   */
  public void calcKIJ(boolean ok);

  /**
   * calcResultTable.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public default String[][] calcResultTable() {
    return createTable("");
  }

  /**
   * changeComponentName.
   *
   * @param name a {@link java.lang.String} object
   * @param newName a {@link java.lang.String} object
   */
  public void changeComponentName(String name, String newName);

  /**
   * checkStability.
   *
   * @return a boolean
   */
  public boolean checkStability();

  /**
   * checkStability.
   *
   * @param val a boolean
   */
  public void checkStability(boolean val);

  /**
   * Initialize chemical-reaction topology for the current component identities.
   *
   * <p>
   * This call can add reaction species. Configure the component database and mixing rule afterwards. If a mixing rule
   * was already selected and the component count changes, Furst/electrolyte-CPA initialization rejects its stale
   * interaction matrices with an {@link IllegalStateException}. Re-run {@code createDatabase(true)} and
   * {@code setMixingRule(...)} before initialization or a flash, then reapply any custom interaction parameters.
   * </p>
   *
   * <p>
   * Adding, removing, or renaming a component after this call makes the reaction state stale. Before the next reactive
   * calculation, call this method again, repopulate the component database, and reapply the mixing rule.
   * </p>
   *
   * <p>
   * A fluid with an amine and CO2 or H2S can lack reactions, because some amine reactions are switched off in the
   * database. A warning is then logged, and {@link ChemicalReactionOperations#getMissingAmineReactions()} lists them.
   * The calculated acid gas pressure is far too high for such a fluid.
   * </p>
   */
  public void chemicalReactionInit();

  /**
   * clearAll.
   */
  public void clearAll();

  /**
   * Clones the fluid for internal thermodynamic work (stability analysis, trial flashes) without copying its
   * physical-property and interfacial-property models.
   *
   * <p>
   * The copy carries the complete thermodynamic state and is considerably cheaper to create than {@link #clone()}.
   * Transport properties requested from the copy are evaluated with default models, so the copy must not be handed out
   * as a process result.
   * </p>
   *
   * @return a thermodynamics-only copy of this fluid
   */
  public default SystemInterface cloneThermoOnly() {
    return clone();
  }

  /**
   * Creates an independently mutable copy of this thermodynamic system.
   *
   * <p>
   * Phase, component, and initialized chemical-reaction state in the returned system are owned by the copy. Changing or
   * solving a reactive clone must therefore not mutate the source system.
   * </p>
   *
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface clone();

  /**
   * method to read pure component and interaction parameters from the NeqSim database and create temporary tables with
   * parameters for active fluid.
   *
   * <p>
   * NB! Resets the mixing rule of each phase.
   * </p>
   *
   * @param reset If reset is set to true, new temporary tables with parameters for the added components will be
   * created. When parameters are needed (eg. when adding components or when setting a mixing rule) it will try to find
   * them in the temporary tables first eg. COMPTEMP (for pure component parameters) and INTERTEMP (for interaction
   * parameters). If reset is set to false it will not create new temporary tables. If a fluid is created with the same
   * components many times, performance improvements will be obtained, if temporary tables are created the first time
   * (reset=true), and then the same tables is used when creating new fluids with the same temporary tables
   * (reset=false)
   */
  public void createDatabase(boolean reset);

  /**
   * createTable.
   *
   * @param name a {@link java.lang.String} object
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] createTable(String name);

  /**
   * deleteFluidPhase.
   *
   * @param phaseNum a int
   */
  public void deleteFluidPhase(int phaseNum);

  /**
   * display.
   */
  @ExcludeFromJacocoGeneratedReport
  public default void display() {
    display(this.getFluidName());
  }

  /**
   * display.
   *
   * @param name a {@link java.lang.String} object
   */
  public void display(String name);

  /**
   * Getter for property <code>multiPhaseCheck</code>.
   *
   * @return a boolean
   */
  public boolean doMultiPhaseCheck();

  /**
   * Check if enhanced stability analysis is enabled. When enabled, the flash calculation uses Wilson K-value initial
   * guesses and tests both vapor-like and liquid-like trial phases for more robust detection of multiple liquid phases
   * (e.g., liquid-liquid-vapor equilibria in sour gas or CO2 systems).
   *
   * @return true if enhanced stability analysis is enabled
   */
  public boolean doEnhancedMultiPhaseCheck();

  /**
   * doSolidPhaseCheck.
   *
   * @return a boolean
   */
  public boolean doSolidPhaseCheck();

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object o);

  /**
   * Getter for property <code>beta</code>.
   *
   * <p>
   * Gets value for heaviest phase.
   *
   * @return Beta value
   */
  public double getBeta();

  /**
   * Getter for property <code>beta</code> for a specific phase.
   *
   * @param phaseNum Number of phase to get beta for.
   * @return Beta value for
   */
  public double getBeta(int phaseNum);

  /**
   * getCapeOpenProperties10.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[] getCapeOpenProperties10();

  /**
   * getCapeOpenProperties11.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[] getCapeOpenProperties11();

  /**
   * getCASNumbers.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[] getCASNumbers();

  /**
   * Getter for property characterization.
   *
   * @return a {@link neqsim.thermo.characterization.Characterise} object
   */
  public neqsim.thermo.characterization.Characterise getCharacterization();

  /**
   * Check whether the model gives fugacity coefficients of ions that can be tied to infinite dilution in water, with
   * matching enthalpy and entropy. Reactions between ions can then use formation data.
   *
   * @return true if the model has an aqueous reference state for ions
   */
  public default boolean hasAqueousIonReference() {
    return false;
  }

  /**
   * Check whether an ordinary TP flash of this model solves aqueous reactions and phase equilibrium in turn, so that
   * the endpoint must be verified and may be replaced by the coupled reactive flash.
   *
   * @return true if the endpoint of a reactive electrolyte flash must be verified
   */
  public default boolean needsCoupledReactionCheck() {
    return false;
  }

  /**
   * Get the storage slot of the phase equation that can hold ions. Models with one equation for all phases use the
   * first slot. Models that combine an equation of state with an activity model override this method.
   *
   * @return index in the phase array for a single aqueous phase
   */
  public default int getAqueousPhaseSlot() {
    return 0;
  }

  /**
   * Create the standard state used by Gibbs-energy flashes of this model. Models with their own reference state for
   * reacting species override this method. The flash algorithms use nothing else from the model but its fugacities.
   *
   * @param reactive for each component, whether its amount can change by reaction
   * @return standard potentials and caloric reference of the species
   */
  public default ReactionStandardState createReactionStandardState(boolean[] reactive) {
    return new ReactionStandardState(this, reactive);
  }

  /**
   * getChemicalReactionOperations.
   *
   * @return a {@link neqsim.chemicalreactions.ChemicalReactionOperations} object
   */
  public ChemicalReactionOperations getChemicalReactionOperations();

  /**
   * Get the reaction-data source appropriate for this thermodynamic model.
   *
   * <p>
   * The default source is shared by electrolyte EOS and electrolyte GE systems. Models with a dedicated
   * parameterization override this method explicitly.
   * </p>
   *
   * @return reaction-data source used by {@link #chemicalReactionInit()}
   */
  public default ChemicalReactionDataSource getChemicalReactionDataSource() {
    return ChemicalReactionDataSource.STANDARD;
  }

  /**
   * Get the concentration basis used to evaluate chemical-reaction quotients.
   *
   * @return reaction concentration basis used by chemical equilibrium
   */
  public default ChemicalReactionConcentrationBasis getChemicalReactionConcentrationBasis() {
    return ChemicalReactionConcentrationBasis.MOLE_FRACTION;
  }

  /**
   * getCompFormulaes.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[] getCompFormulaes();

  /**
   * getCompIDs.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[] getCompIDs();

  /**
   * Get normalized names of all components in System.
   *
   * @return Array of names of components in System.
   */
  public String[] getCompNames();

  /**
   * Get component by index.
   *
   * @param i Component index
   * @return a {@link neqsim.thermo.component.ComponentInterface} object
   */
  public default ComponentInterface getComponent(int i) {
    return getPhase(0).getComponent(i);
  }

  /**
   * Get component by name.
   *
   * @param name Name of component
   * @return a {@link neqsim.thermo.component.ComponentInterface} object
   */
  public default ComponentInterface getComponent(String name) {
    return getPhase(0).getComponent(name);
  }

  /**
   * Get normalized names of components in System.
   *
   * @return Array of names of components in system.
   */
  public default String[] getComponentNames() {
    return getPhase(0).getComponentNames();
  }

  /**
   * getComponentNameTag.
   *
   * @return a {@link java.lang.String} object
   */
  public String getComponentNameTag();

  /**
   * method to return fluid volume with Peneloux volume correction.
   *
   * @return volume in unit m3
   */
  public double getCorrectedVolume();

  /**
   * method to return the volume fraction of a phase note: with Peneloux volume correction.
   *
   * @param phaseNumber number of the phase to get volume fraction for
   * @return volume fraction
   */
  public double getCorrectedVolumeFraction(int phaseNumber);

  /**
   * method to return specific heat capacity (Cp).
   *
   * @return Cp in unit J/K
   */
  public double getCp();

  /**
   * method to return specific heat capacity (Cp) in a specified unit.
   *
   * @param unit Supported units are J/K, J/molK, J/kgK and kJ/kgK
   * @return Cp in specified unit
   */
  public double getCp(String unit);

  /**
   * method to return specific heat capacity (Cv).
   *
   * @return Cv in unit J/K
   */
  public double getCv();

  /**
   * method to return specific heat capacity (Cp) in a specified unit.
   *
   * @param unit Supported units are J/K, J/molK, J/kgK and kJ/kgK
   * @return Cp in specified unit
   */
  public double getCv(String unit);

  /**
   * Get density of a fluid note: without Peneloux volume correction.
   *
   * @return density with unit kg/m3
   */
  public double getDensity();

  /**
   * Get density of a fluid note: with Peneloux volume correction.
   *
   * @param unit Supported units are kg/m3, mol/m3
   * @return density in specified unit
   */
  public double getDensity(String unit);

  /**
   * Calculates density at specified reference conditions without modifying the current fluid state.
   *
   * <p>
   * This method clones the fluid, performs a TP flash at the reference conditions, initializes physical properties, and
   * returns the density. The original fluid is not modified.
   * </p>
   *
   * <p>
   * Common reference conditions:
   * </p>
   * <ul>
   * <li>Standard: 15 deg C, 1.01325 bara (ISO 5024)</li>
   * <li>Normal: 0 deg C, 1.01325 bara</li>
   * <li>API 60F: 15.56 deg C, 1.01325 bara</li>
   * </ul>
   *
   * @param refTemperature reference temperature
   * @param tempUnit temperature unit, e.g. "C" or "K"
   * @param refPressure reference pressure
   * @param pressUnit pressure unit, e.g. "bara" or "atm"
   * @return density at reference conditions in kg/m3
   */
  public default double getDensityAtReferenceConditions(double refTemperature, String tempUnit, double refPressure,
      String pressUnit) {
    SystemInterface refFluid = clone();
    refFluid.setTemperature(refTemperature, tempUnit);
    refFluid.setPressure(refPressure, pressUnit);
    neqsim.thermodynamicoperations.ThermodynamicOperations ops = new neqsim.thermodynamicoperations.ThermodynamicOperations(
        refFluid);
    ops.TPflashForModel();
    refFluid.initProperties();
    return refFluid.getDensity("kg/m3");
  }

  /**
   * getdVdPtn.
   *
   * @return a double
   */
  public double getdVdPtn();

  /**
   * getdVdTpn.
   *
   * @return a double
   */
  public double getdVdTpn();

  /**
   * Creates a negligible-inventory clone retaining the feed composition and thermodynamic model.
   *
   * <p>
   * Each overall component amount is scaled by 1e-30. All physical phase-storage slots receive the same scaled overall
   * inventory, including inactive slots, so subsequent initialization cannot restore an unscaled phase. An already
   * empty source remains empty. This is a template for absent phase outlets, not a phase extraction.
   * </p>
   *
   * @return an independent clone with normalized feed composition and negligible total inventory
   */
  public SystemInterface getEmptySystemClone();

  /**
   * Get the total enthalpy of a fluid.
   *
   * @return molar mass in unit J (Joule)
   */
  public double getEnthalpy();

  /**
   * Select formation-based enthalpy for every component and phase. Supported phases use the standard Cp-polynomial plus
   * EOS-departure enthalpy. Native caloric models with independent references, solids and aqueous ions are not
   * supported by this option. Add components and any user-supplied formation data before enabling it. All streams
   * connected in an energy balance must use the same reference. Entropy is unchanged.
   *
   * @param useFormationEnthalpy true for Hf(298.15 K) plus the Cp integral from 298.15 K; false for the legacy sensible
   * enthalpy reference at 273.15 K (default)
   * @throws IllegalStateException if any component lacks reviewed formation data or a phase uses an unsupported caloric
   * reference
   */
  public default void setUseIdealGasEnthalpyOfFormation(boolean useFormationEnthalpy) {
    if (useFormationEnthalpy) {
      throw new IllegalStateException("Formation reference is unsupported by this system");
    }
  }

  /**
   * Check the selected system enthalpy reference.
   *
   * @return true if formation enthalpies are included in stream enthalpy
   */
  public default boolean isUsingIdealGasEnthalpyOfFormation() {
    return false;
  }

  /**
   * method to return total enthalpy in a specified unit.
   *
   * @param unit Supported units are 'J', 'J/mol', 'kJ/kmol', 'J/kg' and 'kJ/kg'
   * @return enthalpy in specified unit
   */
  public double getEnthalpy(String unit);

  /**
   * method to return total entropy of the fluid.
   *
   * @return entropy in unit J/K (Joule/Kelvin)
   */
  public double getEntropy();

  /**
   * method to return total entropy of the fluid.
   *
   * @param unit unit supported units are J/K, J/molK, J/kgK and kJ/kgK
   * @return entropy in specified unit
   */
  public double getEntropy(String unit);

  /**
   * method to return exergy defined as (h1-T0*s1) in a unit Joule.
   *
   * @param temperatureOfSurroundings in Kelvin
   * @return a double
   */
  public double getExergy(double temperatureOfSurroundings);

  /**
   * method to return exergy in a specified unit.
   *
   * <p>
   * The fluid of a stream holds the amount per second, so J and W give the same number.
   * </p>
   *
   * @param temperatureOfSurroundings in Kelvin
   * @param exergyUnit J, kJ, MJ, W, kW, MW, J/mol, J/kg or kJ/kg
   * @return exergy in specified unit
   * @throws IllegalArgumentException if the unit is not supported
   */
  public double getExergy(double temperatureOfSurroundings, String exergyUnit);

  /**
   * method to return flow rate of fluid.
   *
   * @param flowunit Supported units are kg/sec, kg/min, kg/hr, kg/day, m3/sec, Am3/sec, m3/min, Am3/min, m3/hr, Am3/hr,
   * m3/day, Am3/day, idSm3/sec, idSm3/min, idSm3/hr, idSm3/day, Sm3/sec, Sm3/min, Sm3/hr, Sm3/day, MSm3/day, MSm3/hr,
   * mole/sec, mol/sec, mole/min, mol/min, mole/hr, mol/hr, kmole/sec, kmol/sec, kmole/min, kmol/min, kmole/hr, kmol/hr,
   * kmole/day, kmol/day, lbmole/hr, lb/hr, barrel/day, gallons/min
   * @return flow rate in specified unit
   */
  public double getFlowRate(String flowunit);

  /**
   * Getter for property info.
   *
   * @return a {@link java.lang.String} object
   */
  public String getFluidInfo();

  /**
   * getFluidName.
   *
   * @return a {@link java.lang.String} object
   */
  public String getFluidName();

  /**
   * method to return heat capacity ratio/adiabatic index/Poisson constant.
   *
   * @return kappa
   */
  public double getGamma();

  /**
   * method to return heat capacity ratio calculated as Cp/(Cp-R*nMoles).
   *
   * @return kappa
   */
  public default double getGamma2() {
    return getCp() / (getCp() - ThermodynamicConstantsInterface.R * getTotalNumberOfMoles());
  }

  /**
   * getGasPhase.
   *
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getGasPhase();

  /**
   * getGibbsEnergy.
   *
   * @return a double
   */
  public double getGibbsEnergy();

  /**
   * getHeatOfVaporization.
   *
   * @return a double
   */
  public double getHeatOfVaporization();

  /**
   * getHelmholtzEnergy.
   *
   * @return a double
   */
  public double getHelmholtzEnergy();

  /**
   * Getter for property hydrateCheck.
   *
   * @return a boolean
   */
  public boolean getHydrateCheck();

  /**
   * Get ideal liquid density of fluid in given unit.
   *
   * @param unit {@link java.lang.String} Supported units are kg/m3 and gr/cm3
   * @return a double
   */
  public double getIdealLiquidDensity(String unit);

  /**
   * method to return interfacial tension between two phases.
   *
   * @param phase1 phase number of phase1
   * @param phase2 phase number of phase2
   * @return interfacial tension with unit N/m
   */
  public double getInterfacialTension(int phase1, int phase2);

  /**
   * getInterfacialTension.
   *
   * @param phase1 phase number of phase1
   * @param phase2 phase number of phase2
   * @param unit a {@link java.lang.String} object
   * @return interfacial tension with specified unit
   */
  public double getInterfacialTension(int phase1, int phase2, String unit);

  /**
   * method to return interfacial tension between two phases.
   *
   * @param phase1 phase type of phase1 as string (valid phases are gas, oil, aqueous)
   * @param phase2 phase type of phase2 as string (valid phases are gas, oil, aqueous)
   * @return interfacial tension with unit N/m. If one or both phases does not exist - the method will return NaN
   */
  public double getInterfacialTension(String phase1, String phase2);

  /**
   * method to return internal energy (U) in unit J.
   *
   * @return internal energy in unit Joule (J)
   */
  public double getInternalEnergy();

  /**
   * method to return internal energy (U) in a specified unit.
   *
   * @param unit Supported units are 'J', 'J/mol', 'J/kg' and 'kJ/kg'
   * @return enthalpy in specified unit
   */
  public double getInternalEnergy(String unit);

  /**
   * getInterphaseProperties.
   *
   * @return a {@link neqsim.physicalproperties.interfaceproperties.InterphasePropertiesInterface} object
   */
  public InterphasePropertiesInterface getInterphaseProperties();

  /**
   * Get the Joule Thomson Coefficient of a system. Based on a phase mole fraction basis average
   *
   * @return Joule Thomson coefficient in K/bar
   */
  public double getJouleThomsonCoefficient();

  /**
   * Get the Joule Thomson Coefficient of a system. Based on a phase mole fraction basis average.
   *
   * @param unit Supported units are K/bar, C/bar
   * @return Joule Thomson coefficient in specified unit
   */
  public double getJouleThomsonCoefficient(String unit);

  /**
   * method to return heat capacity ratio/adiabatic index/Poisson constant.
   *
   * @return kappa
   */
  public double getKappa();

  /**
   * getKinematicViscosity.
   *
   * @return a double
   */
  public double getKinematicViscosity();

  /**
   * method to return kinematic viscosity in a specified unit.
   *
   * @param unit Supported units are m2/sec
   * @return kinematic viscosity in specified unit
   */
  public double getKinematicViscosity(String unit);

  /**
   * getLiquidPhase.
   *
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getLiquidPhase();

  /**
   * getLiquidVolume.
   *
   * @return a double
   */
  public double getLiquidVolume();

  /**
   * getLowestGibbsEnergyPhase.
   *
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getLowestGibbsEnergyPhase();

  /**
   * method to return mass of fluid.
   *
   * @param unit Supported units are kg, gr, tons
   * @return mass in specified unit
   */
  public double getMass(String unit);

  /**
   * Getter for property <code>maxNumberOfPhases</code>.
   *
   * @return Gets the maximum allowed number of phases to use.
   */
  public int getMaxNumberOfPhases();

  /**
   * getMixingRule.
   *
   * @return A MixingRuleTypeInterface
   */
  public MixingRuleTypeInterface getMixingRule();

  /**
   * getMixingRuleName.
   *
   * @return a {@link java.lang.String} object
   */
  public String getMixingRuleName();

  /**
   * Getter for property <code>modelName</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public String getModelName();

  /**
   * Reports whether this exact thermodynamic model has qualified direct tangent-plane seeding for incipient
   * vapor-liquid equilibrium.
   *
   * <p>
   * The default is deliberately conservative. A model implementation should return {@code true} only after its vapor-
   * and liquid-root behavior has been qualified at both bubble and dew boundaries. Flash algorithms use this capability
   * instead of model-name checks.
   * </p>
   *
   * @return {@code true} when direct incipient-VLE tangent-plane seeding is qualified
   */
  public default boolean supportsDirectTpdStabilitySeed() {
    return false;
  }

  /**
   * Returns the overall mole composition vector in unit mole fraction.
   *
   * @return an array of type double
   */
  public double[] getMolarComposition();

  /**
   * Returns the overall composition vector in unit mass fraction.
   *
   * @return an array of type double
   */
  public double[] getWeightBasedComposition();

  /**
   * Get molar mass of system.
   *
   * <p>
   * Note: the return value is in kg/mol (SI), not g/mol. Multiply by 1000 to convert to g/mol, or use
   * {@link #getMolarMass(String)} with unit "g/mol".
   * </p>
   *
   * @return molar mass in unit kg/mol
   */
  public double getMolarMass();

  /**
   * Get molar mass of a fluid in the specified unit.
   *
   * @param unit Supported units are kg/mol, g/mol, gr/mol, lbm/lbmol
   * @return molar mass in specified unit
   */
  public double getMolarMass(String unit);

  /**
   * Get the total molar flow rate of individual components in a fluid.
   *
   * @return molar flow of individual components in unit mol/sec
   */
  public double[] getMolarRate();

  /**
   * method to return molar volume of the fluid note: without Peneloux volume correction.
   *
   * @return molar volume volume in unit m3/mol*1e5
   */
  public double getMolarVolume();

  /**
   * method to return molar volume of the fluid: eventual volume correction included.
   *
   * @param unit Supported units are m3/mol, litre/mol
   * @return molar volume volume in unit
   */
  public double getMolarVolume(String unit);

  /**
   * getMolecularWeights.
   *
   * @return an array of type double
   */
  public double[] getMolecularWeights();

  /**
   * getMoleFraction.
   *
   * @param phaseNumber a int
   * @return a double
   */
  public double getMoleFraction(int phaseNumber);

  /**
   * Get sum of mole fractions for all components. NB! init(0) must be called first.
   *
   * @return a double
   */
  public double getMoleFractionsSum();

  /**
   * getNormalBoilingPointTemperatures.
   *
   * @return an array of type double
   */
  public double[] getNormalBoilingPointTemperatures();

  /**
   * Get number of components added to System.
   *
   * @return the number of components in System.
   */
  public int getNumberOfComponents();

  /**
   * Getter for property <code>numberOfMoles</code>.
   *
   * @return a double
   * @deprecated Replaced by {@link getTotalNumberOfMoles}
   */
  @Deprecated
  public default double getNumberOfMoles() {
    return getTotalNumberOfMoles();
  }

  /**
   * getNumberOfOilFractionComponents.
   *
   * @return a int
   */
  public int getNumberOfOilFractionComponents();

  /**
   * Getter for property <code>numberOfPhases</code>.
   *
   * @return Number of phases used
   */
  public int getNumberOfPhases();

  /**
   * getOilFractionIDs.
   *
   * @return an array of int objects
   */
  public int[] getOilFractionIDs();

  /**
   * getOilFractionLiquidDensityAt25C.
   *
   * @return an array of type double
   */
  public double[] getOilFractionLiquidDensityAt25C();

  /**
   * getOilFractionMolecularMass.
   *
   * @return an array of type double
   */
  public double[] getOilFractionMolecularMass();

  /**
   * getOilFractionNormalBoilingPoints.
   *
   * @return an array of type double
   */
  public double[] getOilFractionNormalBoilingPoints();

  /**
   * Getter for property <code>PC</code>.
   *
   * @return Critical pressure in unit bara.
   */
  public double getPC();

  /**
   * Get phase number i from SystemInterface object.
   *
   * @param i Phase number
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getPhase(int i);

  /**
   * getPhase.
   *
   * @param pt a {@link neqsim.thermo.phase.PhaseType} object
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getPhase(PhaseType pt);

  /**
   * getPhase.
   *
   * @param phaseTypeName a {@link java.lang.String} object
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getPhase(String phaseTypeName);

  /**
   * Returns the fraction of a selected active phase on the requested basis.
   *
   * <p>
   * The mass fraction is the phase mole fraction multiplied by the phase molar mass and divided by the overall molar
   * mass, consistent with {@link #getWtFraction(int)}. It does not depend on density correlations or initialize
   * physical properties. The volume fraction uses the phase volumes. Check {@link #hasPhaseType(String)} before
   * requesting a fraction for a phase that may be absent.
   * </p>
   *
   * @param phaseTypeName active phase name, for example gas, oil, aqueous or wax
   * @param unit fraction basis: "mole", "volume" or "mass"
   * @return dimensionless phase fraction on the specified basis
   */
  public double getPhaseFraction(String phaseTypeName, String unit);

  /**
   * Indexed getter for property phaseIndex.
   *
   * @param i Phase number
   * @return PhaseIndex to index into phaseArray.
   */
  public int getPhaseIndex(int i);

  /**
   * Get property phaseIndex corresponding to a phase.
   *
   * @param phase Phase object to search for.
   * @return PhaseIndex to index into phaseArray.
   */
  public int getPhaseIndex(PhaseInterface phase);

  /**
   * Get property phaseIndex corresponding to a phase.
   *
   * @param phaseTypeName a {@link java.lang.String} object
   * @return PhaseIndex to index into phaseArray.
   */
  public int getPhaseIndex(String phaseTypeName);

  /**
   * Get phase number of phase of specific type.
   *
   * @param pt Phase type to look for.
   * @return Phase number
   */
  public int getPhaseNumberOfPhase(PhaseType pt);

  /**
   * Get phase number of phase of specific type.
   *
   * @param phaseTypeName Name of phase type to look for
   * @return Phase number
   */
  public default int getPhaseNumberOfPhase(String phaseTypeName) {
    return getPhaseNumberOfPhase(PhaseType.byDesc(phaseTypeName));
  }

  /**
   * return the phase of to specified type if the phase does not exist, the method will return null.
   *
   * @param phaseTypeName the phase type to be returned (gas, oil, aqueous, wax, hydrate are supported)
   * @return a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public PhaseInterface getPhaseOfType(String phaseTypeName);

  /**
   * getPhases.
   *
   * @return an array of {@link neqsim.thermo.phase.PhaseInterface} objects
   */
  public PhaseInterface[] getPhases();

  /**
   * Get the pressure of the system.
   *
   * @return pressure in unit bara
   */
  public double getPressure();

  /**
   * Get the pressure of a specific phase in the system.
   *
   * @param phaseNumber Number of the phase to get pressure for
   * @return pressure in unit bara
   */
  public double getPressure(int phaseNumber);

  /**
   * Get the pressure of the system in a specified unit.
   *
   * @param unit Supported units are bara, barg, Pa, MPa, psi, psia, psig
   * @return pressure in specified unit
   */
  public double getPressure(String unit);

  /**
   * Get physical properties of System.
   *
   * @return System properties
   */
  public SystemProperties getProperties();

  /**
   * Get a specific physical property of the system.
   *
   * @param prop a {@link java.lang.String} Property to get.
   * @return a double
   */
  public double getProperty(String prop);

  /**
   * Get a specific physical property of a specific phase of the system.
   *
   * @param prop a {@link java.lang.String} Property to get.
   * @param phaseNum a int Phase number to get property of
   * @return a double
   */
  public double getProperty(String prop, int phaseNum);

  /**
   * Get a specific physical property of a component in a specific phase in the system.
   *
   * @param prop a {@link java.lang.String} Property to get.
   * @param compName a {@link java.lang.String} Component name to get property of
   * @param phaseNum a int Phase number to get property of
   * @return a double
   */
  public double getProperty(String prop, String compName, int phaseNum);

  /**
   * getResultTable.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public String[][] getResultTable();

  /**
   * Legacy molar-phase-fraction weighted average of phase sound speeds.
   *
   * <p>
   * For a single SRK gas phase, the speed uses the untranslated EOS volume. Use {@code getMass("kg") / getVolume("m3")}
   * for the corresponding density. With volume correction enabled, {@code getDensity("kg/m3")} can include a Peneloux
   * translation that the acoustic derivative excludes.
   * </p>
   *
   * <p>
   * This is neither a homogeneous-equilibrium derivative nor a frozen-phase mixture acoustic model. For decompression
   * studies use {@link #calculateEquilibriumSoundSpeed()}.
   * </p>
   *
   * @return speed of sound in m/s
   */
  public double getSoundSpeed();

  /**
   * Legacy molar-phase-fraction weighted average of phase sound speeds in a specified unit.
   *
   * <p>
   * See {@link #getSoundSpeed()} for the averaging semantics and acoustic-model limitations.
   * </p>
   *
   * @param unit supported units are m/s, km/hr and ft/sec
   * @return legacy phase average in the requested unit
   */
  public double getSoundSpeed(String unit);

  /**
   * Calculate the homogeneous-equilibrium sound speed at fixed specific entropy and composition.
   *
   * <p>
   * Uses cloned fluids, EOS total density, checked entropy roots and step refinement. The result includes convergence,
   * closure and phase-boundary stencil diagnostics. The input is unchanged.
   * </p>
   *
   * @return equilibrium acoustic result in SI units; inspect isConverged before using the speed
   * @throws IllegalArgumentException for nonphysical input
   * @see neqsim.thermo.util.EquilibriumSoundSpeed
   */
  public default neqsim.thermo.util.EquilibriumSoundSpeed.Result calculateEquilibriumSoundSpeed() {
    return neqsim.thermo.util.EquilibriumSoundSpeed.calculate(this);
  }

  /**
   * Calculate an equilibrium acoustic derivative with a specified initial pressure step.
   *
   * @param relativePressureStep pressure increment divided by centre pressure, [1e-6, 0.05]
   * @return equilibrium acoustic result with convergence and stencil diagnostics
   * @throws IllegalArgumentException for invalid input or step
   * @see #calculateEquilibriumSoundSpeed()
   */
  public default neqsim.thermo.util.EquilibriumSoundSpeed.Result calculateEquilibriumSoundSpeed(
      double relativePressureStep) {
    return neqsim.thermo.util.EquilibriumSoundSpeed.calculate(this, relativePressureStep);
  }

  /**
   * Getter for property standard.
   *
   * @return a {@link neqsim.standards.StandardInterface} object
   */
  public neqsim.standards.StandardInterface getStandard();

  /**
   * Getter for property standard.
   *
   * @param standardName a {@link java.lang.String} object
   * @return a {@link neqsim.standards.StandardInterface} object
   */
  public neqsim.standards.StandardInterface getStandard(String standardName);

  /**
   * Get critical temperature.
   *
   * @return Critical temperature in unit Kelvin
   */
  public double getTC();

  /**
   * Get temperature.
   *
   * @return temperature in unit Kelvin
   */
  public double getTemperature();

  /**
   * method to return temperature from a specific phase.
   *
   * @param phaseNumber phase to get temperature of
   * @return temperature in unit Kelvin
   */
  public double getTemperature(int phaseNumber);
  // TODO: is it possible for the phases to have different temperatures?

  /**
   * method to return temperature in a specified unit.
   *
   * @param unit Supported units are K, C, R
   * @return temperature in specified unit
   */
  public double getTemperature(String unit);

  /**
   * method to return conductivity of a fluid.
   *
   * @return conductivity in unit W/mK
   */
  public double getThermalConductivity();

  /**
   * method to return thermal conductivity in a specified unit.
   *
   * @param unit Supported units are W/mK, W/cmK
   * @return conductivity in specified unit
   */
  public double getThermalConductivity(String unit);

  /**
   * Getter for property <code>totalNumberOfMoles</code>.
   *
   * @return Total molar flow rate of fluid in unit mol/sec
   */
  public double getTotalNumberOfMoles();

  /**
   * method to return viscosity of a fluid.
   *
   * @return viscosity in unit kg/msec
   */
  public double getViscosity();

  /**
   * method to return viscosity in a specified unit.
   *
   * @param unit Supported units are kg/msec, cP (centipoise), Pas (Pascal*second)
   * @return viscosity in specified unit
   */
  public double getViscosity(String unit);

  /**
   * method to return fluid volume.
   *
   * @return volume in unit m3*1e5
   */
  public double getVolume();

  /**
   * method to return fluid volume.
   *
   * @param unit Supported units are m3, litre, m3/kg, m3/mol
   * @return volume in specified unit
   */
  public double getVolume(String unit);

  /**
   * method to return the volume fraction of a phase note: without Peneloux volume correction.
   *
   * @param phaseNumber number of the phase to get volume fraction for
   * @return volume fraction
   */
  public double getVolumeFraction(int phaseNumber);

  /**
   * getOilAssayCharacterisation.
   *
   * @return a {@link neqsim.thermo.characterization.OilAssayCharacterisation} object
   */
  public OilAssayCharacterisation getOilAssayCharacterisation();

  /**
   * getWaxCharacterisation.
   *
   * @return a {@link neqsim.thermo.characterization.WaxCharacterise} object
   */
  public neqsim.thermo.characterization.WaxCharacterise getWaxCharacterisation();

  /**
   * getWaxModel.
   *
   * @return a {@link neqsim.thermo.characterization.WaxModelInterface} object
   */
  public WaxModelInterface getWaxModel();

  /**
   * getWtFraction.
   *
   * @param phaseNumber a int
   * @return a double
   */
  public double getWtFraction(int phaseNumber);

  /**
   * method to return compressibility factor of a fluid compressibility factor is defined in EoS from PV=ZnRT where V is
   * total volume of fluid.
   *
   * @return compressibility factor Z
   */
  public double getZ();

  /**
   * method to return Z volume corrected gas compressibility.
   *
   * @return double Z volume corrected
   */
  public double getZvolcorr();

  /**
   * Verify if system has a component.
   *
   * @param name Name of component to look for. NB! Converts name to normalized name.
   * @return True if component is found.
   */
  public default boolean hasComponent(String name) {
    return hasComponent(name, true);
  }

  /**
   * Verify if system has a component.
   *
   * @param name Name of component to look for.
   * @param normalized Set true to convert input name to normalized component name.
   * @return True if component is found.
   */
  public default boolean hasComponent(String name, boolean normalized) {
    return getPhase(0).hasComponent(name, normalized);
  }

  /** {@inheritDoc} */
  @Override
  public int hashCode();

  /**
   * Verify if system has a phase of a specific type.
   *
   * @param pt PhaseType to look for
   * @return True if system contains a phase of requested type
   */
  public boolean hasPhaseType(PhaseType pt);

  /**
   * Verify if system has a phase of a specific type.
   *
   * @param phaseTypeName PhaseType to look for
   * @return True if system contains a phase of requested type
   */
  public default boolean hasPhaseType(String phaseTypeName) {
    return hasPhaseType(PhaseType.byDesc(phaseTypeName));
  }

  /**
   * Getter for property hasPlusFraction.
   *
   * @return a boolean
   */
  public boolean hasPlusFraction();

  /**
   * Check if the system contains ionic components (e.g., Na+, Cl-, Ca+2).
   *
   * <p>
   * This method scans all components in the system and returns true if any component has a non-zero ionic charge or is
   * marked as an ion. This is useful for determining whether special ion handling is required during flash
   * calculations, regardless of whether chemical reactions are enabled.
   * </p>
   *
   * @return true if the system contains at least one ionic component, false otherwise
   */
  public default boolean hasIons() {
    for (int i = 0; i < getPhase(0).getNumberOfComponents(); i++) {
      if (getPhase(0).getComponent(i).getIonicCharge() != 0 || getPhase(0).getComponent(i).isIsIon()) {
        return true;
      }
    }
    return false;
  }

  /**
   * Checks for ionic material in the overall feed, including positive trace amounts. Unlike {@link #hasIons()}, this
   * ignores registered ions with exactly zero moles. Chemical reactions can populate initially absent species, so
   * reactive calculations that need the species list should continue to use {@link #hasIons()}.
   *
   * @return true if any ionic component has positive overall moles
   */
  public default boolean hasIonicInventory() {
    PhaseInterface phase = getPhase(0);
    for (int i = 0; i < phase.getNumberOfComponents(); i++) {
      ComponentInterface component = phase.getComponent(i);
      if ((component.getIonicCharge() != 0 || component.isIsIon()) && component.getNumberOfmoles() > 0.0) {
        return true;
      }
    }
    return false;
  }

  /**
   * hasSolidPhase.
   *
   * @return True if system contains a solid phase
   */
  public default boolean hasSolidPhase() {
    return hasPhaseType(PhaseType.SOLID); // || hasPhaseType(PhaseType.SOLIDCOMPLEX);
  }

  /**
   * Check if the system contains a hydrate phase.
   *
   * @return True if system contains a hydrate phase
   */
  public default boolean hasHydratePhase() {
    return hasPhaseType(PhaseType.HYDRATE);
  }

  /**
   * Get the mole fraction of the hydrate phase.
   *
   * <p>
   * Returns the beta value (phase fraction) for the hydrate phase if it exists, otherwise returns 0.0.
   * </p>
   *
   * @return the hydrate phase mole fraction, or 0.0 if no hydrate phase exists
   */
  public default double getHydrateFraction() {
    if (!hasHydratePhase()) {
      return 0.0;
    }
    for (int i = 0; i < getNumberOfPhases(); i++) {
      if (getPhase(i).getType() == PhaseType.HYDRATE) {
        return getBeta(i);
      }
    }
    return 0.0;
  }

  /**
   * Get the hydrate phase if it exists.
   *
   * @return the hydrate phase, or null if no hydrate phase exists
   */
  public default PhaseInterface getHydratePhase() {
    if (hasHydratePhase()) {
      return getPhase(PhaseType.HYDRATE);
    }
    return null;
  }

  /**
   * Convenience method to get the pH of the aqueous phase.
   *
   * <p>
   * Returns the pH calculated from H3O+ activity in the aqueous phase if one exists. Returns {@link Double#NaN} if no
   * aqueous phase is present. Delegates to {@link PhaseInterface#getpH()}.
   * </p>
   *
   * @return pH of the aqueous phase, or NaN if no aqueous phase exists
   */
  public default double getpH() {
    if (hasPhaseType("aqueous")) {
      PhaseInterface aq = getPhaseOfType("aqueous");
      if (aq != null) {
        return aq.getpH();
      }
    }
    return Double.NaN;
  }

  /**
   * Convenience method to get the alkalinity-buffered pH of the aqueous phase.
   *
   * <p>
   * Returns the screening in-situ pH of the aqueous phase for a supplied net alkalinity, for carbonate/sulfide
   * (buffered brine) water such as produced water with bicarbonate hardness or scrubber water dosed with an alkaline
   * H2S scavenger. Returns {@link Double#NaN} if no aqueous phase is present. Delegates to
   * {@link PhaseInterface#getpHwithAlkalinity(double)}.
   * </p>
   *
   * @param alkalinityEqPerLitre net alkalinity of the aqueous phase [equivalents per litre]; positive for a net base
   * (raises pH), negative for a net strong acid (lowers pH), zero for the unbuffered acid-gas case
   * @return alkalinity-buffered pH of the aqueous phase, or NaN if no aqueous phase exists
   */
  public default double getpHwithAlkalinity(double alkalinityEqPerLitre) {
    if (hasPhaseType("aqueous")) {
      PhaseInterface aq = getPhaseOfType("aqueous");
      if (aq != null) {
        return aq.getpHwithAlkalinity(alkalinityEqPerLitre);
      }
    }
    return Double.NaN;
  }

  /**
   * method to calculate thermodynamic properties of the fluid. The temperature, pressure, number of phases and
   * composition of the phases will be used as basis for calculation.
   *
   * @param initType - The number can be 0, 1, 2 or 3. 0: Set feed composition for all phases. 1: Calculation of
   * density, fugacities and Z-factor 2: 1 + calculation of enthalpy, entropy, Cp, Cv, and most other thermodynamic
   * properties 3: 1+2 + Calculation of composition derivatives of fugacity coefficients.
   */
  public void init(int initType);

  /**
   * Initializes the fluid to the requested thermodynamic level using the model's existing initialization behavior. This
   * does not initialize physical-property models.
   *
   * @param level thermodynamic level or legacy whole-fluid numerical derivative mode
   * @throws NullPointerException if the level is null
   */
  public default void init(ThermodynamicInitLevel level) {
    init(level.legacyCode());
  }

  /**
   * method to calculate thermodynamic properties of the selected phase. The temperature, pressure, number of phases and
   * composition of the phase will be used as basis for calculation.
   *
   * @param initType - The number can be 0, 1, 2 or 3. 0: Set feed composition. 1: Calculation of density, fugacities
   * and Z-factor 2: 1 + calculation of enthalpy, entropy, Cp, Cv, and most other thermodynamic properties 3: 1+2 +
   * Calculation of composition derivatives of fugacity coefficients.
   * @param phaseNum a int
   */
  public void init(int initType, int phaseNum);

  /**
   * Initializes the selected phase using the model's existing phase-specific initialization behavior.
   *
   * @param level thermodynamic level, excluding the whole-fluid numerical derivative mode
   * @param phaseNum phase index as used by {@link #init(int, int)}
   * @throws IllegalArgumentException if the whole-fluid numerical derivative mode is requested
   * @throws NullPointerException if the level is null
   */
  public default void init(ThermodynamicInitLevel level, int phaseNum) {
    if (level == ThermodynamicInitLevel.NUMERICAL_TP_DERIVATIVES) {
      throw new IllegalArgumentException("NUMERICAL_TP_DERIVATIVES requires whole-fluid initialization");
    }
    init(level.legacyCode(), phaseNum);
  }

  /**
   * init_x_y.
   */
  public void init_x_y();

  /**
   * Calculate system beta values using Phase.getNumberOfMolesInPhase and getTotalNumberOfMoles.
   */
  public void initBeta();

  /**
   * initNumeric.
   */
  public void initNumeric();

  /**
   * Initialize / calculate all physical properties for all phases and interfaces.
   */
  public void initPhysicalProperties();

  /**
   * Initialize / calculate a specified physical properties for all phases and interfaces.
   *
   * @param ppt PhysicalPropertyType enum object.
   */
  public void initPhysicalProperties(PhysicalPropertyType ppt);

  /**
   * Initialize / calculate a specified physical properties for all phases and interfaces.
   *
   * @param name Name of physical property.
   */
  public default void initPhysicalProperties(String name) {
    initPhysicalProperties(PhysicalPropertyType.byName(name));
  }

  /**
   * Calculates thermodynamic and physical properties of a fluid using initThermoProperties() and
   * initPhysicalProperties().
   */
  public default void initProperties() {
    initThermoProperties();
    initPhysicalProperties();
  }

  /**
   * initRefPhases.
   */
  public void initRefPhases();

  /**
   * Calculates thermodynamic properties of a fluid using the init(2) method.
   */
  public default void initThermoProperties() {
    init(2);
  }

  /**
   * initTotalNumberOfMoles.
   *
   * @param change a double
   */
  public void initTotalNumberOfMoles(double change);

  /**
   * invertPhaseTypes.
   */
  public void invertPhaseTypes();

  /**
   * isChemicalSystem.
   *
   * @return a boolean
   */
  public boolean isChemicalSystem();

  /**
   * isChemicalSystem.
   *
   * @param temp a boolean
   */
  public void isChemicalSystem(boolean temp);

  /**
   * isForcePhaseTypes.
   *
   * @return a boolean
   */
  public boolean isForcePhaseTypes();

  /**
   * Get the phase type that the whole fluid is held in after {@link #setForceSinglePhase(PhaseType)}.
   *
   * @return type of the only phase, or null when the fluid can split into several phases
   */
  public default PhaseType getForcedSinglePhaseType() {
    return null;
  }

  /**
   * isImplementedCompositionDeriativesofFugacity.
   *
   * @return a boolean
   */
  public boolean isImplementedCompositionDeriativesofFugacity();

  /**
   * isImplementedCompositionDeriativesofFugacity.
   *
   * @param isImpl a boolean
   */
  public void isImplementedCompositionDeriativesofFugacity(boolean isImpl);

  /**
   * isImplementedPressureDeriativesofFugacity.
   *
   * @return a boolean
   */
  public boolean isImplementedPressureDeriativesofFugacity();

  /**
   * isImplementedTemperatureDeriativesofFugacity.
   *
   * @return a boolean
   */
  public boolean isImplementedTemperatureDeriativesofFugacity();

  /**
   * isMultiphaseWaxCheck.
   *
   * @return a boolean
   */
  public boolean isMultiphaseWaxCheck();

  /**
   * Getter for property numericDerivatives.
   *
   * @return a boolean
   */
  public boolean isNumericDerivatives();

  /**
   * Returns true if phase exists and is not null.
   *
   * @param i Phase number
   * @return True if phase exists, false if not.
   */
  public boolean isPhase(int i);

  /**
   * normalizeBeta.
   */
  public void normalizeBeta();

  /**
   * Order phases 0-3, as many as there are, by density such that getPhase(0) is lightest.
   *
   * <p>
   * Typically GAS, LIQUID for two-phase or GAS, OIL, AQUEOUS for multiphase .
   * </p>
   */
  public void orderByDensity();

  /**
   * Creates an independent system containing the component inventory of the selected physical phase.
   *
   * <p>
   * The result retains the source model, mixing rule, multiphase and solid-check settings. Every configured phase
   * storage slot is initialized with the extracted inventory, including inactive slots that may be reused by a later
   * flash. Extracting gas after a solid flash therefore excludes the removed solids without disabling subsequent
   * solid-equilibrium calculations. The source system is unchanged.
   * </p>
   *
   * @param phaseNumber logical phase index in the source system
   * @return a single-phase system initialized with the selected phase type and inventory
   */
  public SystemInterface phaseToSystem(int phaseNumber);

  /**
   * phaseToSystem.
   *
   * @param phaseNumber1 a int
   * @param phaseNumber2 a int
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface phaseToSystem(int phaseNumber1, int phaseNumber2);

  /**
   * Change this fluid into a single-phase fluid with the content of one phase.
   *
   * <p>
   * This method changes the fluid it is called on and returns that same object. All other phases are lost. To take out
   * more than one phase of a flashed fluid, use {@link #phaseToSystem(int)}, which returns an independent fluid and
   * leaves the source unchanged, or make a clone for each phase first.
   * </p>
   *
   * @param newPhase phase to keep
   * @return this fluid, now with only the selected phase
   */
  public SystemInterface phaseToSystem(PhaseInterface newPhase);

  /**
   * Extracts a named phase using the inventory and configuration semantics of {@link #phaseToSystem(int)}.
   *
   * @param phaseName phase name, for example "gas", "oil" or "aqueous"
   * @return an independent extracted system; falls back to phase zero if the name is not found
   */
  public SystemInterface phaseToSystem(String phaseName);

  /**
   * Prints the fluid in a visually appealing way.
   */
  public default void prettyPrint() {
    neqsim.thermo.util.readwrite.TablePrinter.printTable(createTable(getFluidName()));
  }

  /**
   * readFluid.
   *
   * @param fluidName a {@link java.lang.String} object
   */
  public void readFluid(String fluidName);

  /**
   * readObject.
   *
   * @param ID a int
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface readObject(int ID);

  /**
   * readObjectFromFile.
   *
   * @param filePath a {@link java.lang.String} object
   * @param fluidName a {@link java.lang.String} object
   * @return a {@link neqsim.thermo.system.SystemInterface} object
   */
  public SystemInterface readObjectFromFile(String filePath, String fluidName);

  /**
   * reInitPhaseType.
   */
  public void reInitPhaseType();

  /**
   * removeComponent.
   *
   * @param name Name of the component to remove. See NeqSim database for component in the database.
   */
  public void removeComponent(String name);

  /**
   * removePhase.
   *
   * @param specPhase a int
   */
  public void removePhase(int specPhase);

  /**
   * removePhaseKeepTotalComposition.
   *
   * @param specPhase a int
   */
  public void removePhaseKeepTotalComposition(int specPhase);

  /**
   * renameComponent.
   *
   * @param oldName a {@link java.lang.String} object
   * @param newName a {@link java.lang.String} object
   */
  public void renameComponent(String oldName, String newName);

  /**
   * replacePhase.
   *
   * @param repPhase a int
   * @param newPhase a {@link neqsim.thermo.phase.PhaseInterface} object
   */
  public void replacePhase(int repPhase, PhaseInterface newPhase);

  /**
   * Set mole fractions of all components to 0.
   */
  public void reset();

  /**
   * reset_x_y.
   */
  public void reset_x_y();

  /**
   * resetCharacterisation.
   */
  public void resetCharacterisation();

  /**
   * resetDatabase.
   */
  public void resetDatabase();

  /**
   * resetPhysicalProperties.
   */
  public void resetPhysicalProperties();

  /**
   * Save System object to file.
   *
   * @param name File path to save to.
   */
  public void save(String name);

  /**
   * saveFluid.
   *
   * @param id a int
   */
  public void saveFluid(int id);

  /**
   * saveFluid.
   *
   * @param id a int
   * @param text a {@link java.lang.String} object
   */
  public void saveFluid(int id, String text);

  /**
   * saveObject.
   *
   * @param ID a int
   * @param text a {@link java.lang.String} object
   */
  public void saveObject(int ID, String text);

  /**
   * saveObjectToFile.
   *
   * @param filePath a {@link java.lang.String} object
   * @param fluidName a {@link java.lang.String} object
   */
  public void saveObjectToFile(String filePath, String fluidName);

  /**
   * saveToDataBase.
   */
  public void saveToDataBase();

  /**
   * setAllComponentsInPhase.
   *
   * @param phaseNum a int
   */
  public void setAllComponentsInPhase(int phaseNum);

  /**
   * Set phase type of all phases.
   *
   * @param pt PhaseType to set phases as.
   */
  public void setAllPhaseType(PhaseType pt);

  /**
   * setAttractiveTerm.
   *
   * @param i a int
   */
  public void setAttractiveTerm(int i);

  /**
   * Setter for property <code>beta</code>.
   *
   * <p>
   * NB! Sets beta = b for first (heaviest) phase and 1-b for second (lightest) phase, not for multiphase systems.
   * </p>
   *
   * @param b Beta value to set.
   */
  public void setBeta(double b);

  /**
   * Setter for property <code>beta</code> for a given phase.
   *
   * @param phaseNum Phase number to set beta for.
   * @param b Beta value to set.
   */
  public void setBeta(int phaseNum, double b);

  /**
   * setBmixType.
   *
   * @param bmixType a int
   */
  public void setBmixType(int bmixType);

  /**
   * setComponentNames.
   *
   * @param componentNames an array of {@link java.lang.String} objects
   */
  public void setComponentNames(String[] componentNames);

  /**
   * setComponentNameTag.
   *
   * @param nameTag a {@link java.lang.String} object
   */
  public void setComponentNameTag(String nameTag);

  /**
   * setComponentNameTagOnNormalComponents.
   *
   * @param nameTag a {@link java.lang.String} object
   */
  public void setComponentNameTagOnNormalComponents(String nameTag);

  /**
   * Set the flow rate (moles) of all components to zero.
   */
  public void setEmptyFluid();

  /**
   * Setter for property info. .
   *
   * @param info a {@link java.lang.String} object
   */
  public void setFluidInfo(String info);

  /**
   * setFluidName.
   *
   * @param fluidName a {@link java.lang.String} object
   */
  public void setFluidName(String fluidName);

  /**
   * setForcePhaseTypes. The value false also releases a fluid that is held by {@link #setForceSinglePhase(PhaseType)}.
   *
   * @param forcePhaseTypes a boolean
   */
  public void setForcePhaseTypes(boolean forcePhaseTypes);

  /**
   * setHeavyTBPfractionAsPlusFraction.
   *
   * @return a boolean
   */
  public boolean setHeavyTBPfractionAsPlusFraction();

  /**
   * setHydrateCheck.
   *
   * @param hydrateCheck a boolean
   */
  public void setHydrateCheck(boolean hydrateCheck);

  /**
   * setImplementedCompositionDeriativesofFugacity.
   *
   * @param implementedCompositionDeriativesofFugacity a boolean
   */
  public void setImplementedCompositionDeriativesofFugacity(boolean implementedCompositionDeriativesofFugacity);

  /**
   * setImplementedPressureDeriativesofFugacity.
   *
   * @param implementedPressureDeriativesofFugacity a boolean
   */
  public void setImplementedPressureDeriativesofFugacity(boolean implementedPressureDeriativesofFugacity);

  /**
   * setImplementedTemperatureDeriativesofFugacity.
   *
   * @param implementedTemperatureDeriativesofFugacity a boolean
   */
  public void setImplementedTemperatureDeriativesofFugacity(boolean implementedTemperatureDeriativesofFugacity);

  /**
   * Setter for property <code>maxNumberOfPhases</code>.
   *
   * @param maxNumberOfPhases The maximum allowed number of phases to use.
   */
  public void setMaxNumberOfPhases(int maxNumberOfPhases);

  /**
   * method to set mixing rule used for the fluid.
   *
   * For SRK-CPA and electrolyte-CPA EOS models, use CPA rule 10 (CLASSIC_TX_CPA) unless a study has qualified CPA rule
   * 7 or 9. Other cubic rules are accepted with a compatibility warning; parameters are not substituted.
   *
   * @param emrt MixingRuleTypeInterface enum
   */
  public void setMixingRule(MixingRuleTypeInterface emrt);

  /**
   * method to set mixing rule used for the fluid.
   *
   * @param type The type of mixing rule to be used for the fluid. 1 - classic mixing rule with all kij set to zero 2
   * -classic mixing rule with kij from NeqSim database 3- classic mixing rule with temperature dependent kij 4- Huron
   * Vidal mixing rule with parameters from NeqSim database 7 -classic mixing rule with kij of CPA from NeqSim Database
   * 9 -classicmixing rule with temperature dependent kij of CPA from NeqSim database 10-classic mixing rule with
   * temperature and composition dependent kij of CPA from NeqSim database
   */
  public default void setMixingRule(int type) {
    setMixingRule(EosMixingRuleType.byValue(type));
  }

  /**
   * method to set the mixing rule for the fluid.
   *
   * @param typename a {@link java.lang.String} object
   */
  public default void setMixingRule(String typename) {
    setMixingRule(EosMixingRuleType.byName(typename.replace("-", "_")));
  }

  /**
   * setMixingRule.
   *
   * @param typename a {@link java.lang.String} object
   * @param GEmodel a {@link java.lang.String} object
   */
  public void setMixingRule(String typename, String GEmodel);

  /**
   * Creates a system using the requested model and copies this fluid's components and amounts.
   *
   * @param model a {@link java.lang.String} object
   * @return the completely converted system
   * @throws IllegalArgumentException if the model is unsupported or any conversion step fails; the cause is preserved
   */
  public SystemInterface setModel(String model);

  /**
   * This method is used to set the total molar composition of a fluid. The total flow rate will be kept constant. The
   * input mole fractions will be normalized.
   *
   * @param moles an array of type double
   */
  public void setMolarComposition(double[] moles);

  /**
   * This method is used to set the total molar composition of a characterized fluid. The total flow rate will be kept
   * constant. The input mole fractions will be normalized.
   *
   * @param molefractions is a double array taking the molar fraction of the components in the fluid. THe last fraction
   * in the array is the total molefraction of the characterized components.
   */
  public void setMolarCompositionOfPlusFluid(double[] molefractions);

  /**
   * This method is used to set the total molar composition of a plus fluid. The total flow rate will be kept constant.
   * The input mole fractions will be normalized.
   *
   * @param molefractions is a double array taking the molar fraction of the components in the fluid. THe last
   * molfraction is the mole fraction of the plus component
   */
  public void setMolarCompositionPlus(double[] molefractions);

  /**
   * setMolarFlowRates.
   *
   * @param moles an array of type double
   */
  public void setMolarFlowRates(double[] moles);

  /**
   * setComponentFlowRates.
   *
   * @param componentFlowRates an array of type double
   * @param unit a {@link java.lang.String} object. Allowed units are: "mol/sec", "mole/sec", "kmol/sec", "kmole/sec",
   * "kmol/hr", "kmole/hr", "mol/hr", "mole/hr", "mol/min", "mole/min", "kg/hr", "kg/sec", "kmol/day", "kmole/day"
   * (case-insensitive)
   */
  public void setComponentFlowRates(double[] componentFlowRates, String unit);

  /**
   * method to specify if calculations should check for more than two fluid phases.
   *
   * <p>
   * Additional trial phases defer transport-property initialization until their properties are requested. Run the
   * equilibrium calculation before initializing physical properties of the active phases.
   * </p>
   *
   * @param doMultiPhaseCheck Specify if the calculations should check for more than two fluid phases. Default is two
   * fluid phases (gas and liquid). If set to true the program will check for gas and multiple liquid phases (eg.
   * gas-oil-aqueous).
   */
  public void setMultiPhaseCheck(boolean doMultiPhaseCheck);

  /**
   * Enable or disable enhanced stability analysis for flash calculations. When enabled, uses Wilson K-value initial
   * guesses and tests both vapor-like and liquid-like trial phases. This is more robust for detecting liquid-liquid
   * equilibria in complex mixtures (e.g., sour gas, CO2 systems) but adds computational overhead. Default is false
   * (disabled).
   *
   * @param enhancedMultiPhaseCheck true to enable enhanced multi-phase detection
   */
  public void setEnhancedMultiPhaseCheck(boolean enhancedMultiPhaseCheck);

  /**
   * setMultiphaseWaxCheck.
   *
   * @param multiphaseWaxCheck a boolean
   */
  public void setMultiphaseWaxCheck(boolean multiphaseWaxCheck);

  /**
   * Sets the wax thermodynamic model to use. Select the model before {@link #addSolidComplexPhase(String)}. Changing a
   * populated wax phase to another model throws {@link IllegalStateException}; selecting its current model is allowed.
   * Unknown model names throw {@link IllegalArgumentException}.
   *
   * <p>
   * Available models:
   * </p>
   * <ul>
   * <li>"Pedersen" (default) - Clausius-Clapeyron with heat capacity correction</li>
   * <li>"Won" - Won activity coefficient model (1986, 1989)</li>
   * <li>"Wilson" - Wilson local-composition model</li>
   * <li>"Coutinho" - Predictive UNIQUAC solid-solution model (1998)</li>
   * </ul>
   *
   * @param modelName the wax model name
   */
  public default void setWaxModelType(String modelName) {
    // Default no-op for backward compatibility
  }

  /**
   * Prepares the fluid for wax-equilibrium calculations using the selected solid-solution model.
   *
   * <p>
   * If an unresolved plus fraction is present it is characterized first. The method then creates wax-forming
   * pseudo-components, refreshes component database data, installs the wax phase, enables wax and multiphase checks,
   * and initializes the system. The EOS and mixing rule are intentionally left unchanged.
   * </p>
   *
   * @param modelName wax model name, for example {@code "Pedersen"}, {@code "Won"}, {@code "Wilson"}, or
   * {@code "Coutinho"}
   */
  public default void enableWaxModel(String modelName) {
    throw new UnsupportedOperationException("Wax model setup is not supported by this system implementation");
  }

  /**
   * Setter for property <code>numberOfPhases</code>.
   *
   * @param number Number of phases to use.
   */
  public void setNumberOfPhases(int number);

  /**
   * Setter for property numericDerivatives.
   *
   * @param numericDerivatives a boolean
   */
  public void setNumericDerivatives(boolean numericDerivatives);

  /**
   * Getter for property <code>PC</code>.
   *
   * @param PC Critical pressure to set in unit bara.
   */
  public void setPC(double PC);

  /**
   * Set critical properties and acentric factor for a component in all phases.
   *
   * @param componentIndex index of component to update
   * @param tc critical temperature in K
   * @param pc critical pressure in bara
   * @param acentricFactor component acentric factor
   */
  public void setComponentCriticalParameters(int componentIndex, double tc, double pc, double acentricFactor);

  /**
   * Set critical properties and acentric factor for a component in all phases.
   *
   * @param componentName name of component to update
   * @param tc critical temperature in K
   * @param pc critical pressure in bara
   * @param acentricFactor component acentric factor
   */
  public void setComponentCriticalParameters(String componentName, double tc, double pc, double acentricFactor);

  /**
   * Set Peneloux volume correction for a component in all phases.
   *
   * @param componentIndex index of component to update
   * @param volumeCorrection Peneloux volume correction
   */
  public void setComponentVolumeCorrection(int componentIndex, double volumeCorrection);

  /**
   * Set Peneloux volume correction for a component in all phases.
   *
   * @param componentName name of component to update
   * @param volumeCorrection Peneloux volume correction
   */
  public void setComponentVolumeCorrection(String componentName, double volumeCorrection);

  /**
   * Set binary interaction parameter for all phase mixing rules.
   *
   * @param component1 index of first component
   * @param component2 index of second component
   * @param value kij value
   */
  public void setBinaryInteractionParameter(int component1, int component2, double value);

  /**
   * Set binary interaction parameter for all phase mixing rules.
   *
   * @param component1 name of first component
   * @param component2 name of second component
   * @param value kij value
   */
  public void setBinaryInteractionParameter(String component1, String component2, double value);

  /**
   * Set <code>phaseArray[phaseIndex] = phase</code>. NB! Transfers the pressure and temperature from the currently
   * existing phase object at index numb
   *
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @param index Phase index to insert object at
   */
  public void setPhase(PhaseInterface phase, int index);

  /**
   * Indexed setter for property <code>phaseIndex</code>. <code>this.phaseIndex[index] = phaseIndex;</code>
   *
   * @param index a int
   * @param phaseIndex a int
   */
  public void setPhaseIndex(int index, int phaseIndex);

  /**
   * Change the phase type of a given phase.
   *
   * @param phaseToChange the phase number of the phase to set phase type
   * @param pt PhaseType to set
   */
  public void setPhaseType(int phaseToChange, PhaseType pt);

  /**
   * Change the phase type of a given phase.
   *
   * @param phaseToChange the phase number of the phase to set phase type
   * @param phaseName String to set
   */
  public void setPhaseType(int phaseToChange, String phaseName);

  /**
   * Set the physical property model type for each phase of the System.
   *
   * @param ppm PhysicalPropertyModel enum object
   */
  public default void setPhysicalPropertyModel(PhysicalPropertyModel ppm) {
    for (int i = 0; i < getNumberOfPhases(); i++) {
      getPhase(i).setPhysicalPropertyModel(ppm);
    }
  }

  /**
   * Set the physical property model type for each phase of the System.
   *
   * @param type 0 Default, 1 Water, 2 Glycol, 3 Amine, 4 CO2Water, 6 Basic
   */
  public default void setPhysicalPropertyModel(int type) {
    setPhysicalPropertyModel(PhysicalPropertyModel.byValue(type));
  }

  /**
   * Set the liquid density model for all liquid phases. Must be called after {@code initPhysicalProperties()} or
   * {@code initProperties()}.
   *
   * <p>
   * Supported models:
   * </p>
   * <ul>
   * <li>"COSTALD" or "Costald" - Hankinson-Thomson COSTALD method</li>
   * <li>"COSTALD-polar" or "NASTALD" - COSTALD with NBS polar correction (Thomson et al. 1982)</li>
   * <li>"Rackett" - Spencer-Danner modified Rackett equation</li>
   * <li>"Peneloux" - Peneloux volume shift (default EOS correction)</li>
   * </ul>
   *
   * @param model density model name, e.g. "COSTALD", "Rackett", or "Peneloux"
   */
  public default void setLiquidDensityModel(String model) {
    String modelName;
    if ("COSTALD".equalsIgnoreCase(model) || "Costald".equalsIgnoreCase(model)) {
      modelName = "Costald";
    } else if ("COSTALD-polar".equalsIgnoreCase(model) || "NASTALD".equalsIgnoreCase(model)
        || "Costald polar".equalsIgnoreCase(model)) {
      modelName = "Costald polar";
    } else if ("Rackett".equalsIgnoreCase(model)) {
      modelName = "Rackett";
    } else if ("Peneloux".equalsIgnoreCase(model)) {
      modelName = "Peneloux volume shift";
    } else {
      modelName = model;
    }

    for (int i = 0; i < getNumberOfPhases(); i++) {
      neqsim.thermo.phase.PhaseType pt = getPhase(i).getType();
      if (pt == neqsim.thermo.phase.PhaseType.LIQUID || pt == neqsim.thermo.phase.PhaseType.OIL
          || pt == neqsim.thermo.phase.PhaseType.AQUEOUS) {
        if (getPhase(i).getPhysicalProperties() != null) {
          getPhase(i).getPhysicalProperties().setDensityModel(modelName);
        }
      }
    }
  }

  /**
   * Sets the liquid density model for a specific phase type only.
   *
   * <p>
   * This allows using different density models for different liquid phases. For example, COSTALD for the oil phase and
   * the default Peneloux for the aqueous phase.
   * </p>
   *
   * <p>
   * Supported model names:
   * </p>
   * <ul>
   * <li>"COSTALD" - Hankinson-Thomson COSTALD method</li>
   * <li>"COSTALD-polar" or "NASTALD" - COSTALD with NBS polar correction</li>
   * <li>"Rackett" - Spencer-Danner modified Rackett equation</li>
   * <li>"Peneloux" - Peneloux volume shift (default EOS correction)</li>
   * </ul>
   *
   * @param model density model name
   * @param phaseTypeName phase type to apply to: "oil", "aqueous", or "liquid"
   */
  public default void setLiquidDensityModel(String model, String phaseTypeName) {
    String modelName;
    if ("COSTALD".equalsIgnoreCase(model) || "Costald".equalsIgnoreCase(model)) {
      modelName = "Costald";
    } else if ("COSTALD-polar".equalsIgnoreCase(model) || "NASTALD".equalsIgnoreCase(model)
        || "Costald polar".equalsIgnoreCase(model)) {
      modelName = "Costald polar";
    } else if ("Rackett".equalsIgnoreCase(model)) {
      modelName = "Rackett";
    } else if ("Peneloux".equalsIgnoreCase(model)) {
      modelName = "Peneloux volume shift";
    } else {
      modelName = model;
    }

    neqsim.thermo.phase.PhaseType targetType;
    if ("oil".equalsIgnoreCase(phaseTypeName)) {
      targetType = neqsim.thermo.phase.PhaseType.OIL;
    } else if ("aqueous".equalsIgnoreCase(phaseTypeName)) {
      targetType = neqsim.thermo.phase.PhaseType.AQUEOUS;
    } else {
      targetType = neqsim.thermo.phase.PhaseType.LIQUID;
    }

    for (int i = 0; i < getNumberOfPhases(); i++) {
      if (getPhase(i).getType() == targetType) {
        if (getPhase(i).getPhysicalProperties() != null) {
          getPhase(i).getPhysicalProperties().setDensityModel(modelName);
        }
      }
    }
  }

  /**
   * method to set the pressure of a fluid (same pressure for all phases).
   *
   * @param pres pressure in unit bara (absolute pressure in bar)
   */
  public void setPressure(double pres);

  /**
   * method to set the pressure of a fluid (same pressure for all phases).
   *
   * @param newPressure in specified unit
   * @param unit unit can be bar, bara, barg or atm
   */
  public void setPressure(double newPressure, String unit);

  /**
   * Enable or disable solid checking for all components in every allocated phase, including cached phases.
   *
   * <p>
   * Disabling is safe and idempotent even when no solid phase has been allocated. It preserves the phase count,
   * composition and component inventories without reallocating phases or recalculating equilibrium.
   * </p>
   *
   * <p>
   * Enabling allocates solid storage but does not change {@link #doMultiPhaseCheck()}. Enable fluid multiphase checking
   * separately when additional liquid phases are required.
   * </p>
   *
   * @param test true to enable solid checking, false to disable it
   */
  public void setSolidPhaseCheck(boolean test);

  /**
   * Enable solid checking for a selected component without changing {@link #doMultiPhaseCheck()}.
   *
   * @param solidComponent name of the component to check for solid precipitation
   */
  public void setSolidPhaseCheck(String solidComponent);

  /**
   * Setter for property standard.
   *
   * @param standardName a {@link java.lang.String} object
   */
  public void setStandard(String standardName);

  /**
   * Getter for property <code>TC</code>.
   *
   * @param TC Critical temperature to set
   */
  public void setTC(double TC);

  /**
   * Set the temperature of a fluid (same temperature for all phases).
   *
   * @param temp Temperature in unit Kelvin
   */
  public void setTemperature(double temp);

  /**
   * Set the temperature of a single phase in the fluid.
   *
   * @param temp Temperature in unit Kelvin
   * @param phaseNumber a int
   */
  public void setTemperature(double temp, int phaseNumber);

  /**
   * method to set the temperature of a fluid (same temperature for all phases).
   *
   * @param temp Temperature in specified unit
   * @param unit unit can be C or K (Celsius or Kelvin)
   */
  public void setTemperature(double temp, String unit);

  /**
   * setTotalFlowRate.
   *
   * <p>
   * Setting an initialized fluid to zero throughput preserves its intensive phase state, including phase fractions and
   * compositions, while clearing all material amounts. Repeated zero requests do not perform a flash. Restoring
   * positive flow uses the stored overall composition; flash again after changing flow or thermodynamic conditions.
   * </p>
   *
   * @param flowRate a double
   * @param flowunit a {@link java.lang.String} object. flow units are: kg/sec, kg/min, kg/hr, kg/day, m3/sec, m3/min,
   * m3/hr, mole/sec, mol/sec, mole/min, mol/min, mole/hr, mol/hr, kmole/sec, kmol/sec, kmole/min, kmol/min, kmole/hr,
   * kmol/hr, kmole/day, kmol/day, Sm3/sec, Sm3/hr, Sm3/day, MSm3/day, MSm3/hr, idSm3/sec, idSm3/hr, idSm3/day
   */
  public void setTotalFlowRate(double flowRate, String flowunit);

  /**
   * Setter for property <code>totalNumberOfMoles</code>. The per-component mole numbers are rescaled by the same factor
   * so the composition is preserved and the sum of the component moles stays equal to the total.
   *
   * @param totalNumberOfMoles Total molar flow rate of fluid in unit mol/sec
   */
  public void setTotalNumberOfMoles(double totalNumberOfMoles);

  /**
   * Set the scalar total-moles bookkeeping field directly, WITHOUT rescaling any per-component mole numbers (unlike
   * {@link #setTotalNumberOfMoles(double)}). Intended for callers that mutate individual component/phase mole numbers
   * themselves (e.g. via {@link neqsim.thermo.component.ComponentInterface#addMoles(double)} or
   * {@link neqsim.thermo.component.ComponentInterface#addMolesChemReac(double)}) and then need to resynchronise this
   * scalar with the true sum of the (already correct) component mole numbers, without the composition being forced back
   * toward a stale, pre-mutation ratio.
   *
   * @param totalNumberOfMoles new total number of moles; negative values are clipped to zero
   */
  public void setTotalNumberOfMolesRaw(double totalNumberOfMoles);

  /**
   * setUseTVasIndependentVariables.
   *
   * @param useTVasIndependentVariables a boolean
   */
  public void setUseTVasIndependentVariables(boolean useTVasIndependentVariables);

  /**
   * tuneModel.
   *
   * @param model a {@link java.lang.String} object
   * @param val a double
   * @param phaseNum a int
   */
  public void tuneModel(String model, double val, int phaseNum);

  /**
   * useVolumeCorrection.
   *
   * @param volcor a boolean
   */
  public void useVolumeCorrection(boolean volcor);

  /**
   * write.
   *
   * @param name a {@link java.lang.String} object
   * @param filename a {@link java.lang.String} object
   * @param newfile a boolean
   */
  public void write(String name, String filename, boolean newfile);

  /**
   * getKvector - return vector of equilibrium constants.
   *
   * @return an array of type double
   */
  public double[] getKvector();

  /**
   * getzvector - return vector of total molar composition.
   *
   * @return an array of type double
   */
  public double[] getzvector();

  /**
   * toJson - return String with json inormation of fluid.
   *
   * @return a {@link java.lang.String} object
   */
  public String toJson();

  /**
   * toCompJson - return String with json inormation of pure component properties of fluid.
   *
   * @return a {@link java.lang.String} object
   */
  public String toCompJson();

  /**
   * setForceSinglePhase - force the fluid to be single phase of type as spesified by phasetype input.
   *
   * <p>
   * The fluid stays in this phase through {@code init(0)}, clones and flashes until
   * {@link #setForcePhaseTypes(boolean)} is called with false. Bubble and dew points need a second phase, so release
   * the fluid before they are calculated. Add all components and set the mixing rule first.
   * </p>
   *
   * @param phasetype a {@link neqsim.thermo.phase.PhaseType} object
   */
  public void setForceSinglePhase(PhaseType phasetype);

  /**
   * setForceSinglePhase - force the fluid to be single phase of type as spesified by phasetype input. phasetypename can
   * be GAS, OIL and AQUEOUS
   *
   * @param phasetypename a {@link java.lang.String} object
   */
  public void setForceSinglePhase(String phasetypename);

  /**
   * isInitialized.
   *
   * @return a boolean
   */
  public boolean isInitialized();

  /**
   * Sets the molar composition of components whose names contain the specified definition.
   *
   * @param nameDef the definition to match component names against
   * @param molarComposition an array of molar compositions to set for the matching components
   */
  public void setMolarCompositionOfNamedComponents(String nameDef, double[] molarComposition);

  /**
   * Adds a TBP fraction to the system, defined by specific gravity and normal boiling point.
   *
   * <p>
   * The molar mass is found by inverting the selected TBP model's own <code>calcTB</code> against molar mass, which is
   * a well-conditioned inversion. Throws if the requested boiling point is not attainable with the selected model at
   * the given specific gravity.
   * </p>
   *
   * @param componentName the name of the component
   * @param numberOfMoles number of moles
   * @param density specific gravity (relative density), i.e. density in g/cm3
   * @param boilingPoint normal boiling point in K
   * @deprecated use {@link #addTBPfraction_Sg_Tb(String, double, double, double)}, whose name states which two
   * properties are supplied. Note that the replacement defaults to the more accurate
   * {@link neqsim.thermo.characterization.TbpClosure#RIAZI_DAUBERT_1987} closure; pass
   * {@link neqsim.thermo.characterization.TbpClosure#TBP_MODEL} to keep the behaviour of this method.
   */
  @Deprecated
  public void addTBPfraction3(String componentName, double numberOfMoles, double density, double boilingPoint);

  /**
   * Adds a TBP fraction to the system, with molar mass, specific gravity and normal boiling point all supplied.
   *
   * <p>
   * The boiling point is applied to the selected TBP model for the duration of the call only. It reaches the critical
   * properties only for boiling-point-based models (Lee-Kesler, Twu, Cavett); for the Pedersen models Tc and Pc are
   * functions of molar mass and specific gravity alone, and the boiling point then affects only the stored normal
   * boiling point and the ideal gas heat capacity.
   * </p>
   *
   * @param componentName the name of the component
   * @param numberOfMoles number of moles
   * @param molarMass molar mass in kg/mol
   * @param density specific gravity (relative density), i.e. density in g/cm3
   * @param boilingPoint normal boiling point in K
   * @deprecated use {@link #addTBPfraction_Mw_Sg_Tb(String, double, double, double, double)}, whose name states which
   * properties are supplied.
   */
  @Deprecated
  public void addTBPfraction4(String componentName, double numberOfMoles, double molarMass, double density,
      double boilingPoint);

  /**
   * calculateMolarMassFromDensityAndBoilingPoint.
   *
   * @param density a double
   * @param boilingPoint a double
   * @return a double
   */
  public double calculateMolarMassFromDensityAndBoilingPoint(double density, double boilingPoint);

  /**
   * Validate the thermodynamic system setup before use.
   *
   * <p>
   * Checks for common setup errors:
   * <ul>
   * <li>Components defined</li>
   * <li>Mixing rule set</li>
   * <li>Temperature and pressure in valid ranges</li>
   * <li>Composition normalized</li>
   * </ul>
   *
   * @return validation result with errors and warnings
   */
  public default neqsim.util.validation.ValidationResult validateSetup() {
    neqsim.util.validation.ValidationResult result = new neqsim.util.validation.ValidationResult(getFluidName());

    // Check: Has components
    if (getNumberOfComponents() == 0) {
      result.addError("thermo", "No components defined", "Add components: system.addComponent(\"methane\", 0.5)");
    }

    // Check: Temperature valid
    if (getTemperature() < 1.0) {
      result.addError("thermo", "Temperature too low: " + getTemperature() + " K",
          "Set temperature above 1 K: system.setTemperature(298.15)");
    }

    // Check: Pressure valid
    if (getPressure() <= 0) {
      result.addError("thermo", "Pressure must be positive: " + getPressure() + " bar",
          "Set positive pressure: system.setPressure(1.0)");
    }

    // Check: Mixing rule (warning only - some simple cases work without)
    if (getNumberOfComponents() > 1 && getMixingRuleName() == null) {
      result.addWarning("thermo", "Mixing rule not explicitly set for multi-component system",
          "Set mixing rule: system.setMixingRule(\"classic\") or system.setMixingRule(2)");
    }

    return result;
  }

  /**
   * Optionally use a model's direct saturation relation to set a bubble point.
   *
   * @param fixedTemperature true to solve for pressure, false to solve for temperature
   * @return true if the model initialized the bubble point, false to use the general solver without changing state
   * @throws neqsim.util.exception.IsNaNException if the state is outside the supported range of the direct relation
   */
  default boolean tryDirectBubblePoint(boolean fixedTemperature) throws neqsim.util.exception.IsNaNException {
    return false;
  }
}
