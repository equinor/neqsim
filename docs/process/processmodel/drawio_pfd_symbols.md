---
title: draw.io PFD symbol map
description: Which ISO 10628-style symbol the draw.io PFD exporter uses for each NeqSim unit operation class.
---

Generated from `DrawioSymbolClassifier` (NeqSim 3.30.0 classes). Symbols are drawn close to ISO 10628-2 (equipment), ISA 5.1 (instruments) and IEC 60617 (electrical); conformity with a specific edition is not certified. Override per unit with `setSymbol(unitName, symbolKey)`. Classification walks the class hierarchy, so subclasses inherit the parent symbol, and `DrawioPfdExporterTest.everyUnitOperationHasADrawingRule` fails when a class has no rule. The `process-report` drawings use the same rules from `devtools/psr_templates/equipment_symbols.json`; after a rule change, `DrawioSymbolMapExportTest` fails and writes the new file to copy.

| Symbol | Drawn as | NeqSim unit operations (description) |
|---|---|---|
| `actuated_valve` | valve with on/off (piston) actuator | BlowdownValve=Blowdown valve, ESDValve=ESD valve, HIPPSValve=HIPPS valve, PSDValve=PSD valve |
| `adsorber_bed` | vessel with fixed bed (hatched) | AdsorptionBed=Adsorber, MercuryRemovalBed=Mercury removal bed, PSACascade=PSA unit, PressureSwingAdsorptionBed=Adsorber, SimpleAdsorber=Adsorber |
| `air_cooler` | air-cooled exchanger with fan | AirCooler=Air cooler |
| `battery` | IEC 60617 battery | BatteryStorage=Battery storage |
| `boiler_hrsg` | heat recovery boiler | HRSG=Heat recovery steam generator |
| `centrifuge` | separator with rotating bowl | SolidsCentrifuge=Centrifuge |
| `check_valve` | non-return valve | CheckValve=Check valve |
| `column_extraction` | column with perforated plates | LiquidLiquidExtractor=Liquid-liquid extractor |
| `column_packed` | ISO 10628-2 column with packing | AbsorptionColumn=Absorber, RateBasedAbsorber=Absorber, SimpleAbsorber=Absorber, SimpleAmineAbsorber=Absorber, SimpleTEGAbsorber=Absorber, PackedColumn=Packed column, RateBasedPackedColumn=Packed column |
| `column_trays` | ISO 10628-2 column with trays | SimpleAmineRegenerator=Regenerator, StrippingColumn=Stripper, WaterStripperColumn=Stripper, DistillationColumn=Distillation column, ScrubColumn=Distillation column, ShortcutDistillationColumn=Distillation column |
| `compressor` | ISO 10628-2 compressor (turbo) | Compressor, CompressorTrain=Compressor train, MinimumFlowSpill=Compressor with minimum-flow spill |
| `control_valve` | valve with diaphragm actuator | ControlValve=Control valve, LevelControlValve=Control valve, PressureControlValve=Control valve |
| `dryer` | dryer | Dryer |
| `ejector` | ISO 10628-2 jet pump / ejector | Ejector, JetPump=Jet pump |
| `electrolyzer` | electrochemical cell | CO2Electrolyzer=Electrolyzer, Electrolyzer, FuelCell=Fuel cell |
| `evaporator` | evaporator with calandria | MultiEffectEvaporator=Evaporator |
| `expander` | ISO 10628-2 turbine / expander | Expander, ExpanderOld=Expander |
| `filter` | ISO 10628-2 filter (dashed filter medium) | CharCoalFilter=Filter, Filter, SulfurFilter=Filter, PressureFilter=Filter, RotaryVacuumFilter=Filter, ScrewPress=Screw press |
| `fired_heater` | fired heater with coil and burner | FiredHeater=Fired heater, MultiBurnerFiredHeater=Fired heater |
| `flare` | flare stack | Flare, FlareStack=Flare |
| `flotation_unit` | open basin with gas bubbles | GasFlotationUnit=Gas flotation unit |
| `furnace` | furnace with tubes and burners | BiomassGasifier=Furnace, FiniteRateCombustionReactor=Furnace, FurnaceBurner=Furnace, PyrolysisReactor=Furnace, ReformerFurnace=Furnace, SyngasBurnerZone=Furnace, ClausReactionFurnace=Furnace, ThermalIncinerator=Furnace |
| `gas_turbine` | compressor, combustor, turbine | GasTurbine=Gas turbine, GasTurbineVendorPerformance=Gas turbine, GasTurbineUnit=Gas turbine |
| `gearbox` | gearbox | Gearbox |
| `generator` | IEC 60617 generator (G) | CommittedEnergyGenerator=Generator, Generator |
| `heat_exchanger` | shell and tube exchanger | HeatExchanger=Heat exchanger, ReactiveWasteHeatBoiler=Waste heat boiler |
| `heater_cooler` | ISO 10628-2 heat exchanger (circle, crossing coil) | Condenser, Cooler, Heater, NeqHeater=Heater, SteamHeater=Heater, WaterCooler=Cooler, SulfurCondenser=Sulfur condenser |
| `hydrocyclone` | ISO 10628-2 cyclone/hydrocyclone | Hydrocyclone, Hydrocyclone |
| `injection_point` | chemical injection quill | InhibitorInjectionPoint=Chemical injection, H2SScavenger=H2S scavenger injection |
| `inverter` | IEC 60617 converter | Inverter |
| `junction` | line junction (tee) | Mixer=Mixing point, StaticMixer=Mixing point, StaticNeqMixer=Mixing point, StaticPhaseMixer=Mixing point, Splitter=Split point |
| `manifold` | header | Manifold |
| `membrane` | membrane module (diagonal membrane) | MembraneSeparator=Membrane separator |
| `motor` | IEC 60617 motor (M) | ElectricMotor=Electric motor |
| `multistream_hx` | plate-fin / multi-stream exchanger | LNGHeatExchanger=Multi-stream heat exchanger, MultiStreamHeatExchanger=Multi-stream heat exchanger, MultiStreamHeatExchanger2=Multi-stream heat exchanger |
| `orifice` | restriction orifice | Orifice=Restriction orifice, PressureDrop=Pressure drop |
| `package_unit` | package / system boundary (dashed) | FieldWellNetworkProcessUnit=Pipe network, LoopedPipeNetwork=Pipe network, PipeFlowNetwork=Pipe network, WellFlowlineNetwork=Pipe network, CombinedCycleSystem=Combined cycle, OffshoreEnergySystem=Power system, PlatformPowerSystemUnit=Power system, SulfurRecoveryUnit=Sulfur recovery unit, TailGasTreatmentUnit=Sulfur recovery unit, BiogasUpgrader=Biogas upgrader, FuelGasSystem=Utility system, LubeOilSystem=Utility system, UtilityAirSystem=Utility system, ProducedWaterTreatmentTrain=Produced water treatment, AdsorptionDehydrationlModule=Process module, CO2RemovalModule=Process module, DPCUModule=Process module, GlycolDehydrationlModule=Process module, MEGReclaimerModule=Process module, MixerGasProcessingModule=Process module, PropaneCoolingModule=Process module, SeparationTrainModule=Process module, SeparationTrainModuleSimple=Process module, WellFluidModule=Process module |
| `pipeline` | pipeline (break mark = long line) | AdiabaticPipe=Pipeline, AdiabaticTwoPhasePipe=Pipeline, IncompressiblePipeFlow=Pipeline, MultiphasePipe=Pipeline, OnePhasePipeLine=Pipeline, PipeBeggsAndBrills=Pipeline, PipeGray=Pipeline, PipeHagedornBrown=Pipeline, PipeMukherjeeAndBrill=Pipeline, Pipeline, SimpleTPoutPipeline=Pipeline, TopsidePiping=Pipeline, TwoFluidPipe=Pipeline, TwoPhasePipeLine=Pipeline, VfpPipeline=Pipeline, WaterHammerPipe=Pipeline, TransientPipe=Pipeline, FlexiblePipe=Flowline, SimpleFlowLine=Flowline, SubseaJumper=Flowline |
| `process_block` | ISO 10628-1 block (process unit) | ReactiveTray=Column stage, SimpleTray=Column stage, VLSolidTray=Column stage, EnergyConverter=Energy converter, LoadMappedEnergyConverter=Energy converter, PrimeMover=Prime mover, ThermalUtilityConsumer=Thermal utility, ThermalUtilitySource=Thermal utility, BioFeedstockPreparation=Feedstock preparation, ComponentCaptureUnit=Component capture, ComponentSplitter=Component splitter, NeqSimUnit=Process unit, DexpiProcessUnit=Process unit, DexpiProcessUnit=Process unit |
| `pump` | ISO 10628-2 pump, general / centrifugal | ESPPump=Electric submersible pump, Pump |
| `pump_positive_displacement` | positive displacement pump | SuckerRodPump=Sucker-rod pump |
| `reactor_fixed_bed` | vessel with catalyst bed | AmmoniaSynthesisReactor=Reactor, AutothermalReformer=Reactor, CO2ImpurityKineticReactor=Reactor, GibbsReactor=Reactor, GibbsReactorCO2=Reactor, IronSulfideOxidationSource=Reactor, PartialOxidationReactor=Reactor, QualifiedCO2ImpurityKineticReactor=Reactor, SulfurOxidationReactor=Reactor, WaterGasShiftReactor=Reactor, ClausCatalyticConverter=Claus converter, SubDewPointSulfurReactor=Claus converter |
| `reactor_stirred` | vessel with agitator | AnaerobicDigester=Stirred reactor, EnzymeTreatment=Stirred reactor, FermentationReactor=Stirred reactor, Fermenter=Stirred reactor, StirredTankReactor=Stirred reactor |
| `reactor_tubular` | tubular reactor / reformer tubes | CatalyticTubeReformer=Tubular reactor, PlugFlowReactor=Tubular reactor |
| `reboiler` | kettle reboiler | Reboiler, ReBoiler=Reboiler |
| `reservoir` | reservoir | MultiCompartmentReservoir=Reservoir, ReservoirCVDsim=Reservoir, ReservoirDiffLibsim=Reservoir, ReservoirTPsim=Reservoir, SimpleReservoir=Reservoir |
| `riser` | riser / tubing | Riser, TransientWellbore=Well tubing, TubingPerformance=Well tubing, TubingPerformance=Well tubing |
| `rupture_disk` | bursting disc | RuptureDisk=Rupture disc |
| `safety_valve` | spring-loaded safety valve (angle body) | SafetyReliefValve=Safety valve, SafetyValve=Safety valve |
| `scrubber` | vessel + mist eliminator (mesh pad) | GasScrubber=Gas scrubber, GasScrubberSimple=Gas scrubber, NeqGasScrubber=Gas scrubber, ThreePhaseGasScrubber=Three-phase scrubber |
| `separator_three_phase` | vessel + weir and interface line | BlackOilSeparator=Three-phase separator, ThreePhaseSeparator=Three-phase separator |
| `solar_panel` | PV panel | SolarPanel=Solar panel |
| `steam_turbine` | turbine | SteamTurbine=Steam turbine |
| `subsea_manifold` | subsea manifold / PLEM | PLEM=Subsea manifold, PLET, SubseaManifold=Subsea manifold |
| `subsea_package` | subsea package with pump | SubseaBooster=Subsea booster |
| `subsea_separator` | subsea package with separator | SubseaSeparationStation=Subsea separation station |
| `tank` | fixed-roof storage tank | MountainCavern=Storage cavern, Tank |
| `tank_cryogenic` | double-wall cryogenic tank | LNGAgeingScenario=LNG tank, LNGTank=LNG tank |
| `transformer` | IEC 60617 transformer | Transformer |
| `turbo_expander_compressor` | expander and compressor on one shaft | MapTurboExpanderCompressor=Turbo-expander compressor, TurboExpanderCompressor=Turbo-expander compressor |
| `valve` | ISO 10628-2 valve, general (two-way) | ThrottlingValve=Valve |
| `vessel_conical` | vessel with conical bottom | Crystallizer, SolidsSeparator=Solids separator |
| `vessel_horizontal` | ISO 10628-2 vessel with dished ends | EndFlash=End flash drum, Separator, TwoPhaseSeparator=Separator |
| `vessel_vertical` | ISO 10628-2 vessel | QuenchSection=Quench section, CryogenicSeparator=Cryogenic separator, VesselDepressurization=Vessel |
| `well` | wellhead / christmas tree | WellFlow=Well, WellSystem=Well, SubseaTree=Subsea tree, SubseaWell=Well |
| `wind_turbine` | wind turbine | WindFarm=Wind turbine, WindTurbine=Wind turbine |

Not drawn as symbols:

| Role | Drawing | NeqSim classes |
|---|---|---|
| LOGIC | calculation block; the process line passes through it and the sheet notes list it | RecycleFlowCoordinator=Calculation block, Adjuster=Calculation block, AntiSurgeCalculator=Calculation block, Calculator=Calculation block, CompressorShaftCalculator=Calculation block, FlowRateAdjuster=Calculation block, FlowSetter=Calculation block, GORfitter=Calculation block, MPFMfitter=Calculation block, MoleFractionControllerUtil=Calculation block, MultiVariableAdjuster=Calculation block, ProductionRateFitter=Calculation block, Recycle, SetPoint=Calculation block, Setter=Calculation block, SpreadsheetBlock=Calculation block, StreamSaturatorUtil=Calculation block, StreamTransition=Calculation block, UnisimCalculator=Calculation block |
| NOT_DRAWN | analysis or non-process object; listed in the sheet notes | EnergyNetworkSolver=Analysis object, SulfurDepositionAnalyser=Analysis object, AnnularLeakagePath=Analysis object, CementDegradationModel=Analysis object, InjectionConformanceMonitor=Analysis object, FloatingSubstructure=Non-process item, MooringSystem=Non-process item, SubseaPowerCable=Non-process item, Umbilical=Non-process item, IdealGasPipeDecompression=Analysis object, NonEquilibriumReleaseInventory=Analysis object, RealGasPipeDecompression=Analysis object, ReleaseInventory=Analysis object |
| STREAM | process line, or battery-limit terminal when nothing produces the stream | EquilibriumStream=Stream, IronIonSaturationStream=Stream, NeqStream=Stream, ScalePotentialCheckStream=Stream, Stream, VirtualStream=Stream, DexpiStream=Stream, DexpiStream=Stream |

DEXPI placeholder units (`DexpiProcessUnit`) are drawn from their DEXPI class first (for example `GlobeValve` → `valve_globe`, `BallValve` → `valve_ball`, `ButterflyValve` → `valve_butterfly`, `SwingCheckValve` → `check_valve`, `SpringLoadedGlobeSafetyValve` → `safety_valve`, `ReciprocatingPump` → `pump_positive_displacement`, `PlateHeatExchanger` → `heat_exchanger`), then from the mapped NeqSim equipment type. Inline piping components (flanges, reducers, blinds) are not drawn on a PFD.

Instrument and safety symbols (shown with `setDetail(Detail.CONTROL | INSTRUMENTED | SAFETY)`):

| Symbol | Meaning | Standard basis |
|---|---|---|
| `instrument_field` | field-mounted transmitter, analyser or detector (circle) | ISA 5.1 |
| `instrument` | controller in the basic process control system (circle in square) | ISA 5.1 |
| `interlock` | safety instrumented function: ESD, HIPPS, SIF, shutdown (diamond in square) | ISA 5.1 |
| `pce_request`, `pce_request_central` | PCE request ovals, field and control room | IEC 62424 (`setInstrumentStandard(IEC_62424)`) |

Identification letters follow ISA 5.1: PT, PDT, TT, LT, FT, AT, plus xIC for controllers. GD (gas detector), FD (fire detector) and HS (push button) follow common offshore practice.
