package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The deterministic spec builder of the synthetic clause dataset (ADR-0029). All limits here belong
 * to the fictional pack {@code xx} (R-10): the builder derives every planted value from the limit
 * of a planting row, never from a number of its own.
 */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetSpecsTest {

  private static final List<ClauseDatasetSpecs.Row> ROWS =
      List.of(
          row("XX1", "WORKING_HOURS", "XX_PARAM_A", 10, "MAX"),
          row("XX2", "LEAVE", "XX_PARAM_B", 20, "MIN"),
          row("XX3", "OVERTIME", "XX_PARAM_C", 6, "MAX"),
          row("XX4", "TERMINATION", "XX_PARAM_D", 3, "MIN"),
          row("XX5", "REST_AND_HOLIDAYS", "XX_PARAM_E", 1, "MIN"));

  private static ClauseDatasetSpecs.Row row(
      String id, String type, String parameter, double value, String kind) {
    return new ClauseDatasetSpecs.Row(
        id,
        type,
        parameter,
        value,
        "UNITS",
        kind,
        "XX-1:" + id.substring(2) + "@original",
        "an invented quote",
        "https://example.invalid/xx",
        "unreviewed",
        "an invented caveat",
        id.equals("XX2") ? "interpretive" : "textual");
  }

  private static List<Map<String, Object>> build(int count, long seed) {
    return ClauseDatasetSpecs.build(ROWS, count, seed);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> clauses(Map<String, Object> spec) {
    return (List<Map<String, Object>>) spec.get("clauses");
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> gold(Map<String, Object> clause) {
    return (Map<String, Object>) clause.get("gold");
  }

  @SuppressWarnings("unchecked")
  private static double value(Map<String, Object> clause) {
    return ((Number) ((List<Map<String, Object>>) clause.get("facts")).get(0).get("value"))
        .doubleValue();
  }

  private static double limit(Map<String, Object> clause) {
    return ((Number) gold(clause).get("limitValue")).doubleValue();
  }

  @Test
  void shouldBuildTheSameSpecsForTheSameSeed_andDifferentOnesForAnother() {
    assertThat(build(5, 7)).isEqualTo(build(5, 7));
    assertThat(build(5, 7)).isNotEqualTo(build(5, 8));
  }

  @Test
  void shouldGiveTenClausesInContractOrder_withDistinctTypes() {
    for (Map<String, Object> spec : build(6, 7)) {
      List<String> types = clauses(spec).stream().map(c -> (String) c.get("clauseType")).toList();
      assertThat(types).hasSize(10).doesNotHaveDuplicates();
      assertThat(types.stream().map(ClauseDatasetSpecs.TYPES::indexOf).toList()).isSorted();
    }
  }

  @Test
  void shouldCoverAll22ClauseTypes_overThreeSpecs() {
    Set<String> seen = new HashSet<>();
    build(3, 7).forEach(spec -> clauses(spec).forEach(c -> seen.add((String) c.get("clauseType"))));

    assertThat(seen).containsExactlyInAnyOrderElementsOf(ClauseDatasetSpecs.TYPES);
  }

  @Test
  void shouldPlantTwoToFourRisksPerSpec() {
    for (Map<String, Object> spec : build(20, 7)) {
      long planted = clauses(spec).stream().filter(c -> (boolean) gold(c).get("planted")).count();
      assertThat(planted).isBetween(2L, 4L);
      assertThat((List<?>) spec.get("plantedRisks")).hasSizeGreaterThanOrEqualTo((int) planted);
    }
  }

  @Test
  void shouldPutEachValueOnTheRightSideOfItsLimit() {
    for (Map<String, Object> spec : build(20, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        if (c.get("valueClass") == null) {
          continue;
        }
        double v = value(c);
        double l = limit(c);
        boolean max = "MAX".equals(gold(c).get("limitKind"));
        switch ((String) c.get("valueClass")) {
          case "COMPLIANT_AT_LIMIT", "AMBIGUOUS_QUALIFIED" -> assertThat(v).isEqualTo(l);
          case "COMPLIANT_GENEROUS" -> assertThat(max ? v < l : v > l).isTrue();
          case "VIOLATING_NEAR", "VIOLATING_FAR" -> assertThat(max ? v > l : v < l).isTrue();
          default -> throw new AssertionError(c.get("valueClass"));
        }
      }
    }
  }

  @Test
  void shouldKeepNearViolationsNearTheLimit_andFarOnesFarther() {
    for (Map<String, Object> spec : build(20, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        double l = c.get("valueClass") == null ? 0 : limit(c);
        double distance = c.get("valueClass") == null ? 0 : Math.abs(value(c) - l);
        if ("VIOLATING_NEAR".equals(c.get("valueClass"))) {
          assertThat(distance).isLessThanOrEqualTo(Math.max(1.0, Math.round(0.15 * l)));
        }
        if ("VIOLATING_FAR".equals(c.get("valueClass"))) {
          double step = l < 5 ? 0.5 : 1.0;
          assertThat(distance).isGreaterThanOrEqualTo(Math.max(step, 0.2 * l) * 0.99);
        }
      }
    }
  }

  @Test
  void shouldUseEveryValueClass_andEveryNumberStyle() {
    Set<Object> valueClasses = new HashSet<>();
    Set<Object> styles = new HashSet<>();
    build(20, 7)
        .forEach(
            spec ->
                clauses(spec)
                    .forEach(
                        c -> {
                          valueClasses.add(c.get("valueClass"));
                          styles.add(c.get("numberStyle"));
                        }));

    assertThat(valueClasses)
        .contains(
            "COMPLIANT_AT_LIMIT",
            "COMPLIANT_GENEROUS",
            "VIOLATING_NEAR",
            "VIOLATING_FAR",
            "AMBIGUOUS_QUALIFIED");
    assertThat(styles).contains("DIGITS", "WORDS", "BOTH");
  }

  @Test
  void shouldAskForWordsOnlyWhenTheValueHasAWordForm() {
    for (Map<String, Object> spec : build(30, 11)) {
      for (Map<String, Object> c : clauses(spec)) {
        if ("WORDS".equals(c.get("numberStyle")) || "BOTH".equals(c.get("numberStyle"))) {
          double v = value(c);
          boolean wordable =
              v == Math.rint(v) && v >= 0 && v <= 199 || Set.of(0.5, 1.5, 2.5).contains(v);
          assertThat(wordable).as("value %s", v).isTrue();
        }
      }
    }
  }

  @Test
  void shouldGiveAmbiguousClausesTheLimitValue_aQualifierMode_andACitation() {
    boolean found = false;
    for (Map<String, Object> spec : build(20, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        if ("AMBIGUOUS_QUALIFIED".equals(c.get("valueClass"))) {
          found = true;
          assertThat(c.get("mode")).isEqualTo("STATE_FACTS_QUALIFIED");
          assertThat(gold(c).get("riskKind")).isEqualTo("AMBIGUITY");
          assertThat(gold(c).get("requiresCitation")).isEqualTo(true);
          assertThat((List<?>) gold(c).get("acceptableSectionKeys")).hasSize(1);
        }
      }
    }
    assertThat(found).isTrue();
  }

  @Test
  void shouldNeverShowTheModelTheLabel() throws Exception {
    ObjectMapper json = new ObjectMapper();
    for (Map<String, Object> spec : build(10, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        String view = json.writeValueAsString(c.get("modelView")).toLowerCase();
        assertThat(view)
            .doesNotContain("gold", "planted", "sectionkey", "risk", "conflict", "limit", "xx-1");
      }
    }
  }

  @Test
  void shouldCarryTheUnreviewedLegalStatusIntoTheGoldLabel() {
    for (Map<String, Object> spec : build(10, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        if (c.get("valueClass") != null) {
          assertThat(gold(c).get("legalStatus")).isEqualTo("unreviewed");
        }
      }
    }
  }

  @Test
  void shouldRecordAnOmissionOnlyForATypeThatIsAbsent() {
    boolean any = false;
    for (Map<String, Object> spec : build(10, 7)) {
      Set<Object> present = new HashSet<>();
      clauses(spec).forEach(c -> present.add(c.get("clauseType")));
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> omissions = (List<Map<String, Object>>) spec.get("omissions");
      for (Map<String, Object> o : omissions) {
        any = true;
        assertThat(present).doesNotContain(o.get("clauseType"));
        assertThat(o.get("kind")).isEqualTo("OMISSION");
      }
    }
    assertThat(any).isTrue();
  }

  @Test
  void shouldShowTheModelANaturalUnitPhrase_neverTheRawEnumToken() {
    assertThat(ClauseDatasetSpecs.unitPhrase("DAYS")).isEqualTo("days");
    assertThat(ClauseDatasetSpecs.unitPhrase("WORKING_DAYS")).isEqualTo("working days");
    assertThat(ClauseDatasetSpecs.unitPhrase("TIMES_ORDINARY_RATE"))
        .isEqualTo("times the ordinary rate");
    for (Map<String, Object> spec : build(10, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        @SuppressWarnings("unchecked")
        Map<String, Object> view = (Map<String, Object>) c.get("modelView");
        if (view.get("facts") instanceof List<?> facts) {
          for (Object f : facts) {
            String unit = String.valueOf(((Map<?, ?>) f).get("unit"));
            assertThat(unit).isEqualTo(unit.toLowerCase()).doesNotContain("_");
          }
        }
      }
    }
  }

  @Test
  void shouldKeepTheEarlierSpecsUnchanged_whenMoreAreBuilt() {
    // A top-up run adds specs after the existing ones; it must not change the ones already written.
    List<Map<String, Object>> few = build(8, 7);
    List<Map<String, Object>> more = build(14, 7);

    assertThat(more.subList(0, 8)).isEqualTo(few);
    assertThat(more.get(13).get("id")).isEqualTo("scl-0014");
  }

  @Test
  void shouldListTheKeysOfEveryModelViewFactInOneFixedOrder() {
    // Map.of iterates in a different order in every JVM run; the written spec files must not.
    int seen = 0;
    for (Map<String, Object> spec : build(10, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        @SuppressWarnings("unchecked")
        Map<String, Object> view = (Map<String, Object>) c.get("modelView");
        if (view.get("facts") instanceof List<?> facts) {
          for (Object f : facts) {
            seen++;
            assertThat(new ArrayList<Object>(((Map<?, ?>) f).keySet()))
                .containsExactly("what", "value", "unit");
          }
        }
      }
    }
    assertThat(seen).isGreaterThan(10);
  }

  @Test
  void shouldCarryTheDirectionBasisOfThePlantingRowIntoTheGoldLabel_butNeverToTheModel()
      throws Exception {
    ObjectMapper json = new ObjectMapper();
    Set<Object> seen = new HashSet<>();
    for (Map<String, Object> spec : build(20, 7)) {
      for (Map<String, Object> c : clauses(spec)) {
        Map<String, Object> g = gold(c);
        if (c.get("valueClass") != null) {
          String expected = "XX2".equals(g.get("plantingRow")) ? "interpretive" : "textual";
          assertThat(g.get("directionBasis")).isEqualTo(expected);
          seen.add(g.get("directionBasis"));
        } else {
          assertThat(g.get("directionBasis")).isNull();
        }
        assertThat(json.writeValueAsString(c.get("modelView")).toLowerCase())
            .doesNotContain("directionbasis", "interpretive", "textual");
      }
    }
    assertThat(seen).containsExactlyInAnyOrder("textual", "interpretive");
  }
}
