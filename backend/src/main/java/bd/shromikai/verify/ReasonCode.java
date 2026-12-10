package bd.shromikai.verify;

/** Why a check failed or could not pass (api.md §5.6). */
public enum ReasonCode {
  SECTION_NOT_FOUND,
  ACT_MISMATCH,
  SECTION_NOT_CURRENT,
  ACT_NOT_IN_PACK,
  NOT_IN_CANDIDATES,
  QUOTE_TOO_SHORT,
  QUOTE_TOO_LONG,
  QUOTE_NOT_FOUND,
  QUOTE_BELOW_THRESHOLD,
  QUOTE_WRONG_LANGUAGE,
  SUPPORT_PARTIAL,
  SUPPORT_LOW_CONFIDENCE,
  SUPPORT_CONTRADICTS,
  SUPPORT_UNRELATED,
  VERIFIER_UNAVAILABLE,
  /** The section supports the claim but does not govern the clause it is cited for (ADR-0033). */
  SUBJECT_NOT_GOVERNED
}
