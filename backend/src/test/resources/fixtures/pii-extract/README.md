# Recorded answers of the local PII model

`qwen2.5-7b-instruct/{contract}.json`: the entities qwen2.5:7b-instruct (digest 845dbda0ea48,
Ollama 0.40.16, prompt `pii-extract` v1, temperature 0) returned for the five synthetic contracts
of `eval/contracts/synthetic`, recorded on 2026-12-11 by `./gradlew benchPii` (scripts/bench-pii-model.sh).
The answers of all chunks of a contract are merged (union, order of first appearance). The
contracts and every value in them are invented (R-02, R-12). Used by `ModelAnswerReplayTest`; no
model is called in the test.
