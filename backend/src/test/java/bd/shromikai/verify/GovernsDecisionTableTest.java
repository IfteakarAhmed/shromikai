package bd.shromikai.verify;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import bd.shromikai.verify.DecisionTable.Decision;
import bd.shromikai.verify.DecisionTable.SupportInput;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0033: a clause-aware verifier may add a {@code governs} answer. It can only demote a {@code
 * SUPPORTS} citation; it never makes any decision more permissive, and an absent answer leaves the
 * table of ADR-0002 exactly as it was.
 */
@Tag("unit")
@Requirement("FR-45")
class GovernsDecisionTableTest {

  private static final double MIN = 0.70;

  private static Decision decide(SupportInput support) {
    return DecisionTable.decide(CheckOutcome.PASS, CheckOutcome.PASS, support, MIN);
  }

  private static int rank(VerificationStatus status) {
    return switch (status) {
      case VERIFIED -> 2;
      case UNCERTAIN -> 1;
      case REJECTED -> 0;
    };
  }

  @Test
  void shouldVerifyASupportedCitationOfASectionThatGoverns() {
    Decision d = decide(new SupportInput.Judged(SupportLabel.SUPPORTS, 0.9, Governs.GOVERNS));

    assertThat(d.status()).isEqualTo(VerificationStatus.VERIFIED);
    assertThat(d.supportReasons()).isEmpty();
  }

  @Test
  void shouldNotVerifyASupportedCitationOfASectionThatIsOnlyRelated() {
    Decision d = decide(new SupportInput.Judged(SupportLabel.SUPPORTS, 0.95, Governs.RELATED_ONLY));

    assertThat(d.status()).isEqualTo(VerificationStatus.UNCERTAIN);
    assertThat(d.supportReasons()).containsExactly(ReasonCode.SUBJECT_NOT_GOVERNED);
  }

  @Test
  void shouldNotVerifyASupportedCitationOfASectionThatDoesNotGovern() {
    Decision d =
        decide(new SupportInput.Judged(SupportLabel.SUPPORTS, 0.95, Governs.DOES_NOT_GOVERN));

    assertThat(d.status()).isEqualTo(VerificationStatus.UNCERTAIN);
    assertThat(d.supportReasons()).containsExactly(ReasonCode.SUBJECT_NOT_GOVERNED);
  }

  @Test
  void shouldReportBothReasonsWhenConfidenceIsLowAndTheSectionDoesNotGovern() {
    Decision d = decide(new SupportInput.Judged(SupportLabel.SUPPORTS, 0.5, Governs.RELATED_ONLY));

    assertThat(d.status()).isEqualTo(VerificationStatus.UNCERTAIN);
    assertThat(d.supportReasons())
        .containsExactly(ReasonCode.SUPPORT_LOW_CONFIDENCE, ReasonCode.SUBJECT_NOT_GOVERNED);
  }

  @Test
  void shouldLeaveTheTableOfAdr0002UnchangedWithoutAnAnswer() {
    for (SupportLabel label : SupportLabel.values()) {
      for (double confidence : new double[] {0.0, 0.69, 0.70, 0.99}) {
        assertThat(decide(new SupportInput.Judged(label, confidence, null)))
            .isEqualTo(decide(new SupportInput.Judged(label, confidence)));
      }
    }
  }

  @Test
  void shouldNeverMakeAnyDecisionMorePermissive() {
    for (SupportLabel label : SupportLabel.values()) {
      for (double confidence : new double[] {0.0, 0.5, 0.69, 0.70, 0.95, 1.0}) {
        VerificationStatus without = decide(new SupportInput.Judged(label, confidence)).status();
        for (Governs governs : Governs.values()) {
          VerificationStatus with =
              decide(new SupportInput.Judged(label, confidence, governs)).status();
          assertThat(rank(with))
              .as("%s %.2f %s", label, confidence, governs)
              .isLessThanOrEqualTo(rank(without));
        }
      }
    }
  }

  @Test
  void shouldOnlyEverChangeASupportsDecision() {
    for (SupportLabel label :
        List.of(SupportLabel.PARTIAL, SupportLabel.CONTRADICTS, SupportLabel.UNRELATED)) {
      for (Governs governs : Governs.values()) {
        assertThat(decide(new SupportInput.Judged(label, 0.99, governs)))
            .isEqualTo(decide(new SupportInput.Judged(label, 0.99)));
      }
    }
  }

  @Test
  void shouldNeverTurnAnUncertainOrRejectedDecisionIntoAVerifiedOne() {
    for (Governs governs : Governs.values()) {
      assertThat(decide(new SupportInput.Judged(SupportLabel.SUPPORTS, 0.69, governs)).status())
          .isNotEqualTo(VerificationStatus.VERIFIED);
      assertThat(decide(new SupportInput.Judged(SupportLabel.UNRELATED, 1.0, governs)).status())
          .isEqualTo(VerificationStatus.REJECTED);
    }
  }
}
