# Local AI Cascade and Benchmark Gates

Design invariants and acceptance bars for Stage 1 local decision filtering and Stage 2 on-device LLM inference inside `:ai-runtime`. For module boundaries and OS ports, see [01_architecture.md](./01_architecture.md).

## Two-stage cascade

Route every unmatched message through:

1. **Stage 0 — Deterministic pre-rules** (`:core-domain`, zero model load): exact sender, conversation, and keyword precedence matching `@pushin-mail/core`.
2. **Stage 1 — Low-RAM local decision filter:** Resolves clear noise and clear urgency locally; uncertain scores, configured escalation categories, or classifier errors escalate to Stage 2.
3. **Stage 2 — LLM:** Defaults in v1 to BYO Cloud API (OpenAI, Anthropic, Gemini, Cloudflare Workers AI) or self-hosted LAN Ollama/OpenAI-compatible endpoint. Downloadable on-device LLMs plug into the same `Stage2LlmProvider` port as opt-in artifacts, alongside an optional `gms` flavor adapter for Android AICore / Gemini Nano on supported flagships.

**Raw-text trap.** Feed Stage 1 classifiers extracted message text (plus mention/reply signals) only — never a compiled LLM prompt, which skews scores with instruction words.

## Multilingual coverage

Inbound mail can be in any language, whatever the UI language. A classifier trained on English still returns a confident-looking score for text it does not understand, so the score alone cannot reveal the problem.

- **Check coverage before the score.** Stage 1 reports separately whether it supports the message's language and script. Unsupported or mixed-language text escalates to Stage 2 as uncertain, whatever the score. Counting unknown tokens is not enough, because subword tokenizers break unfamiliar text into known pieces.
- **Escalation may have nowhere to go.** Accounts limited to on-device triage, zero-API-key setups, and Stage 2 outages may have no LLM. In that case, show the message on `quiet_alert` with the `"Local fallback"` tag instead of suppressing it. A wrong language guess should cost one quiet alert, not a missed message.
- **Fixed output tokens.** Stage 2 always uses the same JSON keys (`is_urgent`, `account_type`, `reason`, `summary`, `category_id`, `priority`, `confidence`) and enum values. Only the text inside `reason` and `summary` follows `responseLanguage` ([01_architecture.md#localization](./01_architecture.md#localization)).

## Stage 1 memory-footprint invariants

Because a Stage 1 classifier has no KV-cache and no autoregressive output loop, single-pass inference runs in milliseconds; spend modest latency headroom to protect background RAM so Android keeps the service alive:

- **Zero idle RAM:** Lazy-load on incoming message or batch and release the interpreter immediately afterward (or after a 15–30 s idle TTL to amortize chat bursts).
- **Read-only `mmap`:** Map `.tflite` weights via `FileChannel.MapMode.READ_ONLY` (LiteRT) or file-path `mmap` (ONNX Runtime) so weights reside in OS-reclaimable page cache instead of private heap.
- **Bounded activations and arenas:** Cap input sequence length at `128–256` tokens (attention scales quadratically), run CPU-only with `numThreads = 1..2` (avoid GPU/NPU shader arenas adding ~30–80 MB), and disable memory-arena over-allocation.
- **Quantized compact models:** Prefer static distilled embeddings (`Model2Vec`, matching dynamic `PromptProfile` category descriptions via cosine similarity) or INT8 distilled encoders (`TinyBERT` / `MiniLM`). Token embedding tables dominate small encoder size, so weight-only INT8/INT4 lookup quantization saves most of the footprint.
- **Multilingual vocabulary trap:** A 250,000-token multilingual vocabulary at 384 dimensions needs about 96 MB at INT8 for embeddings alone, over three times the Track 1 size limit. Multilingual candidates therefore need a smaller vocabulary or fewer dimensions, and the benchmark must measure the trimmed model that would ship, not the original.

## Benchmark spike acceptance gates

Run both spikes offline on **synthetic** multilingual email/chat triage sets before promoting a model runtime past the heuristic baseline. Cover Latin and non-Latin scripts, a language written without spaces, a right-to-left language, and mixed-language messages. Report results per language, because a good average can hide a language that fails.

If no Track 1 candidate passes in every language within the memory limits, ship the best one with a list of the languages it passed and escalate the rest. Do not raise the RAM limits to gain languages.

| Track | Candidates | Pass bar (all required) |
|-------|------------|-------------------------|
| **Track 1 — Stage 1 Local Filter** (v1 target) | Multilingual `Model2Vec` static embeddings vs. INT8 multilingual distilled encoders (`MiniLM` class) on LiteRT (`mmap`, 1–2 CPU threads) | `<= 30 MB` model size; `<= 40 MB` peak RSS (`0 MB` idle); `<= 150 ms` per message/batch; high precision on clear noise/urgency in every supported language, with uncertain items and unsupported languages escalated to Stage 2 |
| **Track 2 — Stage 2 Downloadable LLM** (opt-in plugin) | `llama.cpp` (GGUF: Gemma 3 1B / Qwen 2.5–3 1.5B–3B `Q4_K_M`) vs. `LiteRT-LM` (Gemma 3 / 3n `.litertlm`) | `>= 95%` valid triage JSON schema compliance in every tested language, including when `responseLanguage` differs from the message; `<= 1.8 GB` on-demand download (never bundled in APK); auto-gated to `>= 6 GB` RAM devices; thermal and battery-saver auto-pause; `<= 8 s` per batch on mid-range hardware |

Stage 2 local LLM artifacts are fetched on explicit user opt-in only over HTTPS with pinned SHA-256 verification before loading, keeping base APKs lightweight and F-Droid-friendly.
