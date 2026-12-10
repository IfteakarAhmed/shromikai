package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The selection and freezing of the clause-aware evaluation sets (ADR-0033). The dataset here is
 * invented (fictional section keys, R-10); no real dataset file is read.
 */
@Tag("unit")
@Requirement("FR-80")
class HeldoutSetsTest {

  @TempDir Path dir;

  private static final String[] ABSTAIN_TYPES = {
    "TRANSFER_AND_DEPLOYMENT", "CONFIDENTIALITY", "INTELLECTUAL_PROPERTY", "PROBATION", "OTHER"
  };
  private static final String[] VERIFY_TYPES = {"WORKING_HOURS", "LEAVE", "OVERTIME"};

  @BeforeEach
  void dataset() throws IOException {
    Files.createDirectories(dir.resolve("clauses"));
    List<String> lines = new ArrayList<>();
    List<String> testPairs = new ArrayList<>();
    List<String> devPairs = new ArrayList<>();
    int p = 0;
    for (int i = 0; i < 40; i++) {
      String pair = String.format("xx-%04d", ++p);
      (i % 4 == 0 ? devPairs : testPairs).add(pair);
      int label = 1;
      for (String type : ABSTAIN_TYPES) {
        lines.add(row(pair, "bn", label, type, "AMBIGUITY", false, null));
        lines.add(row(pair, "en", label++, type, "AMBIGUITY", false, null));
      }
      for (String type : VERIFY_TYPES) {
        lines.add(row(pair, "bn", label, type, "CONFLICT", true, "PTX1"));
        lines.add(row(pair, "en", label++, type, "CONFLICT", true, "PTX1"));
      }
    }
    Files.write(dir.resolve("clauses/clauses.jsonl"), lines);
    Files.writeString(
        dir.resolve("splits.yaml"),
        "splits:\n  dev:\n"
            + devPairs.stream().map(x -> "  - " + x + "\n").collect(Collectors.joining())
            + "  test:\n"
            + testPairs.stream().map(x -> "  - " + x + "\n").collect(Collectors.joining()));
    Files.writeString(
        dir.resolve("planting-table.yaml"),
        "rows:\n"
            + "  - id: PTX1\n    clauseType: WORKING_HOURS\n    parameter: DAILY_HOURS\n    value: 8\n"
            + "    unit: HOURS\n    limitKind: MAX\n    directionBasis: textual\n"
            + "    sectionKey: \"XX-1:1@original\"\n    quote: \"a fictional quote\"\n"
            + "    sourceUrl: \"https://example.invalid/xx\"\n    mayBeLawfulUnder: []\n");
  }

  private static String row(
      String pair, String lang, int label, String type, String kind, boolean cites, String pt) {
    return "{\"clauseId\":\""
        + pair
        + "-"
        + lang
        + "-c"
        + label
        + "\",\"pairId\":\""
        + pair
        + "\",\"language\":\""
        + lang
        + "\",\"label\":"
        + label
        + ",\"clauseType\":\""
        + type
        + "\",\"status\":\"ACCEPTED\",\"mode\":\"VAGUE\",\"gold\":{\"planted\":true,\"riskKind\":\""
        + kind
        + "\",\"plantingRow\":"
        + (pt == null ? "null" : "\"" + pt + "\"")
        + ",\"requiresCitation\":"
        + cites
        + "},\"facts\":[],\"text\":\"invented clause "
        + pair
        + " "
        + label
        + "\"}";
  }

  @Test
  void shouldSelectTheSameItemsEveryTime() throws IOException {
    assertThat(HeldoutSets.select(dir, "test", 6, 7L))
        .isEqualTo(HeldoutSets.select(dir, "test", 6, 7L));
  }

  @Test
  void shouldPickTheRequestedCountOfEachKind() throws IOException {
    List<HeldoutSets.Item> items = HeldoutSets.select(dir, "test", 6, 7L);

    assertThat(items.stream().filter(i -> i.kind().equals("ABSTAIN"))).hasSize(6);
    assertThat(items.stream().filter(i -> i.kind().equals("VERIFY"))).hasSize(6);
  }

  @Test
  void shouldNeverPickAClauseTypeThePipelineDoesNotSearch() throws IOException {
    List<HeldoutSets.Item> items = HeldoutSets.select(dir, "test", 12, 7L);

    assertThat(items).noneMatch(i -> HeldoutSets.NO_SEARCH.contains(i.clauseType()));
  }

  @Test
  void shouldSpreadItemsOverClauseTypes() throws IOException {
    List<HeldoutSets.Item> abstain =
        HeldoutSets.select(dir, "test", 8, 7L).stream()
            .filter(i -> i.kind().equals("ABSTAIN"))
            .toList();

    assertThat(abstain.stream().map(HeldoutSets.Item::clauseType).collect(Collectors.toSet()))
        .hasSize(4);
  }

  @Test
  void shouldUseOneLanguagePerClausePairAndAlternate() throws IOException {
    List<HeldoutSets.Item> abstain =
        HeldoutSets.select(dir, "test", 8, 7L).stream()
            .filter(i -> i.kind().equals("ABSTAIN"))
            .toList();

    assertThat(abstain.stream().map(HeldoutSets.Item::language).distinct()).hasSize(2);
    assertThat(abstain.stream().map(i -> i.pairId() + i.clauseId().replaceAll(".*-c", "")))
        .doesNotHaveDuplicates();
  }

  @Test
  void shouldKeepDevAndTestApart() throws IOException {
    Set<String> dev =
        HeldoutSets.select(dir, "dev", 5, 7L).stream()
            .map(HeldoutSets.Item::clauseId)
            .collect(Collectors.toSet());
    Set<String> test =
        HeldoutSets.select(dir, "test", 5, 7L).stream()
            .map(HeldoutSets.Item::clauseId)
            .collect(Collectors.toSet());

    assertThat(dev).doesNotContainAnyElementsOf(test);
  }

  @Test
  void shouldMakeALargerSetContainTheSmallerOne() throws IOException {
    List<String> small =
        HeldoutSets.select(dir, "test", 4, 7L).stream().map(HeldoutSets.Item::clauseType).toList();
    List<String> large =
        HeldoutSets.select(dir, "test", 8, 7L).stream().map(HeldoutSets.Item::clauseType).toList();

    // the first four abstain types of the small set are the first four of the large one
    assertThat(large.subList(0, 4)).isEqualTo(small.subList(0, 4));
  }

  @Test
  void shouldGiveVerifyItemsThePlantedLimitAsClaimAndItsSection() throws IOException {
    HeldoutSets.Item v =
        HeldoutSets.select(dir, "test", 3, 7L).stream()
            .filter(i -> i.kind().equals("VERIFY"))
            .findFirst()
            .orElseThrow();

    assertThat(v.expected()).isEqualTo("VERIFIED");
    assertThat(v.sectionKey()).isEqualTo("XX-1:1@original");
    assertThat(v.quote()).isEqualTo("a fictional quote");
    assertThat(v.claim())
        .isEqualTo("For daily hours, the cited section sets a maximum of 8 hours.");
  }

  @Test
  void shouldLeaveTheSectionOfAnAbstainItemForTheLocalSearch() throws IOException {
    HeldoutSets.Item a =
        HeldoutSets.select(dir, "test", 3, 7L).stream()
            .filter(i -> i.kind().equals("ABSTAIN"))
            .findFirst()
            .orElseThrow();

    assertThat(a.expected()).isEqualTo("NOT_VERIFIED");
    assertThat(a.sectionKey()).isNull();
    assertThat(a.sectionBasis()).isEqualTo("local-search-top1");
  }

  @Test
  void shouldRefuseAChangedFileOfAFrozenSet() throws IOException {
    for (String f : HeldoutSets.FROZEN_FILES) {
      Files.writeString(dir.resolve(f), "content of " + f);
    }
    HeldoutSets.freeze(dir);
    HeldoutSets.verifyFrozen(dir);

    Files.writeString(dir.resolve("test.jsonl"), "edited");

    assertThatThrownBy(() -> HeldoutSets.verifyFrozen(dir))
        .hasMessageContaining("Frozen file changed: test.jsonl");
  }

  @Test
  void shouldRefuseASetWithoutManifest() {
    assertThatThrownBy(() -> HeldoutSets.verifyFrozen(dir)).hasMessageContaining("Not frozen");
  }

  @Test
  void shouldWriteAndReadItemsWithoutLoss() throws IOException {
    List<HeldoutSets.Item> items = HeldoutSets.select(dir, "test", 3, 7L);
    Path file = dir.resolve("x.jsonl");
    Files.writeString(file, HeldoutSets.toJsonl(items));

    assertThat(HeldoutSets.readJsonl(file)).isEqualTo(items);
  }

  @Test
  void shouldKeepTheCommittedSetsFrozenAndShapedAsRegistered() throws IOException {
    Path frozen = Path.of("..", "eval", "heldout", HeldoutSets.VERSION);

    HeldoutSets.verifyFrozen(frozen);

    List<HeldoutSets.Item> dev = HeldoutSets.readJsonl(frozen.resolve("dev.jsonl"));
    List<HeldoutSets.Item> test = HeldoutSets.readJsonl(frozen.resolve("test.jsonl"));
    assertThat(dev).hasSize(30);
    assertThat(test).hasSize(36);
    assertThat(test.stream().filter(HeldoutSets.Item::handBuilt)).hasSize(6);
    assertThat(dev.stream().map(HeldoutSets.Item::clauseId))
        .doesNotContainAnyElementsOf(
            test.stream().map(HeldoutSets.Item::clauseId).collect(Collectors.toSet()));
    assertThat(dev.stream().map(HeldoutSets.Item::pairId))
        .doesNotContainAnyElementsOf(
            test.stream().map(HeldoutSets.Item::pairId).collect(Collectors.toSet()));
    assertThat(dev).allMatch(i -> i.sectionKey() != null && i.quote() != null && i.claim() != null);
    assertThat(test)
        .allMatch(i -> i.sectionKey() != null && i.quote() != null && i.claim() != null);
  }
}
