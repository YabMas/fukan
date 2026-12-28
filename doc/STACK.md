# One stack: declaring, evaluating, reasoning

**Status:** direction, agreed 2026-12-17 in nido's requirements/structure/arguments session. We
re-evaluate it once its first parts have landed. It is not yet a plan.

**Why it exists:** ideas grew in several places at once: fukan's canvas and fabric, Lexicon's
domain DSL, verdict's generative checking, and nido's claims, envision and design stages. This
note pulls them into one coherent stack. Each library records its decisions against it.

**The measure:** the coherence of the whole stack, not any one library. A library that is useful
on its own may be a sign of clean design, but it is never a requirement. Repository boundaries
serve the layers. The layers are what is kept.

---

## 1. What prompted it

nido's canvas holds 1,420 Claims, all `:kind guarantee`. About 80% fix structure or mechanism,
and many fuse an outcome with its mechanism. Two admission designs left contradicting claims on
main (`waiters-in-order` versus `order-is-class-then-arrival`). The same contradiction also stood
in a module docstring and a Kind docstring. Nothing could see it, because:

- the design plane has no place for *what must hold* apart from *how the structure makes it hold*;
- an element's contract is spread over its signature, its docstring, laws on its sort, and
  floating Claim forms that cite it in brackets, and the fabric sees only the last of these;
- nothing relates statements that answer the same question.

## 2. The layering: declaring, evaluating, reasoning

The stack has three layers. Each is defined by **what it relates**, and a rule says what it may
not do.

| layer | relates | produces | may never |
|---|---|---|---|
| **Declaring** | nothing; it states | declarations: vocabularies (kinds, relations, conditions, dynamics), instances, and every statement (requirement, guarantee, assumption, argument, decision) | hold a truth value, evaluate anything, name code |
| **Evaluating** | one statement ↔ the world | evaluations: one verdict on one statement, recording what it read (its footprint) and how (its provenance) | combine statements, or decide what follows |
| **Reasoning** | statement ↔ statement | standing: live / due / failing / at risk / superseded, obligations owed, who owes them | read the world, or know any package's vocabulary |

Outside the core is **acting**: nido. It reads standing and decides what to do: route to the
person or the designer, select tests, gate a landing, start an agent. It writes only declarations
and requests only evaluations. The loop: act → declare → evaluate → reason → act.

**Evaluators come in kinds, and those kinds are the formality ladder:** *computed* (a condition
over the graph), *simulated* (verdict stepping a vocabulary's dynamics), *observed* (extraction,
correspondence, metrology), *tested* (a suite), *judged* (an agent). The fabric doesn't care which
evaluator produced a verdict. It cares only that the verdict is about one statement, read at one
footprint.

**Generic core versus packages** is a second axis that crosses the layers:

| | core (generic) | software systems package | a project (nido) |
|---|---|---|---|
| declaring | the language (Lexicon); the fabric's species | Module, Operation, Kind, Band, Stratum, patterns | its canvas, its domain, its records |
| evaluating | condition evaluation over the graph; verdict | code extraction; code↔design correspondence | review judges, tests, metrology, projections binding a domain to its system |
| reasoning | the fabric's rules: realization, arguments, decisions, refinement, liveness | **none** | **none** |

A package or project never adds reasoning. This is the "fabric fixes are generic" rule, now as a
layer law.

**One statement, three layers.** A Requirement is *declared* (statement, stakeholder, fit). Its
fit is *evaluated* (verdict runs a scenario, giving an evaluation at a footprint). Its satisfaction
is *reasoned* (derived through arguments over guarantees' evaluations). A Guarantee likewise is
declared on an element, evaluated by whichever evaluator its formality allows, and reasoned into
the standing of what rests on it.

**The medium is the generic core of all three layers together:** the declaring language and the
fabric's statement types, condition evaluation and verdict, and the fabric's reasoning. That is
fukan. Its substrate is the graph store, and the Canvas is where its declarations are authored.
Packages are written *in* the medium and add vocabularies and evaluators to its layers, but they
are not part of it. Projects are expressed in it. Acting (nido) works *through* it. "Fabric"
names the medium's reasoning layer together with the statement types it reasons over.

**Repositories.** One repository with the three layers as modules, plus packages, held to these
laws by the stack's own design check. Lexicon remains the name of the declaring language.

## 3. One language: `defstructure` and Lexicon converge

**A `defstructure` declares a Lexicon shape and a `defrelation` a Lexicon query, and that is the
declaration.** The registry holds it. What the kernel works with, a structure definition of tag, slots
and laws, is read from it (`fukan.canvas.core.declared`) and written nowhere.

```clojure
(defstructure Region "…" {:prefix [:* NsPrefix]} (sub Area) (law "…" {:key :region/x …}))

[:map {:lexicon/name :a.b.Region, :lexicon/doc "…", :lexicon/sub :a.b.Area
       :lexicon/invariants [{:name :region/x, :doc "…", :violation […], :offenders [?r]}]}
 [:a.b.Region/prefix {:lexicon/ref :a.b.NsPrefix} [:sequential :string]]]
```

| fukan | in Lexicon |
|---|---|
| structure `:a.b/Name` | a shape that names itself, `:lexicon/name :a.b.Name` |
| `^:value` structure | value shape (`:lexicon/value true`) |
| scalar slot, `[:? …]` | attribute with its Malli schema, `:optional` |
| slot holding a structure: one, `:*`, `:+`, `:set` | `:lexicon/ref`; `:sequential`, `:sequential {:min 1}`, `:set` of ids |
| slot holding one of several, or `Any` | `:lexicon/ref [e f]`, `:lexicon/any` |
| `law` (datalog offenders) | `:lexicon/invariants` (datalog violation); `:offenders`, `:rules`, `:scope`, `:src` carried |
| `sub` | `:lexicon/sub`; what is inherited is derived |
| `defrelation`: derived, open, `(:sub r)` | a query of no entity: `:where` or `:cases`, neither, `:sub` |
| containment (`:child`) | an ordinary slot; `:lexicon/parent` is an entity's own |
| `:payload`, `:form`, `:enclosing`, `:digest` | the attribute's own properties, carried |

What only fukan means it carries in keys of its own: `^:statement`, `(eq …)`, `(reader f)`,
`(syntax f)` and `(pass :slot f)` as `:fukan/*` properties of the shape; a relation whose head counts or sums
(`:fukan/aggregates`), and one defined by a path expression (`:fukan/inclusion`), on the query.
`correspond` is no Lexicon declaration: it says how two planes are matched. The instance forms,
nesting, generated laws, rule names and closures are the kernel's reading, not part of what is declared.

**A function is named, not held.** `(reader f)` is the symbol of `f`, found when first called, so a
declaration stays plain data and can name what evaluates it without requiring it. `(pass :slot f)`
names what evaluates a slot over a whole build: a role's description, a generic's selection. A build
holding an instance that fills the slot, of that sort or a species of it, runs the pass, and is
refused where nothing defines it, so no model is short of what a statement asks for without saying so.

**Words that differ.** `:lexicon/many` is a reference seen from its other end, never a plural slot. A
Lexicon value is nested in what holds it, a fukan value structure is a node others point at.
`:lexicon/requirements` are guards, nothing to do with the fabric's `Requirement`.

Lexicon has yet to grow, each when a species needs it:
- **authored instances** (it declares types; scenarios are its only data). Nothing needs them yet: a
  facts file holds an instance as plain data, checked against its sort's declaration;
- **roles**;
- **planes and provenance** (which producer an instance came from);
- **pure operations** (inputs, output, conditions that hold of them), generalizing `:lexicon/derived q`.

Lexicon must keep:
- the attribute as the unit of meaning;
- *Maybe Not* (entity versus view);
- parse, don't validate;
- behaviour declared beside the entity it moves.

Lexicon's attribute is a *global* qualified keyword and a fukan slot is written *local* to its
structure: §10 says how the one maps onto the other.

### One condition language

There is one specification of what a condition means, owned by the language, and several
evaluators tested against it: fukan over its graph store (laws over design and code) and verdict
in memory (a domain's world as it steps). Lexicon defines conditions and never evaluates them (its
principle 7): `lexicon.condition` holds the forms, their meaning, and the reader that checks a
condition and puts it in normal form; `lexicon.condition-cases` holds the cases that say what it
means. Both evaluators evaluate that normal form and parse nothing themselves. Each lists what it
does not evaluate (`fukan.cozo.query/gaps`, `verdict.query/gaps`) and refuses it by name, and both
are held to the shared cases and to each other over conditions drawn at random.

No vocabulary hands an evaluator a spelling of its own. What a condition computes is a function of
the language, with a meaning, cases and both evaluators' answer to it (a text's `prefixes`, the
matches of a pattern in it, `re-seq`); everything else a vocabulary means it says in the language,
as a relation. How a rule that makes rows is kept cheap is the store's to know, for any such rule. A
rule that calls itself computes nothing, so no derivation is endless. What a rule reads is asked of
the language too (`structure/relations-named`), never of its raw form.

## 4. Contracts live on elements

A **clause** is a statement declared on an element, in the element's own form, the way `law`
already sits inside a structure. The element it is declared on owns it, so floating Claims and
bracketed citations go away.

**Docstrings carry no weight.** Where a docstring carries a promise, a rule, a citation or a
`HIDES` secret, the stack has a gap.

**Formality is a ladder, and the ladder is the evidence:** prose (judged) → a Lexicon declaration
(evaluated, e.g. by verdict) → a law over the model (computed) → a schema (checked by conformance).

**Roles carry clauses.** A clause on a role binds every player of the role, like a law on a sort
one level down. This is where the generic `Claim<T>` lives. An element's effective contract is its
own clauses plus those of every role it plays. Owning a clause never changes structure.

**Opting in** means an element is described in Lexicon. The fabric reads its clauses out of that
description:

| Lexicon form | clause | given/made |
|---|---|---|
| lifecycle, invariant | guarantee | made |
| action (guard, moves, effects) | guarantee: admitted exactly when the guard holds, refused with the first failing reason, this world follows | made |
| obligation of a made actor | guarantee (liveness) | made |
| obligation of a given actor | assumption (an expectation) | given |
| actor `:assumes` | assumption | given |
| use of another model's action or invariant | rely | made target |
| scenario | evidence, or a requirement's fit | — |

Lexicon's `:lexicon/requirements` are total guards, part of an action's guarantee. They are
renamed (`:preconditions` or `:guards`), which frees the word "requirement".

## 5. Given and made: what "world" is

"World" is a quality of an element, not a plane. It is **given or made relative to the model that
declares the element**:

- **Made:** its behaviour is ours to define, and it answers for its guarantees.
- **Given:** it behaves on its own. We describe it, rely on it and want things of it.

The same thing can be given in one model and made in another. `Control` is given in nido's
domain model (an actor) and made in the blueprint (coordinator and core). A formal `Realizes` link
then passes the domain's assumptions about it down as obligations on what realizes it.
**External** is derived, never authored: an element is external when nothing below realizes it
(the Person, the kernel).

From the quality of what it depends on:
- a dependency on a made element is a **Rely**, discharged by that element's guarantee;
- a dependency on a given element is an **Assumption**, accepted and watched, unless a lower level
  realizes the element.

A law keeps the two species honest. Requirements are not on this axis.

Candidate refinement, parked: given elements split into causal, biddable and lexical (from
Problem Frames), which bears on how much confidence an assumption deserves.

## 6. The fabric's vocabulary

| | role | settled by |
|---|---|---|
| **Requirement** | optative ("must come to hold"), from a stakeholder (an actor); its fit is a Lexicon condition or scenario; its characteristic is from ISO/IEC 25010 | satisfaction, derived through arguments |
| **Guarantee** | "I do this", on a made element | evidence at its footprint |
| **Rely** | "I need this of a made neighbour" | discharged by the guarantees of the neighbour it reads (discharge: the relier's own argument; a composition is the whole's argument about its parts) |
| **Assumption** | "we believe the world is like this", about a given element; has a criticality and a watch | accepted by the person, then watched, never proven |
| **Argument** | premises ⊢ target. Forms: fulfilment, composition, discharge, grounding, refinement | validity, judged |
| **Decision** | a question, the chosen option, declined alternatives with reasons, criteria (requirements), bets (assumptions), what it introduces, what it supersedes | standing / due / superseded |
| **Realizes** | allocation across levels; passes clauses down as obligations | — |

Derived readings, never separate slots:
- **hard or satisficed**: from the fit's shape (a predicate, or a scale with levels);
- **functional, runtime quality or evolution quality**: from the 25010 characteristic.

Whatever is wanted wants its arguments' premises: a premise of an argument for a wanted claim or
obligation is wanted too, transitively and in every form, so a neighbour's guarantee discharging a
wanted rely is owed a verdict even when nothing else wants the neighbour. A premise of an argument
nothing wants is moot.

Refinement relates requirements to sub-requirements at one level, with a judged sufficiency
argument, and is AND-only. Alternatives are recorded as decisions.

What a requirement is about is the words its fit reads, so it needs no single subject.

## 7. Lifecycle, and the guards that prevent the admission case

- **One standing decision per question.** A new answer supersedes the old one, and the clauses the
  old one introduced are retired or rehomed.
- **Status comes from records, never from a flag.** A clause is *due* while it was introduced by a
  decision whose code is not built yet. It is *standing* when judged true at its current footprint,
  and *unverified* otherwise. Being on main does not mean "holds".
- **When an assumption breaks,** the arguments grounded in it become suspect, the requirements they
  serve are at risk, and the decisions that bet on it must be revisited.
- **An orphan clause** (no argument rests on it, no requirement reaches it) owes "justify or retire".

## 8. What it buys

- **Test selection.** Changed element → clauses at stake → arguments resting on them →
  requirements → the evidence attached to each. A change to one admission launcher selects that
  launcher's clause instance and the "no heavy start bypasses the gate" requirement, and nothing
  about fit maths, ordering or pressure. The nightly full run is the backstop for incomplete
  arguments.
- **Formal checking of design intent.** Admission's ordering becomes an invariant on the Waiter
  lifecycle that verdict holds the code to. A redesign is an edit to that invariant, not a second
  sentence beside the first.
- **Review stages, one job each.** Design converge judges validity, implementation review judges
  premise truth, landing reads both back.

## 9. Rollout

Fall forward: each step is one landing that is observable on its own, with a look-back. The
layer laws let the layers be built in any order, so the order goes by value and risk. Reasoning
comes first, because the admission problem and test selection need it and it doesn't wait on the
language.

1. **Establish the direction.** This note lands in fukan's `doc/`. Declaring the three layers in
   fukan's own canvas waited for step 5, when the code is arranged along them; declaring
   them earlier would only have stated violations.
2. **The fabric's species, on today's `defstructure` (fukan).** Claim splits into Guarantee and
   Rely; Requirement, Assumption and Decision are added; refinement becomes an argument form;
   status readings (due / standing / superseded, orphans, one standing decision per question).
   All generic. The pin advances.
3. **Admission pilot (nido).** Requirements O1–O7 with their refinement; the decisions (waiter
   order, an unmeasured kind's request), which needs the separate repair to have chosen; the
   host's assumptions; a HeavyLauncher role with its clause; the arguments. Plus a read-only
   selection reading: "what a change to this element puts at stake". Look-back after two weeks of
   workstreams in the area.
4. **Clauses on elements (fukan canvas).** Clauses are declared inside element forms, and the
   enclosing form owns them. Admission's clauses move in. A law (`:fabric/docstring-cites`)
   refuses a claim cited in brackets in an element's docstring, so a docstring carries no weight. A
   claim citing another in its own text is a premise no argument states: the liveness reading lists
   it (`:cited-premises`), and it becomes an argument area by area. Look-back about 2027-01-05.
5. **The declaring language converges.** Lexicon moves into the repository as the declaring
   layer, and fukan's canvas declares the three layers as bands with the layer laws. The
   attribute-scope decision (§10) is implemented. `defstructure` declares in Lexicon (§3), and the
   fabric's species with it.

   **Done, 2026-12-27:** the attribute scope (§10); Lexicon and verdict in the repository
   (`lexicon/`, `lexicon/verdict/`), each a deps root that requires nothing of fukan; every structure
   and relation declared as a Lexicon shape or query, the one thing the registry holds (§3); a Lexicon
   domain read from source with its lifecycles, behaviour and deciders; and the layers declared in
   `canvas/architecture/layers.clj` over every namespace of the repository, as `Region`s rather than
   `Band`s, since a `Band`'s prefixes cannot put a namespace in exactly one. Declaring takes in the
   language, the fabric's statements and the software package's words; evaluating the graph store and
   its conditions, verdict, the reading of the world, and the package's extractors; reasoning the
   calculus and its reading. The projections, the explorer and the command line use the layers and
   belong to none. Building the model a reading is taken over moved out of the reasoning for it.

   The fabric's species needed no landing of their own: they are `defstructure`s, so each is a
   Lexicon shape since that declares in Lexicon (`fukan.canvas.core.declared-test` holds every shipped
   shape to one Lexicon vocabulary). A generic and a role name the pass that evaluates them (§3), so
   they only declare. And reasoning reads what code shows and hides in the core's own words
   (`fukan.common.vocab.interior`), which the extractor feeds; `fukan.fabric.package-words-test` holds
   its source to naming no package's word, which no dependency shows.

   **Not separated,** and declared as a region outside the layers, so that nothing is hidden: *the
   type dialect* (`fukan.common.typing.malli`) declares the type vocabulary and checks values
   against it and renders it, registered by the one load. A build that needs a dialect and has none
   is refused, so nothing is silently missing; there is one dialect, and nothing yet asks for the
   two halves apart.
6. **One condition language, and verdict as a core evaluator.** The language is done (§3): one
   definition in Lexicon, both evaluators on its normal form, and every vocabulary's rules said in it,
   so `Claim` and the prefix groupings only declare. What is left: `:enacts` becomes `Realizes`. nido's
   domain-model run reports evaluations into the fabric.    `:lexicon/requirements` is renamed (§4), `:lexicon/guards` proposed, both keys read until nido has
   moved. Admission's Waiter lifecycle is declared with the ordering invariant verdict holds `decide`
   to.
7. **Given and made.** Actor generalized into the given quality; the Rely/Assumption law;
   `Control` realized below the domain.

**Already moving.** Several fukan pieces fit the plan. #89 (computed roles) gives a role its
players by description, which step 3's HeavyLauncher needs. The Lexicon-domain stack (#84–#88)
reads a Lexicon domain into the graph as facts. #86 realizes an action's `:enacts` command by the
`defmethod` that carries it out, the first half of step 6's `:enacts` → `Realizes`. Reading
declarations in as facts is a sound interim form of step 5: the medium already holds
Lexicon-declared instances, before Lexicon is the language they are written in.

Migration of nido's other claims follows step 3's pattern, area by area as workstreams touch them,
never as a sweep. For each claim: a pure outcome → a Requirement; a fused claim → split, with an
argument linking the parts; a rule copied per owner → a clause on a role, or a law; "not about
the system" → evidence, a workstream deliverable, or a Decision's rationale. Test selection, the
testing arc's consumer, starts gating only once step 3's reading has proven out against full runs.

## 10. Decided

- **Attribute scope (§3), 2026-12-19.** Authored locally, meant qualified. A slot is written
  bare inside its structure, and it means the attribute qualified by the sort that declares it
  (`:task/done?`, Lexicon's entity convention), so the stored attribute is global and unique and
  no structure can collide with another or with the kernel (the `:plane`/`:produced-on` rename
  goes away). A species inherits its genus's attributes under the genus's qualifier. An attribute
  that unrelated sorts share is declared once on a role and means the role's qualified attribute
  wherever a player uses it. This keeps what fukan's local authoring buys, short forms and no
  repeated prefixes, and takes Lexicon's attribute as the unit of meaning. Step 5 implements it.
  **Built, 2026-12-27** (`fukan.canvas.core.attribute`): a scalar slot is stored as
  `:<namespace>.<Sort>/<slot>`, and a clause's `:val/<slot>` is resolved by what its own body says
  the variable is. Only a declaration's own subject may go unsaid: the first offender of a law that is
  not `:global`, and the `?e` of an `:eq` body. Any other variable is refused at declaration, also
  where the law's own structure declares a slot of that name, since reading that one instead would
  answer from another sort's slot without a word. A datom written past the build under a short name
  is refused too. What the kernel stamps on a node (`:val/extracted`, `:val/plane`) is no structure's
  slot and keeps its one name, so a slot may not take either.
- **Docstrings carry no weight, 2026-12-19.** A docstring is presentation. It is left out of
  every digest, so rewording one asks nothing to be judged again, and step 4's law refuses a
  bracketed citation in one. What a docstring promised moves into a clause, a law or a Decision.
  **Except a statement's, 2026-12-20:** where the docstring IS the statement (a Claim and its
  species, a Generic, a Justification: a `^:statement` sort), it is the statement's content, so it
  stays in that digest, and rewording a claim asks for it to be judged again. A record traced before
  docstrings left digests stays current while the node is unchanged: the build keeps each node's
  digest with its docstring beside its own, and the fabric reads a trace at either as current.
- **A relation that repeats its node's content is in no digest, 2026-12-23.** A slot declared
  `{:digest false}` keeps its relations out of the digest. An extracted namespace's `:requires` is
  one: its `:digest/source` is taken over its `ns` form already. Counted, the relation moved the
  digest of nearly every namespace on the day it was first extracted, and with it every verdict
  traced at one, though no code had changed.
- **A law's identity is its key, 2026-12-19.** A law is identified by its `:key`, not its position
  in its structure, so adding, removing or reordering laws renames none.

## 11. Open

- Code docstrings are outside the model (the extractor reads no docstring, and a function's digest
  already leaves its docstring out), so step 4's citation law cannot see a claim cited in one.
  nido's `src` held 149 such citations, in 40 files, on 2026-12-20. Whether anything should refuse
  them, and what, is open.

- How a model declares which elements it takes as given: Lexicon's actor, generalized?
- Whether the causal/biddable/lexical refinement earns its place.
- Whether `:enacts` → `Realizes` is the first concrete cross-layer step.

## Prior art

Jackson's Problem Frames (W, S ⊢ R; given domains); KAOS (goals, refinement, expectations);
rely–guarantee reasoning (Jones) and assume–guarantee contracts; GSN safety cases; design rationale
(QOC/IBIS, ADRs); ISO/IEC/IEEE 29148 and ISO/IEC 25010; Planguage (Gilb) for fit criteria;
architecture fitness functions; MOF's model levels; Wlaschin and *Maybe Not* (Lexicon's heritage).
