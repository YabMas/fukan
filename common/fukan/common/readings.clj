(ns fukan.common.readings
  "Readings of the software vocabulary's derived relations: questions asked of a model, apart from
   the declarations that give the relations their meaning (`fukan.common.vocab.code.subsystem`)."
  (:require [fukan.canvas.core.structure :as s]
            [fukan.cozo.query :as cq]
            [fukan.common.vocab.code.subsystem :as subsystem]))

(defn module-dependencies
  "The complete module→module dependency graph (calls ∪ data-adoption) as a set of
   [caller-name callee-name] pairs. A pure read over the reified code graph."
  [db]
  (set (cq/q '[:find ?mn ?nn :in $
               :where (module-depends ?m ?n) [?m :entity/name ?mn] [?n :entity/name ?nn]]
             db)))

(defn unrealized-dependencies
  "The declared `:may-depend` edges the code does NOT realize — a Subsystem ?s that declares it may
   depend on ?t, but NO Module in ?s actually depends (`module-depends`: calls ∪ data-adoption) on a
   Module in ?t. As a set of [from-subsystem to-subsystem] name pairs.

   The DUAL of the conformance law: conformance catches CODE that outruns the declared DAG
   (an undeclared cross-subsystem dependency — a violation); this catches a declared DAG that outruns
   the CODE (a declared edge with no realizing dependency — over-declaration: intentional headroom or
   stale intent). A SIGNAL, not a violation — headroom is a
   legitimate choice, so an unrealized declared dependency reports rather than fails a check."
  [db-arg]
  (set (cq/q '[:find ?sn ?tn :in $ %
               :where (is ?s ::subsystem/Subsystem) (may-depend ?s ?t)
                      [?s :entity/name ?sn] [?t :entity/name ?tn]
                      (not-join [?s ?t]
                        (module-depends ?m ?n) (in-subsystem ?m ?s) (in-subsystem ?n ?t))]
             db-arg (s/vocab-rules))))
