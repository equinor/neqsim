/**
 * Product-calibrated flocculant response for produced and process water.
 *
 * <p>
 * The package turns bottle (jar) tests of one flocculant product into a response model that can be interrogated with an
 * uncertainty band. It has no built-in product parameters: a model predicts only after
 * {@link neqsim.process.chemistry.flocculation.FlocculantResponseCalibrator} has fitted it to tests of the actual
 * product, and it reports whether it passed an independent held-out validation.
 * </p>
 *
 * <ul>
 * <li>{@link neqsim.process.chemistry.flocculation.FlocculantProduct} - product identity and active-dose
 * conversion</li>
 * <li>{@link neqsim.process.chemistry.flocculation.FlocculationConditions} - water chemistry, particles, mixing and
 * settling inputs</li>
 * <li>{@link neqsim.process.chemistry.flocculation.BottleTestRecord} - one measured bottle-test point</li>
 * <li>{@link neqsim.process.chemistry.flocculation.FlocculantResponseCalibrator} - fit and held-out validation</li>
 * <li>{@link neqsim.process.chemistry.flocculation.FlocculantResponseModel} - response equations and prediction</li>
 * </ul>
 */
package neqsim.process.chemistry.flocculation;
