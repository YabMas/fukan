(ns canvas.architecture.kernel.structure
  "Self-spec: fukan's defstructure GRAMMAR (`fukan.canvas.core.structure`) — a boundary sketch. The
   defstructure layer (Structure = slots + laws) is NOT hand-modelled: grammar reflection
   (`fukan.canvas.core.reflect/with-grammar`) derives it from the live registry, where it can never drift. What
   remains hand-modelled here is the registry surface, value-construction (`value-literal->iv`), and
   the one capability `check` (laws → violations): the canonical integrity inspect, modelled because
   code is a projection of the model 1-on-1. The NODE substrate it sits on — `Node`/`Relation`/
   `InstanceValue`/`StructureDb` + node identity — lives one layer down in `core-substrate`."
  (:require [fukan.common.vocab.code.kind :refer [Kind]] [fukan.common.vocab.code.operation :refer [Operation]] [fukan.common.vocab.code.module :refer [Module]]))

;; ── owned data-shapes + the exposed capability ──────────────────────────────────────────────
(Kind Violation [:map [:structure :keyword] [:law :string] [:offenders [:vector [:vector :any]]]])
(Kind Rule)
(Kind Form
  "A rendered Clojure code form — a defstructure form or an authored instance form (the print-duals'
   faithful render). Owned here as the code-form OF the grammar; the print-dual projections produce it.")

(Operation vocab-rules
  "The datalog rules derived from the live vocabulary, injected into laws/lenses — lowered through
   the kernel's closed declaration algebra (`terms-of`, same module)."
  {:signature [:=> [:cat] [:vector Rule]]
   :performs  [:throws :state]})             ; reads registries; rejects closed-head contributors
;; `check` (+ its readers `violations-of`/`violation-names`) is EVALUATION — it lives in the engine
;; (`cozo-law`), not here. The kernel DEFINES laws (`laws-of`/`all-structures`); the engine evaluates.
(Operation vocabulary-generation
  "The counter every registration that can change `vocab-rules` bumps — the cache key under which
   an engine may hold a COMPILED rule index. Equal generations mean the same vocabulary; it says
   nothing about the MODEL, which changes without touching a registry."
  {:signature [:=> [:cat] :int]
   :performs  [:state]})                     ; reads the registration counter
(Operation structure-by-tag
  "Look up a registered structure definition (slots + laws) by its tag."
  {:signature [:=> [:catn [:tag :keyword]] :any]})
(Operation declaration-of
  "The Lexicon declaration registered under a tag, which its definition is read from."
  {:signature [:=> [:catn [:tag :keyword]] :any]})
(Operation value-literal->iv
  "Build a ^:value InstanceValue for a value-structure tag from a data literal — the one
   value-construction path; the kernel's `typing/reflect-type` builds a dialect's type
   subgraphs through it (the dialect contributes only its tag, never reaching in)."
  {:signature [:=> [:catn [:tag :keyword] [:literal :any]] :any]
   :performs  [:throws]})
(Operation scalar-slot?
  "Whether a slot stores a leaf VALUE (vs. a relation to a node) — drives value-vs-ref handling."
  {:signature [:=> [:catn [:slot :any]] :boolean]})
(Operation all-structures
  "The live registry roll-call — every registered structure definition (slots + laws). The seam
   grammar reflection reads to project the registry onto the model."
  {:signature [:=> [:cat] [:vector :any]]})
(Operation all-corresponds
  "The correspondence roll-call — every registered essential `(correspond …)` config (head + match +
   realization map). The registry seam grammar reflection and the correspondence card read."
  {:signature [:=> [:cat] [:vector :any]]})
(Operation correspond-by-pair
  "Look up a registered correspondence config by its [design fact] sort pair."
  {:signature [:=> [:catn [:pair :any]] :any]})
(Operation pairing-relation
  "The pairing relation of a bridge as a rule symbol — `corresponds-<bridge>`, or the ambient
   `corresponds` for the unnamed one. What a reading of one correspondence asks through."
  {:signature [:=> [:catn [:bridge :any]] :any]})
(Operation laws-of
  "Every law of a structure — slot-derived cardinality/type laws plus its free laws, the same
   set check runs. (Correspondence generates no laws — coverage/adherence are READINGS over the
   corresponds/realized-* rules terms-of emits, not laws.) Public so the Cozo law engine can
   evaluate the identical laws."
  {:signature [:=> [:catn [:sdef :any]] :any]
   :performs  [:throws :state]})
(Operation expression-relations
  "The names of the relations a regular-relation expression is made of."
  {:signature [:=> [:cat :any] [:set :string]]})

(Operation relations-named
  "The names of the relations a body's clauses read, at any depth: called, stepped through or read as a
   slot."
  {:signature [:=> [:cat :any] [:set :string]]
   :delegates [expression-relations]})

(Operation pin-clause
  "The datalog clause binding a var to the instances of a sort — the ONE answer to how a sort is
   pinned, which the query compiler's (is …) lowering and the law engine's scope clause ask rather
   than each rebuilding it. A stored-membership sort pins by triple, a derived one by its
   ns-precise kind rule."
  {:signature [:=> [:catn [:tag :keyword] [:v :any]] :any]
   :performs  [:throws :state]})                  ; reads the registry; rejects an unregistered tag
(Operation rule-name
  "A datalog rule head/call symbol → its identifier spelling, folding the WHOLE symbol. Owned with
   the algebra that mints the names, so the registry refuses a sort-name collision over the same
   fold the query compiler applies."
  {:signature [:=> [:catn [:sym :any]] :string]})
(Module core-structure
  "The defstructure grammar — the registry + value-construction + laws → violations over the graph."
  {:child [vocab-rules vocabulary-generation structure-by-tag declaration-of value-literal->iv scalar-slot? all-structures
           all-corresponds correspond-by-pair pairing-relation
           laws-of expression-relations relations-named pin-clause rule-name
           Violation Form                         ; check-output SHAPE (cozo-law produces it) + the print-dual code-form (projections produce it)
           Rule]})                                ; the rules-output type
