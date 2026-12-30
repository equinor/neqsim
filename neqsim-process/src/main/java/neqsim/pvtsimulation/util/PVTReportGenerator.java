package neqsim.pvtsimulation.util;

import java.io.IOException;
import java.io.Writer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import neqsim.pvtsimulation.simulation.ConstantMassExpansion;
import neqsim.pvtsimulation.simulation.ConstantVolumeDepletion;
import neqsim.pvtsimulation.simulation.DensitySim;
import neqsim.pvtsimulation.simulation.DifferentialLiberation;
import neqsim.pvtsimulation.simulation.GOR;
import neqsim.pvtsimulation.simulation.MMPCalculator;
import neqsim.pvtsimulation.simulation.MultiStageSeparatorTest;
import neqsim.pvtsimulation.simulation.SaturationPointType;
import neqsim.pvtsimulation.simulation.SaturationPressure;
import neqsim.pvtsimulation.simulation.SaturationTemperature;
import neqsim.pvtsimulation.simulation.SlimTubeSim;
import neqsim.pvtsimulation.simulation.SwellingTest;
import neqsim.pvtsimulation.simulation.ViscositySim;
import neqsim.pvtsimulation.simulation.WaxFractionSim;
import neqsim.thermo.component.ComponentInterface;
import neqsim.thermo.system.SystemInterface;

/**
 * PVT Report Generator for creating industry-standard PVT reports.
 *
 * <p>
 * Generates comprehensive PVT reports including:
 * <ul>
 * <li>Fluid composition</li>
 * <li>Saturation pressure and temperature</li>
 * <li>CCE (Constant Composition Expansion) results</li>
 * <li>DLE (Differential Liberation) results</li>
 * <li>CVD (Constant Volume Depletion) results</li>
 * <li>Separator test results</li>
 * <li>Swelling test results</li>
 * <li>Solution GOR (Gas-Oil Ratio) and Bo at each pressure</li>
 * <li>Viscosity data</li>
 * <li>Density data</li>
 * <li>MMP (Minimum Miscibility Pressure) results</li>
 * <li>Slim tube simulation results</li>
 * <li>Wax fraction data</li>
 * <li>Comparison with lab data (if provided)</li>
 * </ul>
 *
 * <p>
 * Supported output formats:
 * <ul>
 * <li>Text/Markdown</li>
 * <li>CSV</li>
 * <li>HTML</li>
 * </ul>
 *
 * @author ESOL
 */
public class PVTReportGenerator {

  private String projectName = "PVT Study";
  private String fluidName = "Reservoir Fluid";
  private String labName = "";
  private String sampleDate = "";
  private String reportDate;

  private SystemInterface fluid;
  private double reservoirTemperature; // K
  private double reservoirPressure; // bara
  private double saturationPressure; // bara
  private String saturationPressureType = "Bubble Point";

  private ConstantMassExpansion cceData;
  private DifferentialLiberation dleData;
  private ConstantVolumeDepletion cvdData;
  private MultiStageSeparatorTest separatorData;
  private SwellingTest swellingData;
  private GOR gorData;
  private ViscositySim viscosityData;
  private DensitySim densityData;
  private MMPCalculator mmpData;
  private SlimTubeSim slimTubeData;
  private SaturationTemperature satTempData;
  private WaxFractionSim waxData;

  private List<LabDataPoint> labCCE = new ArrayList<>();
  private List<LabDataPoint> labDLE = new ArrayList<>();

  /**
   * Lab data point for comparison.
   */
  public static class LabDataPoint {
    private final double pressure;
    private final String property;
    private final double value;
    private final String unit;

    /**
     * Create a lab data point.
     *
     * @param pressure Pressure (bara)
     * @param property Property name (e.g., "Bo", "Rs", "RelVol")
     * @param value Measured value
     * @param unit Unit string
     */
    public LabDataPoint(double pressure, String property, double value, String unit) {
      this.pressure = pressure;
      this.property = property;
      this.value = value;
      this.unit = unit;
    }

    public double getPressure() {
      return pressure;
    }

    public String getProperty() {
      return property;
    }

    public double getValue() {
      return value;
    }

    public String getUnit() {
      return unit;
    }
  }

  /**
   * Constructor for PVTReportGenerator.
   *
   * @param fluid The reservoir fluid
   */
  public PVTReportGenerator(SystemInterface fluid) {
    this.fluid = fluid;
    this.reportDate = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
  }

  /**
   * Set project information.
   *
   * @param projectName Project name
   * @param fluidName Fluid/sample name
   * @return this for chaining
   */
  public PVTReportGenerator setProjectInfo(String projectName, String fluidName) {
    this.projectName = projectName;
    this.fluidName = fluidName;
    return this;
  }

  /**
   * Set lab information.
   *
   * @param labName Laboratory name
   * @param sampleDate Sample date
   * @return this for chaining
   */
  public PVTReportGenerator setLabInfo(String labName, String sampleDate) {
    this.labName = labName;
    this.sampleDate = sampleDate;
    return this;
  }

  /**
   * Set reservoir conditions.
   *
   * @param pressure Reservoir pressure (bara)
   * @param temperatureCelsius Reservoir temperature (°C)
   * @return this for chaining
   */
  public PVTReportGenerator setReservoirConditions(double pressure, double temperatureCelsius) {
    this.reservoirPressure = pressure;
    this.reservoirTemperature = temperatureCelsius + 273.15;
    return this;
  }

  /**
   * Add saturation pressure result.
   *
   * @param satPress Saturation pressure simulation result
   * @return this for chaining
   */
  public PVTReportGenerator addSaturationPressure(SaturationPressure satPress) {
    if (!satPress.isSaturationPointFound()) {
      this.saturationPressure = Double.NaN;
      this.saturationPressureType = "Saturation";
      return this;
    }
    this.saturationPressure = satPress.getSaturationPressure();
    if (satPress.getSaturationPointType() != SaturationPointType.OTHER) {
      boolean isDewPoint = satPress.getSaturationPointType() == SaturationPointType.DEW_POINT;
      this.saturationPressureType = isDewPoint ? "Dew Point" : "Bubble Point";
    }
    return this;
  }

  /**
   * Set saturation pressure directly.
   *
   * @param pressure Saturation pressure (bara)
   * @param isBubblePoint true if bubble point, false if dew point
   * @return this for chaining
   */
  public PVTReportGenerator setSaturationPressure(double pressure, boolean isBubblePoint) {
    this.saturationPressure = pressure;
    this.saturationPressureType = isBubblePoint ? "Bubble Point" : "Dew Point";
    return this;
  }

  /**
   * Add CCE simulation results.
   *
   * @param cce CCE simulation
   * @return this for chaining
   */
  public PVTReportGenerator addCCE(ConstantMassExpansion cce) {
    this.cceData = cce;
    return this;
  }

  /**
   * Add DLE simulation results.
   *
   * @param dle DLE simulation
   * @return this for chaining
   */
  public PVTReportGenerator addDLE(DifferentialLiberation dle) {
    this.dleData = dle;
    return this;
  }

  /**
   * Add CVD simulation results.
   *
   * @param cvd CVD simulation
   * @return this for chaining
   */
  public PVTReportGenerator addCVD(ConstantVolumeDepletion cvd) {
    this.cvdData = cvd;
    return this;
  }

  /**
   * Add separator test results.
   *
   * @param sepTest Separator test simulation
   * @return this for chaining
   */
  public PVTReportGenerator addSeparatorTest(MultiStageSeparatorTest sepTest) {
    this.separatorData = sepTest;
    return this;
  }

  /**
   * Add swelling test results.
   *
   * @param swelling Swelling test simulation
   * @return this for chaining
   */
  public PVTReportGenerator addSwellingTest(SwellingTest swelling) {
    this.swellingData = swelling;
    return this;
  }

  /**
   * Add GOR simulation results.
   *
   * @param gor GOR simulation
   * @return this for chaining
   */
  public PVTReportGenerator addGOR(GOR gor) {
    this.gorData = gor;
    return this;
  }

  /**
   * Add viscosity simulation results.
   *
   * @param viscosity Viscosity simulation
   * @return this for chaining
   */
  public PVTReportGenerator addViscosity(ViscositySim viscosity) {
    this.viscosityData = viscosity;
    return this;
  }

  /**
   * Add density simulation results.
   *
   * @param density Density simulation
   * @return this for chaining
   */
  public PVTReportGenerator addDensity(DensitySim density) {
    this.densityData = density;
    return this;
  }

  /**
   * Add MMP calculation results.
   *
   * @param mmp MMP calculator
   * @return this for chaining
   */
  public PVTReportGenerator addMMP(MMPCalculator mmp) {
    this.mmpData = mmp;
    return this;
  }

  /**
   * Add slim tube simulation results.
   *
   * @param slimTube Slim tube simulation
   * @return this for chaining
   */
  public PVTReportGenerator addSlimTube(SlimTubeSim slimTube) {
    this.slimTubeData = slimTube;
    return this;
  }

  /**
   * Add saturation temperature results.
   *
   * @param satTemp Saturation temperature simulation
   * @return this for chaining
   */
  public PVTReportGenerator addSaturationTemperature(SaturationTemperature satTemp) {
    this.satTempData = satTemp;
    return this;
  }

  /**
   * Add wax fraction simulation results.
   *
   * @param wax Wax fraction simulation
   * @return this for chaining
   */
  public PVTReportGenerator addWaxFraction(WaxFractionSim wax) {
    this.waxData = wax;
    return this;
  }

  /**
   * Add lab CCE data point for comparison.
   *
   * @param pressure Pressure (bara)
   * @param property Property name
   * @param value Measured value
   * @param unit Unit
   * @return this for chaining
   */
  public PVTReportGenerator addLabCCEData(double pressure, String property, double value, String unit) {
    labCCE.add(new LabDataPoint(pressure, property, value, unit));
    return this;
  }

  /**
   * Add lab DLE data point for comparison.
   *
   * @param pressure Pressure (bara)
   * @param property Property name
   * @param value Measured value
   * @param unit Unit
   * @return this for chaining
   */
  public PVTReportGenerator addLabDLEData(double pressure, String property, double value, String unit) {
    labDLE.add(new LabDataPoint(pressure, property, value, unit));
    return this;
  }

  /**
   * Generate report as Markdown text.
   *
   * @return Markdown formatted report
   */
  public String generateMarkdownReport() {
    StringBuilder sb = new StringBuilder();

    // Header
    sb.append("# PVT Study Report\n\n");
    sb.append("## Project Information\n\n");
    sb.append(String.format("| Property | Value |\n"));
    sb.append(String.format("|----------|-------|\n"));
    sb.append(String.format("| Project | %s |\n", projectName));
    sb.append(String.format("| Fluid Name | %s |\n", fluidName));
    if (!labName.isEmpty()) {
      sb.append(String.format("| Laboratory | %s |\n", labName));
    }
    if (!sampleDate.isEmpty()) {
      sb.append(String.format("| Sample Date | %s |\n", sampleDate));
    }
    sb.append(String.format("| Report Date | %s |\n", reportDate));
    sb.append("\n");

    // Reservoir Conditions
    sb.append("## Reservoir Conditions\n\n");
    sb.append(String.format("| Property | Value | Unit |\n"));
    sb.append(String.format("|----------|-------|------|\n"));
    sb.append(String.format("| Reservoir Pressure | %.1f | bara |\n", reservoirPressure));
    sb.append(String.format("| Reservoir Temperature | %.1f | °C |\n", reservoirTemperature - 273.15));
    if (Double.isNaN(saturationPressure)) {
      sb.append("| Saturation Pressure | none between 1 and 1000 | bara |\n");
    } else {
      sb.append(String.format("| %s Pressure | %.2f | bara |\n", saturationPressureType, saturationPressure));
    }
    sb.append("\n");

    // Fluid Composition
    if (fluid != null) {
      sb.append("## Fluid Composition\n\n");
      sb.append(generateCompositionTable());
    }

    // CCE Results
    if (cceData != null) {
      sb.append("## Constant Composition Expansion (CCE)\n\n");
      sb.append(generateCCETable());
    }

    // DLE Results
    if (dleData != null) {
      sb.append("## Differential Liberation Expansion (DLE)\n\n");
      sb.append(generateDLETable());
    }

    // CVD Results
    if (cvdData != null) {
      sb.append("## Constant Volume Depletion (CVD)\n\n");
      sb.append(generateCVDTable());
    }

    // Separator Test
    if (separatorData != null) {
      sb.append("## Separator Test\n\n");
      sb.append(separatorData.generateReport());
      sb.append("\n");
    }

    // Swelling Test Results
    if (swellingData != null) {
      sb.append("## Swelling Test\n\n");
      sb.append(generateSwellingTable());
    }

    // GOR Results
    if (gorData != null) {
      sb.append("## Gas-Oil Ratio (GOR)\n\n");
      sb.append(generateGORTable());
    }

    // Viscosity Results
    if (viscosityData != null) {
      sb.append("## Viscosity\n\n");
      sb.append(generateViscosityTable());
    }

    // Density Results
    if (densityData != null) {
      sb.append("## Density\n\n");
      sb.append(generateDensityTable());
    }

    // MMP Results
    if (mmpData != null) {
      sb.append("## Minimum Miscibility Pressure (MMP)\n\n");
      sb.append(generateMMPTable());
    }

    // Slim Tube Results
    if (slimTubeData != null) {
      sb.append("## Slim Tube Simulation\n\n");
      sb.append(generateSlimTubeTable());
    }

    // Saturation Temperature
    if (satTempData != null) {
      sb.append("## Saturation Temperature\n\n");
      sb.append(generateSaturationTemperatureTable());
    }

    // Wax Fraction Results
    if (waxData != null) {
      sb.append("## Wax Fraction\n\n");
      sb.append(generateWaxTable());
    }

    // Statistics
    sb.append("## Quality Metrics\n\n");
    sb.append(generateStatistics());

    return sb.toString();
  }

  /**
   * Generate composition table.
   */
  private String generateCompositionTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Component | Mole Fraction | MW (g/mol) |\n");
    sb.append("|-----------|--------------|------------|\n");

    for (int i = 0; i < fluid.getPhase(0).getNumberOfComponents(); i++) {
      ComponentInterface comp = fluid.getPhase(0).getComponent(i);
      sb.append(String.format(Locale.US, "| %s | %.6f | %.2f |\n", comp.getComponentName(), comp.getz(),
          comp.getMolarMass() * 1000));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate CCE results table.
   */
  private String generateCCETable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Pressure (bara) | Rel. Volume | Y-Factor | Density (kg/m³) |\n");
    sb.append("|-----------------|-------------|----------|-----------------|\n");

    double[] pressures = cceData.getPressures();
    double[] relVol = cceData.getRelativeVolume();
    double[] yFactor = cceData.getYfactor();
    double[] density = cceData.getDensity();

    for (int i = 0; i < pressures.length; i++) {
      String yStr = (yFactor != null && yFactor[i] > 0) ? String.format("%.4f", yFactor[i]) : "-";
      String densStr = (density != null && density[i] > 0) ? String.format("%.1f", density[i]) : "-";
      sb.append(String.format(Locale.US, "| %.1f | %.4f | %s | %s |\n", pressures[i], relVol[i], yStr, densStr));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate DLE results table.
   */
  private String generateDLETable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Pressure (bara) | Bo (m³/Sm³) | Rs (Sm³/Sm³) | ρ_oil (kg/m³) | Bg |\n");
    sb.append("|-----------------|-------------|--------------|---------------|----|\n");

    double[] pressures = dleData.getPressures();
    double[] bo = dleData.getBo();
    double[] rs = dleData.getRs();
    double[] density = dleData.getOilDensity();
    double[] bg = dleData.getBg();

    for (int i = 0; i < pressures.length; i++) {
      String boStr = (bo != null && i < bo.length) ? String.format("%.4f", bo[i]) : "-";
      String rsStr = (rs != null && i < rs.length) ? String.format("%.1f", rs[i]) : "-";
      String densStr = (density != null && i < density.length) ? String.format("%.1f", density[i]) : "-";
      String bgStr = (bg != null && i < bg.length) ? String.format("%.6f", bg[i]) : "-";
      sb.append(String.format(Locale.US, "| %.1f | %s | %s | %s | %s |\n", pressures[i], boStr, rsStr, densStr, bgStr));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate CVD results table.
   */
  private String generateCVDTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Pressure (bara) | Liquid Vol% | Z (2-phase) | Gas Produced (mol%) |\n");
    sb.append("|-----------------|-------------|-------------|---------------------|\n");

    double[] pressures = cvdData.getPressures();
    double[] liquidVol = cvdData.getLiquidRelativeVolume();
    double[] zFactor = cvdData.getZmix();
    double[] gasProd = cvdData.getCummulativeMolePercDepleted();

    for (int i = 0; i < pressures.length; i++) {
      String liqStr = (liquidVol != null && i < liquidVol.length) ? String.format("%.2f", liquidVol[i]) : "-";
      String zStr = (zFactor != null && i < zFactor.length) ? String.format("%.4f", zFactor[i]) : "-";
      String gasStr = (gasProd != null && i < gasProd.length) ? String.format("%.2f", gasProd[i]) : "-";
      sb.append(String.format(Locale.US, "| %.1f | %s | %s | %s |\n", pressures[i], liqStr, zStr, gasStr));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate statistics section.
   */
  private String generateStatistics() {
    StringBuilder sb = new StringBuilder();

    if (!labCCE.isEmpty() && cceData != null) {
      sb.append("### CCE Comparison with Lab Data\n\n");
      // Calculate AAD for each property
      sb.append("*(Lab data comparison not yet implemented)*\n\n");
    }

    if (!labDLE.isEmpty() && dleData != null) {
      sb.append("### DLE Comparison with Lab Data\n\n");
      sb.append("*(Lab data comparison not yet implemented)*\n\n");
    }

    sb.append("---\n");
    sb.append("*Report generated by NeqSim PVT Report Generator*\n");

    return sb.toString();
  }

  /**
   * Write report to a Writer.
   *
   * @param writer Writer to write to
   * @throws IOException if writing fails
   */
  public void writeReport(Writer writer) throws IOException {
    writer.write(generateMarkdownReport());
    writer.flush();
  }

  /**
   * Generate CSV output for CCE data.
   *
   * @return CSV formatted string
   */
  public String generateCCECSV() {
    if (cceData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Pressure(bara),RelativeVolume,YFactor,Density(kg/m3)\n");

    double[] pressures = cceData.getPressures();
    double[] relVol = cceData.getRelativeVolume();
    double[] yFactor = cceData.getYfactor();
    double[] density = cceData.getDensity();

    for (int i = 0; i < pressures.length; i++) {
      sb.append(String.format(Locale.US, "%.2f,%.6f,%.6f,%.2f\n", pressures[i], relVol[i],
          (yFactor != null && i < yFactor.length) ? yFactor[i] : 0.0,
          (density != null && i < density.length) ? density[i] : 0.0));
    }

    return sb.toString();
  }

  /**
   * Generate CSV output for DLE data.
   *
   * @return CSV formatted string
   */
  public String generateDLECSV() {
    if (dleData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Pressure(bara),Bo(m3/Sm3),Rs(Sm3/Sm3),OilDensity(kg/m3),Bg\n");

    double[] pressures = dleData.getPressures();
    double[] bo = dleData.getBo();
    double[] rs = dleData.getRs();
    double[] density = dleData.getOilDensity();
    double[] bg = dleData.getBg();

    for (int i = 0; i < pressures.length; i++) {
      sb.append(String.format(Locale.US, "%.2f,%.6f,%.2f,%.2f,%.8f\n", pressures[i],
          (bo != null && i < bo.length) ? bo[i] : 0.0, (rs != null && i < rs.length) ? rs[i] : 0.0,
          (density != null && i < density.length) ? density[i] : 0.0, (bg != null && i < bg.length) ? bg[i] : 0.0));
    }

    return sb.toString();
  }

  /**
   * Generate swelling test results table.
   *
   * @return Markdown formatted table string
   */
  private String generateSwellingTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Gas Injected (mol%) | Pressure (bara) | Relative Oil Volume |\n");
    sb.append("|---------------------|-----------------|---------------------|\n");

    double[] pressures = swellingData.getPressures();
    double[] relVol = swellingData.getRelativeOilVolume();

    for (int i = 0; i < pressures.length; i++) {
      String relVolStr = (relVol != null && i < relVol.length) ? String.format("%.4f", relVol[i]) : "-";
      sb.append(String.format(Locale.US, "| - | %.1f | %s |\n", pressures[i], relVolStr));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate GOR results table.
   *
   * @return Markdown formatted table string
   */
  private String generateGORTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Pressure (bara) | GOR (Sm³/Sm³) | Bo (m³/Sm³) |\n");
    sb.append("|-----------------|---------------|-------------|\n");

    double[] pressures = gorData.getPressures();
    double[] gor = gorData.getGOR();
    double[] bo = gorData.getBofactor();
    if (gor == null || bo == null || pressures.length != gor.length) {
      return sb.append("\nNo results: the GOR simulation has not been run for its present pressures.\n\n").toString();
    }

    for (int i = 0; i < gor.length; i++) {
      // A point without oil has no GOR and no Bo. A dash can not be mistaken for a result, as zero can.
      String gorText = Double.isFinite(gor[i]) ? String.format(Locale.US, "%.1f", gor[i]) : "-";
      String boText = Double.isFinite(bo[i]) ? String.format(Locale.US, "%.4f", bo[i]) : "-";
      sb.append(String.format(Locale.US, "| %.1f | %s | %s |\n", pressures[i], gorText, boText));
    }
    sb.append("\nGOR is the gas that the oil at each pressure gives off in one step to 15 °C and 1.01325 bara, "
        + "without the free gas at that pressure. Bo uses the same stock-tank oil. \"-\" means no oil.\n");
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate viscosity results table.
   *
   * @return Markdown formatted table string
   */
  private String generateViscosityTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Point | Gas Viscosity (cP) | Oil Viscosity (cP) | Aqueous Viscosity (cP) |\n");
    sb.append("|-------|--------------------|--------------------|------------------------|\n");

    double[] gasVisc = viscosityData.getGasViscosity();
    double[] oilVisc = viscosityData.getOilViscosity();
    double[] aqVisc = viscosityData.getAqueousViscosity();

    int len = gasVisc != null ? gasVisc.length : (oilVisc != null ? oilVisc.length : 0);

    for (int i = 0; i < len; i++) {
      String gasStr = (gasVisc != null && i < gasVisc.length && gasVisc[i] > 0)
          ? String.format("%.6f", gasVisc[i] * 1000)
          : "-"; // Convert Pa.s to cP
      String oilStr = (oilVisc != null && i < oilVisc.length && oilVisc[i] > 0)
          ? String.format("%.4f", oilVisc[i] * 1000)
          : "-";
      String aqStr = (aqVisc != null && i < aqVisc.length && aqVisc[i] > 0) ? String.format("%.4f", aqVisc[i] * 1000)
          : "-";
      sb.append(String.format(Locale.US, "| %d | %s | %s | %s |\n", i + 1, gasStr, oilStr, aqStr));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate density results table.
   *
   * @return Markdown formatted table string
   */
  private String generateDensityTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Point | Gas Density (kg/m³) | Oil Density (kg/m³) | Aqueous Density (kg/m³) |\n");
    sb.append("|-------|---------------------|---------------------|-------------------------|\n");

    double[] gasDens = densityData.getGasDensity();
    double[] oilDens = densityData.getOilDensity();
    double[] aqDens = densityData.getAqueousDensity();

    int len = gasDens != null ? gasDens.length : (oilDens != null ? oilDens.length : 0);

    for (int i = 0; i < len; i++) {
      String gasStr = (gasDens != null && i < gasDens.length && gasDens[i] > 0) ? String.format("%.2f", gasDens[i])
          : "-";
      String oilStr = (oilDens != null && i < oilDens.length && oilDens[i] > 0) ? String.format("%.2f", oilDens[i])
          : "-";
      String aqStr = (aqDens != null && i < aqDens.length && aqDens[i] > 0) ? String.format("%.2f", aqDens[i]) : "-";
      sb.append(String.format(Locale.US, "| %d | %s | %s | %s |\n", i + 1, gasStr, oilStr, aqStr));
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate MMP results table.
   *
   * @return Markdown formatted table string
   */
  private String generateMMPTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Property | Value | Unit |\n");
    sb.append("|----------|-------|------|\n");
    sb.append(String.format(Locale.US, "| MMP | %.1f | bara |\n", mmpData.getMMP()));
    sb.append(String.format("| Miscibility Mechanism | %s | - |\n", mmpData.getMiscibilityMechanism()));
    sb.append("\n");

    double[] pressures = mmpData.getPressures();
    double[] recoveries = mmpData.getRecoveries();

    if (pressures != null && recoveries != null) {
      sb.append("### Recovery Curve\n\n");
      sb.append("| Pressure (bara) | Recovery (%) |\n");
      sb.append("|-----------------|---------------|\n");

      for (int i = 0; i < pressures.length; i++) {
        sb.append(String.format(Locale.US, "| %.1f | %.1f |\n", pressures[i], recoveries[i] * 100));
      }
      sb.append("\n");
    }

    return sb.toString();
  }

  /**
   * Generate slim tube simulation results table.
   *
   * @return Markdown formatted table string
   */
  private String generateSlimTubeTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Property | Value |\n");
    sb.append("|----------|-------|\n");
    sb.append(String.format("| Number of Nodes | %d |\n", slimTubeData.getNumberOfSlimTubeNodes()));
    sb.append(String.format(Locale.US, "| Temperature | %.1f °C |\n", slimTubeData.getTemperature() - 273.15));
    sb.append(String.format(Locale.US, "| Pressure | %.1f bara |\n", slimTubeData.getPressure()));
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate saturation temperature results table.
   *
   * @return Markdown formatted table string
   */
  private String generateSaturationTemperatureTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Property | Value | Unit |\n");
    sb.append("|----------|-------|------|\n");
    sb.append(String.format(Locale.US, "| Saturation Temperature | %.2f | °C |\n",
        satTempData.getThermoSystem().getTemperature() - 273.15));
    sb.append(String.format(Locale.US, "| At Pressure | %.1f | bara |\n", satTempData.getThermoSystem().getPressure()));
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate wax fraction results table.
   *
   * @return Markdown formatted table string
   */
  private String generateWaxTable() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Point | Wax Fraction (wt%) |\n");
    sb.append("|-------|--------------------|\n");

    double[] waxFrac = waxData.getWaxFraction();

    if (waxFrac != null) {
      for (int i = 0; i < waxFrac.length; i++) {
        String waxStr = String.format("%.2f", waxFrac[i] * 100);
        sb.append(String.format(Locale.US, "| %d | %s |\n", i + 1, waxStr));
      }
    }
    sb.append("\n");
    return sb.toString();
  }

  /**
   * Generate CSV output for viscosity data.
   *
   * @return CSV formatted string
   */
  public String generateViscosityCSV() {
    if (viscosityData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Point,GasViscosity(cP),OilViscosity(cP),AqueousViscosity(cP)\n");

    double[] gasVisc = viscosityData.getGasViscosity();
    double[] oilVisc = viscosityData.getOilViscosity();
    double[] aqVisc = viscosityData.getAqueousViscosity();

    int len = gasVisc != null ? gasVisc.length : (oilVisc != null ? oilVisc.length : 0);

    for (int i = 0; i < len; i++) {
      sb.append(String.format(Locale.US, "%d,%.6f,%.6f,%.6f\n", i + 1,
          (gasVisc != null && i < gasVisc.length) ? gasVisc[i] * 1000 : 0.0,
          (oilVisc != null && i < oilVisc.length) ? oilVisc[i] * 1000 : 0.0,
          (aqVisc != null && i < aqVisc.length) ? aqVisc[i] * 1000 : 0.0));
    }

    return sb.toString();
  }

  /**
   * Generate CSV output for density data.
   *
   * @return CSV formatted string
   */
  public String generateDensityCSV() {
    if (densityData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Point,GasDensity(kg/m3),OilDensity(kg/m3),AqueousDensity(kg/m3)\n");

    double[] gasDens = densityData.getGasDensity();
    double[] oilDens = densityData.getOilDensity();
    double[] aqDens = densityData.getAqueousDensity();

    int len = gasDens != null ? gasDens.length : (oilDens != null ? oilDens.length : 0);

    for (int i = 0; i < len; i++) {
      sb.append(String.format(Locale.US, "%d,%.2f,%.2f,%.2f\n", i + 1,
          (gasDens != null && i < gasDens.length) ? gasDens[i] : 0.0,
          (oilDens != null && i < oilDens.length) ? oilDens[i] : 0.0,
          (aqDens != null && i < aqDens.length) ? aqDens[i] : 0.0));
    }

    return sb.toString();
  }

  /**
   * Generate CSV output for wax data.
   *
   * @return CSV formatted string
   */
  public String generateWaxCSV() {
    if (waxData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Point,WaxFraction(wt%)\n");

    double[] waxFrac = waxData.getWaxFraction();

    if (waxFrac != null) {
      for (int i = 0; i < waxFrac.length; i++) {
        sb.append(String.format(Locale.US, "%d,%.4f\n", i + 1, waxFrac[i] * 100));
      }
    }

    return sb.toString();
  }

  /**
   * Generate CSV output for swelling test data.
   *
   * @return CSV formatted string
   */
  public String generateSwellingCSV() {
    if (swellingData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Pressure(bara),RelativeOilVolume\n");

    double[] pressures = swellingData.getPressures();
    double[] relVol = swellingData.getRelativeOilVolume();

    if (pressures != null && relVol != null) {
      int len = Math.min(pressures.length, relVol.length);
      for (int i = 0; i < len; i++) {
        sb.append(String.format(Locale.US, "%.2f,%.4f\n", pressures[i], relVol[i]));
      }
    }

    return sb.toString();
  }

  /**
   * Generate CSV output for GOR data. A point without oil has NaN for GOR and Bo.
   *
   * @return CSV formatted string
   */
  public String generateGORCSV() {
    if (gorData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Point,GOR(Sm3/Sm3),Bo(m3/Sm3)\n");

    double[] gor = gorData.getGOR();
    double[] bo = gorData.getBofactor();

    if (gor != null) {
      for (int i = 0; i < gor.length; i++) {
        double boVal = (bo != null && i < bo.length) ? bo[i] : Double.NaN;
        sb.append(String.format(Locale.US, "%d,%.2f,%.4f\n", i + 1, gor[i], boVal));
      }
    }

    return sb.toString();
  }

  /**
   * Generate CSV output for MMP data.
   *
   * @return CSV formatted string
   */
  public String generateMMPCSV() {
    if (mmpData == null) {
      return "";
    }

    StringBuilder sb = new StringBuilder();
    sb.append("Pressure(bara),Recovery(%)\n");

    double[] pressures = mmpData.getPressures();
    double[] recoveries = mmpData.getRecoveries();

    if (pressures != null && recoveries != null) {
      int len = Math.min(pressures.length, recoveries.length);
      for (int i = 0; i < len; i++) {
        sb.append(String.format(Locale.US, "%.1f,%.2f\n", pressures[i], recoveries[i] * 100));
      }
    }

    // Add MMP value at the end
    sb.append(String.format(Locale.US, "\nMMP(bara),%.1f\n", mmpData.getMMP()));

    return sb.toString();
  }

  /**
   * Generate lab data comparison section with AAD and ARE statistics.
   *
   * @return Markdown formatted comparison report
   */
  public String generateLabComparison() {
    StringBuilder sb = new StringBuilder();
    sb.append("## Lab Data Comparison\n\n");

    // CCE Comparison
    if (!labCCE.isEmpty() && cceData != null) {
      sb.append("### CCE Comparison\n\n");
      sb.append(generateCCEComparison());
    }

    // DLE Comparison
    if (!labDLE.isEmpty() && dleData != null) {
      sb.append("### DLE Comparison\n\n");
      sb.append(generateDLEComparison());
    }

    return sb.toString();
  }

  /**
   * Generate CCE comparison with lab data.
   *
   * @return Markdown formatted table with AAD/ARE
   */
  private String generateCCEComparison() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Pressure (bara) | Property | Lab Value | Sim Value | Deviation (%) |\n");
    sb.append("|-----------------|----------|-----------|-----------|---------------|\n");

    double sumAbsDev = 0.0;
    double sumRelDev = 0.0;
    int count = 0;

    double[] simPressures = cceData.getPressures();
    double[] simRelVol = cceData.getRelativeVolume();

    for (LabDataPoint lab : labCCE) {
      double simValue = interpolate(simPressures, simRelVol, lab.getPressure());
      if (!Double.isNaN(simValue) && lab.getProperty().equalsIgnoreCase("RelVol")) {
        double dev = Math.abs(simValue - lab.getValue()) / lab.getValue() * 100;
        sb.append(String.format(Locale.US, "| %.1f | %s | %.4f | %.4f | %.2f |\n", lab.getPressure(), lab.getProperty(),
            lab.getValue(), simValue, dev));
        sumAbsDev += Math.abs(simValue - lab.getValue());
        sumRelDev += dev;
        count++;
      }
    }

    if (count > 0) {
      double aad = sumAbsDev / count;
      double are = sumRelDev / count;
      sb.append("\n");
      sb.append(String.format(Locale.US, "**AAD (Average Absolute Deviation):** %.4f\n", aad));
      sb.append(String.format(Locale.US, "**ARE (Average Relative Error):** %.2f%%\n\n", are));
    }

    return sb.toString();
  }

  /**
   * Generate DLE comparison with lab data.
   *
   * @return Markdown formatted table with AAD/ARE
   */
  private String generateDLEComparison() {
    StringBuilder sb = new StringBuilder();
    sb.append("| Pressure (bara) | Property | Lab Value | Sim Value | Deviation (%) |\n");
    sb.append("|-----------------|----------|-----------|-----------|---------------|\n");

    double sumAbsDev = 0.0;
    double sumRelDev = 0.0;
    int count = 0;

    double[] simPressures = dleData.getPressures();
    double[] simBo = dleData.getBo();
    double[] simRs = dleData.getRs();

    for (LabDataPoint lab : labDLE) {
      double simValue = Double.NaN;
      if (lab.getProperty().equalsIgnoreCase("Bo")) {
        simValue = interpolate(simPressures, simBo, lab.getPressure());
      } else if (lab.getProperty().equalsIgnoreCase("Rs")) {
        simValue = interpolate(simPressures, simRs, lab.getPressure());
      }

      if (!Double.isNaN(simValue)) {
        double dev = Math.abs(simValue - lab.getValue()) / Math.abs(lab.getValue()) * 100;
        sb.append(String.format(Locale.US, "| %.1f | %s | %.4f | %.4f | %.2f |\n", lab.getPressure(), lab.getProperty(),
            lab.getValue(), simValue, dev));
        sumAbsDev += Math.abs(simValue - lab.getValue());
        sumRelDev += dev;
        count++;
      }
    }

    if (count > 0) {
      double aad = sumAbsDev / count;
      double are = sumRelDev / count;
      sb.append("\n");
      sb.append(String.format(Locale.US, "**AAD (Average Absolute Deviation):** %.4f\n", aad));
      sb.append(String.format(Locale.US, "**ARE (Average Relative Error):** %.2f%%\n\n", are));
    }

    return sb.toString();
  }

  /**
   * Linear interpolation helper.
   *
   * @param x X values (must be sorted)
   * @param y Y values
   * @param xi X value to interpolate at
   * @return Interpolated y value, or NaN if out of range
   */
  private double interpolate(double[] x, double[] y, double xi) {
    if (x == null || y == null || x.length == 0 || x.length != y.length) {
      return Double.NaN;
    }

    // Find bracketing indices
    for (int i = 0; i < x.length - 1; i++) {
      if ((x[i] <= xi && xi <= x[i + 1]) || (x[i] >= xi && xi >= x[i + 1])) {
        double t = (xi - x[i]) / (x[i + 1] - x[i]);
        return y[i] + t * (y[i + 1] - y[i]);
      }
    }

    // Exact match at endpoints
    if (Math.abs(x[0] - xi) < 1e-6) {
      return y[0];
    }
    if (Math.abs(x[x.length - 1] - xi) < 1e-6) {
      return y[y.length - 1];
    }

    return Double.NaN;
  }
}
