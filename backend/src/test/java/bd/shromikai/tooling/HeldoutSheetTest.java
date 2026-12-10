package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The printable review sheet for a lawyer (ADR-0033). The entries here are invented. */
@Tag("unit")
@Requirement("FR-80")
class HeldoutSheetTest {

  private static HeldoutSheet.Entry entry(String id, String text) {
    return new HeldoutSheet.Entry(
        id,
        "Abstain",
        "PROBATION",
        text,
        "AMBIGUITY",
        "NOT_VERIFIED",
        "XX-1:1@original",
        "https://example.invalid/xx-1",
        "Section text <b>with markup</b> & more.",
        "A caveat.");
  }

  @Test
  void shouldLeaveReviewerNameRoleAndDateBlank() {
    String html = HeldoutSheet.render(List.of(entry("a-1", "A clause.")), "clause-aware-v1");

    assertThat(html)
        .containsPattern("Reviewer name[^<]*</label>\\s*<input[^>]*value=\"\"")
        .containsPattern("Role[^<]*</label>\\s*<input[^>]*value=\"\"")
        .containsPattern("Date[^<]*</label>\\s*<input[^>]*value=\"\"");
  }

  @Test
  void shouldEscapeClauseAndSectionText() {
    String html = HeldoutSheet.render(List.of(entry("a-1", "x <script>alert(1)</script> y")), "v");

    assertThat(html).doesNotContain("<script>alert(1)</script>").contains("&lt;script&gt;");
    assertThat(html).contains("Section text &lt;b&gt;with markup&lt;/b&gt; &amp; more.");
  }

  @Test
  void shouldShowTheSourceUrlTheLabelAndTheCaveatOfEveryEntry() {
    String html = HeldoutSheet.render(List.of(entry("a-1", "A clause.")), "v");

    assertThat(html)
        .contains("https://example.invalid/xx-1")
        .contains("NOT_VERIFIED")
        .contains("A caveat.");
  }

  @Test
  void shouldAskTheThreeQuestionsForEveryEntry() {
    String html = HeldoutSheet.render(List.of(entry("a-1", "One."), entry("a-2", "Two.")), "v");

    for (String prefix : List.of("governs-", "label-", "comment-")) {
      java.util.regex.Matcher m =
          java.util.regex.Pattern.compile("name=\"(" + prefix + "[^\"]+)\"").matcher(html);
      java.util.Set<String> names = new java.util.TreeSet<>();
      while (m.find()) {
        names.add(m.group(1));
      }
      assertThat(names).containsExactly(prefix + "a-1", prefix + "a-2");
    }
  }

  @Test
  void shouldBePrintableAndSayThatItIsNotLegalAdviceOrReviewed() {
    String html = HeldoutSheet.render(List.of(entry("a-1", "A clause.")), "v");

    assertThat(html).contains("@media print").contains("page-break-inside");
    assertThat(html).contains("not reviewed").contains("synthetic");
  }

  @Test
  void shouldNeverPrefillAnAnswer() {
    String html = HeldoutSheet.render(List.of(entry("a-1", "A clause.")), "v");

    assertThat(html).doesNotContain("checked").doesNotContain("selected");
  }

  @Test
  void shouldSampleTheSameEntriesEveryTimeAndSplitThemEvenly() {
    List<HeldoutSets.Item> items = new java.util.ArrayList<>();
    for (int i = 0; i < 20; i++) {
      boolean verify = i % 2 == 0;
      items.add(
          new HeldoutSets.Item(
              "i" + i,
              "test",
              verify ? "VERIFY" : "ABSTAIN",
              false,
              "c" + i,
              "p" + i,
              "en",
              "WORKING_HOURS",
              "text",
              List.of(),
              "CONFLICT/VAGUE",
              null,
              verify ? "VERIFIED" : "NOT_VERIFIED",
              "basis",
              "claim",
              "quote",
              "XX-1:1@original",
              "basis"));
    }

    List<HeldoutSets.Item> a = HeldoutSheet.sample(items, 3, 5L);

    assertThat(a).isEqualTo(HeldoutSheet.sample(items, 3, 5L));
    assertThat(a.stream().filter(i -> i.kind().equals("VERIFY"))).hasSize(3);
    assertThat(a.stream().filter(i -> i.kind().equals("ABSTAIN"))).hasSize(3);
  }
}
