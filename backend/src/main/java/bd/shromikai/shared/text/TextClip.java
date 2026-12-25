package bd.shromikai.shared.text;

/** Shortens text for display: the cut falls between words and is marked with an ellipsis. */
public final class TextClip {

  private static final String DANGLING = ",;:([{-–—";
  private static final char ELLIPSIS = '…';

  private TextClip() {}

  /**
   * {@code text} unchanged when it has at most {@code max} characters; otherwise its longest run of
   * whole words that fits, followed by an ellipsis, {@code max} characters at most. A single word
   * longer than the limit is cut between code points.
   */
  public static String clip(String text, int max) {
    if (text.length() <= max) {
      return text;
    }
    int cut = max - 1;
    while (cut > 0 && !Character.isWhitespace(text.charAt(cut))) {
      cut--;
    }
    if (cut == 0) {
      cut = max - 1;
      if (Character.isHighSurrogate(text.charAt(cut - 1))) {
        cut--;
      }
    }
    int end = cut;
    while (end > 0
        && (Character.isWhitespace(text.charAt(end - 1))
            || DANGLING.indexOf(text.charAt(end - 1)) >= 0)) {
      end--;
    }
    return text.substring(0, end) + ELLIPSIS;
  }
}
