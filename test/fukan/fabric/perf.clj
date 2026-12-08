(ns fukan.fabric.perf
  "The liveness reading's COST, measured — not a test. Synthetic models of `n` claims whose
   support is `depth` deep: `n / depth` chains, each a unit on the design level realizing one
   intent element, each claim of a chain justified by a composition from the claim below it.

     clojure -M:test -m fukan.fabric.perf [n] [depth …]

   For each depth, three runs: build the model with its ledger, and compute the report. Only each
   chain's bottom claim and every justification carry a verdict, so a claim above the bottom is met
   only through the walk down its chain. Two ledgers per depth: the bottom holds (everything live),
   and the bottom fails (the bottom a root cause, everything above it due and waiting)."
  (:require [fukan.canvas.core.structure :as s]
            [fukan.fabric.liveness :as liveness]
            [fukan.fabric.support :as f]))

(defn- synth-ns!
  "Intern a synthetic model namespace of `n` claims at support `depth`, returning its symbol."
  [n depth]
  (let [ns-sym (symbol (str "fukan.fabric.perf.d" depth))
        chains (max 1 (quot n depth))
        forms  (concat
                ['(Grouping sys "The system.")]
                (for [c (range chains)] (list 'Grouping (symbol (str "u" c)) "A chain's unit."))
                [(list 'Level 'intent "Intent." {:member ['sys]})
                 (list 'Level 'design "Design." {:above 'intent
                                                 :member (vec (for [c (range chains)] (symbol (str "u" c))))})]
                (for [c (range chains)]
                  (list 'Realizes (symbol (str "r" c)) "Serves." {:lower (symbol (str "u" c)) :upper 'sys}))
                (for [c (range chains) d (range depth)]
                  (list 'Claim (symbol (str "c" c "-" d)) (str "Claim " c " at " d ".")
                        {:owner (symbol (str "u" c)) :reads [(symbol (str "u" c))]
                         :kind "guarantee" :source "judged"}))
                (for [c (range chains) d (range 1 depth)]
                  (list 'Justification (symbol (str "j" c "-" d)) "From below."
                        {:owner (symbol (str "u" c)) :target (symbol (str "c" c "-" d))
                         :premises [(symbol (str "c" c "-" (dec d)))] :form "composition"})))]
    (remove-ns ns-sym)
    (binding [*ns* (create-ns ns-sym)]
      (refer-clojure)
      (require '[fukan.common.vocab.grouping :refer [Grouping]]
               '[fukan.fabric.level :refer [Level]]
               '[fukan.fabric.claim :refer [Claim]]
               '[fukan.fabric.realizes :refer [Realizes]]
               '[fukan.fabric.justification :refer [Justification]])
      (doseq [form forms] (eval form)))
    [ns-sym chains]))

(defn- ledger [db ns-sym chains depth fail-bottom?]
  (let [i #(str ns-sym "/" %)]
    (vec (concat
          ;; only the BOTTOM claim of a chain carries a verdict of its own: every claim above it is
          ;; met only through its justification, so saying it live walks the chain to the bottom
          (for [c (range chains)]
            (f/evidence db (str "e" c "-0") (i (str "c" c "-0")) (if fail-bottom? :fails :holds) 10))
          (for [c (range chains) d (range 1 depth)]
            (f/evidence db (str "ej" c "-" d) (i (str "j" c "-" d)) :holds 10))))))

(defn- ms [t0] (/ (- (System/nanoTime) t0) 1e6))

(defn- measure [nss records]
  (let [t0 (System/nanoTime)
        db (f/build nss records)
        t1 (System/nanoTime)
        r  (liveness/report db {:code? true})]
    {:build-ms (/ (- t1 t0) 1e6) :report-ms (ms t1) :counts (select-keys (:counts r) [:live :due])}))

(defn -main [& args]
  (let [[n & depths] (map parse-long args)
        n      (or n 2000)
        depths (or (seq depths) [10 100 1000])]
    (doseq [depth depths]
      (let [[ns-sym chains] (synth-ns! n depth)
            db0 (f/build [ns-sym] [])]
        (doseq [fail? [false true]
                :let [records (ledger db0 ns-sym chains depth fail?)]
                run (range 3)]
          (println (pr-str (merge {:n (* chains depth) :depth depth :bottom (if fail? :fails :holds) :run run}
                                  (measure [ns-sym] records))))
          (flush))))
    (shutdown-agents)))
