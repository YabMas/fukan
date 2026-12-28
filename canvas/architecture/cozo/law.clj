(ns canvas.architecture.cozo.law
  "Self-spec: `fukan.cozo.law` — the general law engine on Cozo, and the home of `check`. Compiles a
   defstructure law's datalog (offenders + where, read from the kernel it DEFINES via `laws-of`) into
   CozoScript (direct stored-relation access, through the cozo-query compiler) and runs it. `check` (+ its readers `violations-of`/
   `violation-names`/`violation-rows`) lives HERE, in the engine, because it is EVALUATION — the
   kernel owns DEFINITION.
   The dependency runs one way (engine → kernel), so there is no `structure ↔ law` cycle and no registry
   (the old hollow-kernel-`check` + `register-check-engine!` indirection is retired)."
  (:require [fukan.common.vocab.code.operation :refer [Operation]]
            [fukan.common.vocab.code.module :refer [Module]]
            [canvas.architecture.cozo.db :as db]
            [canvas.architecture.cozo.query :as cquery]
            [canvas.architecture.kernel.structure :as kstructure]
            [canvas.architecture.kernel.typing :as ktyping]))

(Module cozo-law
  "Compile defstructure laws' datalog → CozoScript (via the cozo-query compiler) over the
   Cozo substrate and run them — the Cozo analog of structure/check."
  (Operation compile-law
    "Compile a law's offender query (offenders + its :rules + where, with the algebra's scope clause prepended for a non-global law) → a CozoScript program via the query compiler (compile-body emits the rules in its closure), then the `?` entry. Throws on an unsupported form."
    {:signature [:=> [:catn [:law :any] [:index :any]] :string]
     :performs  [:state :throws]
     :delegates [cquery/compile-body cquery/cvar kstructure/pin-clause]})
  (Operation check-structural
    "Run every law over the Cozo db, returning offenders (or :unsupported for laws whose form isn't compiled yet). Compiles each law to CozoScript, except the scalar TYPE-CHECK laws, which run a HYBRID — Cozo finds each instance's leaf value, typing/value-valid? (malli) checks it. MEMOIZED on the model, the vocabulary and the budget: every law runs on every call and a consumer cannot see that, so a report counting three laws paid three evaluations. The Cozo analog of structure/check."
    {:signature [:=> [:catn [:cdb db/CozoDb]] :any]
     :performs  [:state :throws]
     :delegates [kstructure/vocabulary-generation cquery/buckets-of kstructure/all-structures
                 cquery/vocab-index ktyping/value-valid? db/q]})
  (Operation structural-where
    "check-structural's roll-call over the laws of the structures whose tag a selection admits, and only those — what a reading that owns a tier of the vocabulary runs over its own model. Never throws on an undecided law: it comes back :unsupported or :over-budget for the caller to say. Not memoized: a selection is a function, which no key can name."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:select :any]] :any]
     :performs  [:state :throws]
     :delegates [cquery/buckets-of kstructure/all-structures
                 cquery/vocab-index ktyping/value-valid? db/q]})
  (Operation check
    "Run every law over the Cozo db and return its VIOLATIONS — the drift list (the violation-only view of check-structural). THE check: it evaluates the laws the kernel defines. Fails closed when any law is unsupported, because an unevaluated constraint cannot establish satisfaction."
    {:signature  [:=> [:catn [:cdb db/CozoDb]] :any]
     :performs   [:state :throws]                    ; reaches :state/:throws through check-structural → compile-law's atoms
     :delegates  [check-structural]})
  (Operation violations-of
    "The offender eids of the law keyed k — the generic reader behind every worklist fn (filters check by the law's stable :key)."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:k :keyword]] :any]
     :performs  [:state :throws]                     ; reaches check's :state/:throws
     :delegates [check]})
  (Operation violation-names
    "The :entity/name of every offender of the law keyed k — violations-of eids resolved through the query layer's entity. The one home for the recurring worklist-reader shape."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:k :keyword]] [:set :string]]
     :performs  [:state :throws]                     ; reaches check's :state/:throws (via violations-of)
     :delegates [violations-of cquery/entity]})
  (Operation offender-label
    "One offender cell as text: an eid answers with its entity's name, anything else IS its own name. An offender need not be a node — a law may bind any var, and the useful one is sometimes a VALUE (a type-reference reports the NAME it could not resolve)."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:x :any]] :any]
     :performs  [:state :throws]
     :delegates [cquery/entity]})
  (Operation violation-rows
    "Every offender ROW of the law keyed k, each cell labelled. violation-names answers with the first offender var alone, which was enough while a law named one thing; a law that binds an EDGE carries the whole finding in the row."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:k :keyword]] [:set [:vector :any]]]
     :performs  [:state :throws]                     ; reaches check's :state/:throws through the private offender-rows
     :delegates [check offender-label]}))
