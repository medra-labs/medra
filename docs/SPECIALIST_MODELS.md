# Specialist models per role

Status: documented, not built (2026-10-23). Medra already runs each role on a model of its own; this note says how a
model made for one task, or a small model with a LoRA adapter, would take a role, what that costs, and what has to be
ready first. Nothing here changes what Medra does today.

## The idea

Use a model made for the job where one exists, and a general model where it doesn't. It is a principle from the start of
the project (Jose's notes: "specific models per function, for example OUI-1 for interfaces"; "LoRA per specialist: try a
general model with good tools first"). Medra did the second part first: the roles are split, each with its own model in
Ajustes → Modelos (`roles.py`, `model_for`), with a fallback when one fails. What is missing is the specialist models.

## References

- **OUI-1 (Thesys, September 2026).** A fine-tune of DiffusionGemma 26B-A4B (26B parameters, about 4B active per step)
  that writes openui-lang from a given component library, the language Medra's screens are written in. Thesys reports
  71.7% on its own Generative UI Benchmark against 13.0% for the base checkpoint, a benchmark that checks screens are
  valid rather than useful. A plain fine-tune on about 700 hand-written examples went wrong; they fixed it by using the
  openui-lang parser as the verifier. Weights are under the Gemma terms. It needs about 52 GiB in bf16 and about 26 GiB
  with FP8 weights under vLLM, so it runs on a large GPU or a hosted provider, not on a laptop GPU.
- **lora-kernel (Matías Molinas, Ismael Faro).** A small base model (Gemma 4 E4B) with adapters per task. Knowledge lives
  in Markdown notes the model navigates, tools run outside the model under signed permissions, and serving only the tools
  a task needs raised accuracy sharply. Medra's memory as Markdown notes comes from it. The small model would fit a
  laptop GPU and, later, a phone.

- **OmniSVG (Fudan University and StepFun, 2025).** Open-weights models built on Qwen2.5-VL that write SVG from text or
  an image, from simple icons to detailed drawings; checkpoints of 3B, 4B (about 7.6 GB) and 8B on Hugging Face, with the
  MMSVG-2M dataset (arXiv 2504.06263). Weights under Apache 2.0. For Medra: an **Iconos** role
  that draws an app's own icon, as a second path beside Lucide (Jose, 2026-10-23: both paths, the person or the maker picks), off by default, its drawing checked
  to be one simple shape in Lucide's line style before it is used.

## What would change

### 1. "What to answer" apart from "how to draw it"

Today one model call decides the answer and writes its screen. The split adds a **Pantallas** role:

- The answering agent hands over the content: the facts, what to stress, what can be tapped and what it opens or asks.
  That handover is a small typed contract, so the screen model never needs the conversation or the tools.
- The Pantallas role turns it into openui-lang with Medra's pieces, checked by the same reader as today.
- By default Pantallas is the same model inside the same call, so nothing changes in time or cost. The second call
  only happens when the person picks another model for Pantallas, and only for answers that need a screen.

**Latency.** With two calls the screen starts later. Rough expectation, to be measured: the first sentence arrives as
soon as today or sooner (the answering model writes less), and the screen one to two seconds later. A small screen model
writes faster than a large general one, and the second call can start while the first is still streaming. Whether it
pays off is decided with numbers, per role.

### 2. A card per model

Each configured model gets a card: tools, vision, context length, whether it writes openui-lang natively, cost, local or
hosted, typical speed. A role offers only the models that can do its job, and the fallback picks among those.

### 3. Adapters

A role's model can name a LoRA adapter on top of its base model, served by a provider that supports adapters (vLLM,
Together, Fireworks). Medra already talks to OpenAI-compatible providers; the adapter is one more field on the role.

### 4. One eval per role

The visual eval (`services/evals/visual.py`) already measures screens. Small evals for titles, the day card and the
planner would let any new model be compared with the current one on quality, speed and cost before it takes a role.

### 5. Examples worth training on

Screens that pass the reader and that the person did not correct could be kept as training examples, only with the
person's permission and never with personal data. This is what Thesys had to build for OUI-1. It is the last step, for
when training is decided.

## Where things would run

| Kind | Where |
|---|---|
| Large general models (chat, the app builder) | hosted, as today |
| A screen model like OUI-1 | hosted, or a large GPU |
| Small models with adapters (titles, day card, simple screens) | a hosted provider with adapters; a laptop GPU (Jose's RTX 4060, 8 GB) for training and trying them, not for serving all day |
| Very small models | on the phone, later |

## Order, when this is picked up

1. Model cards and per-role evals (useful on their own).
2. The Pantallas role and its contract, off by default.
3. Try a hosted screen model against the current one with the visual eval.
4. An Iconos role with an SVG model like OmniSVG, off by default, measured against Lucide icons.
5. Adapters for small roles, starting with titles, where the whole pipeline is cheapest to build.
6. Keeping training examples, if and when training is decided.
