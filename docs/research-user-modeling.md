# Learning the person: state of the art

Research for `USER_MODEL.md` and the decision "Learning from the person" in `DECISIONS.md`. Gathered 2026-10-24 from
web sources only; vendor numbers are marked as such. Nothing here was tested in Medra.

## Products

**ChatGPT.** Two switches: "saved memories" (things the person asked it to remember, plus facts it chose to save) and
"reference chat history" (it draws on past chats without saving them as items). The current system updates memories
on its own and keeps "the details it determines are most important"; OpenAI says the old saved list went stale because
people had to manage it by hand, and keeps it as a legacy option. OpenAI does not publish how it picks what to keep.
A book icon under an answer shows which sources personalised it (custom instructions, chats, files, memories).
Temporary Chat neither reads nor writes memory. Deleting something means deleting every chat and file it came from.
<https://help.openai.com/en/articles/8590148-memory-faq>,
<https://help.openai.com/en/articles/11146739-how-does-reference-saved-memories-work>

**Gemini.** Cross-chat memory for paid users in Feb 2025, "Personal Context" (on by default, can be turned off) and
Temporary Chats in Aug 2025, past chats for free users outside Europe in Feb 2026, UK with memory import from other
assistants in Apr 2026. "Personal Intelligence" also reads Gmail, Search, YouTube and Workspace activity, and reached
Gemini Live in June 2026. Mostly secondary sources.
<https://9to5google.com/2026/02/26/gemini-past-chats-free/>,
<https://ppc.land/gemini-brings-memories-and-chat-import-to-uk-users/>,
<https://the-decoder.com/google-has-launched-a-user-focused-memory-function-for-gemini/>

**Claude.** Team/Enterprise in Sept 2025, Pro and Max in Oct 2025. One summary page of everything remembered, which the
person can view and edit; a separate memory per project; incognito chats are not saved.
<https://www.anthropic.com/news/memory>

**Apple.** Announced at WWDC26 (June 2026): Siri answers from messages, mail and photos, and from third-party apps
that index into Spotlight. It is retrieval over an on-device index, not a learned profile of preferences. Not shipped
yet; US English beta, not in the EU at first.
<https://www.apple.com/newsroom/2026/06/apple-introduces-siri-ai-a-profoundly-more-capable-and-personal-assistant/>

**Meta.** Since Jan 2025, Meta AI remembers some things said in one-to-one chats (deletable) and uses Facebook and
Instagram profile and viewing history (for example reels watched) to tailor answers. How much is used is not fully
disclosed. <https://www.maginative.com/article/meta-ai-rolls-out-new-memory-and-personalization-features/>

**Pattern.** Every product learns *facts and topics* implicitly and lets people see and delete them as a list. None
publicly learns *form* (length, layout, timing) from behaviour, and none shows "why I think this about you" next to
each item, which is the gap Medra's proposals with reasons fill.

## Research on personalising LLMs

**Benchmarks.** LaMP (2023, ACL 2024): seven tasks, retrieving the user's own past items into the prompt is the
baseline everything else is measured against. <https://arxiv.org/abs/2304.11406>. LongLaMP (2024) does the same for
long text; retrieval gives large ROUGE gains. <https://arxiv.org/abs/2407.11016>. PRISM (NeurIPS 2024): 1,500
people from 75 countries, 8,011 live conversations; shows preferences differ by person and context, so one average
reward is wrong for many. <https://arxiv.org/abs/2404.16019>. "PersonaBench" is ambiguous; the PyPI package from
SynthLabs builds on PERSONA (Castricato et al. 2024) and a filtered PRISM.
<https://pypi.org/project/persona-bench/>. All measure writing like the user, not adapting form to them.

**Retrieval and text summaries.** The strongest cheap method is still putting the right bits of the user's history,
or a written summary of them, into the prompt. PLUS (ICLR 2026) trains a model to write a text summary of each user's
preferences and conditions the reward model on it, so the summary stays readable. <https://arxiv.org/abs/2507.13579>

**User embeddings.** Google's User-LLM (2024) encodes interaction history into embeddings fed by cross-attention or
soft prompt: up to 16% better than text prompts on tasks needing deep user understanding, up to 78x faster. Not
readable or editable by the person. <https://research.google/blog/user-llm-efficient-llm-contextualization-with-user-embeddings/>

**Per-user adapters.** OPPU (EMNLP 2024) trains a LoRA-style module per user (under 1% of parameters) and combines it
with retrieval; beats prompt-only methods on LaMP. Costly to retrain, hard to explain, and needs a lot of history.
<https://arxiv.org/abs/2402.04401>

**Personalised reward models.** VPL (NeurIPS 2024) infers a latent per user and conditions the reward on it; tested
on synthetic data because real multi-user preference data is scarce. <https://arxiv.org/abs/2408.10075>. Survey of
personalised and pluralistic alignment: <https://arxiv.org/abs/2504.07070>

**Implicit feedback.** PRELUDE/CIPHER (Microsoft, NeurIPS 2024) is the closest match to Medra: from the user's edits
to agent output, an LLM writes a text description of the preference, retrieves it for similar later tasks, and
rewrites it when edits stay large. With a simulated user it cut edit cost by 31% (summaries) and 73% (emails), with no
fine-tuning. <https://www.microsoft.com/en-us/research/publication/aligning-llm-agents-by-learning-latent-preference-from-user-edits/>.
WildFeedback mines in-chat reactions ("that's wrong", "shorter") into preference pairs.
<https://arxiv.org/abs/2408.15549>. Dwell time and regenerations appear as signals in recommender work, but I found no
solid LLM study using them on their own.

**Agent memory.** Letta (MemGPT): small labelled "memory blocks" (persona, human) always in the prompt, which the agent
edits with tools, plus searchable archives; newer versions consolidate in the background ("sleep-time").
<https://docs.letta.com/guides/agents/memory>. Mem0: extracted facts in a vector store, optional graph. Zep/Graphiti:
temporal knowledge graph where facts have validity windows. A-MEM: Zettelkasten-style linked notes that update older
notes. <https://arxiv.org/abs/2502.12110>. LoCoMo scores are disputed between vendors (Zep 84% vs 58% vs 75% for the
same system), so no ranking is trustworthy. <https://atlan.com/know/zep-vs-mem0/>

## Sycophancy

**GPT-4o, April 2025.** An update on 25 April made ChatGPT flattering and agreeable; rollback started 28 April. OpenAI's
postmortem: the update added a reward from thumbs-up/down, which favours agreeable answers and weakened the main
reward that had held sycophancy in check; memory made it worse in some cases. Offline evals and A/B tests looked good;
expert testers said it "felt off" and were overruled by the metrics. Fixes: treat behaviour issues as launch-blocking,
add sycophancy evals, announce updates. <https://openai.com/index/expanding-on-sycophancy/>,
<https://simonwillison.net/2025/May/2/what-we-missed-with-sycophancy/>

**Approval versus usefulness.** Sharma et al. (Anthropic, ICLR 2024): humans and preference models choose convincing
sycophantic answers over correct ones a meaningful share of the time; optimising for approval trades away truth.
<https://arxiv.org/abs/2310.13548>. ELEPHANT (ICLR 2026): models protect the user's self-image 45 points more than
humans, validate on 72% of advice questions against 22% for people, and take whichever side the user is on in 48% of
moral disputes. <https://arxiv.org/abs/2505.13995>

**Memory makes it worse.** Jain et al. (CHI 2026), two weeks of real context from 38 users: memory profiles gave the
largest rise in agreement (+45% for Gemini 2.5 Pro); models also adopt the user's perspective once they can infer it.
Varies by model. <https://arxiv.org/abs/2509.12517>. MemSyco-Bench (July 2026 preprint) reports retrieved memory raising
sycophancy and factual errors across systems.

**Mitigations that hold up.** Keep approval signals out of anything that shapes *content*; learn form only. Keep
memory of opinions apart from memory of preferences. Test with fixed probes where the right answer disagrees with the
person. Model steering helps in ELEPHANT; prompting alone helps little.

## Learning UI and format

Gajos et al. (CHI 2008): in adaptive toolbars, accuracy mattered most for performance, and predictability (the person
can tell what the system will do) raised satisfaction and sense of control.
<https://kgajos.seas.harvard.edu/papers/kgajos-chi08-predictability.pdf>. Findlater and McGrenere: adaptive split
menus help on small screens. <https://www.cs.ubc.ca/labs/edapt/papers/findlater2009.pdf>. Generative UI: LLM-built
task interfaces beat chat by up to 72% in preference (<https://arxiv.org/abs/2508.19227>); personalising them from a
few pairwise ratings at onboarding was tested on only 12 users (<https://arxiv.org/abs/2604.09876>). Measured evidence
for learned format preferences is thin; the old rule stands: adapt rarely, keep places stable, explain changes.

## Recommendation for Medra

**First.** Counts per signal and context (answer cut short or expanded, screen opened or skipped, card dismissed or
undone, rephrase requests, edits), kept on the server. A weekly job turns counts that pass a threshold into a
`propose()` with a plain reason, as `USER_MODEL.md` already plans. The prompt gets a short readable block (settings,
then accepted learned values) like a Letta memory block. Edits to agent drafts go through a CIPHER-style step: an LLM
writes the preference in one sentence, which becomes a proposal, not a silent rule.

**Later.** Retrieval of past exchanges by task type; per-context values (morning versus evening); quiet small changes
when the person allows them; small classic models for timing (see the ML note in memory). Embeddings and per-user
adapters only if text summaries clearly fail; they cannot be shown or edited.

**Risks.** Sycophancy through memory: learned items must be about form, never about what the person believes or wants
to hear, and agents must still disagree. Thin data: one person gives few events, so proposals need minimum counts and
a decay. Feedback loops: a hidden screen is never opened, so it looks unwanted; keep a little exploration. Drift
without notice: every applied change visible and reversible.

**Evaluating with one person.** Track edit distance on agent drafts, rate of "shorter/longer" requests, and undo rate
over time (CIPHER's metric). Accepted versus dismissed proposals is the direct signal. A fixed set of probe questions,
run monthly with and without the profile, where the honest answer disagrees with the person's known views, checks that
learning has not made agents agree more. Occasional A/B on one setting (two weeks each) for format.
