package neqsim.thermodynamicoperations.propertygenerator;

import java.util.function.DoubleUnaryOperator;
import java.util.function.Supplier;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermo.system.SystemSrkCPAstatoil;
import neqsim.thermo.system.SystemSrkEos;
import neqsim.util.exception.IsNaNException;

/**
 * Shared calculations for the fixed-format OLGA water tables. A generator creates this helper for each run and retains
 * ownership of its arrays, fluids and extrapolation flags.
 *
 * @author NeqSim
 * @version 1.0
 */
final class LegacyOlgaWaterTableSupport {
  /**
   * Columns in fixed file order, with their original indices in the property array.
   *
   * @author NeqSim
   * @version 1.0
   */
  enum Property {
    GAS_DENSITY(0, "GAS DENSITY", "KG/M3"), LIQUID_DENSITY(9, "LIQUID DENSITY", "KG/M3"),
    WATER_DENSITY(18, "WATER DENSITY", "KG/M3"), GAS_DENSITY_DP(1, "DRHOG/DP", "S2/M2"),
    LIQUID_DENSITY_DP(10, "DRHOL/DP", "S2/M2"), WATER_DENSITY_DP(19, "DRHOWAT/DP", "S2/M2"),
    GAS_DENSITY_DT(2, "DRHOG/DT", "KG/M3-K"), LIQUID_DENSITY_DT(11, "DRHOL/DT", "KG/M3-K"),
    WATER_DENSITY_DT(20, "DRHOWAT/DT", "KG/M3-K"), GAS_MASS_FRACTION(3, "GAS MASS FRACTION", "-"),
    WATER_VAPOR_FRACTION(17, "WATER VAPOR MASS FRACTION", "-"), GAS_VISCOSITY(4, "GAS VISCOSITY", "NS/M2"),
    LIQUID_VISCOSITY(12, "LIQUID VISCOSITY", "NS/M2"), WATER_VISCOSITY(21, "WATER VISCOSITY", "NS/M2"),
    GAS_HEAT_CAPACITY(5, "GAS HEAT CAPACITY", "J/KG-K"), LIQUID_HEAT_CAPACITY(13, "LIQUID HEAT CAPACITY", "J/KG-K"),
    WATER_HEAT_CAPACITY(22, "WATER HEAT CAPACITY", "J/KG-K"), GAS_ENTHALPY(6, "GAS ENTHALPY", "J/KG"),
    LIQUID_ENTHALPY(14, "LIQUID ENTHALPY", "J/KG"), WATER_ENTHALPY(23, "WATER ENTHALPY", "J/KG"),
    GAS_CONDUCTIVITY(7, "GAS THERMAL CONDUCTIVITY", "W/M-K"),
    LIQUID_CONDUCTIVITY(16, "LIQUID THERMAL CONDUCTIVITY", "W/M-K"),
    WATER_CONDUCTIVITY(25, "WATER THERMAL CONDUCTIVITY", "W/M-K"),
    VAPOR_LIQUID_TENSION(26, "VAPOR-LIQUID SURFACE TENSION", "N/M"),
    VAPOR_WATER_TENSION(27, "VAPOR-WATER SURFACE TENSION", "N/M"),
    LIQUID_WATER_TENSION(28, "LIQUID-WATER SURFACE TENSION", "N/M"), GAS_ENTROPY(8, "GAS ENTROPY", "J/KG/K"),
    LIQUID_ENTROPY(15, "LIQUID ENTROPY", "J/KG/K"), WATER_ENTROPY(24, "WATER ENTROPY", "J/KG/K");

    final int index;
    final String label;
    final String unit;

    /**
     * Defines a column of the fixed-format table.
     *
     * @param index zero-based position in the property array
     * @param label property heading
     * @param unit written unit
     */
    Property(int index, String label, String unit) {
      this.index = index;
      this.label = label;
      this.unit = unit;
    }
  }

  /**
   * Legacy choices for the aqueous energy slot. The PH fallback writes kelvin with a Celsius label.
   *
   * @author NeqSim
   * @version 1.0
   */
  enum WaterEnergy {
    ENTHALPY, TEMPERATURE_CELSIUS, TEMPERATURE_KELVIN
  }

  /**
   * A saturation flash at the state set by the generator.
   *
   * @author NeqSim
   * @version 1.0
   */
  @FunctionalInterface
  interface SaturationFlash {
    /**
     * Execute the flash.
     *
     * @throws IsNaNException if the flash fails
     */
    void run() throws IsNaNException;
  }

  static final int PROPERTY_COUNT = 29;
  static final SaturationFlash NO_SATURATION_FLASH = () -> {
  };
  private static final double STUDENT_TENSION_LIMIT = 5.0e-3;

  private final double[][][] props;
  private final String[] names;
  private final String[] units;
  private final double[] pressures;
  private final double[] secondAxis;

  /**
   * Use the generator's table directly.
   *
   * @param props values indexed by property, pressure and temperature or enthalpy
   * @param names per-slot labels used by the indexed writer and extrapolation rules
   * @param units per-slot units used by the indexed writer
   * @param pressures pressure axis in bara
   * @param secondAxis temperature or enthalpy axis
   */
  LegacyOlgaWaterTableSupport(double[][][] props, String[] names, String[] units, double[] pressures,
      double[] secondAxis) {
    this.props = props;
    this.names = names;
    this.units = units;
    this.pressures = pressures;
    this.secondAxis = secondAxis;
  }

  /**
   * Fills a legacy equidistant axis and its file values using the original endpoint arithmetic.
   *
   * @param min first coordinate
   * @param max requested last coordinate
   * @param axis destination for coordinates in calculation units
   * @param fileAxis destination for coordinates in export units
   * @param convert conversion to export units
   */
  static void fillRange(double min, double max, double[] axis, double[] fileAxis, DoubleUnaryOperator convert) {
    double step = (max - min) / (axis.length * 1.0 - 1.0);
    for (int i = 0; i < axis.length; i++) {
      axis[i] = min + i * step;
      fileAxis[i] = convert.applyAsDouble(axis[i]);
    }
  }

  /**
   * Builds the methane reference used when no gas phase properties are available.
   *
   * @return single-phase methane reference
   */
  static SystemInterface gasFallback() {
    return fallbackFluid(new SystemSrkEos(298, 10), "methane");
  }

  /**
   * Builds the decane reference used when no oil phase properties are available.
   *
   * @return single-phase decane reference
   */
  static SystemInterface oilFallback() {
    return fallbackFluid(new SystemSrkEos(298, 10), "nC10");
  }

  /**
   * Builds the CPA water reference used when no aqueous phase properties are available.
   *
   * @return single-phase water reference
   */
  static SystemInterface waterFallback() {
    return fallbackFluid(new SystemSrkCPAstatoil(298, 10), "water");
  }

  /**
   * Initializes a single-component reference fluid.
   *
   * @param system fluid with the desired model
   * @param component reference component name
   * @return the initialized system
   */
  private static SystemInterface fallbackFluid(SystemInterface system, String component) {
    system.addComponent(component, 1);
    system.init(0);
    system.setNumberOfPhases(1);
    return system;
  }

  /**
   * Initializes the density derivatives, caloric and transport properties used by the table.
   *
   * @param system fluid already set to the desired state
   */
  static void initializeNodeProperties(SystemInterface system) {
    system.init(3);
    system.initPhysicalProperties();
  }

  /**
   * Prepares the original standard-condition state before the generator's TP flash.
   *
   * @param system fluid to prepare in place
   */
  static void prepareStandardFlash(SystemInterface system) {
    // Retain the legacy component-property reads before changing the state.
    int components = system.getPhase(0).getNumberOfComponents();
    for (int i = 0; i < components; i++) {
      system.getPhase(0).getComponent(i).getz();
      system.getPhase(0).getComponent(i).getComponentName();
      system.getPhase(0).getComponent(i).getMolarMass();
      system.getPhase(0).getComponent(i).getNormalLiquidDensity();
    }
    system.setTemperature(288.15);
    system.setPressure(ThermodynamicConstantsInterface.referencePressure);
  }

  /**
   * Computes the legacy total water mass fraction written in the table header.
   *
   * @param system fluid, initialized in place
   * @return water mass divided by the total feed mass
   */
  static double totalWaterMassFraction(SystemInterface system) {
    system.init(0);
    system.init(1);
    if (system.getPhase(0).hasComponent("water")) {
      return system.getPhase(0).getComponent("water").getNumberOfmoles()
          * system.getPhase(0).getComponent("water").getMolarMass()
          / (system.getTotalNumberOfMoles() * system.getMolarMass());
    }
    return 0.0;
  }

  /**
   * Removes water from the input system at the end of legacy grid evaluation.
   *
   * @param system fluid modified in place
   */
  static void removeWaterIfPresent(SystemInterface system) {
    if (system.getPhase(0).hasComponent("water")) {
      system.removeComponent("water");
    }
  }

  /**
   * Fills a bubble or dew pressure curve using the chosen legacy failure policy.
   *
   * @param system fluid modified by the flash
   * @param temperatures temperatures at which to read pressure
   * @param pressuresPa reads the generator's current destination for pressures in Pa
   * @param stopOnError whether to leave all points after a failed flash unset
   * @param logger generator logger
   * @param flash the flash to run, or a no-op for the Even variant
   * @return pressures in bara
   */
  static double[] saturationPressures(SystemInterface system, double[] temperatures, Supplier<double[]> pressuresPa,
      boolean stopOnError, Logger logger, SaturationFlash flash) {
    double[] result = new double[temperatures.length];
    for (int i = 0; i < temperatures.length; i++) {
      system.setTemperature(temperatures[i]);
      try {
        flash.run();
        result[i] = system.getPressure();
        if (!stopOnError) {
          pressuresPa.get()[i] = result[i] * 1e5;
        }
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        result[i] = 0.0;
        if (stopOnError) {
          return result;
        }
      }
      // The Students variants propagate array-write failures from outside the flash handler.
      if (stopOnError) {
        pressuresPa.get()[i] = result[i] * 1e5;
      }
    }
    return result;
  }

  /**
   * Preserves the legacy bubble-temperature method's writes to the existing field and its separate zero-filled return
   * array.
   *
   * @param system fluid modified by the flash
   * @param pressures pressure coordinates
   * @param bubbleTemperatures reads the current destination field used by the legacy method
   * @param logger generator logger
   * @param flash the flash to run, or a no-op for the Even variant
   * @return zero-filled array with the length of the pressure axis
   */
  static double[] bubbleTemperatures(SystemInterface system, double[] pressures, Supplier<double[]> bubbleTemperatures,
      Logger logger, SaturationFlash flash) {
    double[] result = new double[pressures.length];
    for (int i = 0; i < pressures.length; i++) {
      system.setPressure(pressures[i]);
      try {
        flash.run();
        bubbleTemperatures.get()[i] = system.getPressure();
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
        bubbleTemperatures.get()[i] = 0.0;
      }
    }
    return result;
  }

  /**
   * Records gas properties in the current slots, from an equilibrium or reference phase.
   *
   * @param k first property slot
   * @param i pressure index
   * @param j second-axis index
   * @param system property source
   * @param phaseIndex phase to read from the initialized source
   * @param equilibrium whether to calculate the hydrocarbon gas mass fraction
   * @return next property slot
   */
  int recordGasProperties(int k, int i, int j, SystemInterface system, int phaseIndex, boolean equilibrium) {
    PhaseInterface phase = system.getPhase(phaseIndex);
    record(k++, i, j, Property.GAS_DENSITY, phase.getPhysicalProperties().getDensity());
    record(k++, i, j, Property.GAS_DENSITY_DP, phase.getdrhodP() / 1.0e5);
    record(k++, i, j, Property.GAS_DENSITY_DT, phase.getdrhodT());
    double gasFraction = 0.0;
    if (equilibrium) {
      gasFraction = system.hasPhaseType("oil")
          ? phase.getBeta() * phase.getMolarMass()
              / (phase.getBeta() * phase.getMolarMass()
                  + system.getPhase("oil").getBeta() * system.getPhase("oil").getMolarMass())
          : 1.0;
    }
    record(k++, i, j, Property.GAS_MASS_FRACTION, gasFraction);
    record(k++, i, j, Property.GAS_VISCOSITY, phase.getPhysicalProperties().getViscosity());
    record(k++, i, j, Property.GAS_HEAT_CAPACITY,
        phase.getCp() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    record(k++, i, j, Property.GAS_ENTHALPY,
        phase.getEnthalpy() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    record(k++, i, j, Property.GAS_CONDUCTIVITY, phase.getPhysicalProperties().getConductivity());
    record(k++, i, j, Property.GAS_ENTROPY,
        phase.getEntropy() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    return k;
  }

  /**
   * Records liquid hydrocarbon properties in the current slots.
   *
   * @param k first property slot
   * @param i pressure index
   * @param j second-axis index
   * @param phase initialized oil phase or reference phase
   * @param writeTemperature whether the energy slot uses the PH fallback temperature
   * @return next property slot
   */
  int recordOilProperties(int k, int i, int j, PhaseInterface phase, boolean writeTemperature) {
    record(k++, i, j, Property.LIQUID_DENSITY, phase.getPhysicalProperties().getDensity());
    record(k++, i, j, Property.LIQUID_DENSITY_DP, phase.getdrhodP() / 1.0e5);
    record(k++, i, j, Property.LIQUID_DENSITY_DT, phase.getdrhodT());
    record(k++, i, j, Property.LIQUID_VISCOSITY, phase.getPhysicalProperties().getViscosity());
    record(k++, i, j, Property.LIQUID_HEAT_CAPACITY,
        phase.getCp() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    if (writeTemperature) {
      record(k++, i, j, "LIQUID TEMPERATURE", "C", phase.getTemperature() - 273.15);
    } else {
      record(k++, i, j, Property.LIQUID_ENTHALPY,
          phase.getEnthalpy() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    }
    record(k++, i, j, Property.LIQUID_ENTROPY,
        phase.getEntropy() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    record(k++, i, j, Property.LIQUID_CONDUCTIVITY, phase.getPhysicalProperties().getConductivity());
    return k;
  }

  /**
   * Reads the water mass fraction in one equilibrium phase.
   *
   * @param phase a phase containing the water component
   * @return water mass fraction within that phase
   */
  static double phaseWaterMassFraction(PhaseInterface phase) {
    return phase.getComponent("water").getx() * phase.getComponent("water").getMolarMass() / phase.getMolarMass();
  }

  /**
   * Writes the Students variants' sum of the individual gas and oil water mass fractions.
   *
   * @param k water vapor fraction slot
   * @param i pressure index
   * @param j second-axis index
   * @param system equilibrium feed at this node
   */
  void recordStudentWaterMassFraction(int k, int i, int j, SystemInterface system) {
    if (system.hasPhaseType("gas")) {
      props[k][i][j] = phaseWaterMassFraction(system.getPhase("gas"));
    }
    if (system.hasPhaseType("oil")) {
      props[k][i][j] += phaseWaterMassFraction(system.getPhase("oil"));
    }
    label(k, Property.WATER_VAPOR_FRACTION);
  }

  /**
   * Reads the vapor fraction used when no aqueous phase or extrapolated value is available.
   *
   * @param phaseZero phase at index zero of the feed
   * @return legacy fraction based on the overall water mole fraction and phase-zero molar mass
   */
  static double fallbackWaterMassFraction(PhaseInterface phaseZero) {
    if (phaseZero.hasComponent("water")) {
      return phaseZero.getComponent("water").getz() * phaseZero.getComponent("water").getMolarMass()
          / phaseZero.getMolarMass();
    }
    return 0.0;
  }

  /**
   * Records aqueous properties after the water vapor fraction slot.
   *
   * @param k first slot after the water vapor fraction
   * @param i pressure index
   * @param j second-axis index
   * @param phase initialized aqueous phase or reference phase
   * @param energy which value and label to use in the energy slot
   * @return next property slot
   */
  int recordWaterProperties(int k, int i, int j, PhaseInterface phase, WaterEnergy energy) {
    record(k++, i, j, Property.WATER_DENSITY, phase.getPhysicalProperties().getDensity());
    record(k++, i, j, Property.WATER_DENSITY_DP, phase.getdrhodP() / 1.0e5);
    record(k++, i, j, Property.WATER_DENSITY_DT, phase.getdrhodT());
    record(k++, i, j, Property.WATER_VISCOSITY, phase.getPhysicalProperties().getViscosity());
    record(k++, i, j, Property.WATER_HEAT_CAPACITY,
        phase.getCp() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    if (energy == WaterEnergy.ENTHALPY) {
      record(k++, i, j, Property.WATER_ENTHALPY,
          phase.getEnthalpy() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    } else {
      double temperature = phase.getTemperature();
      if (energy == WaterEnergy.TEMPERATURE_CELSIUS) {
        temperature -= 273.15;
      }
      record(k++, i, j, "WATER TEMPERATURE", "C", temperature);
    }
    record(k++, i, j, Property.WATER_ENTROPY,
        phase.getEntropy() / phase.getNumberOfMolesInPhase() / phase.getMolarMass());
    record(k++, i, j, Property.WATER_CONDUCTIVITY, phase.getPhysicalProperties().getConductivity());
    return k;
  }

  /**
   * Records an equilibrium interfacial tension when both phases are available.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @param system fluid at the node
   * @param firstPhase first phase name
   * @param secondPhase second phase name
   * @param acceptedFlash whether phase properties were initialized successfully
   * @param property tension label and unit
   * @return whether a value was recorded
   */
  boolean recordSurfaceTension(int k, int i, int j, SystemInterface system, String firstPhase, String secondPhase,
      boolean acceptedFlash, Property property) {
    if (system.hasPhaseType(firstPhase) && system.hasPhaseType(secondPhase) && acceptedFlash) {
      record(k, i, j, property, system.getInterphaseProperties()
          .getSurfaceTension(system.getPhaseNumberOfPhase(firstPhase), system.getPhaseNumberOfPhase(secondPhase)));
      return true;
    }
    return false;
  }

  /**
   * Stores a value and its label at the generator's current property slot.
   *
   * @param k property slot (the Even variant may use a different slot than the fixed writer)
   * @param i pressure index
   * @param j second-axis index
   * @param property label and unit
   * @param value value in export units
   */
  void record(int k, int i, int j, Property property, double value) {
    record(k, i, j, property.label, property.unit, value);
  }

  /**
   * Stores a value and its indexed writer metadata.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @param name property label
   * @param unit property unit
   * @param value value in export units
   */
  private void record(int k, int i, int j, String name, String unit, double value) {
    props[k][i][j] = value;
    names[k] = name;
    units[k] = unit;
  }

  /**
   * Labels a slot for the indexed writer.
   *
   * @param k property slot
   * @param property label and unit
   */
  private void label(int k, Property property) {
    names[k] = property.label;
    units[k] = property.unit;
  }

  /**
   * Extrapolates gas properties along pressure using the Water and Even rules.
   *
   * @param k starting property slot
   * @param i pressure index
   * @param j second-axis index
   * @return next property slot
   */
  int extrapolateGasAlongPressure(int k, int i, int j) {
    do {
      if (i > 1) {
        props[k][i][j] = extrapolatePressure(k, i, j);
      }
      if (names[k].equals(Property.GAS_MASS_FRACTION.label) && props[k][i][j] < 0) {
        props[k][i][j] = 0.0;
      }
      k++;
    } while (k < Property.LIQUID_DENSITY.index);
    return k;
  }

  /**
   * Extrapolates consecutive properties along one axis, if two prior points are available.
   *
   * @param k starting property slot
   * @param end first property after this group
   * @param i pressure index
   * @param j second-axis index
   * @param alongPressure whether to extrapolate along pressure instead of the second axis
   * @return next property slot
   */
  int extrapolatePhase(int k, Property end, int i, int j, boolean alongPressure) {
    do {
      if (alongPressure && i > 1) {
        props[k][i][j] = extrapolatePressure(k, i, j);
      } else if (!alongPressure && j > 1) {
        props[k][i][j] = extrapolateSecondAxis(k, i, j);
      }
      k++;
    } while (k < end.index);
    return k;
  }

  /**
   * Extrapolates gas columns as in the Students variants. The second-axis result wins when both directions apply.
   *
   * @param k starting property slot
   * @param i pressure index
   * @param j second-axis index
   * @return next property slot
   */
  int extrapolateStudentGas(int k, int i, int j) {
    do {
      if (i > 1) {
        props[k][i][j] = extrapolatePressure(k, i, j);
        props[k][i][j] = clampStudentGas(names[k], props[k][i][j], false);
      }
      if (j > 1) {
        props[k][i][j] = extrapolateSecondAxis(k, i, j);
        props[k][i][j] = clampStudentGas(names[k], props[k][i][j], true);
      }
      k++;
    } while (k < Property.LIQUID_DENSITY.index);
    return k;
  }

  /**
   * Applies the Students gas limits, including the historical difference between the two extrapolation directions.
   *
   * @param name recorded property label
   * @param value extrapolated value
   * @param alongSecondAxis whether the value was extrapolated along temperature or enthalpy
   * @return value after the legacy limits
   */
  private static double clampStudentGas(String name, double value, boolean alongSecondAxis) {
    if (name.equals(Property.GAS_DENSITY.label) && (alongSecondAxis ? value <= 0 : value < 0)) {
      return 0.1;
    }
    if ((name.equals(Property.GAS_MASS_FRACTION.label) || name.equals(Property.GAS_VISCOSITY.label)
        || name.equals(Property.GAS_CONDUCTIVITY.label)
        || (alongSecondAxis && name.equals(Property.GAS_HEAT_CAPACITY.label))) && value < 0) {
      return 0.0;
    }
    return value;
  }

  /**
   * Extrapolates liquid columns as in the Students variants. Pressure wins when both directions apply.
   *
   * @param k starting property slot
   * @param i pressure index
   * @param j second-axis index
   * @return next property slot
   */
  int extrapolateStudentOil(int k, int i, int j) {
    do {
      if (i < 2 && j < 2) {
        props[k][i][j] = clampStudentOil(names[k], props[k][i][j]);
      }
      if (j > 1) {
        props[k][i][j] = extrapolateSecondAxis(k, i, j);
        props[k][i][j] = clampStudentOil(names[k], props[k][i][j]);
      }
      if (i > 1) {
        props[k][i][j] = extrapolatePressure(k, i, j);
        props[k][i][j] = clampStudentOil(names[k], props[k][i][j]);
      }
      k++;
    } while (k < Property.WATER_VAPOR_FRACTION.index);
    return k;
  }

  /**
   * Applies the Students liquid hydrocarbon limits.
   *
   * @param name recorded property label
   * @param value extrapolated or initial value
   * @return value after the legacy limits
   */
  private static double clampStudentOil(String name, double value) {
    if (name.equals(Property.LIQUID_DENSITY.label)) {
      if (value <= 0) {
        return 100;
      }
      if (value > 900) {
        return 900;
      }
    }
    if ((name.equals(Property.LIQUID_VISCOSITY.label) || name.equals(Property.LIQUID_CONDUCTIVITY.label)
        || name.equals(Property.LIQUID_HEAT_CAPACITY.label)) && value < 0) {
      return 0.0;
    }
    return value;
  }

  /**
   * Extrapolates aqueous columns as in the Students variants. Pressure wins when both directions apply.
   *
   * @param k starting property slot
   * @param i pressure index
   * @param j second-axis index
   * @return next property slot
   */
  int extrapolateStudentWater(int k, int i, int j) {
    do {
      if (j > 1) {
        props[k][i][j] = extrapolateSecondAxis(k, i, j);
        props[k][i][j] = clampStudentWater(names[k], props[k][i][j]);
      }
      if (i > 1) {
        props[k][i][j] = extrapolatePressure(k, i, j);
        props[k][i][j] = clampStudentWater(names[k], props[k][i][j]);
      }
      k++;
    } while (k < Property.VAPOR_LIQUID_TENSION.index);
    return k;
  }

  /**
   * Applies the Students aqueous property limits.
   *
   * @param name recorded property label
   * @param value extrapolated value
   * @return value after the legacy limits
   */
  private static double clampStudentWater(String name, double value) {
    if (name.equals(Property.WATER_VAPOR_FRACTION.label) && value > 1) {
      return 1;
    }
    if (name.equals(Property.WATER_DENSITY.label) && value <= 0) {
      return 1000;
    }
    if ((name.equals(Property.WATER_VISCOSITY.label) || name.equals(Property.WATER_CONDUCTIVITY.label)
        || name.equals(Property.WATER_VAPOR_FRACTION.label) || name.equals(Property.WATER_HEAT_CAPACITY.label))
        && value < 0) {
      return 0.0;
    }
    return value;
  }

  /**
   * Writes a constant fallback tension using the Water or Even rule.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @param property tension to fill
   * @param extrapolate whether to evaluate the legacy extrapolation before overwriting the value
   * @param setLabel whether the fallback registers a heading for the indexed writer
   */
  void fillConstantSurfaceTension(int k, int i, int j, Property property, boolean extrapolate, boolean setLabel) {
    if (extrapolate) {
      // Even historically attempts this at the first row and column too, which can throw.
      if (i < 2) {
        props[k][i][j] = extrapolateSecondAxis(k, i, j);
      } else if (j < 2) {
        props[k][i][j] = extrapolatePressure(k, i, j);
      } else {
        props[k][i][j] = props[k][i - 1][j - 1] + secondAxisIncrement(k, i, j) + pressureIncrement(k, i, j);
      }
    }
    props[k][i][j] = defaultSurfaceTension(property, 20.0e-3);
    if (setLabel) {
      label(k, property);
    }
  }

  /**
   * Fills a missing tension with the Students extrapolation, neighbor or default rule.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @param property tension to fill
   * @param limited existing 0 or 1 extrapolation limit flag
   * @param extrapolate whether continuous-derivatives extrapolation is enabled
   * @param alongSecondAxis whether the phase topology permits a second-axis extrapolation
   * @param alongPressure whether the phase topology permits a pressure extrapolation
   * @return updated limit flag
   */
  double fillStudentSurfaceTension(int k, int i, int j, Property property, double limited, boolean extrapolate,
      boolean alongSecondAxis, boolean alongPressure) {
    if (extrapolate && (i >= 2 || j >= 2)) {
      if (limited == 1) {
        // The neighbor rule below can overwrite this value, as in both Students generators.
        props[k][i][j] = STUDENT_TENSION_LIMIT;
      }
      if (j > 1 && alongSecondAxis && limited == 0) {
        props[k][i][j] = extrapolateSecondAxis(k, i, j);
        return limitStudentSurfaceTension(k, i, j, props[k][i][j - 1]);
      }
      if (i > 1 && alongPressure && limited == 0) {
        props[k][i][j] = extrapolatePressure(k, i, j);
        return limitStudentSurfaceTension(k, i, j, props[k][i - 1][j]);
      }
    }
    if (property != Property.LIQUID_WATER_TENSION && j > 0 && i > 0) {
      props[k][i][j] = 0.5 * (props[k][i - 1][j] + props[k][i][j - 1]);
    } else if (j > 0) {
      props[k][i][j] = props[k][i][j - 1];
    } else if (i > 0) {
      props[k][i][j] = props[k][i - 1][j];
    } else {
      record(k, i, j, property, defaultSurfaceTension(property, 40.0e-3));
    }
    return limited;
  }

  /**
   * Applies the Students tension threshold and reverts large changes to the prior point.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @param previous tension at the preceding point of the extrapolation
   * @return 1 if this extrapolation triggered the threshold, 0 otherwise
   */
  private double limitStudentSurfaceTension(int k, int i, int j, double previous) {
    double limited = 0;
    if (props[k][i][j] < STUDENT_TENSION_LIMIT) {
      props[k][i][j] = STUDENT_TENSION_LIMIT;
      limited = 1;
    }
    if (props[k][i][j] > 1.1 * previous) {
      props[k][i][j] = previous;
    }
    if (props[k][i][j] < 0.9 * previous) {
      props[k][i][j] = previous;
    }
    return limited;
  }

  /**
   * Selects the constant used to seed a missing tension.
   *
   * @param property which tension is missing
   * @param liquidWaterDefault variant-specific default for the liquid-water pair in N/m
   * @return fallback tension in N/m
   */
  private static double defaultSurfaceTension(Property property, double liquidWaterDefault) {
    return switch (property) {
    case VAPOR_LIQUID_TENSION -> 10.0e-3;
    case VAPOR_WATER_TENSION -> 60.0e-3;
    default -> liquidWaterDefault;
    };
  }

  /**
   * Extrapolates a value from the previous two pressure points in the same row.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @return extrapolated value
   */
  private double extrapolatePressure(int k, int i, int j) {
    return props[k][i - 1][j] + pressureIncrement(k, i, j);
  }

  /**
   * Extrapolates a value from the previous two temperature or enthalpy points at the same pressure.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @return extrapolated value
   */
  private double extrapolateSecondAxis(int k, int i, int j) {
    return props[k][i][j - 1] + secondAxisIncrement(k, i, j);
  }

  /**
   * Computes the one-step pressure contribution to the legacy extrapolation.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @return pressure contribution
   */
  private double pressureIncrement(int k, int i, int j) {
    return (props[k][i - 1][j] - props[k][i - 2][j]) / (pressures[i - 1] - pressures[i - 2])
        * (pressures[i] - pressures[i - 1]);
  }

  /**
   * Computes the one-step temperature or enthalpy contribution to the legacy extrapolation.
   *
   * @param k property slot
   * @param i pressure index
   * @param j second-axis index
   * @return second-axis contribution
   */
  private double secondAxisIncrement(int k, int i, int j) {
    return (props[k][i][j - 1] - props[k][i][j - 2]) / (secondAxis[j - 1] - secondAxis[j - 2])
        * (secondAxis[j] - secondAxis[j - 1]);
  }
}
