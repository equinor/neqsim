package neqsim.thermodynamicoperations.propertygenerator;

import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.phase.PhaseType;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.BaseOperation;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.propertygenerator.LegacyOlgaWaterTableSupport.Property;
import neqsim.thermodynamicoperations.propertygenerator.LegacyOlgaWaterTableSupport.WaterEnergy;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Generates the Students variant of the legacy fixed-format OLGA water table on a pressure-enthalpy grid.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class OLGApropertyTableGeneratorWaterStudentsPH extends BaseOperation {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(OLGApropertyTableGeneratorWaterStudentsPH.class);

  SystemInterface thermoSystem = null;
  SystemInterface gasSystem = null;
  SystemInterface oilSystem = null;
  SystemInterface waterSystem = null;
  ThermodynamicOperations thermoOps = null;
  double[] pressures;
  double[] enthalpiesLOG;
  double[] enthalpies;
  double[] pressureLOG = null;
  double[] bubP;
  double[] bubT;
  double[] dewP;
  double[] bubPLOG;
  double[] dewPLOG;
  double[][] XMatrixgas;
  double[][] XMatrixoil;
  double[][] XMatrixwater;
  double[][] ROG = null;
  double maxPressure;
  double minPressure;
  double TLC;
  double GLW;
  double GL;
  double GW;
  double VLS;
  double VWS;
  double LWS;
  double TC;
  double PC;
  double RSWTOB;
  double[][][] props;
  int nProps;
  String[] names;
  double[][] xcoef = new double[9][];
  String[] units;
  int temperatureSteps;
  int pressureSteps;
  boolean continuousDerivativesExtrapolation = true;
  boolean hasGasValues = false;
  boolean hasOilValues = false;
  boolean hasWaterValues = false;
  boolean[][][] hasValue;
  double[][] aMatrix = new double[4][4];
  double[] s = new double[4];
  String fileName = "c:/Appl/OLGAneqsim.tab";

  /**
   * Constructs the generator and its three reference fluids.
   *
   * @param system fluid to evaluate in place
   */
  public OLGApropertyTableGeneratorWaterStudentsPH(SystemInterface system) {
    this.thermoSystem = system;
    thermoOps = new ThermodynamicOperations(thermoSystem);
    XMatrixgas = new double[9][4];
    XMatrixoil = new double[9][4];
    XMatrixwater = new double[9][4];
    gasSystem = LegacyOlgaWaterTableSupport.gasFallback();
    waterSystem = LegacyOlgaWaterTableSupport.waterFallback();
    oilSystem = LegacyOlgaWaterTableSupport.oilFallback();
  }

  /**
   * Sets the configured output file.
   *
   * @param name output file name
   */
  public void setFileName(String name) {
    fileName = name;
  }

  /**
   * Sets the pressure grid.
   *
   * @param minPressure first pressure in bara
   * @param maxPressure last pressure in bara
   * @param numberOfSteps number of points
   */
  public void setPressureRange(double minPressure, double maxPressure, int numberOfSteps) {
    pressures = new double[numberOfSteps];
    pressureLOG = new double[numberOfSteps];
    LegacyOlgaWaterTableSupport.fillRange(minPressure, maxPressure, pressures, pressureLOG, value -> value * 1e5);
  }

  /**
   * Sets the enthalpy grid.
   *
   * @param minEnthalpy first enthalpy passed to the PH flash
   * @param maxEnthalpy last enthalpy passed to the PH flash
   * @param numberOfSteps number of points
   */
  public void setEnthalpyRange(double minEnthalpy, double maxEnthalpy, int numberOfSteps) {
    enthalpies = new double[numberOfSteps];
    enthalpiesLOG = new double[numberOfSteps];
    LegacyOlgaWaterTableSupport.fillRange(minEnthalpy, maxEnthalpy, enthalpies, enthalpiesLOG, value -> value);
  }

  /** Calculates the phase envelope and records the critical temperature and pressure. */
  public void calcPhaseEnvelope() {
    try {
      thermoOps.calcPTphaseEnvelope();
      TC = thermoSystem.getTC() - 273.15;
      PC = thermoSystem.getPC() * 1e5;
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /**
   * Computes bubble pressures up to the first failure. The PH variant does not call this method from {@link #run()}.
   *
   * @param enthalpies values that the legacy routine passes to the fluid as temperatures in K
   * @return bubble pressures in bara
   */
  public double[] calcBubP(double[] enthalpies) {
    bubPLOG = new double[enthalpies.length];
    return LegacyOlgaWaterTableSupport.saturationPressures(thermoSystem, enthalpies, () -> bubPLOG, true, logger,
        () -> thermoOps.bubblePointPressureFlash(false));
  }

  /**
   * Computes hydrocarbon dew pressures up to the first failure. The PH variant does not call this method from
   * {@link #run()}.
   *
   * @param enthalpies values that the legacy routine passes to the fluid as temperatures in K
   * @return dew pressures in bara
   */
  public double[] calcDewP(double[] enthalpies) {
    dewPLOG = new double[enthalpies.length];
    return LegacyOlgaWaterTableSupport.saturationPressures(thermoSystem, enthalpies, () -> dewPLOG, true, logger,
        () -> thermoOps.dewPointPressureFlashHC());
  }

  /**
   * Runs the legacy bubble-temperature calculation, which writes to the existing {@code bubT} field.
   *
   * @param pressures pressures in bara
   * @return a separate zero-filled array with the length of the pressure axis
   */
  public double[] calcBubT(double[] pressures) {
    return LegacyOlgaWaterTableSupport.bubbleTemperatures(thermoSystem, pressures, () -> bubT, logger,
        () -> thermoOps.bubblePointTemperatureFlash());
  }

  /** Flashes the fluid at the legacy standard conditions. */
  public void initCalc() {
    LegacyOlgaWaterTableSupport.prepareStandardFlash(thermoSystem);
    thermoOps.TPflash();
  }

  /** Calculates the total water mass fraction written in the table header. */
  public void calcRSWTOB() {
    RSWTOB = LegacyOlgaWaterTableSupport.totalWaterMassFraction(thermoSystem);
  }

  /** {@inheritDoc} */
  @Override
  public void run() {
    calcRSWTOB();
    logger.info("RSWTOB {}", RSWTOB);
    nProps = LegacyOlgaWaterTableSupport.PROPERTY_COUNT;
    props = new double[nProps][pressures.length][enthalpies.length];
    units = new String[nProps];
    names = new String[nProps];
    GLW = 0;
    GL = 0;
    GW = 0;
    VLS = 0;
    LWS = 0;
    VWS = 0;
    maxPressure = pressures[pressures.length - 1];
    minPressure = pressures[0];
    thermoSystem.setPressure(maxPressure);
    thermoOps.TPflash();
    if (thermoSystem.hasPhaseType("gas") && thermoSystem.hasPhaseType("aqueous") && thermoSystem.hasPhaseType("oil")) {
      GLW = 1;
    }
    if (thermoSystem.hasPhaseType("gas") && thermoSystem.hasPhaseType("aqueous")) {
      GW = 1;
    }
    if (thermoSystem.hasPhaseType("gas") && thermoSystem.hasPhaseType("oil")) {
      GL = 1;
    }

    LegacyOlgaWaterTableSupport table = new LegacyOlgaWaterTableSupport(props, names, units, pressures, enthalpies);
    for (int j = 0; j < enthalpies.length; j++) {
      for (int i = 0; i < pressures.length; i++) {
        thermoSystem.setPressure(pressures[i]);
        boolean acceptedFlash;
        try {
          logger.info("PHflash... {} pressure {}", thermoSystem.getTemperature(), thermoSystem.getPressure());
          thermoOps.PHflash(enthalpies[j], 0);
          logger.info(" temperature {} enthalpy {}", thermoSystem.getTemperature(), enthalpies[j]);
          LegacyOlgaWaterTableSupport.initializeNodeProperties(thermoSystem);
          acceptedFlash = true;
        } catch (Exception ex) {
          acceptedFlash = false;
          logger.info("fail temperature {} fail pressure {}", thermoSystem.getTemperature(),
              thermoSystem.getPressure());
          logger.error(ex.getMessage(), ex);
        }

        int k = 0;
        if (thermoSystem.hasPhaseType("gas") && acceptedFlash) {
          k = table.recordGasProperties(k, i, j, thermoSystem, thermoSystem.getPhaseNumberOfPhase("gas"), true);
          hasGasValues = true;
        } else if (continuousDerivativesExtrapolation && hasGasValues) {
          k = table.extrapolateStudentGas(k, i, j);
        } else {
          // This PH fallback historically uses the enthalpy coordinate as the reference temperature.
          gasSystem.setTemperature(enthalpies[j]);
          gasSystem.setPressure(pressures[i]);
          LegacyOlgaWaterTableSupport.initializeNodeProperties(gasSystem);
          k = table.recordGasProperties(k, i, j, gasSystem, 0, false);
        }

        if (thermoSystem.hasPhaseType("oil") && acceptedFlash) {
          k = table.recordOilProperties(k, i, j, thermoSystem.getPhase(thermoSystem.getPhaseNumberOfPhase("oil")),
              false);
          hasOilValues = true;
        } else if (continuousDerivativesExtrapolation && hasOilValues) {
          k = table.extrapolateStudentOil(k, i, j);
        } else {
          oilSystem.setPhaseType(0, PhaseType.LIQUID);
          oilSystem.setPressure(pressures[i]);
          LegacyOlgaWaterTableSupport.initializeNodeProperties(oilSystem);
          k = table.recordOilProperties(k, i, j, oilSystem.getPhase(0), true);
        }

        if (thermoSystem.hasPhaseType("aqueous") && acceptedFlash) {
          int phaseNumber = thermoSystem.getPhaseNumberOfPhase("aqueous");
          table.recordStudentWaterMassFraction(k++, i, j, thermoSystem);
          k = table.recordWaterProperties(k, i, j, thermoSystem.getPhase(phaseNumber), WaterEnergy.TEMPERATURE_CELSIUS);
          hasWaterValues = true;
        } else if (continuousDerivativesExtrapolation && hasWaterValues) {
          k = table.extrapolateStudentWater(k, i, j);
        } else {
          waterSystem.setTemperature(enthalpies[j]);
          waterSystem.setPressure(pressures[i]);
          waterSystem.setPhaseType(0, PhaseType.LIQUID);
          LegacyOlgaWaterTableSupport.initializeNodeProperties(waterSystem);
          table.record(k++, i, j, Property.WATER_VAPOR_FRACTION,
              LegacyOlgaWaterTableSupport.fallbackWaterMassFraction(thermoSystem.getPhase(0)));
          k = table.recordWaterProperties(k, i, j, waterSystem.getPhase(0), WaterEnergy.TEMPERATURE_KELVIN);
        }

        if (!table.recordSurfaceTension(k, i, j, thermoSystem, "gas", "oil", acceptedFlash,
            Property.VAPOR_LIQUID_TENSION)) {
          VLS = table.fillStudentSurfaceTension(k, i, j, Property.VAPOR_LIQUID_TENSION, VLS,
              continuousDerivativesExtrapolation, GLW == 1 || GL == 1, GLW == 0 || GL == 0);
        }
        k++;
        if (!table.recordSurfaceTension(k, i, j, thermoSystem, "gas", "aqueous", acceptedFlash,
            Property.VAPOR_WATER_TENSION)) {
          // The original vapor-water pressure rule also uses GL (the gas-oil flag).
          VWS = table.fillStudentSurfaceTension(k, i, j, Property.VAPOR_WATER_TENSION, VWS,
              continuousDerivativesExtrapolation, GLW == 1 || GW == 1, GLW == 0 || GL == 0);
        }
        k++;
        if (!table.recordSurfaceTension(k, i, j, thermoSystem, "oil", "aqueous", acceptedFlash,
            Property.LIQUID_WATER_TENSION)) {
          LWS = table.fillStudentSurfaceTension(k, i, j, Property.LIQUID_WATER_TENSION, LWS,
              continuousDerivativesExtrapolation, true, false);
        }
      }
    }
    logger.info("Finished TPflash...");
    LegacyOlgaWaterTableSupport.removeWaterIfPresent(thermoSystem);
    logger.info("Finished creating arrays");
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    logger.info("TC {} PC {}", TC, PC);
    for (int i = 0; i < pressures.length; i++) {
      thermoSystem.setPressure(pressures[i]);
      for (int j = 0; j < enthalpies.length; j++) {
        logger.info("pressure {} enthalpy {}", pressureLOG[i], enthalpiesLOG[j]);
      }
    }
    writeOLGAinpFile(fileName);
  }

  /**
   * Writes the populated property blocks in array order to the configured file.
   *
   * @param filename unused by this legacy method; the configured file name is used
   */
  public void writeOLGAinpFile2(String filename) {
    try (Writer writer = new BufferedWriter(
        new OutputStreamWriter(new FileOutputStream(fileName), StandardCharsets.UTF_8))) {
      LegacyOlgaWaterTableWriter.writeHeader(writer, pressures, enthalpies, RSWTOB, pressureLOG, enthalpiesLOG, bubPLOG,
          dewPLOG);
      LegacyOlgaWaterTableWriter.writeIndexedProperties(writer, pressures.length, enthalpies.length, props, nProps,
          names, units, name -> logger.info("Writing variable: {}", name));
    } catch (IOException ex) {
      // Preserve the legacy writer's silent handling of I/O errors.
    }
  }

  /**
   * Writes all property blocks in the fixed legacy order.
   *
   * @param filename destination file
   */
  public void writeOLGAinpFile(String filename) {
    try (Writer writer = new BufferedWriter(
        new OutputStreamWriter(new FileOutputStream(filename), StandardCharsets.UTF_8))) {
      LegacyOlgaWaterTableWriter.writeHeader(writer, pressures, enthalpies, RSWTOB, pressureLOG, enthalpiesLOG, bubPLOG,
          dewPLOG);
      LegacyOlgaWaterTableWriter.writeOrderedProperties(writer, pressures.length, enthalpies.length, props);
    } catch (IOException ex) {
      // Preserve the legacy writer's silent handling of I/O errors.
    }
  }

  /** Visits the legacy presence mask without modifying the table. */
  public void extrapolateTable() {
    for (int j = 0; j < enthalpies.length; j++) {
      for (int i = 0; i < pressures.length; i++) {
        if (!hasValue[Property.VAPOR_LIQUID_TENSION.index][i][j]) {
          // This legacy operation leaves the cell unchanged.
        }
      }
    }
  }
}
