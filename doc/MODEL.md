# Fukan — Model

**Status:** The substrate spec — *what the model is made of*.

**Companion to** [VISION.md](./VISION.md), [DESIGN.md](./DESIGN.md), and
[DECISIONS.md](./DECISIONS.md). The authoritative source is
`src/fukan/canvas/core/structure.clj`; this chapter is its prose.

---

## The substrate is the model

There is no separate model-map and no privileged kinds. The model is a single
**Cozo db** of structure instances — CozoScript (datalog) is what every query, law,
and reader compiles to, over a typed-EAV view. A `defstructure` declares a
structure as a composition of slots plus the datalog laws that must hold of it;
instances of those structures, merged across all specs, *are* the model.

## Nodes, relations, and leaves

Everything reduces to three datom shapes:

- **Node** — an instance of some structure. `:structure/of <Tag>` records its kind
  (tags are namespace-qualified: identity = defining ns + name); `:entity/name` its
  name (derived from the binding var when not explicit); `:entity/doc` an optional
  docstring. A node owned by a module is reached via the owner's `:child`
  (ownership-on-owner — owned nodes carry no module back-reference).
- **Reified relation** — a slot whose target is another structure becomes a relation
  *entity*: `:rel/from`, `:rel/kind` (the slot keyword), `:rel/to`. Optional
  `:rel/label` (from an authored `[label target]` element) and `:rel/order`
  (authoring position, on sequence slots `[:* T]`/`[:+ T]`; a `[:set T]` slot
  records none and collapses duplicate targets).
- **Scalar leaf** — a slot whose target is a scalar type (`:boolean`, `:string`, …)
  is authored as `:val/<slot>` and stored on the node under the structure that
  DECLARES it (`:app.vocab.Task/done`; an inherited slot under its genus), so two
  structures may each declare the name and mean two things. A clause writes the
  short name and says what the thing is: `(is ?t Task) [?t :val/done true]`; in a
  structure's own law, the first offender is already said to be one. A read that
  says nothing is refused where it is declared. The slot comes with an auto-generated
  type-check law rather than a reified relation; a refined scalar (`[:enum …]`,
  `[:int {:min 1}]`) is checked through the registered type dialect. A scalar
  slot's optional `:payload` rides as a companion `:val/<payload>` datom on the
  same node.

## Value identity

A `^:value` structure is **content-deduped**: its `:entity/id` is a deterministic
structural serialization of its content, so two structurally-equal values collapse
to one node. Value nodes are
anonymous and ownerless — the canonical representation of nameless compound data
(list/record/shape descriptions); the build dedups them on the content-keyed
`:entity/id`, across strata too (a design signature's `Schema` and its extracted
twin's are ONE node). A structure may declare a `(reader f)` so values author as
native data-literals, expanded per the target structure (symbol → leaf, `[X]` →
list, `{:f X}` → record).

## Laws and `check`

A law is a datalog constraint: `(law "desc" {:key :ns/name :offenders [?x] :where […]})` — one
unquoted map (declaration forms never quote). `(structure/check db)` runs every
registered structure's laws and returns violations (the offending bindings with
the law's description and key). The `:key` is required and is the law's identity: one key names
one law across the registry, worklist readers address a law by it (and throw on an unknown key),
and the reflected Law's id is `<structure id>#law/<key>`, so no law is renamed when its siblings
are added, removed or reordered. If any registered law cannot be compiled or evaluated,
`check` throws instead of silently treating that constraint as satisfied.

- **Self-scoping.** By default a law is scoped to instances of its own structure
  (the engine injects the kind guard). `:scope :global` opts out — used by
  cross-cutting laws that quantify over other kinds.
- **Vocab-derived rules.** `check` derives datalog rules from the live vocabulary
  (`core/rules.clj`, pure) and injects them into every law's query: a kind rule per
  structure (`(Operation ?e)`), a relation rule per relation slot (`(calls ?a ?b)`),
  inclusion / realized-as / defrelation rules, and the fixed substrate rules
  (`named`, the `design`/`fact` strata); membership (`contains`, the by-name
  `within`) rides vocab relation elements, and every binary relation's transitive
  closure `R+` is compiler-minted, injected only where referenced. Laws therefore
  read in the vocabulary's own terms, not in raw `:structure/of` / `:rel/*`
  navigation.
- **Combinators.** The recurring law shapes — `(matched-by R …)`, `(has R …)`,
  `(has-any …)`, `(target R {k v})`, `(at-most-one R)` — are authored as
  `(law "desc" (combinator …) {:key :ns/name})` and expand to datalog emitting `not-join` directly
  (the Cozo query compiler lowers stratified negation correctly); the authored form
  rides the law as `:src` and round-trips through the print-dual.
- **Measures.** A defrelation head may count (`[?m (count ?op)]`), making the
  derived relation a measure: one row per group, none for a group of none.
- **What a clause means** is not fukan's to say. The condition language is
  defined once, in `lexicon.condition`: its forms, their meaning, the reader that
  checks one and puts it in normal form, and the cases every engine answers to.
  fukan compiles the normal form and names in `fukan.cozo.query/gaps` what the
  store is not asked.

## The registry

`defstructure` registers each structure, as the Lexicon shape that says its slots, laws,
value-ness, and the names of its reader and optional syntax elaborator, in a global table, keyed by the **namespace-qualified tag**, and
defines an instance macro mirroring defstructure's own shape: `(Structure name
"doc"? {slot → value}? nested…)` is a top-level def-emitting form (the symbol is
the var and the entity name). Ordinary entities require that symbol; only
`^:value` structures are anonymous content values. `defrelation` registers a relation ELEMENT under its
unqualified tag, as a Lexicon query (the rule name is global, so the name is presentation identity — a
second namespace re-declaring it throws). External declarations hook a concept
from outside: `(correspond [Design ?d Fact ?f] match realization-map)` registers the
whole design↔fact bridge presentation, keyed by the sort pair (cross-ns collision
throws), and lowers to definitional pairing / `realized-*` rules — no carrier or
coverage options, no generated laws. `all-structures` and
`vocab-rules` expose the registry as data — and the registry is also **reflected
onto the graph itself** on every build (`fukan.canvas.core.reflect/with-grammar`):
`Structure` nodes with slots as `:slot/<card>`-kinded labeled edges and laws as
payload-carrying nodes, a `Vocabulary` node per namespace (a presentation fragment:
owned declarations + derived `:imports`), and a `Correspondence` node per declaration
(`:from`/`:to` edges to design and codomain `Structure`s + the match and realization
map as payloads) — so the language has no off-graph remainder and renders back as
source (the print-dual, `fukan.canvas.projection.grammar`).

## Assembly and cross-spec references

There is no per-spec db and no merge pass: `canvas_source` requires every
discovered spec namespace (`*spec-dirs*`, default `["canvas"]`) and the **global
assembler** walks all interned instance vars into one db (nodes first, then
relations, so lookup-refs resolve across cycles). References between specs are
ordinary var references — identity is the qualified var name — so cross-namespace
cycles are inexpressible by construction. The native builder assembles authored
and extracted facts into the same Cozo database in one pass; this is construction
of one joint model, not an amalgamation theorem.

## The act grammar — Lens, Projection, Check

`fukan.canvas.core.lens` owns the act structures and their evaluation engine
(dormant as a projection surface since the downward cut, live for inspection):

- **`focus-nodes`** runs datalog `:where` clauses (binding `?n`) with the
  vocab-derived rules → the focus node-set; the sub-graph is those nodes and their
  induced relations. `(path ?from E ?to)` composes relation paths (the shared
  regular-expression language E).
- **`evaluate-lens`** runs a Lens's own stored `:select`; a prose-only lens yields
  `nil` (not evaluable — a Maybe, never a throw). **`projection-focus`** resolves a
  Projection's focus three ways: its inline `:select`, its `:through` Lens, or —
  absent both — the whole model. **`refine`** narrows a focus by a further query
  (set-intersection), so acts chain over a refined focus.
- **`run-checks`** evaluates every `Check`: a Check gates a Lens, and a non-empty
  focus is a violation — the use-side dual of `structure/check`'s law violations.

## The build pipeline

`model/pipeline.clj`'s `build-model code-root`:

1. `canvas-source/build` — discover and load the project's instance specs
   (`*spec-dirs*`), assemble their instance vars into one db. (The `fukan.common`
   grammar tier loads by require at the composition root, not by discovery.)
2. When `code-root` exists **and** an extractor is registered
   (`model/extraction.clj`), run it and fold the extracted fact structures
   (`Ns`/`Fn`) onto the same graph, stamping the fact stratum at the merge.
3. `reflect/with-grammar` — reflect the registry onto the graph (the model's
   grammar is part of the model).

`(structure/check db)` over the result runs all laws over the joint graph.
Correspondence lowers to definitional `corresponds`/`realized-*` rules, not laws, so
model↔code drift is READ off those rules (`(drift)`/`(encapsulation)`) rather than
firing as check violations; constraints over them are a deferred law layer.

---

*See [DECISIONS.md](./DECISIONS.md) for why the substrate has this shape.*
