package bd.shromikai.tooling;

import bd.shromikai.analysis.live.LiveBase;
import bd.shromikai.law.LawReadService;
import bd.shromikai.law.Section;
import bd.shromikai.retrieval.Retrieval;
import bd.shromikai.retrieval.RetrievalOrigin;
import bd.shromikai.retrieval.RetrievalResult;
import bd.shromikai.retrieval.RetrievalService;
import bd.shromikai.retrieval.SearchOptions;
import bd.shromikai.shared.ai.EgressContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Builds and freezes the dev and held-out sets of ADR-0033. LOCAL ONLY: the cloud keys are blank,
 * the query is not rewritten (a rewrite is a cloud call), and retrieval uses the local Ollama
 * embedding model and the local database. Nothing is sent anywhere and nothing is spent. It runs
 * only when the scratchpad file named below exists, and it refuses to touch a frozen directory.
 */
@Tag("it")
@SpringBootTest
@ActiveProfiles("dev")
class HeldoutSetsFreezeIT {

  static final Path CONF = Path.of("/private/tmp/claude-501/s/167056603693/scratchpad/freeze.conf");

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    LiveBase.live(registry);
    registry.add("shromikai.providers.anthropic.api-key", () -> "");
    registry.add("shromikai.providers.gemini.api-key", () -> "");
  }

  @Autowired RetrievalService retrieval;
  @Autowired LawReadService law;

  @Test
  void build() throws Exception {
    if (!Files.exists(CONF)) {
      return;
    }
    Properties conf = new Properties();
    try (var in = Files.newInputStream(CONF)) {
      conf.load(in);
    }
    Path dataset = Path.of(conf.getProperty("dataset"));
    Path out = Path.of(conf.getProperty("out"));
    int perClass = Integer.parseInt(conf.getProperty("perClass", "15"));
    if (Files.exists(out.resolve("MANIFEST.sha256"))) {
      throw new IllegalStateException("Already frozen: " + out + " (create a new version)");
    }
    Files.createDirectories(out);
    Files.copy(
        Path.of(conf.getProperty("handBuilt")),
        out.resolve("hand-built.yaml"),
        java.nio.file.StandardCopyOption.REPLACE_EXISTING);

    List<HeldoutSets.Item> dev = HeldoutSets.select(dataset, "dev", perClass, HeldoutSets.SEED);
    List<HeldoutSets.Item> test =
        new ArrayList<>(HeldoutSets.select(dataset, "test", perClass, HeldoutSets.SEED));
    test.addAll(HeldoutSets.handBuilt(out.resolve("hand-built.yaml"), dataset, "test"));

    Map<String, Object> sections = new LinkedHashMap<>();
    List<HeldoutSets.Item> resolvedDev = resolve(dev, sections);
    List<HeldoutSets.Item> resolvedTest = resolve(test, sections);

    Files.writeString(out.resolve("dev.jsonl"), HeldoutSets.toJsonl(resolvedDev));
    Files.writeString(out.resolve("test.jsonl"), HeldoutSets.toJsonl(resolvedTest));
    ObjectMapper json =
        new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    Files.writeString(out.resolve("sections.json"), json.writeValueAsString(sections) + "\n");
    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put("version", HeldoutSets.VERSION);
    meta.put("seed", HeldoutSets.SEED);
    meta.put("perClassPerSet", perClass);
    meta.put("devItems", resolvedDev.size());
    meta.put("testItems", resolvedTest.size());
    meta.put("handBuiltItems", resolvedTest.stream().filter(HeldoutSets.Item::handBuilt).count());
    meta.put("corpusRelease", law.corpusRelease());
    meta.put("dataset", "eval/datasets/synthetic-clauses-v1");
    meta.put(
        "abstainSectionRule", "top-1 SEARCH hit, vector+text, no rewrite, no graph, no topic map");
    meta.put("runRule", "dev for iteration; test once per prompt version (evaluation.md)");
    Files.writeString(out.resolve("freeze.json"), json.writeValueAsString(meta) + "\n");
    HeldoutSets.freeze(out);
    HeldoutSets.verifyFrozen(out);
  }

  private List<HeldoutSets.Item> resolve(
      List<HeldoutSets.Item> items, Map<String, Object> sections) {
    List<HeldoutSets.Item> out = new ArrayList<>();
    for (HeldoutSets.Item item : items) {
      HeldoutSets.Item resolved = item;
      if (item.sectionKey() == null) {
        Retrieval r =
            retrieval.search(
                item.clauseText(),
                SearchOptions.forClause(null, SearchOptions.BD).withRewrite(false).withGraph(false),
                EgressContext.NONE);
        RetrievalResult top =
            r.results().stream()
                .filter(x -> x.origin() == RetrievalOrigin.SEARCH)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No search hit for " + item.id()));
        Section s = law.lookup(top.sectionKey()).orElseThrow().section();
        String quote = quote(s.authoritativeText());
        resolved = item.withSection(s.sectionKey(), quote, "The cited section provides: " + quote);
      }
      Section s = law.lookup(resolved.sectionKey()).orElseThrow().section();
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("actCode", s.actCode());
      entry.put("sectionNo", s.sectionNo());
      entry.put("versionLabel", s.versionLabel());
      entry.put("headingEn", s.headingEn());
      entry.put("headingBn", s.headingBn());
      entry.put("sourceUrl", s.sourceUrl());
      entry.put("contentHash", s.contentHash());
      entry.put("authoritativeLang", s.authoritativeLang());
      entry.put("authoritativeText", s.authoritativeText());
      entry.put("translation", s.translation() == null ? null : s.translation().text());
      sections.put(s.sectionKey(), entry);
      if (!s.authoritativeText().contains(resolved.quote())) {
        throw new IllegalStateException("Quote is not verbatim for " + resolved.id());
      }
      out.add(resolved);
    }
    return out;
  }

  /** Up to the first sentence end within 300 characters, else the first 250 at a word break. */
  static String quote(String text) {
    String t = text.strip();
    int end = t.indexOf('।');
    if (end < 0 || end > 300) {
      int dot = t.indexOf(". ");
      end = dot >= 0 && dot <= 300 ? dot : -1;
    }
    if (end >= 0) {
      return t.substring(0, end + 1).strip();
    }
    int cut = Math.min(250, t.length());
    int space = t.lastIndexOf(' ', cut);
    return t.substring(0, space > 80 ? space : cut).strip();
  }
}
