/*
 * Component.java
 *
 * Created on 8. april 2000, 23:28
 */

package neqsim.thermo.component;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import neqsim.thermo.ThermodynamicConstantsInterface;
import neqsim.thermo.ThermodynamicModelSettings;
import neqsim.thermo.atomelement.Element;
import neqsim.thermo.component.attractiveeosterm.AttractiveTermInterface;
import neqsim.thermo.phase.PhaseInterface;
import neqsim.util.database.NeqSimDataBase;
import neqsim.util.unit.PressureUnit;
import neqsim.util.unit.TemperatureUnit;

/**
 * Abstract Component class.
 *
 * @author Even Solbraa
 */
public abstract class Component implements ComponentInterface {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(Component.class);
  /** Conversion factor from mmHg to bar. */
  private static final double MMHG_TO_BAR = 1.0 / 750.061683;

  double[] surfTensInfluenceParam = {0.28367, -0.05164, -0.81594, 1.06810, -1.1147};
  /** Index number of Component in database. */
  protected int index;
  /** Index number of Component in Phase object component array. */
  protected int componentNumber;
  /** Name of component. */
  protected String componentName = "default";

  // TODO: what does "HC", "inert" and "Component" mean?
  /**
   * Type of component. Can be "normal", "TBP", "plus", "ion", but what does "HC", "inert" and "Component?" do?
   */
  private String componentType = "Component";

  /** Mole fraction of Component in System. */
  protected double z;
  /** Mole fraction of Component in Phase. */
  protected double x = 0;
  /**
   * Number of moles of Component in System. Ideally <code>numberOfMoles = totalNumberOfMoles * z</code>.
   */
  protected double numberOfMoles = 0.0;
  /**
   * Number of moles of Component in Phase. Ideally <code>totalNumberOfMoles * x * beta</code>.
   */
  protected double numberOfMolesInPhase = 0.0;
  protected double K;

  protected int attractiveTermNumber = 0;
  protected int numberOfAssociationSites = 0;
  protected double associationVolume = 0.0;
  protected double associationEnergy = 0.0;
  protected double aCPA = 0.0;
  protected double bCPA = 0.0;
  protected double mCPA = 0.0;
  protected double srkacentricFactor = 0.0;
  // TODO: what are the available options here? Can also see solute
  protected String referenceStateType = "solvent";
  protected String associationScheme = "0";
  protected String antoineLiqVapPresType = null;
  // Keep the original fields authoritative for custom components and old serialized fluids.
  private transient String loadedAntoineLabel;
  private transient double loadedAntoineExponent;
  private transient AntoineForm loadedAntoineForm;
  private String formulae = "";
  private String CASnumber = "";
  protected Element elements = null;

  protected boolean isTBPfraction = false;
  protected boolean isPlusFraction = false;
  protected boolean isNormalComponent = true;
  protected boolean isIon = false;

  private boolean isHydrateFormer = false;
  private boolean waxFormer = false;
  protected double qPure = 0;
  protected double voli = 1.0;
  protected int calcActivity = 1;
  /** Check for solid phase and do solid phase calculations. */
  protected boolean solidCheck = false;
  protected double dqPuredT = 0;
  protected double dqPuredTdT = 0;
  private double racketZCPA = 0;
  private double criticalCompressibilityFactor = 0.0;
  private double volumeCorrectionConst = 0.0;
  private Double volumeCorrection = null;
  private double volumeCorrectionT = 0.0;
  private double volumeCorrectionT_CPA = 0.0;
  protected double criticalPressure;
  protected double criticalTemperature;
  protected double molarMass;
  protected double acentricFactor;
  protected double normalLiquidDensity = 0;
  protected double fugacityCoefficient;
  protected double debyeDipoleMoment = 0;
  protected double viscosityCorrectionFactor = 0;
  protected double criticalVolume = 0;
  private double costaldCharacteristicVolume = 0.0;
  protected double racketZ = 0;
  protected double gibbsEnergyOfFormation = 0;
  protected double criticalViscosity = 0.0;
  protected double referencePotential = 0;
  protected double viscosityFrictionK = 1.0;
  protected int liquidViscosityModel = 0;
  protected int ionicCharge = 0;
  private double referenceEnthalpy = 0.0;
  protected double parachorParameter = 0.0;
  protected double normalBoilingPoint = 0;
  protected double sphericalCoreRadius = 0.384;
  protected double standardDensity = 0;
  protected double AntoineASolid = 0.0;
  protected double AntoineBSolid = 0.0;
  protected double AntoineCSolid = 0.0;
  protected double[] liquidViscosityParameter = new double[4];
  protected double[] liquidConductivityParameter = new double[3];
  protected double[] henryCoefParameter = new double[4];
  protected double[] dielectricParameter = new double[5];
  protected double[] schwartzentruberParams = new double[3];
  protected double[] matiascopemanParams = new double[3];
  protected double[] matiascopemanParamsPR = new double[3];
  protected double[] TwuCoonParams = new double[3];
  protected double[] matiascopemanSolidParams = new double[3];
  protected double[] matiascopemanParamsUMRPRU = new double[5];
  protected double[] matiascopemanParamsUMRCPA = new double[5];
  /** Dedicated UMR-CPA energy parameter a0 [bar*L^2/mol^2] (Tasios et al. 2025). */
  protected double umrCpaA0 = 0.0;
  /** Dedicated UMR-CPA co-volume b [L/mol] (Tasios et al. 2025). */
  protected double umrCpaB = 0.0;
  /** Dedicated UMR-CPA association energy [bar*L/mol] (Tasios et al. 2025). */
  protected double umrCpaAssociationEnergy = 0.0;
  /** Dedicated UMR-CPA association volume (dimensionless beta) (Tasios et al. 2025). */
  protected double umrCpaAssociationVolume = 0.0;
  /** Flag (1 = use dedicated UMR-CPA associating parameters) (Tasios et al. 2025). */
  protected int umrCpaAssociating = 0;
  /**
   * Dedicated UMR-CPA Rackett Z used by the PR-based Peneloux volume translation (Tasios et al. 2025). Kept separate
   * from the SRK-CPA {@code racketZCPA} because the Peneloux shift constants differ between the PR and SRK
   * volume-translation relations.
   */
  protected double umrCpaRacketZ = 0.0;
  /**
   * Dedicated UMR-CPA temperature-dependent volume-correction term [1/K] used together with {@code umrCpaRacketZ}
   * (Tasios et al. 2025).
   */
  protected double umrCpaVolumeCorrectionT = 0.0;
  protected double lennardJonesMolecularDiameter = 0;
  protected double lennardJonesEnergyParameter = 0;
  protected double stokesCationicDiameter = 0;
  protected double paulingAnionicDiameter = 0;

  private int orginalNumberOfAssociationSites = 0;

  /* Derivative of fugacity wrt temperature */
  protected double dfugdt = 0.1;
  /* Derivative of fugacity wrt pressure */
  protected double dfugdp = 0.1;
  /* Derivative of fugacity wrt mole fraction (of each ) */
  protected double[] dfugdn = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];
  /* Derivative of fugacity wrt temperature */
  protected double[] dfugdx = new double[ThermodynamicModelSettings.MAX_NUMBER_OF_COMPONENTS];

  // Parameters for Antoine equation
  double AntoineA = 0;
  double AntoineB = 0;
  double AntoineC = 0;
  double AntoineD = 0;
  double AntoineE = 0;

  private double CpA = 100.0;
  private double CpB = 0;
  private double CpC = 0;
  private double CpD = 0;
  private double CpE = 0;
  private double[] CpSolid = new double[5];
  private double[] CpLiquid = new double[5];
  private double heatOfFusion = 0.0;

  double triplePointDensity = 10.0;
  double triplePointPressure = 0.0;
  private double triplePointTemperature = 1000.0;
  double meltingPointTemperature = 110.0;

  private double idealGasEnthalpyOfFormation = 0.0;
  /** Provenance of a reviewed ideal-gas formation enthalpy at 298.15 K; null means unavailable. */
  private String formationEnthalpySource;
  /** Opt-in formation reference; old serialized components retain the legacy sensible reference. */
  private boolean useIdealGasEnthalpyOfFormation;

  double idealGasGibbsEnergyOfFormation = 0.0;
  double idealGasAbsoluteEntropy = 0.0;

  double Hsub = 0.0;
  double[] solidDensityCoefs = new double[5];
  double[] liquidDensityCoefs = new double[5];
  double[] heatOfVaporizationCoefs = new double[5];
  protected double mSAFTi = 0;
  protected double sigmaSAFTi = 0;
  protected double epsikSAFT = 0;
  protected double lambdaRSAFTVRMie = 12.0;
  protected double lambdaASAFTVRMie = 6.0;
  protected double mSAFTVRMie = 0;
  protected double sigmaSAFTVRMie = 0;
  protected double epsikSAFTVRMie = 0;
  private double associationVolumeSAFT;
  private double associationEnergySAFT = 0;
  private double associationEnergySAFTVRMie = 0;
  /**
   * SAFT-VR Mie bond volume K_HB in m^3 (Lafitte 2013 Eq. 39). For water: 101.69 Angstrom^3 = 1.0169e-28 m^3. If zero,
   * falls back to kappa * sigma^3 (PC-SAFT convention).
   */
  private double associationVolumeSAFTVRMie = 0;

  /**
   * Constructor for Component.
   *
   * @param number a int. Not used.
   * @param TC Critical temperature [K]
   * @param PC Critical pressure [bara]
   * @param M Molar mass
   * @param a Acentric factor
   * @param moles Total number of moles of component.
   */
  public Component(int number, double TC, double PC, double M, double a, double moles) {
    criticalPressure = PC;
    criticalTemperature = TC;
    molarMass = M;
    acentricFactor = a;
    numberOfMoles = moles;
  }

  /**
   * Constructor for Component.
   *
   * @param name Name of component.
   * @param moles Total number of moles of component.
   * @param molesInPhase Number of moles in phase.
   * @param compIndex Index number of component in phase object component array.
   */
  public Component(String name, double moles, double molesInPhase, int compIndex) {
    createComponent(name, moles, molesInPhase, compIndex);
  }

  /** {@inheritDoc} */
  @Override
  public void createComponent(String name, double moles, double molesInPhase, int compIndex) {
    if (name == null) {
      throw new RuntimeException(
          new neqsim.util.exception.InvalidInputException(this, "createComponent", "name", "can not be null"));
    }
    if (name.trim().isEmpty()) {
      throw new RuntimeException(
          new neqsim.util.exception.InvalidInputException(this, "createComponent", "name", "can not be empty"));
    }
    name = ComponentInterface.getComponentNameFromAlias(name);
    componentName = name;
    numberOfMoles = moles;
    numberOfMolesInPhase = molesInPhase;
    java.sql.ResultSet dataSet = null;
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
      if (!name.equals("default")) {
        // Only the first match is used, so H2 can stop scanning once it finds one.
        database.getStatement().setMaxRows(1);
        try {
          if (NeqSimDataBase.createTemporaryTables()) {
            dataSet = database.getResultSet(("SELECT * FROM comptemp WHERE name='" + name + "'"));
          } else {
            dataSet = database.getResultSet(("SELECT * FROM comp WHERE name='" + name + "'"));
          }
          dataSet.next();
          dataSet.getString("ID");
          // if(dataSet.isAfterLast()) dataSet.next();
        } catch (Exception ex) {
          try {
            dataSet.close();
            // logger.info("no parameters in tempcomp -- trying comp.. " +
            // name);
            dataSet = database.getResultSet(("SELECT * FROM comp WHERE name='" + name + "'"));
            if (!dataSet.next()) {
              if (name.contains("_PC")) {
                dataSet.close();
                dataSet = database.getResultSet("SELECT * FROM comp WHERE name='default'");
                if (!dataSet.next()) {
                  throw new RuntimeException("Default component not found in database");
                }
              } else {
                throw new RuntimeException("Component " + name + " not found in comp database table");
              }
            }
          } catch (Exception e2) {
            if (name.contains("_PC")) {
              try {
                dataSet.close();
              } catch (Exception ignored) {
              }
              dataSet = database.getResultSet("SELECT * FROM comp WHERE name='default'");
              dataSet.next();
            } else {
              throw new RuntimeException(e2);
            }
          }
        }

        setComponentType(dataSet.getString("comptype"));
        setCASnumber(dataSet.getString("CASnumber"));
        index = Integer.parseInt(dataSet.getString("compindex"));
        setFormulae(dataSet.getString("FORMULA").trim()); // C
        molarMass = Double.parseDouble(dataSet.getString("molarmass")) / 1000.0; // D
        normalLiquidDensity = Double.parseDouble(dataSet.getString("liqdens")); // E
        criticalTemperature = (Double.parseDouble(dataSet.getString("TC")) + 273.15); // F
        criticalPressure = Double.parseDouble(dataSet.getString("PC")); // G
        acentricFactor = Double.parseDouble(dataSet.getString("acsfact")); // J
        criticalVolume = Double.parseDouble(dataSet.getString("critvol"));
        criticalCompressibilityFactor = criticalPressure * criticalVolume / ThermodynamicConstantsInterface.R
            / criticalTemperature / 10.0;
        referenceEnthalpy = Double.parseDouble(dataSet.getString("Href"));
        setCpA(dataSet.getDouble("CPA")); // R //S
        setCpB(dataSet.getDouble("CPB")); // S
        setCpC(dataSet.getDouble("CPC")); // T
        setCpD(dataSet.getDouble("CPD"));
        setCpE(dataSet.getDouble("CPE"));

        CpSolid[0] = Double.parseDouble(dataSet.getString("CPsolid1"));
        CpSolid[1] = Double.parseDouble(dataSet.getString("CPsolid2"));
        CpSolid[2] = Double.parseDouble(dataSet.getString("CPsolid3"));
        CpSolid[3] = Double.parseDouble(dataSet.getString("CPsolid4"));
        CpSolid[4] = Double.parseDouble(dataSet.getString("CPsolid5"));

        CpLiquid[0] = Double.parseDouble(dataSet.getString("CPliquid1"));
        CpLiquid[1] = Double.parseDouble(dataSet.getString("CPliquid2"));
        CpLiquid[2] = Double.parseDouble(dataSet.getString("CPliquid3"));
        CpLiquid[3] = Double.parseDouble(dataSet.getString("CPliquid4"));
        CpLiquid[4] = Double.parseDouble(dataSet.getString("CPliquid5"));

        antoineLiqVapPresType = dataSet.getString("AntoineVapPresLiqType");
        AntoineA = Double.parseDouble(dataSet.getString("ANTOINEA")); // AY
        AntoineB = Double.parseDouble(dataSet.getString("ANTOINEB")); // AZ
        AntoineC = Double.parseDouble(dataSet.getString("ANTOINEC")); // AX
        AntoineD = Double.parseDouble(dataSet.getString("ANTOINED"));
        AntoineE = Double.parseDouble(dataSet.getString("ANTOINEE"));
        loadedAntoineLabel = antoineLiqVapPresType;
        loadedAntoineExponent = AntoineE;
        loadedAntoineForm = AntoineForm.fromRecord(loadedAntoineLabel, loadedAntoineExponent);
        normalBoilingPoint = Double.parseDouble(dataSet.getString("normboil")) + 273.15;

        AntoineASolid = Double.parseDouble(dataSet.getString("ANTOINESolidA"));
        AntoineBSolid = Double.parseDouble(dataSet.getString("ANTOINESolidB"));
        AntoineCSolid = Double.parseDouble(dataSet.getString("ANTOINESolidC"));

        debyeDipoleMoment = Double.parseDouble(dataSet.getString("dipolemoment"));

        standardDensity = Double.parseDouble(dataSet.getString("stddens"));
        viscosityCorrectionFactor = Double.parseDouble(dataSet.getString("viscfact")); // BC
        racketZ = Double.parseDouble(dataSet.getString("racketZ")); // BE
        lennardJonesMolecularDiameter = Double.parseDouble(dataSet.getString("LJdiameter")); // BF
        lennardJonesEnergyParameter = Double.parseDouble(dataSet.getString("LJeps"));
        sphericalCoreRadius = Double.parseDouble(dataSet.getString("SphericalCoreRadius"));
        liquidViscosityModel = Integer.parseInt(dataSet.getString("liqviscmodel"));
        liquidViscosityParameter[0] = Double.parseDouble(dataSet.getString("liqvisc1"));
        liquidViscosityParameter[1] = Double.parseDouble(dataSet.getString("liqvisc2"));
        liquidViscosityParameter[2] = Double.parseDouble(dataSet.getString("liqvisc3"));
        liquidViscosityParameter[3] = Double.parseDouble(dataSet.getString("liqvisc4"));

        gibbsEnergyOfFormation = Double.parseDouble(dataSet.getString("gibbsEnergyOfFormation"));
        dielectricParameter[0] = Double.parseDouble(dataSet.getString("dielectricParameter1"));
        dielectricParameter[1] = Double.parseDouble(dataSet.getString("dielectricParameter2"));
        dielectricParameter[2] = Double.parseDouble(dataSet.getString("dielectricParameter3"));
        dielectricParameter[3] = Double.parseDouble(dataSet.getString("dielectricParameter4"));
        dielectricParameter[4] = Double.parseDouble(dataSet.getString("dielectricParameter5"));

        ionicCharge = Integer.parseInt(dataSet.getString("ionicCharge"));

        referenceStateType = dataSet.getString("referenceStateType").trim();
        henryCoefParameter[0] = Double.parseDouble(dataSet.getString("HenryCoef1"));
        henryCoefParameter[1] = Double.parseDouble(dataSet.getString("HenryCoef2"));
        henryCoefParameter[2] = Double.parseDouble(dataSet.getString("HenryCoef3"));
        henryCoefParameter[3] = Double.parseDouble(dataSet.getString("HenryCoef4"));

        schwartzentruberParams[0] = Double.parseDouble(dataSet.getString("schwartzentruber1"));
        schwartzentruberParams[1] = Double.parseDouble(dataSet.getString("schwartzentruber2"));
        schwartzentruberParams[2] = Double.parseDouble(dataSet.getString("schwartzentruber3"));

        matiascopemanParams[0] = Double.parseDouble(dataSet.getString("MC1"));
        matiascopemanParams[1] = Double.parseDouble(dataSet.getString("MC2"));
        matiascopemanParams[2] = Double.parseDouble(dataSet.getString("MC3"));

        matiascopemanParamsPR[0] = Double.parseDouble(dataSet.getString("MCPR1"));
        matiascopemanParamsPR[1] = Double.parseDouble(dataSet.getString("MCPR2"));
        matiascopemanParamsPR[2] = Double.parseDouble(dataSet.getString("MCPR3"));

        matiascopemanParamsUMRPRU[0] = Double.parseDouble(dataSet.getString("MCPR1"));
        matiascopemanParamsUMRPRU[1] = Double.parseDouble(dataSet.getString("MCPR2"));
        matiascopemanParamsUMRPRU[2] = Double.parseDouble(dataSet.getString("MCPR3"));
        matiascopemanParamsUMRPRU[3] = 0.0;
        matiascopemanParamsUMRPRU[4] = 0.0;

        // Five-parameter Mathias-Copeman coefficients for the UMR-CPA model
        // (Tasios et al., Fluid Phase Equilibria 2025, doi:10.1016/j.fluid.2024.114241).
        // These are stored in dedicated columns so that the UMR-CPA fit is kept separate from
        // the UMR-PRU MCPR1..MCPR3 columns. Wrapped in a guard because not every component
        // database CSV provides these columns.
        try {
          matiascopemanParamsUMRCPA[0] = Double.parseDouble(dataSet.getString("UMRCPA_MC1"));
          matiascopemanParamsUMRCPA[1] = Double.parseDouble(dataSet.getString("UMRCPA_MC2"));
          matiascopemanParamsUMRCPA[2] = Double.parseDouble(dataSet.getString("UMRCPA_MC3"));
          matiascopemanParamsUMRCPA[3] = Double.parseDouble(dataSet.getString("UMRCPA_MC4"));
          matiascopemanParamsUMRCPA[4] = Double.parseDouble(dataSet.getString("UMRCPA_MC5"));
        } catch (Exception umrcpaMcEx) {
          matiascopemanParamsUMRCPA[0] = 0.0;
          matiascopemanParamsUMRCPA[1] = 0.0;
          matiascopemanParamsUMRCPA[2] = 0.0;
          matiascopemanParamsUMRCPA[3] = 0.0;
          matiascopemanParamsUMRCPA[4] = 0.0;
        }

        // Dedicated UMR-CPA pure-component parameters for associating compounds
        // (Tasios et al., Fluid Phase Equilibria 2025). a0 is stored in [bar*L^2/mol^2], the
        // co-volume b in [L/mol] and the association energy in [bar*L/mol]; the association
        // volume is the dimensionless beta. These are kept in separate columns so the UMR-CPA
        // water/glycol sub-model is not mixed with the generic PR-CPA aCPA_PR/bCPA_PR columns.
        // Wrapped in a guard because not every component database CSV provides these columns.
        try {
          umrCpaA0 = Double.parseDouble(dataSet.getString("UMRCPA_a0"));
          umrCpaB = Double.parseDouble(dataSet.getString("UMRCPA_b"));
          umrCpaAssociationEnergy = Double.parseDouble(dataSet.getString("UMRCPA_assocEnergy"));
          umrCpaAssociationVolume = Double.parseDouble(dataSet.getString("UMRCPA_assocVolume"));
          umrCpaAssociating = Integer.parseInt(dataSet.getString("UMRCPA_associating").trim());
        } catch (Exception umrcpaParamEx) {
          umrCpaA0 = 0.0;
          umrCpaB = 0.0;
          umrCpaAssociationEnergy = 0.0;
          umrCpaAssociationVolume = 0.0;
          umrCpaAssociating = 0;
        }

        // Dedicated UMR-CPA Rackett Z and temperature-dependent volume-correction term for the
        // PR-based Peneloux volume translation (Tasios et al., Fluid Phase Equilibria 2025).
        // These
        // live in separate columns from the SRK-CPA racketZCPA/volcorrCPA_T because the PR and
        // SRK
        // Peneloux shift relations differ. Wrapped in its own guard so that a database CSV
        // without
        // these columns (e.g. COMP_EXT.csv) simply falls back to the SRK-CPA racketZCPA.
        try {
          umrCpaRacketZ = Double.parseDouble(dataSet.getString("UMRCPA_racketZ"));
          umrCpaVolumeCorrectionT = Double.parseDouble(dataSet.getString("UMRCPA_volcorr_T"));
        } catch (Exception umrcpaVolEx) {
          umrCpaRacketZ = 0.0;
          umrCpaVolumeCorrectionT = 0.0;
        }

        matiascopemanSolidParams[0] = Double.parseDouble(dataSet.getString("MC1Solid"));
        matiascopemanSolidParams[1] = Double.parseDouble(dataSet.getString("MC2Solid"));
        matiascopemanSolidParams[2] = Double.parseDouble(dataSet.getString("MC3Solid"));

        TwuCoonParams[0] = Double.parseDouble(dataSet.getString("TwuCoon1"));
        TwuCoonParams[1] = Double.parseDouble(dataSet.getString("TwuCoon2"));
        TwuCoonParams[2] = Double.parseDouble(dataSet.getString("TwuCoon3"));

        liquidConductivityParameter[0] = Double.parseDouble(dataSet.getString("liquidConductivity1"));
        liquidConductivityParameter[1] = Double.parseDouble(dataSet.getString("liquidConductivity2"));
        liquidConductivityParameter[2] = Double.parseDouble(dataSet.getString("liquidConductivity3"));

        if (this instanceof ComponentSrkCPA) {
          parachorParameter = Double.parseDouble(dataSet.getString("PARACHOR_CPA"));
        } else {
          parachorParameter = Double.parseDouble(dataSet.getString("parachor"));
        }

        setHeatOfFusion(Double.parseDouble(dataSet.getString("heatOfFusion")));

        triplePointDensity = Double.parseDouble(dataSet.getString("triplePointDensity"));
        triplePointPressure = Double.parseDouble(dataSet.getString("triplePointPressure"));
        setTriplePointTemperature(Double.parseDouble(dataSet.getString("triplePointTemperature")));
        meltingPointTemperature = Double.parseDouble(dataSet.getString("meltingPointTemperature"));

        Hsub = Double.parseDouble(dataSet.getString("Hsub"));

        idealGasEnthalpyOfFormation = Double.parseDouble(dataSet.getString("EnthalpyOfFormation"));
        // Older/custom databases have no provenance column: keep legacy operation available,
        // but do not silently certify their placeholder formation properties.
        formationEnthalpySource = null;
        try {
          formationEnthalpySource = dataSet.getString("FORMATIONENTHALPYSOURCE");
        } catch (java.sql.SQLException missingOptionalColumn) {
          logger.debug("No formation-enthalpy provenance column for {}", name);
        }
        idealGasGibbsEnergyOfFormation = gibbsEnergyOfFormation;
        idealGasAbsoluteEntropy = Double.parseDouble(dataSet.getString("AbsoluteEntropy"));

        for (int i = 0; i < 5; i++) {
          solidDensityCoefs[i] = Double.parseDouble((dataSet.getString("solidDensityCoefs" + (i + 1))));
        }
        for (int i = 0; i < 5; i++) {
          liquidDensityCoefs[i] = Double.parseDouble((dataSet.getString("liquidDensityCoefs" + (i + 1))));
        }
        for (int i = 0; i < 5; i++) {
          heatOfVaporizationCoefs[i] = Double.parseDouble((dataSet.getString("heatOfVaporizationCoefs" + (i + 1))));
        }
        // disse maa settes inn fra database ssociationsites
        numberOfAssociationSites = Integer.parseInt(dataSet.getString("associationsites"));
        orginalNumberOfAssociationSites = numberOfAssociationSites;
        associationScheme = dataSet.getString("associationscheme");
        associationEnergy = Double.parseDouble(dataSet.getString("associationenergy"));

        calcActivity = Integer.parseInt(dataSet.getString("calcActivity"));
        setRacketZCPA(Double.parseDouble(dataSet.getString("racketZCPA")));

        setVolumeCorrectionT_CPA(Double.parseDouble(dataSet.getString("volcorrCPA_T")));
        volumeCorrectionT = Double.parseDouble(dataSet.getString("volcorrSRK_T"));

        if (this.getClass().getName().equals("neqsim.thermo.component.ComponentPrCPA")
            || this.getClass().getName().equals("neqsim.thermo.component.ComponentUMRCPA")) {
          // System.out.println("pr-cpa");
          associationVolume = Double.parseDouble(dataSet.getString("associationboundingvolume_PR"));
          aCPA = Double.parseDouble(dataSet.getString("aCPA_PR"));
          bCPA = Double.parseDouble(dataSet.getString("bCPA_PR"));
          mCPA = Double.parseDouble(dataSet.getString("mCPA_PR"));
        } else {
          // System.out.println("srk-cpa");
          associationVolume = Double.parseDouble(dataSet.getString("associationboundingvolume_SRK"));
          aCPA = Double.parseDouble(dataSet.getString("aCPA_SRK"));
          bCPA = Double.parseDouble(dataSet.getString("bCPA_SRK"));
          mCPA = Double.parseDouble(dataSet.getString("mCPA_SRK"));
        }

        // For the UMR-CPA model, associating compounds (water, glycols, ...) use the dedicated
        // PR-CPA parameter set regressed in Tasios et al. (Fluid Phase Equilibria 2025) instead
        // of the legacy generic aCPA_PR/bCPA_PR columns. Unit conversion to NeqSim internal
        // units:
        // a0 [bar*L^2/mol^2] -> internal (x 1e4, same scale as SRK-CPA a0 in [Pa*m^6/mol^2] x
        // 1e5),
        // b [L/mol] -> internal (x 1e2), association energy [bar*L/mol] -> [J/mol] (x 1e2,
        // since
        // 1 bar*L = 100 J); the association volume is the dimensionless beta and is used
        // directly.
        // The Mathias-Copeman alpha for these compounds is supplied through the UMRCPA_MC
        // columns
        // and installed as attractive term 22 in ComponentUMRCPA.setAttractiveTerm.
        if (this.getClass().getName().equals("neqsim.thermo.component.ComponentUMRCPA") && umrCpaAssociating == 1
            && Math.abs(umrCpaA0) > 1e-20) {
          aCPA = umrCpaA0 * 1.0e4;
          bCPA = umrCpaB * 1.0e2;
          associationVolume = umrCpaAssociationVolume;
          associationEnergy = umrCpaAssociationEnergy * 1.0e2;
        }

        criticalViscosity = Double.parseDouble(dataSet.getString("criticalViscosity"));
        if (criticalViscosity < 1e-20) {
          criticalViscosity = 7.94830 * Math.sqrt(1e3 * molarMass) * Math.pow(criticalPressure, 2.0 / 3.0)
              / Math.pow(criticalTemperature, 1.0 / 6.0) * 1e-7;
        }
        mSAFTi = Double.parseDouble(dataSet.getString("mSAFT"));
        sigmaSAFTi = Double.parseDouble(dataSet.getString("sigmaSAFT")) / 1.0e10;
        epsikSAFT = Double.parseDouble(dataSet.getString("epsikSAFT"));
        try {
          lambdaRSAFTVRMie = Double.parseDouble(dataSet.getString("lambdaRSAFTVRMie"));
          lambdaASAFTVRMie = Double.parseDouble(dataSet.getString("lambdaASAFTVRMie"));
        } catch (Exception ex) {
          lambdaRSAFTVRMie = 12.0;
          lambdaASAFTVRMie = 6.0;
        }
        try {
          mSAFTVRMie = Double.parseDouble(dataSet.getString("mSAFTVRMie"));
          sigmaSAFTVRMie = Double.parseDouble(dataSet.getString("sigmaSAFTVRMie")) / 1.0e10;
          epsikSAFTVRMie = Double.parseDouble(dataSet.getString("epsikSAFTVRMie"));
        } catch (Exception ex) {
          mSAFTVRMie = mSAFTi;
          sigmaSAFTVRMie = sigmaSAFTi;
          epsikSAFTVRMie = epsikSAFT;
        }
        setAssociationVolumeSAFT(Double.parseDouble(dataSet.getString("associationboundingvolume_PCSAFT")));
        setAssociationEnergySAFT(Double.parseDouble(dataSet.getString("associationenergy_PCSAFT")));
        try {
          double epsVRMie = Double.parseDouble(dataSet.getString("associationenergy_SAFTVRMie"));
          if (epsVRMie > 0) {
            associationEnergySAFTVRMie = epsVRMie;
          }
        } catch (Exception ex) {
          // Column not available or zero - will use PCSAFT value as fallback
        }
        try {
          double kHB = Double.parseDouble(dataSet.getString("associationvolume_SAFTVRMie"));
          if (kHB > 0) {
            associationVolumeSAFTVRMie = kHB;
          }
        } catch (Exception ex) {
          // Column not available or zero - will compute from PCSAFT kappa * sigma^3 as
          // fallback
        }
        if (Math.abs(criticalViscosity) < 1e-12) {
          criticalViscosity = 7.94830 * Math.sqrt(molarMass * 1e3) * Math.pow(criticalPressure, 2.0 / 3.0)
              / Math.pow(criticalTemperature, 1.0 / 6.0) * 1e-7;
        }
        // System.out.println("crit visc " + criticalViscosity);
        if (normalLiquidDensity == 0) {
          normalLiquidDensity = molarMass / (0.285 * Math.pow(criticalVolume, 1.048)) * 1000.0;
        }
        if (dataSet.getString("HydrateFormer").equals("yes")) {
          setIsHydrateFormer(true);
        } else {
          setIsHydrateFormer(false);
        }

        waxFormer = Integer.parseInt(dataSet.getString("waxformer")) == 1;
        // System.out.println(componentName + " pure component parameters: ok...");
      }
      componentNumber = compIndex;
    } catch (Exception ex) {
      logger.error("error in adding new component. Check database arameters for component:  " + ex.getMessage());
      throw new RuntimeException(ex);
    }

    srkacentricFactor = acentricFactor;
    stokesCationicDiameter = lennardJonesMolecularDiameter;
    paulingAnionicDiameter = lennardJonesMolecularDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public void insertComponentIntoDatabase(String databaseName) {
    databaseName = "comptemp";
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
      int isW = 0;
      if (isWaxFormer()) {
        isW = 1;
      }
      index = 1000 + componentNumber;
      if (NeqSimDataBase.createTemporaryTables()) {
        // Name the legacy columns so optional database extensions do not shift values.
        // InChIKey is intentionally unset for structure-undefined pseudo-components.
        String columns = "ID,NAME,CASnumber,COMPTYPE,COMPINDEX,FORMULA,MOLARMASS"
            + ",LIQDENS,TC,PC,ACSFACT,NORMBOIL,MWAVG,CRITVOL" + ",PVMODEL,Href,CPA,CPB,CPC,CPD,CPE"
            + ",AntoineVapPresLiqType,ANTOINEA,ANTOINEB,ANTOINEC,ANTOINED,ANTOINEE,DIPOLEMOMENT"
            + ",VISCFACT,RACKETZ,volcorrSRK_T,LJDIAMETER,LJEPS,SphericalCoreRadius,LIQVISCMODEL"
            + ",LIQVISC1,LIQVISC2,LIQVISC3,LIQVISC4,GIBBSENERGYOFFORMATION,DIELECTRICPARAMETER1,DIELECTRICPARAMETER2"
            + ",DIELECTRICPARAMETER3,DIELECTRICPARAMETER4,DIELECTRICPARAMETER5,IONICCHARGE,REFERENCESTATETYPE,HenryCoef1,HenryCoef2"
            + ",HenryCoef3,HenryCoef4,SCHWARTZENTRUBER1,SCHWARTZENTRUBER2,SCHWARTZENTRUBER3,LIQUIDCONDUCTIVITY1,LIQUIDCONDUCTIVITY2"
            + ",LIQUIDCONDUCTIVITY3,PARACHOR,HEATOFFUSION,TRIPLEPOINTDENSITY,TRIPLEPOINTPRESSURE,TRIPLEPOINTTEMPERATURE,MELTINGPOINTTEMPERATURE"
            + ",ENTHALPYOFFORMATION,ABSOLUTEENTROPY,SOLIDDENSITYCOEFS1,SOLIDDENSITYCOEFS2,SOLIDDENSITYCOEFS3,SOLIDDENSITYCOEFS4,SOLIDDENSITYCOEFS5"
            + ",LIQUIDDENSITYCOEFS1,LIQUIDDENSITYCOEFS2,LIQUIDDENSITYCOEFS3,LIQUIDDENSITYCOEFS4,LIQUIDDENSITYCOEFS5,HEATOFVAPORIZATIONCOEFS1,HEATOFVAPORIZATIONCOEFS2"
            + ",HEATOFVAPORIZATIONCOEFS3,HEATOFVAPORIZATIONCOEFS4,HEATOFVAPORIZATIONCOEFS5,STDDENS,MC1,MC2,MC3"
            + ",MC1Solid,MC2Solid,MC3Solid,TwuCoon1,TwuCoon2,TwuCoon3,associationsites"
            + ",associationscheme,racketZCPA,volcorrCPA_T,associationboundingvolume_SRK,associationenergy,aCPA_SRK,bCPA_SRK"
            + ",mCPA_SRK,aCPA_PR,bCPA_PR,mCPA_PR,associationboundingvolume_PR,calcActivity,ANTOINESolidA"
            + ",ANTOINESolidB,ANTOINESolidC,Hsub,criticalViscosity,HydrateA1Small,HydrateB1Small,HydrateA1Large"
            + ",HydrateB1Large,HydrateA2Small,HydrateB2Small,HydrateA2Large,HydrateB2Large,HydrateFormer,mSAFT"
            + ",sigmaSAFT,epsikSAFT,associationboundingvolume_PCSAFT,associationenergy_PCSAFT,LJDIAMETERHYDRATE,LJEPSHYDRATE,SphericalCoreRadiusHYDRATE"
            + ",DeshMatIonicDiameter,waxformer,B2_largeGF,A1_smallGF,B1_smallGF,A1_largeGF,B1_largeGF"
            + ",A2_smallGF,B2_smallGF,A2_largeGF,CPsolid1,CPsolid2,CPsolid3,CPsolid4"
            + ",CPsolid5,CPliquid1,CPliquid2,CPliquid3,CPliquid4,CPliquid5,MCPR1"
            + ",MCPR2,MCPR3,PARACHOR_CPA,lambdaRSAFTVRMie,lambdaASAFTVRMie,mSAFTVRMie,sigmaSAFTVRMie"
            + ",epsikSAFTVRMie,associationenergy_SAFTVRMie,associationvolume_SAFTVRMie,UMRCPA_MC1,UMRCPA_MC2,UMRCPA_MC3,UMRCPA_MC4"
            + ",UMRCPA_MC5,UMRCPA_a0,UMRCPA_b,UMRCPA_assocEnergy,UMRCPA_assocVolume,UMRCPA_assocScheme,UMRCPA_associating"
            + ",UMRCPA_racketZ,UMRCPA_volcorr_T";
        database.execute("insert into " + databaseName + " (" + columns + ") VALUES (" + (1000 + componentNumber)
            + ", '" + componentName + "', '00-00-0','" + getComponentType() + "', " + index + ", 'HC', "
            + (molarMass * 1000.0) + ", " + normalLiquidDensity + ", " + (getTC() - 273.15) + ", " + getPC() + ", "
            + getAcentricFactor() + "," + (getNormalBoilingPoint() - 273.15) + ", 39.948, 74.9, 'Classic', 0, "
            + getCpA() + ", " + getCpB() + ", " + getCpC() + ", " + getCpD() + ", " + getCpE()
            + ", 'log', 5.2012, 1936.281, -20.143, -1.23303, 1000, 1.8, 0.076, 0.0, 0.0, 2.52, 809.1, 0, 3, -24.71, 4210, 0.0453, -3.38e-005, -229000, -19.2905, 29814.5, -0.019678, 0.000132, -3.11e-007, 0, 'solvent', 0, 0, 0, 0, 0.0789, -1.16, 0, -0.384, 0.00525, -6.37e-006, 207, "
            + getHeatOfFusion() + ", 1000, 0.00611, " + getTriplePointTemperature() + ", "
            + getMeltingPointTemperature()
            + ", -242000, 189, 53, -0.00784, 0, 0, 0, 5.46, 0.305, 647, 0.081, 0, 52100000, 0.32, -0.212, 0.258, 0, 0.999, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, '0', 0, 0, 0, 0,0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 'no', "
            + getmSAFTi() + ", " + (getSigmaSAFTi() * 1e10) + ", " + getEpsikSAFT() + ", 0, 0,0,0,0,0," + isW
            + ",0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0" + ", 12.0, 6.0, 0, 0, 0, 0, 0"
            // Values for the explicitly named UMR-CPA columns
            // (UMRCPA_MC1..5, UMRCPA_a0, UMRCPA_b, UMRCPA_assocEnergy,
            // UMRCPA_assocVolume,
            // UMRCPA_assocScheme, UMRCPA_associating, UMRCPA_racketZ,
            // UMRCPA_volcorr_T).
            // Pseudo-components are non-associating, so these values are zero.
            + ", 0, 0, 0, 0, 0, 0, 0, 0, 0, '0', 0, 0, 0)");
      }
      CASnumber = "00-00-0";
    } catch (Exception ex) {
      logger.error("error in inserting to database", ex);
    }
  }

  /** {@inheritDoc} */
  @Override
  public Component clone() {
    Component clonedComponent = null;
    try {
      clonedComponent = (Component) super.clone();
    } catch (CloneNotSupportedException ex) {
      throw new AssertionError("Clone failed for Component", ex);
    }

    // Phase clones evaluate composition derivatives independently.
    clonedComponent.dfugdn = dfugdn.clone();
    clonedComponent.dfugdx = dfugdx.clone();
    return clonedComponent;
  }

  /** {@inheritDoc} */
  @Override
  public void addMolesChemReac(double dn, double totdn) {
    double newTotal = numberOfMoles + totdn;
    double newPhase = numberOfMolesInPhase + dn;
    double tolerance = 1e-12;

    if (newTotal < -tolerance || newPhase < -tolerance) {
      String msg = "will lead to negative number of moles of component in phase for component " + getComponentName()
          + "  who has " + numberOfMolesInPhase + " in phase  and change request was " + dn;
      logger.debug(msg);
      if (newPhase < 0) {
        newPhase = 0;
      }
      if (newTotal < 0) {
        newTotal = 0;
      }
    } else {
      if (newPhase < 0) {
        newPhase = 0;
      }
      if (newTotal < 0) {
        newTotal = 0;
      }
    }

    numberOfMoles = newTotal;
    numberOfMolesInPhase = newPhase;
  }

  /** {@inheritDoc} */
  @Override
  public void setProperties(ComponentInterface component) {
    x = component.getx();
    z = component.getz();
    numberOfMolesInPhase = component.getNumberOfMolesInPhase();
    numberOfMoles = component.getNumberOfmoles();
    K = component.getK();
  }

  /** {@inheritDoc} */
  @Override
  public void init(double temperature, double pressure, double totalNumberOfMoles, double beta, int initType) {
    if (totalNumberOfMoles < 0) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException(this, "init", "totalNumberOfMoles",
          "must be larger than or equal to 0"));
    }
    if (totalNumberOfMoles == 0) {
      K = 1.0;
      numberOfMolesInPhase = 0.0;
      numberOfMoles = 0.0;
      return;
    }
    if (initType == 0) {
      // Ions have no vapor pressure and must remain in liquid phase
      // Set K to very small value to prevent ion partitioning to gas
      if (ionicCharge != 0 || isIsIon()) {
        K = 1.0e-40;
      } else {
        // Warm-start: preserve K if it's a non-default converged value.
        // Opt-in via ThermodynamicModelSettings.setUseWarmStartKValues(true) or
        // the system property -Dneqsim.warmStartK=true. Saves successive-
        // substitution iterations in iterative flashes (PSflash, PHflash,
        // dew/bubble point) and recycle loops by 2-3x, but may converge to
        // numerically slightly different (physically equivalent) solutions.
        // Default off preserves exact baseline reproducibility.
        if (neqsim.thermo.ThermodynamicModelSettings.isUseWarmStartKValues() && Double.isFinite(K) && K > 1e-20
            && Math.abs(K - 1.0) > 1e-3) {
          // Keep existing K — warm start
        } else {
          K = Math.exp(Math.log(criticalPressure / pressure)
              + 5.373 * (1.0 + srkacentricFactor) * (1.0 - criticalTemperature / temperature));
        }
      }
      z = numberOfMoles / totalNumberOfMoles;
      x = z;
      // System.out.println("K " + K);
    }
    numberOfMolesInPhase = totalNumberOfMoles * x * beta;
    numberOfMoles = totalNumberOfMoles * z; // added late by Even 22/10-06
    z = numberOfMoles / totalNumberOfMoles;
  }

  /** {@inheritDoc} */
  @Override
  public Element getElements() {
    if (elements == null) {
      elements = new Element(componentName);
    }
    return elements;
  }

  /** {@inheritDoc} */
  @Override
  public void Finit(PhaseInterface phase, double temp, double pres, double totMoles, double beta,
      int numberOfComponents, int initType) {
  }

  /** {@inheritDoc} */
  @Override
  public final double getx() {
    return x;
  }

  /** {@inheritDoc} */
  @Override
  public final double getz() {
    return z;
  }

  /** {@inheritDoc} */
  @Override
  public final void setz(double z) {
    this.z = z;
  }

  /** {@inheritDoc} */
  @Override
  public final double getReferencePotential() {
    return referencePotential;
  }

  /** {@inheritDoc} */
  @Override
  public final void setReferencePotential(double ref) {
    this.referencePotential = ref;
  }

  /** {@inheritDoc} */
  @Override
  public final double getK() {
    return K;
  }

  /** {@inheritDoc} */
  @Override
  public final double getHeatOfFusion() {
    return heatOfFusion;
  }

  /** {@inheritDoc} */
  @Override
  public double getHeatOfVapourization(double temp) {
    return getPureComponentHeatOfVaporization(temp);
  }

  /** {@inheritDoc} */
  @Override
  public final double getTriplePointDensity() {
    return triplePointDensity;
  }

  /** {@inheritDoc} */
  @Override
  public final double getTriplePointPressure() {
    return triplePointPressure;
  }

  /** {@inheritDoc} */
  @Override
  public final double getTriplePointTemperature() {
    return triplePointTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public final double getMeltingPointTemperature() {
    return meltingPointTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public final double getIdealGasEnthalpyOfFormation() {
    return idealGasEnthalpyOfFormation;
  }

  /** {@inheritDoc} */
  @Override
  public final double getIdealGasGibbsEnergyOfFormation() {
    // COMP uses zero for missing values as well as for elements in their standard states.
    // Identify the reference gases by CAS so aliases work. Sulfur vapor, for example, is
    // not the reference state of sulfur at 298.15 K. Keep legacy reaction potentials separate.
    if ("1333-74-0".equals(CASnumber) || "7727-37-9".equals(CASnumber) || "7782-44-7".equals(CASnumber)
        || "7782-50-5".equals(CASnumber) || "7440-37-1".equals(CASnumber) || "7440-01-9".equals(CASnumber)
        || "7440-59-7".equals(CASnumber)) {
      return 0.0;
    }
    return idealGasGibbsEnergyOfFormation == 0.0 ? Double.NaN : idealGasGibbsEnergyOfFormation;
  }

  /** {@inheritDoc} */
  @Override
  public final double getIdealGasAbsoluteEntropy() {
    return idealGasAbsoluteEntropy;
  }

  /** {@inheritDoc} */
  @Override
  public final double getTC() {
    return criticalTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public final double getTC(String unit) {
    neqsim.util.unit.TemperatureUnit tempConversion = new neqsim.util.unit.TemperatureUnit(criticalTemperature, "K");
    return tempConversion.getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public final void setTC(double val) {
    criticalTemperature = val;
  }

  /** {@inheritDoc} */
  @Override
  public final void setTC(double val, String unit) {
    TemperatureUnit inValue = new TemperatureUnit(val, unit);
    criticalTemperature = inValue.getValue("K");
  }

  /** {@inheritDoc} */
  @Override
  public final void setPC(double val) {
    criticalPressure = val;
  }

  /** {@inheritDoc} */
  @Override
  public final void setPC(double val, String unit) {
    PressureUnit inValue = new PressureUnit(val, unit);
    criticalPressure = inValue.getValue("bara");
  }

  /** {@inheritDoc} */
  @Override
  public final String getComponentName() {
    return componentName;
  }

  /** {@inheritDoc} */
  @Override
  public final String getReferenceStateType() {
    return referenceStateType;
  }

  /** {@inheritDoc} */
  @Override
  public final double getPC() {
    return criticalPressure;
  }

  /** {@inheritDoc} */
  @Override
  public final double getPC(String unit) {
    neqsim.util.unit.PressureUnit presConversion = new neqsim.util.unit.PressureUnit(criticalPressure, "bara");
    return presConversion.getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public double getGibbsEnergyOfFormation() {
    return gibbsEnergyOfFormation;
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * TBP and plus fractions have no dielectric data. Their value is estimated from the liquid density, see
   * {@link #petroleumCutPermittivity()}.
   * </p>
   */
  @Override
  public double getDielectricConstant(double temperature) {
    if (isTBPfraction || isPlusFraction) {
      return petroleumCutPermittivity();
    }
    return dielectricParameter[0] + dielectricParameter[1] / temperature + dielectricParameter[2] * temperature
        + dielectricParameter[3] * temperature * temperature + dielectricParameter[4] * Math.pow(temperature, 3.0);
  }

  /**
   * Estimates the relative permittivity of a petroleum cut from its normal liquid density.
   *
   * <p>
   * For nonpolar hydrocarbons the static permittivity is close to the squared refractive index, and the Lorentz-Lorenz
   * specific refraction (n&sup2; - 1) / (n&sup2; + 2) / density is about 0.335 cm&sup3;/g from paraffins to aromatics.
   * The estimate does not cover polar heavy ends, and its variation with temperature is neglected.
   * </p>
   *
   * @return relative permittivity, or 2.0 if the density is outside 0.5 to 1.5 g/cm&sup3;
   */
  private double petroleumCutPermittivity() {
    if (!(normalLiquidDensity >= 0.5 && normalLiquidDensity <= 1.5)) {
      return 2.0;
    }
    double refraction = 0.335 * normalLiquidDensity;
    return (1.0 + 2.0 * refraction) / (1.0 - refraction);
  }

  /** {@inheritDoc} */
  @Override
  public double getDielectricConstantdT(double temperature) {
    if (isTBPfraction || isPlusFraction) {
      return 0.0;
    }
    return -dielectricParameter[1] / Math.pow(temperature, 2.0) + dielectricParameter[2]
        + 2.0 * dielectricParameter[3] * temperature + 3.0 * dielectricParameter[4] * Math.pow(temperature, 2.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getDielectricConstantdTdT(double temperature) {
    if (isTBPfraction || isPlusFraction) {
      return 0.0;
    }
    return 2.0 * dielectricParameter[1] / Math.pow(temperature, 3.0) + 2.0 * dielectricParameter[3]
        + 6.0 * dielectricParameter[4] * Math.pow(temperature, 1.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getDebyeDipoleMoment() {
    return debyeDipoleMoment;
  }

  /** {@inheritDoc} */
  @Override
  public void setDebyeDipoleMoment(double debyeDipoleMoment) {
    this.debyeDipoleMoment = debyeDipoleMoment;
  }

  /** {@inheritDoc} */
  @Override
  public final double getIonicCharge() {
    return ionicCharge;
  }

  /** {@inheritDoc} */
  @Override
  public final void setViscosityAssociationFactor(double val) {
    viscosityCorrectionFactor = val;
  }

  /** {@inheritDoc} */
  @Override
  public final double getRacketZ() {
    return racketZ;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrectionConst() {
    return volumeCorrectionConst;
  }

  /** {@inheritDoc} */
  @Override
  public double getNormalLiquidDensity() {
    return normalLiquidDensity;
  }

  /** {@inheritDoc} */
  @Override
  public double getNormalLiquidDensity(String unit) {
    double refDensity = normalLiquidDensity * 1e3; // density in kg/m3
    double conversionFactor = 1.0;
    switch (unit) {
    case "kg/m3":
      conversionFactor = 1.0;
      break;
    case "lb/ft3":
      conversionFactor = 0.0624279606;
      break;
    case "kg/Sm3":
      return getMolarMass() * ThermodynamicConstantsInterface.atm / ThermodynamicConstantsInterface.R
          / ThermodynamicConstantsInterface.standardStateTemperature;
    case "mol/m3":
      conversionFactor = 1.0 / getMolarMass();
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refDensity * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getViscosityCorrectionFactor() {
    return viscosityCorrectionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getViscosityFrictionK() {
    return viscosityFrictionK;
  }

  /** {@inheritDoc} */
  @Override
  public void setViscosityFrictionK(double viscosityFrictionK) {
    this.viscosityFrictionK = viscosityFrictionK;
  }

  /** {@inheritDoc} */
  @Override
  public double getCriticalVolume() {
    return criticalVolume;
  }

  /** {@inheritDoc} */
  @Override
  public final int getLiquidViscosityModel() {
    return liquidViscosityModel;
  }

  /** {@inheritDoc} */
  @Override
  public final double getParachorParameter() {
    return parachorParameter;
  }

  /** {@inheritDoc} */
  @Override
  public final void setParachorParameter(double parachorParameter) {
    this.parachorParameter = parachorParameter;
  }

  /** {@inheritDoc} */
  @Override
  public final void setLiquidViscosityModel(int modelNumber) {
    liquidViscosityModel = modelNumber;
  }

  /** {@inheritDoc} */
  @Override
  public final void setLiquidViscosityParameter(double number, int i) {
    liquidViscosityParameter[i] = number;
  }

  /** {@inheritDoc} */
  @Override
  public final double getLiquidViscosityParameter(int i) {
    return liquidViscosityParameter[i];
  }

  /** {@inheritDoc} */
  @Override
  public void setLiquidConductivityParameter(double number, int i) {
    liquidConductivityParameter[i] = number;
  }

  /** {@inheritDoc} */
  @Override
  public double getLiquidConductivityParameter(int i) {
    return liquidConductivityParameter[i];
  }

  /** {@inheritDoc} */
  @Override
  public double getLennardJonesMolecularDiameter() {
    return lennardJonesMolecularDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public double getLennardJonesEnergyParameter() {
    return lennardJonesEnergyParameter;
  }

  /** {@inheritDoc} */
  @Override
  public double getHsub() {
    return Hsub;
  }

  /** {@inheritDoc} */
  @Override
  public double getCCsolidVaporPressure(double temperature) {
    return triplePointPressure * (Math.exp(Hsub / R * (1.0 / getTriplePointTemperature() - 1.0 / temperature)));
  }

  /** {@inheritDoc} */
  @Override
  public double getCCsolidVaporPressuredT(double temperature) {
    return triplePointPressure * Hsub / R * (1.0 / (temperature * temperature))
        * (Math.exp(Hsub / R * (1.0 / getTriplePointTemperature() - 1.0 / temperature)));
  }

  /** {@inheritDoc} */
  @Override
  public double getPureComponentSolidDensity(double temperature) {
    return molarMass * 1000.0
        * (solidDensityCoefs[0] + solidDensityCoefs[1] * Math.pow(temperature, 1.0)
            + solidDensityCoefs[2] * Math.pow(temperature, 2.0) + solidDensityCoefs[3] * Math.pow(temperature, 3.0)
            + solidDensityCoefs[4] * Math.pow(temperature, 4.0));
  }

  /** {@inheritDoc} */
  @Override
  public double getPureComponentLiquidDensity(double temperature) {
    return molarMass * 1000.0
        * (liquidDensityCoefs[0] + liquidDensityCoefs[1] * Math.pow(temperature, 1.0)
            + liquidDensityCoefs[2] * Math.pow(temperature, 2.0) + liquidDensityCoefs[3] * Math.pow(temperature, 3.0)
            + liquidDensityCoefs[4] * Math.pow(temperature, 4.0));
    // return Math.pow(liquidDensityCoefs[0] / liquidDensityCoefs[1], 1.0 +
    // Math.pow(1.0 - temperature / liquidDensityCoefs[2], liquidDensityCoefs[3]));
  }

  /**
   * Estimates pure-fluid saturation latent heat from a reference measurement using Watson (1943), equation 13.
   *
   * <p>
   * Uses H(T)=Href*((Tc-T)/(Tc-Tref))^0.38. This is an opt-in estimate, not a mixture rule, pressure correction,
   * database parameter fit or critical-region accuracy guarantee.
   * </p>
   *
   * @param temperature target absolute temperature in K, 0 &lt; T &lt;= Tc
   * @param referenceTemperature reference saturation temperature in K, 0 &lt; Tref &lt; Tc
   * @param referenceEnthalpy positive measured reference saturation latent heat in J/mol
   * @param criticalTemperature pure-fluid critical temperature in K
   * @return estimated latent heat in J/mol, including zero at the model's critical limit
   * @throws IllegalArgumentException if an input is nonfinite/outside the domain or a positive subcritical result
   * cannot be represented
   */
  public static double calculateWatsonHeatOfVaporization(double temperature, double referenceTemperature,
      double referenceEnthalpy, double criticalTemperature) {
    if (!Double.isFinite(temperature) || !Double.isFinite(referenceTemperature) || !Double.isFinite(referenceEnthalpy)
        || !Double.isFinite(criticalTemperature) || temperature <= 0.0 || referenceTemperature <= 0.0
        || referenceEnthalpy <= 0.0 || criticalTemperature <= referenceTemperature
        || temperature > criticalTemperature) {
      throw new IllegalArgumentException("Watson requires finite 0<T<=Tc, 0<Tref<Tc and Href>0 in K and J/mol");
    }
    if (temperature == criticalTemperature) {
      return 0.0;
    }
    if (temperature == referenceTemperature) {
      return referenceEnthalpy;
    }
    // Differences avoid cancellation from separately forming 1-T/Tc close to the critical temperature.
    double ratio = (criticalTemperature - temperature) / (criticalTemperature - referenceTemperature);
    double value = referenceEnthalpy * Math.pow(ratio, 0.38);
    if (!Double.isFinite(value) || value <= 0.0) {
      throw new IllegalArgumentException("Watson subcritical latent heat is outside the representable positive range");
    }
    return value;
  }

  /** {@inheritDoc} */
  @Override
  public double getPureComponentHeatOfVaporization(double temperature) {
    if (!Double.isFinite(temperature) || temperature <= 0.0 || !Double.isFinite(criticalTemperature)
        || criticalTemperature <= temperature || heatOfVaporizationCoefs[0] <= 0.0) {
      return Double.NaN;
    }
    for (double coefficient : heatOfVaporizationCoefs) {
      if (!Double.isFinite(coefficient)) {
        return Double.NaN;
      }
    }
    double reducedTemperature = temperature / criticalTemperature;
    double exponent = heatOfVaporizationCoefs[1] + reducedTemperature * (heatOfVaporizationCoefs[2]
        + reducedTemperature * (heatOfVaporizationCoefs[3] + reducedTemperature * heatOfVaporizationCoefs[4]));
    if (exponent <= 0.0 || !Double.isFinite(exponent)) {
      return Double.NaN;
    }
    double value = 1.0e-3 * heatOfVaporizationCoefs[0] * Math.pow(1.0 - reducedTemperature, exponent);
    return Double.isFinite(value) && value > 0.0 ? value : Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public final void setx(double newx) {
    if (Double.isNaN(newx) || Double.isInfinite(newx)) {
      logger.warn("Invalid mole fraction value: {}", newx);
      return;
    }
    double minimumValue = 1.0e-50;

    // Preserve exact zero and all finite positive trace fractions; bound negative and excessive inputs.
    if (newx == 0.0) {
      x = 0.0;
    } else if (newx < 0) {
      x = minimumValue;
    } else if (newx > 5) {
      x = 5;
    } else {
      x = newx;
    }
  }

  /** {@inheritDoc} */
  @Override
  public final void setNumberOfmoles(double newmoles) {
    numberOfMoles = newmoles;
  }

  /** {@inheritDoc} */
  @Override
  public final void setNumberOfMolesInPhase(double totmoles) {
    numberOfMolesInPhase = totmoles * x;
  }

  /** {@inheritDoc} */
  @Override
  public final double getNumberOfmoles() {
    return this.numberOfMoles;
  }

  /** {@inheritDoc} */
  @Override
  public final double getMolarMass() {
    return this.molarMass;
  }

  /** {@inheritDoc} */
  @Override
  public double getMolarMass(String unit) {
    double refMolarMass = getMolarMass();
    double conversionFactor = 1.0;
    switch (unit) {
    case "kg/mol":
      conversionFactor = 1.0;
      break;
    case "g/mol":
    case "gr/mol":
    case "kg/kmol":
      conversionFactor = 1000.0;
      break;
    case "lbm/lbmol":
      conversionFactor = 1000.0;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    return refMolarMass * conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public final double getNumberOfMolesInPhase() {
    return this.numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getRate(String unitName) {
    neqsim.util.unit.Unit unit = new neqsim.util.unit.RateUnit(numberOfMolesInPhase, "mol/sec", molarMass,
        normalLiquidDensity, normalBoilingPoint);
    double val = unit.getValue(unitName);
    return val;
  }

  /** {@inheritDoc} */
  @Override
  public final void setK(double newK) {
    K = newK;
  }

  /** {@inheritDoc} */
  @Override
  public final double getFugacityCoefficient() {
    return fugacityCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public double fugcoef(PhaseInterface phase) {
    fugacityCoefficient = 1.0;
    // this.fugcoef(phase, phase.getNumberOfComponents(), phase.getTemperature(),
    // phase.getPressure());
    return fugacityCoefficient;
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdT(PhaseInterface phase) {
    dfugdt = 0.0;
    // this.fugcoefDiffTemp(phase, phase.getNumberOfComponents(),
    // phase.getTemperature(),
    // phase.getPressure());
    return dfugdt;
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdP(PhaseInterface phase) {
    dfugdp = 0.0;
    // this.fugcoefDiffPres(phase, phase.getNumberOfComponents(),
    // phase.getTemperature(),
    // phase.getPressure());
    return dfugdp;
  }

  /** {@inheritDoc} */
  @Override
  public double[] logfugcoefdN(PhaseInterface phase) {
    // dfugdn = this.fugcoefDiffN(phase, phase.getNumberOfComponents(),
    // phase.getTemperature(), phase.getPressure());
    return new double[2];
  }

  /** {@inheritDoc} */
  @Override
  public double logfugcoefdNi(PhaseInterface phase, int k) {
    return 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getdfugdt() {
    return dfugdt;
  }

  /** {@inheritDoc} */
  @Override
  public double getdfugdp() {
    return dfugdp;
  }

  /** {@inheritDoc} */
  @Override
  public void setdfugdt(double val) {
    dfugdt = val;
  }

  /** {@inheritDoc} */
  @Override
  public void setdfugdp(double val) {
    dfugdp = val;
  }

  /** {@inheritDoc} */
  @Override
  public void fitCompositionDerivativeArrays(int numberOfComponents) {
    int size = Math.max(1, numberOfComponents);
    if (dfugdn.length != size) {
      dfugdn = java.util.Arrays.copyOf(dfugdn, size);
    }
    if (dfugdx.length != size) {
      dfugdx = java.util.Arrays.copyOf(dfugdx, size);
    }
  }

  /**
   * Makes sure the composition-derivative work arrays can hold at least the given number of components. Existing values
   * are kept; the arrays are never shrunk by this method.
   *
   * @param numberOfComponents required number of entries
   */
  protected void ensureCompositionDerivativeCapacity(int numberOfComponents) {
    if (dfugdn.length < numberOfComponents) {
      dfugdn = java.util.Arrays.copyOf(dfugdn, numberOfComponents);
    }
    if (dfugdx.length < numberOfComponents) {
      dfugdx = java.util.Arrays.copyOf(dfugdx, numberOfComponents);
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setdfugdn(int i, double val) {
    if (i >= dfugdn.length) {
      ensureCompositionDerivativeCapacity(i + 1);
    }
    dfugdn[i] = val;
  }

  /** {@inheritDoc} */
  @Override
  public void setdfugdx(int i, double val) {
    if (i >= dfugdx.length) {
      ensureCompositionDerivativeCapacity(i + 1);
    }
    dfugdx[i] = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getAcentricFactor() {
    return acentricFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double reducedTemperature(double temperature) {
    return temperature / criticalTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public double reducedPressure(double pressure) {
    return pressure / criticalPressure;
  }

  /** {@inheritDoc} */
  @Override
  public double getdfugdx(int i) {
    return i < dfugdx.length ? dfugdx[i] : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public double getdfugdn(int i) {
    return i < dfugdn.length ? dfugdn[i] : 0.0;
  }

  /** {@inheritDoc} */
  @Override
  public int getIndex() {
    return index;
  }

  /** {@inheritDoc} */
  @Override
  public int getComponentNumber() {
    return componentNumber;
  }

  /** {@inheritDoc} */
  @Override
  public final double getGibbsEnergy(double temperature, double pressure) {
    return getEnthalpy(temperature) - temperature * getEntropy(temperature, pressure);
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotentialIdealReference(PhaseInterface phase) {
    return (getHID(phase.getTemperature()) - phase.getTemperature() * getIdEntropy(phase.getTemperature()));
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotential(double temperature, double pressure) {
    return getGibbsEnergy(temperature, pressure) / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getChemicalPotential(PhaseInterface phase) {
    return getGibbsEnergy(phase.getTemperature(), phase.getPressure()) / numberOfMolesInPhase;
    // return getGresTV;
  }

  /**
   * getFugacitydN.
   *
   * @param i a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public final double getFugacitydN(int i, PhaseInterface phase) {
    double tempFug = 0.0;
    if (i == componentNumber) {
      tempFug = 1.0 / getNumberOfMolesInPhase();
    }
    return getdfugdn(i) + tempFug - 1.0 / phase.getNumberOfMolesInPhase();
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotentialdNTV(int i, PhaseInterface phase) {
    return getChemicalPotentialdN(i, phase) - getVoli() * phase.getComponent(i).getVoli() * phase.getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotentialdN(int i, PhaseInterface phase) {
    return R * phase.getTemperature() * getFugacitydN(i, phase);
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotentialdP() {
    return voli;
  }

  /**
   * getChemicalPotentialdP.
   *
   * @param i a int
   * @param phase a {@link neqsim.thermo.phase.PhaseInterface} object
   * @return a double
   */
  public final double getChemicalPotentialdP(int i, PhaseInterface phase) {
    return R * phase.getTemperature() * getFugacitydN(i, phase);
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotentialdT(PhaseInterface phase) {
    return -getEntropy(phase.getTemperature(), phase.getPressure()) / numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public final double getChemicalPotentialdV(PhaseInterface phase) {
    return getChemicalPotentialdP() * phase.getdPdVTn();
  }

  /** {@inheritDoc} */
  @Override
  public void setComponentNumber(int numb) {
    componentNumber = numb;
  }

  /** {@inheritDoc} */
  @Override
  public AntoineForm getAntoineForm() {
    if (loadedAntoineForm != null && AntoineE == loadedAntoineExponent
        && java.util.Objects.equals(loadedAntoineLabel, antoineLiqVapPresType)) {
      return loadedAntoineForm;
    }
    return AntoineForm.fromRecord(antoineLiqVapPresType, AntoineE);
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasAntoineVaporPressureCorrelation() {
    return ionicCharge == 0 && !isIsIon() && getAntoineForm() != AntoineForm.MISSING
        && (AntoineA != 0.0 || AntoineB != 0.0 || AntoineC != 0.0 || AntoineD != 0.0 || AntoineE != 0.0);
  }

  /**
   * Check the liquid-vapor domain without treating a correlation as an equation of state.
   *
   * @param temperature temperature in K
   * @return true if a correlation exists and temperature is positive, finite and no greater than Tc
   */
  private boolean isLiquidVaporPressureApplicable(double temperature) {
    return hasAntoineVaporPressureCorrelation() && Double.isFinite(temperature) && temperature > 0.0
        && Double.isFinite(criticalTemperature) && temperature <= criticalTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineVaporPressure(double temp) {
    double value = evaluateAntoineVaporPressure(temp);
    return Double.isFinite(value) && value > 0.0 && Double.isFinite(criticalPressure) && value <= criticalPressure
        ? value
        : Double.NaN;
  }

  /**
   * Evaluate the correlation before enforcing its finite, positive, subcritical-pressure output contract.
   *
   * @param temp temperature in K
   * @return correlation pressure in bar, or NaN if the correlation is not applicable
   */
  private double evaluateAntoineVaporPressure(double temp) {
    if (!isLiquidVaporPressureApplicable(temp)) {
      return Double.NaN;
    }
    switch (getAntoineForm()) {
    case DIPPR_101:
      // DIPPR-101 coefficients produce pressure in Pa; convert to bar.
      return Math.exp(AntoineA + AntoineB / temp + AntoineC * Math.log(temp) + AntoineD * Math.pow(temp, AntoineE))
          / 100000;
    case POW10_BAR:
      // equation and parameter from properties of gases (poling 5th ed)
      // correlation returns pressure in bar
      return Math.pow(10.0, AntoineA - (AntoineB / (temp + AntoineC - 273.15)));
    case POW10_LEGACY_SCALE:
      // equation and parameter from properties o and gases (poling 5th ed)
      return Math.pow(10.0, AntoineA - (AntoineB / (temp + AntoineC))) / 1.0e5;
    case EXPONENTIAL:
      // equation and parameter from properties o and gases (poling 5th ed)
      return Math.exp(AntoineA - (AntoineB / (temp + AntoineC)));
    case WAGNER:
    case UNKNOWN_LABEL: // Preserve the historical Wagner fallback for scalar callers.
      double x = 1 - (temp / criticalTemperature);
      return (Math
          .exp(Math.pow((1 - x), -1)
              * (AntoineA * x + AntoineB * Math.pow(x, 1.5) + AntoineC * Math.pow(x, 3) + AntoineD * Math.pow(x, 6)))
          * criticalPressure);
    default:
      return Double.NaN;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineVaporPressuredT(double temp) {
    if (!Double.isFinite(getAntoineVaporPressure(temp))) {
      return Double.NaN;
    }
    double value = evaluateAntoineVaporPressuredT(temp);
    return Double.isFinite(value) ? value : Double.NaN;
  }

  /**
   * Evaluate the derivative using the same pressure scale as the correlation.
   *
   * @param temp temperature in K
   * @return pressure derivative in bar/K, or NaN if the correlation is not applicable
   */
  private double evaluateAntoineVaporPressuredT(double temp) {
    if (!isLiquidVaporPressureApplicable(temp)) {
      return Double.NaN;
    }
    switch (getAntoineForm()) {
    case DIPPR_101:
      return getAntoineVaporPressure(temp)
          * (-AntoineB / (temp * temp) + AntoineC / temp + AntoineD * AntoineE * Math.pow(temp, AntoineE - 1.0));
    case POW10_BAR:
      // derivative of Antoine correlation returning pressure in bar
      double denom = AntoineC + temp - 273.15;
      double pressure = Math.pow(10.0, AntoineA - AntoineB / denom);
      return pressure * AntoineB * Math.log(10.0) / (denom * denom);
    case POW10_LEGACY_SCALE:
      // Reuse the legacy pressure scale so the derivative is in bar/K.
      double denomK = temp + AntoineC;
      return getAntoineVaporPressure(temp) * AntoineB * Math.log(10.0) / (denomK * denomK);
    case EXPONENTIAL:
      // (B*exp(A - B/(C + x)))/(C + x)^2
      double ans = AntoineB * (Math.exp(AntoineA - AntoineB / (AntoineC + temp))) / Math.pow((AntoineC + temp), 2.0);
      return ans;
    case WAGNER:
    case UNKNOWN_LABEL:
      double x = 1.0 - temp / criticalTemperature;
      double numerator = AntoineA * x + AntoineB * Math.pow(x, 1.5) + AntoineC * Math.pow(x, 3)
          + AntoineD * Math.pow(x, 6);
      double derivative = AntoineA + 1.5 * AntoineB * Math.sqrt(x) + 3.0 * AntoineC * x * x
          + 6.0 * AntoineD * Math.pow(x, 5);
      return -getAntoineVaporPressure(temp) * (derivative / temp + criticalTemperature * numerator / (temp * temp));
    default:
      return Double.NaN;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineVaporTemperature(double pres) {
    if (!hasAntoineVaporPressureCorrelation() || !Double.isFinite(pres) || pres <= 0.0
        || !Double.isFinite(criticalPressure) || pres > criticalPressure) {
      return Double.NaN;
    }
    double nyPres = 0.0;
    double nyTemp = criticalTemperature * 0.7;
    int iter = 0;
    do {
      iter++;
      nyPres = getAntoineVaporPressure(nyTemp);
      double dPdT = getAntoineVaporPressuredT(nyTemp);
      if (!Double.isFinite(nyPres) || !Double.isFinite(dPdT)) {
        nyTemp = Double.NaN;
        break;
      }
      if (dPdT != 0.0) {
        nyTemp -= (nyPres - pres) / dPdT;
      } else {
        nyTemp -= (nyPres - pres);
      }
    } while (Math.abs((nyPres - pres) / pres) > 1e-5 && iter < 100);

    double tTrip = getTriplePointTemperature();
    double tCrit = getTC();
    if (Double.isNaN(nyTemp) || nyTemp < tTrip || nyTemp > tCrit) {
      double low = Math.max(tTrip, 1.0);
      double high = tCrit;
      for (int i = 0; i < 100; i++) {
        nyTemp = 0.5 * (low + high);
        // Retain the raw value for bracketing: an extrapolation above Pc is above every admitted target,
        // not an unavailable value to be interpreted as below the target. The final result is checked below.
        nyPres = evaluateAntoineVaporPressure(nyTemp);
        if (Double.isNaN(nyPres) || nyPres < 0.0) {
          return Double.NaN;
        }
        if (Math.abs((nyPres - pres) / pres) < 1e-10) {
          break;
        }
        if (nyPres > pres) {
          high = nyTemp;
        } else {
          low = nyTemp;
        }
      }
    }
    double finalPressure = getAntoineVaporPressure(nyTemp);
    return Double.isFinite(finalPressure) && Math.abs((finalPressure - pres) / pres) <= 1.0e-5 ? nyTemp : Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public final double getHresTP(double temperature) {
    return R * temperature * (-temperature * getdfugdt());
  }

  /**
   * {@inheritDoc}
   *
   * <p>
   * Uses the logarithm that the component keeps, because the fugacity coefficient of a divalent ion can be smaller than
   * the smallest double.
   * </p>
   */
  @Override
  public final double getGresTP(double temperature) {
    return R * temperature * getLogFugacityCoefficient();
  }

  /** {@inheritDoc} */
  @Override
  public final double getSresTP(double temperature) {
    return (getHresTP(temperature) - getGresTP(temperature)) / temperature;
  }

  /** {@inheritDoc} */
  @Override
  public final double getCp0(double temperature) {
    if (temperature > CombustionGasCaloric.START) {
      CombustionGasCaloric fit = CombustionGasCaloric.match(this);
      if (fit != null) {
        return fit.cp(temperature);
      }
    }
    return getCpA() + getCpB() * temperature + getCpC() * Math.pow(temperature, 2) + getCpD() * Math.pow(temperature, 3)
        + getCpE() * Math.pow(temperature, 4);
  }

  /** {@inheritDoc} */
  @Override
  public final double getCv0(double temperature) {
    return getCp0(temperature) - R;
  }

  /** {@inheritDoc} */
  @Override
  public final double getHID(double T) {
    return getHID(T, useIdealGasEnthalpyOfFormation);
  }

  /** {@inheritDoc} */
  @Override
  public final double getHID(double T, boolean includeFormationEnthalpy) {
    double sensible = getSensibleIdealGasEnthalpy(T);
    if (!includeFormationEnthalpy) {
      return sensible;
    }
    if (!hasIdealGasEnthalpyOfFormation()) {
      throw new IllegalStateException("No reviewed ideal-gas formation enthalpy for " + componentName
          + "; supply a value in J/mol at 298.15 K before enabling the formation reference");
    }
    return idealGasEnthalpyOfFormation + (sensible - getSensibleIdealGasEnthalpy(298.15));
  }

  /**
   * Integrate the existing Cp polynomial from the legacy 273.15 K reference.
   *
   * @param T temperature in K
   * @return sensible ideal-gas molar enthalpy in J/mol
   */
  private double getSensibleIdealGasEnthalpy(double T) {
    if (T > CombustionGasCaloric.START) {
      CombustionGasCaloric fit = CombustionGasCaloric.match(this);
      if (fit != null) {
        return getSensibleIdealGasEnthalpy(CombustionGasCaloric.START) + fit.change(T, false);
      }
    }
    return (getCpA() * T + 1.0 / 2.0 * getCpB() * T * T + 1.0 / 3.0 * getCpC() * T * T * T
        + 1.0 / 4.0 * getCpD() * T * T * T * T)
        + 1.0 / 5.0 * getCpE() * T * T * T * T * T
        - (getCpA() * referenceTemperature + 1.0 / 2.0 * getCpB() * referenceTemperature * referenceTemperature
            + 1.0 / 3.0 * getCpC() * referenceTemperature * referenceTemperature * referenceTemperature
            + 1.0 / 4.0 * getCpD() * referenceTemperature * referenceTemperature * referenceTemperature
                * referenceTemperature
            + 1.0 / 5.0 * getCpE() * referenceTemperature * referenceTemperature * referenceTemperature
                * referenceTemperature * referenceTemperature);
  }

  /** {@inheritDoc} */
  @Override
  public final double getEnthalpy(double temperature) {
    return getHID(temperature) * numberOfMolesInPhase + getHresTP(temperature) * numberOfMolesInPhase;
  }

  /** {@inheritDoc} */
  @Override
  public double getIdEntropy(double temperature) {
    if (temperature > CombustionGasCaloric.START) {
      CombustionGasCaloric fit = CombustionGasCaloric.match(this);
      if (fit != null) {
        return getIdEntropy(CombustionGasCaloric.START) + fit.change(temperature, true);
      }
    }
    return (getCpE() * temperature * temperature * temperature * temperature / 4.0
        + getCpD() * temperature * temperature * temperature / 3.0 + getCpC() * temperature * temperature / 2.0
        + getCpB() * temperature + getCpA() * Math.log(temperature)
        - getCpE() * referenceTemperature * referenceTemperature * referenceTemperature * referenceTemperature / 4.0
        - getCpD() * referenceTemperature * referenceTemperature * referenceTemperature / 3.0
        - getCpC() * referenceTemperature * referenceTemperature / 2.0 - getCpB() * referenceTemperature
        - getCpA() * Math.log(referenceTemperature));
  }

  /** {@inheritDoc} */
  @Override
  public double getEntropy(double temperature, double pressure) {
    if (x < 1e-100) {
      return 0.0;
    }
    return numberOfMolesInPhase
        * (getIdEntropy(temperature) - (R * Math.log(pressure / referencePressure)) - R * Math.log(x))
        + getSresTP(temperature) * numberOfMolesInPhase; // 1 bor vaere Z
  }

  /** {@inheritDoc} */
  @Override
  public final String getName() {
    return componentName;
  }

  /** {@inheritDoc} */
  @Override
  public void setAcentricFactor(double val) {
    acentricFactor = val;
    if (getAttractiveTerm() != null) {
      getAttractiveTerm().init();
    }
  }

  /** {@inheritDoc} */
  @Override
  public void setRacketZ(double val) {
    racketZ = val;
  }

  /** {@inheritDoc} */
  @Override
  public void setAttractiveTerm(int i) {
    attractiveTermNumber = i;
  }

  /** {@inheritDoc} */
  @Override
  public AttractiveTermInterface getAttractiveTerm() {
    return null;
  }

  /** {@inheritDoc} */
  @Override
  public final double[] getSchwartzentruberParams() {
    return schwartzentruberParams;
  }

  /** {@inheritDoc} */
  @Override
  public final void setSchwartzentruberParams(int i, double param) {
    schwartzentruberParams[i] = param;
  }

  /** {@inheritDoc} */
  @Override
  public final double[] getTwuCoonParams() {
    return TwuCoonParams;
  }

  /** {@inheritDoc} */
  @Override
  public final void setTwuCoonParams(int i, double param) {
    TwuCoonParams[i] = param;
  }

  /** {@inheritDoc} */
  @Override
  public double fugcoefDiffPresNumeric(PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    double dp = phase.getPressure() / 1.0e5;
    final double temp1 = phase.getComponents()[componentNumber].getFugacityCoefficient();
    phase.setPressure(phase.getPressure() - dp);
    phase.init(numberOfMolesInPhase, numberOfComponents, 1, phase.getBeta());
    phase.getComponents()[componentNumber].fugcoef(phase);
    final double temp2 = phase.getComponents()[componentNumber].getFugacityCoefficient();
    phase.setPressure(phase.getPressure() + dp);
    phase.init(numberOfMolesInPhase, numberOfComponents, 1, phase.getBeta());
    phase.getComponents()[componentNumber].fugcoef(phase);
    dfugdp = (Math.log(temp1) - Math.log(temp2)) / dp;
    return dfugdp;
  }

  /** {@inheritDoc} */
  @Override
  public double fugcoefDiffTempNumeric(PhaseInterface phase, int numberOfComponents, double temperature,
      double pressure) {
    double dt = phase.getTemperature() / 1.0e6;
    final double temp1 = phase.getComponents()[componentNumber].getFugacityCoefficient();
    phase.setTemperature(phase.getTemperature() - dt);
    phase.init(numberOfMolesInPhase, numberOfComponents, 1, phase.getBeta());
    phase.getComponents()[componentNumber].fugcoef(phase);
    final double temp2 = phase.getComponents()[componentNumber].getFugacityCoefficient();
    // phase.setTemperature(phase.getTemperature()+dt);
    // System.out.println("temp " + phase.getTemperature());
    // phase.init(numberOfMolesInPhase, numberOfComponents, 1,
    // phase.getBeta());
    // phase.getComponents()[componentNumber].fugcoef(phase, numberOfComponents,
    // phase.getTemperature(), phase.getPressure());
    dfugdt = (Math.log(temp1) - Math.log(temp2)) / dt;
    return dfugdt;
  }

  /**
   * getIonicDiameter.
   *
   * @return a double
   */
  public final double getIonicDiameter() {
    if (ionicCharge < 0) {
      return paulingAnionicDiameter;
    } else if (ionicCharge > 0) {
      return stokesCationicDiameter;
    } else {
      return lennardJonesMolecularDiameter;
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getStokesCationicDiameter() {
    return stokesCationicDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public void setStokesCationicDiameter(double stokesCationicDiameter) {
    this.stokesCationicDiameter = stokesCationicDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public final double getPaulingAnionicDiameter() {
    return paulingAnionicDiameter;
  }

  /**
   * Setter for property paulingAnionicDiameter.
   *
   * @param paulingAnionicDiameter New value of property paulingAnionicDiameter.
   */
  public void setPaulingAnionicDiameter(double paulingAnionicDiameter) {
    this.paulingAnionicDiameter = paulingAnionicDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public final int getAttractiveTermNumber() {
    return attractiveTermNumber;
  }

  /** {@inheritDoc} */
  @Override
  public double getVoli() {
    return voli;
  }

  /**
   * Setter for the field <code>voli</code>.
   *
   * @param molarVol a double
   */
  public void setVoli(double molarVol) {
    voli = molarVol;
  }

  /**
   * Indexed getter for property matiascopemanParams.
   *
   * @param index Index of the property.
   * @return Value of the property at <CODE>index</CODE>.
   */
  public final double getMatiascopemanParams(int index) {
    return matiascopemanParams[index];
  }

  /** {@inheritDoc} */
  @Override
  public final double[] getMatiascopemanParams() {
    return matiascopemanParams;
  }

  /**
   * Getter for the field <code>matiascopemanParamsPR</code>.
   *
   * @return an array of type double
   */
  public final double[] getMatiascopemanParamsPR() {
    return matiascopemanParamsPR;
  }

  /**
   * Setter for the field <code>matiascopemanParamsPR</code>.
   *
   * @param index a int
   * @param matiascopemanParams a double
   */
  public void setMatiascopemanParamsPR(int index, double matiascopemanParams) {
    this.matiascopemanParamsPR[index] = matiascopemanParams;
  }

  /** {@inheritDoc} */
  @Override
  public void setMatiascopemanParams(int index, double matiascopemanParams) {
    this.matiascopemanParams[index] = matiascopemanParams;
  }

  /** {@inheritDoc} */
  @Override
  public void setMatiascopemanParams(double[] matiascopemanParams) {
    this.matiascopemanParams = matiascopemanParams;
  }

  /** {@inheritDoc} */
  @Override
  public void setFugacityCoefficient(double val) {
    fugacityCoefficient = val;
  }

  /** {@inheritDoc} */
  @Override
  public final int getNumberOfAssociationSites() {
    return numberOfAssociationSites;
  }

  /** {@inheritDoc} */
  @Override
  public void setNumberOfAssociationSites(int numberOfAssociationSites) {
    this.numberOfAssociationSites = numberOfAssociationSites;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationSites(int numberOfSites, String scheme) {
    if (numberOfSites < 0) {
      throw new IllegalArgumentException("Number of association sites must not be negative");
    }
    this.numberOfAssociationSites = numberOfSites;
    this.orginalNumberOfAssociationSites = numberOfSites;
    this.associationScheme = scheme;
  }

  /** {@inheritDoc} */
  @Override
  public void seta(double a) {
    logger.error("no method set a");
  }

  /** {@inheritDoc} */
  @Override
  public void setb(double b) {
    logger.error("no method set b");
  }

  /** {@inheritDoc} */
  @Override
  public final double getAssociationVolume() {
    return associationVolume;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationVolume(double associationVolume) {
    this.associationVolume = associationVolume;
  }

  /** {@inheritDoc} */
  @Override
  public final double getAssociationEnergy() {
    return associationEnergy;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationEnergy(double associationEnergy) {
    this.associationEnergy = associationEnergy;
  }

  /** {@inheritDoc} */
  @Override
  public double getNormalBoilingPoint() {
    return normalBoilingPoint;
  }

  /** {@inheritDoc} */
  @Override
  public double getNormalBoilingPoint(String unit) {
    neqsim.util.unit.TemperatureUnit tempConversion = new neqsim.util.unit.TemperatureUnit(getNormalBoilingPoint(),
        "K");
    return tempConversion.getValue(unit);
  }

  /** {@inheritDoc} */
  @Override
  public void setNormalBoilingPoint(double normalBoilingPoint) {
    this.normalBoilingPoint = normalBoilingPoint;
  }

  /**
   * Getter for property standardDensity.
   *
   * @return Value of property standardDensity.
   */
  public double getStandardDensity() {
    return standardDensity;
  }

  /**
   * Setter for property standardDensity.
   *
   * @param standardDensity New value of property standardDensity.
   */
  public void setStandardDensity(double standardDensity) {
    this.standardDensity = standardDensity;
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineASolid() {
    return AntoineASolid;
  }

  /** {@inheritDoc} */
  @Override
  public void setAntoineASolid(double AntoineASolid) {
    this.AntoineASolid = AntoineASolid;
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineBSolid() {
    return AntoineBSolid;
  }

  /** {@inheritDoc} */
  @Override
  public void setAntoineBSolid(double AntoineBSolid) {
    this.AntoineBSolid = AntoineBSolid;
  }

  /** {@inheritDoc} */
  @Override
  public double getAntoineCSolid() {
    return AntoineBSolid;
  }

  /** {@inheritDoc} */
  @Override
  public void setAntoineCSolid(double AntoineCSolid) {
    this.AntoineCSolid = AntoineCSolid;
  }

  /** {@inheritDoc} */
  @Override
  public final double getSolidVaporPressure(double temperature) {
    if (Math.abs(AntoineCSolid) < 1e-10) {
      return Math.exp(AntoineASolid + AntoineBSolid / temperature);
    } else {
      return Math.pow(10.0, AntoineASolid - AntoineBSolid / (temperature + AntoineCSolid));
    }
  }

  /** {@inheritDoc} */
  @Override
  public final double getSolidVaporPressuredT(double temperature) {
    if (Math.abs(AntoineCSolid) < 1e-10) {
      return -AntoineBSolid / (temperature * temperature) * Math.exp(AntoineASolid + AntoineBSolid / temperature);
    } else {
      return AntoineBSolid * Math.log(10)
          * Math.pow((1 / 10), (AntoineASolid - AntoineBSolid / (temperature + AntoineCSolid)))
          * Math.pow(10, AntoineASolid) / Math.pow((temperature + AntoineCSolid), 2);
    }
  }

  /** {@inheritDoc} */
  @Override
  public final double getSphericalCoreRadius() {
    return sphericalCoreRadius;
  }

  /** {@inheritDoc} */
  @Override
  public void setComponentName(java.lang.String componentName) {
    this.componentName = componentName;
  }

  /** {@inheritDoc} */
  @Override
  public void setLennardJonesEnergyParameter(double lennardJonesEnergyParameter) {
    this.lennardJonesEnergyParameter = lennardJonesEnergyParameter;
  }

  /** {@inheritDoc} */
  @Override
  public void setLennardJonesMolecularDiameter(double lennardJonesMolecularDiameter) {
    this.lennardJonesMolecularDiameter = lennardJonesMolecularDiameter;
  }

  /** {@inheritDoc} */
  @Override
  public void setSphericalCoreRadius(double sphericalCoreRadius) {
    this.sphericalCoreRadius = sphericalCoreRadius;
  }

  /** {@inheritDoc} */
  @Override
  public boolean calcActivity() {
    return calcActivity != 0;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isIsTBPfraction() {
    return isTBPfraction;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHydrocarbon() {
    return isIsTBPfraction() || isPlusFraction || componentType.equalsIgnoreCase("HC");
  }

  /** {@inheritDoc} */
  @Override
  public void setIsTBPfraction(boolean isTBPfraction) {
    setIsAllTypesFalse();
    this.isTBPfraction = isTBPfraction;
  }

  /**
   * setIsAllTypesFalse.
   */
  protected void setIsAllTypesFalse() {
    this.isTBPfraction = false;
    this.isPlusFraction = false;
    this.isNormalComponent = false;
    this.isIon = false;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isIsPlusFraction() {
    return isPlusFraction;
  }

  /** {@inheritDoc} */
  @Override
  public void setIsPlusFraction(boolean isPlusFraction) {
    setIsAllTypesFalse();
    this.isPlusFraction = isPlusFraction;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isIsNormalComponent() {
    return isNormalComponent;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isInert() {
    return componentType.equalsIgnoreCase("inert");
  }

  /** {@inheritDoc} */
  @Override
  public void setIsNormalComponent(boolean isNormalComponent) {
    setIsAllTypesFalse();
    this.isNormalComponent = isNormalComponent;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isIsIon() {
    if (componentType.equalsIgnoreCase("ion")) {
      setIsIon(true);
    }
    return isIon;
  }

  /** {@inheritDoc} */
  @Override
  public void setIsIon(boolean isIon) {
    setIsAllTypesFalse();
    this.isIon = isIon;
  }

  /** {@inheritDoc} */
  @Override
  public void setNormalLiquidDensity(double normalLiquidDensity) {
    this.normalLiquidDensity = normalLiquidDensity;
  }

  /** {@inheritDoc} */
  @Override
  public void setMolarMass(double molarMass) {
    this.molarMass = molarMass;
  }

  /** {@inheritDoc} */
  @Override
  public void setMolarMass(double value, String unit) {
    double refMolarMass = value;
    double conversionFactor = 1.0;
    switch (unit) {
    case "kg/mol":
      conversionFactor = 1.0;
      break;
    case "gr/mol":
      conversionFactor = 1000.0;
      break;
    case "lbm/lbmol":
      conversionFactor = 1000.0;
      break;
    default:
      throw new RuntimeException("unit not supported " + unit);
    }
    molarMass = refMolarMass * 1.0 / conversionFactor;
  }

  /** {@inheritDoc} */
  @Override
  public final boolean doSolidCheck() {
    return solidCheck;
  }

  /** {@inheritDoc} */
  @Override
  public void setSolidCheck(boolean checkForSolids) {
    this.solidCheck = checkForSolids;
  }

  /** {@inheritDoc} */
  @Override
  public java.lang.String getAssociationScheme() {
    return associationScheme;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationScheme(java.lang.String associationScheme) {
    this.associationScheme = associationScheme;
  }

  /** {@inheritDoc} */
  @Override
  public java.lang.String getComponentType() {
    // Report the type without storing it: the stored database type ("HC", "inert", ...) is what
    // isHydrocarbon() and isInert() read, and must survive a call of this getter.
    if (isTBPfraction) {
      return "TBP";
    } else if (isPlusFraction) {
      return "plus";
    } else if (isNormalComponent) {
      return "normal";
    } else if (isIon) {
      return "ion";
    }
    return componentType;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasHenryCorrelation() {
    if (henryCoefParameter == null || henryCoefParameter.length != 4) {
      return false;
    }
    boolean nonzero = false;
    for (double parameter : henryCoefParameter) {
      if (!Double.isFinite(parameter)) {
        return false;
      }
      nonzero |= parameter != 0.0;
    }
    // Historical 900/0/0/0 rows are absence markers, never measured insolubility.
    return nonzero && !(henryCoefParameter[0] >= 700.0 && henryCoefParameter[1] == 0.0 && henryCoefParameter[2] == 0.0
        && henryCoefParameter[3] == 0.0);
  }

  /** {@inheritDoc} */
  @Override
  public double getHenryCoef(double temperature) {
    if (!hasHenryCorrelation() || !Double.isFinite(temperature) || temperature <= 0.0) {
      return Double.NaN;
    }
    double logarithm = henryCoefParameter[0] + henryCoefParameter[1] / temperature
        + henryCoefParameter[2] * Math.log(temperature) + henryCoefParameter[3] * temperature + Math.log(1.802);
    double coefficient = Math.exp(logarithm);
    return Double.isFinite(coefficient) && coefficient > 0.0 ? coefficient : Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public double getHenryCoefdT(double temperature) {
    double coefficient = getHenryCoef(temperature);
    if (!Double.isFinite(coefficient)) {
      return Double.NaN;
    }
    double derivative = coefficient * (-henryCoefParameter[1] / (temperature * temperature)
        + henryCoefParameter[2] / temperature + henryCoefParameter[3]);
    return Double.isFinite(derivative) ? derivative : Double.NaN;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getHenryCoefParameter() {
    return this.henryCoefParameter;
  }

  /** {@inheritDoc} */
  @Override
  public void setHenryCoefParameter(double[] henryCoefParameter) {
    this.henryCoefParameter = henryCoefParameter;
  }

  /** {@inheritDoc} */
  @Override
  public double[] getMatiascopemanSolidParams() {
    return this.matiascopemanSolidParams;
  }

  /**
   * Setter for property matiascopemanSolidParams.
   *
   * @param matiascopemanSolidParams New value of property matiascopemanSolidParams.
   */
  public void setMatiascopemanSolidParams(double[] matiascopemanSolidParams) {
    this.matiascopemanSolidParams = matiascopemanSolidParams;
  }

  /** {@inheritDoc} */
  @Override
  public double getPureComponentCpSolid(double temperature) {
    // unit J/mol*K DIPPR function
    return 1. / 1000.0 * (CpSolid[0] + CpSolid[1] * temperature + CpSolid[2] * Math.pow(temperature, 2.0)
        + CpSolid[3] * Math.pow(temperature, 3.0) + CpSolid[4] * Math.pow(temperature, 4.0));
  }

  // A^2/(1-Tr)+B-2*A*C*(1-Tr)-A*D*(1-Tr)^2-C^2*(1-Tr)^3/3-C*D*(1-Tr)^4/2-D^2*(1-Tr)^5/5
  /** {@inheritDoc} */
  @Override
  public double getPureComponentCpLiquid(double temperature) {
    // unit J/mol*K DIPPR function
    return 1. / 1000.0 * (CpLiquid[0] + CpLiquid[1] * temperature + CpLiquid[2] * Math.pow(temperature, 2.0)
        + CpLiquid[3] * Math.pow(temperature, 3.0) + CpLiquid[4] * Math.pow(temperature, 4.0));
  }

  /** {@inheritDoc} */
  @Override
  public void setCriticalVolume(double criticalVolume) {
    this.criticalVolume = criticalVolume;
  }

  /** {@inheritDoc} */
  @Override
  public double getCostaldCharacteristicVolume() {
    return costaldCharacteristicVolume;
  }

  /** {@inheritDoc} */
  @Override
  public void setCostaldCharacteristicVolume(double costaldCharacteristicVolume) {
    this.costaldCharacteristicVolume = costaldCharacteristicVolume;
  }

  /** {@inheritDoc} */
  @Override
  public double getCriticalViscosity() {
    return criticalViscosity;
  }

  /** {@inheritDoc} */
  @Override
  public void setCriticalViscosity(double criticalViscosity) {
    this.criticalViscosity = criticalViscosity;
  }

  // return mol/litre
  /** {@inheritDoc} */
  @Override
  public double getMolarity(PhaseInterface phase) {
    return x * 1.0 / (phase.getMolarVolume() * 1e-5) / 1e3;
  }

  // Legacy solution-mass basis; activity-model subclasses retain their own standard-state overrides.
  /** {@inheritDoc} */
  @Override
  public double getMolality(PhaseInterface phase) {
    return getMolarity(phase) / (phase.getDensity() / 1.0e3);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isHydrateFormer() {
    return isIsHydrateFormer();
  }

  /** {@inheritDoc} */
  @Override
  public void setIsHydrateFormer(boolean isHydrateFormer) {
    this.isHydrateFormer = isHydrateFormer;
  }

  /** {@inheritDoc} */
  @Override
  public double getmSAFTi() {
    return mSAFTi;
  }

  /** {@inheritDoc} */
  @Override
  public void setmSAFTi(double mSAFTi) {
    this.mSAFTi = mSAFTi;
  }

  /** {@inheritDoc} */
  @Override
  public double getSigmaSAFTi() {
    return sigmaSAFTi;
  }

  /** {@inheritDoc} */
  @Override
  public void setSigmaSAFTi(double sigmaSAFTi) {
    this.sigmaSAFTi = sigmaSAFTi;
  }

  /** {@inheritDoc} */
  @Override
  public double getEpsikSAFT() {
    return epsikSAFT;
  }

  /** {@inheritDoc} */
  @Override
  public void setEpsikSAFT(double epsikSAFT) {
    this.epsikSAFT = epsikSAFT;
  }

  /** {@inheritDoc} */
  @Override
  public double getLambdaRSAFTVRMie() {
    return lambdaRSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public void setLambdaRSAFTVRMie(double lambdaRSAFTVRMie) {
    this.lambdaRSAFTVRMie = lambdaRSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getLambdaASAFTVRMie() {
    return lambdaASAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public void setLambdaASAFTVRMie(double lambdaASAFTVRMie) {
    this.lambdaASAFTVRMie = lambdaASAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getmSAFTVRMie() {
    return mSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public void setmSAFTVRMie(double mSAFTVRMie) {
    this.mSAFTVRMie = mSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getSigmaSAFTVRMie() {
    return sigmaSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public void setSigmaSAFTVRMie(double sigmaSAFTVRMie) {
    this.sigmaSAFTVRMie = sigmaSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getEpsikSAFTVRMie() {
    return epsikSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public void setEpsikSAFTVRMie(double epsikSAFTVRMie) {
    this.epsikSAFTVRMie = epsikSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getAssociationVolumeSAFT() {
    return associationVolumeSAFT;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationVolumeSAFT(double associationVolumeSAFT) {
    this.associationVolumeSAFT = associationVolumeSAFT;
  }

  /** {@inheritDoc} */
  @Override
  public double getAssociationEnergySAFT() {
    return associationEnergySAFT;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationEnergySAFT(double associationEnergySAFT) {
    this.associationEnergySAFT = associationEnergySAFT;
  }

  /** {@inheritDoc} */
  @Override
  public double getAssociationEnergySAFTVRMie() {
    return associationEnergySAFTVRMie > 0 ? associationEnergySAFTVRMie : associationEnergySAFT;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationEnergySAFTVRMie(double associationEnergySAFTVRMie) {
    this.associationEnergySAFTVRMie = associationEnergySAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getAssociationVolumeSAFTVRMie() {
    return associationVolumeSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public void setAssociationVolumeSAFTVRMie(double associationVolumeSAFTVRMie) {
    this.associationVolumeSAFTVRMie = associationVolumeSAFTVRMie;
  }

  /** {@inheritDoc} */
  @Override
  public double getCriticalCompressibilityFactor() {
    return criticalCompressibilityFactor;
  }

  /** {@inheritDoc} */
  @Override
  public void setCriticalCompressibilityFactor(double criticalCompressibilityFactor) {
    this.criticalCompressibilityFactor = criticalCompressibilityFactor;
  }

  /** {@inheritDoc} */
  @Override
  public double getSurfaceTenisionInfluenceParameter(double temperature) {
    return 1.0;
  }

  /** {@inheritDoc} */
  @Override
  public void setSurfTensInfluenceParam(int factNum, double val) {
    surfTensInfluenceParam[factNum] = val;
  }

  /** {@inheritDoc} */
  @Override
  public double getSurfTensInfluenceParam(int factNum) {
    return surfTensInfluenceParam[factNum];
  }

  /** {@inheritDoc} */
  @Override
  public boolean isWaxFormer() {
    return waxFormer;
  }

  /** {@inheritDoc} */
  @Override
  public void setWaxFormer(boolean waxFormer) {
    this.waxFormer = waxFormer;
  }

  /** {@inheritDoc} */
  @Override
  public void setHeatOfFusion(double heatOfFusion) {
    this.heatOfFusion = heatOfFusion;
  }

  /** {@inheritDoc} */
  @Override
  public void setTriplePointTemperature(double triplePointTemperature) {
    this.triplePointTemperature = triplePointTemperature;
  }

  /** {@inheritDoc} */
  @Override
  public void setComponentType(String componentType) {
    this.componentType = componentType;
    if (componentType.equalsIgnoreCase("TBP")) {
      setIsTBPfraction(true);
    }
  }

  /**
   * isIsHydrateFormer.
   *
   * @return the isHydrateFormer
   */
  public boolean isIsHydrateFormer() {
    return isHydrateFormer;
  }

  /**
   * Getter for the field <code>referenceEnthalpy</code>.
   *
   * @return the referenceEnthalpy
   */
  public double getReferenceEnthalpy() {
    return referenceEnthalpy;
  }

  /**
   * Setter for the field <code>referenceEnthalpy</code>.
   *
   * @param referenceEnthalpy the referenceEnthalpy to set
   */
  public void setReferenceEnthalpy(double referenceEnthalpy) {
    this.referenceEnthalpy = referenceEnthalpy;
  }

  /** {@inheritDoc} */
  @Override
  public double getCpA() {
    return CpA;
  }

  /** {@inheritDoc} */
  @Override
  public void setCpA(double CpA) {
    this.CpA = CpA;
  }

  /** {@inheritDoc} */
  @Override
  public double getCpB() {
    return CpB;
  }

  /** {@inheritDoc} */
  @Override
  public void setCpB(double CpB) {
    this.CpB = CpB;
  }

  /** {@inheritDoc} */
  @Override
  public double getCpC() {
    return CpC;
  }

  /** {@inheritDoc} */
  @Override
  public void setCpC(double CpC) {
    this.CpC = CpC;
  }

  /** {@inheritDoc} */
  @Override
  public double getCpD() {
    return CpD;
  }

  /** {@inheritDoc} */
  @Override
  public void setCpD(double CpD) {
    this.CpD = CpD;
  }

  /** {@inheritDoc} */
  @Override
  public String getFormulae() {
    return formulae;
  }

  /** {@inheritDoc} */
  @Override
  public void setFormulae(String formulae) {
    this.formulae = formulae;
  }

  /** {@inheritDoc} */
  @Override
  public String getCASnumber() {
    return CASnumber;
  }

  /** {@inheritDoc} */
  @Override
  public void setCASnumber(String CASnumber) {
    this.CASnumber = CASnumber;
  }

  /** {@inheritDoc} */
  @Override
  public int getOrginalNumberOfAssociationSites() {
    return orginalNumberOfAssociationSites;
  }

  /** {@inheritDoc} */
  @Override
  public double getdrhodN() {
    return molarMass;
  }

  /** {@inheritDoc} */
  @Override
  public double getCpE() {
    return CpE;
  }

  /** {@inheritDoc} */
  @Override
  public void setCpE(double CpE) {
    this.CpE = CpE;
  }

  /** {@inheritDoc} */
  @Override
  public double getRacketZCPA() {
    return racketZCPA;
  }

  /** {@inheritDoc} */
  @Override
  public void setRacketZCPA(double racketZCPA) {
    this.racketZCPA = racketZCPA;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrectionT() {
    return volumeCorrectionT;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrection() {
    return volumeCorrection != null ? volumeCorrection : 0.0;
  }

  /**
   * Returns the explicitly configured volume correction, independently of the model default.
   *
   * @return configured correction, or an empty value if the equation of state supplies it
   */
  public java.util.OptionalDouble getExplicitVolumeCorrection() {
    return volumeCorrection == null ? java.util.OptionalDouble.empty() : java.util.OptionalDouble.of(volumeCorrection);
  }

  /**
   * Check if a volume correction has been explicitly specified.
   *
   * @return {@code true} if an explicit correction value has been provided.
   */
  protected boolean hasVolumeCorrection() {
    return volumeCorrection != null;
  }

  /** {@inheritDoc} */
  @Override
  public void setVolumeCorrectionConst(double getVolumeCorrectionConst) {
    this.volumeCorrectionConst = getVolumeCorrectionConst;
    this.volumeCorrection = null;
  }

  /** {@inheritDoc} */
  @Override
  public void setVolumeCorrection(double volumeCorrection) {
    this.volumeCorrection = volumeCorrection;
  }

  /** {@inheritDoc} */
  @Override
  public void setVolumeCorrectionT(double volumeCorrectionT) {
    this.volumeCorrectionT = volumeCorrectionT;
  }

  /** {@inheritDoc} */
  @Override
  public double getVolumeCorrectionT_CPA() {
    return volumeCorrectionT_CPA;
  }

  /** {@inheritDoc} */
  @Override
  public void setVolumeCorrectionT_CPA(double volumeCorrectionT_CPA) {
    this.volumeCorrectionT_CPA = volumeCorrectionT_CPA;
  }

  /** {@inheritDoc} */
  @Override
  public void setIdealGasEnthalpyOfFormation(double idealGasEnthalpyOfFormation) {
    setIdealGasEnthalpyOfFormation(idealGasEnthalpyOfFormation, "user-supplied");
  }

  /** {@inheritDoc} */
  @Override
  public void setIdealGasEnthalpyOfFormation(double value, String source) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException("Formation enthalpy must be finite, in J/mol at 298.15 K");
    }
    this.idealGasEnthalpyOfFormation = value;
    formationEnthalpySource = source;
  }

  /** {@inheritDoc} */
  @Override
  public boolean hasIdealGasEnthalpyOfFormation() {
    return formationEnthalpySource != null && !formationEnthalpySource.trim().isEmpty()
        && Double.isFinite(idealGasEnthalpyOfFormation) && getIonicCharge() == 0;
  }

  /** {@inheritDoc} */
  @Override
  public String getFormationEnthalpySource() {
    return formationEnthalpySource == null ? "" : formationEnthalpySource;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isUsingIdealGasEnthalpyOfFormation() {
    return useIdealGasEnthalpyOfFormation;
  }

  /** {@inheritDoc} */
  @Override
  public void setUseIdealGasEnthalpyOfFormation(boolean useFormationEnthalpy) {
    if (useFormationEnthalpy == useIdealGasEnthalpyOfFormation) {
      return;
    }
    if (useFormationEnthalpy) {
      getHID(298.15, true); // Validate before changing the reference.
    }
    useIdealGasEnthalpyOfFormation = useFormationEnthalpy;
  }

  /** {@inheritDoc} */
  @Override
  public double getFlowRate(String flowunit) {
    if (flowunit.equals("kg/sec")) {
      return numberOfMolesInPhase * getMolarMass();
    } else if (flowunit.equals("kg/min")) {
      return numberOfMolesInPhase * getMolarMass() * 60.0;
    } else if (flowunit.equals("kg/hr")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0;
    } else if (flowunit.equals("tonnes/year")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0 * 24.0 * 365.0 / 1000.0;
    } else if (flowunit.equals("m3/sec")) {
      return getVoli() / 1.0e5;
    } else if (flowunit.equals("m3/min")) {
      return getVoli() / 1.0e5 * 60.0;
    } else if (flowunit.equals("m3/hr")) {
      return getVoli() / 1.0e5 * 3600.0;
    } else if (flowunit.equals("mole/sec") || flowunit.equals("mol/sec")) {
      return numberOfMolesInPhase;
    } else if (flowunit.equals("mole/min") || flowunit.equals("mol/min")) {
      return numberOfMolesInPhase * 60.0;
    } else if (flowunit.equals("mole/hr") || flowunit.equals("mol/hr")) {
      return numberOfMolesInPhase * 3600.0;
    } else if (flowunit.equals("kmole/sec") || flowunit.equals("kmol/sec")) {
      return numberOfMolesInPhase / 1000.0;
    } else if (flowunit.equals("kmole/min") || flowunit.equals("kmol/min")) {
      return numberOfMolesInPhase * 60.0 / 1000.0;
    } else if (flowunit.equals("kmole/hr") || flowunit.equals("kmol/hr")) {
      return numberOfMolesInPhase * 3600.0 / 1000.0;
    } else if (flowunit.equals("kmole/day") || flowunit.equals("kmol/day")) {
      return numberOfMolesInPhase * 3600.0 * 24.0 / 1000.0;
    } else if (flowunit.equals("lbmole/hr") || flowunit.equals("lbmol/hr")) {
      return numberOfMolesInPhase * 3600.0 / 1000.0 * 2.20462262;
    } else if (flowunit.equals("lb/hr")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0 * 2.20462262;
    } else if (flowunit.equals("barrel/day") || flowunit.equals("bbl/day")) {
      return numberOfMolesInPhase * getMolarMass() * 3600.0 * 24.0 * 2.20462262 * 0.068;
    } else {
      throw new RuntimeException("failed.. unit: " + flowunit + " not supported. Supported units: kg/sec, kg/min, "
          + "kg/hr, tonnes/year, m3/sec, m3/min, m3/hr, mole/sec, mol/sec, mole/min, "
          + "mol/min, mole/hr, mol/hr, kmole/sec, kmol/sec, kmole/min, kmol/min, "
          + "kmole/hr, kmol/hr, kmole/day, kmol/day, lbmole/hr, lbmol/hr, lb/hr, " + "barrel/day, bbl/day");
    }
  }

  /** {@inheritDoc} */
  @Override
  public double getTotalFlowRate(String flowunit) {
    if (flowunit.equals("kg/sec")) {
      return numberOfMoles * getMolarMass();
    } else if (flowunit.equals("kg/min")) {
      return numberOfMoles * getMolarMass() * 60.0;
    } else if (flowunit.equals("kg/hr")) {
      return numberOfMoles * getMolarMass() * 3600.0;
    } else if (flowunit.equals("mole/sec") || flowunit.equals("mol/sec")) {
      return numberOfMoles;
    } else if (flowunit.equals("mole/min") || flowunit.equals("mol/min")) {
      return numberOfMoles * 60.0;
    } else if (flowunit.equals("mole/hr") || flowunit.equals("mol/hr")) {
      return numberOfMoles * 3600.0;
    } else if (flowunit.equals("kmole/sec") || flowunit.equals("kmol/sec")) {
      return numberOfMoles / 1000.0;
    } else if (flowunit.equals("kmole/min") || flowunit.equals("kmol/min")) {
      return numberOfMoles * 60.0 / 1000.0;
    } else if (flowunit.equals("kmole/hr") || flowunit.equals("kmol/hr")) {
      return numberOfMoles * 3600.0 / 1000.0;
    } else if (flowunit.equals("kmole/day") || flowunit.equals("kmol/day")) {
      return numberOfMoles * 3600.0 * 24.0 / 1000.0;
    } else if (flowunit.equals("lbmole/hr") || flowunit.equals("lbmol/hr")) {
      return numberOfMoles * 3600.0 / 1000.0 * 2.20462262;
    } else if (flowunit.equals("lb/hr")) {
      return numberOfMoles * getMolarMass() * 3600.0 * 2.20462262;
    } else if (flowunit.equals("barrel/day") || flowunit.equals("bbl/day")) {
      return numberOfMoles * getMolarMass() * 3600.0 * 24.0 * 2.20462262 * 0.068;
    } else {
      throw new RuntimeException("failed.. unit: " + flowunit + " not supported. Supported units: kg/sec, kg/min, "
          + "kg/hr, mole/sec, mol/sec, mole/min, mol/min, mole/hr, mol/hr, "
          + "kmole/sec, kmol/sec, kmole/min, kmol/min, kmole/hr, kmol/hr, "
          + "kmole/day, kmol/day, lbmole/hr, lbmol/hr, lb/hr, barrel/day, bbl/day");
    }
  }

  /**
   * Indexed getter for property matiascopemanParamsUMRPRU.
   *
   * @return array of doubles
   */
  public final double[] getMatiascopemanParamsUMRPRU() {
    return matiascopemanParamsUMRPRU;
  }

  /**
   * Getter for the five-parameter Mathias-Copeman coefficients of the UMR-CPA model.
   *
   * @return array of five doubles with the UMR-CPA Mathias-Copeman coefficients c1..c5
   */
  public final double[] getMatiascopemanParamsUMRCPA() {
    return matiascopemanParamsUMRCPA;
  }

  /** {@inheritDoc} */
  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (obj == null || getClass() != obj.getClass()) {
      return false;
    }
    Component other = (Component) obj;
    return Double.compare(criticalPressure, other.criticalPressure) == 0
        && Double.compare(criticalTemperature, other.criticalTemperature) == 0
        && Double.compare(molarMass, other.molarMass) == 0 && Double.compare(acentricFactor, other.acentricFactor) == 0
        && componentName.equals(other.componentName) && index == other.index
        && Double.compare(normalLiquidDensity, other.normalLiquidDensity) == 0
        && Double.compare(criticalVolume, other.criticalVolume) == 0 && Double.compare(racketZ, other.racketZ) == 0
        && Double.compare(K, other.K) == 0 && Double.compare(x, other.x) == 0 && Double.compare(z, other.z) == 0
        && Double.compare(numberOfMoles, other.numberOfMoles) == 0
        && Double.compare(numberOfMolesInPhase, other.numberOfMolesInPhase) == 0
        && componentType.equals(other.componentType) && Double.compare(associationVolume, other.associationVolume) == 0
        && Double.compare(associationEnergy, other.associationEnergy) == 0 && Double.compare(aCPA, other.aCPA) == 0
        && Double.compare(bCPA, other.bCPA) == 0 && Double.compare(mCPA, other.mCPA) == 0
        && Double.compare(srkacentricFactor, other.srkacentricFactor) == 0
        && referenceStateType.equals(other.referenceStateType) && associationScheme.equals(other.associationScheme)
        && ((CASnumber == null && other.CASnumber == null) || (CASnumber != null && CASnumber.equals(other.CASnumber)));
  }
}
