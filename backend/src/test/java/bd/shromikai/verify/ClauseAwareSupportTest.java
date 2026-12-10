package bd.shromikai.verify;

import static bd.shromikai.verify.VerifyFixtures.CLAIM_NOTICE;
import static bd.shromikai.verify.VerifyFixtures.KEY_NOTICE;
import static bd.shromikai.verify.VerifyFixtures.NOTICE_TEXT;
import static bd.shromikai.verify.VerifyFixtures.QUOTE_NOTICE;
import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.PromptRegistry;
import bd.shromikai.shared.ai.PromptRenderer;
import bd.shromikai.shared.ai.PromptRenderer.Rendered;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.testsupport.TestGateways;
import bd.shromikai.verify.VerifyFixtures.Corpus;
import bd.shromikai.verify.VerifyFixtures.SupportPort;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0033: the clause-aware support check (prompt {@code verify-support-claude} v3). The clause
 * context is a clause type and typed facts, never clause text (R-06). Without a context the request
 * is the one of prompt v2, byte for byte, so the recorded citation cases replay unchanged.
 */
@Tag("unit")
@Requirement("FR-44")
class ClauseAwareSupportTest {

  private static final ClauseContext CONTEXT =
      new ClauseContext(
          "NOTICE_AND_RESIGNATION", List.of(new FactView("NOTICE_BY_WORKER", 30.0, "DAYS")));

  private static String governsAnswer(String label, double confidence, String governs) {
    return "{\"label\":\""
        + label
        + "\",\"confidence\":"
        + confidence
        + ",\"governs\":\""
        + governs
        + "\",\"reason\":\"stub\"}";
  }

  private static final String V2_ANSWER =
      "{\"label\":\"SUPPORTS\",\"confidence\":0.9,\"reason\":\"stub\"}";

  /**
   * {@code claude} is the Claude port that answered; {@code gemini} is null when not configured.
   */
  private record Run(SupportPort claude, SupportPort gemini, Verdict verdict) {}

  private Run run(
      boolean geminiConfigured,
      @Nullable ClauseContext context,
      boolean clauseAware,
      String answerJson) {
    SupportPort claude = new SupportPort("anthropic", r -> TestGateways.json(answerJson));
    SupportPort gemini = new SupportPort("gemini", r -> VerifyFixtures.verdict("SUPPORTS", 0.9));
    var models = VerifyFixtures.models(geminiConfigured ? "gemini-test" : null);
    CitationVerifier verifier =
        VerifyFixtures.verifier(
            new Corpus(),
            VerifyFixtures.gateway(models, claude, gemini),
            models,
            true,
            clauseAware);
    ClaimedCitation claim =
        VerifyFixtures.llmClaim(KEY_NOTICE, QUOTE_NOTICE, CLAIM_NOTICE).withClauseContext(context);
    Verdict verdict = verifier.verify(claim, VerifyFixtures.context(KEY_NOTICE));
    return new Run(claude, gemini, verdict);
  }

  @Test
  void shouldAskTheV3PromptWithTypeAndFactsWhenTheSwitchIsOnAndAContextExists() {
    Run run = run(false, CONTEXT, true, governsAnswer("SUPPORTS", 0.92, "GOVERNS"));

    ChatRequest request = run.claude().calls.getFirst();
    assertThat(request.user().reveal())
        .contains("NOTICE_AND_RESIGNATION")
        .contains("NOTICE_BY_WORKER")
        .contains(NOTICE_TEXT);
    assertThat(run.verdict().verified()).isTrue();
  }

  @Test
  void shouldNeverShowTheVerifierClauseText() {
    Run run = run(false, CONTEXT, true, governsAnswer("SUPPORTS", 0.92, "GOVERNS"));

    String sent =
        run.claude().calls.getFirst().system() + run.claude().calls.getFirst().user().reveal();
    assertThat(sent).doesNotContain("ZQXJ-CANARY").doesNotContain("The Worker must give");
  }

  @Test
  void shouldNotVerifyWhenTheModelSaysTheSectionDoesNotGovernTheClause() {
    Run run = run(false, CONTEXT, true, governsAnswer("SUPPORTS", 0.93, "RELATED_ONLY"));

    assertThat(run.verdict().verified()).isFalse();
    assertThat(run.verdict().result().status()).isEqualTo(VerificationStatus.UNCERTAIN);
    assertThat(run.verdict().result().reasonCodes()).contains(ReasonCode.SUBJECT_NOT_GOVERNED);
  }

  @Test
  void shouldUseOnlyClaudeForTheClauseAwareCheckEvenWhenGeminiIsConfigured() {
    Run run = run(true, CONTEXT, true, governsAnswer("SUPPORTS", 0.92, "GOVERNS"));

    assertThat(run.gemini().calls).isEmpty();
    assertThat(run.claude().calls).hasSize(1);
    assertThat(run.verdict().result().checks().support().independence())
        .isEqualTo(VerifierIndependence.SAME_FAMILY);
  }

  @Test
  void shouldStayOnPromptV2WhenTheSwitchIsOff() {
    Run run = run(false, CONTEXT, false, V2_ANSWER);

    assertThat(run.claude().calls.getFirst().user().reveal())
        .doesNotContain("NOTICE_AND_RESIGNATION");
    assertThat(run.verdict().verified()).isTrue();
  }

  @Test
  void shouldStayOnPromptV2WhenThereIsNoClauseContext() {
    Run run = run(false, null, true, V2_ANSWER);

    assertThat(run.claude().calls.getFirst().user().reveal())
        .doesNotContain("NOTICE_AND_RESIGNATION");
  }

  /**
   * The 72 recorded citation cases carry no clause context. Their request must be exactly what
   * prompt v2 renders for the four old variables, so the recorded fixtures (named by the request
   * hash) are still found.
   */
  @Test
  void shouldSendAByteIdenticalV2RequestWhenThereIsNoContext() {
    for (boolean clauseAware : new boolean[] {true, false}) {
      Run run = run(false, null, clauseAware, V2_ANSWER);
      ChatRequest sent = run.claude().calls.getFirst();

      PromptRegistry registry = new PromptRegistry(TestGateways.MAPPER);
      Rendered expected =
          new PromptRenderer(TestGateways.MAPPER)
              .render(
                  registry.get("verify-support-claude", 2),
                  Map.of(
                      "claim", CLAIM_NOTICE,
                      "quote", QUOTE_NOTICE,
                      "section_text", NOTICE_TEXT,
                      "translation_text", "none"));

      assertThat(sent.promptVersion()).isEqualTo(2);
      assertThat(sent.system()).isEqualTo(expected.system());
      assertThat(sent.user().reveal()).isEqualTo(expected.user().reveal());
    }
  }

  @Test
  void shouldKeepTheOldPromptVersionsAsTheyWere() {
    PromptRegistry registry = new PromptRegistry(TestGateways.MAPPER);

    for (int version : new int[] {1, 2}) {
      assertThat(registry.get("verify-support-claude", version).variables())
          .extracting(v -> v.name())
          .containsExactlyInAnyOrder("claim", "quote", "section_text", "translation_text");
    }
    assertThat(registry.get("verify-support-claude", 3).variables())
        .extracting(v -> v.name())
        .containsExactlyInAnyOrder(
            "claim", "quote", "section_text", "translation_text", "clause_type", "clause_facts");
  }

  @Test
  void shouldDeclareTheClauseVariablesOfV3TrustedAndTheClaimUntrusted() {
    PromptRegistry registry = new PromptRegistry(TestGateways.MAPPER);

    var variables = registry.get("verify-support-claude", 3).variables();

    for (var v : variables) {
      boolean untrusted = v.name().equals("claim") || v.name().equals("quote");
      assertThat(v.untrusted()).as(v.name()).isEqualTo(untrusted);
    }
  }

  @Test
  void shouldKeepTheClaimInsideTheContractClauseElementOnV3() {
    Run run = run(false, CONTEXT, true, governsAnswer("SUPPORTS", 0.92, "GOVERNS"));
    String user = run.claude().calls.getFirst().user().reveal();
    int open = user.indexOf("<contract_clause>");
    int close = user.indexOf("</contract_clause>");

    assertThat(user.indexOf(CLAIM_NOTICE)).isBetween(open, close);
    assertThat(SensitiveText.of(user).toString()).doesNotContain(CLAIM_NOTICE);
  }
}
