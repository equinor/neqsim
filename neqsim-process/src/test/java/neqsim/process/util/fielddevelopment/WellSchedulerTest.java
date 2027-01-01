package neqsim.process.util.fielddevelopment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import neqsim.process.util.fielddevelopment.WellScheduler.Intervention;
import neqsim.process.util.fielddevelopment.WellScheduler.InterventionType;
import neqsim.process.util.fielddevelopment.WellScheduler.ScheduleResult;
import neqsim.process.util.fielddevelopment.WellScheduler.UnscheduledIntervention;
import neqsim.process.util.fielddevelopment.WellScheduler.UnscheduledReason;
import neqsim.process.util.fielddevelopment.WellScheduler.WellStatus;
import org.junit.jupiter.api.Test;

/**
 * Tests the slot search, the report of omitted jobs and the metrics of {@link WellScheduler}. All data are invented.
 *
 * @author ESOL
 * @version 1.0
 */
class WellSchedulerTest {
  /** First day of the planning period. */
  private static final LocalDate PERIOD_START = LocalDate.of(2027, 1, 1);
  /** Last day of the first quarter. */
  private static final LocalDate QUARTER_END = LocalDate.of(2027, 3, 31);
  /** Last day of the first half year. */
  private static final LocalDate HALF_YEAR_END = LocalDate.of(2027, 6, 30);

  /**
   * Creates a scheduler with three producing wells.
   *
   * @return scheduler with the wells W-A, W-B and W-C
   */
  private static WellScheduler threeWells() {
    WellScheduler scheduler = new WellScheduler();
    scheduler.addWell("W-A", 5000.0, "Sm3/day");
    scheduler.addWell("W-B", 4000.0, "Sm3/day");
    scheduler.addWell("W-C", 3000.0, "Sm3/day");
    return scheduler;
  }

  /**
   * Creates a rig workover.
   *
   * @param well well name
   * @param start requested first day
   * @param days duration in days
   * @param priority priority, where 1 is placed first
   * @return the workover
   */
  private static Intervention workover(String well, LocalDate start, int days, int priority) {
    return Intervention.builder(well).type(InterventionType.RIG_WORKOVER).startDate(start).durationDays(days)
        .expectedGain(0.1).cost(1.0e6, "USD").priority(priority).build();
  }

  /**
   * Finds the highest number of jobs that are active on the same day.
   *
   * @param jobs placed jobs
   * @param from first day to count
   * @param to last day to count
   * @return highest daily count
   */
  private static long highestDailyCount(List<Intervention> jobs, LocalDate from, LocalDate to) {
    long highest = 0;
    for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
      LocalDate date = day;
      highest = Math.max(highest, jobs.stream().filter(job -> job.isActiveOn(date)).count());
    }
    return highest;
  }

  /** A long job may not run through an urgent job that starts later, and is placed after it. */
  @Test
  void longJobIsNotPlacedThroughALaterUrgentJob() {
    WellScheduler scheduler = threeWells();
    scheduler.scheduleIntervention(workover("W-A", LocalDate.of(2027, 3, 1), 20, 1));
    scheduler.scheduleIntervention(workover("W-B", LocalDate.of(2027, 2, 20), 30, 5));

    ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, HALF_YEAR_END, 1);

    List<Intervention> jobs = result.getOptimizedSchedule();
    assertEquals(2, jobs.size());
    assertEquals(LocalDate.of(2027, 3, 1), jobs.get(0).getStartDate());
    assertEquals(LocalDate.of(2027, 3, 21), jobs.get(1).getStartDate());
    assertEquals(1, highestDailyCount(jobs, PERIOD_START, HALF_YEAR_END));
    assertTrue(result.getUnscheduledInterventions().isEmpty());
  }

  /** With the shorter period of the issue the long job does not fit, and the result says so. */
  @Test
  void jobWithoutAFreeSlotIsReported() {
    WellScheduler scheduler = threeWells();
    Intervention longJob = workover("W-B", LocalDate.of(2027, 2, 20), 30, 5);
    scheduler.scheduleIntervention(workover("W-A", LocalDate.of(2027, 3, 1), 20, 1));
    scheduler.scheduleIntervention(longJob);

    ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 1);

    assertEquals(1, result.getOptimizedSchedule().size());
    assertEquals(1, result.getUnscheduledInterventions().size());
    UnscheduledIntervention omitted = result.getUnscheduledInterventions().get(0);
    assertEquals(longJob, omitted.getIntervention());
    assertEquals(UnscheduledReason.NO_FREE_SLOT, omitted.getReason());
    assertTrue(result.toMarkdownTable().contains("| W-B | Rig Workover | 2027-02-20 | 30 days | "));
    // The omitted job is not part of the plan, so the well keeps producing.
    assertEquals(1.0, result.getWellUptime().get("W-B"), 1e-12);
  }

  /** Jobs outside the period and jobs longer than the period have their own reasons. */
  @Test
  void otherOmittedJobsHaveTheirOwnReason() {
    WellScheduler scheduler = threeWells();
    scheduler.scheduleIntervention(workover("W-A", LocalDate.of(2028, 1, 1), 20, 1));
    scheduler.scheduleIntervention(workover("W-B", PERIOD_START, 91, 2));

    ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 1);

    assertTrue(result.getOptimizedSchedule().isEmpty());
    assertEquals(UnscheduledReason.OUTSIDE_PERIOD, result.getUnscheduledInterventions().get(0).getReason());
    assertEquals(UnscheduledReason.LONGER_THAN_PERIOD, result.getUnscheduledInterventions().get(1).getReason());
  }

  /** A job that fits exactly before the urgent job, or exactly in the whole period, is placed as requested. */
  @Test
  void exactFitIsAccepted() {
    WellScheduler scheduler = threeWells();
    scheduler.scheduleIntervention(workover("W-A", LocalDate.of(2027, 3, 1), 31, 1));
    scheduler.scheduleIntervention(workover("W-B", PERIOD_START, 59, 5));

    ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 1);

    assertEquals(2, result.getOptimizedSchedule().size());
    assertEquals(PERIOD_START, result.getOptimizedSchedule().get(1).getStartDate());
    assertEquals(1, highestDailyCount(result.getOptimizedSchedule(), PERIOD_START, QUARTER_END));
    assertFalse(result.toMarkdownTable().contains("Not Scheduled"));
  }

  /** Jobs that queue up behind each other keep the sequence they had before the span check. */
  @Test
  void queuedJobsRunOneAfterTheOther() {
    WellScheduler scheduler = threeWells();
    scheduler.scheduleIntervention(workover("W-A", PERIOD_START, 30, 1));
    scheduler.scheduleIntervention(workover("W-B", PERIOD_START, 20, 2));
    scheduler.scheduleIntervention(workover("W-C", PERIOD_START, 20, 3));

    List<Intervention> jobs = scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 1).getOptimizedSchedule();

    assertEquals(PERIOD_START, jobs.get(0).getStartDate());
    assertEquals(LocalDate.of(2027, 1, 31), jobs.get(1).getStartDate());
    assertEquals(LocalDate.of(2027, 2, 20), jobs.get(2).getStartDate());
  }

  /** The uptime and the daily rate describe the dates of the plan, not the requested dates. */
  @Test
  void metricsFollowTheOptimizedDates() {
    WellScheduler scheduler = threeWells();
    // W-B asks for the last 10 days of January, but the rig is free from 1 February only.
    scheduler.scheduleIntervention(workover("W-A", PERIOD_START, 31, 1));
    scheduler.scheduleIntervention(workover("W-B", LocalDate.of(2027, 1, 22), 10, 5));
    // W-C asked to start before the period, and is moved to the first free day with its full duration.
    scheduler.scheduleIntervention(workover("W-C", LocalDate.of(2026, 12, 27), 10, 6));

    ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 1);

    assertEquals(59.0 / 90.0, result.getWellUptime().get("W-A"), 1e-12);
    assertEquals(80.0 / 90.0, result.getWellUptime().get("W-B"), 1e-12);
    assertEquals(80.0 / 90.0, result.getWellUptime().get("W-C"), 1e-12);
    assertEquals(219.0 / 270.0, result.getOverallAvailability(), 1e-12);
    assertEquals(4000.0 + 3000.0, result.getDailyFacilityRate().get(LocalDate.of(2027, 1, 25)), 1e-9);
    assertEquals(5500.0 + 3000.0, result.getDailyFacilityRate().get(LocalDate.of(2027, 2, 1)), 1e-9);
  }

  /** A dated shut-in lowers the uptime and the daily rate from its own date only. */
  @Test
  void datedStatusCountsInUptimeAndDailyRate() {
    WellScheduler scheduler = threeWells();
    scheduler.getWell("W-A").setStatus(WellStatus.SHUT_IN, LocalDate.of(2027, 3, 1));

    ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 1);

    assertEquals(59.0 / 90.0, result.getWellUptime().get("W-A"), 1e-12);
    assertEquals(12000.0, result.getDailyFacilityRate().get(LocalDate.of(2027, 2, 28)), 1e-9);
    assertEquals(7000.0, result.getDailyFacilityRate().get(LocalDate.of(2027, 3, 1)), 1e-9);
  }

  /** For random jobs the limit holds, no job is lost, and each start is the earliest that a day by day search finds. */
  @Test
  void randomSchedulesKeepTheLimitAndUseTheEarliestSlot() {
    Random random = new Random(1103L);
    for (int scenario = 0; scenario < 300; scenario++) {
      WellScheduler scheduler = threeWells();
      int limit = 1 + random.nextInt(3);
      List<Intervention> requests = new ArrayList<>();
      for (int job = 0; job < 12; job++) {
        Intervention request = workover("W-" + (char) ('A' + random.nextInt(3)),
            PERIOD_START.plusDays(random.nextInt(150)), 1 + random.nextInt(40), job);
        requests.add(request);
        scheduler.scheduleIntervention(request);
      }

      ScheduleResult result = scheduler.optimizeSchedule(PERIOD_START, HALF_YEAR_END, limit);

      List<Intervention> placed = new ArrayList<>();
      for (Intervention request : requests) {
        LocalDate expected = earliestStartDayByDay(request, placed, limit);
        if (expected != null) {
          placed.add(workover(request.getWellName(), expected, request.getDurationDays(), request.getPriority()));
        }
      }
      assertEquals(describe(placed), describe(result.getOptimizedSchedule()), "scenario " + scenario);
      assertEquals(12, placed.size() + result.getUnscheduledInterventions().size());
      assertTrue(highestDailyCount(placed, PERIOD_START, HALF_YEAR_END) <= limit);
    }
  }

  /**
   * Independent slow search that tries every start day and counts every day of the job.
   *
   * @param request requested job
   * @param placed jobs that are already placed
   * @param limit highest number of simultaneous jobs
   * @return earliest start, or null when the job does not fit
   */
  private static LocalDate earliestStartDayByDay(Intervention request, List<Intervention> placed, int limit) {
    LocalDate start = request.getStartDate();
    while (!start.plusDays(request.getDurationDays() - 1L).isAfter(HALF_YEAR_END)) {
      if (highestDailyCount(placed, start, start.plusDays(request.getDurationDays() - 1L)) < limit) {
        return start;
      }
      start = start.plusDays(1);
    }
    return null;
  }

  /**
   * Describes the jobs for a comparison, because interventions have no value equality.
   *
   * @param jobs jobs to describe
   * @return well, start and duration of each job
   */
  private static List<String> describe(List<Intervention> jobs) {
    List<String> lines = new ArrayList<>();
    for (Intervention job : jobs) {
      lines.add(job.getWellName() + " " + job.getStartDate() + " " + job.getDurationDays());
    }
    return lines;
  }

  /** An empty scheduler gives an empty plan, and an invalid period or limit is refused. */
  @Test
  void emptyAndInvalidInput() {
    ScheduleResult result = new WellScheduler().optimizeSchedule(PERIOD_START, PERIOD_START, 1);
    assertEquals(Collections.emptyList(), result.getOptimizedSchedule());
    assertEquals(1.0, result.getOverallAvailability(), 0.0);

    WellScheduler scheduler = threeWells();
    assertThrows(IllegalArgumentException.class, () -> scheduler.optimizeSchedule(QUARTER_END, PERIOD_START, 1));
    assertThrows(IllegalArgumentException.class, () -> scheduler.optimizeSchedule(PERIOD_START, QUARTER_END, 0));
  }
}
