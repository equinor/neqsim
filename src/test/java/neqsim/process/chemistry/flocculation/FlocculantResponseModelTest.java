package neqsim.process.chemistry.flocculation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.Random;
import org.junit.jupiter.api.Test;
import neqsim.process.chemistry.flocculation.FlocculantProduct.ChemistryClass;
import neqsim.process.chemistry.flocculation.FlocculantProduct.DoseBasis;
import neqsim.process.chemistry.flocculation.FlocculantResponseModel.CalibrationStatus;
import neqsim.process.chemistry.flocculation.FlocculantResponseParameters.Parameter;
import neqsim.process.chemistry.flocculation.FlocculationConditions.SettlingRegime;

/**
 * Tests of the product-calibrated flocculant response model.
 *
 * <p>
 * All bottle-test data in this class are synthetic. They are generated from the model equations with a known parameter
 * set, so the tests verify the algorithms (dose conversion, fit, held-out validation, evidence gates). They do not
 * validate the physics for any product.
 * </p>
 *
 * @author Even Solbraa
 * @version 1.0
 */
public class FlocculantResponseModelTest {
  /** Reject acceptance criteria that would make held-out validation vacuous. */
  @Test
  void rejectsNonFiniteAcceptanceCriteria() {
    FlocculantResponseCalibrator calibrator = new FlocculantResponseCalibrator(syntheticProduct());
    assertThrows(IllegalArgumentException.class,
        () -> calibrator.setAcceptanceCriteria(Double.POSITIVE_INFINITY, 0.03));
    assertThrows(IllegalArgumentException.class,
        () -> calibrator.setAcceptanceCriteria(0.04, Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class, () -> calibrator.setAcceptanceCriteria(Double.NaN, 0.03));
    assertThrows(IllegalArgumentException.class, () -> calibrator.setAcceptanceCriteria(0.04, Double.NaN));
    assertEquals(calibrator, calibrator.setAcceptanceCriteria(0.04, 0.03));
  }

  /** Product doses of the synthetic training campaigns in ppm by volume. */
  private static final double[] TRAINING_DOSES = {0.0, 0.2, 0.4, 0.75, 1.5, 3.0, 6.0, 12.0};

  /** Product doses of the synthetic held-out campaign in ppm by volume. */
  private static final double[] HOLDOUT_DOSES = {0.3, 0.6, 1.0, 2.0, 5.0};

  /**
   * Creates a synthetic product with complete identity.
   *
   * @return product with 30 % active content and a density of 1050 kg/m3
   */
  private static FlocculantProduct syntheticProduct() {
    return new FlocculantProduct("SYNTHETIC-A").setBatchId("LOT-0001").setSafetyDataSheetRevision("rev 1 (synthetic)")
        .setChemistryClass(ChemistryClass.CATIONIC_POLYELECTROLYTE).setActiveMassFraction(0.30)
        .setProductDensityKgM3(1050.0);
  }

  /**
   * Creates the parameter set the synthetic data are generated from.
   *
   * @param optimumSurfaceDose optimum surface dose in mg/m2
   * @return complete parameter set
   */
  private static FlocculantResponseParameters syntheticParameters(double optimumSurfaceDose) {
    return new FlocculantResponseParameters().set(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2, optimumSurfaceDose)
        .set(Parameter.AGGREGATION_RATE_FACTOR, 0.6).set(Parameter.BASE_COLLISION_FRACTION, 0.1)
        .set(Parameter.BREAKUP_CONSTANT_S, 3.0e-7).set(Parameter.REFERENCE_FLOC_DIAMETER_UM, 150.0)
        .set(Parameter.FLOC_SHEAR_EXPONENT, 0.5).set(Parameter.FLOC_FRACTAL_DIMENSION, 2.3)
        .set(Parameter.PH_SENSITIVITY, 0.0).set(Parameter.SALINITY_SENSITIVITY, 0.0)
        .setReferenceWaterChemistry(7.0, 35000.0);
  }

  /**
   * Creates oil-in-water test conditions.
   *
   * @param inletMgL inlet oil concentration in mg/L
   * @param velocityGradient velocity gradient in 1/s
   * @return complete conditions
   */
  private static FlocculationConditions conditions(double inletMgL, double velocityGradient) {
    return new FlocculationConditions().setWaterChemistry(45.0, 7.0, 35000.0).setWaterProperties(1020.0, 6.0e-4)
        .setParticles(inletMgL, 8.0, 1.6, 850.0).setMixing(velocityGradient, 300.0)
        .setSettling(600.0, 0.10, SettlingRegime.IDEAL_QUIESCENT);
  }

  /**
   * Generates one synthetic bottle-test point.
   *
   * @param campaign campaign identifier
   * @param truth parameter set the data are generated from
   * @param conditions test conditions
   * @param dose product dose in ppm by volume
   * @param noise error added to the residual fraction
   * @return synthetic record
   */
  private static BottleTestRecord record(String campaign, FlocculantResponseParameters truth,
      FlocculationConditions conditions, double dose, double noise) {
    double residual = FlocculantResponseModel
        .evaluate(syntheticProduct(), truth, conditions, dose, DoseBasis.PPM_VOLUME).getResidualFraction();
    double measured = Math.max(0.0, residual + noise) * conditions.getInletConcentrationMgL();
    return new BottleTestRecord(campaign, dose, DoseBasis.PPM_VOLUME, conditions, measured);
  }

  /**
   * Creates a calibrator with two synthetic training campaigns and the floc and water chemistry parameters fixed.
   *
   * @param truth parameter set the training data are generated from
   * @param noiseStd standard deviation of the noise on the residual fraction
   * @return calibrator with training data
   */
  private static FlocculantResponseCalibrator calibratorWithTraining(FlocculantResponseParameters truth,
      double noiseStd) {
    Random random = new Random(42L);
    FlocculantResponseCalibrator calibrator = new FlocculantResponseCalibrator(syntheticProduct());
    for (double dose : TRAINING_DOSES) {
      calibrator.addTrainingRecord(
          record("2026-01-A", truth, conditions(300.0, 40.0), dose, noiseStd * random.nextGaussian()));
      calibrator.addTrainingRecord(
          record("2026-01-B", truth, conditions(200.0, 80.0), dose, noiseStd * random.nextGaussian()));
    }
    calibrator.fit(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2, Parameter.AGGREGATION_RATE_FACTOR,
        Parameter.BASE_COLLISION_FRACTION, Parameter.BREAKUP_CONSTANT_S);
    calibrator.fix(Parameter.REFERENCE_FLOC_DIAMETER_UM, 150.0).fix(Parameter.FLOC_SHEAR_EXPONENT, 0.5)
        .fix(Parameter.FLOC_FRACTAL_DIMENSION, 2.3).fix(Parameter.PH_SENSITIVITY, 0.0)
        .fix(Parameter.SALINITY_SENSITIVITY, 0.0);
    return calibrator;
  }

  /**
   * Adds a synthetic held-out campaign.
   *
   * @param calibrator calibrator that receives the held-out data
   * @param truth parameter set the held-out data are generated from
   * @param noiseStd standard deviation of the noise on the residual fraction
   */
  private static void addHoldout(FlocculantResponseCalibrator calibrator, FlocculantResponseParameters truth,
      double noiseStd) {
    Random random = new Random(7L);
    for (double dose : HOLDOUT_DOSES) {
      calibrator.addHoldoutRecord(
          record("2026-02-C", truth, conditions(250.0, 60.0), dose, noiseStd * random.nextGaussian()));
    }
  }

  /**
   * Recorded calibration inputs and residuals are independent of later edits to the conditions.
   */
  @Test
  public void bottleTestRecordRetainsMeasuredConditions() {
    FlocculationConditions inputs = conditions(300.0, 40.0);
    BottleTestRecord measurement = new BottleTestRecord("campaign-A", 1.0, DoseBasis.PPM_VOLUME, inputs, 60.0);
    inputs.setParticles(600.0, 16.0, 2.0, 900.0).setMixing(80.0, 600.0);
    assertEquals(0.2, measurement.getMeasuredResidualFraction(), 1.0e-12);
    assertEquals(300.0, measurement.getConditions().getInletConcentrationMgL(), 0.0);
    assertEquals(40.0, measurement.getConditions().getVelocityGradientPerS(), 0.0);
    measurement.getConditions().setWaterChemistry(60.0, 8.0, 50000.0).setParticles(0.0, 8.0, 1.6, 850.0);
    assertEquals(7.0, measurement.getConditions().getPH(), 0.0);
    assertEquals(0.2, measurement.getMeasuredResidualFraction(), 1.0e-12);
    assertTrue(measurement.getConditions().getInvalidInputs().isEmpty());
  }

  /**
   * The product dose is converted to active concentration for each dose basis.
   */
  @Test
  public void activeDoseConversionFollowsDensityAndActiveContent() {
    FlocculantProduct product = syntheticProduct();
    assertEquals(0.315, product.toActiveDoseMgL(1.0, DoseBasis.PPM_VOLUME, 1020.0), 1.0e-12);
    assertEquals(0.306, product.toActiveDoseMgL(1.0, DoseBasis.PPM_MASS, 1020.0), 1.0e-12);
    assertEquals(0.300, product.toActiveDoseMgL(1.0, DoseBasis.MG_PRODUCT_PER_LITRE, 1020.0), 1.0e-12);
    assertThrows(IllegalArgumentException.class, () -> product.toActiveDoseMgL(-1.0, DoseBasis.PPM_VOLUME, 1020.0));
  }

  /**
   * A product without batch, safety data sheet revision, class, active content and density cannot be calibrated.
   */
  @Test
  public void incompleteProductIdentityBlocksCalibration() {
    FlocculantProduct product = new FlocculantProduct("NAME-ONLY");
    assertFalse(product.isIdentityComplete());
    assertEquals(5, product.getMissingIdentityFields().size());
    assertThrows(IllegalStateException.class, () -> product.toActiveDoseMgL(1.0, DoseBasis.PPM_VOLUME, 1000.0));

    FlocculantResponseCalibrator calibrator = new FlocculantResponseCalibrator(product);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> calibrator.calibrate());
    assertTrue(error.getMessage().contains("identity is incomplete"));
  }

  /**
   * A model without calibration refuses to predict; there are no built-in product parameters.
   */
  @Test
  public void uncalibratedModelRefusesToPredict() {
    FlocculantResponseModel model = new FlocculantResponseModel(syntheticProduct());
    assertEquals(CalibrationStatus.UNCALIBRATED, model.getCalibrationStatus());
    assertFalse(model.isCalibrated());
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> model.predict(conditions(300.0, 40.0), 1.0, DoseBasis.PPM_VOLUME));
    assertTrue(error.getMessage().contains("not calibrated"));
  }

  /**
   * Incomplete conditions are reported instead of being replaced by defaults.
   */
  @Test
  public void incompleteConditionsAreRejected() {
    FlocculationConditions incomplete = new FlocculationConditions().setWaterChemistry(45.0, 7.0, 35000.0);
    assertFalse(incomplete.getInvalidInputs().isEmpty());
    assertThrows(IllegalStateException.class, () -> FlocculantResponseModel.evaluate(syntheticProduct(),
        syntheticParameters(0.8), incomplete, 1.0, DoseBasis.PPM_VOLUME));
    assertThrows(IllegalStateException.class, () -> FlocculantResponseModel.evaluate(syntheticProduct(),
        new FlocculantResponseParameters(), conditions(300.0, 40.0), 1.0, DoseBasis.PPM_VOLUME));
  }

  /**
   * The response has an optimum dose: under- and overdosing both leave more material in the water.
   */
  @Test
  public void responseHasOptimumDoseAndRestabilisesOnOverdose() {
    FlocculantProduct product = syntheticProduct();
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculationConditions conditions = conditions(300.0, 40.0);
    double optimumProductDose = 0.8 * conditions.getSurfaceAreaM2PerL() / (1.05 * 0.30);

    FlocculationResult blank = FlocculantResponseModel.evaluate(product, truth, conditions, 0.0, DoseBasis.PPM_VOLUME);
    FlocculationResult optimum = FlocculantResponseModel.evaluate(product, truth, conditions, optimumProductDose,
        DoseBasis.PPM_VOLUME);
    FlocculationResult overdose = FlocculantResponseModel.evaluate(product, truth, conditions,
        20.0 * optimumProductDose, DoseBasis.PPM_VOLUME);

    assertEquals(0.5, optimum.getSurfaceCoverage(), 1.0e-9);
    assertEquals(1.0, optimum.getRelativeCollisionEfficiency(), 1.0e-9);
    assertEquals(0.1, blank.getRelativeCollisionEfficiency(), 1.0e-12);
    assertTrue(optimum.getResidualFraction() < blank.getResidualFraction());
    assertTrue(optimum.getResidualFraction() < overdose.getResidualFraction());
    assertTrue(blank.getResidualFraction() <= 1.0 && optimum.getResidualFraction() >= 0.0);
    assertEquals(optimum.getResidualFraction() * 300.0, optimum.getOutletConcentrationMgL(), 1.0e-9);
  }

  /**
   * More settling time never leaves more material, and more floc break-up never leaves less.
   */
  @Test
  public void settlingTimeAndBreakupActInThePhysicalDirection() {
    FlocculantProduct product = syntheticProduct();
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculationConditions shortSettling = conditions(300.0, 40.0).setSettling(30.0, 0.10,
        SettlingRegime.VERTICALLY_MIXED);
    FlocculationConditions longSettling = conditions(300.0, 40.0).setSettling(600.0, 0.10,
        SettlingRegime.VERTICALLY_MIXED);
    double shortResidual = FlocculantResponseModel.evaluate(product, truth, shortSettling, 0.75, DoseBasis.PPM_VOLUME)
        .getResidualFraction();
    double longResidual = FlocculantResponseModel.evaluate(product, truth, longSettling, 0.75, DoseBasis.PPM_VOLUME)
        .getResidualFraction();
    assertTrue(longResidual < shortResidual);

    FlocculantResponseParameters strongBreakup = new FlocculantResponseParameters(truth)
        .set(Parameter.BREAKUP_CONSTANT_S, 3.0e-6);
    double weak = FlocculantResponseModel.evaluate(product, truth, conditions(300.0, 80.0), 0.75, DoseBasis.PPM_VOLUME)
        .getUnflocculatedFraction();
    double strong = FlocculantResponseModel
        .evaluate(product, strongBreakup, conditions(300.0, 80.0), 0.75, DoseBasis.PPM_VOLUME)
        .getUnflocculatedFraction();
    assertTrue(strong > weak);
  }

  /**
   * The fit recovers the generating parameters from noise-free synthetic data and passes the held-out validation.
   */
  @Test
  public void calibrationRecoversParametersAndValidatesOnIndependentCampaign() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(truth, 0.0);
    addHoldout(calibrator, truth, 0.0);
    calibrator.setAcceptanceCriteria(0.02, 0.01);

    FlocculantResponseModel model = calibrator.calibrate();
    FlocculantCalibrationReport report = model.getCalibrationReport();

    assertEquals(CalibrationStatus.VALIDATED, model.getCalibrationStatus());
    assertEquals(16, report.getTrainingPoints());
    assertEquals(5, report.getHoldoutPoints());
    assertEquals(0, report.getHoldoutPointsOutsideEnvelope());
    assertTrue(report.getTrainingRmse() < 1.0e-5, "training RMSE " + report.getTrainingRmse());
    assertTrue(report.getHoldoutRmse() < 1.0e-4, "held-out RMSE " + report.getHoldoutRmse());
    FlocculantResponseParameters fitted = model.getParameters();
    assertEquals(0.8, fitted.get(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2), 0.8 * 0.01);
    assertEquals(0.6, fitted.get(Parameter.AGGREGATION_RATE_FACTOR), 0.6 * 0.01);
    assertEquals(0.1, fitted.get(Parameter.BASE_COLLISION_FRACTION), 0.002);
    assertEquals(3.0e-7, fitted.get(Parameter.BREAKUP_CONSTANT_S), 3.0e-7 * 0.02);
    assertTrue(report.getPoorlyIdentified().isEmpty(), "poorly identified " + report.getPoorlyIdentified());
    assertTrue(model.toJson().contains("\"calibrationStatus\": \"VALIDATED\""));
  }

  /**
   * With measurement noise the model is validated within the stated criteria and gives an ordered uncertainty band.
   */
  @Test
  public void noisyCalibrationGivesOrderedUncertaintyBandInsideEnvelope() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(truth, 0.01);
    addHoldout(calibrator, truth, 0.01);
    calibrator.setAcceptanceCriteria(0.04, 0.03);

    FlocculantResponseModel model = calibrator.calibrate();
    assertEquals(CalibrationStatus.VALIDATED, model.getCalibrationStatus());

    FlocculationPrediction prediction = model.predict(conditions(250.0, 60.0), 1.0, DoseBasis.PPM_VOLUME);
    assertTrue(prediction.isWithinCalibrationEnvelope(), "outside " + prediction.getOutsideEnvelope());
    assertTrue(prediction.isQualified());
    assertTrue(prediction.getOutletP10MgL() < prediction.getOutletP50MgL());
    assertTrue(prediction.getOutletP50MgL() < prediction.getOutletP90MgL());
    assertTrue(prediction.getResidualFractionStd() >= 0.005 && prediction.getResidualFractionStd() < 0.1,
        "band standard deviation " + prediction.getResidualFractionStd());
    double truthOutlet = FlocculantResponseModel
        .evaluate(syntheticProduct(), truth, conditions(250.0, 60.0), 1.0, DoseBasis.PPM_VOLUME)
        .getOutletConcentrationMgL();
    assertEquals(truthOutlet, prediction.getOutletP50MgL(), 250.0 * 0.03);
  }

  /**
   * Held-out data that the fitted model does not describe give the status VALIDATION_FAILED, not a validated model.
   */
  @Test
  public void validationFailsWhenHeldOutCampaignBehavesDifferently() {
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(syntheticParameters(0.8), 0.0);
    addHoldout(calibrator, syntheticParameters(4.0), 0.0);
    calibrator.setAcceptanceCriteria(0.02, 0.01);

    FlocculantResponseModel model = calibrator.calibrate();
    assertEquals(CalibrationStatus.VALIDATION_FAILED, model.getCalibrationStatus());
    assertTrue(model.getCalibrationReport().getHoldoutRmse() > 0.02);
    FlocculationPrediction prediction = model.predict(conditions(250.0, 60.0), 1.0, DoseBasis.PPM_VOLUME);
    assertFalse(prediction.isQualified());
    assertFalse(prediction.getWarnings().isEmpty());
  }

  /**
   * Without held-out data the model is usable but labelled as not validated.
   */
  @Test
  public void calibrationWithoutHoldoutIsLabelledUnvalidated() {
    FlocculantResponseModel model = calibratorWithTraining(syntheticParameters(0.8), 0.0).calibrate();
    assertEquals(CalibrationStatus.CALIBRATED_UNVALIDATED, model.getCalibrationStatus());
    FlocculationPrediction prediction = model.predict(conditions(300.0, 40.0), 1.0, DoseBasis.PPM_VOLUME);
    assertFalse(prediction.isQualified());
    assertTrue(prediction.getWarnings().get(0).contains("not validated"));
  }

  /**
   * Held-out points from a training campaign are not independent and are rejected.
   */
  @Test
  public void holdoutFromTrainingCampaignIsRejected() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(truth, 0.0);
    for (double dose : HOLDOUT_DOSES) {
      calibrator.addHoldoutRecord(record("2026-01-A", truth, conditions(300.0, 40.0), dose, 0.0));
    }
    calibrator.setAcceptanceCriteria(0.02, 0.01);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> calibrator.calibrate());
    assertTrue(error.getMessage().contains("not independent"));
  }

  /**
   * Acceptance criteria have to be stated before a held-out validation runs.
   */
  @Test
  public void holdoutWithoutAcceptanceCriteriaIsRejected() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(truth, 0.0);
    addHoldout(calibrator, truth, 0.0);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> calibrator.calibrate());
    assertTrue(error.getMessage().contains("acceptance criteria"));
  }

  /**
   * A parameter that is neither fitted nor fixed stops the calibration; there are no default values.
   */
  @Test
  public void parameterWithoutDecisionIsRejected() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = new FlocculantResponseCalibrator(syntheticProduct());
    for (double dose : TRAINING_DOSES) {
      calibrator.addTrainingRecord(record("2026-01-A", truth, conditions(300.0, 40.0), dose, 0.0));
    }
    calibrator.fit(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> calibrator.calibrate());
    assertTrue(error.getMessage().contains("neither fitted nor fixed"));
  }

  /**
   * A pH coefficient cannot be fitted to tests that were all run at one pH.
   */
  @Test
  public void phSensitivityNeedsPhVariationInTrainingData() {
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(syntheticParameters(0.8), 0.0);
    calibrator.fit(Parameter.PH_SENSITIVITY);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> calibrator.calibrate());
    assertTrue(error.getMessage().contains("PH_SENSITIVITY cannot be fitted"));
  }

  /**
   * Fewer than three doses do not define a dose response.
   */
  @Test
  public void fewerThanThreeDosesAreRejected() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = new FlocculantResponseCalibrator(syntheticProduct());
    for (int repeat = 0; repeat < 4; repeat++) {
      calibrator.addTrainingRecord(record("2026-01-A", truth, conditions(300.0, 40.0 + repeat), 0.5, 0.0));
      calibrator.addTrainingRecord(record("2026-01-A", truth, conditions(300.0, 40.0 + repeat), 1.0, 0.0));
    }
    calibrator.fit(Parameter.OPTIMUM_SURFACE_DOSE_MG_PER_M2);
    calibrator.fix(Parameter.AGGREGATION_RATE_FACTOR, 0.6).fix(Parameter.BASE_COLLISION_FRACTION, 0.1)
        .fix(Parameter.BREAKUP_CONSTANT_S, 3.0e-7).fix(Parameter.REFERENCE_FLOC_DIAMETER_UM, 150.0)
        .fix(Parameter.FLOC_SHEAR_EXPONENT, 0.5).fix(Parameter.FLOC_FRACTAL_DIMENSION, 2.3)
        .fix(Parameter.PH_SENSITIVITY, 0.0).fix(Parameter.SALINITY_SENSITIVITY, 0.0);
    IllegalStateException error = assertThrows(IllegalStateException.class, () -> calibrator.calibrate());
    assertTrue(error.getMessage().contains("at least 3 different doses"));
  }

  /**
   * A prediction outside the range of the bottle tests is flagged as an extrapolation.
   */
  @Test
  public void predictionOutsideTrainingRangeIsFlagged() {
    FlocculantResponseParameters truth = syntheticParameters(0.8);
    FlocculantResponseCalibrator calibrator = calibratorWithTraining(truth, 0.0);
    addHoldout(calibrator, truth, 0.0);
    calibrator.setAcceptanceCriteria(0.02, 0.01);
    FlocculantResponseModel model = calibrator.calibrate();

    FlocculationPrediction prediction = model.predict(conditions(250.0, 200.0), 1.0, DoseBasis.PPM_VOLUME);
    assertFalse(prediction.isWithinCalibrationEnvelope());
    assertFalse(prediction.isQualified());
    assertTrue(prediction.getOutsideEnvelope().get(0).startsWith("velocityGradientPerS"));
    assertEquals(40.0, model.getCalibrationEnvelope().get("velocityGradientPerS")[0], 1.0e-12);
    assertEquals(80.0, model.getCalibrationEnvelope().get("velocityGradientPerS")[1], 1.0e-12);
  }

  /**
   * The dose search returns the dose of half surface coverage, where bridging is most effective.
   */
  @Test
  public void optimumDoseSearchFindsHalfCoverageDose() {
    FlocculantResponseModel model = calibratorWithTraining(syntheticParameters(0.8), 0.0).calibrate();
    FlocculationConditions conditions = conditions(300.0, 40.0);
    double expected = 0.8 * conditions.getSurfaceAreaM2PerL() / (1.05 * 0.30);
    double found = model.findOptimumDose(conditions, DoseBasis.PPM_VOLUME, 0.0, 12.0);
    assertEquals(expected, found, expected * 0.03);
  }

  /**
   * The fresh water viscosity helper reproduces the tabulated value at 20 degrees Celsius.
   */
  @Test
  public void freshWaterViscosityMatchesReferenceValue() {
    assertEquals(1.002e-3, FlocculationConditions.freshWaterViscosityPas(20.0), 0.03e-3);
    assertThrows(IllegalArgumentException.class, () -> FlocculationConditions.freshWaterViscosityPas(200.0));
  }
}
