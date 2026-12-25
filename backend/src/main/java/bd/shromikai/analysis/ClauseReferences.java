package bd.shromikai.analysis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Models are given the clauses under the pipeline's ids ({@code c1}, {@code c2}, …) and sometimes
 * write those ids into their prose. A reader knows only the contract's own numbering, which differs
 * whenever the document opens with an unnumbered title or preamble. This rewrites the ids in
 * model-written text; it is never applied to the contract's own text or to statute quotes.
 */
final class ClauseReferences {

  private static final String ID = "(?<![A-Za-z0-9_])[cC]\\d{1,3}(?![A-Za-z0-9_])";
  private static final String SEPARATOR =
      "\\s*(?:,|/|&|-|–|\\band\\b|\\bor\\b|\\bto\\b|ও|এবং|বা)\\s*(?:(?:\\band\\b|\\bor\\b)\\s+)?";
  private static final String BANGLA_WORD = "(?:ধারা|অনুচ্ছেদ|শর্ত|দফা)";

  /** An optional word for "clause", then one id or a list of ids. */
  private static final Pattern REFERENCES =
      Pattern.compile(
          "(?<word>(?:\\b[Cc]lauses?|"
              + BANGLA_WORD
              + "[\\u0980-\\u09FF]*)\\s+)?(?<ids>"
              + ID
              + "(?:"
              + SEPARATOR
              + ID
              + ")*)");

  private static final Pattern ONE_ID = Pattern.compile(ID);
  private static final Pattern FOLLOWING_WORD = Pattern.compile("\\s*" + BANGLA_WORD);

  /** Contract numbers by clause id; empty for the unnumbered opening of a numbered contract. */
  private final Map<String, String> numbers;

  private final boolean bangla;

  private ClauseReferences(Map<String, String> numbers, boolean bangla) {
    this.numbers = numbers;
    this.bangla = bangla;
  }

  static UnaryOperator<String> in(List<Clause> clauses, String language) {
    boolean bangla = "bn".equals(language);
    boolean numbered = clauses.stream().anyMatch(c -> c.label() != null);
    // a contract may use "c2" for something of its own: such a token is never rewritten
    Set<String> ownWords = new HashSet<>();
    for (Clause c : clauses) {
      Matcher m = ONE_ID.matcher(c.text().reveal());
      while (m.find()) {
        ownWords.add(m.group().toLowerCase(Locale.ROOT));
      }
    }
    Map<String, String> numbers = new HashMap<>();
    for (Clause c : clauses) {
      if (ownWords.contains(c.id())) {
        continue;
      }
      String number = c.label() != null ? bare(c.label()) : numbered ? "" : c.id().substring(1);
      numbers.put(c.id(), bangla ? banglaDigits(number) : number);
    }
    ClauseReferences references = new ClauseReferences(numbers, bangla);
    return references::rewrite;
  }

  private String rewrite(String text) {
    Matcher m = REFERENCES.matcher(text);
    return m.replaceAll(match -> Matcher.quoteReplacement(replacement(text, match)));
  }

  private String replacement(String text, MatchResult match) {
    String ids = match.group(2);
    List<String> found = new ArrayList<>();
    ONE_ID.matcher(ids).results().forEach(r -> found.add(r.group().toLowerCase(Locale.ROOT)));
    if (!numbers.keySet().containsAll(found)) {
      return match.group();
    }
    String word = match.group(1);
    boolean sentenceStart = startsSentence(text, match.start());
    if (word != null) {
      // "clause c1" on the unnumbered opening reads "the preamble"
      if (found.size() == 1 && numbers.get(found.get(0)).isEmpty()) {
        return preamble(startsSentence(text, match.start()));
      }
      return word + numbersOnly(ids);
    }
    if (FOLLOWING_WORD.matcher(text).region(match.end(), text.length()).lookingAt()) {
      return numbersOnly(ids);
    }
    Matcher each = ONE_ID.matcher(ids);
    return each.replaceAll(
        r -> {
          String number = numbers.get(r.group().toLowerCase(Locale.ROOT));
          boolean capital = sentenceStart && r.start() == 0;
          if (number.isEmpty()) {
            return preamble(capital);
          }
          return (bangla ? "শর্ত " : capital ? "Clause " : "clause ") + number;
        });
  }

  private String numbersOnly(String ids) {
    return ONE_ID
        .matcher(ids)
        .replaceAll(
            r -> {
              String number = numbers.get(r.group().toLowerCase(Locale.ROOT));
              return number.isEmpty() ? preamble(false) : Matcher.quoteReplacement(number);
            });
  }

  private String preamble(boolean capital) {
    return bangla ? "ভূমিকা অংশ" : capital ? "The preamble" : "the preamble";
  }

  private static boolean startsSentence(String text, int at) {
    int i = at - 1;
    while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
      i--;
    }
    return i < 0 || ".!?।".indexOf(text.charAt(i)) >= 0;
  }

  /** "7." and "7)" are 7; "(a)" stays as written. */
  private static String bare(String label) {
    String s = label.strip();
    if (s.startsWith("(")) {
      return s;
    }
    return s.endsWith(".") || s.endsWith(")") ? s.substring(0, s.length() - 1) : s;
  }

  private static String banglaDigits(String value) {
    StringBuilder out = new StringBuilder(value.length());
    value.chars().forEach(c -> out.append((char) (c >= '0' && c <= '9' ? '০' + (c - '0') : c)));
    return out.toString();
  }
}
