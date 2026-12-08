(ns fukan.fabric.support
  "Helpers for the fabric's tests: build a model from authored namespaces plus a ledger, read a
   node's current digest, and read the calculus's relations back by NAME."
  (:require [fukan.canvas.core.structure :as s]
            [fukan.canvas.core.substrate :as sub]
            [fukan.cozo.build :as build]
            [fukan.cozo.query :as cq]
            ;; the malli type dialect: the fabric's scalar slots need one to reflect, and the fabric
            ;; does not choose it — a composition root does. The CLI and the full test run load it by
            ;; other paths; a harness that loads nothing else must.
            [fukan.common.typing.malli]
            [fukan.fabric]
            [fukan.fabric.calculus :as calculus]
            [fukan.fabric.ledger :as ledger]))

(defn build
  "The model of the authored namespaces `nss`, plus `records` on the ledger plane and any other
   `planes` (`{label roots}`)."
  ([nss records] (build nss records {}))
  ([nss records planes]
   (build/model->cozo nss {:planes (assoc planes ledger/plane (ledger/ledger-roots records))})))

(defn id
  "The identity string of an instance var."
  [v]
  (sub/var-id v))

(defn digest
  "The current digest of the node whose identity is `i`."
  [db i]
  (ffirst (cq/q '[:find ?d :in $ ?i :where [?n :entity/id ?i] [?n :digest/self ?d]] db i)))

(defn at
  "An instant `n` milliseconds after the epoch."
  [n]
  (java.util.Date. (long n)))

(defn evidence
  "Evidence `id` on `subject` (`[identity digest]` pairs in `trace`, the subject's added)."
  [db id subject verdict t & {:keys [aspect trace subject-digest]}]
  {:id id :subject subject :aspect (or aspect :truth) :verdict verdict :by "test" :at (at t)
   :trace (into [[subject (or subject-digest (digest db subject))]] trace)})

(defn names
  "The names of every node in the unary tier relation §9.5 names `rel`."
  [db rel]
  (set (map first (cq/q (vec (concat '[:find ?n :in $ % :where]
                                     [(list (calculus/relation rel) '?x) '[?x :entity/name ?n]]))
                        db (s/vocab-rules)))))

(defn pairs
  "The `[link claim]` names of every obligation in the binary tier relation §9.5 names `rel`."
  [db rel]
  (set (cq/q (vec (concat '[:find ?ln ?cn :in $ % :where]
                          [(list (calculus/relation rel) '?l '?c) '[?l :entity/name ?ln] '[?c :entity/name ?cn]]))
             db (s/vocab-rules))))
