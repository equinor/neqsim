/**
 * Transient simulation and analysis of slugging and severe slugging in pipelines and risers, for two-phase (gas-liquid)
 * and three-phase (gas-oil-water) flow.
 *
 * <h2>Model</h2>
 *
 * <p>
 * {@link neqsim.process.equipment.pipeline.twophasepipe.slugging.TwoFluidSluggingSolver} advances an isothermal
 * two-fluid model on a staggered mesh. Gas, oil and water mass and the pressure are stored in cells, the gas velocity
 * and the liquid velocity on cell faces; oil and water share the liquid velocity and there is no mass transfer between
 * the phases. Pressure is implicit, so the time step follows the fluid velocity and not the speed of sound, and the
 * mass update is conservative to round-off. The closures are blended by flow regime: stratified flow with the Taitel
 * and Dukler geometry and the liquid-level gradient in near-horizontal pipe, a slug and bubble closure whose
 * interfacial drag reproduces the Bendiksen slug-bubble velocity, and annular flow with Wallis interfacial friction at
 * high void fraction in steep pipe. The boundaries are mass rates at the inlet, an optional gas volume upstream of the
 * inlet, optional gas lift, and a pressure after an optional choke at the outlet.
 * </p>
 *
 * <h2>Classes</h2>
 *
 * <ul>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingPipeGeometry} - pipe mesh with the terrain
 * on cell faces, with factories for a flowline-riser and for a piecewise-linear route.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingFluidProperties} - isothermal phase
 * properties as functions of pressure;
 * {@link neqsim.process.equipment.pipeline.twophasepipe.slugging.ConstantSluggingFluid} is an ideal gas with weakly
 * compressible liquids for laboratory rigs.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.TabulatedSluggingFluid} - phase properties
 * tabulated from a NeqSim fluid at one temperature.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SlugFlowCharacteristics} - translational velocity,
 * frequency and holdup of hydrodynamic slugs from correlations.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SlugFlowClosures} - friction, stratified geometry,
 * slug-bubble and dispersion-viscosity relations.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.TwoFluidSluggingSolver} - the transient
 * solver.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingTimeSeries} - recorded pressures, rates,
 * holdups and liquid penetration of a simulation or a measurement.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingCycleAnalysis} - cycle period and
 * amplitude, peak rates, liquid surge volume, and classification as a
 * {@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SluggingType}.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SevereSluggingCriteria} - the screening criteria
 * of Boe, Pots, Taitel and Jansen as closed-form functions.</li>
 * <li>{@link neqsim.process.equipment.pipeline.twophasepipe.slugging.SevereSluggingStudy} - the workflow for users: one
 * simulation with its analysis, and sweeps of the outlet choke, the gas-lift rate, the upstream gas volume and the gas
 * and liquid rates.</li>
 * </ul>
 *
 * <h2>Use</h2>
 *
 * <pre>
 * SluggingPipeGeometry pipe = SluggingPipeGeometry.flowlineRiser(19.81, -3.0, 14.94, 0.0762, 0.5);
 * SevereSluggingStudy study = new SevereSluggingStudy(pipe, ConstantSluggingFluid.airAndLiquid(298.15, 856.0, 0.02));
 * study.setInletSuperficialVelocities(1.0, 0.5, 0.0, 1.204);
 * study.setOutletPressure(101325.0);
 * study.setUpstreamGasVolume(0.0784);
 * SevereSluggingStudy.Result result = study.run();
 * SluggingType type = result.getAnalysis().getType();
 * double periodSeconds = result.getAnalysis().getPeriodSeconds();
 * double surgeVolumeM3 = result.getAnalysis().getLiquidSurgeVolumeM3();
 * </pre>
 *
 * <h2>References</h2>
 *
 * <ul>
 * <li>Bendiksen, K.H. (1984). An experimental investigation of the motion of long bubbles in inclined tubes. Int. J.
 * Multiphase Flow 10, 467-483.</li>
 * <li>Taitel, Y. and Dukler, A.E. (1976). A model for predicting flow regime transitions in horizontal and near
 * horizontal gas-liquid flow. AIChE Journal 22, 47-55.</li>
 * <li>Taitel, Y. (1986). Stability of severe slugging. Int. J. Multiphase Flow 12, 203-217.</li>
 * <li>Taitel, Y., Vierkandt, S., Shoham, O. and Brill, J.P. (1990). Severe slugging in a riser system: experiments and
 * modeling. Int. J. Multiphase Flow 16, 57-68.</li>
 * <li>Jansen, F.E., Shoham, O. and Taitel, Y. (1996). The elimination of severe slugging - experiments and modeling.
 * Int. J. Multiphase Flow 22, 1055-1072.</li>
 * <li>Wallis, G.B. (1969). One-Dimensional Two-Phase Flow. McGraw-Hill, New York.</li>
 * <li>Malekzadeh, R., Henkes, R.A.W.M. and Mudde, R.F. (2012). Severe slugging in a long pipeline-riser system:
 * experiments and predictions. Int. J. Multiphase Flow 46, 9-21.</li>
 * <li>Tengesdal, J.O. (2002). Investigation of self-lifting concept for severe slugging elimination in deep-water
 * pipeline/riser systems. PhD thesis, The Pennsylvania State University.</li>
 * </ul>
 *
 * @author Even Solbraa
 * @version 1.0
 */
package neqsim.process.equipment.pipeline.twophasepipe.slugging;
