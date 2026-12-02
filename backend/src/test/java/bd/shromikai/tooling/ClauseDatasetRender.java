package bd.shromikai.tooling;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders a contract file of the synthetic clause dataset (ADR-0029). A finally rejected clause is
 * left out of the contract and out of its numbering; it stays only in {@code clauses.jsonl}, marked
 * rejected. Development tooling, not product code.
 */
final class ClauseDatasetRender {

  private ClauseDatasetRender() {}

  /** One clause as it ends the run. */
  record Entry(String text, boolean accepted) {}

  static String contract(String language, List<Entry> entries) {
    boolean bn = language.equals("bn");
    StringBuilder out =
        new StringBuilder(
            bn
                ? "# চাকরির চুক্তি (কাল্পনিক নমুনা: গবেষণার জন্য তৈরি, বাস্তব নয়)\n\n"
                : "# Employment contract (invented sample for research; not real)\n\n");
    int label = 0;
    for (Entry entry : entries) {
      if (!entry.accepted()) {
        continue;
      }
      label++;
      out.append(bn ? "## ধারা " + banglaDigits(label) : "## Clause " + label)
          .append("\n\n")
          .append(entry.text())
          .append("\n\n");
    }
    return out.toString();
  }

  /** The printed number of each clause, or null for a rejected one. */
  static List<Integer> labels(List<Entry> entries) {
    List<Integer> out = new ArrayList<>();
    int label = 0;
    for (Entry entry : entries) {
      out.add(entry.accepted() ? ++label : null);
    }
    return out;
  }

  static String banglaDigits(int n) {
    StringBuilder out = new StringBuilder();
    for (char c : String.valueOf(n).toCharArray()) {
      out.append((char) ('০' + (c - '0')));
    }
    return out.toString();
  }
}
