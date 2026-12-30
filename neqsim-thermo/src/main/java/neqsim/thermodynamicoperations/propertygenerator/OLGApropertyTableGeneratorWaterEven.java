package neqsim.thermodynamicoperations.propertygenerator;

import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.system.SystemInterface;
import neqsim.thermodynamicoperations.BaseOperation;
import neqsim.thermodynamicoperations.ThermodynamicOperations;
import neqsim.thermodynamicoperations.propertygenerator.LegacyOlgaWaterTableSupport.Property;
import neqsim.thermodynamicoperations.propertygenerator.LegacyOlgaWaterTableSupport.WaterEnergy;
import neqsim.util.ExcludeFromJacocoGeneratedReport;

/**
 * Generates the Even variant of the legacy fixed-format OLGA water table.
 *
 * @author ESOL
 * @version $Id: $Id
 */
public class OLGApropertyTableGeneratorWaterEven extends BaseOperation {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(OLGApropertyTableGeneratorWaterEven.class);

  SystemInterface thermoSystem = null;
  ThermodynamicOperations thermoOps = null;
  double[] pressures;
  double[] temperatureLOG;
  double[] temperatures;
  double[] pressureLOG = null;
  double[] bubP;
  double[] bubT;
  double[] dewP;
  double[] bubPLOG;
  double[] dewPLOG;
  double[][] ROG = null;
  double TC;
  double PC;
  double RSWTOB;
  double[][][] props;
  int nProps;
  String[] names;
  String[] units;
  int temperatureSteps;
  int pressureSteps;
  boolean continuousDerivativesExtrapolation = true;
  boolean hasGasValues = false;
  boolean hasOilValues = false;
  boolean hasWaterValues = false;
  boolean[][][] hasValue;
  String fileName = "c:/temp/OLGAneqsim.tab";

  /**
   * Constructs the generator.
   *
   * @param system fluid to evaluate in place
   */
  public OLGApropertyTableGeneratorWaterEven(SystemInterface system) {
    this.thermoSystem = system;
    thermoOps = new ThermodynamicOperations(thermoSystem);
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
   * Sets the temperature grid.
   *
   * @param minTemperature first temperature in K
   * @param maxTemperature last temperature in K
   * @param numberOfSteps number of points
   */
  public void setTemperatureRange(double minTemperature, double maxTemperature, int numberOfSteps) {
    temperatures = new double[numberOfSteps];
    temperatureLOG = new double[numberOfSteps];
    LegacyOlgaWaterTableSupport.fillRange(minTemperature, maxTemperature, temperatures, temperatureLOG,
        value -> value - 273.15);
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
   * Populates the legacy bubble curve with the current pressure at each temperature, without a saturation flash.
   *
   * @param temperatures temperatures in K
   * @return pressures in bara
   */
  public double[] calcBubP(double[] temperatures) {
    bubPLOG = new double[temperatures.length];
    return LegacyOlgaWaterTableSupport.saturationPressures(thermoSystem, temperatures, () -> bubPLOG, false, logger,
        LegacyOlgaWaterTableSupport.NO_SATURATION_FLASH);
  }

  /**
   * Populates the legacy dew curve with the current pressure at each temperature, without a saturation flash.
   *
   * @param temperatures temperatures in K
   * @return pressures in bara
   */
  public double[] calcDewP(double[] temperatures) {
    dewPLOG = new double[temperatures.length];
    return LegacyOlgaWaterTableSupport.saturationPressures(thermoSystem, temperatures, () -> dewPLOG, false, logger,
        LegacyOlgaWaterTableSupport.NO_SATURATION_FLASH);
  }

  /**
   * Populates the existing {@code bubT} field with pressures, as in the historical Even variant.
   *
   * @param pressures pressures in bara
   * @return a separate zero-filled array with the length of the pressure axis
   */
  public double[] calcBubT(double[] pressures) {
    return LegacyOlgaWaterTableSupport.bubbleTemperatures(thermoSystem, pressures, () -> bubT, logger,
        LegacyOlgaWaterTableSupport.NO_SATURATION_FLASH);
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
    props = new double[nProps][pressures.length][temperatures.length];
    units = new String[nProps];
    names = new String[nProps];
    LegacyOlgaWaterTableSupport table = new LegacyOlgaWaterTableSupport(props, names, units, pressures, temperatures);

    for (int j = 0; j < temperatures.length; j++) {
      thermoSystem.setTemperature(temperatures[j]);
      for (int i = 0; i < pressures.length; i++) {
        thermoSystem.setPressure(pressures[i]);
        boolean acceptedFlash;
        try {
          thermoOps.TPflash();
          LegacyOlgaWaterTableSupport.initializeNodeProperties(thermoSystem);
          acceptedFlash = true;
        } catch (Exception ex) {
          acceptedFlash = false;
          logger.info("fail temperature {} fail pressure {}", thermoSystem.getTemperature(),
              thermoSystem.getPressure());
          logger.error(ex.getMessage(), ex);
        }

        // Even skips missing phases without advancing the slot unless it is extrapolating.
        int k = 0;
        if (thermoSystem.hasPhaseType("gas") && acceptedFlash) {
          k = table.recordGasProperties(k, i, j, thermoSystem, thermoSystem.getPhaseNumberOfPhase("gas"), true);
          hasGasValues = true;
        } else if (continuousDerivativesExtrapolation && hasGasValues) {
          k = table.extrapolateGasAlongPressure(k, i, j);
        }

        if (thermoSystem.hasPhaseType("oil") && acceptedFlash) {
          k = table.recordOilProperties(k, i, j, thermoSystem.getPhase(thermoSystem.getPhaseNumberOfPhase("oil")),
              false);
          hasOilValues = true;
        } else if (continuousDerivativesExtrapolation && hasOilValues) {
          k = table.extrapolatePhase(k, Property.WATER_VAPOR_FRACTION, i, j, false);
        }

        if (thermoSystem.hasPhaseType("aqueous") && acceptedFlash) {
          int phaseNumber = thermoSystem.getPhaseNumberOfPhase("aqueous");
          table.record(k++, i, j, Property.WATER_VAPOR_FRACTION,
              LegacyOlgaWaterTableSupport.phaseWaterMassFraction(thermoSystem.getPhase(0)));
          k = table.recordWaterProperties(k, i, j, thermoSystem.getPhase(phaseNumber), WaterEnergy.ENTHALPY);
          hasWaterValues = true;
        } else if (continuousDerivativesExtrapolation && hasWaterValues) {
          k = table.extrapolatePhase(k, Property.VAPOR_LIQUID_TENSION, i, j, false);
        }

        if (!table.recordSurfaceTension(k, i, j, thermoSystem, "gas", "oil", acceptedFlash,
            Property.VAPOR_LIQUID_TENSION)) {
          if (continuousDerivativesExtrapolation) {
            // The Even fallback historically repeats this lookup before filling the tension.
            thermoSystem.hasPhaseType("gas");
          }
          table.fillConstantSurfaceTension(k, i, j, Property.VAPOR_LIQUID_TENSION, false,
              !continuousDerivativesExtrapolation);
        }
        k++;
        if (!table.recordSurfaceTension(k, i, j, thermoSystem, "gas", "aqueous", acceptedFlash,
            Property.VAPOR_WATER_TENSION)) {
          if (continuousDerivativesExtrapolation) {
            thermoSystem.hasPhaseType("gas");
          }
          table.fillConstantSurfaceTension(k, i, j, Property.VAPOR_WATER_TENSION, continuousDerivativesExtrapolation,
              !continuousDerivativesExtrapolation);
        }
        k++;
        if (!table.recordSurfaceTension(k, i, j, thermoSystem, "oil", "aqueous", acceptedFlash,
            Property.LIQUID_WATER_TENSION)) {
          table.fillConstantSurfaceTension(k, i, j, Property.LIQUID_WATER_TENSION, continuousDerivativesExtrapolation,
              !continuousDerivativesExtrapolation);
        }
      }
    }
    logger.info("Finished TPflash...");
    LegacyOlgaWaterTableSupport.removeWaterIfPresent(thermoSystem);
    bubP = calcBubP(temperatures);
    dewP = calcDewP(temperatures);
    logger.info("Finished creating arrays");
  }

  /** {@inheritDoc} */
  @Override
  @ExcludeFromJacocoGeneratedReport
  public void displayResult() {
    logger.info("TC {} PC {}", TC, PC);
    for (int i = 0; i < pressures.length; i++) {
      thermoSystem.setPressure(pressures[i]);
      for (int j = 0; j < temperatures.length; j++) {
        logger.info("pressure {} temperature {}", pressureLOG[i], temperatureLOG[j]);
      }
    }
    writeOLGAinpFile("");
  }

  /**
   * Writes the populated property blocks in array order.
   *
   * @param filename destination file
   */
  public void writeOLGAinpFile2(String filename) {
    try (FileOutputStream outputStream = new FileOutputStream(filename);
        Writer writer = new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8))) {
      LegacyOlgaWaterTableWriter.writeHeader(writer, pressures, temperatures, RSWTOB, pressureLOG, temperatureLOG,
          bubPLOG, dewPLOG);
      LegacyOlgaWaterTableWriter.writeIndexedProperties(writer, pressures.length, temperatures.length, props, nProps,
          names, units, name -> logger.info("Writing variable: {}", name));
    } catch (IOException ex) {
      logger.error("Failed writing OLGA table to {}", filename, ex);
    }
  }

  /**
   * Writes all property blocks in the fixed legacy order to the configured file.
   *
   * @param filename unused by this legacy method; the configured file name is used
   */
  public void writeOLGAinpFile(String filename) {
    try (Writer writer = new BufferedWriter(
        new OutputStreamWriter(new FileOutputStream(fileName), StandardCharsets.UTF_8))) {
      LegacyOlgaWaterTableWriter.writeHeader(writer, pressures, temperatures, RSWTOB, pressureLOG, temperatureLOG,
          bubPLOG, dewPLOG);
      LegacyOlgaWaterTableWriter.writeOrderedProperties(writer, pressures.length, temperatures.length, props);
    } catch (IOException ex) {
      // Preserve the legacy writer's silent handling of I/O errors.
    }
  }

  /** Visits the legacy presence mask without modifying the table. */
  public void extrapolateTable() {
    for (int j = 0; j < temperatures.length; j++) {
      for (int i = 0; i < pressures.length; i++) {
        if (!hasValue[Property.VAPOR_LIQUID_TENSION.index][i][j]) {
          // This legacy operation leaves the cell unchanged.
        }
      }
    }
  }
}
