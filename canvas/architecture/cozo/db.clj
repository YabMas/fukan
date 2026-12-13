(ns canvas.architecture.cozo.db
  "Self-spec: the Cozo engine seam — `fukan.cozo.db`. Open an in-memory Cozo
   database, run a CozoScript script to its rows, close it. The only module that
   knows the external `cozo-clj` exists. The db handle is an opaque external
   (`Kind CozoDb`, bodyless — honestly shapeless)."
  (:require [fukan.common.vocab.code.kind :refer [Kind]]
            [fukan.common.vocab.code.operation :refer [Operation]]
            [fukan.common.vocab.code.module :refer [Module]]))

(Module cozo-db
  "Open/query/close over cozo-clj — the engine seam everything else speaks
   CozoScript strings and row vectors to."
  (Kind CozoDb)                          ; the cozo-clj db handle — an opaque external (no shape)
  (Operation open "Open a fresh in-memory Cozo database."
    {:signature [:=> [:cat] CozoDb]})
  (Operation close "Close a Cozo database, releasing its native resources."
    {:signature [:=> [:catn [:db CozoDb]] :any]})
  (Operation q "Run a CozoScript script (optionally with a $params map) and return its :rows."
    ;; `([db script] [db script params])` — a defaults chain, which is ONE operation with an
    ;; optional parameter rather than two, and `[:? …]` says exactly that: the regex matches 2 or
    ;; 3 arguments. Declaring only the shorter arity, as this did until 2026-08-29, hid one.
    {:signature [:=> [:catn [:db CozoDb] [:script :string] [:params [:? :map]]] [:vector :any]]})
  (Operation snapshot-id "The id of what a db holds now — which db, and which state of it: a write gives it a new id and leaves every other db's alone. What the snapshot scope keys on."
    {:signature [:=> [:catn [:db CozoDb]] [:tuple :int :int]]
     :performs  [:state]})                   ; reads (and on first ask makes) the handle's entry
  (Operation wrote! "Announce a write to an already-open db: it now holds a new snapshot. Refuses a write while derived relations are held on it."
    {:signature [:=> [:catn [:db CozoDb]] :nil]
     :performs  [:throws :state]})
  (Operation holding! "Count derived relations held on a db, or released from it — what a write is refused under."
    {:signature [:=> [:catn [:db CozoDb] [:n :int]] :nil]
     :performs  [:state]})
  (Operation cache! "Declare a cache — its scope (one of four), key, bound and purpose — and answer its name: the one way to keep a derived value beyond the call that derived it."
    {:signature [:=> [:catn [:name :keyword] [:manifest :map]] :keyword]
     :performs  [:throws :state]})
  (Operation cached "The value a declared cache holds for a key, or the fn's — kept, the least recently used dropped past the bound, each ask counted in the run's stats."
    {:signature [:=> [:catn [:name :keyword] [:key :any] [:f [:=> [:cat] :any]]] :any]
     :performs  [:throws :state]})
  (Operation clear-cache! "Drop everything a declared cache holds."
    {:signature [:=> [:catn [:name :keyword]] :nil]
     :performs  [:state]})
  (Operation caches "Every declared cache's manifest, with the entries it holds now."
    {:signature [:=> [:cat] [:vector :map]]
     :performs  [:state]})
  (Operation explain "Cozo's plan for a script — one row per operation of each rule. Plans, runs nothing, and counts as no query."
    {:signature [:=> [:catn [:db CozoDb] [:script :string]] [:vector :any]]
     :performs  [:throws]})
  (Operation scans "The stored relations a plan joins with no key prefix bound — read whole where a bound prefix would seek — sorted, so a program's scans compare across runs."
    {:signature [:=> [:catn [:plan [:vector :any]]] [:vector :string]]})
  (Operation with-db "Open a db, call (f db), and close it even on throw; returns f's value."
    {:signature [:=> [:catn [:f [:=> [:catn [:db CozoDb]] :any]]] :any]})
  (Operation with-stats "Call a fn collecting what its queries, phases and the layers above cost, and answer {:value :stats} — the run's cost as data, rows beside milliseconds."
    {:signature [:=> [:catn [:f [:=> [:cat] :any]]] :map]})
  (Operation stats? "Whether a run is collecting its stats — asked before computing what only the stats would hold."
    {:signature [:=> [:cat] :boolean]})
  ;; record! writes into the stats atom, and is ^:observational in the code: noting a run's cost
  ;; changes nothing its callers compute, so that swap! is not an effect it answers for.
  (Operation record! "Under with-stats, update the stats at a path; nothing otherwise."
    {:signature [:=> [:catn [:path [:vector :any]] [:f :any] [:args [:* :any]]] :nil]})
  (Operation clocked "Call a fn, adding its wall clock to the stats at a path when collecting."
    {:signature [:=> [:catn [:path [:vector :any]] [:f [:=> [:cat] :any]]] :any]})
  (Operation timed "Call a fn, adding its wall clock to the stats' phase of that name when collecting."
    {:signature [:=> [:catn [:phase :keyword] [:f [:=> [:cat] :any]]] :any]}))
