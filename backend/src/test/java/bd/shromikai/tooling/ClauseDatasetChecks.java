package bd.shromikai.tooling;

import bd.shromikai.shared.text.BanglaNormalizer;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks of the synthetic clause dataset generator (ADR-0029), kept apart from the live call so
 * they can be unit-tested: does a clause state its number (in digits or in words, Bangla or
 * English), is the Bangla plain modern Bangla, and is a clause a near-duplicate of an earlier one.
 * Development tooling, not product code.
 */
final class ClauseDatasetChecks {

  private ClauseDatasetChecks() {}

  // ---------------------------------------------------------------- the fact checker

  /** True when every value is stated in the text, as digits or as a number word. */
  static boolean factsPresent(String text, List<? extends Number> values) {
    return values.stream().allMatch(v -> factPresent(text, v.doubleValue()));
  }

  /**
   * True when {@code value} is stated in {@code text}, as digits or as a Bangla or English word.
   */
  static boolean factPresent(String text, double value) {
    String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
    return digitsPresent(BanglaNormalizer.toLatinDigits(nfc), value) || wordPresent(nfc, value);
  }

  private static boolean digitsPresent(String text, double value) {
    String v = value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    return Pattern.compile("(?<![0-9.])" + Pattern.quote(v) + "(?![0-9]|\\.[0-9])")
        .matcher(text)
        .find();
  }

  private static final String LETTER = "[\\p{L}\\p{M}]";
  private static final String BN_UNIT_SUFFIX =
      "(?:দিন|ঘণ্টা|সপ্তাহ|মাস|বছর|কর্মদিবস|কার্যদিবস|গুণ|শতাংশ)";

  private static boolean wordPresent(String text, double value) {
    String lower = text.toLowerCase(java.util.Locale.ROOT);
    for (String form : wordForms(value)) {
      String f = Normalizer.normalize(form, Normalizer.Form.NFC);
      boolean bangla = f.codePoints().anyMatch(c -> c >= 0x0980 && c <= 0x09FF);
      String tail = bangla ? "(?!" + LETTER + ")|(?=" + BN_UNIT_SUFFIX + ")" : "(?!" + LETTER + ")";
      Pattern p = Pattern.compile("(?<!" + LETTER + ")" + Pattern.quote(f) + "(?:" + tail + ")");
      if (p.matcher(bangla ? text : lower).find()) {
        return true;
      }
    }
    return false;
  }

  /** Number words, Bangla and English, for a value; empty for a value without a word form. */
  static Set<String> wordForms(double value) {
    Set<String> out = new LinkedHashSet<>();
    if (value == 0.5) {
      out.addAll(List.of("আধা", "আধ", "অর্ধ", "অর্ধেক", "half"));
    } else if (value == 1.5) {
      out.addAll(List.of("দেড়", "দেড", "one and a half", "one-and-a-half", "one and half"));
    } else if (value == 2.5) {
      out.addAll(List.of("আড়াই", "আড়াই", "two and a half", "two-and-a-half"));
    } else if (value == Math.rint(value) && value >= 0 && value <= 199) {
      out.addAll(bnWords((int) value));
      out.addAll(enWords((int) value));
    }
    return out;
  }

  private static final String[] BN_0_99 = {
    "শূন্য", "এক", "দুই", "তিন", "চার", "পাঁচ", "ছয়", "সাত", "আট", "নয়",
    "দশ", "এগারো", "বারো", "তেরো", "চৌদ্দ", "পনেরো", "ষোলো", "সতেরো", "আঠারো", "উনিশ",
    "বিশ", "একুশ", "বাইশ", "তেইশ", "চব্বিশ", "পঁচিশ", "ছাব্বিশ", "সাতাশ", "আটাশ", "ঊনত্রিশ",
    "ত্রিশ", "একত্রিশ", "বত্রিশ", "তেত্রিশ", "চৌত্রিশ", "পঁয়ত্রিশ", "ছত্রিশ", "সাঁইত্রিশ",
        "আটত্রিশ", "ঊনচল্লিশ",
    "চল্লিশ", "একচল্লিশ", "বিয়াল্লিশ", "তেতাল্লিশ", "চুয়াল্লিশ", "পঁয়তাল্লিশ", "ছেচল্লিশ",
        "সাতচল্লিশ", "আটচল্লিশ", "ঊনপঞ্চাশ",
    "পঞ্চাশ", "একান্ন", "বাহান্ন", "তিপ্পান্ন", "চুয়ান্ন", "পঞ্চান্ন", "ছাপ্পান্ন", "সাতান্ন",
        "আটান্ন", "ঊনষাট",
    "ষাট", "একষট্টি", "বাষট্টি", "তেষট্টি", "চৌষট্টি", "পঁয়ষট্টি", "ছেষট্টি", "সাতষট্টি",
        "আটষট্টি", "ঊনসত্তর",
    "সত্তর", "একাত্তর", "বাহাত্তর", "তিয়াত্তর", "চুয়াত্তর", "পঁচাত্তর", "ছিয়াত্তর", "সাতাত্তর",
        "আটাত্তর", "ঊনআশি",
    "আশি", "একাশি", "বিরাশি", "তিরাশি", "চুরাশি", "পঁচাশি", "ছিয়াশি", "সাতাশি", "আটাশি", "ঊননব্বই",
    "নব্বই", "একানব্বই", "বিরানব্বই", "তিরানব্বই", "চুরানব্বই", "পঁচানব্বই", "ছিয়ানব্বই",
        "সাতানব্বই", "আটানব্বই", "নিরানব্বই"
  };

  /** Other spellings of the same word that modern writers use. */
  private static final Map<Integer, List<String>> BN_VARIANTS = new HashMap<>();

  static {
    BN_VARIANTS.put(5, List.of("পাচ"));
    BN_VARIANTS.put(2, List.of("দু"));
    BN_VARIANTS.put(11, List.of("এগার"));
    BN_VARIANTS.put(12, List.of("বার"));
    BN_VARIANTS.put(13, List.of("তের"));
    BN_VARIANTS.put(15, List.of("পনের"));
    BN_VARIANTS.put(16, List.of("ষোল"));
    BN_VARIANTS.put(17, List.of("সতের"));
    BN_VARIANTS.put(18, List.of("আঠার"));
    BN_VARIANTS.put(19, List.of("ঊনিশ", "উনিশ"));
    BN_VARIANTS.put(24, List.of("চবিবশ"));
    BN_VARIANTS.put(29, List.of("উনত্রিশ"));
    BN_VARIANTS.put(39, List.of("উনচল্লিশ"));
    BN_VARIANTS.put(49, List.of("উনপঞ্চাশ"));
    BN_VARIANTS.put(59, List.of("উনষাট"));
    BN_VARIANTS.put(69, List.of("উনসত্তর"));
    BN_VARIANTS.put(79, List.of("উনআশি"));
    BN_VARIANTS.put(89, List.of("উননব্বই"));
  }

  private static final String[] BN_HUNDRED = {"একশত", "একশ", "একশো", "এক শ", "এক শত", "এক শো"};

  static List<String> bnWords(int n) {
    List<String> out = new ArrayList<>();
    if (n < 100) {
      out.add(BN_0_99[n]);
      out.addAll(BN_VARIANTS.getOrDefault(n, List.of()));
      return out;
    }
    int rest = n - 100;
    for (String hundred : BN_HUNDRED) {
      if (rest == 0) {
        out.add(hundred);
      } else {
        for (String r : bnWords(rest)) {
          out.add(hundred + " " + r);
        }
      }
    }
    return out;
  }

  private static final String[] EN_UNITS = {
    "zero",
    "one",
    "two",
    "three",
    "four",
    "five",
    "six",
    "seven",
    "eight",
    "nine",
    "ten",
    "eleven",
    "twelve",
    "thirteen",
    "fourteen",
    "fifteen",
    "sixteen",
    "seventeen",
    "eighteen",
    "nineteen"
  };
  private static final String[] EN_TENS = {
    "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
  };

  static List<String> enWords(int n) {
    List<String> out = new ArrayList<>();
    if (n < 20) {
      out.add(EN_UNITS[n]);
    } else if (n < 100) {
      String tens = EN_TENS[n / 10];
      if (n % 10 == 0) {
        out.add(tens);
      } else {
        out.add(tens + "-" + EN_UNITS[n % 10]);
        out.add(tens + " " + EN_UNITS[n % 10]);
      }
    } else {
      int rest = n - 100;
      if (rest == 0) {
        out.addAll(List.of("one hundred", "a hundred"));
      } else {
        for (String r : enWords(rest)) {
          out.add("one hundred and " + r);
          out.add("one hundred " + r);
          out.add("a hundred and " + r);
        }
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- plain modern Bangla

  /** Old literary verb and pronoun endings that the dataset avoids (plain modern Bangla only). */
  private static final Pattern OLD_BANGLA =
      Pattern.compile(
          "(করিব|করিল|করিয়া|হইব|হইল|হইত|হইয়া|পাইব|পাইল|যাইব|থাকিব|জানাইব|দিবেন|দিবে|"
              + "তাহা(?:র|কে|দের|ও)?|তাঁহা|হইতে|বলিয়া|দিয়া|লইয়া|কর্তৃক|উক্ত)");

  static boolean isPlainModernBangla(String bangla) {
    return !OLD_BANGLA.matcher(Normalizer.normalize(bangla, Normalizer.Form.NFC)).find();
  }

  // ---------------------------------------------------------------- unit leaks, vagueness, style

  private static final Pattern RAW_TOKEN =
      Pattern.compile("\\b(?:[A-Z]{2,}_[A-Z_]+|DAYS|HOURS|WEEKS|MONTHS|YEARS)\\b");

  /**
   * True when the text shows a raw enum token such as {@code 0.5 DAYS} instead of natural wording.
   */
  static boolean unitLeak(String text, java.util.Collection<String> rawUnits) {
    for (String unit : rawUnits) {
      if (Pattern.compile("(?<![A-Za-z_])" + Pattern.quote(unit) + "(?![A-Za-z_])")
          .matcher(text)
          .find()) {
        return true;
      }
    }
    return RAW_TOKEN.matcher(text).find();
  }

  private static final Pattern VAGUE_EN =
      Pattern.compile(
          "(?i)\\b(?:(?:does|do|did|is|are|has|have|was|were)(?:\\s+not|n't)|not(?:\\s+yet)?)\\s+"
              + "(?:been\\s+)?(?:specif|defin|stat(?:e|ed)\\b|set out|clear|fixed|determined|described|laid down|decided)"
              + "|\\bunclear\\b|\\bvague(?:ly)?\\b|\\bambiguous\\b|\\bundefined\\b|\\bleft open\\b");

  private static final List<String> VAGUE_BN =
      List.of(
          "নির্দিষ্ট করা নেই",
          "নির্দিষ্ট করা হয়নি",
          "নির্দিষ্ট করা হয় নি",
          "উল্লেখ করা হয়নি",
          "উল্লেখ করা নেই",
          "উল্লেখ নেই",
          "স্পষ্ট নয়",
          "স্পষ্ট করা নেই",
          "স্পষ্ট করা হয়নি",
          "অস্পষ্ট",
          "অনির্দিষ্ট",
          "সংজ্ঞায়িত নয়",
          "সংজ্ঞা দেওয়া নেই",
          "নির্ধারিত নেই",
          "নির্ধারণ করা নেই",
          "ঠিক করা নেই",
          "বলা নেই");

  /**
   * True when a clause says or hints that it is vague, unspecified or unclear (it must show it, not
   * say it).
   */
  static boolean describesItselfAsVague(String text) {
    String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
    if (VAGUE_EN.matcher(nfc).find()) {
      return true;
    }
    return VAGUE_BN.stream()
        .anyMatch(p -> nfc.contains(Normalizer.normalize(p, Normalizer.Form.NFC)));
  }

  /**
   * True when the text writes {@code value} as the style asks: {@code DIGITS} (digits and no word
   * form), {@code WORDS} (a word form and no digits) or {@code BOTH} (digits and a word form).
   */
  static boolean numberStyleFollowed(String text, double value, String style) {
    String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
    boolean digits = digitsPresent(BanglaNormalizer.toLatinDigits(nfc), value);
    boolean words = wordPresent(nfc, value);
    return switch (style) {
      case "DIGITS" -> digits && !words;
      case "WORDS" -> words && !digits;
      case "BOTH" -> digits && words;
      default -> true;
    };
  }

  // ---------------------------------------------------------------- stray style tokens

  /**
   * The instruction words the generator hands the model (number style, mode) that must never show
   * in a clause: an upper-case token, or a lower-case one in brackets such as {@code (words)}.
   */
  private static final Pattern STRAY_STYLE_TOKEN =
      Pattern.compile(
          "\\b(?:WORDS|DIGITS|BOTH|NEUTRAL|VAGUE|STATE_FACTS(?:_QUALIFIED)?)\\b"
              + "|\\((?i:words|digits|both)\\)");

  /** True when a clause carries a leaked style or mode token such as {@code (WORDS)}. */
  static boolean hasStrayStyleToken(String text) {
    return STRAY_STYLE_TOKEN.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).find();
  }

  // ---------------------------------------------------------------- the numbers of a clause

  private static final Pattern DIGIT_NUMBER =
      Pattern.compile("(?<![0-9.])[0-9]+(?:\\.[0-9]+)?(?![0-9])");

  /**
   * A number word counts only when a unit of time, a multiplier or a percentage follows it, after
   * at most one bracket and a few words ("thirteen paid festival holidays").
   */
  private static final String EN_UNIT_CONTEXT =
      "(?=(?:\\s*\\([^)]{0,40}\\))?[\\s-]+(?:[\\p{L}'\u2019-]+\\s+){0,3}?"
          + "(?:days?|hours?|weeks?|months?|years?|times|holidays?|per\\s?cent|percent|minutes?))";

  private static final String BN_UNIT_CONTEXT =
      "(?=(?:\\s*\\([^)]{0,40}\\))?\\s*"
          + "(?:(?:কর্ম|কার্য|পূর্ণ|টানা|ক্যালেন্ডার|অতিরিক্ত)\\s*)?"
          + "(?:দিন|দিবস|ঘণ্টা|ঘন্টা|সপ্তাহ|মাস|বছর|বৎসর|গুণ|শতাংশ|শতকরা|মিনিট))";

  private record NumberWord(Pattern pattern, double value) {}

  /** Every number word of 0 to 199 and the halves, longest form first so a long one wins. */
  private static final List<NumberWord> NUMBER_WORDS = numberWords();

  private static List<NumberWord> numberWords() {
    List<double[]> values = new ArrayList<>();
    for (int n = 0; n <= 199; n++) {
      values.add(new double[] {n});
    }
    values.addAll(List.of(new double[] {0.5}, new double[] {1.5}, new double[] {2.5}));
    List<NumberWord> out = new ArrayList<>();
    // "one point five", "এক দশমিক পাঁচ"
    for (int n = 0; n <= 9; n++) {
      for (int d = 1; d <= 9; d++) {
        double value = n + d / 10.0;
        for (String form :
            List.of(EN_UNITS[n] + " point " + EN_UNITS[d], BN_0_99[n] + " দশমিক " + BN_0_99[d])) {
          out.add(new NumberWord(unitPattern(form), value));
        }
      }
    }
    for (double[] v : values) {
      for (String form : wordForms(v[0])) {
        out.add(new NumberWord(unitPattern(form), v[0]));
      }
    }
    out.sort((a, b) -> b.pattern().pattern().length() - a.pattern().pattern().length());
    return out;
  }

  private static Pattern unitPattern(String form) {
    String f = Normalizer.normalize(form, Normalizer.Form.NFC).toLowerCase(java.util.Locale.ROOT);
    boolean bangla = f.codePoints().anyMatch(c -> c >= 0x0980 && c <= 0x09FF);
    return Pattern.compile(
        "(?<!" + LETTER + ")" + Pattern.quote(f) + (bangla ? BN_UNIT_CONTEXT : EN_UNIT_CONTEXT));
  }

  /** The numbers a clause states, in digits (either script) or in number words (bn and en). */
  static Set<Double> numbersIn(String text) {
    String t =
        BanglaNormalizer.toLatinDigits(Normalizer.normalize(text, Normalizer.Form.NFC))
            .toLowerCase(java.util.Locale.ROOT)
            .replaceAll("(?<=[0-9]),(?=[0-9]{3})", "");
    Set<Double> out = new java.util.TreeSet<>();
    var digits = DIGIT_NUMBER.matcher(t);
    while (digits.find()) {
      out.add(Double.parseDouble(digits.group()));
    }
    StringBuilder rest = new StringBuilder(t);
    for (NumberWord word : NUMBER_WORDS) {
      var m = word.pattern().matcher(rest.toString());
      List<int[]> spans = new ArrayList<>();
      while (m.find()) {
        spans.add(new int[] {m.start(), m.end()});
        out.add(word.value());
      }
      for (int[] span : spans) {
        for (int i = span[0]; i < span[1]; i++) {
          rest.setCharAt(i, '\u0001');
        }
      }
    }
    return out;
  }

  /**
   * True when the Bangla and the English text state the same numbers. The number 1 is left out of
   * the comparison on both sides: "one", "once" and "a" are too often not a figure (the fact
   * checker already requires the spec's own values, 1 included, in both texts). A reversed meaning,
   * such as "at most" against "at least", is not checked here.
   */
  static boolean numbersConsistent(String bn, String en) {
    Set<Double> a = new java.util.TreeSet<>(numbersIn(bn));
    Set<Double> b = new java.util.TreeSet<>(numbersIn(en));
    a.remove(1.0);
    b.remove(1.0);
    return a.equals(b);
  }

  private static final Pattern ECHO =
      Pattern.compile(
          "([\\p{L}\\p{M}\\p{N}]+(?:\\s+[\\p{L}\\p{M}\\p{N}]+){0,3})\\s*\\(\\s*\\1\\s*\\)");
  private static final Pattern LATIN_BRACKET = Pattern.compile("\\(\\s*[A-Za-z][A-Za-z\\s.'-]*\\)");

  /**
   * True when a number or a short phrase is echoed in brackets ("ten (ten) days", "13 days (13
   * days)"), the Bangla text has a Latin word in brackets ("পঞ্চাশ চার (fifty-four)") or the
   * English text has Bangla letters in it.
   */
  static boolean hasEchoOrScriptMix(String bn, String en) {
    String b = Normalizer.normalize(bn, Normalizer.Form.NFC);
    String e = Normalizer.normalize(en, Normalizer.Form.NFC);
    return ECHO.matcher(b).find()
        || ECHO.matcher(e).find()
        || LATIN_BRACKET.matcher(b).find()
        || e.codePoints().anyMatch(c -> c >= 0x0980 && c <= 0x09FF);
  }

  // ---------------------------------------------------------------- direction of a limit

  private static Pattern directionPattern(String... alternatives) {
    return Pattern.compile(
        Normalizer.normalize("(?:" + String.join("|", alternatives) + ")", Normalizer.Form.NFC),
        Pattern.CASE_INSENSITIVE);
  }

  private static final Pattern MAX_WORDS =
      directionPattern(
          "\\bat\\s+(?:the\\s+)?most\\b",
          "\\bmaximum\\b",
          "\\bup\\s+to\\b(?!\\s+date)",
          "\\b(?:not|no)\\s+more\\s+than\\b",
          "\\b(?:not|cannot|can\\s?not)\\s+exceed(?:ing)?\\b",
          "\\bupper\\s+limit\\b",
          "\\bceiling\\b",
          "সর্বোচ্চ",
          "সর্বাধিক",
          "(?:বেশি|অধিক)\\s+(?:হবে\\s+না|নয়)",
          "অতিক্রম\\s+(?:করবে\\s+না|করতে\\s+পারবে\\s+না|করা\\s+যাবে\\s+না)");

  private static final Pattern MIN_WORDS =
      directionPattern(
          "\\bat\\s+least\\b",
          "\\bminimum\\b(?!\\s+wages?\\b)",
          "\\b(?:not|no)\\s+less\\s+than\\b",
          "\\b(?:not|no)\\s+fewer\\s+than\\b",
          "\\blower\\s+limit\\b",
          "সর্বনিম্ন",
          "কম\\s?পক্ষে",
          "অন্তত",
          "ন্যূনতম(?!\\s+(?:মজুরি|মজুরী|বেতন))",
          "কম\\s+(?:হবে\\s+না|নয়)",
          "কমে\\s+নয়");

  /** The direction words a clause uses: {@code MAX} (at most, up to) and/or {@code MIN}. */
  static Set<String> directionsIn(String text) {
    String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
    Set<String> out = new LinkedHashSet<>();
    if (MAX_WORDS.matcher(nfc).find()) {
      out.add("MAX");
    }
    if (MIN_WORDS.matcher(nfc).find()) {
      out.add("MIN");
    }
    return out;
  }

  /**
   * The direction a clause is held to: the spec's {@code limitKind} where the row's direction is
   * {@code textual} (the quote has a direction word) or the basis is not recorded, and null where
   * it is {@code interpretive} (the direction is our reading), so only the pair-agreement check
   * runs.
   */
  static String specDirection(String limitKind, String directionBasis) {
    return "interpretive".equals(directionBasis) ? null : limitKind;
  }

  /**
   * True when a clause pair's direction wording is wrong: a word that contradicts the direction of
   * the limit in the spec ({@code limitKind} MAX or MIN, null when the clause has none), in the
   * Bangla or the English text, or the two texts pointing opposite ways. A direction word in only
   * one of the two texts is not flagged.
   */
  static boolean directionProblem(String bn, String en, String limitKind) {
    Set<String> b = directionsIn(bn);
    Set<String> e = directionsIn(en);
    if (limitKind != null) {
      String opposite = limitKind.equals("MAX") ? "MIN" : "MAX";
      if (b.contains(opposite) || e.contains(opposite)) {
        return true;
      }
    }
    return (b.contains("MAX") && e.contains("MIN") && !e.contains("MAX"))
        || (b.contains("MIN") && e.contains("MAX") && !e.contains("MIN"));
  }

  /** The first problem of a clause pair found by the pair checks, or null. */
  static String pairProblem(String bn, String en) {
    return pairProblem(bn, en, null);
  }

  /** As above, with the direction of the spec's limit ({@code MAX}, {@code MIN} or null). */
  static String pairProblem(String bn, String en, String limitKind) {
    if (hasStrayStyleToken(bn) || hasStrayStyleToken(en)) {
      return "STRAY_STYLE_TOKEN";
    }
    if (hasEchoOrScriptMix(bn, en)) {
      return "ECHO_OR_SCRIPT_MIX";
    }
    if (!numbersConsistent(bn, en)) {
      return "NUMBER_MISMATCH";
    }
    if (directionProblem(bn, en, limitKind)) {
      return "DIRECTION_MISMATCH";
    }
    return null;
  }

  // ---------------------------------------------------------------- near-duplicates

  static Set<String> shingles(String text) {
    String[] t =
        text.toLowerCase(java.util.Locale.ROOT)
            .replaceAll("[\\p{Punct}।]", " ")
            .trim()
            .split("\\s+");
    Set<String> out = new HashSet<>();
    if (t.length < 5) {
      out.add(String.join(" ", t));
      return out;
    }
    for (int i = 0; i + 5 <= t.length; i++) {
      out.add(String.join(" ", Arrays.copyOfRange(t, i, i + 5)));
    }
    return out;
  }

  static double jaccard(Set<String> a, Set<String> b) {
    if (a.isEmpty() || b.isEmpty()) {
      return 0;
    }
    int common = 0;
    for (String s : a) {
      if (b.contains(s)) {
        common++;
      }
    }
    return (double) common / (a.size() + b.size() - common);
  }

  /** Accepted clauses by group (clause type and language); rejects a near-duplicate of one. */
  static final class NearDuplicatePool {
    private final double threshold;
    private final Map<String, List<Set<String>>> groups = new HashMap<>();
    private double maxSeen;

    NearDuplicatePool(double threshold) {
      this.threshold = threshold;
    }

    /** Highest overlap with an accepted clause of the group; the clause is not added. */
    double worst(String group, String text) {
      Set<String> s = shingles(text);
      double worst = 0;
      for (Set<String> other : groups.getOrDefault(group, List.of())) {
        worst = Math.max(worst, jaccard(s, other));
      }
      return worst;
    }

    /** Adds the clause unless it is a near-duplicate; returns whether it was added. */
    boolean accept(String group, String text) {
      double worst = worst(group, text);
      maxSeen = Math.max(maxSeen, worst);
      if (worst >= threshold) {
        return false;
      }
      groups.computeIfAbsent(group, k -> new ArrayList<>()).add(shingles(text));
      return true;
    }

    double maxSeen() {
      return maxSeen;
    }
  }
}
