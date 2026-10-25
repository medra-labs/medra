# Agent memory: what Medra has, the state of the art, and a proposal

Research of 2026-10-24. Part C is a proposal: each choice in it is a question for "Open" in `DECISIONS.md` until Jose
decides it.

## A. What Medra keeps today

| Store | Where | Kind | Written by | Reaches the LLM | Time, forgetting, links | Shared |
|---|---|---|---|---|---|---|
| Notes | `notes_dir/*.md`, meta in `memory_dir` (`memory/book.py`, `tools/notes.py`) | semantic, preferences | person; agents through `notes_add` (a WRITE, so it asks) | tools only: `notes_list`, `notes_read`, `notes_search` (substring, 20 hits). Agents that can write get `prompts.memory` | per-line change log; the person's edits and deletions are kept so an agent can't write them back. No validity, no expiry, no links | every agent with the tools; readers and writers recorded per agent |
| Profile | `profile_file` (`profile.py`) | preferences | person; learners only *propose* (`learned` layer) | always in the prompt through `profile_prompt`, scoped per role (`profile_roles`) | `changed` and `confidence` per layer; no decay | all roles, filtered by scope |
| Learned facts ("Lo que sé de ti") | `learning.dir/facts.json` (`learning/facts.py`) | semantic, from behaviour | code (rule learners); person corrects or forgets | written into a note, so notes tools; `learning_read` for the adviser | `first_seen`/`last_seen`; dropped after `forget_after_days` (60) unless corrected; forgotten ids and kinds are tombstones | all agents through the note |
| Signals | `learning.dir/signals/<kind>/<day>.jsonl` (`learning/store.py`) | raw episodic | phone, per permission | not directly | `retention_days` per kind (60 or 30) | system |
| Conversations | `conversations_dir/<id>/` event log (`harness/runs.py`) | working and episodic | code | the same conversation's messages and final answers; tool calls are not replayed. No search across conversations, no compaction | none; kept until deleted. Incognito keeps nothing | one conversation |
| Wake log, gate decisions | `wake_dir/log.jsonl` (`wake/waker.py`); `gate.dir/decisions-<day>.jsonl` (`wake/gate.py`) | episodic, operational | code | not to the LLM; the home's "Mientras no estabas", and the last 5 outcomes as gate features | wake log capped at `wake_log_keep` (2000); decisions get outcome labels later, for a future model | system |
| App data | `apps_dir/data` stores (`apps/book.py`, `tools/app_data.py`) | domain records | person, apps, agents | `app_data` tool | versions of the app (not the data) with rollback | per app, per-agent access level (`apps/reach.py`) |
| Skills, agent instructions | `skills_dir`, `adapting.skills_dir` (`harness/skills.py`); manifests (`harness/manifest.py`) | procedural | shipped; agents under the `fixed`/`propose`/`adapt` dial (`adapt/`) | instructions always in prompt; one line per skill, body via `skill_read` | full history with undo; archived, never deleted | skills listed per agent |
| Nightly consolidation | `learning/consolidate.py` at `consolidate_at` (03:30) | process | code, no model | none | updates facts, sweeps old signals, rewrites the facts note; logged as a wake | none |

`USER_MODEL.md` adds what is decided but not built: layer 2 as numeric **dimensions** of form (0–1 with confidence, per
context, Bayesian updates, rendered into a fixed block by code), and qualitative **notes** that the LLM proposes and the
person accepts, each with its source. `DECISIONS.md` fixes the frame: Markdown notes are the source, no memory library at
the start, an index may come later only if it "can be deleted and rebuilt" ("Memory starts as plain Markdown only",
2026-10-16); the person's edit wins ("Lo que Medra sabe de ti", 2026-10-20); learning goes through permissions and rules,
with the model only in the adviser (2026-10-23).

**Gaps.** Nothing turns conversations into memory unless an agent happens to call `notes_add` mid-turn. Retrieval is
substring match with no ranking and no meaning. Notes carry no time validity, so a changed fact sits next to the old one.
There is no per-agent private memory. No line says where it came from (which conversation, which signal), except the
learned facts.

## B. State of the art (checked October 2026)

**Letta / MemGPT.** Memory blocks: labelled, size-limited text pinned in the prompt, edited by the agent with tools,
and attachable to several agents at once ([docs](https://docs.letta.com/guides/agents/memory-blocks)). In February 2026
Letta moved Letta Code to *context repositories* (MemFS): Markdown files with front matter in a git repo, a `system/`
folder always in the prompt, the rest read on demand, every edit a commit; search is an add-on
([blog, 2026-02-12](https://www.letta.com/blog/context-repositories), [docs](https://docs.letta.com/concepts/memfs)).
That is close to Medra's notes. Letta's *sleep-time compute* (2025-04-21) runs a second agent in idle time that rewrites
the shared blocks so the main agent wakes to a cleaner state
([blog](https://letta.com/blog/sleep-time-compute)).

**Mem0** ([arXiv 2504.19413](https://arxiv.org/abs/2504.19413), April 2025). Two phases per message pair. Extraction
reads a rolling summary, the last 10 messages and the new pair, and gives candidate facts. Update retrieves the 10
nearest memories and an LLM picks ADD, UPDATE, DELETE or NOOP. The graph variant stores entity–relation triplets and
marks contradicted edges invalid instead of deleting them. On LoCoMo: Mem0 66.9%, graph 68.4%, full context 72.9%,
with about 90% fewer tokens and much lower latency than full context.

**Zep / Graphiti** ([arXiv 2501.13956](https://arxiv.org/abs/2501.13956), January 2025). A temporal knowledge graph:
episodes, extracted entities and facts, and communities. It is bi-temporal: when a fact was true in the world and when
the system learned it. An outdated edge gets `invalid_at` and stays in the history.

**A-MEM** ([arXiv 2502.12110](https://arxiv.org/abs/2502.12110), 2025). Zettelkasten-style notes: each memory gets
keywords, tags, a context line and an embedding, is linked to related notes, and new notes can rewrite older notes'
descriptions ("memory evolution").

**LangMem / LangGraph.** Semantic, episodic and procedural memory in a namespaced store (usually per user); a manager
pass decides what to add, update or remove; procedural memory rewrites the agent's own prompt
([launch post](https://blog.langchain.com/langmem-sdk-launch)).

**Products.** ChatGPT has two switches, saved memories and reference to chat history; the latter is fuzzier and changes
over time ([OpenAI help](https://help.openai.com/en/articles/8590148-memory-faq)). Claude memory reached paid users
in August 2025 and free users in March 2026; in August 2026 chat and Cowork share one memory, written by topic as you
chat ([TechCrunch, 2026-08-25](https://techcrunch.com/2026/08/25/claude-cowork-finally-remembers-what-you-told-the-app-in-chat/)).
Anthropic's API memory tool is a client-side `/memories` folder, read on demand, with advice on size caps, expiry of
untouched files and path traversal ([docs](https://platform.claude.com/docs/en/agents-and-tools/tool-use/memory-tool)).
Gemini's Personal Context (August 2025) learns from past chats, on by default, with temporary chats left out
([The Decoder](https://the-decoder.com/google-has-launched-a-user-focused-memory-function-for-gemini/)).

**Memory "operating systems".** MemoryOS (EMNLP 2025) moves memory from short to mid to long-term tiers with paging
([arXiv 2506.06326](https://arxiv.org/abs/2506.06326)). MemOS wraps memory in *MemCubes* that carry provenance and
versions ([arXiv 2507.03724](https://arxiv.org/abs/2507.03724)).

**Consolidation, forgetting, reflection.** Generative Agents retrieve by recency, importance and relevance, and write
periodic *reflections* back into the memory stream ([arXiv 2304.03442](https://arxiv.org/abs/2304.03442)). MemoryBank
forgets on an Ebbinghaus curve, R = e^(−t/S), where recall raises the strength S
([arXiv 2305.10250](https://arxiv.org/abs/2305.10250)). LightMem inserts quickly at test time and does the expensive
deduplication and updating offline, "sleep-time" ([arXiv 2510.18866](https://arxiv.org/abs/2510.18866)). The December
2025 survey groups memory into factual, experiential and working, and studies how it is formed, evolved and retrieved
([arXiv 2512.13564](https://arxiv.org/abs/2512.13564)).

**Benchmarks.** LoCoMo, and LongMemEval (ICLR 2025: extraction, multi-session reasoning, temporal reasoning, knowledge
updates, abstention; [arXiv 2410.10813](https://arxiv.org/abs/2410.10813)). BEAM goes to 1M and 10M tokens. The numbers
are disputed. Zep says Mem0 misconfigured Zep and that Zep scores about 10 points higher
([Zep](https://blog.getzep.com/lies-damn-lies-statistics-is-mem0-really-sota-in-agent-memory/)). Letta scored 74% on
LoCoMo with plain files and grep, above Mem0's best, and concluded that the benchmark says little
([Letta, 2025-08-12](https://www.letta.com/blog/benchmarking-ai-agent-memory)). Mem0's own 2026 figures (92.5 LoCoMo,
94.4 LongMemEval) use other setups ([Mem0](https://mem0.ai/blog/ai-memory-benchmarks-in-2026)). Vendor scores are not
comparable. LongMemEval's knowledge-update and abstention questions are the useful part for Medra.

**Shared vs private.** Collaborative Memory (ICML 2025) keeps a private and a shared tier, records provenance on each
fragment, and filters reads and writes by permissions that change over time
([arXiv 2505.18279](https://arxiv.org/abs/2505.18279)). Letta shares blocks by attaching them to several agents.

**Risks.** *Poisoning:* MINJA writes harmful records into memory using only ordinary queries
([arXiv 2503.03704](https://arxiv.org/abs/2503.03704)); MemoryGraft plants fake "successful experiences"
([arXiv 2512.16962](https://arxiv.org/abs/2512.16962)). Content from the web, mail or notifications must not become
memory without the person. *Stale facts:* the reason Zep and Mem0's graph mark validity instead of overwriting.
*Sycophancy:* memory made the April 2025 GPT-4o rollback worse in some cases (see `research-user-modeling.md`).
*Privacy:* deleting a chat in ChatGPT does not delete the memory made from it; Claude skips sensitive categories by
default.

## C. Proposal for Medra

**Types and where each lives.** Keep the files, add metadata beside them, as the notes already do.

1. *Working:* the conversation log as now.
2. *Episodic:* conversations, signals, wake and gate logs as now, plus a short digest per finished conversation
   (`episodes/<day>.jsonl`: summary, conversation id, agent).
3. *Semantic:* notes and learned facts. Each line gets metadata in its `.memory` JSON: `source` (conversation id, signal,
   person), `valid_from`, `invalid_at`, `last_used`.
4. *Preferences:* the profile, and the layer-2 dimensions from `USER_MODEL.md`.
5. *Procedural:* skills and instructions as now.

**Flow.** Episode, then fact, then preference, each step proposed:
- In the nightly consolidation, an LLM step reads the day's digests and proposes note lines with Mem0's four
  operations (add, update, invalidate, nothing), each pointing at its source. Proposals go to "Lo que sé de ti" as
  notes the person accepts, as `USER_MODEL.md` already says.
- A pattern that repeats and can be measured becomes a dimension, never a sentence.
- Only the person turns anything into a profile value.

**Time and forgetting.** Never overwrite. A contradicted line gets `invalid_at` and drops out of retrieval but stays
visible as history (Zep, Mem0's graph). Learned facts keep `forget_after_days`. Notes the person wrote never decay. An
agent's line not used for a set time (a setting) is *offered* for removal, not deleted (MemoryBank's curve as a
suggestion, not a rule).

**Shared and private.** One store, two scopes per note: `shared` (default) or `agent:<id>`. The rule lives in one
function in `MemoryBook`, with a test over every kind of caller (agent, routine, app, adviser), following AGENTS.md.
Provenance on each line, as in Collaborative Memory. Lines that come from untrusted content (web, mail, notifications)
are always proposals, never writes.

**Retrieval.** Hybrid, as in the person's lesson 8: BM25 over note lines and digests, embeddings for meaning, merged
with reciprocal rank fusion, then filtered by scope and validity. The index sits in `memory_dir` and is rebuilt from the
files, which keeps the 2026-10-16 decision. A small "core" set, notes marked `pinned` (Letta's blocks, MemFS's
`system/`), goes in the prompt with a size cap; the rest comes through `notes_search`.

**Seen and edited.** Everything lands in the existing "Lo que sé de ti" screen. Each line shows its source and dates;
invalid lines appear struck through; proposals wait for yes or no; scope can be changed per note. The person's edit
keeps winning.

**First three steps, each small.**
1. *Provenance and validity on note lines.* Add `source`, `valid_from` and `invalid_at` to the line log in `MemoryBook`;
   `notes_add` records the conversation id; a new `notes_invalidate` tool marks rather than deletes. Tests over the
   whole table of callers.
2. *Hybrid search.* Swap the substring scan in `notes_search` for BM25 plus embeddings with RRF, behind a setting, with
   a rebuildable index. Measure it against substring on a small set of questions in LongMemEval style (updates,
   abstention).
3. *Conversation digests into proposals.* At consolidation time, summarise each finished conversation and propose note
   changes (add, update, invalidate) with their source, shown in "Lo que sé de ti" for the person to accept.
