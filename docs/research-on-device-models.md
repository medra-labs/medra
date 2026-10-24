# On-device models: what to offer and how to run them

Research for the decision "Small on-device models are a resource, like skills and MCP servers" in `DECISIONS.md`
(2026-10-24). Sizes are download sizes. Speeds are what a mid-range phone (Snapdragon 7-series, 6 to 8 GB RAM) should
reach; where a figure comes from a vendor benchmark on a flagship, it says so. Nothing here was measured on a phone yet.

## What the repo already has

- QR scanning with ML Kit's Google code scanner (`ui/connection/PairScreen.kt`, `play-services-code-scanner`). It
  draws its own camera screen, so Medra holds no camera permission.
- Dictation through the system speech dialog (`ui/fields/Dictation.kt`, `RecognizerIntent`). It hides the microphone
  when the phone has no recognizer.
- No LiteRT, ONNX Runtime, TTS or other ML Kit code. The Android skills `litert-runtime`, `ml-kit-genai-prompt-api`
  and `camerax` are installed in `~/.claude/skills` for when this is built.
- The bridge (`services/skills/app-maker/references/bridge.md`) has no model calls yet.

## Capability by capability

**OCR.** ML Kit Text Recognition v2 is the first choice: free, Latin plus Chinese, Devanagari, Japanese and Korean
scripts, and the unbundled model comes through Google Play services, so Medra ships only a few hundred KB (the bundled
Latin model is about 4 MB per ABI). It returns blocks, lines and boxes, in real time on mid-range phones. Spanish is
covered by the Latin model. The alternative is PP-OCR (Apache-2.0, 6 to 139 MB, what runonweb.ai uses) through ONNX
Runtime, only worth it for handwriting or scripts ML Kit misses.

**Speech to text, Spanish.** Three tiers. (1) Android's `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`: no download
of ours, streaming, good Spanish, but the recognizer is whatever the phone has. (2) ML Kit GenAI Speech Recognition:
on-device, streaming as a Kotlin flow, es-ES in beta in Basic mode (most devices on API 31+) and high accuracy in
Advanced mode (Pixel 10 and 11 only). It is alpha, so its API can still change. (3) Our own model: Whisper
(MIT) through whisper.cpp or sherpa-onnx. `base` q5 is about 60 MB and runs at roughly 0.3x real time on a Pixel 6a
(English benchmark); `small` q5 (about 190 MB) is the first size with good Spanish and will be close to real time on a
mid-range phone, so it suits notes and files, not live captions.

**Text to speech, Spanish voices.** Android's `TextToSpeech` with Google's engine: free, offline Spanish voices
(es-ES, es-US) the person may already have, nothing to ship. If Medra wants its own voice: Piper voices
(`es_ES-davefx`, `es_ES-sharvard`, about 60 MB each, faster than real time on CPU) or Kokoro 82M (Apache-2.0, about
90 MB int8, two Spanish voices, slower) through sherpa-onnx. Check each Piper voice's MODEL_CARD: the repo says MIT,
but each voice inherits its dataset's terms.

**Translation.** ML Kit Translation: free, 50+ languages, about 30 MB per language pack downloaded on demand and shared.
Every pair goes through English, so es to gl, for example, loses some quality. Google asks for attribution (see its
guidelines). Firefox Translations models (Bergamot, MPL-2.0, 20 to 55 MB per pair) are the alternative and translate
direct pairs; they run in WASM, which fits the WebView better than native.

**Image labelling and object detection.** ML Kit Image Labeling (400+ labels, base model about 6 MB or through Play
services) and Object Detection (coarse classes plus tracking), both free and around 20 to 50 ms. For custom classes,
MediaPipe Tasks with EfficientDet-Lite0 (about 4 MB, Apache-2.0) or RF-DETR Nano (about 29 MB, Apache-2.0) through
ONNX Runtime. "What is in this photo" in words is ML Kit GenAI Image Description, only on Nano devices.

**Background removal and segmentation.** ML Kit Subject Segmentation: free, model through Play services (about 200 KB
in the app), a mask per subject, about 200 ms on a Pixel 7 Pro, static images, beta. ML Kit Selfie Segmentation (about
4.5 MB) for people in live video. BEN2 (MIT, about 219 MB) is much heavier and only worth it for hair-level edges.

**Text embeddings, multilingual.** No ML Kit option. EmbeddingGemma 308M (100+ languages, under 200 MB RAM quantized,
about 180 MB file, Matryoshka output from 768 down to 128 dimensions) through LiteRT is the best quality under 500M
parameters on MTEB. Licence: Gemma Terms of Use (commercial use allowed, with a prohibited-use policy). Smaller and
Apache/MIT: multilingual-e5-small (about 120 MB int8, MIT) or paraphrase-multilingual-MiniLM-L12-v2 (about 120 MB,
Apache-2.0) through ONNX Runtime. Expect 10 to 40 ms per short sentence. runonweb.ai's all-MiniLM-L6-v2 is English only.

**Language identification.** ML Kit Language ID: free, about 1 MB, 100+ languages, under 10 ms. Nothing else needed.

**Barcode and QR.** ML Kit Barcode Scanning, or the Google code scanner Medra already uses. Free, Play services model.

**Small LLM to summarise and rewrite.** Gemini Nano through ML Kit GenAI: Summarization, Proofreading and Rewriting
(beta) and the Prompt API (beta). Free, nothing to download from our side, but only on recent high-end phones (Pixel
9 to 11, Galaxy S25 and later, some Xiaomi, OPPO, vivo, OnePlus); a mid-range phone does not have it. Elsewhere, ship
our own through LiteRT-LM: Gemma 4 E2B (Apache-2.0 since April 2026, about 2.6 GB, needs about 6 GB RAM) or Gemma 3n
E2B (Gemma terms; 16 tokens/s decode on CPU on a Galaxy S24 Ultra, so expect 6 to 10 on a mid-range phone). Qwen3
0.6B or 1.7B (Apache-2.0, about 0.4 and 1.1 GB at 4 bits) are the light option, weaker in Spanish. Medra already has a
server with real models, so on-device LLMs only earn their place offline or for private text.

## Native or inside the WebView

Generated apps run in a sandboxed WebView with no outside scripts, so a browser model would need Transformers.js or
ONNX Runtime Web shipped by the host as a local asset. Native wins on almost everything: NNAPI, GPU and NPU delegates,
ML Kit and Play services models that are already on the phone and shared with other apps, memory outside the WebView
renderer's limits, and one copy per phone instead of per app. WebGPU in Android WebView depends on the GPU and Android
version, and the WASM fallback is several times slower.

The WebView is better in two cases: the web demo, which runs the same parts in a desktop browser and has no Android
host, and models that only exist for WASM (Bergamot translation). The bridge should hide the difference: the phone
answers natively, the web demo answers with Transformers.js.

## First set to offer

Ordered by value for a normal person, then by cost. The first four need no model of ours.

1. **OCR** (ML Kit Text Recognition v2). Read a receipt, a label, a page. Free, tiny.
2. **Speech to text** (system `SpeechRecognizer`, ML Kit GenAI Speech Recognition when it leaves alpha). Medra
   already dictates; this opens it to apps.
3. **Text to speech** (Android `TextToSpeech`). Nothing to download in most phones.
4. **Translation** (ML Kit, about 30 MB per language, on demand).
5. **Background removal** (ML Kit Subject Segmentation). Free, Play services model.
6. **Embeddings** (EmbeddingGemma, about 180 MB). The first model we would ship ourselves; it is what lets apps search
   by meaning offline.

Language ID and barcode come along for free and can sit behind OCR and translation. The on-device LLM waits: Nano is
not on mid-range phones and our own model costs 1 to 3 GB.

## Licences that could block commercial use

- Gemma 3n and EmbeddingGemma: Gemma Terms of Use, commercial use allowed with a prohibited-use policy that passes on
  to users. Gemma 4 is Apache-2.0.
- Piper and Kokoro through sherpa-onnx use espeak-ng for phonemes, which is GPL-3.0. Linking it into a closed app is a
  problem; check how sherpa-onnx packages it before shipping.
- Piper voices: per-voice dataset terms, some non-commercial.
- Supertonic TTS (OpenRAIL-M) and LFM2.5-VL (LFM Open License) have use restrictions. Moonshine's non-English models
  were released under a community licence with commercial limits (to be confirmed).
- ML Kit and ML Kit GenAI: free, under Google's ML Kit and Gemini Nano terms; translation asks for attribution.

## Bridge sketch

- `medra.ocr(image) -> { text, blocks: [{ text, box, lines }] }`
- `medra.listen({ lang, live }) -> text` (streams partial text through `medra.on("heard")` when `live`)
- `medra.speak(text, { lang, voice, rate }) -> done`
- `medra.translate(text, { to, from? }) -> text`
- `medra.labels(image) -> [{ label, score }]`; `medra.objects(image) -> [{ label, score, box }]`
- `medra.cutout(image) -> image with transparent background`
- `medra.embed(texts) -> number[][]`; `medra.similar(query, texts) -> [{ index, score }]`
- `medra.language(text) -> { lang, score }`
- `medra.scan({ formats }) -> { format, value }`
- `medra.summarize(text, { style }) -> text`; `medra.rewrite(text, { tone }) -> text`

Each call fails, like a tool without a grant, when the capability is off for the app, so a part must look right
without it.

## Sources

- runonweb.ai: https://github.com/midudev/runonweb.ai
- ML Kit GenAI overview and devices: https://developers.google.com/ml-kit/genai
- ML Kit GenAI Speech Recognition: https://developers.google.com/ml-kit/genai/speech-recognition/android
- ML Kit Text Recognition v2: https://developers.google.com/ml-kit/vision/text-recognition/v2
- ML Kit Translation: https://developers.google.com/ml-kit/language/translation
- ML Kit Subject Segmentation: https://developers.google.com/ml-kit/vision/subject-segmentation/android
- EmbeddingGemma: https://developers.googleblog.com/introducing-embeddinggemma/ and https://ai.google.dev/gemma/docs/embeddinggemma
- Gemma 3n E2B LiteRT-LM benchmarks: https://huggingface.co/google/gemma-3n-E2B-it-litert-lm
- LiteRT-LM overview: https://ai.google.dev/edge/litert-lm/overview
- Gemma 4 under Apache-2.0: https://thenextweb.com/news/google-gemma-4-open-models-apache-2-launch
- whisper.cpp on Android (Pixel 6a figures): https://dev.to/software_mvp-factory/wiring-whispercpp-to-androids-audiorecord-api-hjo
- sherpa-onnx: https://github.com/k2-fsa/sherpa-onnx
- Piper Spanish voices: https://huggingface.co/rhasspy/piper-voices/tree/main/es/es_ES
