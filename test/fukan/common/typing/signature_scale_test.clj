(ns fukan.common.typing.signature-scale-test
  "What `:correspondence/signature-disagrees` COSTS as a model's signatures grow.

   The law compares the signatures of paired Operations and functions, and a consumer adds
   signatures by the thousand. Until 2026-11-27 its multi-arity case asked, under a negation,
   whether an arity had an agreeing arity on the other side through `arrow-agrees` — and Cozo
   evaluates what a negation reaches over its whole domain, so the law paid for every pair of
   distinct arrow schemas in the model: 114 s and ~2 GB of native memory on nido's 2,203, for
   a law whose answer was empty. The fix of 2026-11-27 left one product standing under that
   negation — the arities of multi-arity function schemas against each other — and a consumer's
   inline signatures drive that count too: 167.5 s on brian, which declares no Operation at all.
   Since 2026-12-01 two arrows agree exactly when they share an `ArrowShape`, so what the
   negations reach relates one function schema to the shapes of its arities, and the law costs
   what its pairs cost.

   Two models hold that line. One: a thousand distinct arrow signatures, three of them paired
   with an Operation, a handful of multi-arity schemas — written the 2026-11-26 way the whole
   check here took 13.8 s. Two: no Operation at all and several hundred arities, the shape of
   brian's model, where the law has nothing to judge. The budget below gives the law 5 s."
  (:require [clojure.test :refer [deftest is testing]]
            [fukan.canvas.core.structure :as s]
            [fukan.canvas.core.substrate :as sub]
            [fukan.cozo.build :as build]
            [fukan.cozo.law :as law]
            [fukan.cozo.query :as cq]
            ;; the composition root — registers the Clojure FACT extractor and the Cozo check engine
            [fukan.infra.model]
            [fukan.common.typing.malli :as malli]
            [fukan.common.vocab.code.module :as module]
            [fukan.common.vocab.code.operation :as operation]
            [fukan.common.extraction.clojure.module :as clj-module]
            [fukan.common.extraction.clojure.operation :as clj-op]))

(def ^:private n-functions 1000)

(defn- arrow
  "The `i`-th distinct single-arity signature: an integer parameter whose lower bound is `i`, and a
   string. Two parameters, because the old comparison's cost was per pair of arrows PER PARAMETER."
  [i]
  [:=> [:cat [:int {:min i}] :string] :string])

(def ^:private multi-arity
  "A few multi-arity schemas — enough that the arity comparison has work, few enough that its
   stated quadratic stays small."
  (vec (for [i (range 5)]
         [:function (arrow (+ n-functions i)) [:=> [:cat :string :int] [:int {:min i}]]])))

(defn- sig-iv [form] (s/value-literal->iv ::malli/Schema form))

(defn- node [tag nm slots]
  (sub/->InstanceValue tag nm nil {}
                       (vec (for [[rk card targets] slots] {:rk rk :card card :targets targets}))
                       false))

(defn- fn-root [nm form]
  [(str "fn/" nm) (node ::clj-op/Fn nm [[:signature :optional [(sig-iv form)]]])])

(defn- op-root [nm form]
  [(str "op/" nm) (node ::operation/Operation nm [[:signature :optional [(sig-iv form)]]])])

(def ^:private paired
  "The design's three claims: one agreeing arrow, one disagreeing arrow, and one multi-arity
   function written with its arities in the other order (which agrees)."
  [["f0" (arrow 0)]
   ["f1" (arrow 7)]
   ["m0" (let [[h a b] (multi-arity 0)] [h b a])]])

(defn- model []
  (let [fns  (concat (for [i (range n-functions)] (fn-root (str "f" i) (arrow i)))
                     (for [[i form] (map-indexed vector multi-arity)] (fn-root (str "m" i) form)))
        ops  (for [[nm form] paired] (op-root nm form))
        ns   ["ns/app.scale.thing"
              (node ::clj-module/Ns "app.scale.thing"
                    [[:child :many (mapv (comp sub/->Ref first) fns)]])]
        mod  ["mod/scale-thing"
              (node ::module/Module "scale-thing"
                    [[:child :many (mapv (comp sub/->Ref first) ops)]])]]
    (build/instances->cozo (vec (concat fns ops [ns mod])))))

(deftest a-thousand-signatures-cost-what-their-pairs-cost
  (let [db (model)]
    (testing "the model is the one described: a thousand distinct arrows, plus the arities"
      (is (<= n-functions
              (count (cq/q '[:find ?s :in $ % :where (arrow ?s)] db (s/vocab-rules))))))
    (testing "the whole check decides, every law inside a budget far below the shipped 120 s —
              `check` throws, naming the law, on one that outruns it"
      (let [t0   (System/nanoTime)
            rows (binding [law/*law-budget-ms* 5000]
                   (law/violation-rows db :correspondence/signature-disagrees))
            secs (/ (- (System/nanoTime) t0) 1e9)]
        (is (= #{["f1" "scale-thing"]} rows)
            "and its answer is still the comparison: the one pair that disagrees, and not the
             multi-arity pair whose arities are written the other way round")
        (is (< secs 5.0) (str "the check took " secs " s"))))))

;; ── nothing to judge: no Operations, several hundred arities ─────────────────

(def ^:private n-multi
  "Multi-arity function schemas, each with `arities-each` distinct arities: several hundred
   arities in all, no two schemas alike, so every arity pair is a pair the old comparison
   decided whole."
  120)

(def ^:private arities-each 4)

(defn- multi
  "The `i`-th multi-arity signature: `arities-each` arities of growing arity, each made distinct
   from every other schema's by `i` (a lower bound on the first parameter)."
  [i]
  (into [:function]
        (for [k (range arities-each)]
          [:=> (into [:cat [:int {:min i}]] (repeat k :string)) :string])))

(defn- unpaired-model []
  (let [fns (for [i (range n-multi)] (fn-root (str "m" i) (multi i)))
        ns  ["ns/app.unpaired.thing"
             (node ::clj-module/Ns "app.unpaired.thing"
                   [[:child :many (mapv (comp sub/->Ref first) fns)]])]]
    (build/instances->cozo (vec (concat fns [ns])))))

(deftest with-no-operations-the-law-costs-next-to-nothing
  (let [db (unpaired-model)]
    (testing "the model is the one described: several hundred distinct arities, no Operation"
      (is (<= (* n-multi arities-each)
              (count (cq/q '[:find ?x :in $ % :where (is ?f :fukan.common.typing.malli/Schema) [?f :val/kind "function"] (of ?f ?x) (arrow ?x)]
                           db (s/vocab-rules)))))
      (is (empty? (cq/q '[:find ?o :in $ % :where (Operation ?o)] db (s/vocab-rules)))))
    (testing "the law decides inside 5 s, and finds nothing — there is no pair to judge"
      (let [t0   (System/nanoTime)
            rows (binding [law/*law-budget-ms* 5000]
                   (law/violation-rows db :correspondence/signature-disagrees))
            secs (/ (- (System/nanoTime) t0) 1e9)]
        (is (= #{} rows))
        (is (<= secs 5.0) (str "the law took " secs " s"))))))
