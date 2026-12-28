(ns canvas.architecture.cozo.query
  "Self-spec: `fukan.cozo.query` — the general datalog→CozoScript query compiler + entity
   accessor: the engine's read interface (the `d/q` + `d/entity` replacement at cut-over). Its
   callers hand it datalog as data and name no CozoScript; the CozoScript is this module's. What a
   clause may say and means is Lexicon's (`lexicon.condition`), which reads every where and rule into
   its normal form; this module compiles that form, and owns the vocab-rule index and the
   reachability closure; the law engine
   and the ported readers build on it. `q` compiles each clause to DIRECT stored-relation
   access (never a view — a view is materialized and a materialized relation has no key), so
   eids come back as native handles; `entity` resolves an eid to its typed attribute map."
  (:require [fukan.common.vocab.code.kind :refer [Kind]]
            [fukan.common.vocab.code.operation :refer [Operation]]
            [fukan.common.vocab.code.module :refer [Module]]
            [fukan.common.vocab.patterns.plug-point :refer [PlugPoint]]
            [canvas.architecture.cozo.db :as db]
            [canvas.architecture.kernel.structure :as kstructure]))

(Module cozo-query
  "The Cozo query primitive — compile a datalog query/where to CozoScript and run it; resolve
   an eid to its attributes. The clause/rule compiler the law engine and readers share."
  (Kind Clause "A datalog clause — a where/rule fragment the compiler lowers. Owned here (the datalog primitive); consumers adopt this one Kind.")
  (Operation register-predicate-port! "Register a vocab fn-predicate's CozoScript port (sym, what it takes, builder, synthetic rule defs) into the compiler's atom-backed registry. Vocab calls this at load (the typing-plug-point pattern)."
    {:signature [:=> [:catn [:sym :symbol] [:takes [:vector :keyword]] [:builder :any] [:synthetic :map]] :nil]
     :performs  [:state]})
  (Operation register-rule! "Register a rule the datalog cannot state, one that computes a value (sym, params, CozoScript lines), into the compiler's atom-backed registry; a clause calls it as any relation."
    {:signature [:=> [:catn [:sym :symbol] [:params [:vector :symbol]] [:lines [:vector :string]]] :nil]
     :performs  [:state]})
  (Operation cvar "A datalog var → its CozoScript name (?e → e)."
    {:signature [:=> [:catn [:t :any]] :string]})
  (Operation compiled-generation "What the compiled world is made of — the kernel's vocabulary generation paired with the engine's port generation. ONE answer to `has the vocabulary moved`, so the caches derived from the rules cannot disagree about it."
    {:signature [:=> [:cat] [:vector :int]]
     :performs  [:state]                           ; reads the vocab registry + the port counter
     :delegates [kstructure/vocabulary-generation]})
  (Operation vocab-index "The vocabulary's rules compiled into a name→{:lines :refs} index (+ the synthetic fn-predicate rules), held against the generation and bucket index it was compiled from."
    {:signature [:=> [:cat] :any]
     :performs  [:throws :state]                   ; reads vocab registries; may reject unsupported forms
     :delegates [compiled-generation kstructure/vocab-rules]})
  (Operation compile-body "Compile where-clauses + caller rules + outer-scope vars (find vars / law offenders, which the where must bind) → [rule-lines body-str], emitting the reachable vocab rules. A PURE compiler (content-named helpers, threaded wildcard counter)."
    {:signature [:=> [:catn [:where :any] [:rules :any] [:index :any] [:outer-vars :any]] :any]
     :performs  [:throws]
     :delegates [kstructure/pin-clause kstructure/rule-name]})
  (Operation buckets-of "The db's attr→bucket index (which typed relation holds each attribute), kept per snapshot (`db/snapshot-id`) — what lets a clause compile to ONE stored relation instead of a view."
    {:signature [:=> [:catn [:cdb db/CozoDb]] :any]
     :performs  [:throws :state]
     :delegates [db/q db/snapshot-id db/cached]})
  (Operation q "Run a datalog query over a Cozo db like d/q — relation/collection finds, an :in of $ + optional % (rules) + scalar params. Eids come back as native handles. A query that is no condition, or asks what the store does not evaluate, is refused in the condition language's words, naming the clause as it was written; what the engine itself refuses is a plain sentence with its code, never its terminal-formatted diagnostic."
    {:signature [:=> [:catn [:query :any] [:db db/CozoDb] [:inputs [:* :any]]] :any]
     :performs  [:throws :state]
     :delegates [compile-body vocab-index buckets-of db/q]})
  (Operation hold! "Evaluate vocabulary relations, in order, once each into stored relations of the db, and answer what `*held*` is bound to — so every later query reaching one reads its rows instead of deriving them again. Each is evaluated with the ones before it held."
    {:signature [:=> [:catn [:db db/CozoDb] [:syms [:sequential :symbol]]] :map]
     :performs  [:throws :state]                   ; writes stored relations; refuses a name it cannot hold
     :delegates [compile-body vocab-index buckets-of kstructure/vocab-rules kstructure/rule-name db/q]})
  (Operation release! "Drop the stored relations `hold!` put on the db."
    {:signature [:=> [:catn [:db db/CozoDb] [:held :map]] :nil]
     :performs  [:state]
     :delegates [db/q]})
  (Operation with-held "Call a fn with relations held on the db, releasing them after — a reading that asks many questions of one derived calculus pays for each stratum once."
    {:signature [:=> [:catn [:db db/CozoDb] [:syms [:sequential :symbol]] [:f :any]] :any]
     :performs  [:throws :state]
     :delegates [hold! release!]})
  ;; `violation-names` (worklist reader) moved to `cozo-law` beside `check`/`violations-of` — it reads
  ;; check results, so it belongs with evaluation, not the compiler.
  (Operation shared-relations "The vocabulary relations two or more compiled programs each derive — never a view, which each program folds into its own join — in dependency order: the materialization plan for a set of programs over one unchanging db, read off the programs themselves."
    {:signature [:=> [:catn [:programs [:sequential :string]] [:index :any]] [:vector :symbol]]
     :performs  [:throws :state]})                 ; reads the vocabulary registry
  (Operation entity "Resolve an eid to its typed attribute map — the d/entity replacement. The eid reads in the atom's KEY position, so the read is a seek; a non-Int one is refused rather than silently matching every row."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:eid :any]] :any]
     :performs  [:throws]                          ; refuses an eid that is not an Int handle
     :delegates [db/q]})
  (Operation entities "Resolve many eids at once to {eid attribute-map} — entity's answer for each, in one query per typed bucket rather than three per eid; the eids go in as an input relation, so each is still a seek."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:eids [:sequential :int]]] [:map-of :int :map]]
     :delegates [db/q]})
  (Operation with-reader "Call a fn with the db read through one reader for the operation: every entity read once, every node's relations read for the whole model in one go. The scope is the operation; nothing outlives it, and the db must not be written inside it."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:f [:=> [:cat] :any]]] :any]
     :performs  [:throws :state]                   ; the whole model's relations, read through q
     :delegates [q]})
  (Operation rels-from "The reified relations from one node, each {:r :kind :to :label :order :to-id} — a lookup under a reader, four queries for the node otherwise."
    {:signature [:=> [:catn [:cdb db/CozoDb] [:eid :int]] [:sequential :map]]
     :performs  [:throws :state]
     :delegates [q]}))

;; the compiler's plug-point — a pattern-tier node drawn OVER the module (it names its :owner; the
;; module stays closed): vocab plugs domain fn-predicates in, the generic compiler names none.
(PlugPoint PredicatePort
  "The fn-predicate CozoScript-port plug-point (`register-predicate-port!`): a vocab fn-predicate's
   port (builder + synthetic rule defs) so the GENERIC compiler lowers a domain predicate to CozoScript
   without naming it. Vocab registers ports at load; the compiler consults whatever is registered."
  {:shape [:map [:builder :any] [:synthetic :map]]
   :owner cozo-query})
