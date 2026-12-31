# Fukan

Fukan is a structural exploration tool for codebases in the era of LLM-driven
development. The core question it explores: as LLMs handle more low-level coding,
how do humans maintain control over high-level structure and collaborate with LLMs
at that level of abstraction? You define a system's *structure* — its composition
of concepts plus the laws that must hold of it — model abstractions over that
structure, verify the whole as one assertable graph, and project it down toward an
implementation. Specification and implementation live on the **same** graph, so
intended structure and actual structure can be checked against each other.

The approach is **bottom-up language building, top-down design** — the Lisp
tradition of stratified languages: every project grows its own grammar on the one
primitive (the core ships none), and design presses down on it as laws the graph
enforces — against the model and against the LLM-written implementation alike.

The eventual vision is to render that graph as an interactive explorer in the
browser. Today the explorer draws a project's **declared design** only (see below);
fukan is otherwise a REPL-and-canvas tool exercised by modelling.

## The theoretical frame — measure work against it

`doc/THEORY.md` is the foundation every mechanism instantiates. Fukan's one semantic
object is a deductive presentation `P = (Σ, R, C)`: relational vocabulary, stratified
Datalog definitions, and denial constraints. Authored and extracted instances form
the finite EDB `M`; evaluation computes `Cl_P(M)`; `M ⊨ P` exactly when every offender
query is empty. Its map table is the contract with this codebase. The operational gate:

- **THE TEST.** Before any proposed mechanism exists, answer two questions: which
  kernel form does it contribute — **declaration, fact, rule, or denial** — and does
  it change semantics or merely elaborate notation? Semantic forms use the existing
  declaration/reflection/checking discipline. A derived form must eliminate completely
  into the four kernel forms. A model producer may add facts but not rules or laws.
- **Registration does not erase semantic effect.** Readers and inline syntax hooks are elaborators;
  extractors are model producers; type dialects are explicit semantic
  configuration because they can change satisfaction. Declaration lowering is closed and exhaustive;
  correspondence matching is ordinary Datalog, not a handler/comparator/callback registry.
- **Three semantic growth modes.** A fresh closed IDB view is definitional and
  conservative; an explicitly open relation head accepts accumulative rules; a new law
  is constraint refinement. Model growth is separate: it adds facts and may turn laws red.
- **No proof theory.** Fukan checks one concrete finite model. `correspond` lowers to
  definitional pairing/`realized-*` rules, not constraints; a correspondence CONSTRAINT is an
  ordinary law model-checked in the joint model (six are authored — see the correspondence LAWS
  below), never a theory-morphism proof obligation over all target models. An unsupported law makes `check` fail closed.

The frame says what a mechanism *is*, never that it should exist — vocabulary and
mechanism grow only under concrete modelling pressure (see the standing discipline
below).

## ⚠ Current state — lean kernel rebuilt; in a modelling-exploration phase

The radical prune and the rebuild around a single structure-definition primitive
are **done**. `defstructure` is the heart of the kernel: *a structure = its
composition of Nodes/Relations + the datalog laws that must hold of it.* The
structure substrate **is** the model (no separate model-map).

**The lean kernel — `src/fukan/` (with `lexicon/src`, the only code on the classpath):**
- `canvas/core/structure.clj` — the `defstructure` primitive (the slot map + laws
  + combinators, `check` — which dispatches to the registered check-engine —
  value-identity, the reader/syntax hooks). The registry holds DECLARATIONS, a Lexicon shape per
  structure and a Lexicon query per relation (`declaration-of`); the sdef every reader is given
  (`structure-by-tag`) is read from one by `canvas/core/declared.clj` and written nowhere
  (doc/STACK.md §3). A shape's name is split at its last dot, so a sort's own name may hold none. Beside them,
  `canvas/core/{assemble,typing}.clj` — the global assembler and the type-dialect
  plug-point
- `canvas/core/rules.clj` — pure vocab-derived datalog rules (kind/relation/module
  rules) auto-injected into every law so laws read at domain altitude
- `canvas/core/lens.clj` — `evaluate-lens`/`projection-focus`: resolve a selection (a lens's, or a Projection's own inline `:select`) → its
  focus sub-graph; also OWNS the act grammar (`Lens`/`Projection`/`Check`)
- `cozo/` — the query engine. The model db **is a CozoDB**, and CozoScript (datalog)
  is what every query, law, and reader compiles to: `cozo/query.clj` — the kernel query
  primitive (`q`/`entity`), the condition language → CozoScript. **What a clause may say and means is
  not decided there**: `lexicon.condition` defines the one condition language and reads every where
  and rule into its NORMAL FORM (fewer forms, each clause after what binds it), and the compiler, like
  every other walk over clauses in fukan, reads that or uses its functions (`form`, `scopes`,
  `rewrite`, `words`) — never a clause's shape itself. What the store is not asked is listed once, in
  `query/gaps`, and refused by name; `test/fukan/cozo/condition_cases_test.clj` holds the store to
  Lexicon's shared cases and to verdict's answers over drawn conditions. A new form or function is
  added in Lexicon with its case first. ⚠ WHAT IS DIGESTED IS THE AUTHORED TEXT, never the normal
  form: a change to the reader must move no digest. ⚠ INVARIANT: every clause compiles
  to DIRECT stored-relation access (`*t_str[e, 'attr', v]`), NEVER to a view — a view is a rule, a
  rule is materialized, and a materialized relation carries no key, so every join over it degrades
  to a scan. A unified `triple` view cost ~136x on multi-hop joins until 2026-08-25 (it also
  stringified eids, making join keys COMPUTED so no index could ever apply). Eids are native Ints.
  ⚠ THE SAME INVARIANT REACHES VOCAB RULES: a single-definition rule (`contains`, `calls`, a
  one-bodied defrelation) IS a view, so the compiler INLINES it at the call site
  (`query/inline-clauses`) instead of emitting it — and then ORIENTS each expansion against what
  the preceding clauses already bound (`order-expansion`), because Cozo executes a body largely in
  WRITTEN order: `*t_int[r, 'rel/from', a]` with `a` bound is a constrained probe, the same clause
  with `a` free is a scan of every `rel/from` datom. BOTH halves are load-bearing — measured on
  brian (898 ns / 10,673 fns), `ns-depends` ran 123.6s through the rules, **305.7s inlined but
  unoriented**, and 1.0s inlined + oriented. Multi-bodied heads (a union, a recursion, a
  compiler-minted closure) are genuine derivations and stay rules; and inlinability is decided over
  the rules IN SCOPE (caller `%` rules merged with the vocab's, deduped by FORM) — a name the caller
  REDEFINES gains a second definition and stops being a view, while one merely passed through again
  dedups to one and still inlines, which the readings depend on since they hand `q` the whole vocab
  rule set. Re-ordering may move a `not` ahead of its binder (Cozo binds by analysis, not by position
  — measured), but NEVER a PREDICATE: a comparison or a function call compiles to an
  EXPRESSION, and a function call reached before its argument is bound can fail outright
  (`starts_with` on an unbound var), which `check` swallows into an UNDECIDABLE law. `order-expansion`
  holds a predicate back until every var it mentions is bound.
  ⚠ WHEN NOT TO INLINE, one level up: **a rule whose body FILTERS on a var its head does not expose
  is not a view — it is a GENERATOR with a selectivity, and it is paid once only if it materializes.**
  A rule filtering only on head vars (`ns-depends`' `(not= ?a ?b)`) is a genuine view and folds for
  free; one filtering on interior vars has a cross product that the filter cuts down, and inlining
  lifts that product inside whatever join the call site sits in. Measured on brian, a Band's
  `in-band` — 121 prefixes × 904 namespaces cut to 1,070 rows — inlined twice into the cross-band
  conformance law cost 27.1s against 4.1s left standing. `inline-index` refuses these; the shipped
  vocabulary has two — `in-band` and Region's `region-claim-outranked` — and a consumer's
  `defrelation` can add more, which is the argument for stating the rule rather than the exception.
  ⚠ AND A GENERATOR WHOSE TWO SIDES BOTH GROW IS NOT SAVED BY BEING PAID ONCE: **derive what can
  match and look it up.** Region's claims tested every prefix against every namespace, and a brian
  rule of the same shape cost 23s of its check at 1,500 prefixes × 2,100 namespaces (2026-12-23). A
  name has a handful of names above it, so `claimable` derives those (`(prefixes ?n ".")`) and a prefix is a key into them.
  A rule whose body MAKES ROWS (`[(prefixes …) [?p ...]]`, `[(re-seq …) [?m ...]]`) is therefore
  derived once, through a rule that counts, and never folded: Cozo would else fold it itself.
  `fukan.common.vocab.code.region-scale-test` holds it.
  ⚠ AND WHAT TO DO WITH A RULE THAT CANNOT STOP BEING ONE: a multi-bodied head must materialize, so
  **its own body is ORIENTED AGAINST ITS HEAD VARS** (`compile-rule`) — Cozo runs such a call under
  the caller's bindings, so the head args are what a call site can be expected to have bound, and a
  body opening on a clause that constrains neither of them opens on an unconstrained scan, repeated
  per binding. Measured on brian: `fulfils`, authored leading with a `[?r :rel/from _]`, cost 175.4s
  as the second definition of `ns-depends` and 0.09s with the clause binding its first head var
  moved to the front — the same 27 rows. HOISTING the call instead is the opposite of a fix and was
  measured to be: Cozo restricts a rule call by the caller's bindings, so moving calls to the front
  of their bodies took fukan's own 93 laws from 0.87s to 236s. Orienting against head vars is for
  SCORING only — head vars are not treated as bound, or a predicate over them would be emitted ahead
  of what this body binds and hit the failure above.
  ⚠ AND A HEAD VAR IS NO REASON TO OPEN A HALF THAT JOINS NOTHING: where no clause left shares a var
  with the rows a body already has, what follows is a product, and its opening clause is paid once
  per row. There a literal decides before a head var. Measured on brian (2026-12-31):
  `may-have-resource`'s `(injects-resources ?ns) (registers ?_s ?r)`, read under a `not`, crossed 399
  namespaces with all 172,506 edges, 74 s; opened on the edge's kind, 23 ms.
  ⚠ BUT NOT ACROSS A NEGATION: whatever a `not`/`not-join` reaches is evaluated over its WHOLE
  domain — the compiler turns a `not-join` into a helper rule over its join vars, and no caller
  binding reaches inside it. Measured on nido (2026-11-27): the malli dialect's multi-arity
  `signature-differs` asked `arrow-agrees` under a `not-join`, which negates `arrow-differs`, so one
  law paid for every pair of distinct arrow schemas in the model — 114s and ~2 GB of native memory,
  for an empty answer. Restricting only the negated relation left it at ~100s; giving the negated
  side bodies of its own, each LED by the pair it may relate, took it to 0.5s — and still left a
  product of every ARITY against every arity under the negation, which a consumer's inline
  signatures drive: 167.5s on brian (2026-12-01), which declares no Operation at all. So the
  stronger rule: NOTHING reached through a negation may relate two things pairwise. Since
  2026-12-01 an arrow's types sit on one content-deduped `ArrowShape` and two arrows agree exactly
  when they share it, so what `signature-differs` negates is a join of one function schema to its
  arities' shapes — linear in the model. `fukan.common.typing.signature-scale-test` holds it,
  with and without Operations;
  `cozo/law.clj` — compiles every defstructure law → CozoScript and registers the
  check-engine plug-point (so `structure/check` runs on Cozo). It also gives each law a WALL-CLOCK
  (`*law-budget-ms*`, 120s): a law that outruns it is abandoned and reported as UNDECIDABLE naming
  itself, which is what an unevaluated sentence is — and is the difference between a one-line report
  and a profiling session. `cozo/build.clj` —
  the native model→CozoDB build; `cozo/{db,mirror,rules}.clj` — the db handle, datom
  loaders, and the shared CozoScript rule substrate.
  IDENTITY AND DIGESTS (2026-12-07): every node the build writes carries `:digest/self`, the
  SHA-256 of its own content computed by ONE function, `assemble/node-digest` — its attributes but
  its id, and its outgoing relations, each target counted by its ID (so a node's digest does not
  move when only a node it names does; a `^:value` target's id IS its content). `emit-instances`
  stamps it, and `with-grammar` stamps the nodes reflection mints without the assembler. Taken over
  the mirror's encoding, so it recomputes from the stored datoms. The Clojure extractor adds
  `:digest/source` (the text of a function's defining form; a namespace's file text; positions
  never hashed), which `:digest/self` covers. Both sit outside `:val/`, so no law or print-dual
  reads them. `(identity ?n ?id)`/`(digest ?n ?d)` are single-bodied substrate rules; the `elements`
  verb's `:declaration` IS the stored `:digest/self` (the old printed-form digest is gone).
  `model->cozo` REFUSES, before writing anything, a relation end naming no node and two distinct
  non-value roots sharing an `:entity/id` — both used to load silently.
  DOCSTRINGS CARRY NO WEIGHT (2026-12-20, doc/STACK.md §10): `node-digest` leaves `:entity/doc`
  out, except on a node of a STATEMENT sort — `(defstructure ^:statement …)` and its species
  (`substrate/statement-sorts`; the fabric's Claim, Generic and Justification), whose docstring IS
  what it says. Where a node's digest leaves a docstring out, the build also stores
  `:digest/with-doc` (the digest as it was before, `{:doc? true}`), read by the single-bodied
  `(digest-with-doc ?n ?d)`; the fabric reads a record traced at either as current
  (`fabric-digest-current`), so no recorded judgement went stale when docstrings left digests.
  A slot declared `{:digest false}` keeps its relations out of both digests
  (`substrate/undigested-slots`): an extracted namespace's `:requires`, which its
  `:digest/source` covers already.
  CLAUSES ON ELEMENTS (step 4): a slot marked `{:enclosing :fill}` makes a NESTED instance of its
  sort ENCLOSED — owned by the instance whose form it is written in, which fills that slot (and
  `{:enclosing :default}` slots left unwritten, as `[enclosing]`) — never routed into a slot of its
  container (`expand-instance`). Notation only: the same facts as the form written at top level
  with those slots stated; the container's content and digest do not move.
- `canvas/ingestion/canvas_source.clj` — ingestion: discover the instance specs under the
  configured spec-dirs (`*spec-dirs*`, default `["canvas"]`) and assemble their instance vars into
  one structure db (the `fukan.common` grammar itself loads by *require*, not discovery);
  `canvas/projection/{grammar,instance,architecture}.clj` — the inspection print-duals
  (grammar → defstructure forms; model nodes → authored instance forms) + the system map.
  (The DOWNWARD projection — model→artifact materialization + the readings/Findings — was CUT
  2026-07-15 to focus scope on verified modelling; the act grammar `Lens`/`Projection`/`Check`
  stays in `core/lens.clj` as the dormant seam for when the projection side is re-expanded.)
- `model/pipeline.clj` → `build-model`; `model/extraction.clj` — the code→model
  extractor plug-point (a registry slot, blind to the language)
- `infra/model.clj` (composition root — registers the project extractor + loads the dialect), `core.clj`

fukan's own **vocabulary** — the code grammar (Kind/Effect/Operation/Module/Subsystem) + its
model↔code correspondence — plus its Clojure extractor, its malli type dialect, and grammar
reflection — is NOT in `src/`. It is the **`fukan.common.*` library tier** at `common/fukan/common/**`
(its own shipped classpath root): `vocab/` (the grammar), `typing/` + `extraction/` (the
dialect/extraction plugins), and `reflect/` (reflection) — see "The fukan.common grammar tier" below.
It loads via the `fukan.common` index ns (a *require*), not by discovery. `src/fukan/` is kernel
mechanics + the build pipeline + the three plug-points (extraction, typing, render) only.

**The browser explorer** is `(explore)` in the cockpit. It draws the DECLARED DESIGN, or — when
a view names a PLANE (`plane=domain`) — the nodes the producers put on that plane, and never the
two together: a view has ONE UNIVERSE (`view/universe`), so no node or edge of another plane, and
no drift, appears in it. The cockpit's held model holds every plane; the CLI's `view` and
`explore` build the declaration alone unless given `--plane`, which builds with the registered
producers over `src`. Views that put the domain beside the code (which namespace speaks which
vocabulary) are a later unit. Three pieces, each ignorant of the next one up:
- `canvas/projection/view.clj` — `view-graph`: (db, a view spec, the opened paths) → the visible
  nodes and edges as data. A view spec NAMES relations (which nest, which are drawn as edges)
  plus an optional plane and an optional selection; the namespace names no sort, no relation
  and no plane, so any vocabulary on any plane draws. An occurrence is a PATH of entity ids (a node with two containers appears twice; eids
  never reach the wire, they change per build); an edge whose end is hidden is CARRIED by the
  closed box around it. A declared node the nesting relations neither contain nor give members
  is UNPLACED: left out of the root level and counted by sort in the answer (`:unplaced true`
  in the spec draws them). ⚠ Placement is judged over the whole universe (the declared design,
  or the one plane), never over the selection — judging it over the selection makes every module "unplaced" the moment a
  selection drops its operations. A spec may be ROOTED (`:root`, an entity id): that node's
  direct members become the root level, and nothing outside it — node or edge — is drawn.
- `web/explorer.clj` — the HTTP side and the one place a request is parsed (`address` writes
  the same grammar back; the CLI's `view` verb hands its flags to `answer` rather than parse). It is started with
  a FUNCTION yielding the current model and holds nothing between requests; what a viewer opened
  lives in the page address. ⚠ Never hand it (or cache in it) a db: a reload closes the handle.
- `canvas/projection/drawing.clj` — `draw`: a view graph → a DRAWING, every position, size and
  colour as data (layout is Eclipse ELK, on the JVM), and `svg`/`png`, which write a Drawing and
  decide nothing. One drawing for the page and for an exported image. ⚠ A box is sized from its
  label's LENGTH, never a font — a font differs per machine, and `draw` must be a function of
  its graph alone.
- `resources/public/explorer.{html,js}` — the page. It DRAWS NOTHING: it shows the SVG
  `api/drawing` answers and says only which box is selected (a class on that box's group, whose
  paint the SVG carries). Its address holds the view as the request's own parameters — `nest`,
  `link`, `select`, `open`, `unplaced`, `root`, `plane` — sent as held, the plane with a
  declaration request too; `trail`, `sel` and `embed` are the
  page's alone.
  It requests only RELATIVE urls, so a host may serve it under a path prefix (forwarding `api/*`
  and `explorer.js` beneath it); `embed=1` drops its own title for use in an iframe.
Stored, named views (a `View` structure a canvas authors) do not exist: a view is chosen in the
page. A grouping whose members are claimed by namespace PREFIX (Band, a Region's prefixes)
draws as an empty box — what it claims are extracted namespaces.

The pre-canvas Allium/Boundary specs remain in `.legacy-allium/` as the baseline to compare
against once the transition closes. The once-parked subsystems (agent surface, old Clojure
analyzer, lens substrate, inspect/instruct, code synthesis, the previous viewer) live in git
history only.

**Direction — exercise the core by modelling fukan ON itself, organized by element.** The
work now is authoring fukan's own structure directly on `defstructure` in `common/fukan/common/vocab/`,
pressure-testing the core in every way. The grammar was extracted into the reusable **`fukan.common`
tier** (2026-07-14) because a second project is about to consume it — fukan-modelling-fukan is now
just the *first consumer* (its self-model lives in `canvas/architecture/`, off the shipped surface).
The standing discipline still holds: do *not* spend time abstractly designing reusable/methodology
layers (DDD/hexagonal/C4) ahead of a concrete case — grow the vocab opportunistically *from*
modelling, never ahead of it. The tier extraction was pulled by a concrete second-project need, not
speculation.

## The fukan.common grammar tier (the kernel ships none)

The core (`src/fukan/canvas/`) ships only the `defstructure` primitive and the
ingestion/projection machinery. It ships **no domain vocabulary**. fukan's own
vocabulary — the grammar it models *itself* with — is the **`fukan.common.*` library tier** at
`common/fukan/common/**` (root `common/` + the `fukan/common/…` namespace tree), a **shipped**
classpath root (base `:paths`) *outside* the `src/` code-root, so fukan's own extractor never reads
the grammar as if it were modelled code. The tier loads via the `fukan.common` **index ns** (a
`require` that pulls in every element) — NOT by discovery; discovery (`*spec-dirs*`, default
`["canvas"]`) is reserved for a project's *instance* specs. A consuming project depends on fukan,
`(:require [fukan.common])`, and authors its own model against `fukan.common.vocab.*`. Organized
**by element**: each file is the complete story of one element — its `defstructure` + the
laws/correspondence about it. (The Clojure extraction that *populates* the code grammar is a
separate seam, `common/fukan/common/extraction/`; the type dialect is
`common/fukan/common/typing/malli.clj`.)

- `common/fukan/common/vocab/grouping.clj` — `Grouping` (the most abstract membership primitive) +
  `Connected` (a flow-node facet). The structural primitives the rest builds on.
- `common/fukan/common/vocab/code/{kind,effect,operation,module,subsystem,region,band,stratum}.clj`
  — the code grammar (Kind / Effect / Operation / Module / Subsystem / Region / Band / Stratum).
  **PURE DESIGN — language-neutral**, with ONE stated exception, carried by three elements:
  `region` and `band` name the Clojure `Ns` sort, and `stratum` reads `ns-depends` and the
  `Module ↦ Ns` pairing (all by name, the documented spelling for a deliberate non-require),
  because each one's whole point is that its evidence is the EXTRACTED call graph. ⚠ A non-Clojure
  project does NOT get vacuous laws (measured 2026-09-22, which is when this line stopped claiming
  it): without the Clojure extraction tier the sort is unregistered and `ns-depends` is absent, so
  those laws are UNDECIDABLE — exit 2, not a load error and not green. That is the honest answer
  (a sentence about namespaces cannot be decided where namespaces are not a thing, and green would
  be a claim nobody checked), and vacuity is what the DESIGN-ONLY build gets — the tier loaded, no
  code extracted. The difference is sort registration, not data. The honest fix is an
  extractor-neutral code-unit sort, and a second extractor is the trigger to build one.
  `Region` supersedes `Band` —
  its membership is a partition where Band's is a covering, and it claims no layering — and Band
  ships only while existing canvases still author it. Each element
  file carries its structure and the laws that are its own slot semantics, and knows nothing about
  what language the code is written in.
- `common/fukan/common/vocab/patterns/plug_point.clj` — the PATTERN TIER: `PlugPoint`, one rung above
  the core code grammar. A pattern is a named CONFIGURATION drawn OVER the core elements (foundation
  reading: a presentation extension — it imports the core's sorts and adds its own sort + relations), and
  the dependency points strictly UPWARD: the pattern names its participants (`PlugPoint :owner`), the
  core never names the pattern — `Module` carries no pattern slots and does not require the pattern ns.
  The domain-altitude reading `(offers ?m ?p)` is a DERIVED relation in the pattern's fragment (the
  converse of `:owner`). The satisfy side is CUT until its semantics cycle (likely
  correspondence-recognized from registration facts, not authored).
  **The design↔code correspondence is NOT here** (since 2026-07-17): it maps design INTO a SPECIFIC
  language's FACT vocabulary. The codomains are real `defstructure`s in that language's extractor —
  `Operation ↦ Fn` (a Clojure function: `:calls` graph + `:private`/`:export`/`:test-support` metadata
  conventions), `Module ↦ Ns` (a namespace) — in
  `common/fukan/common/extraction/clojure/{operation,module}.clj` (`variable.clj` beside them holds `Var`,
  a definition that keeps something while the program runs, and what it is made with; no design sort
  pairs with it), declared from outside via the
  external `(correspond [Design ?d Fact ?f] match realization-map)` hook. The two strata are DISTINCT
  tags: the pairing is a genuine cross-tag relation, not the Operation-tag-with-a-provenance-flag graft
  it was before. Keeping the fact vocabulary here means the shipped, language-neutral vocab exports no
  Clojure constructs; a project loading the vocab with a different extractor correctly gets no
  `Fn`/`:calls` at all. A correspondence is ONE declaration — a HEAD (its identity, design sort first),
  a MATCH body (flat identity logic, ordinary Datalog; it may reference the ambient `corresponds` —
  recursion through the pairing, acyclic), and a REALIZATION MAP (total over the design sort's
  non-scalar slots; each entry a PURE code-graph path, the same-named atom `:in :in` for identity
  realization, `nil` for declared-unrealized):
  `(correspond [Operation ?op Fn ?fn] [(named ?op ?n) (named ?fn ?n) (contains ?m ?op)
  (contains ?ns ?fn) (corresponds ?m ?ns)] {:signature nil :performs [:cat [:* :calls] :performs]
  :delegates [:cat :calls [:* [:cat [:not public] :calls]]]})` — `:signature nil` because `corresponds`
  on a `^:value` node is identity, so an entry would hold only where both strata wrote the malli form
  alike: signature agreement is a CONSTRAINT the law carries, not a path. The codomain restricts to Fn's public
  sub-sort through the `public` defrelation the `:delegates` entry names; `:delegates` routes delegation
  through non-public interior; `:performs` reaches effects to call-graph depth.
  `extraction/clojure/module.clj` holds the `Ns` codomain and the twin ROOT
  `(correspond [Module ?m Ns ?ns] [(named ?m ?mn) (named ?ns ?nn) [(name-match :qualified-suffix ?mn
  ?nn)]] {:child :child})`, using the configured `(name-match :qualified-suffix …)` predicate (canvas
  short-name is a separator-agnostic dotted suffix of the code ns); the Operation↦Fn pairing nests
  within it via the ambient `corresponds`.
  The declaration lowers EXCLUSIVELY to rules — a pairing rule feeding the open ambient `corresponds`,
  a compiler-minted `realized-<rel>` rule per entry, per-`^:value` reflexivity — definitional and
  conservative, no denials (THE TEST verdict: declarations → rules). A realization entry `R ↦ E` reads:
  an `R`-edge is realized by an `E`-path from the source's code witness to the target's code witness;
  a content-identified `^:value` node is its own witness, which is why entries never mention transport.
  Coverage over those rules is SIX LAWS (2026-08-29, +2 on 2026-08-31 — the declaration stays
  definitional; the laws are ordinary denials riding the CODOMAIN structures, since `correspond`
  has no law position; six of one shape across two files is close enough to a pattern that a law
  position on `correspond` is the next real change there):
  `:correspondence/module-unrealized` (a Module no namespace realizes — gated on an `Ns` existing),
  `:correspondence/operation-unrealized` (an Operation no function realizes — scoped to PAIRED
  modules, which is both its gate and what keeps one cause to one finding),
  `:correspondence/public-unaccounted` (a public Fn in an ADOPTED namespace no Operation models),
  `:correspondence/signature-disagrees` (a paired pair whose `:in`/`:out` differ — symmetric and
  POSITIONAL, through the `in-at` defrelation: `:in` carries `:rel/order`, and comparing the type
  SET could see neither a reordering nor an ARITY difference among same-typed params), and — since
  2026-08-31 — the two that make the `Module ↦ Ns` pairing ONE-TO-ONE:
  `:correspondence/module-ambiguous` (a Module two namespaces realize) and
  `:correspondence/namespace-ambiguous` (a namespace realizing two Modules). ⚠ Matching by NAME is
  what makes adoption cheap — no module names the namespace realizing it — and a name can match
  TWICE: `-` and `.` normalize alike, so nido's bb-task wrapper `tasks.nido-notion-views` answered
  to the design module `notion-views` exactly as `nido.notion.views` did. The four laws above then
  read a pairing that was no longer one, SILENTLY — a module counted as realized by somebody else's
  code, a namespace counted as ADOPTED so its unmodelled functions left public-unaccounted's view.
  The ambiguity was visible only as the correspondence card's `ambiguous:` count, which nothing
  gates on. Two laws, not one: a module matching twice is fixed by a name that picks one, a
  namespace matched twice by deciding which design boundary owns it, and each occurs alone.
  MULTI-ARITY needs no vocabulary of its own since 2026-08-29: a signature is ONE `Schema`
  (`Operation`/`Fn` both carry `:signature [:? Schema]` — NOT decomposed `:in`/`:out`, which was
  fukan restating the dialect's arrow at the vocab altitude), so malli's `[:function [:=> …]
  [:=> …]]` is simply a value that slot holds. The comparison lives in the DIALECT
  (`signature-differs` — arities matched by SHAPE, param names IGNORED, so a `[:catn …]` spec
  agrees with a `[:cat …]` annotation and no consumer needed migrating). ⚠ A DEFAULTS CHAIN is
  better modelled as one operation with `[:? T]` params than as N arities — `[:?]` describes the
  contract, `[:function …]` the implementation; 32 of nido's 35 multi-arity fns are chains. `(drift)`/`(encapsulation)`/`(type-drift)` are now
  PRINTERS over those keys, not second definitions. `public` appears in exactly two places — the
  `:delegates` realization path and the public-unaccounted law (policy) — never in match logic: an
  op realized by a private fn PAIRS, and realized-but-private is a future law's precise finding. The vocab laws reach shared vocab via datalog
  injection (no compile cycle, since the `fukan.common` index requires every element). A law that is a
  declaration's SLOT SEMANTICS rides the declaring structure itself: `Subsystem` carries the
  `:may-depend` conformance/acyclicity teeth **plus** the rehomed module-graph acyclicity +
  membership-totality demands (module-graph laws ride the clustering concept).

The type dialect and the extraction seam are NOT part of the code vocabulary — each is a
self-contained **plugin** in its own area (both realize a kernel plug-point; a plugin owns a
SPECIALIZED vocabulary + its mechanism together, not scattered into general vocab):
- `common/fukan/common/typing/malli.clj` (ns `fukan.common.typing.malli`) — the malli type DIALECT,
  one honest file: the whole dialect is malli top-to-bottom, so it lives under the malli name (not a
  generic `typing` layer — the neutral SPI is the kernel's `fukan.canvas.core.typing`). Three sections:
  the shape VOCABULARY (`Schema`/`SchemaChoice`/`SchemaField`/`ArrowShape` — malli modelled as content-deduped
  `^:value` structures — + the authoring readers), the runtime BRIDGES (`render`/`valid?`), and the
  dialect wiring. The HOOK side of the `typing` SPI; requiring it self-registers the full dialect at load.
  `common/fukan/common/typing/` is the dialect AREA (room for a sibling realization if one ever appears).
  **It reads ALL of malli (2026-11-19).** One table, `op-shapes`, holds malli's whole vocabulary by the
  SHAPE of what follows the head — a leaf, one child schema, several, keyed ENTRIES (`:map`'s unordered
  in `:field`; `:orn`/`:altn`/`:catn`/`:andn`/`:multi`'s ordered in `:entry`), literal VALUES
  (`:enum`, the comparators, a `:fn` body — all `SchemaChoice`s), an arrow (`:=>` with its guard, the
  flat `:->`) — so covering a schema is one line there and nothing anywhere else. The predicate schemas
  (`int?` …) are taken from the library itself. `test/fukan/common/typing/coverage_test.clj` enumerates
  malli's registries AT TEST TIME against `covers?`, so a builtin malli gains fails the build instead
  of reading as a reference to a type nobody modelled — which is what `:qualified-keyword` did, reported
  by `:typing/reference-unresolved`, and what started this. Rules that hold:
  - THE KEYWORD PARTITION: an unqualified keyword malli knows is that schema; any other bare keyword, a
    bare non-predicate symbol or a string is a reference by name; a QUALIFIED keyword is ALWAYS a
    reference by its whole name. That is safe because every type malli registers by default is
    unqualified (a test holds it; the one exception, `:malli.core/schema`, is only ever a form's head).
    ⚠ The opt-in `malli.experimental.time` types (`:time/instant` …) ARE qualified, so they read as
    references — deliberately: the namespace is the domain's, and guessing would break the one way.
  - WHAT IS NOT A CHILD SCHEMA IS STORED AS TEXT, opaque but faithful: property maps (`:min`/`:max`
    stay integer leaves, a map entry's `:optional` a boolean; the rest is one `:props` leaf in a
    canonical key order), literal values, a `(fn …)` body, a local `:registry`. Part of identity,
    rendered back as written — a `#(…)` as the `(fn* [p1__#] …)` a reader makes of it, without the
    number the reader took from its process-wide counter (`fukan.common.generated-names`). ⚠ So a documentation property (`:title`) written on one side of a
    signature and not the other is a disagreement — properties are not ignored the way parameter names are.
  - WHAT IS NOT DATA IS REFUSED, never guessed: a function OBJECT, a computed schema
    (`(mu/dissoc Claim :held)`). The extractor marks `:signature-unread`; an authored instance throws.
  - A name bound by a local `:registry` is a LOCAL reference (kind `local`), not held to resolve.
  - `schema-part` is what a schema is made of whatever slot the part sits in (child, entry, parameter,
    result); walk with `schema-part+`, not `of+`, which stops at a map.
  - `render` returns the form it was given except for the normalisations its docstring lists (a
    reference as a keyword, map fields in key order, an arrow's input as `[:cat …]`, …) — each the
    same schema in malli; the coverage test checks the rendering is still valid malli and a fixpoint.
  - ⚠ A predicate carrying properties directly AS A SLOT'S VALUE (`{:shape [int? {:min 1}]}`) is taken
    by the instance syntax for a `[label target]` pair and fails to read; nested anywhere it is fine.
- `common/fukan/common/extraction/` (ns `fukan.common.extraction.*`) — the Clojure EXTRACTION SEAM: `core.clj`
  (orchestration: clj-kondo `analyze` + `op-eid`, calling each element's builder) +
  `clojure/{effect,module,operation}.clj` (the per-element extraction builders). Mints no structures;
  the HOOK for the extraction plug-point; the composition root registers `extract-roots`.

- `common/fukan/common/extraction/resource.clj` (ns `fukan.common.extraction.resource`) — the RESOURCE
  PRODUCER: what a running system makes once and hands on, read out of a project's source as FORMS.
  A project defines one with `(Resource Database "doc" {:schema … :start 'ns/fn :stop 'ns/fn})` from
  `fukan.resource`, a library of one namespace under `resource/` (its own `deps.edn`, so a project
  takes it with `:deps/root "resource"`; it needs Malli and nothing of fukan, since it runs in the
  project's production). The canvas names the SAME var under an area's `:resources`, which is why the
  producer keys an instance `ns/Name`. What a resource needs, whose it is and what it lends are read
  off signatures, never declared. A signature names a type by its simple name, so two resources may
  not share one (`:resource/one-name-for-two`).
  The library's second namespace, `fukan.system`, is a running system. `(system/register db/Database)`
  defines `Database` where it stands as the same resource, and a namespace of such forms is one
  `Registry`: what the system hands out, for code with no edge to the area that defines it.
  `system/part` takes a resource out of a running system, and a namespace that names it is one
  `Unpacking`. `system/component` says how one is started, and where its settings come from.
  `:resources` is a slot of `Area` (`vocab/code/region.clj`), which `Region` and the parts are `(sub Area)`
  of. A project's own kind of area takes it the same way.
  The laws are in `common/fukan/common/vocab/code/part.clj`. `owns-resource` and `uses-resource` are
  OPEN genera: a project whose code does not hand everything on yet adds its own reading of who has
  what as `(:sub :uses-resource)`, beside the design and not in it.
- `common/fukan/common/extraction/lexicon.clj` (ns `fukan.common.extraction.lexicon`) — the LEXICON
  PRODUCER: a project's DOMAIN vocabulary read out of its source. Lexicon is a library a project
  declares its domain in (shapes as Malli maps with `:lexicon/*` properties; VIEWS, the
  attributes one use requires). The producer reads those declarations AS FORMS — nothing of the
  adopter's is loaded — into fact sorts: `Entity` (`:attribute`, and `:part` for the entities it
  contains), `Value` (a shape with no identity), `Attribute` (`:kind` stored/ref/many/derived,
  `:refers-to`, `:embeds` the value shapes its schema nests), `View` (`:selects`, `:declared-in`
  an `Ns` — or, for a view a classpath library declares, its `Vocabulary`, since the library's
  code is not extracted and no namespace node exists for it), `ViewUse`, and `Vocabulary`
  (`:declares-shape`, `:draws-on`; see SEVERAL VOCABULARIES below). Facts only, no laws of its own (THE TEST: a model producer adds facts).
  The derived relations `entity-references`/`view-reads`/`ns-reads`/`word-of`/`speaks` and the
  readings `domain-map`/`context-map`/`attribute-readers`/`languages`/`translators` are its
  consumers. ⚠ NOTHING IS CONFIGURED
  (since 2026-11-19; `*sources*` is gone): there is ONE way to declare a vocabulary —
  `(lexicon.core/vocabulary [Shape …] {:name … :uses […]}?)` over a literal vector — and ONE way to name a view —
  `(lexicon.core/views vocab {:checkout/receipt [selection] …})` over a literal map — and both
  are calls of the library, recognised through the file's `ns` form. A project wrapping the
  library in makers of its own is read as declaring NOTHING: that is its porting distance, not
  a case to accommodate (the configured reading existed to fit one adopter's closure). What it
  recognises but cannot read as a literal THROWS. ⚠ An attribute's use is read from a declared
  VIEW and nowhere else: matching vocabulary keywords across a codebase was measured on brian
  and is wrong (1,234 of 1,977 mentions sat in namespaces that never use Lexicon). The
  composition root merges its roots with the Clojure extractor's, each under its own PLANE
  label (`"code"`, `"domain"` — see BRIDGES AND PLANES below). The explorer draws the domain plane in a view
  that names it (`plane=domain`).

**THE ONE WAY, AND ITS REFERENCE (`reference/shop`, 2026-11-19).** One expression language for
the shapes that flow through a system, used at three altitudes: the domain declares it
(Lexicon), a design `Operation`'s `:signature` is written in it, and so is the code's. EVERY
name in a signature is a QUALIFIED KEYWORD, and the keyword is the whole identity: an
ATTRIBUTE where one value passes (`:order/id` — its namespace is its entity or value shape), a
VIEW where a shape does (`:checkout/receipt` — its namespace is the use taking it, never a
shape's; Lexicon refuses that). `[:=> [:cat :order/id] :checkout/receipt]` is pure data: the
design writes it without requiring any code, the code writes it inline (`mx/defn`), Malli
resolves it at runtime through `lexicon/registry`, and the ordinary
`:correspondence/signature-disagrees` law compares the two with no law of the domain's own.
`reference/shop` is that, whole and small: a real project (own `deps.edn`; `clojure -M:test`
runs it with every signature enforced, `clojure -M:fukan -m fukan.cli check --src src
--spec-dirs design` checks it with no configuration), and `fukan.reference-shop-test` holds
that fukan finds nothing wrong in it and that the green is not vacuous. ⚠ THE STANDING STEER
(user, 2026-11-19): establish one thought-out way and PORT projects to it; do not grow fukan to
make an adopter's existing structures sort-of work. An adopter's findings are its porting
distance. (The proposal this refused: treating any `(def Foo [:map …])` as a named type so
brian's 529 unresolved names would resolve.) What made it work, and what is still open:
- A type-reference resolves to a `NamedType` — a GENUS in the dialect (`typing/malli.clj`), no
  slots, no instances. `Kind` is a species; so are the Lexicon producer's `View` and `Attribute`.
  The dialect never learns which sorts those are, so the code grammar takes no dependency on
  Lexicon: the producer depends on the dialect. `names-type` is the general resolution,
  `names-kind` the same narrowed to Kinds. ⚠ `Kind` is left to SHRINK as the Lexicon story is
  worked out — it may disappear or find a genuine place (a shape that is no part of the domain:
  a db handle); do not grow it, and do not remove it either.
- SHORT-NAME RESOLUTION IS GONE for views: a view used to be named by the var holding it, which
  means something only where the var is in scope — a design cannot require the code, so two
  views called `Summary` were one name. A view with no name (`lexicon.core/view` held in a var)
  is not in the model. A VALUE SHAPE needs no name of its own in a signature: it passes under
  the attribute embedding it (`:customer/address`) or a view rooted at it.
- The dialect tells `signature-in` from `signature-out`; the producer's `speaks-of`,
  `takes-attribute`, `gives-attribute` and `hands-to` read a signature in the domain's terms, for
  an Operation and a function alike. ⚠ A shipped relation name is GLOBAL: the first spelling,
  `:takes`/`:gives`, collided with a consumer's slot of that name and threw at registration.
- WHAT A FUNCTION ACTUALLY READS is a third thing, beside where a view is declared and what a
  signature says: the producer emits a `ViewUse` per function mentioning a view's NAME in its
  BODY (a name in the attribute map, the parameters or an inline `:-` is the signature
  speaking, and is not a use). A view's name is no key of any data, which is why a mention of
  it can be read where an attribute's cannot. `fn-uses` → `fn-reads` → `reaches-entity` (itself,
  or through what it calls) is a function's FOOTPRINT; `lx/footprint` reads it by namespace, and
  `lx/unread-claims` lists functions whose signature gives an attribute of an entity they
  neither reach nor are handed anything of. Readings, not laws.
  ⚠ `reaches-entity`'s step body LEADS WITH THE RECURSIVE CALL — walking callers backward from
  the few functions that read anything: 0.2s on brian. Written forward (`calls+` then
  `fn-reads`) it closed the whole call graph first: 17s for the same rows. ⚠ A `ViewUse` holds
  its function by namespace + NAME, not by reference: what source calls a function need not be
  one in the model.
- INLINE SIGNATURES: a `malli.experimental/defn` writes its signature inline (`x :- T`), and
  the extractor reads it off the function's own form into the arrow the same function would
  carry on `:malli/schema` (`clojure/operation.clj` `inline-signature`; an explicit
  `:malli/schema` wins; annotating nothing is no signature). ⚠⚠ Before this such a function was
  not merely unsigned, it was ABSENT: clj-kondo reports no var for a macro it does not know,
  and when told (`:lint-as`, which the extractor passes itself) it reports `:defined-by
  schema.core/defn`, which `fn-defining` did not hold. ⚠ An annotation is an EXPRESSION and a
  static read takes only the ones that are data: `(mu/dissoc Claim :held)` is not stored and
  not guessed — the function is marked `:signature-unread`. (Every malli schema type that is
  WRITTEN is read since 2026-11-19; what stays unread is what is computed.) That holds for
  `:malli/schema` too, which used to THROW. In the one way no signature is an expression:
  every name is a keyword.
- THE WORDS ARE INSTALLED BY LEXICON (`lexicon.install`, its second namespace): Malli builds a
  function schema when the function is DEFINED, so the words must be in Malli's default
  registry by then. `(install/vocabulary! …)` where the vocabulary is declared,
  `(install/views! (lexicon/views …))` before a namespace's first function; `lexicon.core`
  stays pure and the producer still recognises its calls inside those.
- `speaks-of` follows every part of a schema — a map's fields and an `:orn` branch as much as a
  collection's element — through the dialect's `schema-part` (2026-11-19).
- THE DOMAIN OVER A VOCABULARY (`common/fukan/common/extraction/lexicon/domain.clj`): a
  `lexicon.core/domain` call read from source — lifecycles (`State`, `Edge`), queries, requirements,
  actions, consequences, obligations, invariants, actors, scenarios — with verdict's static checks as
  laws; and `lexicon/decider.clj`, the `defmethod` that carries out the command an action `:enacts`,
  what it emits and writes, and where the domain places its attributes in the state.
- SEVERAL VOCABULARIES (2026-11-19): a vocabulary is the language of ONE domain, and a system
  speaks several. Request handling is one in its own right, not plumbing; `reference/web` is
  that, as a library shared between systems, with its longer namespaces (`:web.request/path`).
  `(lexicon.core/vocabulary [Shape …] {:name :shop :uses [web/vocabulary]})` is read as a
  `Vocabulary` fact: `:declares-shape` holds the shapes it lists, `:draws-on` the vocabularies it
  uses. ⚠ A NAME HAS ONE OWNER: the producer THROWS, naming both declarations, when two
  vocabularies declare a shape of one name (the SAME var listed twice included) or share a
  vocabulary name. It never merges. A used vocabulary is followed to a fixpoint, and when it is
  not under the source paths it is found on the CLASSPATH and read as forms. Only its WORDS
  enter the model: its shapes and the views declared in its own file — every vocabulary and view
  that FILE declares, the used one or not, since a view there may be of any of them. A view NAME
  has one owner as well: two declarations of one view keyword throw. Its code does not, since
  `--src` is the project's own. REFERENCES FIRST: one vocabulary names another's entity by its
  one name. Aliases are deferred, `owl:sameAs` is ruled out (that is a `correspond`). The cost
  is stated in the reference: web cannot say whose a session is, so the shop's `Login` holds
  both references. `word-of`/`speaks` (a signature takes or gives an attribute of a shape a
  vocabulary declares) feed two READINGS, `lx/languages` (namespace → vocabularies) and
  `lx/translators` (functions speaking more than one). No law says which module may speak
  which vocabulary.
- HOW MUCH OF A VOCABULARY IS SPOKEN (2026-12-12): the signature law sees code saying a word the
  vocabulary lacks; `lx/coverage` sees the other direction — per vocabulary and shape, each
  attribute's kind, how many signatures (Operation or Fn) take and give it, how many views select
  it, the namespaces whose functions speak it, and `:spoken?`; `lx/unspoken` is its gaps as
  `[vocabulary shape attribute]`. A READING, never a law: a vocabulary may declare ahead of the
  code. Spoken means NAMED, or THROUGH EMBEDDING: a value shape passes whole under the attribute
  embedding it, so a spoken attribute speaks every attribute of the shapes it embeds,
  transitively; such a row carries `:through` (the embedding attributes) beside its direct
  counts, and `:through` counts them per shape and vocabulary. ⚠ Read POSITIVELY: three queries gather what is taken, given and selected, and
  the unspoken set is a Clojure set difference; `(not (takes-attribute …))` would evaluate the
  whole `speaks-of` recursion for every attribute in the model (the negation ⚠ above).
  `lx/vocabularies` is each vocabulary's shapes (entity or value) and what it draws on.
- THE `domain` VERB answers every reading above to a program that holds no REPL (a dashboard's
  domain page): `fukan.cli domain --src src[,path…] [--spec-dirs canvas] [--format edn|text]`.
  Sets print as sorted vectors and maps sorted, so one tree prints one text. Exit 0 whatever it
  finds; a project declaring no vocabulary answers the same keys empty; a `--src` naming nothing
  that exists is 2. `pipeline/build-model` (and `extract-facts`) take a vector of paths for it,
  and say so in their signatures.
- ⚠ Not yet: nothing checks a view's namespace against the Module declaring it, nor a design
  Operation's claim against its function's footprint; brian and nido are not ported.

**BRIDGES AND PLANES (2026-11-17).** A correspondence is a statement about two PLANES of the one
graph, and nothing in its lowering is about code: a pairing rule over two sort tags, a
`realized-<rel>` rule conjugating a path on the far plane by the pairing, identity on shared
values. What WAS bound to design↔code was that there was one of it. ⚠ Demonstrated before the
fix: a second, unnamed bridge pairing a Module with a Lexicon entity of the same name made
`:correspondence/module-unrealized` go SILENT for a Module no namespace realizes — every law
reading the ambient `corresponds` read the other bridge's pairs too. So:
- `(correspond :bridge-name [A ?a B ?b] match map)` — a leading keyword names the BRIDGE the
  correspondence is a component of. A bridge is one map between two planes; its components (one
  per sort) pair and realize through EACH OTHER (Module ↦ Ns and Operation ↦ Fn are two components
  of one bridge, which is why the index is the bridge and not the declaration). It lowers to
  `corresponds-<bridge>` / `realized-<bridge>-<rel>`, and a `corresponds` in its match body means
  its own. UNNAMED is the ambient bridge, lowering exactly as before — design↔code is still that
  one, and the six laws are bound to it by reading the unnamed relation, nothing more.
  `structure/pairing-relation` gives a bridge's pairing symbol; the correspondence card and
  print-dual read each bridge through its own.
- A SLOT IS THE ATTRIBUTE OF THE STRUCTURE THAT DECLARES IT (`core/attribute.clj`, doc/STACK.md §10).
  Authored and digested short (`:val/at`), stored as `:fukan.fabric.ledger.Evidence/at`, an inherited
  slot under its genus; `attribute/stored-name` is the one place that name is made, and `entity` answers
  the short names. In a law, a relation or a `q`, `[?x :val/slot ?v]` needs the body to say what `?x` is,
  `(is ?x Sort)` or `[?x :structure/of Sort]`: only a declaration's own SUBJECT may go
  unsaid, the first offender of a law that is not `:global` and the `?e` of an `:eq` body. Any other
  variable is refused at declaration, also where the law's own structure declares a slot of that name;
  a law's `:rules` say it of every variable, and a relation clause (`(prefix ?b ?px)`) does not say it.
  Never resolved by the name being unique. `:val/extracted` and `:val/plane` are the kernel's own stamps, nobody's slot.
- A PRODUCED node carries its plane as a label (`:val/plane`, read by the substrate rule
  `(plane ?n ?p)`). The build stamps whatever label facts arrive under — the facts map takes
  `:planes {label roots}` beside the unlabelled `:roots` — and the kernel names none; the
  composition root names `"code"` and `"domain"`. `(fact ?n)` still means produced-not-authored,
  on any plane; an authored node has no plane label and `(design ?n)` is unchanged.

`src/fukan/canvas/core/reflect.clj` (ns `fukan.canvas.core.reflect`) — GRAMMAR REFLECTION, kernel-native
**CORE machinery** (NOT the reusable `fukan.common` vocab): `reflect`/`with-grammar` reifies the registry
→ model db (every defstructure → a `Structure` node, slots as `:slot/<card>` edges, laws as `:val/form`
payload nodes, one `Vocabulary` per ns). It is grammar-AGNOSTIC (reifies whatever registry exists) and
the build ALWAYS runs it, so it belongs with the machinery, beside the act grammar in `core/lens.clj`.
The runtime never consults the reflected nodes — they exist only so the grammar is viewable as data (the
print-dual, `unused-structures`). The meta-grammar it mints — `Structure`/`Law`/`Vocabulary`/`Relation`/
`Correspondence` — is the tool's own vocabulary for describing grammars and bridge
presentations (same category as the act grammar), hence core. A `(correspond …)` reflects as a
`Correspondence` node with `:from`/`:to` edges to its design and codomain `Structure`s plus the pairing
`:val/match` and realization `:val/map` as scalar payloads; a derived
defrelation carries its rule body on its `Relation` node; and a `Vocabulary` is a presentation fragment —
its owned declarations plus DERIVED `:imports` edges (slot targets, law
rule-calls, (:sub …) genera — entailed from use, never authored). The reflection
ns-closure additionally follows each correspondence's codomain through the registry, so an imported
vocabulary reflects even with zero instances.
It reaches the type dialect only through the neutral SPI (`core/typing`), so it depends on no concrete
dialect (the composition root wires that). `doc/THEORY.md` names the theoretical frame all of this
instantiates (one deductive presentation over a finite relational model).

(The Lens-act `Coverage` law that a projection's focus once needed was DISSOLVED 2026-06-29: a
projection now carries its focus ITSELF — an inline `:select`, a named `Lens` only when a focus is
genuinely shared, none = the whole model — so the guarantee (a reading's selection cannot drift from
the reading) is structural, not a law.)

**The `canvas/principles/` layer was CUT (2026-07-13)** to focus scope on vocab-building +
verifiable models before re-widening ambition. Its genuine principle content (parse-don't-validate
TrustBoundary + totality, declared-effects/deep-modules/operation-surface demands and the
Boundary/Depth/latent-boundaries readings) is gone (git history preserves it); the foundation it had
bundled was kept — the two module-graph enforcement laws rehomed onto `Subsystem`, the correspondence
call-readers onto `operation.clj` (with the rest of Operation's correspondence), the
effect-correspondence reader onto `effect.clj`.

`Band` is `Subsystem`'s sibling and the difference is the EVIDENCE: a Subsystem clusters authored
Modules and checks `:may-depend` against `module-depends` (built from authored `:delegates`, so it
says nothing until a region is modelled op by op); a Band claims namespaces by NAME PREFIX and checks
the same declaration against `ns-depends`, which extraction produces the moment it runs. That makes a
large existing codebase declarable in an afternoon instead of an adoption project. Membership is
DERIVED, never authored — a namespace's band is readable from its own name and cannot drift from the
tree. Its coverage law ("every namespace belongs to a band") is GATED on at least one Band existing,
and the gate is what the rule MEANS rather than politeness to non-adopters: a project declaring no
bands asserts no partition, while one declaring a band asserts a partition, and a partition with a
hole in it is exactly the blindness the law exists to close (an unbanded package is an offender
NOWHERE — the cross-band law needs both ends banded before it fires).

`Stratum` is the third grouping, and the one on the VERTICAL axis: a level in the sense of stratified
design, the authored Modules (`:provided-by`) whose vocabulary the strata resting on it (`:rests-on`)
are written in. It takes Band's evidence (`ns-depends`, reached through the `Module ↦ Ns` pairing) and
Subsystem's authored membership, but it RELATES its Modules rather than owning them, so it never
competes with a Module's home. Two choices are the point of it: only a DIRECT `:rests-on` edge licenses
a dependency, so reaching past a level is declared or it is a violation; and there is NO coverage law,
because a stratum is declared where someone has read an area's levels — a module in no stratum is
unread, not wrong.

The grouping ladder is a TREE, not a chain: `Grouping` (bare membership, `:child [:* Any]`) is
refined by two siblings that narrow the member sort — `Module` (a code namespace: a Grouping over
code elements, `:child [:* Operation Kind Module]` — the union is the membership constraint, its
generated target-type law the teeth) and `Subsystem` (a cluster of modules realizing a capability,
`:child [:* Module]`, with a declared `:may-depend` DAG it enforces ITSELF — conformance +
acyclicity are its slot-semantics laws — against the extracted code graph). There is **no convenience umbrella** — Clojure can't re-export the generated
instance-constructor macros, so consumers `require` the specific elements they use; structure
tags are verbose (`:fukan.common.vocab.code.operation/Operation`). Grow this vocab **only under
concrete design pressure** — never a methodology/middle layer designed abstractly ahead of real
cases. Methodology-shaped vocab (DDD/Wlaschin/APoSD idioms) is welcome once a concrete case
presses it out.

A `defstructure` is a composition of **slots** plus **laws**:

- Slots are ONE map of `rel → type-expr`; cardinality is a quantifier: a bare target
  is one (`:reads Model`), `[:? T]` optional, `[:* T]` zero+ ordered, `[:+ T]` one+
  ordered, `[:set T]` unordered (no `:rel/order`; order and duplicate targets are
  excluded from value identity). A scalar target — a bare malli keyword
  (`:string`/`:int`/`:boolean`) — stores a leaf value with an auto-generated
  type-check law; any other
  vector (`[:enum "a" "b"]`, `[:int {:min 1}]`) is a REFINED scalar: the core stores
  the type form verbatim and the generated law checks values through the registered
  type dialect (`fukan.canvas.core.typing`, the kernel's third plug-point;
  `fukan.common.typing.malli` registers `:valid?` at load). Never hand-write a membership/range law.
- Slot options ride the props position: `[:? {:payload :q} :string]` (`:payload` =
  a companion code-form stored as a sibling `:val/` datom); for cardinality one,
  lead with the props map: `[{:payload :q} :string]`. `{:form true}` stores the scalar
  value itself as declaration-position code data, authored unquoted. `(reader f)` expands authoring
  data-literals (e.g. the malli dialect's Schema expands native malli forms); a
  vocabulary-local inline `(syntax f)` hook (map → map) rewrites an instance's slots map before
  parsing. `f` is a NAMED function in both: the declaration holds its qualified symbol, resolved when
  called, so one written in place is refused. ⚠ ONE vocab element uses it — `Kind`, whose body IS its shape, so `(Kind Relation [:map …])`
  authors positionally. The code `Operation` used to, to rewrite `:signature` into `:in`/`:out`, and
  deleting that decomposition is what made multi-arity free. Reach for the hook when a slots map
  genuinely cannot be authored directly, not to restate a plug-in's own vocabulary at the vocab
  altitude.
- INSTANCES mirror defstructure position-for-position: `(Structure name "doc"?
  {slot → value}? nested…)` — a top-level def-emitting form (the symbol is the var
  AND the entity name; `^{:name "…"}` metadata overrides, e.g. a name the var can't
  carry). One map of `slot → value`: a plural slot takes a VECTOR of targets
  (authoring order = `:rel/order`; the bracket mirrors the quantifier), a labelled
  target is a `[label target]` pair, a payload slot takes `[value payload]`, reader
  literals pass as values. ⚠ The label pair is NOT looked for in the authored value of a slot a
  READER reads (a `Schema` slot): that value is the dialect's whole, since a dialect's forms need
  not avoid the kernel's shorthand — malli's `[int? {:min 1}]` has exactly its shape, and before
  2026-11-19 was taken apart (and `[Foo Bar]` silently read as `Bar` labelled `Foo`). Labels on
  such targets are the reader's to give, in the clauses it emits (`[:catn [x T]]`). Entity instances always require the symbol; only
  `^:value` structures are anonymous expressions. ⚠ TWO INSTANCES MAY NOT SHARE A SYMBOL in one
  namespace — the symbol IS the var, so a second `def` replaces the first while the first's
  container keeps the VAR and ends up owning the second's node. Silently: one operation where two
  were authored, surfacing (if at all) as a correspondence disagreement several laws from its
  cause. `expand-instance` REFUSES it since 2026-08-31 — across forms by the line recorded on the
  var (a re-load re-defines at the same line, which is what tells a re-load from a second
  instance), within one form by checking its own symbols. Two same-NAMED instances under different
  symbols stay legal (`^{:name "…"}`); it is the VAR that must be unique. Nested member instances trail where
  defstructure's laws sit and route by target-type into the container's slots.
- `^:value` structures are content-deduped, inline-anonymous nodes (structurally
  equal values collapse to one node) — used for nameless compound data.
- `(sub Genus)` declares that a sort is a KIND OF another — it inherits the genus's slots,
  answers the genus's membership rule, and may add slots and laws of its own, so a shared property
  is declared once on the genus and restated by no species. Membership is answered by RULE, not by
  identity: a species' instance carries exactly ONE stored tag, its own, and the genus's kind rule
  gains one body per species. What a species may declare follows from its own membership — with the
  tag stored on its instances (the default) it is an ordinary sort that happens to be a species,
  authorable and law-generating; with `(eq …)` beside it its members are whatever its rule
  derives AMONG THE ONES THE GENUS ALREADY ADMITS (the body is conjoined with the genus's stored
  tags, so a derived species cannot conjure members the genus would not otherwise hold), and it
  declares laws and no slots. Restating a genus's slot is refused, as is a chain that closes on
  itself. ⚠ Scoping by rule costs one scan of the string bucket PER SPECIES until `t_str` carries an
  `(a, v)` index — correctness is unaffected, latency is linear in the species count.
- `(law "desc" {:key :ns/name :offenders [?x] :where […] :rules […]? :scope …?})` is a datalog
  constraint — ONE unquoted map, the same declaration cell as everything else (datalog in a
  declaration form is data by position, never quoted; quotes belong to evaluated contexts —
  the REPL, `q`. The old kwargs body throws). `:scope :global` opts a law out of
  self-scoping. The recurring shapes have COMBINATORS —
  `(law "desc" (matched-by R :from S? :when {k v}? :scope T?) {:key :ns/name})`, `(has R :when …?)`,
  `(has-any R1 R2 …)`, `(target R {k v})`, `(at-most-one R)` — which expand to
  datalog emitting `not-join` directly (the Cozo query compiler lowers stratified
  negation correctly, so the combinators need no negation-routing dance; never
  hand-write these shapes). `(structure/check db)` runs every law → violations.
- A LAW'S IDENTITY IS ITS `:key` (2026-12-19, STACK.md §10). The key is REQUIRED, a keyword, and
  names one law across the whole registry: `register-structure!` refuses a law without one and a
  key another law holds (its own structure's or any other's; a re-registration of the same tag is
  a reload, not a conflict). The reflected Law's id is `<structure id>#law/<key without its colon>`
  (`:fukan.fabric.justification/Justification#law/fabric/support-cyclic`), its `:law` edge
  `<structure id>|law|<key>`, and the Law node carries the key as `:val/key`. So adding, removing
  or reordering a structure's laws renames none of them, and whatever traces or cites a law by id
  (the fabric's evidence traces, a consumer's digests) keeps it. The print-dual renders each law
  with its key, in key order — authored position is no part of a law.
- `(is ?x Sort)` pins a clause's sort NS-PRECISELY — the precise dual of the bare kind-rule
  call: the sort symbol resolves at DECLARATION time through the declaring ns (requires-based,
  like an instance reference; a law may name the structure being defined; `::Sort` for a
  same-ns forward reference; the full tag keyword where a require would cycle — resolution
  rides the acyclic ns graph), and the DECLARATION ALGEBRA lowers the resolved tag
  (`structure/pin-clause`, the one answer the query compiler, the law engine's scope clause and the
  generated target checks all ask): a `:structure/of` triple for a sort whose instances all carry
  its tag, its ns-precise kind-rule call for a genus or a derived sort, whose instances do not. The
  bare rule call `(Sort ?x)` stays the deliberate CO-LOAD UNION (any same-short-named sort). Never
  hand-write a `[?x :structure/of <qualified-tag>]` guard in vocab laws/defrelations.
  Evaluated contexts (REPL `focus`, `q`) pass the qualified tag — a bare symbol resolves only
  in declaration forms. SPELLING converges to the most-resolved reader form available:
  `::Sort` same-ns, `::alias/Sort` through an existing ns alias; a FULL tag keyword is
  reserved for — and signals — a namespace deliberately NOT required at that site (kind.clj's
  require-cycle, the architecture print-dual's data-only vocab coupling).
- Correspondence is a CROSS-TAG BRIDGE PRESENTATION, declared EXTERNALLY via
  `(correspond [Design ?d Fact ?f] match realization-map)` (both concepts' own `defstructure`s stay
  pure identity — there is no inline correspondence form). The HEAD is the correspondence's identity
  (design sort first); the MATCH body is flat identity logic (ordinary Datalog, may reference the
  ambient `corresponds` — recursion through the pairing, acyclic); the REALIZATION MAP is TOTAL over
  the design sort's non-scalar slots, each entry a PURE code-graph path (the same-named atom `:in :in`
  is identity realization, `nil` is declared-unrealized). `Fact` is the CODOMAIN — a real `defstructure`
  whose slots are the extracted constructs (design `Operation` ↦ Clojure `Fn`; design `Module` ↦ `Ns`);
  the two strata are DISTINCT tags. The whole declaration lowers EXCLUSIVELY to rules (a pairing rule
  feeding the open ambient `corresponds`, a compiler-minted `realized-<rel>` per entry, per-`^:value`
  reflexivity) — definitional, conservative, no denials of its own. Coverage is enforced by ORDINARY
  laws riding the codomain structures, not by anything the declaration generates; no author-installed
  comparator or bridge callback exists. Registration keys by the sort pair (cross-ns
  collision throws; multiple correspondences per design sort are allowed).

The current catalog is the source — or just run `(grammar)` in the REPL: the
print-dual renders every vocabulary live. The files are under `common/fukan/common/vocab/**`.

A `defrelation` (in `core/structure.clj`, sibling of `defstructure`) declares a RELATION as an
ELEMENT — the relation itself, not a slot that happens to use it. Three forms, ONE construct
(since 2026-07-20 the `{:isa …}`/`{:transitive true}` character map and `defrelation-coproduct`
are RETIRED — an inclusion states its included relation, a direction, and a regular-relation
expression E over the same path language a correspondence realization entry (`rel → E`) draws on):

- **Bare** — `(defrelation :contains "doc")` — an OPEN primitive relation / genus: claims the name
  (global presentation identity), reflects, owns the doc; its edges come from slots of that name or from
  other relations' inclusions into it. **The kernel names no relation of its own:** the `contains`
  genus and the by-name `within` are vocab elements (both `vocab/grouping`).
- **Inclusion** — `(defrelation :child "doc" (:sub :contains))` — the relation stated as an
  inclusion, lowered GENERATIVELY to a rule: `(:sub atom)` — the included relation accumulates this
  one's edges (the old `:isa`); `(:sup E)` adds E to an OPEN head; `(:eq E)` defines a CLOSED head
  and rejects any additional contributor. E is an atom / `[:alt …]` (one rule per alternative —
  the old coproduct) / a regular path over atoms (`:cat`/`:+`/`:*`/`:?`), with two zero-width steps:
  `[:not pred]` filters the current position (may not end a path) and `[:inv r]` takes an inverse hop.
  Compound closure (`[:* C]`/`[:+ C]` over a compound `C`) is legal INSIDE a correspondence realization
  entry — it mints an auxiliary recursive rule automatically — but an inline `(path …)` context still
  rejects it.
- **Derived** — `(defrelation :module-depends "doc" [?m ?n] […])` — a named custom-bodied datalog
  CLOSED rule (head + bodies, unquoted — declaration forms never quote) for anything beyond the fragment;
  multiple bodies = recursion (base + step); other declarations may not feed its head. Prefer non-recursive: the rule pays the fixpoint on
  every check.

**Closures are the COMPILER's, not declarations:** `terms-of` emits every binary relation's `R+`
unconditionally, and per-query rule injection is reachability-scoped, so a query pays for a closure
only when it references it. Nothing declares `:transitive` anywhere — not elements, not slots.

A relation's tag is UNQUALIFIED (`:contains`) because its rule name is global — so the NAME is
global presentation identity: a second vocabulary re-declaring it THROWS at registration (the registry records
the declaring `:ns`; before 2026-07-20 this collision was silent replace-on-register). Anything
scoping by tag namespace falls back to that `:ns` (as the declarations golden does). `:delegates`/
`:calls` are still slot-only (not elements) — they belong to no declaring fragment, visible in reflection as
unowned `Relation` nodes. ⚠ REPL: MOVING a defrelation to another ns trips the collision guard on
`(refresh)` (the defonce registry keeps the old entry) — restart the REPL, like a removed defmethod.

## The fukan.fabric tier — liveness on three levels

A second shipped tier beside `fukan.common`, at `fabric/fukan/fabric/**` (root `fabric/`, a base
`:path`), loaded by REQUIRE of its index ns `fukan.fabric` — never by discovery, and never by the
kernel: `fukan.cli` resolves it only when the `liveness` verb runs. It depends on the kernel and on
`fukan.common.vocab.grouping` and `fukan.common.vocab.role`, nothing else. Its namespaces are in
different layers (`canvas/architecture/layers.clj`): the statements declare, `selection` evaluates a
declared selection and `ledger` holds evaluations, `facts` reads the world, and `calculus` and
`liveness` reason.

- `level.clj` — `Level` (one ladder of exactly three; `:produced-on` names the plane whose produced
  nodes sit on that rung — not `:plane`, which is the kernel's produced-plane attribute),
  `fabric-level-of`, `fabric-top-level`, and the level-shape laws. An element no level names
  (neither a `:member` nor on a `:produced-on` plane) is at the level of a member that `contains+`
  it, so a level lists wholes and their parts follow.
- `produced.clj` — `Produced {:id}`: an authored mention of a produced node by identity string, so a
  claim can read code without a dangling ref when the model is built without `--src`.
- `claim.clj` — `Claim` (`:owner`, `:reads`, `:kind`, `:source`, `:perspective`), L9 footprint, and the OPEN heads
  `fabric-computed-holds` / `fabric-computed-fails` a vocabulary feeds (`(defrelation :x "…"
  (:sub :fabric-computed-holds) [?c ?c] […])`, a kernel form: a derived relation feeding an open head). Each head has a floor
  contribution deriving nothing, so it exists to the engine before anyone feeds it.
  ⚠ OWNERSHIP IS NOT STRUCTURE. A unit (`fabric-unit`: it owns a claim or an obligation) answers
  for things; it is not a boundary, and it is not what gives an element an interior: CONTAINMENT
  ALONE does. Any element's interior (`fabric-inside`) runs down `contains` and
  stops only at a DECLARED boundary — the open head `fabric-boundary` (`[?x ?x]`, fed like
  `computed-holds`, floored). So an element that acquires a claim stays inside its container, and
  the container's claims about it still answer L9. Until 2026-12 the interior stopped at every
  unit, which made owning a claim change structure; measured on nido, removing that changed no
  check, no L9 row and no liveness status.
  ⚠ INTERIORS ARE PERSPECTIVE-RELATIVE. X can be inside Y from one perspective and stand alone
  from another. A PERSPECTIVE is any element — no sort marks one; it is one because a claim or a
  justification is read from it (`:perspective`) or a boundary is declared from it.
  `fabric-boundary-from ?x ?p` (open, floored, fed like `fabric-boundary`) declares "X stands alone
  from P"; `fabric-inside-from ?x ?u ?p` / `fabric-in-interior-from` stop at it and at every
  perspective-free boundary, which is a boundary from every perspective. `:perspective` is PLURAL
  (`[:* Any]`) on a claim and a justification, and composes: one read from several must hold from
  EACH. L9 checks a claim against its owner's interior from each of its perspectives, where an
  assumption from that perspective answers (`fabric-assumed-about-from`); a claim with none reads
  the perspective-free interior, which a perspectival boundary never stops, and only the
  perspective-free assumptions (`fabric-assumed-about`), which hold from every perspective too — an
  assumption from P never answers a claim read from no perspective.
  The perspectival relations range over `fabric-perspective` — empty in a model that names no
  perspective, so a model without one pays nothing for them — and each body is LED by that
  perspective, so L9's negation reaches one interior per perspective, never claims paired with
  interiors (the negation rule above).
- `generic.clj` — `Generic`, a claim stated once for every element in a role (`Claim<T>`): its
  docstring is the statement, `:owner` the element HOLDING it, `:select` a datalog selection binding
  `?n` that quantifies over the design. A generic is never live, due or moot. Its INSTANCES are
  ordinary `Claim`s with `:instance-of` the generic, owned by the element they are about and
  reading it alone (laws in `claim.clj`). An instance is wanted while the generic's holder is, and
  its form is its generic's (`calculus.clj`), so a statement is judged for form once. A selection
  reads roles and qualities, never one to the exclusion of another: an element may be chosen by
  any number of generics.
  ⚠ INSTANCES ARE PRODUCED, NEVER AUTHORED. Datalog mints no node, so the INSTANTIATION PASS
  (`fukan.fabric.instantiation`) makes them. `Generic` NAMES it (`(pass :select f)`), as `Role` names
  the role pass for `:derive`: a build holding an instance that fills the slot runs the pass, or is
  refused where nothing defines it, whatever else is loaded (`fukan.model.pipeline`). It is run by `pipeline/produced-planes` — from `build-model` and from `fukan.fabric.model/build`) assembles the
  design ALONE (declaration + facts; no code, no ledger, no instance), evaluates every `:select`
  (as `lens/focus-nodes` does), and adds one `Claim` `<generic>@<element>` per choice on the
  `"instances"` plane — the generic's text, kind and source, owned by the element and reading it
  alone. A selection naming a `fabric-…` relation, the claim sorts or `instance-of` is refused, so
  it reads a ROLE, never remaining work. The law `:fabric/instance-not-produced` refuses an
  instance from anywhere else, so an instance's text is its generic's: rewording a generic moves
  every instance's digest, and every verdict on one goes stale. A build declaring no generic skips
  the pass and pays nothing. The liveness reading puts the generic in each instance's
  footprint, names it (`:instance-of`), lists `:generics`, asks form of the generic not its
  instances (`:unformed`), and says per claim whether its footprint holds code (`:realized`).
- `role.clj` — the ROLE PASS: a `Role`'s players may be DESCRIBED (`:derive`, a selection binding
  `?n` over the design AND the code — every namespace under a prefix, every one whose code reaches
  another), not only named (`:plays`); its players are both. A producer of the CODE STRATUM
  (`:stratum :code`, run before the instantiation pass over the design, the facts given and the
  code, and nothing any producer makes) records each pairing found as a `Plays` node on the
  `"roles"` plane, the player named by identity (a `Produced` mention), feeding the open head
  `plays` (`fabric-plays-found`). ⚠ A PAIRING IS A NODE OF ITS OWN: on the role it would move the
  role's digest at every new match, on the player it would stale every verdict traced at it — as
  a node it moves neither, so a joining player is a new due instance and a survivor keeps its
  evidence. A description naming a fabric relation, a claim, generic, ledger record or found
  pairing is refused by name; one the whole model answers otherwise (another role's FOUND players)
  by `verify-derivations`. A generic still reads the code only THROUGH a role: its selection is
  evaluated over the design, the facts and the found pairings, never the code. Stability is the
  description's author's ("reaches the store by any path" keeps a player once fixed); the reading
  flags an instance that left its role while holding (`:unbound`) and lists each described role's
  players and how many were found (`:roles`).
- STATEMENT TYPES (`claim.clj`, doc/STACK.md §4–§5): `Guarantee`, `Rely`, `Assumption` (a world
  assumption: `:criticality`, `:watch`) and `Requirement` (`:stakeholder`, `:priority`, `:fit`,
  `:characteristic`, ISO/IEC 25010) are `(sub Claim)`, so every `(is ?c Claim)` reads them. A BARE
  claim (none of the four) keeps `:kind` and today's meaning: `"guarantee"` reads as
  `fabric-guarantee`, `"assumption"` as `fabric-rely`; `fabric-assumption` is rely ∪ world
  assumption. Met per type (`calculus.clj`): a requirement like a guarantee; a world assumption
  only by acceptance at its digest and while not BROKEN (`fabric-broken`: its latest truth
  evidence fails), never by justification; and an obligation passed down from a world assumption
  only by holding or an argument, never acceptance (`fabric-owed` — given above, made below). The
  readings of the types (`:unallocated`, `:accepted-relies`, `:unfit-requirements`) are asked only
  when a model holds a typed claim, so a model of bare claims pays nothing for them.
- `decision.clj` — `Decision` (`:question`, `:chosen`, `:declined`, `:criteria`, `:bets`,
  `:introduces`, `:supersedes`), not a claim: one standing per question, supersession on its own
  question and acyclic (laws). Its readings (`fabric-decision-due`, `-revisit`, `fabric-retired`)
  sit a stratum above `met`/`due` and feed nothing in the calculus.
- `realizes.clj` — `Realizes` (L2, L4) and OBLIGATIONS as pairs `(fabric-obligation ?link ?claim)`; an
  authored slot names one with the `Obligation` value, the ledger with the string `link⊗claim`.
- `justification.clj` — `Justification` (ordered `:premises`, forms composition / fulfilment /
  grounding / discharge / refinement, any number of `:perspective`s), L5 and L6. A fulfilment rests
  on the owner's guarantees and relies and on world assumptions (W, S ⊢ R) — a rely premise is met
  exactly when the rely is; a grounding rests a rely on world assumptions; a DISCHARGE rests a rely
  of its owner on guarantees of what the rely reads, or of a part of it, never the owner's own
  (assume–guarantee: a change to the neighbour reaches the requirement through the rely, and a
  discharged rely is no `:accepted-relies` smell); a refinement narrows a requirement into
  requirements, AND only. No form derives a claim from a rely, so mutual relies are not circular;
  a support cycle is L6's, and `met`'s least fixpoint never meets one. A composition and a
  discharge read parts from each of their perspectives (`fabric-unit-part-from`), or under none.
- `ledger.clj` — the EDN-line ledger: malli schemas for Evidence, Rebuttal, Acceptance; `read-ledger`
  refuses a malformed line naming `file:line`; `append!`; and the producer putting the records on
  the `"ledger"` plane, joined to what they are about by identity string (orphans surface as a
  reading). Time is compared, never computed; equal instants are ordered by record id.
  `trimmed` cuts each STALE evidence down to the one trace entry that shows it stale — what
  `fabric-stale` needs, since SOME entry not current decides it — read off a model built without
  the ledger; evidence another record names is never cut, since its own digest would move. The
  calculus answers the same; only the cut records' digests and their dropped trace entries differ.
- `calculus.clj` — the phase-2 cut of §9.5, all closed derived relations. L7 is not here.
  `wanted` runs down realization, containment, ownership and a generic's holder, and into the
  PREMISES of every argument for a wanted claim or obligation (any form), so a neighbour's
  guarantee discharging a wanted rely is due or live, never moot, though nothing wants the
  neighbour. A premise of an argument nothing wants stays moot; one with no owner stays unassigned.
- `selection.clj` — which nodes a declared selection chooses, by identity: shared by the role and
  instantiation passes.
- `model.clj` — the model the readings are taken over (`build`), and what a rename does to its
  digests (`moved-digests`): the one part of the reading that reads files and code. `build` loads a
  ledger holding `trim-from` (50k) trace entries or more trimmed (`with-ledger`): it pays one more build, without
  the ledger, to find what moved, and loads the whole ledger instead when an entry it cut on reads
  current in the model it loads into. Load is what a reading's memory follows — nido's 54 MB ledger
  read in 5.5 GiB whole and 3.0 GiB trimmed, in half the time.
- `liveness.clj` — the reading the verb prints, over a model it is handed, and its exit rule.
  A claim row read from a
  perspective carries `:perspectives`, and its `:footprint` stops at a part that stands alone from
  all of them (or from every perspective).
  The AT-STAKE reading (`at-stake`; `liveness --changed <id>,…` puts it in the answer as
  `:at-stake`) answers doc/STACK.md §8's test-selection question from declarations alone: changed
  code is lifted to the design element it realizes (a private function through its callers, a
  function through its namespace); a claim is at stake when it reads a touched element or one
  whose interior holds it (containment upward, stopping at a perspective-free boundary), or its
  owner is touched — never because a part of its owner's whole changed; arguments rest on an
  at-stake premise and carry their target upward, an obligation target reaching the claim it
  passes down, so a fulfilment below reaches the requirement and refinement what it narrows;
  decisions introducing a touched element or an at-stake claim are listed. The changed set is
  bound by rules made per question from literal ids — nothing is stored, and an unasked reading
  pays nothing.

**Every relation the tier defines is named `fabric-…`** (`fabric-met`, `fabric-due`,
`fabric-unit`). Relation names are global: they share one namespace with every loaded vocabulary's
relations AND slots, and a collision refuses the build. §9.5's `holds` once collided with a slot
fukan's own tests declare and took 716 builds down. Docstrings keep §9.5's short names;
`fukan.fabric.calculus/relation` turns one into the rule symbol (`'due` → `fabric-due`), and
`reference_test`'s `every-tier-relation-is-prefixed` refuses a new relation without the prefix.

Tests: `test/fukan/fabric/{reference_model,reference_test}` (every §9.5 row, expected statuses by
hand), `{carry_model,carry_test}` (digests carry verdicts), `perf.clj` (the cost, `-main`).

## Spec locations

Laid out by **tier** (shipped library vs fukan's own use) and, within a tier, by **altitude**:

- `common/fukan/common/vocab/**` (ns `fukan.common.vocab.*`) — the shared VOCABULARY (the grammar):
  the structural primitives (`grouping`, and `role` — a part elements play, declared FROM the role to
  its players so a role never moves a player's digest, and never a `contains` species), the code grammar by element
  (`code/{kind,effect,operation,module,subsystem}`), and the pattern tier above it
  (`patterns/plug_point`). Loaded via the `fukan.common` index (require), NOT discovered.
- `common/fukan/common/typing/malli.clj` (ns `fukan.common.typing.malli`) — the malli type DIALECT plugin
  (its own area, not general vocab; realizes the `typing` SPI). `common/fukan/common/extraction/**`
  (ns `fukan.common.extraction.*`) — the Clojure EXTRACTION SEAM plugin (realizes the extraction SPI).
  Both in the `fukan.common` index; the whole tier is a shipped classpath root (`common/`), so a second
  project reuses it as a dependency.
- `src/fukan/canvas/core/reflect.clj` (ns `fukan.canvas.core.reflect`) — grammar REFLECTION (registry →
  model db). Kernel-native **CORE** machinery, NOT the reusable vocab: grammar-agnostic, the build always
  runs it, beside the act grammar in `core/lens.clj`.
- `canvas/principles/` — **CUT (2026-07-13).** The adopted-principles layer was removed to focus
  scope on vocab-building + verifiable models; its two module-graph enforcement laws rehomed onto
  `Subsystem`, its correspondence readers onto `operation.clj`/`effect.clj`. (git history preserves it.)
- `canvas/instruments/` — fukan as a *user of itself*: its use-side INSTANCES (Lens/Projection
  tool-definitions authored against the act grammar in `core/lens.clj`). Currently **PARKED —
  fukan ships none** (the dir is empty/absent). The DOWNWARD projection (materialization + the
  readings) was CUT 2026-07-15; the act grammar (`Lens`/`Projection`/`Check` + the selection
  engine) stays as the dormant seam, kept live only for inspection — the print-duals resolve
  their focus through `core/lens.clj`'s `focus-nodes`.
- `canvas/architecture/<area>/…` — fukan as a *built* system: one self-spec per `src/`
  module, grouped by area (`kernel`/`ingestion`/`cozo`/`projection`/`orchestration`), plus
  `subsystems.clj` (the capability clusters + the declared `:may-depend` DAG the
  architecture-quality laws enforce). The Modules model ONLY fukan's `src/` — the vocab, dialect, and
  extractor are tools fukan *uses*, not part of its built design. `layers.clj` covers the whole
  repository: the stack's three layers (`doc/STACK.md` §2) as `Region`s over `src`, `common`,
  `fabric`, `resource/src`, `lexicon/src` and `lexicon/verdict/src`, each namespace in exactly one, their
  `:may-depend` the layer laws. One region, the type dialect, stands outside the layers because its namespace
  both declares and evaluates. So fukan's check of itself reads every root:
  `clojure -M:fukan-check` (`fukan.layers-test` runs the same, and refuses a declared reach no code
  uses). Over `src` alone the regions of the other roots claim nothing and are reported.
- `.legacy-allium/` — pre-canvas Allium/Boundary specs (read-only archive; not on
  the classpath; not loaded).

Instance-bearing spec files under the configured spec-dirs (`*spec-dirs*`, default `["canvas"]` →
`canvas/**/*.clj`, fukan's self-model) are **auto-discovered** — adding a spec is a single file drop
(no registry edit). The `fukan.common` grammar tier is not discovered; it loads by *require*.

## Cross-spec references

Instances are top-level `def`s holding values; references between specs are ordinary
**var references** (require + var capture; `declare` for forward refs in one ns) —
the global assembler resolves them, there is no merge/cross-ref pass. Structure tags
are namespace-qualified (identity = defining ns + name), so co-loaded projects may
share short names; the remaining edge is law SCOPING, which rides short-name rules.

## Conventions

**Ownership-on-owner.** Module ownership flows via `:child` relations on the
owner, not via back-references on the owned entity. Nested authoring routes members
into the container's slots automatically (`(Module m … (Operation f …))`).

**`^:export` for dynamically-invoked vars.** Vars reached only through dynamic
dispatch — any var called from a law's `:where` clause (a datalog predicate) or a
`(syntax …)` hook — carry `^:export`. Both
`.clj-kondo/config.edn` and `.lsp/config.edn` honor `:exclude-when-meta #{:export}`,
so the metadata alone suffices. Prefer `^:export` over a per-namespace exemption.

**Per-namespace lint exemptions live in BOTH `.clj-kondo/config.edn` and
`.lsp/config.edn`.** clojure-lsp doesn't honor clj-kondo's per-namespace config, so
namespace-wide `unused-public-var` exemptions must be mirrored in both files. The
only standing case is law-only test structures whose generated macro is never
called. When adding a namespace to one file's list, add it to the other.

**clj-kondo CLI is ground truth.** The defstructure DSL is taught to clj-kondo via
`:hooks` — one generic `hooks.fukan.structure/instance` hook that every per-structure
instance-constructor macro routes to. Those per-structure `:analyze-call` entries are
**generated, not hand-written**: `tasks.kondo` scans the defstructure forms and writes
`.clj-kondo/generated/config.edn` (every structure, fukan-local) and the SHIPPED export
`resources/clj-kondo.exports/fukan/fukan/config.edn` (the three defining macros plus the
structures under `src`/`common`, with the hook source beside it). Both are merged into
`.clj-kondo/config.edn` via `:config-paths`, so fukan lints itself with what a consumer gets;
a consumer picks the export up with `clj-kondo --copy-configs --dependencies`. After adding or
removing a structure, run `clojure -M:kondo` to regenerate; the `*-file-is-current` tests in
`tasks.kondo-test` guard drift in both.
Editor `not-a-function` / `unused-public-var` flashes on defstructure bodies are false
positives without the hook cache; the canonical full-classpath
`clojure -M:lint --lint src common fabric canvas test tasks` is authoritative (the `:lint` alias carries the
`.` root so `hooks.fukan.structure` resolves — a bare `-M` misses it now that `.` is off the base
`:paths`).

## REPL workflow

The loop is **in-process** (`clj -M:dev`), over the structure substrate which is the model:

- `(go)` — load the model (`build-model`, defaults to a `"src"` code-root so the
  Clojure extractor merges code onto the design graph).
- `(refresh)` — reload changed code + rebuild the held model. Use after editing a
  canvas spec or any `src/` code.
- `(reset)` — reload + rebuild from scratch. Use after adding a new canvas file or
  removing/renaming a var (a removed `defmethod`/`defn` lingers until a clean reset).
- `(status)` — report model state. `(drift)` — what the design CLAIMS that the code does not have,
  at both altitudes: modules no namespace realizes, operations no function realizes. A PRINTER over
  the two `:correspondence/*-unrealized` law keys, so it and `(check)` cannot disagree.
- `(show 'name)` — print a node as its AUTHORED form (the instance print-dual);
  `(focus '[(Operation ?n) …])` — render a datalog-selected slice as authored
  forms (the textual model explorer); `(check)` — violations with each offender
  quoted as its form.
- `(correspondence)` — the design↔fact seam as one card: each `(correspond …)`'s authored form plus its
  live coverage readings (unrealized/ambiguous) and a trailing unaccounted-public count.
- `(encapsulation)` / `(type-drift)` — printers over the other two correspondence laws: public
  functions no Operation models — scoped to ADOPTED namespaces (see below); paired Operations whose
  signature disagrees with the code's `:malli/schema`. Like `(drift)`, they address the law by KEY —
  a renamed or retired law makes them throw, never quietly report nothing.
- `(leaves)` / `(frontier)` — the INCREMENTAL-ADOPTION instruments, for pointing fukan at an existing
  codebase one module at a time. `(leaves)` ranks the unadopted namespaces that depend on nothing else
  in the project by fan-in — where leaf-upward adoption starts, readable with NO model authored at all.
  `(frontier)` reports adopted code calling out into code the model does not yet claim: the blind spot
  (such a call has no `:delegates` edge — unauthorable, the slot only targets an authored Operation —
  and no `realized-delegates`, which needs both ends paired), so it is both the proof that a module
  called a leaf really is one, and the worklist for what to adopt next. Both are READINGS.
- `(undeclared-code-dependencies)` — the code module graph (through `realized-delegates`) vs the
  declared `:may-depend` DAG: cross-subsystem code calls no declared edge covers. A SIGNAL, not a law.
- Build a db directly: top-level instance `def`s + `(a/assemble-vars [#'x …])`, query with
  `d/q`, run `(s/check db)`.
- **REPL helpers speak only through NAMED surfaces** — stable law keys
  (`law/violation-names`/`violations-of`), defrelations, and the print-duals — never inline
  `:rel/*`/`:val/*` substrate datalog. Named surfaces fail LOUD when the grammar moves (an
  unknown law key THROWS; a relation collision throws at registration); inline substrate
  queries rot silently into always-empty helpers.
- **Never** use `remove-ns`, `require :reload`, or `(reload/reload)` directly.

nREPL runs on port 7889 (`clj -M:nrepl`).

## Build pipeline

`build-model code-root` (`model/pipeline.clj`): discover + ingest the project's instance specs
(`*spec-dirs*`, default `["canvas"]` → fukan's self-model; the `fukan.common` grammar tier is loaded
by *require* at the composition root, not discovered); when a `code-root` exists AND an extractor is
registered, merge the extracted code structures onto the same graph and re-resolve cross-refs.
`(structure/check db)` then runs all laws over the joint graph. Correspondence lowers to definitional
rules (`corresponds`/`realized-*`); the CONSTRAINTS over those rules are four ordinary laws on the
codomain structures, so `(check)` does carry correspondence violations, and `(drift)`/
`(encapsulation)`/`(type-drift)` print them rather than re-deriving them. The legacy Allium/Boundary parse phases
and the old Phase 4–6 analyzer are retired.

**Classpath tiers (`deps.edn`).** Base `:paths ["src" "common" "resources"]` is the *shipped* surface —
`fukan.*` (core) + `fukan.common.*` (grammar). The `.` root (fukan's self-model `canvas/`, `tasks/`,
`hooks/`) lives on the fukan-local aliases (`:dev`/`:test`/`:kondo`/`:lint`/`:nrepl`/`:run`), so a
consuming project inherits only core + grammar. **Consuming fukan from another project:** depend on
fukan, `(:require [fukan.common])` (or the specific `fukan.common.vocab.*` elements), bind
`fukan.canvas.ingestion.canvas-source/*spec-dirs*` to your own spec dir, and call `build-model` with
your own code-root (the default composition in `fukan.infra.model` registers the Clojure extractor +
malli dialect; write your own composition to vary either).

**Fukan depends on `lexicon/`, and on nothing of `lexicon/verdict/`.** The first holds Lexicon, the
declaring language, the second evaluates what it declares: two deps roots of their own, brought in
from YabMas/lexicon (`lexicon/DECISIONS.md`, 2026-12-27). Neither requires fukan, because a consumer
loads them under babashka: `:deps/root "lexicon"` and `"lexicon/verdict"` of this repository. A
project's Lexicon domain is still read from SOURCE (`fukan.common.extraction.lexicon`), never loaded.
Fukan's test run, `tasks.kondo` and `fukan.reuse-test` pass `lexicon/` over on purpose: it defines no
structure and holds no engine state. Its tests run as `clojure -M:lexicon`
(each suite in its own root, on both supported Mallis and on babashka; needs `bb`), and it lints as
`clojure -M:lint --lint lexicon/src lexicon/test lexicon/verdict/src lexicon/verdict/test`. CI runs
the bench alone, for fukan and for these. Read `lexicon/CLAUDE.md` before changing either.

**Which Lexicon fukan runs over.** `deps.edn` names it `io.github.YabMas/lexicon {:local/root
"lexicon"}`, which resolves for a consumer by `:local/root` and by `:git/url` alike. A project that
pins Lexicon itself has its own pin win, so that pin must be of the fukan it runs with, or newer. Where
an alias brings fukan to a project it does not control (nido's `:fukan` alias in `~/.clojure/deps.edn`,
over worktrees of any age), the alias names Lexicon beside fukan, which wins over the project's pin:

    :extra-deps {fukan/fukan              {:local/root "<fukan>"}
                 io.github.YabMas/lexicon {:local/root "<fukan>/lexicon"}}

Every pin uses that library name: under another, two Lexicons stand on one classpath and either may
be the one loaded.

## Performance — measure, then reuse only where the architecture allows

The rules live where they are checked, not here; this is where to find them.

- **Every verb takes `--stats <file>`** (`fukan.cozo.db/with-stats`): queries and the rows they
  answered, per phase, compile time, held relations, per-law cost and outcome, extraction hit or
  miss, and `:caches` hits and misses. Compare runs by counts and rows, not milliseconds.
- **A kept value is a declared cache** (`db/cache!`: scope — `:operation`, `:snapshot`,
  `:vocabulary` or `:persistent` — key, bound, doc), or state marked `:fukan/state` with why it
  derives nothing. `fukan.reuse-test` refuses anything else. Snapshot-scope keys carry
  `db/snapshot-id`; a write while relations are held is refused (`db/wrote!`).
- **No query per row.** Read a batch (`cq/entities`, `cq/rels-from` under `cq/with-reader`); pin it
  with a scaling test that compares 1 against 30 by query count.
- **Several questions of one model are one invocation** (`fukan.cli --src src --spec-dirs canvas
  check elements …`): the model flags once, before the verbs; one JVM, and one build.
- **The consumer corpus** (`clojure -M:bench`, `bench/corpus.edn`): each verb over a consumer tree
  at a pinned revision, its counters and answer digest compared with `bench/baseline.edn`. It is
  the `bench` check, required on main (`.github/workflows/bench.yml`): a PR whose counters move
  does not merge until it carries the new baseline. A counter that moves is explained, then
  accepted with `clojure -M:bench --accept "<why>"`, which is kept beside the baseline — commit
  that in the same PR. CI skips entries with private inputs (`{{private}}`), so run the bench
  locally too before landing anything that touches the engine, the fabric or a projection.

## Jujutsu workflow conventions

This repo uses Jujutsu (jj). Always check `jj st` before starting work. If `@` has
existing changes, run `jj new` to start clean. Commit per logical change:

```
jj desc -m "type(scope): short description"
jj new
```

Never use git commands directly — jj and git have different object models and
mixing them corrupts history.

## Key Files

- `dev/user.clj` — REPL helpers (`go`/`refresh`/`reset`/`status`/`drift`/`encapsulation`/
  `correspondence`/`undeclared-code-dependencies`/`leaves`/`frontier`) — thin PRINTERS: coverage
  reads the four correspondence LAWS by key (`law/violation-rows`), and the ADOPTION reading queries
  ship in the `fukan.common` Clojure tier (an external consumer needs them, and they name
  `public`/`Ns` — vocabulary the kernel tier must not)
- `src/fukan/infra/model.clj` — model lifecycle + the composition root (registers
  the Clojure extractor)
- `src/fukan/model/pipeline.clj` — `build-model` (canvas ingestion + extraction merge)
- `src/fukan/cli.clj` — the non-REPL entry: what the REPL cockpit does, for a PROGRAM. Two verbs,
  because a reader arrives with two questions — `clojure -M:fukan -m fukan.cli describe
  [--spec-dirs canvas] [--format prose|forms]` (what has this project DECLARED — the design as
  PROSE by default, or as the authored forms) and
  `… -m fukan.cli check --src src [--spec-dirs canvas] [--format edn|text]` (does the code still
  OBEY it — violations as DATA: offender eids resolved to names, rows kept as TUPLES so an
  edge-binding law carries both ends, `:vars` alongside so a consumer can label the columns).
  `describe` takes NO `--src`: a declared design is what the project SAID, and one that moved when
  the code moved would not be a declaration (it is also 40ms instead of 8s). Exit **0** satisfied /
  **1** unsatisfied / **2** UNDECIDABLE — a consumer must tell "your design is violated" from "the
  checker broke", or it waves through the branch that broke the checker. stdout is the report,
  stderr is the narration. Two more verbs LOOK rather than judge, both design-only like
  `describe`: `… view --nest child [--link …] [--select …] [--open …] [--root …] [--out v.png]`
  (one view with no server: the graph, the address that opens it in an explorer, and with `--out`
  a PNG + SVG) and `… selection` (the selection language for THIS model — every example printed
  was run; `canvas/projection/reference.clj`). `… domain --src src[,path…]` answers the Lexicon
  readings (vocabularies, domain/context maps, footprint, languages, translators, unread claims,
  coverage, unspoken) as data and never judges. A selection that is refused is refused by the
  condition language's reader, in a plain sentence naming the clause as written; what only the store
  can refuse (a value of an unlike type) is its code and message, not cozo's terminal diagnostic
- `src/fukan/canvas/projection/prose.clj` — the PROSE dual: the same declarations as SENTENCES.
  A form dual renders the AUTHOR's view (`{:may-depend [:* Band]}` is what you would write to
  change it); a reader who has to OBEY the design wants to be told the rule, not to infer it from
  a quantifier vector — and that reader is usually an agent now. It queries nothing: every fn is
  a pure function of `structure-form`/`instance-form` output, which is what keeps the two views
  from drifting into two designs. Law DESCRIPTIONS, never law bodies
- `src/fukan/canvas/projection/design.clj` — the DESIGN projection: grammar + instance duals
  composed into the document a reader arrives for, in either register. Its own contribution is
  the SCOPING, and neither exclusion is a heuristic: the reflection meta-grammar is in every model and authored by none, and
  an anonymous `^:value` node is already rendered inline by its owner. What remains is derived from
  the INSTANCES — a vocabulary appears because the project instantiated something from it, so a
  grammar merely loaded is never mistaken for a design
- `src/fukan/canvas/core/structure.clj` — the `defstructure` primitive + `check`
- `src/fukan/canvas/core/declared.clj` — what a structure's Lexicon shape or a relation's query says, read as the kernel's sdef
- `src/fukan/canvas/ingestion/canvas_source.clj` — canvas discovery, merge, cross-refs
- `common/fukan/common.clj` (ns `fukan.common`) — the grammar INDEX: one require that registers the
  whole `fukan.common.*` tier (vocab + typing + extraction)
- `common/fukan/common/vocab/` (ns `fukan.common.vocab.*`) — fukan's vocabulary: the code grammar by
  element + grouping. **Pure design, language-neutral — carries NO correspondence.** The membership
  relations are ELEMENTS here: the `contains` genus + `:child` + the derived by-name `:within`, all
  in `grouping.clj` (`code/module.clj` declares no relation element — membership is `:child` with a
  union target; the pattern tier's derived `offers` rides `patterns/plug_point.clj`). The
  module-dependency-graph relations (`module-owns`/`module-depends`) live with the architecture laws
  that consume them in `code/subsystem.clj`; asking a model for that graph is `fukan.common.readings`
- `common/fukan/common/extraction/clojure/` — the FACT vocabulary + the design↔Clojure bridge:
  `operation.clj` holds the `Fn` codomain and the essential correspondence
  `(correspond [Operation ?op Fn ?fn] match {:signature nil :performs … :delegates …})`, whose
  realization map lowers to `realized-<rel>` rules, plus the three `Fn`-borne correspondence laws
  (operation-unrealized, public-unaccounted, signature-disagrees); `module.clj` holds the `Ns` codomain and the twin ROOT
  `(correspond [Module ?m Ns ?ns] match {:child :child})` plus its three `Ns`-borne laws
  (module-unrealized, module-ambiguous, namespace-ambiguous), plus the INCREMENTAL-ADOPTION readings —
  the `adopted` relation (the Ns half of a live pairing, which is what makes the frontier need no new
  declaration) and `ns-dependencies`/`adoption-frontier`/`adoption-candidates`. `ns-depends` is a DEFRELATION
  again since the substrate fix: the three-way join that once cost 58-69s on clojure-mcp against 0.70s
  for two Clojure-side pulls was the `triple` view plus un-oriented rules, not the planner
- `src/fukan/canvas/core/reflect.clj` (ns `fukan.canvas.core.reflect`) — grammar REFLECTION (registry → model db); kernel-native CORE machinery, not the reusable vocab
- `common/fukan/common/typing/malli.clj` (ns `fukan.common.typing.malli`) — the malli type DIALECT plugin, one file
  (shape vocab + bridges + wiring); realizes the `typing` SPI
- `common/fukan/common/extraction/` (ns `fukan.common.extraction.*`) — the Clojure EXTRACTION SEAM plugin: `core.clj`
  orchestration + `clojure/{effect,module,operation}.clj` (realizes the extraction SPI)
- `canvas/architecture/` — fukan-on-fukan's built-system self-specs (modules + subsystems +
  `:may-depend` DAG); the use-side instruments area (`canvas/instruments/`) is currently PARKED
