package bd.shromikai.verify;

/**
 * The clause-aware verifier's answer to "does this section govern what the clause is about?"
 * (ADR-0033). Only {@link #GOVERNS} lets a supported citation reach {@code VERIFIED}.
 */
public enum Governs {
  /** The section sets, limits or defines the very matter the clause deals with. */
  GOVERNS,
  /** The section is in the same area of law, or is general or definitional, but does not. */
  RELATED_ONLY,
  /** The section deals with another matter. */
  DOES_NOT_GOVERN
}
